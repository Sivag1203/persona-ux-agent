package com.uxagent.findings;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.uxagent.common.Json;

@Repository
public class FindingStore {

    public static final Set<String> SEVERITIES = Set.of("CRITICAL", "HIGH", "MEDIUM", "LOW");
    public static final Set<String> PRIORITIES = Set.of("P0", "P1", "P2", "P3");

    public record Finding(long id, String publicId, UUID evaluationId, String fingerprint, String journeyKey, String pageKey,
            String title, String category, String ruleId, List<String> wcagRefs, String description, String userImpact,
            String suggestedFix, String textSource, Map<String, Object> aiExplanation, String severity, String suggestedSeverity,
            boolean severityOverridden, String priority, String suggestedPriority, boolean priorityOverridden, double priorityScore,
            Map<String, Object> scoreBreakdown, double confidence, String evidenceTier, List<String> personasAffected,
            int occurrences, String occurrence, Long previousFindingId, String status, Long duplicateOfId, int revision, int version,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, String correlationKey, String technicalDetails) {
    }

    /** Jira link state for a finding (via its correlation key). */
    public record JiraLink(String state, String issueKey, String issueUrl, String message, OffsetDateTime updatedAt) {
    }

    /** Row for cross-run lists: the finding plus the run/target context a tester needs. */
    public record FindingListItem(Finding finding, String runName, String targetLabel, OffsetDateTime runCreatedAt, JiraLink jira) {
    }

    public record NewFinding(UUID evaluationId, String fingerprint, String journeyKey, String pageKey, String title,
            String category, String ruleId, List<String> wcagRefs, String description, String userImpact, String suggestedFix,
            String severity, String suggestedPriority, double priorityScore, Map<String, Object> scoreBreakdown, double confidence,
            String evidenceTier, List<String> personasAffected, int occurrences, String correlationKey) {
    }

    /** Stable cross-run identity of a UX issue in one application: also the Jira-side marker label. */
    public static String correlationKey(String appName, String journeyKey, String fingerprint) {
        return "uxa-" + com.uxagent.catalog.CatalogService.sha256(appName + "|" + journeyKey + "|" + fingerprint).substring(0, 20);
    }

    public record Evidence(long observationId, UUID runId, String personaKey, Integer stepSeq, String type, String tier,
            String pageKey, String targetDescriptor, String summary, Map<String, Object> data, UUID artifactId,
            UUID screenshotArtifactId) {
    }

    public record ReviewEvent(long id, long findingId, String action, String fromStatus, String toStatus, String reviewer,
            String comment, String field, String oldValue, String newValue, OffsetDateTime createdAt) {
    }

    public record Filter(String evaluationId, String severity, String priority, String category, String persona, String journey,
            String status, String tier, String query, String sort) {

        public static Filter none() {
            return new Filter(null, null, null, null, null, null, null, null, null, null);
        }
    }

    private final JdbcClient jdbc;
    private final Json json;

