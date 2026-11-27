package com.uxagent.ai;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.uxagent.agent.ActionPolicy;
import com.uxagent.agent.ActionValidator;
import com.uxagent.agent.AiUsage;
import com.uxagent.agent.Decision;
import com.uxagent.agent.RunContext;
import com.uxagent.agent.ScriptedPolicy;
import com.uxagent.browser.Action;
import com.uxagent.browser.ActionResult;
import com.uxagent.browser.PageObservation.Element;
import com.uxagent.config.AiProperties;

/**
 * Hybrid policy: the deterministic policy decides routine steps; Gemini is consulted only when the page offers several
 * plausible controls for the current intent, or when the deterministic policy is stuck. The model chooses among refs it
 * was given; the run loop still validates the final action. If AI is unavailable, out of budget or returns invalid
 * output, the scripted decision is used and labelled SCRIPTED_FALLBACK with the reason.
 */
public class AiGuidedPolicy implements ActionPolicy {

    private static final int MAX_RECOVERIES = 2;

    private final ScriptedPolicy scripted;
    private final ModelGateway gateway;
    private final AiProperties props;
    private final AiUsage usage;
    private final UUID evaluationId;
    private final UUID runId;
    private final Map<String, String> aiChoiceByVisit = new HashMap<>();
    private final java.util.Set<String> fallbackVisits = new java.util.HashSet<>();
    private int recoveries;

    public AiGuidedPolicy(ScriptedPolicy scripted, ModelGateway gateway, AiProperties props, AiUsage usage, UUID evaluationId, UUID runId) {
        this.scripted = scripted;
        this.gateway = gateway;
        this.props = props;
        this.usage = usage;
        this.evaluationId = evaluationId;
        this.runId = runId;
    }

    @Override
    public String label() {
        return "AI-guided (Gemini) with validated actions";
    }

    @Override
    public Decision decide(RunContext ctx) {
        Decision d = scripted.decide(ctx);
        if (d.ambiguous() && d.intentId() != null) {
            return resolveAmbiguity(ctx, d);
        }
        if (d.stuck() && recoveries < MAX_RECOVERIES) {
            recoveries++;
            return recover(ctx, d);
        }
        return d;
    }

    @Override
    public void onResult(Decision decision, ActionResult result, RunContext ctx) {
        scripted.onResult(decision, result, ctx);
    }

