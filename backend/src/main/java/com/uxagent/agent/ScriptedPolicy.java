package com.uxagent.agent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.uxagent.browser.Action;
import com.uxagent.browser.ActionResult;
import com.uxagent.browser.PageObservation;
import com.uxagent.browser.PageObservation.Element;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.JourneyDefinition.Intent;
import com.uxagent.catalog.JourneyDefinition.Target;
import com.uxagent.catalog.PersonaDefinition;

/**
 * Deterministic persona policy. Resolves journey intents against the live page using explicit, documented rules
 * (persona strategy, retry-on-no-feedback, keyboard-only input, form filling with synthetic data, validation
 * recovery by trying the next synthetic alternative). Rationales are TEMPLATE text, never presented as AI output.
 */
public class ScriptedPolicy implements ActionPolicy {

    static final Pattern ERROR_TEXT = Pattern.compile(
            "(?i)invalid|required|error|problem|must |not accepted|do not match|please (enter|complete|fill)|^enter (a|an|your) ");
    static final Pattern GENERIC_ERROR = Pattern.compile(
            "(?i)^(invalid( input)?|error|an error occurred|something went wrong|(password )?not accepted|please try again|please complete the form)\\.?$");
    static final Pattern GENERIC_CTA = Pattern.compile("(?i)^(continue|proceed|next|submit|ok|go|click here|here|more)$");

    record Candidate(Element element, int targetIndex, int domIndex) {
    }

    record PendingExpect(String intentId, String candidateName, String expectedPage, String fromPage, Map<String, Object> annotation) {
    }

    static final class FormState {
        final String pageKey;
        final int visit;
        final Set<String> filled = new HashSet<>();
        final Set<String> refill = new HashSet<>();
        final Map<String, Integer> alt = new HashMap<>();
        final Map<String, String> dataKeyOf = new HashMap<>();
        int validationErrors;
        int submitAttempts;
        boolean awaitingSubmitResult;
        boolean analyzed;

        FormState(String pageKey, int visit) {
            this.pageKey = pageKey;
            this.visit = visit;
        }
    }

    private final Map<String, Integer> intentDone = new HashMap<>();
    private final Set<String> misleading = new HashSet<>();
    private final Set<String> retriedNoFeedback = new HashSet<>();
    private final Map<String, Integer> failuresByTarget = new HashMap<>();
    private final Set<String> commitChecked = new HashSet<>();
    private final Map<String, String> preferredCandidate = new HashMap<>();
    private final Set<String> recordedOnce = new HashSet<>();
    private String retryIntent;
    private int consecutiveFailures;
    private String lastActionKey;
    private int repeatCount;
    private PendingExpect pendingExpect;
    private FormState form;

    @Override
    public String label() {
        return "Scripted policy — no AI";
    }

    // ------------------------------------------------------------------------------------------------------------
    @Override
    public Decision decide(RunContext ctx) {
        PageObservation obs = ctx.observation;
        evaluatePendingExpectation(ctx);
        if (consecutiveFailures >= 4) {
            return abandon("Four actions in a row failed; " + ctx.persona.name() + " stops trying.", false);
        }
        if (repeatCount >= 4) {
            repeatCount = 0;
            return abandon("Repeated the same action five times without progress.", true);
        }
        if (form != null && form.awaitingSubmitResult && form.pageKey.equals(obs.pageKey()) && form.visit == ctx.pageVisit) {
            form.awaitingSubmitResult = false;
            Decision d = handleSubmitResult(ctx);
            if (d != null) {
                return d;
            }
        }
        for (Intent intent : ctx.journey.plan()) {
            if (applicable(intent, ctx)) {
                Decision d = "fillForm".equals(intent.type()) ? fillForm(intent, ctx) : clickIntent(intent, ctx);
                if (d != null) {
                    return d;
                }
            }
        }
        return abandon("No known next step toward the goal on page '" + obs.pageKey() + "'.", true);
    }

