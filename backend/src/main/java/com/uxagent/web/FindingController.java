package com.uxagent.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.uxagent.common.ApiErrors;
import com.uxagent.comparison.ComparisonService;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.EvidenceAnnotator;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Finding;
import com.uxagent.report.ReportService;
import com.uxagent.review.ReviewService;
import com.uxagent.target.TargetService;

/** Findings (UX issues), review decisions, classification, comparison and report export. */
@RestController
@RequestMapping("/api")
public class FindingController {

    private final FindingStore findings;
    private final ReviewService reviews;
    private final ComparisonService comparison;
    private final ReportService reports;
    private final EvidenceAnnotator annotator;
    private final EvaluationStore store;
    private final TargetService targets;
    private final CurrentUser currentUser;
    private final com.uxagent.report.ReportExporter exporter;
    private final java.util.function.BooleanSupplier jiraConfigured;

    public FindingController(FindingStore findings, ReviewService reviews, ComparisonService comparison, ReportService reports,
            EvidenceAnnotator annotator, EvaluationStore store, TargetService targets, CurrentUser currentUser,
            com.uxagent.report.ReportExporter exporter, com.uxagent.integration.jira.JiraProperties jiraProps) {
        this.exporter = exporter;
        this.jiraConfigured = jiraProps::configured;
        this.findings = findings;
        this.reviews = reviews;
        this.comparison = comparison;
        this.reports = reports;
        this.annotator = annotator;
        this.store = store;
        this.targets = targets;
        this.currentUser = currentUser;
    }

    /** Kept for compatibility with the original per-run endpoint. */
    @GetMapping("/evaluations/{id}/findings")
    public List<Finding> list(@PathVariable UUID id, @RequestParam(required = false) String severity,
            @RequestParam(required = false) String priority, @RequestParam(required = false) String category,
            @RequestParam(required = false) String persona, @RequestParam(required = false) String journey,
            @RequestParam(required = false) String status, @RequestParam(required = false) String tier,
            @RequestParam(required = false) String q, @RequestParam(required = false) String sort) {
        return findings.list(id, new FindingStore.Filter(null, severity, priority, category, persona, journey, status, tier, q, sort));
    }

    /** UX issues across all runs (or one run), with filters, ID/title search and sorting. */
    @GetMapping("/findings")
    public List<FindingStore.FindingListItem> search(@RequestParam(required = false) String run,
            @RequestParam(required = false) String severity, @RequestParam(required = false) String priority,
            @RequestParam(required = false) String category, @RequestParam(required = false) String persona,
            @RequestParam(required = false) String journey, @RequestParam(required = false) String status,
            @RequestParam(required = false) String tier, @RequestParam(required = false) String q,
            @RequestParam(required = false) String sort, @RequestParam(defaultValue = "500") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        if (run != null && !run.isBlank()) {
            try {
                UUID.fromString(run);
            } catch (IllegalArgumentException e) {
                throw ApiErrors.badRequest("run must be a test run id");
            }
        }
        return findings.search(new FindingStore.Filter(run, severity, priority, category, persona, journey, status, tier, q, sort),
                limit, offset);
    }

    /** Exact lookup by finding ID (e.g. UXF-0028, uxf-28 or 28). */
    @GetMapping("/findings/lookup")
    public Map<String, Object> lookup(@RequestParam String id) {
        if (FindingStore.normalizePublicId(id) == null) {
            throw ApiErrors.badRequest("Finding IDs look like UXF-0028");
        }
        Finding f = findings.findByPublicId(id).orElseThrow(() -> ApiErrors.notFound("Finding " + id.trim().toUpperCase()));
        return Map.of("id", f.id(), "publicId", f.publicId(), "title", f.title(), "severity", f.severity(), "priority", f.priority(),
                "status", f.status());
    }

