package com.uxagent.ai;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.uxagent.agent.ActionPolicy;
import com.uxagent.agent.ActionValidator;
import com.uxagent.agent.AiUsage;
import com.uxagent.agent.Decision;
import com.uxagent.agent.RunContext;
import com.uxagent.browser.Action;
import com.uxagent.browser.ActionResult;
import com.uxagent.browser.PageObservation.Element;
import com.uxagent.config.AiProperties;

/**
 * Goal journey on any allowed site: each step the model proposes one action from the closed allowlist for the
 * tester-written goal. Every proposal is validated (allowlist, element exists, synthetic data, restricted controls,
 * external-site rules) before execution. Success is decided only by the tester's success criteria, never by the model.
 * Without a usable AI assistant the run stops with an honest explanation.
 */
public class GoalPolicy implements ActionPolicy {

    private final ModelGateway gateway;
    private final AiProperties props;
    private final AiUsage usage;
    private final UUID evaluationId;
    private final UUID runId;
    private final boolean external;
    private int invalidInARow;

    public GoalPolicy(ModelGateway gateway, AiProperties props, AiUsage usage, UUID evaluationId, UUID runId, boolean external) {
        this.gateway = gateway;
        this.props = props;
        this.usage = usage;
        this.evaluationId = evaluationId;
        this.runId = runId;
        this.external = external;
    }

    @Override
    public String label() {
        return "Goal journey (AI proposes, rules validate)";
    }

    @Override
    public Decision decide(RunContext ctx) {
        String unavailable = gateway.unavailableReason();
        if (unavailable != null) {
            return stop("Goal journeys need the AI assistant, which is unavailable: " + unavailable);
        }
        if (invalidInARow >= 2) {
            return stop("The AI assistant could not propose a valid next step twice in a row.");
        }
        boolean keyboard = ctx.persona.keyboardOnly();
        List<String> allowed = keyboard ? List.of("PRESS_KEY", "FILL", "NAVIGATE_BACK", "SCROLL", "ABANDON")
                : List.of("CLICK", "FILL", "SELECT", "CHECK", "SCROLL", "NAVIGATE_BACK", "ABANDON");
        List<Element> elements = ctx.observation.elements().stream().filter(Element::visible).limit(45).toList();
        var c = ctx.journey.successCriteria();
        String criteria = (c == null ? "" : (c.urlContains() != null && !c.urlContains().isBlank() ? "the address contains \"" + c.urlContains() + "\" " : "")
                + (c.textVisible() != null && !c.textVisible().isBlank() ? "or the text \"" + c.textVisible() + "\" is visible" : "")).trim();
        String reason = "Work toward the goal: " + ctx.journey.goal() + ". The goal is reached when " + criteria
                + ". Never place orders, pay, delete anything, sign up or sign out.";
        var result = gateway.call(new ModelGateway.CallSpec("GOAL_STEP", evaluationId, runId, ctx.seq, props.actionModel(), Prompts.SYSTEM,
                Prompts.recovery(ctx, elements, allowed, reason), usage, props.goalCallsPerRun(), 30),
                Prompts.RecoveryReply.class, r -> {
                    Action a = AiGuidedPolicy.toAction(r, ctx);
                    if (a == null || !allowed.contains(r.action())) {
                        return Optional.of("action must be one of " + allowed + " with valid arguments");
                    }
                    if (a.type() == Action.Type.ABANDON) {
                        return Optional.empty();
                    }
                    Optional<String> v = ActionValidator.validate(a, ctx.observation, ctx.persona, ctx.journey, ctx.data, ctx.guard);
                    return v.isPresent() || !external ? v : ActionValidator.externalRestrictions(a, ctx.observation);
                });
        if (!result.ok()) {
            invalidInARow++;
            usage.fallback();
            if (result.failure() != null && (result.failure().startsWith("AI budget") || result.failure().startsWith("Daily AI budget")
                    || result.failure().contains("paused") || result.failure().contains("not configured"))) {
                return stop("The AI assistant stopped: " + result.failure());
            }
            return new Decision(Action.scroll(), Decision.SCRIPTED_FALLBACK, "No valid AI proposal (" + result.failure() + "); scrolls to look further.",
                    "TEMPLATE", null, false, false, null, Map.of("sourceNote", String.valueOf(result.failure())));
        }
        invalidInARow = 0;
        Action a = AiGuidedPolicy.toAction(result.value(), ctx);
        if (a.type() == Action.Type.ABANDON) {
            return new Decision(Action.abandon(result.value().rationale()), Decision.AI, result.value().rationale(), "AI", null, false, false,
                    null, Map.of("stuck", true));
        }
        String target = a.ref() == null ? null : ctx.observation.element(a.ref()).map(Element::descriptor).orElse(null);
        boolean activating = a.type() == Action.Type.CLICK || (a.type() == Action.Type.PRESS_KEY && "Enter".equals(a.key()));
        return new Decision(a, Decision.AI, result.value().rationale(), "AI", null, activating, activating, target,
                Map.of("sourceNote", "model " + result.model()));
    }

    @Override
    public void onResult(Decision decision, ActionResult result, RunContext ctx) {
        // stateless between steps; the model sees the recent history in its prompt
    }

    /** A tool limitation, not a UX problem: the run is reported as failed, not as an abandoned journey. */
    private static Decision stop(String reason) {
        return new Decision(Action.abandon(reason), Decision.RULE, reason, "TEMPLATE", null, false, false, null, Map.of("toolFailure", true));
    }
}
