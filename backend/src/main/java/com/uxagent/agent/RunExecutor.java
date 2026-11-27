package com.uxagent.agent;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.uxagent.artifacts.ArtifactStore;
import com.uxagent.browser.Action;
import com.uxagent.browser.ActionResult;
import com.uxagent.browser.BrowserSession;
import com.uxagent.browser.OriginGuard;
import com.uxagent.browser.PageObservation;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.JourneyDefinition.Predicate;
import com.uxagent.catalog.PersonaDefinition;
import com.uxagent.config.AgentProperties;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.evaluation.EvaluationStore.Artifact;
import com.uxagent.evaluation.EvaluationStore.RunStatus;
import com.uxagent.target.TargetService.TargetVersion;

/**
 * The bounded run loop: observe → check milestones/success → decide → validate → execute → record. Every step is
 * persisted immediately with its screenshot, so a crash or cancellation never loses earlier evidence.
 */
@Component
public class RunExecutor {

    private static final Logger log = LoggerFactory.getLogger(RunExecutor.class);

    public record RunSpec(UUID evaluationId, UUID runId, PersonaDefinition persona, JourneyDefinition journey, TargetVersion target) {
    }

    public record RunOutcome(RunStatus status, String detail, String errorCode) {
    }

    /** Per-run AI usage counters, filled by AI components through the context. */
    public interface UsageReporter {
        int llmCalls();

        int fallbacks();

        int tokensIn();

        int tokensOut();
    }

    private final EvaluationStore store;
    private final ArtifactStore artifacts;
    private final ArrivalAnalysis arrival;
    private final AgentProperties props;
    private final com.uxagent.target.TargetPolicy targetPolicy;

    public RunExecutor(EvaluationStore store, ArtifactStore artifacts, ArrivalAnalysis arrival, AgentProperties props,
            com.uxagent.target.TargetPolicy targetPolicy) {
        this.store = store;
        this.artifacts = artifacts;
        this.arrival = arrival;
        this.props = props;
        this.targetPolicy = targetPolicy;
    }

    static final Pattern CHALLENGE = Pattern.compile(
            "(?i)(verify (that )?you are (a )?human|are you a robot|complete the captcha|recaptcha|hcaptcha|checking your browser|"
                    + "unusual traffic from your|press (and|&) hold|attention required! \\| cloudflare|just a moment\\.\\.\\.)");

    /** Joins the target base URL and a start path without producing "//" or escaping to another origin. */
    public static String startUrl(String baseUrl, String startPath) {
        String path = startPath == null || startPath.isBlank() ? "" : startPath.trim();
        if (path.startsWith("/")) {
            path = path.substring(1);
        }
        java.net.URI base = java.net.URI.create(baseUrl);
        java.net.URI resolved = base.resolve(path);
        if (!OriginGuard.originOf(resolved.toString()).equals(OriginGuard.originOf(baseUrl))) {
            throw new IllegalArgumentException("Start page must stay on the target site");
        }
        return resolved.toString();
    }

