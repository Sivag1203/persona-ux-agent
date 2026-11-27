package com.uxagent.ai;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.uxagent.agent.AiUsage;
import com.uxagent.config.AiProperties;
import com.uxagent.evaluation.EvaluationService;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Evidence;
import com.uxagent.findings.FindingStore.Finding;

/**
 * After deterministic findings exist, asks the model (in batches of five) to explain the highest-priority findings in
 * plain language. Explanations must cite observation ids that belong to the finding; anything else is rejected. The
 * explanation is stored separately from the template text and labelled as AI inference in the UI and report.
 */
@Service
public class ExplanationService implements EvaluationService.FindingsEnricher {

    private static final int BATCH = 5;

    private final ModelGateway gateway;
    private final FindingStore findings;
    private final EvaluationStore store;
    private final AiProperties props;

    public ExplanationService(ModelGateway gateway, FindingStore findings, EvaluationStore store, AiProperties props) {
        this.gateway = gateway;
        this.findings = findings;
        this.store = store;
        this.props = props;
    }

    @Override
    public String enrich(UUID evaluationId) {
        var evaluation = store.findEvaluation(evaluationId).orElseThrow();
        if (!AiProperties.MODE_AI_GUIDED.equals(evaluation.mode()) || props.explainCallsPerEvaluation() == 0) {
            return null;
        }
        if (!gateway.available()) {
            return "AI explanations skipped: " + gateway.unavailableReason();
        }
        List<Finding> top = findings.list(evaluationId, null).stream().filter(f -> !"AI-NOTE".equals(f.ruleId()))
                .limit((long) BATCH * props.explainCallsPerEvaluation()).toList();
        AiUsage usage = new AiUsage();
        int explained = 0;
        String lastFailure = null;
        for (int i = 0; i < top.size(); i += BATCH) {
            List<Finding> batch = top.subList(i, Math.min(top.size(), i + BATCH));
            Map<String, Finding> byPublicId = new HashMap<>();
            Map<String, Set<Long>> allowedObs = new HashMap<>();
            List<Map<String, Object>> facts = new ArrayList<>();
            for (Finding f : batch) {
                List<Evidence> ev = findings.evidence(f.id()).stream().limit(4).toList();
                byPublicId.put(f.publicId(), f);
                allowedObs.put(f.publicId(), new HashSet<>(ev.stream().map(Evidence::observationId).toList()));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", f.publicId());
                m.put("title", f.title());
                m.put("rule", f.ruleId());
                m.put("severity", f.severity());
                m.put("personas", String.join(", ", f.personasAffected()));
                m.put("observations", ev.stream().map(e -> Map.<String, Object>of("id", e.observationId(), "persona", e.personaKey(),
                        "summary", truncate(e.summary(), 300))).toList());
                facts.add(m);
            }
            var result = gateway.call(new ModelGateway.CallSpec("FINDING_EXPLANATION", evaluationId, null, null, props.explainModel(),
                    Prompts.SYSTEM, Prompts.explanation(facts), usage, props.explainCallsPerEvaluation() + 1, 30),
                    Prompts.ExplanationReply.class, r -> {
                        if (r.explanations() == null || r.explanations().isEmpty()) {
                            return Optional.of("explanations must not be empty");
                        }
                        for (var x : r.explanations()) {
                            Set<Long> allowed = allowedObs.get(x.findingId());
                            if (allowed == null) {
                                return Optional.of("unknown findingId " + x.findingId());
                            }
                            if (x.citedObservationIds() == null || x.citedObservationIds().isEmpty()
                                    || !allowed.containsAll(x.citedObservationIds())) {
                                return Optional.of("finding " + x.findingId() + " must cite only its own observation ids " + allowed);
                            }
                            if (blank(x.explanation()) || blank(x.suggestedFix()) || x.explanation().length() > 1200) {
                                return Optional.of("finding " + x.findingId() + " needs an explanation and an expected behaviour");
                            }
                        }
                        return Optional.empty();
                    });
            if (!result.ok()) {
                lastFailure = result.failure();
                break;
            }
            for (var x : result.value().explanations()) {
                Finding f = byPublicId.get(x.findingId());
                Map<String, Object> stored = new LinkedHashMap<>();
                stored.put("userImpact", truncate(nz(x.userImpact()), 400));
                stored.put("explanation", truncate(x.explanation(), 1200));
                stored.put("suggestedFix", truncate(x.suggestedFix(), 600));
                stored.put("citedObservationIds", x.citedObservationIds());
                stored.put("model", result.model());
                stored.put("promptVersion", Prompts.VERSION);
                stored.put("generatedAt", OffsetDateTime.now().toString());
                findings.setAiExplanation(f.id(), stored);
                explained++;
            }
        }
        return "AI explanations for " + explained + " finding(s) using " + usage.llmCalls() + " call(s)"
                + (lastFailure == null ? "" : "; stopped: " + lastFailure);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String truncate(String s, int n) {
        return s == null || s.length() <= n ? s : s.substring(0, n) + "…";
    }
}