    private Decision resolveAmbiguity(RunContext ctx, Decision d) {
        String visitKey = ctx.pageKey() + "|" + ctx.pageVisit + "|" + d.intentId();
        if (fallbackVisits.contains(visitKey)) {
            return d.withSource(Decision.SCRIPTED_FALLBACK, "continues the scripted fallback on this page");
        }
        String previous = aiChoiceByVisit.get(visitKey);
        if (previous != null) {
            // Second half of a keyboard sequence (focus, then activate): keep the model's earlier choice.
            return previous.equals(String.valueOf(d.meta().get("candidateName")))
                    ? d.withSource(Decision.AI, "continues the AI choice made on this page") : d;
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cands = (List<Map<String, Object>>) d.meta().get("candidates");
        List<Element> elements = cands.stream().map(c -> ctx.observation.element(String.valueOf(c.get("ref"))).orElse(null))
                .filter(e -> e != null).toList();
        Set<String> refs = Set.copyOf(elements.stream().map(Element::ref).toList());
        String intentDescription = ctx.journey.plan().stream().filter(i -> i.id().equals(d.intentId())).map(i -> i.description())
                .findFirst().orElse(d.intentId());
        var result = gateway.call(new ModelGateway.CallSpec("ACTION_CHOICE", evaluationId, runId, ctx.seq, props.actionModel(),
                Prompts.SYSTEM, Prompts.choice(ctx, intentDescription, elements), usage, props.callsPerRun(), 30),
                Prompts.ChoiceReply.class, r -> {
                    if (r.choice() == null || !refs.contains(r.choice().trim())) {
                        return Optional.of("choice must be one of " + refs);
                    }
                    if (r.rationale() == null || r.rationale().isBlank() || r.rationale().length() > 400) {
                        return Optional.of("rationale is required (max 400 characters)");
                    }
                    return Optional.empty();
                });
        if (!result.ok()) {
            usage.fallback();
            fallbackVisits.add(visitKey);
            return d.withSource(Decision.SCRIPTED_FALLBACK, result.failure());
        }
        Decision chosen = scripted.rechoose(ctx, d, result.value().choice().trim(), result.value().rationale().trim());
        if (chosen == null) {
            usage.fallback();
            return d.withSource(Decision.SCRIPTED_FALLBACK, "AI choice could not be applied");
        }
        aiChoiceByVisit.put(visitKey, String.valueOf(chosen.meta().get("candidateName")));
        Decision ai = chosen.withSource(Decision.AI, "model " + result.model() + ", confidence "
                + (result.value().confidence() == null ? "?" : String.format("%.2f", result.value().confidence())));
        return ai.withRationale(result.value().rationale().trim(), "AI");
    }

    private Decision recover(RunContext ctx, Decision stuck) {
        boolean keyboard = ctx.persona.keyboardOnly();
        List<String> allowed = keyboard ? List.of("PRESS_KEY", "FILL", "NAVIGATE_BACK", "ABANDON")
                : List.of("CLICK", "FILL", "SELECT", "CHECK", "SCROLL", "NAVIGATE_BACK", "ABANDON");
        List<Element> elements = ctx.observation.elements().stream().filter(Element::visible).limit(40).toList();
        var result = gateway.call(new ModelGateway.CallSpec("RECOVERY", evaluationId, runId, ctx.seq, props.actionModel(), Prompts.SYSTEM,
                Prompts.recovery(ctx, elements, allowed, stuck.rationale()), usage, props.callsPerRun(), 30),
                Prompts.RecoveryReply.class, r -> {
                    Action a = toAction(r, ctx);
                    if (a == null || !allowed.contains(r.action())) {
                        return Optional.of("action must be one of " + allowed + " with valid arguments");
                    }
                    if (a.type() == Action.Type.ABANDON) {
                        return Optional.empty();
                    }
                    return ActionValidator.validate(a, ctx.observation, ctx.persona, ctx.journey, ctx.data, ctx.guard);
                });
        if (!result.ok()) {
            usage.fallback();
            return stuck.withSource(Decision.RULE, "AI recovery unavailable: " + result.failure());
        }
        Action a = toAction(result.value(), ctx);
        if (a.type() == Action.Type.ABANDON) {
            return new Decision(Action.abandon(result.value().rationale()), Decision.AI, result.value().rationale(), "AI", null,
                    false, false, null, Map.of("stuck", true, "sourceNote", "model agreed there is no way forward"));
        }
        String target = a.ref() == null ? null : ctx.observation.element(a.ref()).map(Element::descriptor).orElse(null);
        boolean activating = a.type() == Action.Type.CLICK || (a.type() == Action.Type.PRESS_KEY && "Enter".equals(a.key()));
        return new Decision(a, Decision.AI, result.value().rationale(), "AI", null, activating, false, target,
                Map.of("sourceNote", "AI recovery after: " + stuck.rationale()));
    }

    static Action toAction(Prompts.RecoveryReply r, RunContext ctx) {
        if (r == null || r.action() == null) {
            return null;
        }
        try {
            Action.Type type = Action.Type.valueOf(r.action().trim().toUpperCase());
            return switch (type) {
                case CLICK -> Action.click(r.ref());
                case CHECK -> Action.check(r.ref());
                case FILL -> {
                    List<String> values = r.dataKey() == null ? null : ctx.data.get(r.dataKey());
                    yield values == null || values.isEmpty() ? null : Action.fill(r.ref(), r.dataKey(), values.get(0));
                }
                case SELECT -> Action.select(r.ref(), r.dataKey(), r.option());
                case PRESS_KEY -> r.ref() == null ? Action.press(r.key()) : Action.pressOn(r.ref(), r.key());
                case SCROLL -> Action.scroll();
                case NAVIGATE_BACK -> Action.back();
                case ABANDON -> Action.abandon(r.rationale() == null ? "AI found no way forward" : r.rationale());
                default -> null;
            };
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
