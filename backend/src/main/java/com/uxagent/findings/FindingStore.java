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
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.uxagent.common.Json;

@Repository
public class FindingStore {

    public record Finding(long id, String publicId, UUID evaluationId, String fingerprint, String journeyKey, String pageKey,
            String title, String category, String ruleId, List<String> wcagRefs, String description, String userImpact,
            String suggestedFix, String textSource, Map<String, Object> aiExplanation, String severity, double priorityScore,
            Map<String, Object> scoreBreakdown, double confidence, String evidenceTier, List<String> personasAffected,
            int occurrences, String status, Long duplicateOfId, int revision, int version, OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
    }

    public record NewFinding(UUID evaluationId, String fingerprint, String journeyKey, String pageKey, String title,
            String category, String ruleId, List<String> wcagRefs, String description, String userImpact, String suggestedFix,
            String severity, double priorityScore, Map<String, Object> scoreBreakdown, double confidence, String evidenceTier,
            List<String> personasAffected, int occurrences) {
    }

    public record Evidence(long observationId, UUID runId, String personaKey, Integer stepSeq, String type, String tier,
            String pageKey, String summary, Map<String, Object> data, UUID artifactId, UUID screenshotArtifactId) {
    }

    public record ReviewEvent(long id, long findingId, String action, String fromStatus, String toStatus, String reviewer,
            String comment, OffsetDateTime createdAt) {
    }

