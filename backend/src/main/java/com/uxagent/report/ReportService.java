package com.uxagent.report;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import com.uxagent.artifacts.ArtifactStore;
import com.uxagent.common.ApiErrors;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.evaluation.EvaluationStore.Evaluation;
import com.uxagent.evaluation.EvaluationStore.Run;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Evidence;
import com.uxagent.findings.FindingStore.Finding;
import com.uxagent.target.TargetService;

/** Report export (JSON and a self-contained HTML file with embedded screenshots). States its own limits. */
@Service
public class ReportService {

    static final List<String> NOT_COVERED = List.of(
            "Screen-reader experience (announcements, reading order) — needs testing with NVDA/JAWS/VoiceOver.",
            "Cognitive load, comprehension and trust as experienced by real people — personas enforce constraints, they do not have experiences.",
            "WCAG criteria that need human judgement (e.g. 1.3.2 meaningful sequence, 2.4.6 descriptive headings beyond label heuristics, 3.2.6 consistent help).",
            "Zoom is approximated with viewport size and device scale factor; screen-magnifier panning is not simulated.",
            "Automated axe-core results cover a subset of WCAG; passing them does not mean the site is accessible.");

    private final EvaluationStore store;
    private final FindingStore findings;
    private final TargetService targets;
    private final ArtifactStore artifacts;

    public ReportService(EvaluationStore store, FindingStore findings, TargetService targets, ArtifactStore artifacts) {
        this.store = store;
        this.findings = findings;
        this.targets = targets;
        this.artifacts = artifacts;
    }

