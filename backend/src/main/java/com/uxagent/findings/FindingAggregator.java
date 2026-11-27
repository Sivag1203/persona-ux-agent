package com.uxagent.findings;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.uxagent.catalog.CatalogService;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.evaluation.EvaluationStore.Observation;
import com.uxagent.evaluation.EvaluationStore.Run;
import com.uxagent.target.TargetService;

/**
 * Turns stored observations into deduplicated findings. Observation first, finding second: a finding cannot exist
 * without at least one evidence row. Severity, priority and confidence come from documented rules (see
 * docs/ARCHITECTURE.md §5.3), never from the model.
 */
@Service
public class FindingAggregator {

    /** Observation types that are recorded for audit but are not UX findings. */
    static final Set<String> NOT_FINDINGS = Set.of("SEC-BLOCKED-REQUEST", "SEC-BLOCKED-NAVIGATION", "SITE-BLOCKED", "A11Y-SCAN-ERROR",
            "AI-NOTE-REJECTED");

    private final EvaluationStore store;
    private final FindingStore findings;
    private final CatalogService catalog;
    private final TargetService targets;

    public FindingAggregator(EvaluationStore store, FindingStore findings, CatalogService catalog, TargetService targets) {
        this.store = store;
        this.findings = findings;
        this.catalog = catalog;
        this.targets = targets;
    }

    /** Suggested fix urgency from the documented priority score (P0 immediate … P3 low urgency). */
    public static String suggestedPriority(double score) {
        if (score >= 45) {
            return "P0";
        }
        if (score >= 34) {
            return "P1";
        }
        return score >= 24 ? "P2" : "P3";
    }

    record Group(String ruleId, String journeyKey, String scope, List<Observation> observations) {
    }

    public int aggregate(UUID evaluationId) {
        List<Run> runs = store.runsOf(evaluationId);
        Map<UUID, Run> runById = runs.stream().collect(Collectors.toMap(Run::id, r -> r));
        Set<String> personasInEvaluation = runs.stream().map(Run::personaKey).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, Group> groups = new LinkedHashMap<>();
        for (Observation o : store.observationsOfEvaluation(evaluationId)) {
            Run run = runById.get(o.runId());
            if (run == null || NOT_FINDINGS.contains(o.type())) {
                continue;
            }
            String rule = ruleFor(o, run);
            if (rule == null) {
                continue;
            }
            String scope = scope(rule, o);
            String key = rule + "|" + run.journeyKey() + "|" + scope;
            groups.computeIfAbsent(key, k -> new Group(rule, run.journeyKey(), scope, new ArrayList<>())).observations().add(o);
        }
        int created = 0;
        String appName = store.findEvaluation(evaluationId).flatMap(e -> targets.find(e.targetVersionId()))
                .map(TargetService.TargetVersion::appName).orElse("");
        for (Group g : groups.values()) {
            FindingStore.NewFinding nf = build(evaluationId, g, runById, personasInEvaluation, appName);
            long id = findings.insertIfAbsent(nf);
            // Same issue seen in an earlier run of the same application: mark as recurring and carry reviewer overrides,
            // so a rerun never silently replaces a human severity/priority decision with rule output.
            findings.previousOccurrence(nf.fingerprint(), nf.journeyKey(), appName, evaluationId).ifPresent(prev ->
                    findings.markRecurring(id, prev.id(), prev.severity(), prev.severityOverridden(), prev.priority(),
                            prev.priorityOverridden()));
            for (Observation o : g.observations()) {
                Run run = runById.get(o.runId());
                findings.addEvidence(id, o.id(), o.runId(), run.personaKey(), o.stepSeq());
            }
            created++;
        }
        return created;
    }

    /** Maps an observation to the rule it supports, or null when it should not become a finding. */
    static String ruleFor(Observation o, Run run) {
        String t = o.type();
        if (t.equals("FR-09") || t.equals("FR-05") || t.equals("FR-10")) {
            // Abandonment is a UX finding only when the persona gave up; errors, cancellations and timeouts are not.
            return "ABANDONED".equals(run.status()) ? "FR-10" : null;
        }
        return t;
    }

