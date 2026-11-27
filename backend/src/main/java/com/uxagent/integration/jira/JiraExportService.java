package com.uxagent.integration.jira;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.uxagent.common.ApiErrors;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Finding;
import com.uxagent.integration.jira.JiraClient.FailureKind;
import com.uxagent.integration.jira.JiraClient.JiraException;
import com.uxagent.report.ReportExporter;
import com.uxagent.target.TargetService;

/**
 * Exports accepted findings to Jira at most once per UX issue.
 *
 * <p>Duplicate prevention combines: a deterministic correlation key per issue (app + journey + fingerprint), a
 * {@code jira_issue} row per key (primary key = uniqueness) used as a claim with a state machine, a Jira-side marker label
 * searched before every create, and explicit handling of ambiguous outcomes (timeout/connection loss after the create
 * request was sent → NEEDS_RECONCILIATION; the next attempt searches Jira first and never retries blindly).
 * Export never changes the review status; rejecting a finding never deletes its Jira issue.
 */
@Service
public class JiraExportService implements ReportExporter.JiraKeys {

    public enum Action { EXPORT, RELINK }

    public record Outcome(String state, String issueKey, String issueUrl, String message) {
    }

    private record Row(String state, String issueKey, String issueId, String issueUrl, boolean reused, OffsetDateTime claimedAt,
            OffsetDateTime updatedAt, String lastError) {
    }

    private final JiraClient client;
    private final JiraProperties props;
    private final FindingStore findings;
    private final EvaluationStore store;
    private final TargetService targets;
    private final JdbcClient jdbc;

    public JiraExportService(JiraClient client, JiraProperties props, FindingStore findings, EvaluationStore store, TargetService targets,
            JdbcClient jdbc) {
        this.client = client;
        this.props = props;
        this.findings = findings;
        this.store = store;
        this.targets = targets;
        this.jdbc = jdbc;
    }

    public boolean configured() {
        return client.configured();
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("configured", client.configured());
        if (client.configured()) {
            m.put("deployment", props.deployment());
            m.put("baseUrl", props.baseUrl());
            m.put("projectKey", props.projectKey());
            m.put("issueType", props.issueType());
        }
        return m;
    }

    public Map<String, Object> testConnection() {
        try {
            return Map.of("ok", true, "message", client.testConnection());
        } catch (JiraException e) {
            return Map.of("ok", false, "message", e.getMessage());
        }
    }

    @Override
    public Optional<String> keyFor(Finding f) {
        return findings.jiraFor(f.correlationKey()).map(FindingStore.JiraLink::issueKey);
    }

