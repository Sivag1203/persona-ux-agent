package com.uxagent.agent;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.uxagent.browser.ActionResult;
import com.uxagent.browser.OriginGuard;
import com.uxagent.browser.PageObservation;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.PersonaDefinition;

/** Mutable per-run state shared between the run loop and the policy. Confined to the run's worker thread. */
public final class RunContext {

    /** Persists an observation (evidence) for the current step. */
    public interface EvidenceSink {
        long record(String type, String tier, String pageKey, String targetDescriptor, String summary, Map<String, Object> data);
    }

    public record StepSummary(int seq, String pageKey, String action, String target, String outcome, String source) {
    }

    public final UUID evaluationId;
    public final UUID runId;
    public final PersonaDefinition persona;
    public final JourneyDefinition journey;
    public final Map<String, List<String>> data;
    public final OriginGuard guard;
    public final EvidenceSink evidence;
    public final Set<String> reachedMilestones = new LinkedHashSet<>();
    public final Set<String> visitedPages = new LinkedHashSet<>();
    public final Deque<StepSummary> history = new ArrayDeque<>();

    public PageObservation observation;
    public PageObservation previousObservation;
    public ActionResult lastResult;
    public Decision lastDecision;
    public int seq;
    public int pageVisit;

    public RunContext(UUID evaluationId, UUID runId, PersonaDefinition persona, JourneyDefinition journey,
            Map<String, List<String>> data, OriginGuard guard, EvidenceSink evidence) {
        this.evaluationId = evaluationId;
        this.runId = runId;
        this.persona = persona;
        this.journey = journey;
        this.data = data;
        this.guard = guard;
        this.evidence = evidence;
    }

    public String pageKey() {
        return observation == null ? null : observation.pageKey();
    }

    public void remember(StepSummary s) {
        history.addLast(s);
        while (history.size() > 8) {
            history.removeFirst();
        }
    }

    public boolean milestoneReached(String id) {
        return reachedMilestones.contains(id);
    }
}
