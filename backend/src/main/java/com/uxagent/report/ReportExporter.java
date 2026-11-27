package com.uxagent.report;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.openpdf.text.Chunk;
import org.openpdf.text.Document;
import org.openpdf.text.Element;
import org.openpdf.text.FontFactory;
import org.openpdf.text.HeaderFooter;
import org.openpdf.text.Image;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

import com.uxagent.artifacts.ArtifactStore;
import com.uxagent.common.ApiErrors;
import com.uxagent.comparison.ComparisonService;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.evaluation.EvaluationStore.Evaluation;
import com.uxagent.evaluation.EvaluationStore.Run;
import com.uxagent.evaluation.ReplayService;
import com.uxagent.findings.EvidenceAnnotator;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Finding;
import com.uxagent.target.TargetService;

/**
 * PDF and Excel exports of one test run, built from persisted data (including reviewer severity/priority and status).
 * Files are written completely to a temporary file before anything is sent, so a failure never produces a
 * successful-looking partial download.
 */
@Component
public class ReportExporter {

    static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'");
    static final int MAX_PDF_SCREENSHOTS = 25;

    /** Optional source of Jira keys per finding (set when the Jira integration is present). */
    public interface JiraKeys {
        Optional<String> keyFor(Finding f);
    }

    private final EvaluationStore store;
    private final FindingStore findings;
    private final TargetService targets;
    private final ReplayService replay;
    private final EvidenceAnnotator annotator;
    private final ArtifactStore artifacts;
    private final ComparisonService comparison;
    private final org.springframework.beans.factory.ObjectProvider<JiraKeys> jira;

    public ReportExporter(EvaluationStore store, FindingStore findings, TargetService targets, ReplayService replay,
            EvidenceAnnotator annotator, ArtifactStore artifacts, ComparisonService comparison,
            org.springframework.beans.factory.ObjectProvider<JiraKeys> jira) {
        this.store = store;
        this.findings = findings;
        this.targets = targets;
        this.replay = replay;
        this.annotator = annotator;
        this.artifacts = artifacts;
        this.comparison = comparison;
        this.jira = jira;
    }

    // ------------------------------------------------------------------------------------------------ PDF