    public RunOutcome execute(RunSpec spec, ActionPolicy policy, PageReflector reflector, UsageReporter usage,
            BooleanSupplier cancelled) {
        UUID runId = spec.runId();
        store.markRunStarted(runId);
        OriginGuard guard = new OriginGuard(spec.target().allowedOrigins());
        Map<String, List<String>> data = resolveData(spec.journey(), runId);
        int[] currentSeq = {0};
        RunContext.EvidenceSink sink = (type, tier, pageKey, target, summary, d) -> {
            UUID artifactId = d != null && d.get("artifactId") != null ? UUID.fromString(d.get("artifactId").toString()) : null;
            return store.insertObservation(new EvaluationStore.NewObservation(runId, currentSeq[0], type, tier, pageKey, target,
                    summary, d == null ? Map.of() : d, artifactId));
        };
        RunContext ctx = new RunContext(spec.evaluationId(), runId, spec.persona(), spec.journey(), data, guard, sink);
        Instant deadline = Instant.now().plus(props.runTimeout());
        int budget = spec.persona().behaviour().stepBudget();
        Set<String> scannedStates = new HashSet<>();

        BrowserSession.Options options = new BrowserSession.Options(props.headless(), props.actionTimeout(), props.navigationTimeout());
        boolean external = spec.target().external();
        try (BrowserSession session = external
                ? BrowserSession.open(spec.persona(), guard, url -> BrowserSession.pageKey(spec.target().baseUrl(), url), options,
                        targetPolicy::isPublicHost)
                : BrowserSession.open(spec.persona(), guard, url -> BrowserSession.pageKey(spec.target().baseUrl(), url), options)) {

            // Step 1: open the journey's start page.
            String startUrl = startUrl(spec.target().baseUrl(), spec.journey().startPath());
            long t0 = System.currentTimeMillis();
            OffsetDateTime started = now();
            ctx.seq = currentSeq[0] = 1;
            String navError = null;
            try {
                session.navigate(startUrl);
            } catch (RuntimeException e) {
                navError = e.getMessage();
            }
            UUID shot = screenshot(session, spec, 1, "open");
            store.insertStep(new EvaluationStore.NewStep(runId, 1, started, (int) (System.currentTimeMillis() - t0), session.currentUrl(),
                    BrowserSession.pageKey(spec.target().baseUrl(), session.currentUrl()), "OPEN",
                    Map.of("url", startUrl), "SYSTEM", "Opens the journey start page.", "TEMPLATE",
                    navError == null ? "OK" : "FAILED", navError, Map.of(), shot));
            if (navError != null) {
                return finish(ctx, usage, RunStatus.ERROR, "Target unreachable: " + navError, "TARGET_UNREACHABLE");
            }

            while (true) {
                if (cancelled.getAsBoolean()) {
                    return finishWithEnd(ctx, session, spec, usage, RunStatus.CANCELLED, "Cancelled by user", null);
                }
                if (Instant.now().isAfter(deadline)) {
                    record(ctx, "FR-09", "MEASURED", null, "Run time limit of " + props.runTimeout().toSeconds() + " s reached",
                            Map.of("limitSeconds", props.runTimeout().toSeconds()));
                    return finishWithEnd(ctx, session, spec, usage, RunStatus.TIMED_OUT, "Run time limit reached", "RUN_TIMEOUT");
                }

                PageObservation obs = session.observe();
                // Evidence found now belongs to the upcoming step, whose screenshot shows this page state.
                currentSeq[0] = ctx.seq + 1;
                boolean arrived = ctx.observation == null || !obs.pageKey().equals(ctx.observation.pageKey())
                        || !samePath(obs.url(), ctx.observation.url());
                ctx.previousObservation = ctx.observation;
                ctx.observation = obs;
                if (arrived) {
                    ctx.pageVisit++;
                    boolean firstVisit = ctx.visitedPages.add(obs.pageKey());
                    if (firstVisit) {
                        onFirstVisit(ctx, session, spec, reflector, scannedStates);
                        obs = session.observe();
                        ctx.observation = obs;
                    }
                    arrival.stateChecks(ctx, session);
                    if (external && CHALLENGE.matcher(obs.text() + " " + obs.title()).find()) {
                        record(ctx, "SITE-BLOCKED", "MEASURED", obs.pageKey(), "The site showed an automation check", Map.of("title", String.valueOf(obs.title())));
                        return finishWithEnd(ctx, session, spec, usage, RunStatus.FAILED,
                                "The site showed a CAPTCHA or bot-protection page. It was not bypassed, so this journey could not be tested.", "SITE_BLOCKED");
                    }
                }
                // Re-scan when validation errors appear on a page (new page state).
                if (!obs.alerts().isEmpty() && scannedStates.add(obs.pageKey() + "#errors")) {
                    var errorShot = arrival.fullPage(ctx, session, ctx.seq + 1, obs.pageKey() + "-errors");
                    arrival.axeScan(ctx, session, obs.pageKey() + "-errors", ctx.seq, errorShot);
                    obs = session.observe();
                    ctx.observation = obs;
                }

                updateMilestones(ctx, session);
                store.updateRunProgress(runId, ctx.seq, highestMilestone(ctx), usage.llmCalls(), usage.fallbacks(),
                        usage.tokensIn(), usage.tokensOut());
                if (holds(spec.journey().success(), obs, session)) {
                    return finishWithEnd(ctx, session, spec, usage, RunStatus.SUCCEEDED,
                            "Reached success state (" + spec.journey().milestones().get(spec.journey().milestones().size() - 1).name() + ")",
                            null);
                }
                if (ctx.seq - 1 >= budget) {
                    record(ctx, "FR-09", "MEASURED", null,
                            spec.persona().name() + " reached the configured step budget (" + budget + " actions) without finishing",
                            Map.of("stepBudget", budget, "highestMilestone", highestMilestone(ctx)));
                    return finishWithEnd(ctx, session, spec, usage, RunStatus.ABANDONED, "Step budget exhausted", null);
                }

                int seq = ++ctx.seq;
                currentSeq[0] = seq;
                OffsetDateTime stepStart = now();
                UUID stepShot = screenshot(session, spec, seq, "step");
                Decision decision = policy.decide(ctx);
                ctx.lastDecision = decision;
                Optional<String> rejection = ActionValidator.validate(decision.action(), obs, spec.persona(), spec.journey(), data, guard);
                if (rejection.isEmpty() && external) {
                    rejection = ActionValidator.externalRestrictions(decision.action(), obs);
                }

                if (decision.action().type() == Action.Type.DONE) {
                    insertStep(ctx, seq, stepStart, 0, decision, "OK", null, Map.of(), stepShot);
                    return finishWithEnd(ctx, session, spec, usage, RunStatus.SUCCEEDED, decision.rationale(), null);
                }
                if (decision.action().type() == Action.Type.ABANDON && Boolean.TRUE.equals(decision.meta().get("toolFailure"))) {
                    insertStep(ctx, seq, stepStart, 0, decision, "OK", null, Map.of(), stepShot);
                    return finishWithEnd(ctx, session, spec, usage, RunStatus.FAILED, decision.rationale(), "TOOL_LIMITATION");
                }
                if (decision.action().type() == Action.Type.ABANDON) {
                    insertStep(ctx, seq, stepStart, 0, decision, "OK", null, Map.of(), stepShot);
                    if (decision.stuck()) {
                        record(ctx, "FR-05", "MEASURED", obs.pageKey(),
                                "Dead end: no available control on '" + obs.pageKey() + "' leads toward the goal", Map.of("reason",
                                        decision.rationale()));
                    }
                    record(ctx, "FR-09", "MEASURED", obs.pageKey(), "Persona abandoned the journey: " + decision.rationale(),
                            Map.of("reason", decision.rationale(), "highestMilestone", highestMilestone(ctx)));
                    return finishWithEnd(ctx, session, spec, usage, RunStatus.ABANDONED, decision.rationale(), null);
                }
                if (rejection.isPresent()) {
                    ActionResult blocked = ActionResult.blocked(rejection.get());
                    insertStep(ctx, seq, stepStart, 0, decision, "BLOCKED", rejection.get(), signals(blocked, decision, obs), stepShot);
                    policy.onResult(decision, blocked, ctx);
                    ctx.lastResult = blocked;
                    continue;
                }
                int blockedBefore = session.blockedRequests().size();
                ActionResult result = session.execute(decision.action(), obs, spec.persona().keyboardOnly(),
                        decision.expectFeedback(), spec.persona().behaviour().feedbackWaitMs());
                List<String> newlyBlocked = session.blockedRequests().subList(blockedBefore, session.blockedRequests().size());
                if (!newlyBlocked.isEmpty()) {
                    record(ctx, "SEC-BLOCKED-REQUEST", "MEASURED", obs.pageKey(), null,
                            "Blocked " + newlyBlocked.size() + " request(s) to non-allowed origins", Map.of("urls", List.copyOf(newlyBlocked)));
                }
                if (session.leftTarget()) {
                    String left = session.returnToTarget();
                    record(ctx, "SEC-BLOCKED-NAVIGATION", "MEASURED", obs.pageKey(), decision.targetDescriptor(),
                            "The browser tried to leave the allowed site (" + left + ") and was returned to the target", Map.of("url", String.valueOf(left)));
                }
                Map<String, Object> sig = signals(result, decision, obs);
                insertStep(ctx, seq, stepStart, result.durationMs(), decision, result.outcome().name(), result.detail(), sig, stepShot);
                if (decision.action().type() == Action.Type.FOCUS_NEXT_UNTIL && result.outcome() == ActionResult.Outcome.FAILED) {
                    record(ctx, "KBD-UNREACHABLE", "MEASURED", obs.pageKey(), decision.targetDescriptor(),
                            "Could not reach " + decision.targetDescriptor() + " with the keyboard after "
                                    + result.keyboardTrace().size() + " Tab presses",
                            Annotations.with(Map.of("blocking", true, "presses", result.keyboardTrace().size()),
                                    Annotations.viewport(obs, obs.element(decision.action().ref()).stream().toList(), null)));
                }
                ctx.remember(new RunContext.StepSummary(seq, obs.pageKey(), decision.action().type().name(),
                        decision.targetDescriptor(), result.outcome().name(), decision.source()));
                policy.onResult(decision, result, ctx);
                ctx.lastResult = result;
            }
        } catch (RuntimeException e) {
            log.warn("Run {} failed: {}", runId, e.toString());
            return finish(ctx, usage, RunStatus.ERROR, "Browser or agent error: " + e.getMessage(), "AGENT_ERROR");
        }
    }