    public FindingStore(JdbcClient jdbc, Json json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Inserts a finding unless one with the same fingerprint already exists for the evaluation. Returns its id. */
    public long insertIfAbsent(NewFinding f) {
        Optional<Long> existing = jdbc.sql("select id from finding where evaluation_id = :e and fingerprint = :f")
                .param("e", f.evaluationId()).param("f", f.fingerprint()).query(Long.class).optional();
        if (existing.isPresent()) {
            return existing.get();
        }
        long seq = jdbc.sql("select nextval('finding_public_seq')").query(Long.class).single();
        return jdbc.sql("""
                insert into finding (public_id, evaluation_id, fingerprint, journey_key, page_key, title, category, rule_id,
                    wcag_refs, description, user_impact, suggested_fix, text_source, severity, suggested_severity, priority,
                    suggested_priority, priority_score, score_breakdown, confidence, evidence_tier, personas_affected, occurrences,
                    correlation_key)
                values (:pid, :e, :fp, :j, :p, :t, :c, :r, cast(:w as jsonb), :d, :ui, :sf, 'TEMPLATE', :s, :s, :pr, :pr, :ps,
                    cast(:sb as jsonb), :conf, :tier, cast(:pa as jsonb), :o, :ck)
                returning id""")
                .param("pid", String.format("UXF-%04d", seq)).param("e", f.evaluationId()).param("fp", f.fingerprint())
                .param("j", f.journeyKey()).param("p", f.pageKey()).param("t", truncate(f.title(), 300)).param("c", f.category())
                .param("r", f.ruleId()).param("w", json.write(f.wcagRefs())).param("d", f.description())
                .param("ui", f.userImpact()).param("sf", f.suggestedFix()).param("s", f.severity()).param("pr", f.suggestedPriority())
                .param("ps", BigDecimal.valueOf(f.priorityScore())).param("sb", json.write(f.scoreBreakdown()))
                .param("conf", BigDecimal.valueOf(f.confidence())).param("tier", f.evidenceTier())
                .param("pa", json.write(f.personasAffected())).param("o", f.occurrences()).param("ck", f.correlationKey())
                .query(Long.class).single();
    }

    /**
     * The most recent earlier finding with the same fingerprint and journey for the same application (any version):
     * the basis for "recurring" and for carrying reviewer overrides forward.
     */
    public Optional<Finding> previousOccurrence(String fingerprint, String journeyKey, String appName, UUID excludeEvaluation) {
        return jdbc.sql("""
                select f.* from finding f
                join evaluation e on e.id = f.evaluation_id
                join target_version t on t.id = e.target_version_id
                where f.fingerprint = :fp and f.journey_key = :j and t.app_name = :app and f.evaluation_id <> :ex
                order by f.created_at desc limit 1""")
                .param("fp", fingerprint).param("j", journeyKey).param("app", appName).param("ex", excludeEvaluation)
                .query(this::map).optional();
    }

    public void markRecurring(long id, long previousId, String severity, boolean severityOverridden, String priority,
            boolean priorityOverridden) {
        jdbc.sql("""
                update finding set occurrence = 'RECURRING', previous_finding_id = :prev,
                    severity = case when :so then :s else severity end, severity_overridden = :so,
                    priority = case when :po then :p else priority end, priority_overridden = :po
                where id = :id""")
                .param("prev", previousId).param("so", severityOverridden).param("s", severity)
                .param("po", priorityOverridden).param("p", priority).param("id", id).update();
    }

    public void addEvidence(long findingId, long observationId, UUID runId, String personaKey, Integer stepSeq) {
        jdbc.sql("""
                insert into finding_evidence (finding_id, observation_id, run_id, persona_key, step_seq)
                values (:f, :o, :r, :p, :s) on conflict do nothing""")
                .param("f", findingId).param("o", observationId).param("r", runId).param("p", personaKey).param("s", stepSeq)
                .update();
    }

    public int countForEvaluation(UUID evaluationId) {
        return jdbc.sql("select count(*) from finding where evaluation_id = :e").param("e", evaluationId).query(Integer.class).single();
    }

    public List<Finding> list(UUID evaluationId, Filter filter) {
        Filter f = filter == null ? Filter.none() : filter;
        return search(new Filter(evaluationId.toString(), f.severity(), f.priority(), f.category(), f.persona(), f.journey(),
                f.status(), f.tier(), f.query(), f.sort()), 2000, 0).stream().map(FindingListItem::finding).toList();
    }

    /** Filtered, sorted list across all runs (or one run when evaluationId is set). */
    public List<FindingListItem> search(Filter filter, int limit, int offset) {
        Filter f = filter == null ? Filter.none() : filter;
        StringBuilder sql = new StringBuilder("""
                select f.*, e.name as run_name, e.created_at as run_created_at,
                       t.app_name || ' — ' || t.version_label as target_label,
                       j.state as jira_state, j.issue_key as jira_key, j.issue_url as jira_url, j.last_error as jira_error,
                       j.reused as jira_reused, j.updated_at as jira_updated
                from finding f join evaluation e on e.id = f.evaluation_id join target_version t on t.id = e.target_version_id
                left join jira_issue j on j.correlation_key = f.correlation_key
                where 1 = 1""");
        Map<String, Object> params = new LinkedHashMap<>();
        if (notBlank(f.evaluationId())) { sql.append(" and f.evaluation_id = :e"); params.put("e", UUID.fromString(f.evaluationId())); }
        if (notBlank(f.severity())) { sql.append(" and f.severity = :sev"); params.put("sev", f.severity()); }
        if (notBlank(f.priority())) { sql.append(" and f.priority = :pri"); params.put("pri", f.priority()); }
        if (notBlank(f.category())) { sql.append(" and f.category = :cat"); params.put("cat", f.category()); }
        if (notBlank(f.status())) {
            if ("OPEN".equals(f.status())) {
                sql.append(" and f.status in ('OPEN', 'REOPENED')");
            } else {
                sql.append(" and f.status = :st");
                params.put("st", f.status());
            }
        }
        if (notBlank(f.tier())) { sql.append(" and f.evidence_tier = :tier"); params.put("tier", f.tier()); }
        if (notBlank(f.journey())) { sql.append(" and f.journey_key = :j"); params.put("j", f.journey()); }
        if (notBlank(f.persona())) {
            sql.append(" and f.personas_affected @> cast(:pers as jsonb)");
            params.put("pers", json.write(List.of(f.persona())));
        }
        if (notBlank(f.query())) {
            sql.append(" and (upper(f.public_id) like :q or lower(f.title) like :qt)");
            params.put("q", "%" + f.query().trim().toUpperCase() + "%");
            params.put("qt", "%" + f.query().trim().toLowerCase() + "%");
        }
        sql.append(switch (f.sort() == null ? "" : f.sort()) {
            case "severity" -> " order by case f.severity when 'CRITICAL' then 0 when 'HIGH' then 1 when 'MEDIUM' then 2 else 3 end, f.priority, f.id";
            case "newest" -> " order by f.created_at desc, f.id desc";
            case "id" -> " order by f.id";
            case "score" -> " order by f.priority_score desc, f.id";
            default -> " order by f.priority, case f.severity when 'CRITICAL' then 0 when 'HIGH' then 1 when 'MEDIUM' then 2 else 3 end, f.priority_score desc, f.id";
        });
        sql.append(" limit :lim offset :off");
        params.put("lim", Math.max(1, Math.min(5000, limit)));
        params.put("off", Math.max(0, offset));
        var spec = jdbc.sql(sql.toString());
        for (var e : params.entrySet()) {
            spec = spec.param(e.getKey(), e.getValue());
        }
        return spec.query((rs, i) -> new FindingListItem(map(rs, i), rs.getString("run_name"), rs.getString("target_label"),
                rs.getObject("run_created_at", OffsetDateTime.class), jiraLink(rs.getString("jira_state"), rs.getBoolean("jira_reused"),
                        rs.getString("jira_key"), rs.getString("jira_url"), rs.getString("jira_error"), rs.getObject("jira_updated", OffsetDateTime.class))))
                .list();
    }

    static JiraLink jiraLink(String state, boolean reused, String key, String url, String error, OffsetDateTime updated) {
        if (state == null) {
            return null;
        }
        return new JiraLink("LINKED".equals(state) && reused ? "REUSED" : state, key, url, error, updated);
    }

    public Optional<JiraLink> jiraFor(String correlationKey) {
        if (correlationKey == null) {
            return Optional.empty();
        }
        return jdbc.sql("select state, reused, issue_key, issue_url, last_error, updated_at from jira_issue where correlation_key = :k")
                .param("k", correlationKey)
                .query((rs, i) -> jiraLink(rs.getString(1), rs.getBoolean(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, OffsetDateTime.class))).optional();
    }

    public Optional<Finding> find(long id) {
        return jdbc.sql("select * from finding where id = :id").param("id", id).query(this::map).optional();
    }

    /** Exact lookup by the stable public identifier (case-insensitive, "uxf-28" and "28" accepted). */
    public Optional<Finding> findByPublicId(String publicId) {
        String normalized = normalizePublicId(publicId);
        if (normalized == null) {
            return Optional.empty();
        }
        return jdbc.sql("select * from finding where public_id = :p").param("p", normalized).query(this::map).optional();
    }

    public static String normalizePublicId(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().toUpperCase();
        if (s.matches("\\d{1,9}")) {
            return String.format("UXF-%04d", Long.parseLong(s));
        }
        if (s.matches("UXF-?\\d{1,9}")) {
            return String.format("UXF-%04d", Long.parseLong(s.replaceAll("\\D", "")));
        }
        return null;
    }

    public List<Evidence> evidence(long findingId) {
        return jdbc.sql("""
                select o.id as oid, fe.run_id, fe.persona_key, o.step_seq, o.type, o.tier, o.page_key, o.target_descriptor,
                       o.summary, o.data, o.artifact_id, s.screenshot_artifact_id
                from finding_evidence fe
                join observation o on o.id = fe.observation_id
                left join run_step s on s.run_id = o.run_id and s.seq = o.step_seq
                where fe.finding_id = :f order by fe.persona_key, o.id""")
                .param("f", findingId)
                .query((rs, i) -> {
                    int seq = rs.getInt("step_seq");
                    return new Evidence(rs.getLong("oid"), rs.getObject("run_id", UUID.class), rs.getString("persona_key"),
                            rs.wasNull() ? null : seq, rs.getString("type"), rs.getString("tier"), rs.getString("page_key"),
                            rs.getString("target_descriptor"), rs.getString("summary"), json.map(rs.getString("data")),
                            rs.getObject("artifact_id", UUID.class),
                            rs.getObject("screenshot_artifact_id", UUID.class));
                }).list();
    }

    public List<Long> observationIds(long findingId) {
        return jdbc.sql("select observation_id from finding_evidence where finding_id = :f").param("f", findingId)
                .query(Long.class).list();
    }

    /** observation id -> finding public id, for linking replay steps to findings. */
    public Map<Long, String> findingsByObservation(UUID runId) {
        Map<Long, String> out = new LinkedHashMap<>();
        jdbc.sql("""
                select fe.observation_id, f.public_id, f.id from finding_evidence fe join finding f on f.id = fe.finding_id
                where fe.run_id = :r""").param("r", runId)
                .query((rs, i) -> {
                    out.put(rs.getLong("observation_id"), rs.getString("public_id") + "#" + rs.getLong("id"));
                    return null;
                }).list();
        return out;
    }

    /** Optimistic update of review status. Returns false when the version no longer matches. */
    public boolean updateStatus(long id, int expectedVersion, String status, Long duplicateOf) {
        return jdbc.sql("""
                update finding set status = :s, duplicate_of_id = :d, version = version + 1, updated_at = now()
                where id = :id and version = :v""")
                .param("s", status).param("d", duplicateOf).param("id", id).param("v", expectedVersion).update() == 1;
    }

    /** Optimistic update of the human-controlled severity and/or priority. Null leaves a field unchanged. */
    public boolean updateClassification(long id, int expectedVersion, String severity, boolean severityOverridden, String priority,
            boolean priorityOverridden) {
        return jdbc.sql("""
                update finding set severity = :s, severity_overridden = :so, priority = :p, priority_overridden = :po,
                    version = version + 1, updated_at = now()
                where id = :id and version = :v""")
                .param("s", severity).param("so", severityOverridden).param("p", priority).param("po", priorityOverridden)
                .param("id", id).param("v", expectedVersion).update() == 1;
    }

    public boolean revise(long id, int expectedVersion, String description, String suggestedFix, String status) {
        return jdbc.sql("""
                update finding set description = coalesce(:d, description), suggested_fix = coalesce(:f, suggested_fix),
                    text_source = case when :d is null and :f is null then text_source else 'REVIEWER' end,
                    status = :s, revision = revision + 1, version = version + 1, updated_at = now()
                where id = :id and version = :v""")
                .param("d", description).param("f", suggestedFix).param("s", status).param("id", id).param("v", expectedVersion)
                .update() == 1;
    }

    /**
     * Stores the plain-language text. What happened and Expected behaviour are left alone when a reviewer revised them
     * (text_source = REVIEWER); title, Why it matters and the technical details are always refreshed. Status, severity,
     * priority and version are not touched.
     */
    public void applyText(long id, IssueWriter.IssueText t) {
        jdbc.sql("""
                update finding set title = :t, user_impact = :w, technical_details = :td,
                    description = case when text_source = 'REVIEWER' then description else :d end,
                    suggested_fix = case when text_source = 'REVIEWER' then suggested_fix else :e end
                where id = :id""")
                .param("t", truncate(t.title(), 300)).param("w", t.whyItMatters()).param("td", t.technicalDetails())
                .param("d", t.whatHappened()).param("e", t.expectedBehaviour()).param("id", id).update();
    }

    /** Issues created before plain-language text existed (rewritten once at startup). */
    public List<Long> idsWithoutTechnicalDetails() {
        return jdbc.sql("select id from finding where technical_details is null order by id").query(Long.class).list();
    }

    public void setAiExplanation(long id, Map<String, Object> explanation) {
        jdbc.sql("update finding set ai_explanation = cast(:x as jsonb), updated_at = now() where id = :id")
                .param("x", json.write(explanation)).param("id", id).update();
    }

    public void insertReviewEvent(long findingId, String action, String from, String to, String reviewer, String comment) {
        insertReviewEvent(findingId, action, from, to, reviewer, comment, null, null, null);
    }

    public void insertReviewEvent(long findingId, String action, String from, String to, String reviewer, String comment,
            String field, String oldValue, String newValue) {
        jdbc.sql("""
                insert into review_event (finding_id, action, from_status, to_status, reviewer, comment, field, old_value, new_value)
                values (:f, :a, :fr, :to, :r, :c, :fi, :ov, :nv)""")
                .param("f", findingId).param("a", action).param("fr", from).param("to", to).param("r", reviewer)
                .param("c", comment).param("fi", field).param("ov", oldValue).param("nv", newValue).update();
    }

    public List<ReviewEvent> reviewEvents(long findingId) {
        return jdbc.sql("select * from review_event where finding_id = :f order by id").param("f", findingId)
                .query(this::mapEvent).list();
    }

    public List<ReviewEvent> reviewEventsOfEvaluation(UUID evaluationId) {
        return jdbc.sql("select r.* from review_event r join finding f on f.id = r.finding_id where f.evaluation_id = :e order by r.id")
                .param("e", evaluationId).query(this::mapEvent).list();
    }

    public Map<String, Integer> statusCounts(UUID evaluationId) {
        Map<String, Integer> out = new LinkedHashMap<>();
        jdbc.sql("select status, count(*) as n from finding where evaluation_id = :e group by status").param("e", evaluationId)
                .query((rs, i) -> {
                    out.put(rs.getString("status"), rs.getInt("n"));
                    return null;
                }).list();
        return out;
    }

    private ReviewEvent mapEvent(ResultSet rs, int i) throws SQLException {
        return new ReviewEvent(rs.getLong("id"), rs.getLong("finding_id"), rs.getString("action"), rs.getString("from_status"),
                rs.getString("to_status"), rs.getString("reviewer"), rs.getString("comment"), rs.getString("field"),
                rs.getString("old_value"), rs.getString("new_value"), rs.getObject("created_at", OffsetDateTime.class));
    }

    private Finding map(ResultSet rs, int i) throws SQLException {
        long dup = rs.getLong("duplicate_of_id");
        Long duplicateOf = rs.wasNull() ? null : dup;
        long prev = rs.getLong("previous_finding_id");
        Long previous = rs.wasNull() ? null : prev;
        String ai = rs.getString("ai_explanation");
        return new Finding(rs.getLong("id"), rs.getString("public_id"), rs.getObject("evaluation_id", UUID.class),
                rs.getString("fingerprint"), rs.getString("journey_key"), rs.getString("page_key"), rs.getString("title"),
                rs.getString("category"), rs.getString("rule_id"), json.stringList(rs.getString("wcag_refs")),
                rs.getString("description"), rs.getString("user_impact"), rs.getString("suggested_fix"),
                rs.getString("text_source"), ai == null ? null : json.map(ai), rs.getString("severity"),
                rs.getString("suggested_severity"), rs.getBoolean("severity_overridden"), rs.getString("priority"),
                rs.getString("suggested_priority"), rs.getBoolean("priority_overridden"),
                rs.getBigDecimal("priority_score").doubleValue(), json.map(rs.getString("score_breakdown")),
                rs.getBigDecimal("confidence").doubleValue(), rs.getString("evidence_tier"),
                json.stringList(rs.getString("personas_affected")), rs.getInt("occurrences"), rs.getString("occurrence"), previous,
                rs.getString("status"), duplicateOf, rs.getInt("revision"), rs.getInt("version"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class),
                rs.getString("correlation_key"), rs.getString("technical_details"));
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    static List<String> list(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            l.forEach(x -> out.add(String.valueOf(x)));
        }
        return out;
    }
}