    @Override
    public void onResult(Decision d, ActionResult r, RunContext ctx) {
        boolean ran = r.outcome() == ActionResult.Outcome.OK || r.outcome() == ActionResult.Outcome.NO_EFFECT;
        if (r.outcome() == ActionResult.Outcome.FAILED || r.outcome() == ActionResult.Outcome.BLOCKED) {
            consecutiveFailures++;
            if (d.targetDescriptor() != null) {
                failuresByTarget.merge(d.targetDescriptor(), 1, Integer::sum);
            }
            return;
        }
        consecutiveFailures = 0;
        String actionKey = d.action().type() + "|" + d.targetDescriptor() + "|" + ctx.pageKey();
        repeatCount = actionKey.equals(lastActionKey) ? repeatCount + 1 : 0;
        lastActionKey = actionKey;
        Object fieldKey = d.meta().get("fieldKey");
        if (fieldKey != null && ran && form != null) {
            form.filled.add(fieldKey.toString());
            form.refill.remove(fieldKey.toString());
        }
        if (!d.activation() || d.intentId() == null) {
            return;
        }
        Intent intent = intent(ctx, d.intentId());
        boolean submit = Boolean.TRUE.equals(d.meta().get("submit"));
        if (submit && form != null) {
            form.submitAttempts++;
            if (r.urlChanged()) {
                intentDone.merge(d.intentId(), 1, Integer::sum);
            } else {
                form.awaitingSubmitResult = true;
            }
        } else {
            intentDone.merge(d.intentId(), 1, Integer::sum);
        }
        if (d.intentId().equals(retryIntent)) {
            retryIntent = null;
            retriedNoFeedback.add(d.intentId());
        }
        if (d.expectFeedback() && !r.feedback()) {
            ctx.evidence.record("FR-02", "MEASURED", ctx.pageKey(), d.targetDescriptor(),
                    "No visible feedback after activating " + d.targetDescriptor() + " (no navigation and no new text within "
                            + ctx.persona.behaviour().feedbackWaitMs() + " ms)",
                    Annotations.with(Map.of("waitedMs", ctx.persona.behaviour().feedbackWaitMs(), "intent", d.intentId()),
                            Annotations.viewport(ctx.observation, ctx.observation.element(String.valueOf(d.action().ref())).stream().toList(), null)));
            if (ctx.persona.behaviour().retryOnNoFeedback() && !retriedNoFeedback.contains(d.intentId()) && !submit) {
                retryIntent = d.intentId();
            }
        }
        if (intent != null && intent.expectPage() != null) {
            if (r.outcome() == ActionResult.Outcome.NO_EFFECT && !submit) {
                // A control that does nothing cannot achieve this intent; try another candidate next time.
                misleading.add(d.intentId() + "|" + d.meta().get("candidateName"));
            } else {
                // Remember where the control was on this step's screenshot, in case it turns out to be misleading.
                Map<String, Object> ann = Annotations.viewport(ctx.observation,
                        ctx.observation.element(String.valueOf(d.action().ref())).stream().toList(), ctx.seq);
                pendingExpect = new PendingExpect(d.intentId(), String.valueOf(d.meta().get("candidateName")), intent.expectPage(),
                        ctx.pageKey(), ann);
            }
        }
    }

    // ---- intents -----------------------------------------------------------------------------------------------

    boolean applicable(Intent i, RunContext ctx) {
        if (!i.onPages().contains(ctx.pageKey())) {
            return false;
        }
        if (i.untilMilestone() != null && ctx.milestoneReached(i.untilMilestone())) {
            return false;
        }
        if (i.afterIntent() != null && intentDone.getOrDefault(i.afterIntent(), 0) == 0) {
            return false;
        }
        if (i.unlessIntent() != null && intentDone.getOrDefault(i.unlessIntent(), 0) > 0) {
            return false;
        }
        int done = intentDone.getOrDefault(i.id(), 0);
        return i.maxTimes() == null || done < i.maxTimes() || i.id().equals(retryIntent);
    }