    static String scope(String rule, Observation o) {
        String page = o.pageKey() == null ? "" : o.pageKey();
        String target = o.targetDescriptor() == null ? "" : o.targetDescriptor().toLowerCase();
        if (rule.startsWith("AXE:")) {
            Object targets = o.data().get("normalizedTargets");
            String t = targets instanceof List<?> l && !l.isEmpty()
                    ? l.stream().map(String::valueOf).sorted().collect(Collectors.joining(","))
                    : page;
            return t;
        }
        return switch (rule) {
            case "KBD-FOCUS-NOT-VISIBLE" -> "site";
            case "FR-10" -> "journey";
            case "FR-11" -> target;
            case "FR-03", "FR-04", "FR-05", "FR-07", "KBD-REFLOW", "KBD-TRAP", "TRUST-MISSING-TOTAL", "LANG-UNCLEAR-WORDING",
                    "A11Y-PLACEHOLDER-LABEL" -> page;
            case "AI-NOTE" -> page + "|" + String.valueOf(o.data().get("issueType"));
            default -> page + "|" + target;
        };
    }

    FindingStore.NewFinding build(UUID evaluationId, Group g, Map<UUID, Run> runById, Set<String> personasInEvaluation, String appName) {
        List<Observation> obs = g.observations();
        Observation first = obs.get(0);
        JourneyDefinition journey = catalog.journey(g.journeyKey()).orElse(null);
        List<String> personas = obs.stream().map(o -> runById.get(o.runId()).personaKey()).distinct().sorted().toList();
        List<String> pages = obs.stream().map(Observation::pageKey).filter(p -> p != null).distinct().toList();
        String tier = obs.stream().map(Observation::tier).min(Comparator.comparingInt(FindingAggregator::tierRank)).orElse("HEURISTIC");

        String category;
        String severity;
        List<String> wcag;
        String title;
        String impact;
        String fix;
        String description;
        if (g.ruleId().startsWith("AXE:")) {
            Map<String, Object> d = first.data();
            boolean bestPractice = Boolean.TRUE.equals(d.get("bestPractice"));
            category = "ACCESSIBILITY";
            severity = RuleCatalog.severityForAxe(String.valueOf(d.get("impact")), bestPractice);
            wcag = FindingStore.list(d.get("wcag"));
            title = String.valueOf(d.get("help")) + (bestPractice ? " (best practice)" : "");
            impact = bestPractice ? "Best practice from axe-core; not a WCAG failure on its own."
                    : "Fails an automated WCAG " + String.join(", ", wcag) + " check, which affects people using assistive technology or with low vision.";
            fix = RuleCatalog.axeFix(String.valueOf(d.get("ruleId")), String.valueOf(d.get("helpUrl")));
            description = "axe-core rule '" + d.get("ruleId") + "' (impact " + d.get("impact") + ") failed on " + String.join(", ", pages)
                    + ". Affected element(s): " + String.join(", ", FindingStore.list(d.get("normalizedTargets"))) + ".";
        } else {
            RuleCatalog.Template tpl = RuleCatalog.template(g.ruleId());
            if (tpl == null) {
                tpl = new RuleCatalog.Template("FRICTION", "LOW", List.of(), g.ruleId() + " on {page}",
                        "See evidence.", "Review the evidence.");
            }
            category = tpl.category();
            severity = tpl.severity();
            wcag = tpl.wcag();
            String target = first.targetDescriptor() == null ? "" : first.targetDescriptor();
            String fr11Title = first.data().get("check") != null && journey != null && journey.stateChecks() != null
                    ? journey.stateChecks().stream().filter(c -> c.id().equals(first.data().get("check"))).map(c -> c.findingTitle())
                            .findFirst().orElse("Unexpected resulting state")
                    : String.valueOf(first.data().getOrDefault("title", "Observation"));
            title = tpl.title().replace("{target}", target).replace("{page}", "'" + (first.pageKey() == null ? "?" : first.pageKey()) + "'")
                    .replace("{journey}", journey == null ? g.journeyKey() : journey.name()).replace("{title}", fr11Title);
            impact = tpl.userImpact();
            fix = tpl.fix();
            description = describe(obs, runById);
            severity = escalate(g.ruleId(), severity, obs);
        }
        double confidence = confidence(tier, personas.size());
        boolean primary = journey != null && journey.primary();
        Set<String> milestonePages = journey == null ? Set.of() : journey.milestones().stream()
                .map(m -> m.reached() == null ? null : m.reached().pageKey()).filter(p -> p != null).collect(Collectors.toSet());
        boolean onMilestonePage = pages.stream().anyMatch(milestonePages::contains);
        double personaRatio = personasInEvaluation.isEmpty() ? 0 : (double) personas.size() / personasInEvaluation.size();
        int confAdj = (int) Math.max(-2, Math.min(2, Math.round((confidence - 0.6) * 5)));
        double score = RuleCatalog.severityWeight(severity) * 10 + 5 * personaRatio + (primary ? 3 : 0) + (onMilestonePage ? 2 : 0) + confAdj;
        Map<String, Object> breakdown = new LinkedHashMap<>();
        breakdown.put("severity", severity + " × 10 = " + RuleCatalog.severityWeight(severity) * 10);
        breakdown.put("personaReach", String.format("5 × %d/%d personas = %.1f", personas.size(), personasInEvaluation.size(), 5 * personaRatio));
        breakdown.put("primaryJourney", primary ? 3 : 0);
        breakdown.put("milestonePage", onMilestonePage ? 2 : 0);
        breakdown.put("confidenceAdjustment", confAdj);
        breakdown.put("formula", "severityWeight×10 + 5×personaRatio + 3×primaryJourney + 2×milestonePage + confidenceAdj(−2…+2)");
        breakdown.put("pages", pages);
        double rounded = Math.round(score * 100) / 100.0;
        breakdown.put("suggestedPriority", suggestedPriority(rounded) + " (P0 ≥ 45, P1 ≥ 34, P2 ≥ 24, else P3)");
        return new FindingStore.NewFinding(evaluationId, fingerprint(g), g.journeyKey(), pages.isEmpty() ? null : pages.get(0), title,
                category, g.ruleId(), wcag, description, impact, fix, severity, suggestedPriority(rounded), rounded, breakdown,
                confidence, tier, personas, obs.size(), FindingStore.correlationKey(appName, g.journeyKey(), fingerprint(g)));
    }