    private void onFirstVisit(RunContext ctx, BrowserSession session, RunSpec spec, PageReflector reflector, Set<String> scanned) {
        ArrivalAnalysis.PageShot shot = arrival.fullPage(ctx, session, ctx.seq + 1, ctx.pageKey());
        if (scanned.add(ctx.pageKey())) {
            arrival.axeScan(ctx, session, ctx.pageKey(), ctx.seq, shot);
        }
        arrival.formLabels(ctx, shot);
        if (spec.persona().keyboardOnly()) {
            arrival.keyboardProbe(ctx, session, ctx.seq, shot);
        }
        if (spec.persona().behaviour().languageLens()) {
            arrival.languageLens(ctx);
        }
        try {
            reflector.onPageArrival(ctx, ctx.seq);
        } catch (RuntimeException e) {
            log.warn("Page reflection failed: {}", e.getMessage());
        }
    }

    private void updateMilestones(RunContext ctx, BrowserSession session) {
        for (JourneyDefinition.Milestone m : ctx.journey.milestones()) {
            if (!ctx.reachedMilestones.contains(m.id()) && holds(m.reached(), ctx.observation, session)) {
                ctx.reachedMilestones.add(m.id());
            }
        }
    }

    static int highestMilestone(RunContext ctx) {
        List<JourneyDefinition.Milestone> ms = ctx.journey.milestones();
        int highest = 0;
        for (int i = 0; i < ms.size(); i++) {
            if (ctx.reachedMilestones.contains(ms.get(i).id())) {
                highest = i + 1;
            }
        }
        return highest;
    }