    private Decision clickIntent(Intent intent, RunContext ctx) {
        PageObservation obs = ctx.observation;
        String visitKey = obs.pageKey() + "|" + ctx.pageVisit + "|" + intent.id();
        List<Candidate> cands = candidates(intent.id(), intent.targets(), ctx);
        if (cands.isEmpty()) {
            return null;
        }
        Candidate chosen = choose(cands, visitKey, ctx);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("candidateName", chosen.element().name());
        String why;
        if (cands.size() > 1) {
            meta.put("ambiguous", true);
            meta.put("candidates", cands.stream().map(c -> Map.of("ref", c.element().ref(), "name", c.element().name(),
                    "role", c.element().role())).toList());
            List<String> names = cands.stream().map(c -> "\"" + c.element().name() + "\"").toList();
            boolean generic = cands.stream().anyMatch(c -> GENERIC_CTA.matcher(c.element().name().trim()).matches());
            if (generic && once("FR-08|" + visitKey)) {
                ctx.evidence.record("FR-08", "HEURISTIC", obs.pageKey(), String.join(" / ", names),
                        "Several similar calls to action could achieve \"" + intent.description() + "\": " + String.join(", ", names),
                        Annotations.with(Map.of("candidates", names, "intent", intent.id()),
                                Annotations.viewport(obs, cands.stream().map(Candidate::element).toList(), null)));
            }
            why = "first-on-page".equals(ctx.persona.behaviour().ambiguityStrategy())
                    ? cands.size() + " similar options (" + String.join(", ", names) + "); " + ctx.persona.name()
                            + " picks the first one in reading order"
                    : cands.size() + " similar options (" + String.join(", ", names) + "); " + ctx.persona.name()
                            + " picks the most specific match";
        } else {
            why = ctx.persona.name() + " wants to " + lowerFirst(intent.description());
        }
        if (intent.commit() && GENERIC_CTA.matcher(chosen.element().name().trim()).matches() && once("FR-08c|" + visitKey)) {
            ctx.evidence.record("FR-08", "HEURISTIC", obs.pageKey(), chosen.element().descriptor(),
                    "The final, irreversible step uses a generic label " + chosen.element().descriptor()
                            + " that does not say what will happen",
                    Annotations.with(Map.of("candidates", List.of(chosen.element().name()), "intent", intent.id(), "commit", true),
                            Annotations.viewport(obs, List.of(chosen.element()), null)));
        }
        if (intent.commit() && ctx.persona.behaviour().requiresTotalBeforeCommit() && ctx.journey.totalPattern() != null
                && !Pattern.compile(ctx.journey.totalPattern()).matcher(obs.text()).find()) {
            String ck = obs.pageKey() + "|" + ctx.pageVisit;
            if (commitChecked.add(ck)) {
                ctx.evidence.record("TRUST-MISSING-TOTAL", "HEURISTIC", obs.pageKey(), chosen.element().descriptor(),
                        "No order total is visible before the commit step " + chosen.element().descriptor(),
                        Annotations.with(Map.of("pattern", ctx.journey.totalPattern(), "headings", obs.headings()),
                                Annotations.viewport(obs, List.of(chosen.element()), null)));
                return new Decision(Action.scroll(), Decision.SCRIPTED,
                        ctx.persona.name() + " looks for the order total before committing, but none is visible.", "TEMPLATE",
                        intent.id(), false, false, null, Map.of("lookingFor", "total"));
            }
            why += "; proceeds although no total is visible";
        }
        if (intent.id().equals(retryIntent)) {
            why = "Nothing visibly happened, so " + ctx.persona.name() + " tries " + chosen.element().descriptor() + " again";
        }
        boolean expectFeedback = intent.expectFeedback() || intent.expectPage() != null;
        return activate(chosen.element(), intent.id(), why, expectFeedback, meta, ctx, false);
    }

