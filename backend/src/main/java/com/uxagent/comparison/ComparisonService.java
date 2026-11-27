package com.uxagent.comparison;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.uxagent.common.ApiErrors;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.evaluation.EvaluationStore.Evaluation;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Finding;

/**
 * Compares two evaluations by stable finding fingerprints. A finding counts as FIXED only when the target evaluation
 * actually visited the page(s) where it was seen; otherwise it is NOT_RE_OBSERVED (no false "fixed" claims).
 * Findings a reviewer rejected or marked duplicate are excluded from both sides.
 */
@Service
public class ComparisonService {

    public record Item(String status, String fingerprint, String ruleId, String title, String severity, String journeyKey,
            List<String> pages, Finding base, Finding target) {
    }

    private static final Set<String> EXCLUDED = Set.of("REJECTED", "DUPLICATE");

    private final EvaluationStore store;
    private final FindingStore findings;

    public ComparisonService(EvaluationStore store, FindingStore findings) {
        this.store = store;
        this.findings = findings;
    }

    public Map<String, Object> compare(UUID baseId, UUID targetId) {
        Evaluation base = store.findEvaluation(baseId).orElseThrow(() -> ApiErrors.notFound("Base evaluation"));
        Evaluation target = store.findEvaluation(targetId).orElseThrow(() -> ApiErrors.notFound("Target evaluation"));
        if (!"READY".equals(base.findingsStatus()) || !"READY".equals(target.findingsStatus())) {
            throw ApiErrors.conflict("Both evaluations must have finished with findings READY");
        }
        Map<String, Finding> baseByFp = index(findings.list(baseId, null));
        Map<String, Finding> targetByFp = index(findings.list(targetId, null));
        Map<String, Set<String>> visitedInTarget = visitedPages(targetId);
        Set<String> commonJourneys = new HashSet<>(base.journeyKeys());
        commonJourneys.retainAll(target.journeyKeys());

        List<Item> items = new ArrayList<>();
        Set<String> all = new HashSet<>(baseByFp.keySet());
        all.addAll(targetByFp.keySet());
        for (String fp : all) {
            Finding b = baseByFp.get(fp);
            Finding t = targetByFp.get(fp);
            Finding any = b != null ? b : t;
            if (!commonJourneys.contains(any.journeyKey())) {
                continue;
            }
            List<String> pages = pages(any);
            String status;
            if (b != null && t != null) {
                status = "PERSISTENT";
            } else if (t != null) {
                status = "NEW";
            } else {
                // Fixed only if a persona that saw it in the base evaluation revisited the same pages in the target.
                boolean revisited = !pages.isEmpty() && b.personasAffected().stream().anyMatch(p ->
                        visitedInTarget.getOrDefault(b.journeyKey() + "|" + p, Set.of()).containsAll(pages));
                status = revisited ? "FIXED" : "NOT_RE_OBSERVED";
            }
            items.add(new Item(status, fp, any.ruleId(), any.title(), any.severity(), any.journeyKey(), pages, b, t));
        }
        items.sort(Comparator.comparing((Item i) -> order(i.status())).thenComparing(i -> -weight(i.severity())).thenComparing(Item::title));
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String s : List.of("NEW", "PERSISTENT", "FIXED", "NOT_RE_OBSERVED")) {
            counts.put(s, items.stream().filter(i -> i.status().equals(s)).count());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("base", Map.of("id", base.id(), "targetVersionId", base.targetVersionId(), "createdAt", base.createdAt()));
        out.put("target", Map.of("id", target.id(), "targetVersionId", target.targetVersionId(), "createdAt", target.createdAt()));
        out.put("journeys", commonJourneys);
        out.put("counts", counts);
        out.put("items", items);
        out.put("note", "Matched by fingerprint (rule + journey + page/element). Rejected and duplicate findings are excluded. "
                + "FIXED requires the page to have been visited again; otherwise NOT_RE_OBSERVED.");
        return out;
    }

    private Map<String, Finding> index(List<Finding> list) {
        Map<String, Finding> m = new HashMap<>();
        list.stream().filter(f -> !EXCLUDED.contains(f.status())).forEach(f -> m.put(f.fingerprint(), f));
        return m;
    }

    private Map<String, Set<String>> visitedPages(UUID evaluationId) {
        Map<UUID, String> keyOfRun = new HashMap<>();
        store.runsOf(evaluationId).forEach(r -> keyOfRun.put(r.id(), r.journeyKey() + "|" + r.personaKey()));
        Map<String, Set<String>> out = new HashMap<>();
        for (EvaluationStore.Step s : store.stepsOfEvaluation(evaluationId)) {
            if (s.pageKey() != null) {
                out.computeIfAbsent(keyOfRun.get(s.runId()), k -> new HashSet<>()).add(s.pageKey());
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<String> pages(Finding f) {
        Object p = f.scoreBreakdown().get("pages");
        if (p instanceof List<?> l && !l.isEmpty()) {
            return l.stream().map(String::valueOf).toList();
        }
        return f.pageKey() == null ? List.of() : List.of(f.pageKey());
    }

    private static int order(String status) {
        return switch (status) {
            case "NEW" -> 0;
            case "PERSISTENT" -> 1;
            case "FIXED" -> 2;
            default -> 3;
        };
    }

    private static int weight(String severity) {
        return switch (severity) {
            case "CRITICAL" -> 4;
            case "HIGH" -> 3;
            case "MEDIUM" -> 2;
            default -> 1;
        };
    }
}