    @GetMapping("/findings/{id}")
    public Map<String, Object> detail(@PathVariable String id) {
        Finding f = resolve(id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("finding", f);
        m.put("evidence", findings.evidence(f.id()).stream().map(e -> annotator.view(e, e.type(), e.targetDescriptor())).toList());
        m.put("reviews", findings.reviewEvents(f.id()));
        if (f.duplicateOfId() != null) {
            findings.find(f.duplicateOfId()).ifPresent(d -> m.put("duplicateOf", Map.of("id", d.id(), "publicId", d.publicId(), "title", d.title())));
        }
        if (f.previousFindingId() != null) {
            findings.find(f.previousFindingId()).ifPresent(p -> m.put("previousOccurrence", Map.of("id", p.id(), "publicId", p.publicId(),
                    "status", p.status(), "createdAt", p.createdAt())));
        }
        store.findEvaluation(f.evaluationId()).ifPresent(e -> {
            Map<String, Object> run = new LinkedHashMap<>();
            run.put("id", e.id());
            run.put("name", e.name());
            run.put("createdAt", e.createdAt());
            run.put("mode", e.mode());
            targets.find(e.targetVersionId()).ifPresent(t -> run.put("target", t.appName() + " — " + t.versionLabel()));
            m.put("run", run);
        });
        m.put("canReview", currentUser.canReview());
        m.put("jira", findings.jiraFor(f.correlationKey()).orElse(null));
        m.put("jiraConfigured", jiraConfigured.getAsBoolean());
        return m;
    }

    @PostMapping("/findings/{id}/reviews")
    public Map<String, Object> review(@PathVariable String id, @RequestBody ReviewService.ReviewRequest req) {
        Finding f = resolve(id);
        reviews.review(f.id(), withReviewer(req));
        return detail(String.valueOf(f.id()));
    }

    @PostMapping("/findings/{id}/classification")
    public Map<String, Object> classify(@PathVariable String id, @RequestBody ReviewService.ClassificationRequest req) {
        Finding f = resolve(id);
        reviews.classify(f.id(), new ReviewService.ClassificationRequest(req.severity(), req.priority(), req.reason(),
                currentUser.nameOr(req.reviewer()), req.expectedVersion()));
        return detail(String.valueOf(f.id()));
    }

    @GetMapping("/comparisons")
    public Map<String, Object> compare(@RequestParam UUID base, @RequestParam UUID target) {
        return comparison.compare(base, target);
    }

    @GetMapping("/evaluations/{id}/report")
    public ResponseEntity<?> report(@PathVariable UUID id, @RequestParam(defaultValue = "json") String format,
            @RequestParam(required = false) UUID compareWith) throws java.io.IOException {
        if ("pdf".equalsIgnoreCase(format) || "xlsx".equalsIgnoreCase(format)) {
            store.findEvaluation(id).orElseThrow(() -> ApiErrors.notFound("Test run"));
            boolean pdf = "pdf".equalsIgnoreCase(format);
            java.nio.file.Path tmp = java.nio.file.Files.createTempFile("ux-report-", pdf ? ".pdf" : ".xlsx");
            try (var out = java.nio.file.Files.newOutputStream(tmp)) {
                if (pdf) {
                    exporter.pdf(id, compareWith, out);
                } else {
                    exporter.xlsx(id, out);
                }
            } catch (RuntimeException | java.io.IOException e) {
                java.nio.file.Files.deleteIfExists(tmp);
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
                        "The report could not be generated: " + e.getClass().getSimpleName());
            }
            long size = java.nio.file.Files.size(tmp);
            var resource = new org.springframework.core.io.FileSystemResource(tmp) {
                @Override
                public java.io.InputStream getInputStream() throws java.io.IOException {
                    // Delete the temporary file once the response has been streamed.
                    return java.nio.file.Files.newInputStream(tmp, java.nio.file.StandardOpenOption.DELETE_ON_CLOSE);
                }
            };
            String date = java.time.LocalDate.now().toString();
            return ResponseEntity.ok()
                    .contentType(pdf ? MediaType.APPLICATION_PDF
                            : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .contentLength(size)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"ux-test-report-" + date + "-" + id.toString().substring(0, 8)
                            + (pdf ? ".pdf" : ".xlsx") + "\"")
                    .header("X-Content-Type-Options", "nosniff")
                    .body(resource);
        }
        if ("html".equalsIgnoreCase(format)) {
            String html = reports.html(id);
            return ResponseEntity.ok().contentType(MediaType.TEXT_HTML)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"ux-report-" + id + ".html\"")
                    .header("Content-Security-Policy", "default-src 'none'; img-src data:; style-src 'unsafe-inline'")
                    .body(html);
        }
        return ResponseEntity.ok(reports.json(id));
    }

    private ReviewService.ReviewRequest withReviewer(ReviewService.ReviewRequest req) {
        return new ReviewService.ReviewRequest(req.decision(), currentUser.nameOr(req.reviewer()), req.comment(), req.expectedVersion(),
                req.duplicateOfId(), req.revisedDescription(), req.revisedSuggestedFix());
    }

    /** Accepts the numeric id or the public finding ID, so /issues/UXF-0028 deep links work. */
    private Finding resolve(String id) {
        if (id.matches("\\d{1,18}")) {
            return findings.find(Long.parseLong(id)).orElseThrow(() -> ApiErrors.notFound("Finding"));
        }
        return findings.findByPublicId(id).orElseThrow(() -> ApiErrors.notFound("Finding " + id));
    }
}