    private Decision fillForm(Intent intent, RunContext ctx) {
        PageObservation obs = ctx.observation;
        if (form == null || !form.pageKey.equals(obs.pageKey()) || form.visit != ctx.pageVisit) {
            form = new FormState(obs.pageKey(), ctx.pageVisit);
        }
        List<Element> fields = obs.elements().stream()
                .filter(e -> e.isFormField() && e.formId() != null && !"submit".equals(e.type()) && !"button".equals(e.type())
                        && !"hidden".equals(e.type()))
                .toList();
        if (!form.analyzed) {
            form.analyzed = true;
            Decision abandon = analyzeForm(fields, ctx);
            if (abandon != null) {
                return abandon;
            }
        }
        Set<String> radioGroups = new HashSet<>();
        for (Element f : fields) {
            String key = fieldKey(f);
            if ("radio".equals(f.type())) {
                String group = f.nameAttr() == null ? key : f.nameAttr();
                if (!radioGroups.add(group)) {
                    continue;
                }
                boolean anyChecked = fields.stream().anyMatch(o -> "radio".equals(o.type()) && group.equals(o.nameAttr())
                        && Boolean.TRUE.equals(o.checked()));
                if (anyChecked || !f.required()) {
                    continue;
                }
                return fieldToggle(f, key, intent, ctx, "Selects the required option " + f.descriptor());
            }
            if ("checkbox".equals(f.type())) {
                if (f.required() && !Boolean.TRUE.equals(f.checked()) && !form.filled.contains(key)) {
                    return fieldToggle(f, key, intent, ctx, "Ticks the required checkbox " + f.descriptor());
                }
                continue;
            }
            if (form.filled.contains(key) && !form.refill.contains(key)) {
                continue;
            }
            if (f.hasValue() && !form.refill.contains(key)) {
                form.filled.add(key);
                continue;
            }
            String dk = dataKeyFor(f, ctx.journey);
            boolean essential = dk != null && ctx.journey.essentialData() != null && ctx.journey.essentialData().contains(dk);
            if (!f.required() && !(dk != null && (essential || ctx.persona.behaviour().fillsOptionalFields()))) {
                continue;
            }
            if (dk != null) {
                form.dataKeyOf.put(key, dk);
            }
            String value = dk != null ? valueFor(dk, ctx) : ctx.journey.fillerText();
            String why = dk != null ? "Fills " + label(f) + " with synthetic test data (" + dk + ")"
                    : "Required field " + label(f) + " is not needed for this task; enters a placeholder answer";
            if (form.refill.contains(key)) {
                why = "Changes " + label(f) + " to the next synthetic alternative after the validation error";
            }
            if ("select".equals(f.tag())) {
                String option = chooseOption(f.options(), dk != null ? value : null);
                if (option == null) {
                    continue;
                }
                return fieldInput(f, key, Action.select(f.ref(), dk, option), intent, ctx, why);
            }
            return fieldInput(f, key, Action.fill(f.ref(), dk, value), intent, ctx, why);
        }
        // Everything filled: submit. Attempts are counted when a submit actually executes (see onResult).
        if (form.submitAttempts >= 3) {
            return abandon("Submitting the form had no visible effect after 3 attempts.", false);
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("submit", true);
        Optional<Element> focused = obs.focused();
        if (ctx.persona.behaviour().submitWithEnter() && focused.isPresent() && focused.get().isTextEntry()
                && !"textarea".equals(focused.get().tag())) {
            meta.put("candidateName", "Enter key");
            return new Decision(Action.pressOn(focused.get().ref(), "Enter"), Decision.SCRIPTED,
                    ctx.persona.name() + " presses Enter to submit the form.", "TEMPLATE", intent.id(), true, true,
                    focused.get().descriptor(), meta);
        }
        List<Candidate> cands = candidates(intent.id(), intent.submitTargets(), ctx);
        if (cands.isEmpty()) {
            return abandon("Could not find a way to submit the form on '" + obs.pageKey() + "'.", true);
        }
        Candidate chosen = choose(cands, obs.pageKey() + "|" + ctx.pageVisit + "|" + intent.id(), ctx);
        meta.put("candidateName", chosen.element().name());
        return activate(chosen.element(), intent.id(), ctx.persona.name() + " submits the form", true, meta, ctx, true);
    }

    private Decision analyzeForm(List<Element> fields, RunContext ctx) {
        List<String> unnecessary = new ArrayList<>();
        List<Element> unnecessaryElements = new ArrayList<>();
        for (Element f : fields) {
            if (!f.required() || "checkbox".equals(f.type()) || "radio".equals(f.type())) {
                continue;
            }
            String dk = dataKeyFor(f, ctx.journey);
            boolean essential = dk != null && ctx.journey.essentialData() != null && ctx.journey.essentialData().contains(dk);
            if (!essential) {
                unnecessary.add(label(f));
                unnecessaryElements.add(f);
            }
        }
        if (!unnecessary.isEmpty()) {
            ctx.evidence.record("FR-07", "MEASURED", ctx.pageKey(), String.join(", ", unnecessary),
                    unnecessary.size() + " required field(s) are not needed for \"" + ctx.journey.goal() + "\": "
                            + String.join(", ", unnecessary),
                    Annotations.with(Map.of("fields", unnecessary, "essentialData", ctx.journey.essentialData() == null ? List.of()
                            : ctx.journey.essentialData()), Annotations.viewport(ctx.observation, unnecessaryElements, null)));
            int limit = ctx.persona.behaviour().abandonAfterUnnecessaryFields();
            if (limit > 0 && unnecessary.size() >= limit) {
                return abandon(ctx.persona.name() + " gives up: " + unnecessary.size()
                        + " required fields have nothing to do with the task (" + String.join(", ", unnecessary) + ").", false);
            }
        }
        return null;
    }

    private Decision handleSubmitResult(RunContext ctx) {
        PageObservation obs = ctx.observation;
        List<String> newText = ctx.lastResult == null ? List.of() : ctx.lastResult.newText();
        List<String> errors = new ArrayList<>(newText.stream().filter(t -> ERROR_TEXT.matcher(t).find()).toList());
        if (errors.isEmpty()) {
            errors.addAll(obs.alerts().stream().filter(t -> ERROR_TEXT.matcher(t).find()).toList());
        }
        List<Element> invalid = obs.elements().stream().filter(Element::invalid).toList();
        if (errors.isEmpty() && invalid.isEmpty()) {
            return null;
        }
        form.validationErrors++;
        ctx.evidence.record("FR-03", "MEASURED", obs.pageKey(), "form on " + obs.pageKey(),
                "Validation stopped the form (attempt " + form.validationErrors + "): " + String.join(" | ", errors),
                Annotations.with(Map.of("attempt", form.validationErrors, "messages", errors, "invalidFields",
                        invalid.stream().map(Element::descriptor).toList()), Annotations.viewport(obs, invalid, null)));
        boolean associated = invalid.stream().anyMatch(e -> e.describedBy() != null && !e.describedBy().isBlank());
        boolean generic = !errors.isEmpty() && errors.stream().allMatch(m -> GENERIC_ERROR.matcher(m.trim()).matches());
        if ((!associated || generic) && once("FR-04|" + obs.pageKey() + "|" + String.join("|", errors))) {
            ctx.evidence.record("FR-04", "HEURISTIC", obs.pageKey(), "form on " + obs.pageKey(),
                    "Validation message " + (errors.isEmpty() ? "(none visible)" : "\"" + String.join(" / ", errors) + "\"")
                            + (generic ? " does not say what is wrong" : "")
                            + (!associated ? (generic ? " and" : "") + " is not linked to the field that needs fixing" : ""),
                    Annotations.with(Map.of("messages", errors, "generic", generic, "associatedWithField", associated),
                            Annotations.viewport(obs, invalid, null)));
        }
        int limit = ctx.persona.behaviour().abandonAfterValidationErrors();
        if (limit > 0 && form.validationErrors >= limit) {
            return abandon(ctx.persona.name() + " gives up after " + form.validationErrors + " validation errors.", false);
        }
        List<String> toChange = new ArrayList<>();
        List<Element> pool = invalid.isEmpty()
                ? obs.elements().stream().filter(e -> e.isFormField() && form.filled.contains(fieldKey(e))).toList()
                : invalid;
        for (Element e : pool) {
            String key = fieldKey(e);
            String dk = form.dataKeyOf.getOrDefault(key, dataKeyFor(e, ctx.journey));
            if (dk == null) {
                continue;
            }
            int next = form.alt.getOrDefault(dk, 0) + 1;
            if (next < ctx.data.getOrDefault(dk, List.of()).size()) {
                toChange.add(key);
            }
        }
        if (toChange.isEmpty()) {
            return abandon(ctx.persona.name() + " cannot work out how to fix the form: "
                    + (errors.isEmpty() ? "no message shown" : String.join(" | ", errors)), false);
        }
        Set<String> advanced = new HashSet<>();
        for (String key : toChange) {
            String dk = form.dataKeyOf.get(key);
            if (dk != null && advanced.add(dk)) {
                form.alt.merge(dk, 1, Integer::sum);
            }
            form.refill.add(key);
            form.filled.remove(key);
        }
        return null;
    }

    // ---- building decisions ------------------------------------------------------------------------------------

    private Decision activate(Element el, String intentId, String why, boolean expectFeedback, Map<String, Object> meta,
            RunContext ctx, boolean submit) {
        if (ctx.persona.keyboardOnly()) {
            if (!el.focused()) {
                Map<String, Object> m = new LinkedHashMap<>(meta);
                m.remove("submit");
                return new Decision(Action.focusUntil(el.ref(), ctx.persona.behaviour().maxTabPresses()), Decision.SCRIPTED,
                        why + ". Presses Tab until " + el.descriptor() + " has focus.", "TEMPLATE", intentId, false, false,
                        el.descriptor(), m);
            }
            String key = "checkbox".equals(el.type()) || "radio".equals(el.type()) ? "Space" : "Enter";
            return new Decision(Action.pressOn(el.ref(), key), Decision.SCRIPTED,
                    why + ". Presses " + key + " on " + el.descriptor() + ".", "TEMPLATE", intentId, expectFeedback, true,
                    el.descriptor(), meta);
        }
        return new Decision(Action.click(el.ref()), Decision.SCRIPTED, why + ": " + el.descriptor() + ".", "TEMPLATE", intentId,
                expectFeedback, true, el.descriptor(), meta);
    }

    private Decision fieldInput(Element f, String key, Action action, Intent intent, RunContext ctx, String why) {
        Map<String, Object> meta = Map.of("fieldKey", key);
        if (ctx.persona.keyboardOnly() && !f.focused()) {
            return new Decision(Action.focusUntil(f.ref(), ctx.persona.behaviour().maxTabPresses()), Decision.SCRIPTED,
                    "Presses Tab until " + label(f) + " has focus.", "TEMPLATE", intent.id(), false, false, f.descriptor(),
                    Map.of());
        }
        return new Decision(action, Decision.SCRIPTED, why + ".", "TEMPLATE", intent.id(), false, false, f.descriptor(), meta);
    }

    private Decision fieldToggle(Element f, String key, Intent intent, RunContext ctx, String why) {
        if (ctx.persona.keyboardOnly()) {
            if (!f.focused()) {
                return new Decision(Action.focusUntil(f.ref(), ctx.persona.behaviour().maxTabPresses()), Decision.SCRIPTED,
                        "Presses Tab until " + f.descriptor() + " has focus.", "TEMPLATE", intent.id(), false, false,
                        f.descriptor(), Map.of());
            }
            return new Decision(Action.pressOn(f.ref(), "Space"), Decision.SCRIPTED, why + " with Space.", "TEMPLATE",
                    intent.id(), false, false, f.descriptor(), Map.of("fieldKey", key));
        }
        return new Decision(Action.check(f.ref()), Decision.SCRIPTED, why + ".", "TEMPLATE", intent.id(), false, false,
                f.descriptor(), Map.of("fieldKey", key));
    }

    static Decision abandon(String reason, boolean stuck) {
        Map<String, Object> meta = new LinkedHashMap<>();
        if (stuck) {
            meta.put("stuck", true);
        }
        return new Decision(Action.abandon(reason), Decision.RULE, reason, "TEMPLATE", null, false, false, null, meta);
    }

    // ---- candidate resolution ----------------------------------------------------------------------------------

    List<Candidate> candidates(String intentId, List<Target> targets, RunContext ctx) {
        PageObservation obs = ctx.observation;
        List<Candidate> out = new ArrayList<>();
        Set<String> hrefs = new HashSet<>();
        List<Element> els = obs.elements();
        for (int i = 0; i < els.size(); i++) {
            Element e = els.get(i);
            if (!e.visible() || !e.enabled()) {
                continue;
            }
            int ti = matchTarget(e, targets);
            if (ti < 0) {
                continue;
            }
            if (misleading.contains(intentId + "|" + e.name())) {
                continue;
            }
            if (failuresByTarget.getOrDefault(e.descriptor(), 0) > ctx.persona.behaviour().maxRetriesPerElement()) {
                continue;
            }
            if (ActionValidator.forbiddenName(e, ctx.journey).isPresent()) {
                continue;
            }
            if (e.href() != null) {
                String abs = ActionValidator.resolve(obs.url(), e.href());
                if (abs == null || !ctx.guard.allows(abs) || !hrefs.add(abs.replaceAll("#.*$", ""))) {
                    continue;
                }
            }
            out.add(new Candidate(e, ti, i));
        }
        return out;
    }

    /** Index of the first matching target, or -1. Matches role + accessible name; falls back to href/test id/text. */
    static int matchTarget(Element e, List<Target> targets) {
        for (int t = 0; t < targets.size(); t++) {
            Target target = targets.get(t);
            if (target.roles() != null && !target.roles().contains(e.role())) {
                continue;
            }
            Pattern p = Pattern.compile(target.namePattern());
            if (e.name() != null && !e.name().isBlank()) {
                if (p.matcher(e.name()).find()) {
                    return t;
                }
                continue;
            }
            // Sighted personas can still recognise an unlabeled icon control by its destination or visual cue.
            String fallback = String.join(" ", nz(e.href()).replaceAll("\\.html?.*$", ""), nz(e.testId()), nz(e.text()));
            if (p.matcher(fallback.replace('-', ' ')).find()) {
                return t;
            }
        }
        return -1;
    }

    private Candidate choose(List<Candidate> cands, String visitKey, RunContext ctx) {
        String preferred = preferredCandidate.get(visitKey);
        if (preferred != null) {
            for (Candidate c : cands) {
                if (preferred.equals(c.element().name())) {
                    return c;
                }
            }
        }
        Comparator<Candidate> order = "first-on-page".equals(ctx.persona.behaviour().ambiguityStrategy())
                ? Comparator.comparingInt(Candidate::domIndex)
                : Comparator.comparingInt(Candidate::targetIndex).thenComparingInt(Candidate::domIndex);
        Candidate c = cands.stream().min(order).orElseThrow();
        preferredCandidate.put(visitKey, c.element().name());
        return c;
    }

    /**
     * Rebuilds an ambiguous decision around a different candidate (chosen by the model). Returns null when the ref is
     * not one of the candidates the deterministic policy offered, so the model cannot widen the choice.
     */
    public Decision rechoose(RunContext ctx, Decision original, String chosenRef, String rationale) {
        Object cands = original.meta().get("candidates");
        boolean offered = cands instanceof List<?> l && l.stream().anyMatch(c -> c instanceof Map<?, ?> m && chosenRef.equals(m.get("ref")));
        Element el = ctx.observation.element(chosenRef).orElse(null);
        if (!offered || el == null || original.intentId() == null) {
            return null;
        }
        preferCandidate(ctx, original.intentId(), el.name());
        Map<String, Object> meta = new LinkedHashMap<>(original.meta());
        meta.put("candidateName", el.name());
        boolean submit = Boolean.TRUE.equals(meta.get("submit"));
        Intent intent = intent(ctx, original.intentId());
        boolean expect = submit || (intent != null && (intent.expectFeedback() || intent.expectPage() != null));
        return activate(el, original.intentId(), rationale, expect, meta, ctx, submit);
    }

    /** Lets the AI policy pin a model-chosen candidate for the current page visit. */
    void preferCandidate(RunContext ctx, String intentId, String candidateName) {
        preferredCandidate.put(ctx.pageKey() + "|" + ctx.pageVisit + "|" + intentId, candidateName);
    }

    Optional<String> pendingAmbiguityKey(RunContext ctx, String intentId) {
        String k = ctx.pageKey() + "|" + ctx.pageVisit + "|" + intentId;
        return Optional.ofNullable(preferredCandidate.get(k));
    }

    private void evaluatePendingExpectation(RunContext ctx) {
        if (pendingExpect == null) {
            return;
        }
        PendingExpect p = pendingExpect;
        pendingExpect = null;
        String now = ctx.pageKey();
        if (!now.equals(p.fromPage()) && !now.equals(p.expectedPage())) {
            misleading.add(p.intentId() + "|" + p.candidateName());
            ctx.evidence.record("FR-06", "MEASURED", p.fromPage(), "\"" + p.candidateName() + "\"",
                    "\"" + p.candidateName() + "\" led to '" + now + "' instead of '" + p.expectedPage()
                            + "'; the persona had to go back and try again",
                    Annotations.with(Map.of("expectedPage", p.expectedPage(), "actualPage", now, "intent", p.intentId()), p.annotation()));
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    static String dataKeyFor(Element f, JourneyDefinition journey) {
        if (journey.fieldMatchers() == null) {
            return null;
        }
        String hay = f.matchText();
        for (var entry : journey.fieldMatchers().entrySet()) {
            if (Pattern.compile(entry.getValue()).matcher(hay).find()) {
                return entry.getKey();
            }
        }
        return null;
    }

    private String valueFor(String dataKey, RunContext ctx) {
        List<String> values = ctx.data.getOrDefault(dataKey, List.of());
        if (values.isEmpty()) {
            return ctx.journey.fillerText();
        }
        int idx = form == null ? 0 : Math.min(form.alt.getOrDefault(dataKey, 0), values.size() - 1);
        return values.get(idx);
    }

    static String chooseOption(List<String> options, String wanted) {
        if (options == null || options.isEmpty()) {
            return null;
        }
        if (wanted != null) {
            for (String o : options) {
                if (o.equalsIgnoreCase(wanted)) {
                    return o;
                }
            }
            for (String o : options) {
                if (o.toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT))) {
                    return o;
                }
            }
        }
        // First real option (skip an empty placeholder option and prompts like "Choose…").
        for (int i = 1; i < options.size(); i++) {
            if (!options.get(i).isBlank()) {
                return options.get(i);
            }
        }
        return null;
    }

    static String fieldKey(Element e) {
        if (e.nameAttr() != null && !e.nameAttr().isBlank()) {
            return e.nameAttr() + ("radio".equals(e.type()) ? ":" + e.name() : "");
        }
        return e.id() != null ? e.id() : e.name();
    }

    private static String label(Element f) {
        String l = f.name() != null && !f.name().isBlank() ? f.name() : (f.nameAttr() == null ? f.ref() : f.nameAttr());
        return "\"" + l + "\"";
    }

    private Intent intent(RunContext ctx, String id) {
        return ctx.journey.plan().stream().filter(i -> i.id().equals(id)).findFirst().orElse(null);
    }

    private boolean once(String key) {
        return recordedOnce.add(key);
    }

    private static String lowerFirst(String s) {
        return s == null || s.isEmpty() ? "" : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
