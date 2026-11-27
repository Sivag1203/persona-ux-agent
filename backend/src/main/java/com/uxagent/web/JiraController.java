package com.uxagent.web;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.uxagent.common.ApiErrors;
import com.uxagent.findings.FindingStore;
import com.uxagent.integration.jira.JiraExportService;

/** Jira export of a finding (reviewers) and integration status / connection test (administrators). */
@RestController
public class JiraController {

    public record ExportRequest(String action) {
    }

    private final JiraExportService jira;
    private final FindingStore findings;
    private final FindingController findingController;
    private final CurrentUser user;

    public JiraController(JiraExportService jira, FindingStore findings, FindingController findingController, CurrentUser user) {
        this.jira = jira;
        this.findings = findings;
        this.findingController = findingController;
        this.user = user;
    }

    @PostMapping("/api/findings/{id}/jira")
    public Map<String, Object> export(@PathVariable String id, @RequestBody(required = false) ExportRequest req) {
        var f = id.matches("\\d{1,18}") ? findings.find(Long.parseLong(id)) : findings.findByPublicId(id);
        var finding = f.orElseThrow(() -> ApiErrors.notFound("Finding"));
        JiraExportService.Action action;
        try {
            action = JiraExportService.Action.valueOf(req == null || req.action() == null ? "EXPORT" : req.action().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw ApiErrors.badRequest("action must be EXPORT or RELINK");
        }
        var outcome = jira.export(finding.id(), action, user.nameOr("system"));
        Map<String, Object> detail = new java.util.LinkedHashMap<>(findingController.detail(String.valueOf(finding.id())));
        detail.put("jiraOutcome", outcome);
        return detail;
    }

    @GetMapping("/api/admin/jira")
    public Map<String, Object> status() {
        return jira.status();
    }

    @PostMapping("/api/admin/jira/test")
    public Map<String, Object> test() {
        if (!jira.configured()) {
            return Map.of("ok", false, "message", "Jira is not configured.");
        }
        return jira.testConnection();
    }
}