    static boolean holds(Predicate p, PageObservation obs, BrowserSession session) {
        if (p == null) {
            return false;
        }
        if (p.anyOf() != null && !p.anyOf().isEmpty()) {
            boolean any = p.anyOf().stream().anyMatch(q -> holds(q, obs, session));
            if (!any) {
                return false;
            }
        }
        if (p.pageKey() != null && !p.pageKey().equals(obs.pageKey())) {
            return false;
        }
        if (p.urlRegex() != null && !Pattern.compile(p.urlRegex()).matcher(obs.url()).find()) {
            return false;
        }
        if (p.textRegex() != null && !Pattern.compile(p.textRegex()).matcher(obs.text()).find()) {
            return false;
        }
        if (p.responseOk() != null && session.okResponses().stream().noneMatch(u -> u.contains(p.responseOk()))) {
            return false;
        }
        return p.selectorPresent() == null || session.selectorPresent(p.selectorPresent());
    }

    private RunOutcome finishWithEnd(RunContext ctx, BrowserSession session, RunSpec spec, UsageReporter usage, RunStatus status,
            String detail, String errorCode) {
        int seq = ++ctx.seq;
        UUID shot = screenshot(session, spec, seq, "end");
        String url = safeUrl(session);
        store.insertStep(new EvaluationStore.NewStep(ctx.runId, seq, now(), 0, url,
                BrowserSession.pageKey(spec.target().baseUrl(), url), "END", Map.of("status", status.name()), "SYSTEM",
                detail, "TEMPLATE", status.name(), detail, Map.of("milestonesReached", List.copyOf(ctx.reachedMilestones),
                        "consoleErrors", session.consoleErrors(), "events", session.events()), shot));
        return finish(ctx, usage, status, detail, errorCode);
    }

