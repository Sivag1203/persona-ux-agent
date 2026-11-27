package com.uxagent.findings;

import java.util.List;
import java.util.UUID;

import com.uxagent.evaluation.EvaluationStore;

/** Test access to package-private helpers. */
public final class FindingAggregatorAccess {

    private FindingAggregatorAccess() {
    }

    public static double confidence(String tier, int personas) {
        return FindingAggregator.confidence(tier, personas);
    }

    public static String ruleFor(EvaluationStore.Observation o, String runStatus) {
        var run = new EvaluationStore.Run(o.runId(), UUID.randomUUID(), "p", 1, "j", 1, runStatus, null, 0, 0, 0, 0, 0, 0, 0, null, null,
                null, null, null);
        return FindingAggregator.ruleFor(o, run);
    }

    public static String escalate(String rule, String severity, List<EvaluationStore.Observation> obs) {
        return FindingAggregator.escalate(rule, severity, obs);
    }
}
