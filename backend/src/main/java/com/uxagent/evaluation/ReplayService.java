package com.uxagent.evaluation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.uxagent.common.ApiErrors;
import com.uxagent.evaluation.EvaluationStore.Observation;
import com.uxagent.evaluation.EvaluationStore.Run;
import com.uxagent.evaluation.EvaluationStore.Step;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.RuleCatalog;

/**
 * Tester-facing replay: each recorded step as a plain sentence, what happened (passed / failed / blocked / journey
 * stopped) and any issues noticed on that page, with links to the findings. A failed browser action is reported as a
 * failed step, not as a UX defect; UX issues come only from recorded observations.
 */
@Service
public class ReplayService {

    public record StepIssue(String type, String text, String findingPublicId, Long findingId) {
    }

    public record StepView(int seq, String action, String result, String explanation, String pageKey, Long screenshotTime,
            UUID screenshotArtifactId, String decidedBy, List<StepIssue> issues) {
    }

    private final EvaluationStore store;
    private final FindingStore findings;

    public ReplayService(EvaluationStore store, FindingStore findings) {
        this.store = store;
        this.findings = findings;
    }

    public Map<String, Object> replay(UUID runId) {
        Run run = store.findRun(runId).orElseThrow(() -> ApiErrors.notFound("Run"));
        Map<Long, String> findingByObs = findings.findingsByObservation(runId);
        Map<Integer, List<Observation>> obsByStep = new LinkedHashMap<>();
        for (Observation o : store.observationsOfRun(runId)) {
            if (o.stepSeq() != null && !o.type().startsWith("SEC-") && !o.type().equals("AI-NOTE-REJECTED")
                    && !o.type().equals("A11Y-SCAN-ERROR")) {
                obsByStep.computeIfAbsent(o.stepSeq(), k -> new ArrayList<>()).add(o);
            }
        }
        List<StepView> steps = new ArrayList<>();
        for (Step s : store.stepsOf(runId)) {
            List<StepIssue> issues = obsByStep.getOrDefault(s.seq(), List.of()).stream()
                    .sorted(Comparator.comparingInt(o -> weight(o.type())))
                    .map(o -> {
                        String link = findingByObs.get(o.id());
                        String publicId = link == null ? null : link.substring(0, link.indexOf('#'));
                        Long fid = link == null ? null : Long.parseLong(link.substring(link.indexOf('#') + 1));
                        String text = RuleCatalog.shortText(o.type(), o.targetDescriptor(), o.data());
                        return new StepIssue(o.type(), text == null ? o.summary() : text, publicId, fid);
                    })
                    .filter(i -> i.text() != null).toList();
            String result = result(s, run);
            steps.add(new StepView(s.seq(), describe(s), result, explanation(s, result, issues), s.pageKey(), null,
                    s.screenshotArtifactId(), decidedBy(s.decisionSource()), issues));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("run", run);
        out.put("persona", store.runSnapshot(runId, "persona_snapshot"));
        out.put("journey", store.runSnapshot(runId, "journey_snapshot"));
        out.put("steps", steps);
        return out;
    }

    static String describe(Step s) {
        Map<String, Object> a = s.actionArgs();
        String target = RuleCatalog.friendlyTarget(a.get("target") == null ? null : a.get("target").toString());
        return switch (s.actionType()) {
            case "OPEN" -> "Open the start page";
            case "END" -> "Finish";
            case "CLICK" -> "Click " + target;
            case "FILL" -> "Type into " + target;
            case "SELECT" -> "Choose “" + a.getOrDefault("option", "") + "” in " + target;
            case "CHECK" -> "Tick " + target;
            case "PRESS_KEY" -> "Press " + a.getOrDefault("key", "a key") + (a.get("target") != null ? " on " + target : "");
            case "FOCUS_NEXT_UNTIL" -> "Press Tab until " + target + " has focus";
            case "SCROLL" -> "Scroll the page";
            case "NAVIGATE_BACK" -> "Go back";
            case "WAIT" -> "Wait";
            case "ABANDON" -> "Stop the journey";
            case "DONE" -> "Finish exploring";
            default -> s.actionType();
        };
    }

    static String result(Step s, Run run) {
        if ("END".equals(s.actionType())) {
            return switch (run.status()) {
                case "SUCCEEDED" -> "COMPLETED";
                case "ABANDONED" -> "JOURNEY_STOPPED";
                case "CANCELLED" -> "CANCELLED";
                default -> "FAILED";
            };
        }
        if ("ABANDON".equals(s.actionType())) {
            return "JOURNEY_STOPPED";
        }
        return switch (s.outcome()) {
            case "FAILED" -> "FAILED";
            case "BLOCKED" -> "BLOCKED";
            case "NO_EFFECT" -> "NO_RESPONSE";
            default -> "PASSED";
        };
    }

    static String explanation(Step s, String result, List<StepIssue> issues) {
        return switch (result) {
            case "FAILED" -> "END".equals(s.actionType()) ? "The run ended with an error: " + plain(s.outcomeDetail())
                    : "The browser could not perform this action: " + plain(s.outcomeDetail());
            case "BLOCKED" -> "Refused by the safety rules: " + plain(s.outcomeDetail());
            case "NO_RESPONSE" -> "The page gave no visible response.";
            case "JOURNEY_STOPPED" -> s.rationale() == null ? "The journey could not continue." : s.rationale();
            case "COMPLETED" -> "Journey completed.";
            case "CANCELLED" -> "The run was cancelled.";
            default -> issues.isEmpty() ? null : issues.get(0).text();
        };
    }

    static String plain(String detail) {
        if (detail == null || detail.isBlank()) {
            return "no details recorded.";
        }
        String d = detail;
        if (d.matches("(?s).*Element e\\d+ is no longer on the page.*")) {
            return "the element was no longer on the page.";
        }
        if (d.toLowerCase().contains("timeout")) {
            return "the page did not respond in time.";
        }
        d = d.replaceAll("\\be\\d+\\b", "the element");
        return d.length() > 160 ? d.substring(0, 160) + "…" : d;
    }

    static String decidedBy(String source) {
        return switch (source == null ? "" : source) {
            case "AI" -> "AI suggestion (checked by safety rules)";
            case "SCRIPTED_FALLBACK" -> "Scripted rule (AI unavailable)";
            case "RULE" -> "Persona rule";
            case "SYSTEM" -> "System";
            default -> "Scripted rule";
        };
    }

    static int weight(String type) {
        if (type.equals("FR-10") || type.equals("FR-09") || type.equals("FR-05")) {
            return 0;
        }
        if (type.startsWith("AXE:") || type.startsWith("KBD-")) {
            return 2;
        }
        return type.equals("AI-NOTE") ? 4 : 1;
    }
}