    private RunOutcome finish(RunContext ctx, UsageReporter usage, RunStatus status, String detail, String errorCode) {
        if (status != RunStatus.SUCCEEDED && ctx.journey != null) {
            int highest = highestMilestone(ctx);
            String reached = highest == 0 ? "none" : ctx.journey.milestones().get(highest - 1).name();
            record(ctx, "FR-10", "MEASURED", ctx.pageKey(), "journey " + ctx.journey.key(),
                    "Journey not completed (" + status + "); furthest milestone: " + reached + " (" + highest + "/"
                            + ctx.journey.milestones().size() + ")",
                    Map.of("status", status.name(), "highestMilestone", highest, "milestones", ctx.journey.milestones().size(),
                            "detail", detail == null ? "" : detail));
        }
        store.updateRunProgress(ctx.runId, ctx.seq, highestMilestone(ctx), usage.llmCalls(), usage.fallbacks(), usage.tokensIn(),
                usage.tokensOut());
        store.finishRun(ctx.runId, status, detail, errorCode, status == RunStatus.ERROR ? detail : null);
        return new RunOutcome(status, detail, errorCode);
    }

    private void insertStep(RunContext ctx, int seq, OffsetDateTime start, int durationMs, Decision d, String outcome, String detail,
            Map<String, Object> signals, UUID shot) {
        PageObservation obs = ctx.observation;
        Map<String, Object> args = new LinkedHashMap<>(d.action().maskedArgs());
        if (d.intentId() != null) {
            args.put("intent", d.intentId());
        }
        if (d.targetDescriptor() != null) {
            args.put("target", d.targetDescriptor());
        }
        String rationale = d.rationale();
        store.insertStep(new EvaluationStore.NewStep(ctx.runId, seq, start, durationMs, obs.url(), obs.pageKey(),
                d.action().type().name(), args, d.source(), rationale, d.rationaleSource(), outcome, detail, signals, shot));
    }

    private Map<String, Object> signals(ActionResult r, Decision d, PageObservation obs) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("feedback", r.feedback());
        if (r.feedbackKind() != null) s.put("feedbackKind", r.feedbackKind());
        if (r.feedbackLatencyMs() > 0) s.put("feedbackLatencyMs", r.feedbackLatencyMs());
        s.put("urlChanged", r.urlChanged());
        if (!r.newText().isEmpty()) s.put("newText", r.newText());
        if (!r.keyboardTrace().isEmpty()) s.put("keyboardTrace", r.keyboardTrace());
        s.put("viewport", Map.of("width", obs.viewportWidth(), "height", obs.viewportHeight()));
        if (d.action().ref() != null) {
            obs.element(d.action().ref()).ifPresent(el -> s.put("targetBox", Map.of("x", el.x(), "y", el.y(), "w", el.w(), "h", el.h())));
        }
        if (!d.meta().isEmpty()) {
            Map<String, Object> meta = new LinkedHashMap<>(d.meta());
            s.put("decision", meta);
        }
        return s;
    }

    private void record(RunContext ctx, String type, String tier, String pageKey, String summary, Map<String, Object> data) {
        record(ctx, type, tier, pageKey, null, summary, data);
    }

    private void record(RunContext ctx, String type, String tier, String pageKey, String target, String summary,
            Map<String, Object> data) {
        ctx.evidence.record(type, tier, pageKey, target, summary, data);
    }

    private UUID screenshot(BrowserSession session, RunSpec spec, int seq, String label) {
        try {
            byte[] bytes = session.screenshot();
            Artifact a = artifacts.save(spec.evaluationId(), spec.runId(), String.format("%03d-%s.jpg", seq, label), "SCREENSHOT",
                    "image/jpeg", bytes);
            return a.id();
        } catch (RuntimeException e) {
            log.warn("Screenshot failed for run {} step {}: {}", spec.runId(), seq, e.getMessage());
            return null;
        }
    }

    static Map<String, List<String>> resolveData(JourneyDefinition j, UUID runId) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        String token = runId.toString().substring(0, 8);
        if (j.testData() != null) {
            j.testData().forEach((k, values) -> {
                List<String> resolved = new ArrayList<>();
                values.forEach(v -> resolved.add(v.replace("{run}", token)));
                out.put(k, resolved);
            });
        }
        return out;
    }

    private static boolean samePath(String a, String b) {
        try {
            return java.net.URI.create(a).getPath().equals(java.net.URI.create(b).getPath());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String safeUrl(BrowserSession s) {
        try {
            return s.currentUrl();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }
}
