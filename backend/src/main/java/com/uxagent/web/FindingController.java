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
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Finding;
import com.uxagent.report.ReportService;
import com.uxagent.review.ReviewService;

/** Findings, review decisions, comparison and report export. */
@RestController
@RequestMapping("/api")
public class FindingController {

    private final FindingStore findings;
    private final ReviewService reviews;
    private final ComparisonService comparison;
    private final ReportService reports;

    public FindingController(FindingStore findings, ReviewService reviews, ComparisonService comparison, ReportService reports) {
        this.findings = findings;
        this.reviews = reviews;
        this.comparison = comparison;
        this.reports = reports;
    }

    @GetMapping("/evaluations/{id}/findings")
    public List<Finding> list(@PathVariable UUID id, @RequestParam(required = false) String severity,
            @RequestParam(required = false) String category, @RequestParam(required = false) String persona,
            @RequestParam(required = false) String journey, @RequestParam(required = false) String status,
            @RequestParam(required = false) String tier) {
        return findings.list(id, new FindingStore.Filter(severity, category, persona, journey, status, tier));
    }

    @GetMapping("/findings/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        Finding f = findings.find(id).orElseThrow(() -> ApiErrors.notFound("Finding"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("finding", f);
        m.put("evidence", findings.evidence(id));
        m.put("reviews", findings.reviewEvents(id));
        if (f.duplicateOfId() != null) {
            findings.find(f.duplicateOfId()).ifPresent(d -> m.put("duplicateOf", Map.of("id", d.id(), "publicId", d.publicId(), "title", d.title())));
        }
        return m;
    }

    @PostMapping("/findings/{id}/reviews")
    public Map<String, Object> review(@PathVariable long id, @RequestBody ReviewService.ReviewRequest req) {
        reviews.review(id, req);
        return detail(id);
    }

    @GetMapping("/comparisons")
    public Map<String, Object> compare(@RequestParam UUID base, @RequestParam UUID target) {
        return comparison.compare(base, target);
    }

    @GetMapping("/evaluations/{id}/report")
    public ResponseEntity<?> report(@PathVariable UUID id, @RequestParam(defaultValue = "json") String format) {
        if ("html".equalsIgnoreCase(format)) {
            String html = reports.html(id);
            return ResponseEntity.ok().contentType(MediaType.TEXT_HTML)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"ux-report-" + id + ".html\"")
                    .header("Content-Security-Policy", "default-src 'none'; img-src data:; style-src 'unsafe-inline'")
                    .body(html);
        }
        return ResponseEntity.ok(reports.json(id));
    }
}