    public Map<String, Object> json(UUID id) {
        Evaluation e = store.findEvaluation(id).orElseThrow(() -> ApiErrors.notFound("Evaluation"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("evaluation", e);
        m.put("target", targets.find(e.targetVersionId()).orElse(null));
        m.put("runs", store.runsOf(id));
        List<Map<String, Object>> list = new ArrayList<>();
        for (Finding f : findings.list(id, null)) {
            Map<String, Object> fm = new LinkedHashMap<>();
            fm.put("finding", f);
            fm.put("evidence", findings.evidence(f.id()));
            list.add(fm);
        }
        m.put("findings", list);
        m.put("notCovered", NOT_COVERED);
        m.put("labels", Map.of(
                "MEASURED", "Direct browser fact or scanner output",
                "HEURISTIC", "Deterministic rule over measured facts; may have false positives",
                "AI", "Model interpretation; inference, not measurement"));
        return m;
    }

    public String html(UUID id) {
        Evaluation e = store.findEvaluation(id).orElseThrow(() -> ApiErrors.notFound("Evaluation"));
        var target = targets.find(e.targetVersionId()).orElse(null);
        List<Run> runs = store.runsOf(id);
        List<Finding> list = findings.list(id, null);
        StringBuilder h = new StringBuilder(64_000);
        h.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>UX findings report</title><style>")
                .append("body{font-family:system-ui,sans-serif;max-width:1000px;margin:24px auto;padding:0 16px;color:#1f2933;line-height:1.5}")
                .append("table{border-collapse:collapse;width:100%}th,td{border:1px solid #d9dee3;padding:6px 8px;text-align:left;vertical-align:top}")
                .append(".b{display:inline-block;padding:1px 8px;border-radius:999px;font-size:.8rem;font-weight:600;border:1px solid #888}")
                .append(".CRITICAL{background:#fde2e1}.HIGH{background:#fdebd3}.MEDIUM{background:#fff6c2}.LOW{background:#e8eef5}")
                .append("article{border:1px solid #d9dee3;border-radius:10px;padding:12px 16px;margin:16px 0}img{max-width:100%;border:1px solid #ccc}")
                .append(".muted{color:#4a5561}</style></head><body>");
        h.append("<h1>UX findings report</h1>");
        h.append("<p class=\"muted\">Evaluation ").append(esc(id.toString())).append(" · ")
                .append(esc(target == null ? "?" : target.appName() + " — " + target.versionLabel())).append(" · mode ")
                .append(esc(e.mode())).append(" · created ").append(esc(String.valueOf(e.createdAt()))).append("</p>");
        h.append("<h2>Runs</h2><table><tr><th>Persona</th><th>Journey</th><th>Status</th><th>Steps</th><th>Milestones</th><th>AI calls</th><th>Outcome</th></tr>");
        for (Run r : runs) {
            h.append("<tr><td>").append(esc(r.personaKey())).append("</td><td>").append(esc(r.journeyKey())).append("</td><td>")
                    .append(esc(r.status())).append("</td><td>").append(r.stepCount()).append("</td><td>").append(r.highestMilestone())
                    .append("/").append(r.milestonesTotal()).append("</td><td>").append(r.llmCalls())
                    .append(r.aiFallbacks() > 0 ? " (" + r.aiFallbacks() + " fallback)" : "").append("</td><td>")
                    .append(esc(r.outcomeDetail())).append("</td></tr>");
        }
        h.append("</table>");
        h.append("<h2>Findings (").append(list.size()).append(", sorted by priority)</h2>");
        h.append("<p class=\"muted\">Evidence tiers: MEASURED = browser fact or scanner output; HEURISTIC = deterministic rule, may be a false positive; AI = model inference. Severity and priority are computed by documented rules, never by the model.</p>");
        int embedded = 0;
        for (Finding f : list) {
            h.append("<article><h3>").append(esc(f.publicId())).append(" · ").append(esc(f.title())).append("</h3><p>")
                    .append("<span class=\"b ").append(esc(f.severity())).append("\">").append(esc(f.severity())).append("</span> ")
                    .append("<span class=\"b\">").append(esc(f.evidenceTier())).append("</span> ")
                    .append("<span class=\"b\">confidence ").append(String.format("%.2f", f.confidence())).append("</span> ")
                    .append("<span class=\"b\">review: ").append(esc(f.status())).append("</span> ")
                    .append("<span class=\"b\">priority ").append(String.format("%.1f", f.priorityScore())).append("</span></p>");
            h.append("<p><strong>Category:</strong> ").append(esc(f.category())).append(" · <strong>Rule:</strong> ").append(esc(f.ruleId()))
                    .append(f.wcagRefs().isEmpty() ? "" : " · <strong>WCAG:</strong> " + esc(String.join(", ", f.wcagRefs())))
                    .append(" · <strong>Personas:</strong> ").append(esc(String.join(", ", f.personasAffected()))).append("</p>");
            h.append("<p><strong>What happened:</strong> ").append(esc(f.description()).replace("\n", "<br>")).append("</p>");
            h.append("<p><strong>Why it matters:</strong> ").append(esc(f.userImpact())).append("</p>");
            h.append("<p><strong>Expected behaviour:</strong> ").append(esc(f.suggestedFix())).append("</p>");
            if (f.technicalDetails() != null) {
                h.append("<details><summary>Technical details</summary><pre>").append(esc(f.technicalDetails())).append("</pre></details>");
            }
            if (f.aiExplanation() != null) {
                h.append("<p><strong>AI explanation (inference):</strong> ").append(esc(String.valueOf(f.aiExplanation().get("explanation"))))
                        .append("</p>");
            }
            if (embedded < 15) {
                List<Evidence> ev = findings.evidence(f.id());
                UUID shot = ev.stream().map(Evidence::screenshotArtifactId).filter(x -> x != null).findFirst().orElse(null);
                String data = shot == null ? null : dataUri(shot);
                if (data != null) {
                    embedded++;
                    h.append("<figure><img alt=\"Screenshot of the step where this was observed\" src=\"").append(data)
                            .append("\"><figcaption class=\"muted\">Evidence screenshot (").append(esc(ev.get(0).personaKey()))
                            .append(", step ").append(ev.get(0).stepSeq()).append(")</figcaption></figure>");
                }
            }
            h.append("</article>");
        }
        h.append("<h2>Not covered by this report</h2><ul>");
        NOT_COVERED.forEach(n -> h.append("<li>").append(esc(n)).append("</li>"));
        h.append("</ul></body></html>");
        return h.toString();
    }

    private String dataUri(UUID artifactId) {
        return store.findArtifact(artifactId).flatMap(a -> artifacts.fileOf(a).map(p -> {
            try {
                return "data:" + a.contentType() + ";base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(p));
            } catch (IOException ex) {
                return null;
            }
        })).orElse(null);
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }
}