    static String escalate(String rule, String severity, List<Observation> obs) {
        if (rule.equals("FR-03") && obs.stream().anyMatch(o -> o.data().get("attempt") instanceof Number n && n.intValue() >= 2)) {
            return "HIGH";
        }
        if (rule.equals("KBD-UNREACHABLE") && obs.stream().anyMatch(o -> Boolean.TRUE.equals(o.data().get("blocking")))) {
            return "CRITICAL";
        }
        return severity;
    }

    private static String describe(List<Observation> obs, Map<UUID, Run> runById) {
        List<String> lines = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Observation o : obs) {
            if (seen.add(o.summary())) {
                lines.add(o.summary() + " [" + runById.get(o.runId()).personaKey() + "]");
            }
            if (lines.size() >= 4) {
                break;
            }
        }
        return String.join("\n", lines) + (obs.size() > lines.size() ? "\n(" + obs.size() + " observations in total)" : "");
    }

    static double confidence(String tier, int personas) {
        double base = switch (tier) {
            case "MEASURED" -> 0.9;
            case "HEURISTIC" -> 0.65;
            default -> 0.45;
        };
        if (personas >= 2) {
            base += 0.05;
        }
        double cap = "AI".equals(tier) ? 0.6 : 0.95;
        return Math.round(Math.min(cap, base) * 100) / 100.0;
    }

    static int tierRank(String tier) {
        return switch (tier) {
            case "MEASURED" -> 0;
            case "HEURISTIC" -> 1;
            default -> 2;
        };
    }

    static String fingerprint(Group g) {
        String category = g.ruleId().startsWith("AXE:") ? "ACCESSIBILITY" : g.ruleId().split("-")[0];
        return CatalogService.sha256(category + "|" + g.ruleId() + "|" + g.journeyKey() + "|" + g.scope()).substring(0, 32);
    }
}