    public record Filter(String severity, String category, String persona, String journey, String status, String tier) {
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
                    wcag_refs, description, user_impact, suggested_fix, text_source, severity, priority_score, score_breakdown,
                    confidence, evidence_tier, personas_affected, occurrences)
                values (:pid, :e, :fp, :j, :p, :t, :c, :r, cast(:w as jsonb), :d, :ui, :sf, 'TEMPLATE', :s, :ps,
                    cast(:sb as jsonb), :conf, :tier, cast(:pa as jsonb), :o)
                returning id""")
                .param("pid", String.format("UXF-%04d", seq)).param("e", f.evaluationId()).param("fp", f.fingerprint())
                .param("j", f.journeyKey()).param("p", f.pageKey()).param("t", truncate(f.title(), 300)).param("c", f.category())
                .param("r", f.ruleId()).param("w", json.write(f.wcagRefs())).param("d", f.description())
                .param("ui", f.userImpact()).param("sf", f.suggestedFix()).param("s", f.severity())
                .param("ps", BigDecimal.valueOf(f.priorityScore())).param("sb", json.write(f.scoreBreakdown()))
                .param("conf", BigDecimal.valueOf(f.confidence())).param("tier", f.evidenceTier())
                .param("pa", json.write(f.personasAffected())).param("o", f.occurrences())
                .query(Long.class).single();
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
        StringBuilder sql = new StringBuilder("select * from finding f where f.evaluation_id = :e");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("e", evaluationId);
        if (filter != null) {
            if (notBlank(filter.severity())) { sql.append(" and f.severity = :sev"); params.put("sev", filter.severity()); }
            if (notBlank(filter.category())) { sql.append(" and f.category = :cat"); params.put("cat", filter.category()); }
            if (notBlank(filter.status())) { sql.append(" and f.status = :st"); params.put("st", filter.status()); }
            if (notBlank(filter.tier())) { sql.append(" and f.evidence_tier = :tier"); params.put("tier", filter.tier()); }
            if (notBlank(filter.journey())) { sql.append(" and f.journey_key = :j"); params.put("j", filter.journey()); }
            if (notBlank(filter.persona())) {
                sql.append(" and f.personas_affected @> cast(:pers as jsonb)");
                params.put("pers", json.write(List.of(filter.persona())));
            }
        }
        sql.append(" order by f.priority_score desc, f.id");
        var spec = jdbc.sql(sql.toString());
        for (var e : params.entrySet()) {
            spec = spec.param(e.getKey(), e.getValue());
        }
        return spec.query(this::map).list();
    }

    public Optional<Finding> find(long id) {
        return jdbc.sql("select * from finding where id = :id").param("id", id).query(this::map).optional();
    }

    public Optional<Finding> findByPublicId(String publicId) {
        return jdbc.sql("select * from finding where public_id = :p").param("p", publicId).query(this::map).optional();
    }

    public List<Evidence> evidence(long findingId) {
        return jdbc.sql("""
                select o.id as oid, fe.run_id, fe.persona_key, o.step_seq, o.type, o.tier, o.page_key, o.summary, o.data,
                       o.artifact_id, s.screenshot_artifact_id
                from finding_evidence fe
                join observation o on o.id = fe.observation_id
                left join run_step s on s.run_id = o.run_id and s.seq = o.step_seq
                where fe.finding_id = :f order by fe.persona_key, o.id""")
                .param("f", findingId)
                .query((rs, i) -> {
                    int seq = rs.getInt("step_seq");
                    return new Evidence(rs.getLong("oid"), rs.getObject("run_id", UUID.class), rs.getString("persona_key"),
                            rs.wasNull() ? null : seq, rs.getString("type"), rs.getString("tier"), rs.getString("page_key"),
                            rs.getString("summary"), json.map(rs.getString("data")), rs.getObject("artifact_id", UUID.class),
                            rs.getObject("screenshot_artifact_id", UUID.class));
                }).list();
    }

    public List<Long> observationIds(long findingId) {
        return jdbc.sql("select observation_id from finding_evidence where finding_id = :f").param("f", findingId)
                .query(Long.class).list();
    }

    /** Optimistic update of review status. Returns false when the version no longer matches. */
    public boolean updateStatus(long id, int expectedVersion, String status, Long duplicateOf) {
        return jdbc.sql("""
                update finding set status = :s, duplicate_of_id = :d, version = version + 1, updated_at = now()
                where id = :id and version = :v""")
                .param("s", status).param("d", duplicateOf).param("id", id).param("v", expectedVersion).update() == 1;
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

    public void setAiExplanation(long id, Map<String, Object> explanation) {
        jdbc.sql("update finding set ai_explanation = cast(:x as jsonb), updated_at = now() where id = :id")
                .param("x", json.write(explanation)).param("id", id).update();
    }

    public void insertReviewEvent(long findingId, String action, String from, String to, String reviewer, String comment) {
        jdbc.sql("""
                insert into review_event (finding_id, action, from_status, to_status, reviewer, comment)
                values (:f, :a, :fr, :to, :r, :c)""")
                .param("f", findingId).param("a", action).param("fr", from).param("to", to).param("r", reviewer)
                .param("c", comment).update();
    }

    public List<ReviewEvent> reviewEvents(long findingId) {
        return jdbc.sql("select * from review_event where finding_id = :f order by id").param("f", findingId)
                .query((rs, i) -> new ReviewEvent(rs.getLong("id"), rs.getLong("finding_id"), rs.getString("action"),
                        rs.getString("from_status"), rs.getString("to_status"), rs.getString("reviewer"), rs.getString("comment"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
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

    private Finding map(ResultSet rs, int i) throws SQLException {
        long dup = rs.getLong("duplicate_of_id");
        Long duplicateOf = rs.wasNull() ? null : dup;
        String ai = rs.getString("ai_explanation");
        return new Finding(rs.getLong("id"), rs.getString("public_id"), rs.getObject("evaluation_id", UUID.class),
                rs.getString("fingerprint"), rs.getString("journey_key"), rs.getString("page_key"), rs.getString("title"),
                rs.getString("category"), rs.getString("rule_id"), json.stringList(rs.getString("wcag_refs")),
                rs.getString("description"), rs.getString("user_impact"), rs.getString("suggested_fix"),
                rs.getString("text_source"), ai == null ? null : json.map(ai), rs.getString("severity"),
                rs.getBigDecimal("priority_score").doubleValue(), json.map(rs.getString("score_breakdown")),
                rs.getBigDecimal("confidence").doubleValue(), rs.getString("evidence_tier"),
                json.stringList(rs.getString("personas_affected")), rs.getInt("occurrences"), rs.getString("status"),
                duplicateOf, rs.getInt("revision"), rs.getInt("version"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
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