    public void pdf(UUID evaluationId, UUID compareWith, OutputStream out) throws IOException {
        Evaluation e = store.findEvaluation(evaluationId).orElseThrow(() -> ApiErrors.notFound("Test run"));
        var target = targets.find(e.targetVersionId()).orElse(null);
        List<Run> runs = store.runsOf(evaluationId);
        List<Finding> list = findings.list(evaluationId, null);
        Document doc = new Document(PageSize.A4, 40, 40, 48, 48);
        PdfWriter.getInstance(doc, out);
        HeaderFooter footer = new HeaderFooter(new Phrase("UX test report · page ", font(8, false, Color.GRAY)), true);
        footer.setBorder(0);
        footer.setAlignment(Element.ALIGN_RIGHT);
        doc.setFooter(footer);
        doc.open();
        doc.add(new Paragraph("UX test report", font(20, true, new Color(0xC8, 0x10, 0x2E))));
        doc.add(new Paragraph(e.name() != null ? e.name() : (target == null ? "Test run" : target.appName() + " — " + target.versionLabel()), font(13, true, Color.BLACK)));
        doc.add(new Paragraph("Generated " + TS.format(OffsetDateTime.now(ZoneOffset.UTC)) + " · test run started "
                + (e.createdAt() == null ? "—" : TS.format(e.createdAt().withOffsetSameInstant(ZoneOffset.UTC))), font(9, false, Color.DARK_GRAY)));
        if (target != null) {
            doc.add(new Paragraph("Target: " + target.appName() + " — " + target.versionLabel() + " (" + target.baseUrl() + ")", font(9, false, Color.DARK_GRAY)));
        }
        doc.add(new Paragraph("Decisions: " + ("ai-guided".equals(e.mode()) ? "AI-assisted (validated by rules)" : "deterministic rules (no AI)"),
                font(9, false, Color.DARK_GRAY)));
        doc.add(Chunk.NEWLINE);

        heading(doc, "Summary");
        long done = runs.stream().filter(r -> "SUCCEEDED".equals(r.status())).count();
        long open = list.stream().filter(f -> List.of("OPEN", "REOPENED", "NEEDS_REVISION", "ACCEPTED").contains(f.status())).count();
        doc.add(new Paragraph(done + " of " + runs.size() + " persona runs completed their journey. " + list.size() + " issue(s) found, " + open
                + " open. Severity and priority shown are the current reviewed values.", font(10, false, Color.BLACK)));
        PdfPTable runTable = table(new float[] { 3, 3, 2.4f, 1.4f, 5 }, "Persona", "Journey", "Result", "Steps", "Outcome");
        for (Run r : runs) {
            row(runTable, r.personaKey(), r.journeyKey(), runLabel(r.status()), String.valueOf(r.stepCount()), nz(r.outcomeDetail()));
        }
        doc.add(runTable);

        heading(doc, "Issues (by priority, then severity)");
        if (list.isEmpty()) {
            doc.add(new Paragraph("No issues were recorded for this test run.", font(10, false, Color.BLACK)));
        }
        PdfPTable summary = table(new float[] { 1.6f, 1, 1.4f, 6, 1.8f, 1.6f }, "ID", "Prio", "Severity", "Issue", "Review", "Jira");
        for (Finding f : list) {
            row(summary, f.publicId(), f.priority() + (f.priorityOverridden() ? "*" : ""), cap(f.severity()) + (f.severityOverridden() ? "*" : ""),
                    f.title(), statusLabel(f.status()), jiraKey(f));
        }
        if (!list.isEmpty()) {
            doc.add(summary);
            doc.add(new Paragraph("* set by a reviewer (differs from the suggestion).", font(8, false, Color.GRAY)));
        }

        int shots = 0;
        for (Finding f : list) {
            doc.newPage();
            doc.add(new Paragraph(f.publicId() + " · " + f.title(), font(13, true, Color.BLACK)));
            doc.add(new Paragraph("Priority " + f.priority() + " (suggested " + f.suggestedPriority() + ") · Severity " + cap(f.severity())
                    + " (suggested " + cap(f.suggestedSeverity()) + ") · Review: " + statusLabel(f.status()) + " · Evidence: " + tier(f.evidenceTier())
                    + (f.wcagRefs().isEmpty() ? "" : " · WCAG " + String.join(", ", f.wcagRefs())), font(9, false, Color.DARK_GRAY)));
            doc.add(new Paragraph("Journey " + f.journeyKey() + " · page " + nz(f.pageKey()) + " · personas " + String.join(", ", f.personasAffected()),
                    font(9, false, Color.DARK_GRAY)));
            labelled(doc, "What happened", f.description());
            labelled(doc, "Why it matters", f.userImpact());
            labelled(doc, "Expected behaviour", f.suggestedFix());
            if (f.technicalDetails() != null) {
                labelled(doc, "Technical details", f.technicalDetails());
            }
            var evidence = findings.evidence(f.id());
            StringBuilder refs = new StringBuilder();
            evidence.stream().limit(8).forEach(ev -> refs.append(ev.personaKey()).append(" step ").append(ev.stepSeq() == null ? "—" : ev.stepSeq())
                    .append(" (").append(nz(ev.pageKey())).append("); "));
            labelled(doc, "Evidence references", refs.length() == 0 ? "None recorded" : refs.toString());
            if (shots < MAX_PDF_SCREENSHOTS && !evidence.isEmpty()) {
                var view = evidence.stream().map(ev -> annotator.view(ev, ev.type(), ev.targetDescriptor()))
                        .filter(v -> v.annotation().pinpointed()).findFirst()
                        .orElse(annotator.view(evidence.get(0), evidence.get(0).type(), evidence.get(0).targetDescriptor()));
                Image img = image(view.annotation());
                if (img != null) {
                    shots++;
                    img.scaleToFit(doc.getPageSize().getWidth() - 80, 360);
                    doc.add(img);
                    doc.add(new Paragraph(view.annotation().pinpointed() ? "Highlight drawn on a copy of the screenshot at the measured element position."
                            : "The affected area could not be pinpointed; screenshot of the page where it was observed.", font(8, false, Color.GRAY)));
                }
            }
        }
        if (compareWith != null) {
            doc.newPage();
            heading(doc, "Comparison with an earlier test run");
            Map<String, Object> c = comparison.compare(compareWith, evaluationId);
            doc.add(new Paragraph("Counts: " + c.get("counts"), font(10, false, Color.BLACK)));
            PdfPTable ct = table(new float[] { 2, 6, 2, 2 }, "Change", "Issue", "Before", "After");
            @SuppressWarnings("unchecked")
            List<ComparisonService.Item> items = (List<ComparisonService.Item>) c.get("items");
            for (var i : items) {
                row(ct, i.status(), i.title(), i.base() == null ? "—" : i.base().publicId(), i.target() == null ? "—" : i.target().publicId());
            }
            doc.add(ct);
        }
        doc.newPage();
        heading(doc, "Not covered by this report");
        for (String n : ReportService.NOT_COVERED) {
            doc.add(new Paragraph("• " + n, font(9, false, Color.BLACK)));
        }
        doc.close();
    }

