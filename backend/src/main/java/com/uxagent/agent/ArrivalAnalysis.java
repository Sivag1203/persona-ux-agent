package com.uxagent.agent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.uxagent.analysis.AxeScanner;
import com.uxagent.analysis.LanguageAnalyzer;
import com.uxagent.artifacts.ArtifactStore;
import com.uxagent.browser.BrowserSession;
import com.uxagent.common.Json;
import com.uxagent.evaluation.EvaluationStore.Artifact;

/**
 * Checks run once per page per run when the agent arrives: axe-core scan, keyboard probe (keyboard-only personas),
 * language lens (personas with languageLens), journey state checks. Each produces stored evidence.
 */
@Component
public class ArrivalAnalysis {

    private final AxeScanner axe;
    private final ArtifactStore artifacts;
    private final Json json;

    public ArrivalAnalysis(AxeScanner axe, ArtifactStore artifacts, Json json) {
        this.axe = axe;
        this.artifacts = artifacts;
        this.json = json;
    }

    public void axeScan(RunContext ctx, BrowserSession session, String stateLabel, int seq) {
        AxeScanner.ScanResult result = axe.scan(session.page());
        Artifact a = artifacts.saveJson(ctx.evaluationId, ctx.runId, String.format("%03d-axe-%s.json", seq, safe(stateLabel)),
                "AXE_RESULT", json.write(result));
        if (result.error() != null) {
            ctx.evidence.record("A11Y-SCAN-ERROR", "MEASURED", ctx.pageKey(), null, "axe-core scan failed: " + result.error(),
                    Map.of("error", result.error(), "artifactId", a.id().toString()));
            return;
        }
        for (AxeScanner.Violation v : result.violations()) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("ruleId", v.ruleId());
            data.put("impact", v.impact());
            data.put("help", v.help());
            data.put("helpUrl", v.helpUrl());
            data.put("wcag", v.wcag());
            data.put("tags", v.tags());
            data.put("bestPractice", v.bestPractice());
            data.put("nodes", v.nodes());
            data.put("normalizedTargets", v.normalizedTargets());
            data.put("state", stateLabel);
            data.put("artifactId", a.id().toString());
            data.put("incompleteCount", result.incomplete());
            recordWithArtifact(ctx, "AXE:" + v.ruleId(), "MEASURED", String.join(", ", v.normalizedTargets()),
                    v.help() + " (" + v.nodes().size() + " element" + (v.nodes().size() == 1 ? "" : "s") + ", impact " + v.impact() + ")",
                    data, a.id());
        }
    }

    @SuppressWarnings("unchecked")
    public void keyboardProbe(RunContext ctx, BrowserSession session, int seq) {
        int presses = Math.max(10, Math.min(80, ctx.persona.behaviour().maxTabPresses() + 20));
        Map<String, Object> probe = session.keyboardProbe(presses);
        Artifact a = artifacts.saveJson(ctx.evaluationId, ctx.runId, String.format("%03d-keyboard-%s.json", seq, safe(ctx.pageKey())),
                "KEYBOARD_TRACE", json.write(probe));
        List<Map<String, Object>> pointerOnly = (List<Map<String, Object>>) probe.getOrDefault("pointerOnly", List.of());
        for (Map<String, Object> el : pointerOnly) {
            String desc = el.get("tag") + " \"" + el.get("name") + "\"";
            recordWithArtifact(ctx, "KBD-UNREACHABLE", "MEASURED", desc,
                    "Looks clickable but cannot be reached with Tab: " + desc + " (never received focus in "
                            + probe.get("visitedCount") + " focus stops)",
                    Map.of("element", el, "visitedCount", probe.get("visitedCount"), "artifactId", a.id().toString(),
                            "blocking", false), a.id());
        }
        List<Map<String, Object>> notVisible = (List<Map<String, Object>>) probe.getOrDefault("focusNotVisible", List.of());
        if (!notVisible.isEmpty()) {
            String names = String.join(", ", notVisible.stream().limit(5).map(e -> e.get("tag") + " \"" + e.get("name") + "\"").toList());
            recordWithArtifact(ctx, "KBD-FOCUS-NOT-VISIBLE", "HEURISTIC", "page " + ctx.pageKey(),
                    notVisible.size() + " focused element(s) showed no visible focus indicator (no outline, shadow, border or colour change): "
                            + names,
                    Map.of("elements", notVisible, "artifactId", a.id().toString()), a.id());
        }
        if (Boolean.TRUE.equals(probe.get("horizontalOverflow"))) {
            recordWithArtifact(ctx, "KBD-REFLOW", "MEASURED", "page " + ctx.pageKey(),
                    "Content needs horizontal scrolling at " + ctx.persona.browser().zoomDescription() + " (scroll width "
                            + probe.get("scrollWidth") + " px vs viewport " + probe.get("clientWidth") + " px)",
                    Map.of("scrollWidth", probe.get("scrollWidth"), "clientWidth", probe.get("clientWidth")), a.id());
        }
        Object focusable = probe.get("focusableCount");
        Object visited = probe.get("visitedCount");
        if (!Boolean.TRUE.equals(probe.get("wrapped")) && focusable instanceof Number f && visited instanceof Number v
                && v.intValue() < f.intValue()) {
            recordWithArtifact(ctx, "KBD-TRAP", "HEURISTIC", "page " + ctx.pageKey(),
                    "Tab navigation did not cycle through the page: " + v + " of " + f + " focusable elements reached in "
                            + presses + " presses (possible keyboard trap)",
                    Map.of("focusableCount", f, "visitedCount", v, "presses", presses), a.id());
        }
    }

    /** Targeted check axe does not flag: form fields whose only label is the placeholder text. */
    public void formLabels(RunContext ctx) {
        List<String> fields = ctx.observation.elements().stream()
                .filter(e -> e.isFormField() && !"radio".equals(e.type()) && !"checkbox".equals(e.type()))
                .filter(e -> "placeholder".equals(e.nameFrom()))
                .map(e -> "\"" + e.placeholder() + "\"").toList();
        if (fields.isEmpty()) {
            return;
        }
        ctx.evidence.record("A11Y-PLACEHOLDER-LABEL", "HEURISTIC", ctx.pageKey(), "page " + ctx.pageKey(),
                fields.size() + " form field(s) are labelled only by placeholder text, which disappears while typing: "
                        + String.join(", ", fields),
                Map.of("fields", fields));
    }

    public void languageLens(RunContext ctx) {
        List<LanguageAnalyzer.Hit> hits = LanguageAnalyzer.analyze(ctx.observation);
        if (hits.isEmpty()) {
            return;
        }
        String terms = String.join(", ", hits.stream().map(h -> "\"" + h.term() + "\"").toList());
        ctx.evidence.record("LANG-UNCLEAR-WORDING", "HEURISTIC", ctx.pageKey(), "page " + ctx.pageKey(),
                "Wording that may be hard for non-native readers: " + terms,
                Map.of("hits", hits.stream().map(h -> Map.of("kind", h.kind(), "term", h.term(), "context", h.context())).toList()));
    }

    public void stateChecks(RunContext ctx, BrowserSession session) {
        if (ctx.journey.stateChecks() == null) {
            return;
        }
        for (var check : ctx.journey.stateChecks()) {
            if (!check.onPage().equals(ctx.pageKey())) {
                continue;
            }
            String actual = session.textOf(check.selector());
            if (actual != null && !actual.equals(check.expectText())) {
                ctx.evidence.record("FR-11", "MEASURED", ctx.pageKey(), check.id(),
                        check.findingTitle() + ": expected \"" + check.expectText() + "\", found \"" + actual + "\"",
                        Map.of("check", check.id(), "description", check.description(), "expected", check.expectText(),
                                "actual", actual));
            }
        }
    }

    private void recordWithArtifact(RunContext ctx, String type, String tier, String target, String summary,
            Map<String, Object> data, UUID artifactId) {
        Map<String, Object> d = new LinkedHashMap<>(data);
        d.put("artifactId", artifactId.toString());
        ctx.evidence.record(type, tier, ctx.pageKey(), target, summary, d);
    }

    private static String safe(String s) {
        return s == null ? "page" : s.replaceAll("[^a-zA-Z0-9-]", "_");
    }
}