    public Outcome export(long findingId, Action action, String actor) {
        if (!client.configured()) {
            throw ApiErrors.conflict("Jira export is not configured");
        }
        Finding f = findings.find(findingId).orElseThrow(() -> ApiErrors.notFound("Finding"));
        if (!List.of("ACCEPTED", "FIXED").contains(f.status())) {
            throw ApiErrors.conflict("Only accepted issues can be exported to Jira (current status: " + f.status() + ")");
        }
        String key = f.correlationKey();
        if (key == null) {
            throw ApiErrors.conflict("This finding has no stable identity for Jira export");
        }

        // 1. Try to become the exporter for this correlation key.
        int inserted = jdbc.sql("""
                insert into jira_issue (correlation_key, state, project_key, first_finding_id, claimed_by, claimed_at, attempts)
                values (:k, 'PENDING', :p, :f, :u, now(), 1) on conflict (correlation_key) do nothing""")
                .param("k", key).param("p", props.projectKey()).param("f", f.id()).param("u", actor).update();
        if (inserted == 0) {
            Row row = load(key);
            switch (row.state()) {
                case "LINKED" -> {
                    return reuseExisting(f, key, row, actor);
                }
                case "PENDING" -> {
                    boolean stale = row.claimedAt() == null || row.claimedAt().isBefore(OffsetDateTime.now().minus(props.staleClaim()));
                    if (!stale || !claim(key, "PENDING", actor, true)) {
                        throw ApiErrors.conflict("This issue is being exported right now; refresh in a moment");
                    }
                }
                case "NEEDS_RECONCILIATION" -> {
                    if (row.updatedAt() != null && row.updatedAt().isAfter(OffsetDateTime.now().minus(props.reconcileCooldown()))) {
                        throw ApiErrors.conflict("Jira did not confirm the last attempt. Checking again is possible after "
                                + props.reconcileCooldown().toSeconds() + " seconds, so Jira's search has time to show the issue if it was created.");
                    }
                    if (!claim(key, "NEEDS_RECONCILIATION", actor, false)) {
                        throw ApiErrors.conflict("Another export attempt started; refresh in a moment");
                    }
                }
                case "FAILED" -> {
                    if (!claim(key, "FAILED", actor, false)) {
                        throw ApiErrors.conflict("Another export attempt started; refresh in a moment");
                    }
                }
                case "INVALID_LINK" -> {
                    if (action != Action.RELINK) {
                        throw ApiErrors.conflict("The linked Jira issue " + row.issueKey()
                                + " no longer exists or is not accessible. Use “Search Jira and relink” after checking Jira.");
                    }
                    if (!claim(key, "INVALID_LINK", actor, false)) {
                        throw ApiErrors.conflict("Another export attempt started; refresh in a moment");
                    }
                }
                default -> throw ApiErrors.conflict("Unexpected Jira state " + row.state());
            }
        }

        // 2. We hold the claim: search Jira for the marker first, create only if nothing carries it.
        List<JiraClient.Issue> existing;
        try {
            existing = client.searchByLabel(key);
        } catch (JiraException e) {
            return finishFailed(f, key, actor, e, "Could not search Jira, so nothing was created: ");
        }
        if (!existing.isEmpty()) {
            JiraClient.Issue i = existing.get(0);
            linked(key, i, true);
            audit(f, actor, "Linked existing Jira issue " + i.key() + " (found by marker " + key + ")", i.key());
            return new Outcome("REUSED", i.key(), i.url(), "An existing Jira issue for this problem was found and linked; no new issue was created.");
        }
        try {
            JiraClient.Issue created = client.create(fields(f, key));
            linked(key, created, false);
            audit(f, actor, "Created Jira issue " + created.key(), created.key());
            return new Outcome("LINKED", created.key(), created.url(), "Jira issue " + created.key() + " created.");
        } catch (JiraException e) {
            if (e.kind() == FailureKind.AMBIGUOUS) {
                jdbc.sql("update jira_issue set state = 'NEEDS_RECONCILIATION', last_error = :e, claimed_by = null, claimed_at = null, updated_at = now() where correlation_key = :k")
                        .param("e", e.getMessage()).param("k", key).update();
                audit(f, actor, "Jira did not confirm the export: " + e.getMessage(), null);
                return new Outcome("NEEDS_RECONCILIATION", null, null, e.getMessage()
                        + ". The next attempt will search Jira first and link the issue if it exists, instead of creating another one.");
            }
            return finishFailed(f, key, actor, e, "Jira export failed: ");
        }
    }

