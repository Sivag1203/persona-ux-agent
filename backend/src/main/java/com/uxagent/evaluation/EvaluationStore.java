package com.uxagent.evaluation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.uxagent.common.Json;

/** SQL access for evaluations, runs, steps, artifacts and observations. Short transactions, one row at a time. */
@Repository
public class EvaluationStore {

    public enum RunStatus {
        QUEUED, RUNNING, SUCCEEDED, ABANDONED, FAILED, ERROR, CANCELLED, TIMED_OUT;

        public boolean terminal() {
            return this != QUEUED && this != RUNNING;
        }
    }

    public record Evaluation(UUID id, String name, long targetVersionId, String mode, String status, List<String> journeyKeys,
            List<String> personaKeys, Map<String, Object> configSnapshot, String findingsStatus, String findingsMessage,
            boolean cancelRequested, OffsetDateTime createdAt, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record Run(UUID id, UUID evaluationId, String personaKey, int personaVersion, String journeyKey, int journeyVersion,
            String status, String outcomeDetail, int highestMilestone, int milestonesTotal, int stepCount, int llmCalls,
            int aiFallbacks, int tokensIn, int tokensOut, String errorCode, String errorMessage, OffsetDateTime createdAt,
            OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record Step(long id, UUID runId, int seq, OffsetDateTime startedAt, int durationMs, String url, String pageKey,
            String actionType, Map<String, Object> actionArgs, String decisionSource, String rationale, String rationaleSource,
            String outcome, String outcomeDetail, Map<String, Object> signals, UUID screenshotArtifactId) {
    }

    public record NewStep(UUID runId, int seq, OffsetDateTime startedAt, int durationMs, String url, String pageKey,
            String actionType, Map<String, Object> actionArgs, String decisionSource, String rationale, String rationaleSource,
            String outcome, String outcomeDetail, Map<String, Object> signals, UUID screenshotArtifactId) {
    }

    public record Observation(long id, UUID runId, Integer stepSeq, String type, String tier, String pageKey,
            String targetDescriptor, String summary, Map<String, Object> data, UUID artifactId, OffsetDateTime createdAt) {
    }

    public record NewObservation(UUID runId, Integer stepSeq, String type, String tier, String pageKey, String targetDescriptor,
            String summary, Map<String, Object> data, UUID artifactId) {
    }

    public record Artifact(UUID id, UUID runId, String kind, String relativePath, String sha256, String contentType, long bytes) {
    }

    private final JdbcClient jdbc;
    private final Json json;

    public EvaluationStore(JdbcClient jdbc, Json json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ---- evaluations ----

    public void insertEvaluation(UUID id, String name, long targetId, String mode, List<String> journeys, List<String> personas,
            Map<String, Object> config) {
        jdbc.sql("""
                insert into evaluation (id, name, target_version_id, mode, status, journey_keys, persona_keys, config_snapshot)
                values (:id, :n, :t, :m, 'QUEUED', cast(:j as jsonb), cast(:p as jsonb), cast(:c as jsonb))""")
                .param("id", id).param("n", name).param("t", targetId).param("m", mode).param("j", json.write(journeys))
                .param("p", json.write(personas)).param("c", json.write(config)).update();
    }

    public Optional<Evaluation> findEvaluation(UUID id) {
        return jdbc.sql("select * from evaluation where id = :id").param("id", id).query(this::mapEvaluation).optional();
    }

    public List<Evaluation> listEvaluations(int limit) {
        return jdbc.sql("select * from evaluation order by created_at desc limit :l").param("l", limit)
                .query(this::mapEvaluation).list();
    }

    public void markEvaluationRunning(UUID id) {
        jdbc.sql("update evaluation set status = 'RUNNING', started_at = coalesce(started_at, now()) where id = :id and status = 'QUEUED'")
                .param("id", id).update();
    }

    public void setEvaluationStatus(UUID id, String status, boolean finished) {
        jdbc.sql("update evaluation set status = :s" + (finished ? ", finished_at = now()" : "") + " where id = :id")
                .param("s", status).param("id", id).update();
    }

    public void setFindingsStatus(UUID id, String status, String message) {
        jdbc.sql("update evaluation set findings_status = :s, findings_message = :m where id = :id")
                .param("s", status).param("m", message).param("id", id).update();
    }

    public void requestCancel(UUID id) {
        jdbc.sql("update evaluation set cancel_requested = true where id = :id").param("id", id).update();
    }

    public boolean cancelRequested(UUID id) {
        return jdbc.sql("select cancel_requested from evaluation where id = :id").param("id", id).query(Boolean.class)
                .optional().orElse(false);
    }

    public void deleteEvaluation(UUID id) {
        jdbc.sql("delete from evaluation where id = :id").param("id", id).update();
    }

    // ---- runs ----

    public void insertRun(UUID id, UUID evaluationId, String personaKey, int personaVersion, String journeyKey, int journeyVersion,
            Object personaSnapshot, Object journeySnapshot, int milestonesTotal) {
        jdbc.sql("""
                insert into run (id, evaluation_id, persona_key, persona_version, journey_key, journey_version,
                                 persona_snapshot, journey_snapshot, status, milestones_total)
                values (:id, :e, :pk, :pv, :jk, :jv, cast(:ps as jsonb), cast(:js as jsonb), 'QUEUED', :mt)""")
                .param("id", id).param("e", evaluationId).param("pk", personaKey).param("pv", personaVersion)
                .param("jk", journeyKey).param("jv", journeyVersion).param("ps", json.write(personaSnapshot))
                .param("js", json.write(journeySnapshot)).param("mt", milestonesTotal).update();
    }

    public Optional<Run> findRun(UUID id) {
        return jdbc.sql("select * from run where id = :id").param("id", id).query(this::mapRun).optional();
    }

    public List<Run> runsOf(UUID evaluationId) {
        return jdbc.sql("select * from run where evaluation_id = :e order by journey_key, persona_key").param("e", evaluationId)
                .query(this::mapRun).list();
    }

    public void markRunStarted(UUID id) {
        jdbc.sql("update run set status = 'RUNNING', started_at = now() where id = :id").param("id", id).update();
    }

    public void updateRunProgress(UUID id, int steps, int highestMilestone, int llmCalls, int fallbacks, int tokensIn, int tokensOut) {
        jdbc.sql("""
                update run set step_count = :s, highest_milestone = :m, llm_calls = :l, ai_fallbacks = :f,
                               tokens_in = :ti, tokens_out = :to where id = :id""")
                .param("s", steps).param("m", highestMilestone).param("l", llmCalls).param("f", fallbacks)
                .param("ti", tokensIn).param("to", tokensOut).param("id", id).update();
    }

    public void finishRun(UUID id, RunStatus status, String outcomeDetail, String errorCode, String errorMessage) {
        jdbc.sql("""
                update run set status = :s, outcome_detail = :o, error_code = :ec, error_message = :em, finished_at = now()
                where id = :id""")
                .param("s", status.name()).param("o", outcomeDetail).param("ec", errorCode)
                .param("em", errorMessage == null ? null : truncate(errorMessage, 1000)).param("id", id).update();
    }

    /** Runs left QUEUED/RUNNING by a previous process cannot resume (browser state is gone). */
    public int markInterruptedRuns() {
        return jdbc.sql("""
                update run set status = 'ERROR', error_code = 'INTERRUPTED',
                       error_message = 'The backend restarted while this run was in progress', finished_at = now()
                where status in ('QUEUED', 'RUNNING')""").update();
    }

    public int markInterruptedEvaluations() {
        return jdbc.sql("""
                update evaluation set status = 'INTERRUPTED', finished_at = now(),
                       findings_status = case when findings_status = 'READY' then findings_status else 'SKIPPED' end,
                       findings_message = coalesce(findings_message, 'Interrupted by a backend restart')
                where status in ('QUEUED', 'RUNNING', 'ANALYZING')""").update();
    }

    // ---- steps ----

    public void insertStep(NewStep s) {
        jdbc.sql("""
                insert into run_step (run_id, seq, started_at, duration_ms, url, page_key, action_type, action_args,
                                      decision_source, rationale, rationale_source, outcome, outcome_detail, signals,
                                      screenshot_artifact_id)
                values (:r, :seq, :st, :d, :u, :pk, :at, cast(:aa as jsonb), :ds, :ra, :rs, :o, :od, cast(:sg as jsonb), :ss)""")
                .param("r", s.runId()).param("seq", s.seq()).param("st", s.startedAt()).param("d", s.durationMs())
                .param("u", s.url()).param("pk", s.pageKey()).param("at", s.actionType())
                .param("aa", json.write(s.actionArgs())).param("ds", s.decisionSource()).param("ra", s.rationale())
                .param("rs", s.rationaleSource()).param("o", s.outcome()).param("od", s.outcomeDetail())
                .param("sg", json.write(s.signals())).param("ss", s.screenshotArtifactId()).update();
    }

    public List<Step> stepsOf(UUID runId) {
        return jdbc.sql("select * from run_step where run_id = :r order by seq").param("r", runId).query(this::mapStep).list();
    }

    public Optional<UUID> screenshotOf(UUID runId, int seq) {
        return jdbc.sql("select screenshot_artifact_id from run_step where run_id = :r and seq = :s").param("r", runId).param("s", seq)
                .query((rs, i) -> rs.getObject(1, UUID.class)).optional().filter(java.util.Objects::nonNull);
    }

    public List<Step> stepsOfEvaluation(UUID evaluationId) {
        return jdbc.sql("select s.* from run_step s join run r on r.id = s.run_id where r.evaluation_id = :e order by s.run_id, s.seq")
                .param("e", evaluationId).query(this::mapStep).list();
    }

    // ---- artifacts ----

    public void insertArtifact(Artifact a) {
        jdbc.sql("""
                insert into artifact (id, run_id, kind, relative_path, sha256, content_type, bytes)
                values (:id, :r, :k, :p, :h, :c, :b)""")
                .param("id", a.id()).param("r", a.runId()).param("k", a.kind()).param("p", a.relativePath())
                .param("h", a.sha256()).param("c", a.contentType()).param("b", a.bytes()).update();
    }

    public Optional<Artifact> findArtifact(UUID id) {
        return jdbc.sql("select * from artifact where id = :id").param("id", id)
                .query((rs, i) -> new Artifact(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class),
                        rs.getString("kind"), rs.getString("relative_path"), rs.getString("sha256"),
                        rs.getString("content_type"), rs.getLong("bytes")))
                .optional();
    }

    public List<String> artifactPathsOfEvaluation(UUID evaluationId) {
        return jdbc.sql("select a.relative_path from artifact a join run r on r.id = a.run_id where r.evaluation_id = :e")
                .param("e", evaluationId).query(String.class).list();
    }

    // ---- observations ----

    public long insertObservation(NewObservation o) {
        return jdbc.sql("""
                insert into observation (run_id, step_seq, type, tier, page_key, target_descriptor, summary, data, artifact_id)
                values (:r, :s, :t, :ti, :pk, :td, :su, cast(:d as jsonb), :a) returning id""")
                .param("r", o.runId()).param("s", o.stepSeq()).param("t", o.type()).param("ti", o.tier())
                .param("pk", o.pageKey()).param("td", o.targetDescriptor()).param("su", truncate(o.summary(), 1000))
                .param("d", json.write(o.data())).param("a", o.artifactId()).query(Long.class).single();
    }

    public List<Observation> observationsOfRun(UUID runId) {
        return jdbc.sql("select * from observation where run_id = :r order by id").param("r", runId)
                .query(this::mapObservation).list();
    }

    public List<Observation> observationsOfEvaluation(UUID evaluationId) {
        return jdbc.sql("select o.* from observation o join run r on r.id = o.run_id where r.evaluation_id = :e order by o.id")
                .param("e", evaluationId).query(this::mapObservation).list();
    }

    public Optional<Observation> findObservation(long id) {
        return jdbc.sql("select * from observation where id = :id").param("id", id).query(this::mapObservation).optional();
    }

    // ---- mapping ----

    private Evaluation mapEvaluation(ResultSet rs, int i) throws SQLException {
        return new Evaluation(rs.getObject("id", UUID.class), rs.getString("name"), rs.getLong("target_version_id"), rs.getString("mode"),
                rs.getString("status"), json.stringList(rs.getString("journey_keys")), json.stringList(rs.getString("persona_keys")),
                json.map(rs.getString("config_snapshot")), rs.getString("findings_status"), rs.getString("findings_message"),
                rs.getBoolean("cancel_requested"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class));
    }

    private Run mapRun(ResultSet rs, int i) throws SQLException {
        return new Run(rs.getObject("id", UUID.class), rs.getObject("evaluation_id", UUID.class), rs.getString("persona_key"),
                rs.getInt("persona_version"), rs.getString("journey_key"), rs.getInt("journey_version"), rs.getString("status"),
                rs.getString("outcome_detail"), rs.getInt("highest_milestone"), rs.getInt("milestones_total"),
                rs.getInt("step_count"), rs.getInt("llm_calls"), rs.getInt("ai_fallbacks"), rs.getInt("tokens_in"),
                rs.getInt("tokens_out"), rs.getString("error_code"), rs.getString("error_message"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }

    private Step mapStep(ResultSet rs, int i) throws SQLException {
        return new Step(rs.getLong("id"), rs.getObject("run_id", UUID.class), rs.getInt("seq"),
                rs.getObject("started_at", OffsetDateTime.class), rs.getInt("duration_ms"), rs.getString("url"),
                rs.getString("page_key"), rs.getString("action_type"), json.map(rs.getString("action_args")),
                rs.getString("decision_source"), rs.getString("rationale"), rs.getString("rationale_source"),
                rs.getString("outcome"), rs.getString("outcome_detail"), json.map(rs.getString("signals")),
                rs.getObject("screenshot_artifact_id", UUID.class));
    }

    private Observation mapObservation(ResultSet rs, int i) throws SQLException {
        int seq = rs.getInt("step_seq");
        return new Observation(rs.getLong("id"), rs.getObject("run_id", UUID.class), rs.wasNull() ? null : seq,
                rs.getString("type"), rs.getString("tier"), rs.getString("page_key"), rs.getString("target_descriptor"),
                rs.getString("summary"), json.map(rs.getString("data")), rs.getObject("artifact_id", UUID.class),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    public Map<String, Object> runSnapshot(UUID runId, String column) {
        if (!column.equals("persona_snapshot") && !column.equals("journey_snapshot")) {
            throw new IllegalArgumentException(column);
        }
        return jdbc.sql("select " + column + " from run where id = :id").param("id", runId).query(String.class).optional()
                .map(json::map).orElse(Map.of());
    }

    static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