    private Image image(EvidenceAnnotator.Annotation a) {
        if (a.imageArtifactId() == null) {
            return null;
        }
        try {
            var art = store.findArtifact(a.imageArtifactId()).orElse(null);
            Path file = art == null ? null : artifacts.fileOf(art).orElse(null);
            if (file == null) {
                return null;
            }
            byte[] bytes = Files.readAllBytes(file);
            if (a.pinpointed() && !a.boxes().isEmpty()) {
                BufferedImage src = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
                if (src != null) {
                    // Derivative only; the stored evidence file is never modified.
                    BufferedImage copy = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = copy.createGraphics();
                    g.drawImage(src, 0, 0, null);
                    double sx = src.getWidth() / (double) a.imageWidth();
                    double sy = src.getHeight() / (double) a.imageHeight();
                    g.setColor(new Color(225, 29, 72));
                    g.setStroke(new BasicStroke((float) Math.max(3, 3 * sx)));
                    for (Map<String, Object> b : a.boxes()) {
                        g.drawRect((int) (num(b.get("x")) * sx), (int) (num(b.get("y")) * sy), (int) (num(b.get("w")) * sx), (int) (num(b.get("h")) * sy));
                    }
                    g.dispose();
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    ImageIO.write(copy, "jpg", buf);
                    bytes = buf.toByteArray();
                }
            }
            return Image.getInstance(bytes);
        } catch (Exception e) {
            return null; // evidence image unavailable: the text still names the evidence
        }
    }

    // ------------------------------------------------------------------------------------------------ XLSX