    private Outcome reuseExisting(Finding f, String key, Row row, String actor) {
        try {
            Optional<JiraClient.Issue> issue = client.get(row.issueKey());
            if (issue.isEmpty()) {
                jdbc.sql("update jira_issue set state = 'INVALID_LINK', last_error = :e, updated_at = now() where correlation_key = :k")
                        .param("e", "Issue " + row.issueKey() + " was not found in Jira").param("k", key).update();
                audit(f, actor, "Linked Jira issue " + row.issueKey() + " no longer exists", row.issueKey());
                return new Outcome("INVALID_LINK", row.issueKey(), row.issueUrl(),
                        "The linked Jira issue " + row.issueKey() + " was deleted or is not accessible. Nothing new was created.");
            }
            jdbc.sql("update jira_issue set last_verified_at = now(), updated_at = now() where correlation_key = :k").param("k", key).update();
        } catch (JiraException e) {
            return new Outcome(row.reused() ? "REUSED" : "LINKED", row.issueKey(), row.issueUrl(),
                    "Already exported as " + row.issueKey() + " (could not verify it right now: " + e.getMessage() + ").");
        }
        // Record the link once per issue occurrence (e.g. the same problem in a later run); repeated clicks change nothing
        // and would only fill the history with "changed jira from null to KEY" entries.
        boolean alreadyRecorded = jdbc.sql("select count(*) from review_event where finding_id = :f and action = 'JIRA_EXPORT' and new_value = :k")
                .param("f", f.id()).param("k", row.issueKey()).query(Integer.class).single() > 0;
        if (!alreadyRecorded) {
            audit(f, actor, "Linked to Jira issue " + row.issueKey() + ", already exported for this problem", row.issueKey());
        }
        return new Outcome(row.reused() ? "REUSED" : "LINKED", row.issueKey(), row.issueUrl(),
                "Already exported as " + row.issueKey() + "; the existing issue was reused.");
    }

    private Outcome finishFailed(Finding f, String key, String actor, JiraException e, String prefix) {
        jdbc.sql("update jira_issue set state = 'FAILED', last_error = :e, claimed_by = null, claimed_at = null, updated_at = now() where correlation_key = :k and state = 'PENDING'")
                .param("e", e.getMessage()).param("k", key).update();
        audit(f, actor, prefix + e.getMessage(), null);
        return new Outcome("FAILED", null, null, prefix + e.getMessage());
    }

    private boolean claim(String key, String fromState, String actor, boolean staleOnly) {
        String extra = staleOnly ? " and (claimed_at is null or claimed_at < now() - make_interval(secs => :stale))" : "";
        var spec = jdbc.sql("update jira_issue set state = 'PENDING', claimed_by = :u, claimed_at = now(), attempts = attempts + 1, updated_at = now() "
                + "where correlation_key = :k and state = :s" + extra).param("u", actor).param("k", key).param("s", fromState);
        if (staleOnly) {
            spec = spec.param("stale", (double) props.staleClaim().toSeconds());
        }
        return spec.update() == 1;
    }

    private void linked(String key, JiraClient.Issue i, boolean reused) {
        jdbc.sql("""
                update jira_issue set state = 'LINKED', issue_key = :ik, issue_id = :id, issue_url = :u, reused = :r, last_error = null,
                    claimed_by = null, claimed_at = null, last_verified_at = now(), updated_at = now()
                where correlation_key = :k""")
                .param("ik", i.key()).param("id", i.id()).param("u", i.url()).param("r", reused).param("k", key).update();
    }

    private Row load(String key) {
        return jdbc.sql("select state, issue_key, issue_id, issue_url, reused, claimed_at, updated_at, last_error from jira_issue where correlation_key = :k")
                .param("k", key)
                .query((rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5),
                        rs.getObject(6, OffsetDateTime.class), rs.getObject(7, OffsetDateTime.class), rs.getString(8)))
                .single();
    }

    private void audit(Finding f, String actor, String message, String issueKey) {
        findings.insertReviewEvent(f.id(), "JIRA_EXPORT", f.status(), f.status(), actor, message, "jira", null, issueKey);
    }

    /** Issue fields: concise defect with reproduction steps, reviewed severity/priority, and the marker label. */
    Map<String, Object> fields(Finding f, String key) {
        var evaluation = store.findEvaluation(f.evaluationId()).orElse(null);
        var target = evaluation == null ? null : targets.find(evaluation.targetVersionId()).orElse(null);
        List<String> steps = new ArrayList<>();
        steps.add("Open " + (target == null ? "the application" : target.baseUrl()) + " (journey: " + f.journeyKey() + ").");
        findings.evidence(f.id()).stream().limit(4).forEach(e -> steps.add("As persona " + e.personaKey() + ", on page '"
                + (e.pageKey() == null ? "?" : e.pageKey()) + "' (recorded step " + (e.stepSeq() == null ? "—" : e.stepSeq()) + "): " + e.summary()));
        String link = props.appPublicUrl() == null || props.appPublicUrl().isBlank() ? null
                : props.appPublicUrl().replaceAll("/+$", "") + "/issues/" + f.publicId();
        List<String> labels = new ArrayList<>(List.of("ux-agent", key, "severity-" + f.severity().toLowerCase(Locale.ROOT),
                "priority-" + f.priority().toLowerCase(Locale.ROOT)));
        props.labels().forEach(l -> labels.add(l.replaceAll("\\s+", "-")));
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("project", Map.of("key", props.projectKey()));
        fields.put("issuetype", Map.of("name", props.issueType()));
        String summary = "[UX] " + f.title();
        fields.put("summary", summary.length() > 240 ? summary.substring(0, 240) : summary);
        fields.put("labels", labels);
        List<String[]> facts = List.of(
                new String[] { "Severity (reviewed)", cap(f.severity()) },
                new String[] { "Priority (reviewed)", f.priority() },
                new String[] { "Target", target == null ? "—" : target.appName() + " — " + target.versionLabel() },
                new String[] { "Journey", f.journeyKey() },
                new String[] { "Personas", String.join(", ", f.personasAffected()) },
                new String[] { "Finding", f.publicId() + (link == null ? "" : " — " + link) },
                new String[] { "UX-Agent-ID", key });
        if ("3".equals(props.apiVersion())) {
            fields.put("description", adf(f, steps, facts));
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append("*What happened*\n").append(f.description()).append("\n\n");
            sb.append("*Why it matters*\n").append(f.userImpact()).append("\n\n*Steps to reproduce*\n");
            steps.forEach(s -> sb.append("# ").append(s).append('\n'));
            sb.append("\n*Expected behaviour*\n").append(f.suggestedFix()).append("\n\n");
            if (f.technicalDetails() != null) {
                sb.append("*Technical details*\n{noformat}\n").append(f.technicalDetails()).append("\n{noformat}\n\n");
            }
            facts.forEach(x -> sb.append("*").append(x[0]).append(":* ").append(x[1]).append('\n'));
            fields.put("description", sb.toString());
        }
        return fields;
    }

    private static Map<String, Object> adf(Finding f, List<String> steps, List<String[]> facts) {
        List<Object> content = new ArrayList<>();
        content.add(heading("What happened"));
        content.add(paragraph(text(f.description())));
        content.add(heading("Why it matters"));
        content.add(paragraph(text(f.userImpact())));
        content.add(heading("Steps to reproduce"));
        content.add(Map.of("type", "orderedList", "content", steps.stream().map(s -> Map.of("type", "listItem", "content", List.of(paragraph(text(s))))).toList()));
        content.add(heading("Expected behaviour"));
        content.add(paragraph(text(f.suggestedFix())));
        if (f.technicalDetails() != null) {
            content.add(heading("Technical details"));
            content.add(Map.of("type", "codeBlock", "content", List.of(text(f.technicalDetails()))));
        }
        content.add(heading("Details"));
        content.add(Map.of("type", "bulletList", "content", facts.stream().map(x -> Map.of("type", "listItem", "content",
                List.of(paragraph(Map.of("type", "text", "text", x[0] + ": ", "marks", List.of(Map.of("type", "strong"))), text(x[1]))))).toList()));
        return Map.of("type", "doc", "version", 1, "content", content);
    }

    private static Map<String, Object> heading(String t) {
        return Map.of("type", "heading", "attrs", Map.of("level", 3), "content", List.of(text(t)));
    }

    private static Map<String, Object> paragraph(Object... parts) {
        return Map.of("type", "paragraph", "content", List.of(parts));
    }

    private static Map<String, Object> text(String t) {
        return Map.of("type", "text", "text", t == null || t.isEmpty() ? "—" : t);
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? "" : s.charAt(0) + s.substring(1).toLowerCase(Locale.ROOT);
    }
}