    public void xlsx(UUID evaluationId, OutputStream out) throws IOException {
        Evaluation e = store.findEvaluation(evaluationId).orElseThrow(() -> ApiErrors.notFound("Test run"));
        var target = targets.find(e.targetVersionId()).orElse(null);
        List<Finding> list = findings.list(evaluationId, null);
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200)) {
            wb.setCompressTempFiles(true);
            CellStyle header = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            header.setFont(bold);
            CellStyle wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            CreationHelper ch = wb.getCreationHelper();
            CellStyle date = wb.createCellStyle();
            date.setDataFormat(ch.createDataFormat().getFormat("yyyy-mm-dd hh:mm"));

            Sheet s = wb.createSheet("Summary");
            String[][] kv = {
                    { "Report generated (UTC)", TS.format(OffsetDateTime.now(ZoneOffset.UTC)) },
                    { "Test run", e.name() == null ? "" : e.name() },
                    { "Test run ID", e.id().toString() },
                    { "Target", target == null ? "" : target.appName() + " — " + target.versionLabel() },
                    { "Target address", target == null ? "" : target.baseUrl() },
                    { "Journeys", String.join(", ", e.journeyKeys()) },
                    { "Personas", String.join(", ", e.personaKeys()) },
                    { "Decisions", "ai-guided".equals(e.mode()) ? "AI-assisted (validated by rules)" : "Deterministic rules (no AI)" },
                    { "Status", e.status() },
                    { "Issues", String.valueOf(list.size()) },
                    { "Note", "Severity and priority are the current reviewed values; 'suggested' columns keep the rule output." } };
            for (int i = 0; i < kv.length; i++) {
                Row r = s.createRow(i);
                cell(r, 0, kv[i][0], header);
                cell(r, 1, kv[i][1], null);
            }
            s.setColumnWidth(0, 28 * 256);
            s.setColumnWidth(1, 90 * 256);

            String[] cols = { "Finding ID", "Title", "Category", "Severity", "Suggested severity", "Priority", "Suggested priority", "Review status",
                    "Personas", "Journey", "Page", "WCAG", "Evidence type", "Confidence", "Occurrences", "Recurring", "What happened", "Why it matters",
                    "Expected behaviour", "Technical details", "Evidence references", "Jira issue", "Created" };
            int[] widths = { 12, 45, 18, 11, 11, 9, 9, 15, 30, 14, 14, 12, 13, 11, 11, 10, 60, 50, 50, 60, 40, 12, 17 };
            SXSSFSheet fs = wb.createSheet("Findings");
            header(fs, cols, widths, header);
            int rowNo = 1;
            for (Finding f : list) {
                Row r = fs.createRow(rowNo++);
                String refs = String.join("; ", findings.evidence(f.id()).stream().limit(10)
                        .map(ev -> ev.personaKey() + " step " + (ev.stepSeq() == null ? "—" : ev.stepSeq()) + " (" + nz(ev.pageKey()) + ")").toList());
                Object[] v = { f.publicId(), f.title(), f.category(), cap(f.severity()), cap(f.suggestedSeverity()), f.priority(), f.suggestedPriority(),
                        statusLabel(f.status()), String.join(", ", f.personasAffected()), f.journeyKey(), nz(f.pageKey()), String.join(", ", f.wcagRefs()),
                        tier(f.evidenceTier()), f.confidence(), f.occurrences(), "RECURRING".equals(f.occurrence()) ? "Yes" : "No", f.description(),
                        f.userImpact(), f.suggestedFix(), nz(f.technicalDetails()), refs, jiraKey(f), f.createdAt() };
                for (int c = 0; c < v.length; c++) {
                    if (v[c] instanceof Number n) {
                        r.createCell(c).setCellValue(n.doubleValue());
                    } else if (v[c] instanceof OffsetDateTime t) {
                        var cell = r.createCell(c);
                        cell.setCellValue(t.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
                        cell.setCellStyle(date);
                    } else {
                        cell(r, c, v[c] == null ? "" : v[c].toString(), c >= 16 ? wrap : null);
                    }
                }
            }
            fs.setAutoFilter(new CellRangeAddress(0, Math.max(0, rowNo - 1), 0, cols.length - 1));

            String[] stepCols = { "Persona", "Journey", "Step", "Action", "Result", "Explanation", "Page", "Issues at this step" };
            SXSSFSheet ss = wb.createSheet("Test steps");
            header(ss, stepCols, new int[] { 22, 14, 7, 45, 18, 60, 16, 30 }, header);
            int sr = 1;
            for (Run run : store.runsOf(evaluationId)) {
                @SuppressWarnings("unchecked")
                List<ReplayService.StepView> steps = (List<ReplayService.StepView>) replay.replay(run.id()).get("steps");
                for (var st : steps) {
                    Row r = ss.createRow(sr++);
                    cell(r, 0, run.personaKey(), null);
                    cell(r, 1, run.journeyKey(), null);
                    r.createCell(2).setCellValue(st.seq());
                    cell(r, 3, st.action(), null);
                    cell(r, 4, st.result(), null);
                    cell(r, 5, nz(st.explanation()), wrap);
                    cell(r, 6, nz(st.pageKey()), null);
                    cell(r, 7, String.join(", ", st.issues().stream().map(i -> i.findingPublicId() == null ? i.text() : i.findingPublicId()).toList()), null);
                }
            }
            ss.setAutoFilter(new CellRangeAddress(0, Math.max(0, sr - 1), 0, stepCols.length - 1));

            String[] histCols = { "Finding ID", "When (UTC)", "Reviewer", "Action", "From", "To", "Field", "Old value", "New value", "Comment" };
            SXSSFSheet hs = wb.createSheet("Review history");
            header(hs, histCols, new int[] { 12, 17, 18, 18, 14, 14, 10, 10, 10, 60 }, header);
            int hr = 1;
            Map<Long, String> ids = new java.util.HashMap<>();
            list.forEach(f -> ids.put(f.id(), f.publicId()));
            for (var ev : findings.reviewEventsOfEvaluation(evaluationId)) {
                Row r = hs.createRow(hr++);
                cell(r, 0, ids.getOrDefault(ev.findingId(), String.valueOf(ev.findingId())), null);
                var c1 = r.createCell(1);
                c1.setCellValue(ev.createdAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
                c1.setCellStyle(date);
                cell(r, 2, ev.reviewer(), null);
                cell(r, 3, ev.action(), null);
                cell(r, 4, ev.fromStatus(), null);
                cell(r, 5, ev.toStatus(), null);
                cell(r, 6, nz(ev.field()), null);
                cell(r, 7, nz(ev.oldValue()), null);
                cell(r, 8, nz(ev.newValue()), null);
                cell(r, 9, nz(ev.comment()), wrap);
            }
            hs.setAutoFilter(new CellRangeAddress(0, Math.max(0, hr - 1), 0, histCols.length - 1));
            wb.write(out);
        }
    }

    private static void header(SXSSFSheet s, String[] cols, int[] widths, CellStyle style) {
        Row h = s.createRow(0);
        for (int c = 0; c < cols.length; c++) {
            cell(h, c, cols[c], style);
            s.setColumnWidth(c, widths[c] * 256);
        }
        s.createFreezePane(0, 1);
    }

    /** Text cell with spreadsheet formula-injection protection and Excel's 32,767-character cell limit. */
    static void cell(Row r, int c, String value, CellStyle style) {
        var cell = r.createCell(c);
        cell.setCellValue(safeCell(value));
        if (style != null) {
            cell.setCellStyle(style);
        }
    }

    static String safeCell(String value) {
        if (value == null) {
            return "";
        }
        String v = value.length() > 32_000 ? value.substring(0, 32_000) + "…" : value;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            return "'" + v;
        }
        return v;
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private String jiraKey(Finding f) {
        JiraKeys k = jira.getIfAvailable();
        return k == null ? "" : k.keyFor(f).orElse("");
    }

    private static void heading(Document doc, String text) {
        Paragraph p = new Paragraph(text, font(12, true, Color.BLACK));
        p.setSpacingBefore(10);
        p.setSpacingAfter(6);
        doc.add(p);
    }

    private static void labelled(Document doc, String label, String text) {
        Paragraph p = new Paragraph();
        p.setSpacingBefore(4);
        p.add(new Chunk(label + ": ", font(10, true, Color.BLACK)));
        p.add(new Chunk(nz(text), font(10, false, Color.BLACK)));
        doc.add(p);
    }

    private static PdfPTable table(float[] widths, String... headers) {
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        t.setSpacingBefore(4);
        t.setHeaderRows(1);
        for (String h : headers) {
            PdfPCell c = new PdfPCell(new Phrase(h, font(9, true, Color.WHITE)));
            c.setBackgroundColor(new Color(0x2A, 0x2F, 0x36));
            c.setPadding(4);
            t.addCell(c);
        }
        return t;
    }

    private static void row(PdfPTable t, String... values) {
        for (String v : values) {
            PdfPCell c = new PdfPCell(new Phrase(nz(v), font(9, false, Color.BLACK)));
            c.setPadding(4);
            t.addCell(c);
        }
    }

    private static org.openpdf.text.Font font(float size, boolean bold, Color color) {
        return FontFactory.getFont(FontFactory.HELVETICA, size, bold ? org.openpdf.text.Font.BOLD : org.openpdf.text.Font.NORMAL, color);
    }

    static String statusLabel(String s) {
        return switch (s == null ? "" : s) {
            case "OPEN" -> "Needs review";
            case "REOPENED" -> "Reopened";
            case "ACCEPTED" -> "Accepted";
            case "REJECTED" -> "Rejected";
            case "NEEDS_REVISION" -> "Needs revision";
            case "DUPLICATE" -> "Duplicate";
            case "FIXED" -> "Fixed";
            default -> nz(s);
        };
    }

    static String runLabel(String s) {
        return switch (s == null ? "" : s) {
            case "SUCCEEDED" -> "Completed";
            case "ABANDONED" -> "Journey not completed";
            case "ERROR", "FAILED" -> "Failed";
            default -> cap(s);
        };
    }

    static String tier(String t) {
        return switch (t == null ? "" : t) {
            case "MEASURED" -> "Measured";
            case "HEURISTIC" -> "Rule-based";
            case "AI" -> "AI suggestion";
            default -> nz(t);
        };
    }

    static String cap(String s) {
        return s == null || s.isEmpty() ? "" : s.charAt(0) + s.substring(1).toLowerCase().replace('_', ' ');
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }
}
