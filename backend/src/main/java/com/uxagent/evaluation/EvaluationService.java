package com.uxagent.evaluation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import com.uxagent.agent.PolicyFactory;
import com.uxagent.agent.RunExecutor;
import com.uxagent.artifacts.ArtifactStore;
import com.uxagent.catalog.CatalogService;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.PersonaDefinition;
import com.uxagent.common.ApiErrors;
import com.uxagent.config.AgentProperties;
import com.uxagent.config.AiProperties;
import com.uxagent.evaluation.EvaluationStore.Evaluation;
import com.uxagent.evaluation.EvaluationStore.Run;
import com.uxagent.evaluation.EvaluationStore.RunStatus;
import com.uxagent.findings.FindingAggregator;
import com.uxagent.target.TargetService;
import com.uxagent.target.TargetService.TargetVersion;

/** Evaluation lifecycle: create runs, schedule them on the bounded pool, aggregate findings when all runs end. */
@Service
public class EvaluationService {

    private static final Logger log = LoggerFactory.getLogger(EvaluationService.class);

    public record CreateRequest(Long targetId, List<String> journeyKeys, List<String> personaKeys, String mode, String name) {
        public CreateRequest(Long targetId, List<String> journeyKeys, List<String> personaKeys, String mode) {
            this(targetId, journeyKeys, personaKeys, mode, null);
        }
    }

    /** Post-processing after deterministic findings exist (e.g. AI explanations). Failures never break the evaluation. */
    public interface FindingsEnricher {
        String enrich(UUID evaluationId);
    }

    private final EvaluationStore store;
    private final CatalogService catalog;
    private final TargetService targets;
    private final RunExecutor executor;
    private final PolicyFactory policies;
    private final FindingAggregator aggregator;
    private final ObjectProvider<FindingsEnricher> enrichers;
    private final ThreadPoolTaskExecutor pool;
    private final ArtifactStore artifacts;
    private final AgentProperties agentProps;
    private final AiProperties aiProps;
    private final JdbcClient jdbc;
    private final com.uxagent.common.Json json;

    public EvaluationService(EvaluationStore store, CatalogService catalog, TargetService targets, RunExecutor executor,
            PolicyFactory policies, FindingAggregator aggregator, ObjectProvider<FindingsEnricher> enrichers,
            ThreadPoolTaskExecutor agentExecutor, ArtifactStore artifacts, AgentProperties agentProps, AiProperties aiProps,
            JdbcClient jdbc, com.uxagent.common.Json json) {
        this.json = json;
        this.store = store;
        this.catalog = catalog;
        this.targets = targets;
        this.executor = executor;
        this.policies = policies;
        this.aggregator = aggregator;
        this.enrichers = enrichers;
        this.pool = agentExecutor;
        this.artifacts = artifacts;
        this.agentProps = agentProps;
        this.aiProps = aiProps;
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(0)
    public void recoverInterrupted() {
        int runs = store.markInterruptedRuns();
        int evals = store.markInterruptedEvaluations();
        if (runs + evals > 0) {
            log.warn("Marked {} run(s) and {} evaluation(s) as interrupted by the previous shutdown", runs, evals);
        }
    }

    public Evaluation create(CreateRequest req) {
        if (req.targetId() == null) {
            throw ApiErrors.badRequest("targetId is required");
        }
        TargetVersion target = targets.get(req.targetId());
        if (req.journeyKeys() == null || req.journeyKeys().isEmpty()) {
            throw ApiErrors.badRequest("Select at least one journey");
        }
        if (req.personaKeys() == null || req.personaKeys().isEmpty()) {
            throw ApiErrors.badRequest("Select at least one persona");
        }
        List<JourneyDefinition> journeys = req.journeyKeys().stream().map(k -> catalog.journeyEntry(k)
                .filter(CatalogService.Entry::active).map(CatalogService.Entry::definition)
                .orElseThrow(() -> ApiErrors.badRequest("Unknown or inactive journey '" + k + "'"))).toList();
        List<PersonaDefinition> personas = req.personaKeys().stream().map(k -> catalog.personaEntry(k)
                .filter(CatalogService.Entry::active).map(CatalogService.Entry::definition)
                .orElseThrow(() -> ApiErrors.badRequest("Unknown or inactive persona '" + k + "'"))).toList();
        return createFromDefinitions(target, journeys, personas, req.mode(), req.name());
    }

    /** Problems that would make a run pointless or unsafe; empty when the configuration can start. */
    public List<String> configurationProblems(TargetVersion target, List<JourneyDefinition> journeys, List<PersonaDefinition> personas,
            String mode) {
        List<String> problems = new java.util.ArrayList<>();
        if (journeys.size() * personas.size() > 24) {
            problems.add("At most 24 persona runs per test run (selected " + journeys.size() * personas.size() + ").");
        }
        boolean needsAi = AiProperties.MODE_AI_GUIDED.equals(mode) || journeys.stream().anyMatch(JourneyDefinition::goalJourney);
        if (needsAi && !target.syntheticContent() && !aiProps.allowNonSynthetic()) {
            problems.add("The AI assistant is not enabled for real websites: free-tier Gemini content may be used by Google. An administrator"
                    + " can allow it with AI_ALLOW_NON_SYNTHETIC=true. Use deterministic mode or Explore instead.");
        }
        for (JourneyDefinition j : journeys) {
            if ("scripted".equals(j.typeOrDefault()) && j.targetApp() != null && !j.targetApp().equals(target.appName())) {
                problems.add("Journey '" + j.name() + "' is written for " + j.targetApp() + " and cannot run on " + target.appName()
                        + ". Use a goal journey or Explore for this site.");
            }
            if (target.external() && "scripted".equals(j.typeOrDefault())) {
                problems.add("Scripted journeys only run on registered apps. Describe a goal or use Explore for websites.");
            }
        }
        return problems;
    }

    public Evaluation createFromDefinitions(TargetVersion target, List<JourneyDefinition> journeys, List<PersonaDefinition> personas,
            String requestedMode, String requestedName) {
        String mode = requestedMode == null || requestedMode.isBlank() ? aiProps.mode() : requestedMode.trim().toLowerCase();
        if (!mode.equals(AiProperties.MODE_SCRIPTED) && !mode.equals(AiProperties.MODE_AI_GUIDED)) {
            throw ApiErrors.badRequest("mode must be 'scripted' or 'ai-guided'");
        }
        List<String> problems = configurationProblems(target, journeys, personas, mode);
        if (!problems.isEmpty()) {
            throw ApiErrors.badRequest(String.join(" ", problems));
        }
        CreateRequest req = new CreateRequest(target.id(), journeys.stream().map(JourneyDefinition::key).toList(),
                personas.stream().map(PersonaDefinition::key).toList(), mode, requestedName);

        UUID id = UUID.randomUUID();
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("mode", mode);
        config.put("target", Map.of("id", target.id(), "app", target.appName(), "version", target.versionLabel(), "baseUrl", target.baseUrl()));
        config.put("agent", Map.of("concurrency", agentProps.concurrency(), "runTimeoutSeconds", agentProps.runTimeout().toSeconds(),
                "actionTimeoutMs", agentProps.actionTimeout().toMillis(), "allowedOrigins", target.allowedOrigins()));
        config.put("ai", Map.of("actionModel", String.valueOf(aiProps.actionModel()), "explainModel", String.valueOf(aiProps.explainModel()),
                "callsPerRun", aiProps.callsPerRun(), "callsPerDay", aiProps.callsPerDay(), "promptVersion", "v1"));
        config.put("journeyVersions", journeys.stream().collect(java.util.stream.Collectors.toMap(JourneyDefinition::key, JourneyDefinition::version)));
        config.put("personaVersions", personas.stream().collect(java.util.stream.Collectors.toMap(PersonaDefinition::key, PersonaDefinition::version)));
        String name = req.name() == null || req.name().isBlank() ? null : req.name().trim();
        if (name != null && name.length() > 120) {
            throw ApiErrors.badRequest("Test name is limited to 120 characters");
        }
        store.insertEvaluation(id, name, target.id(), mode, req.journeyKeys(), req.personaKeys(), config);
        for (JourneyDefinition j : journeys) {
            for (PersonaDefinition p : personas) {
                store.insertRun(UUID.randomUUID(), id, p.key(), p.version(), j.key(), j.version(), p, j, j.milestones().size());
            }
        }
        for (Run run : store.runsOf(id)) {
            pool.execute(() -> executeRun(run.id()));
        }
        return store.findEvaluation(id).orElseThrow();
    }

    void executeRun(UUID runId) {
        Run run = store.findRun(runId).orElse(null);
        if (run == null || !RunStatus.QUEUED.name().equals(run.status())) {
            return;
        }
        Evaluation evaluation = store.findEvaluation(run.evaluationId()).orElseThrow();
        try {
            if (evaluation.cancelRequested()) {
                store.finishRun(runId, RunStatus.CANCELLED, "Cancelled before start", null, null);
                return;
            }
            store.markEvaluationRunning(evaluation.id());
            // Execute exactly what was requested: the snapshots stored with the run, not the current catalogue.
            PersonaDefinition persona = json.convert(store.runSnapshot(runId, "persona_snapshot"), PersonaDefinition.class);
            JourneyDefinition journey = json.convert(store.runSnapshot(runId, "journey_snapshot"), JourneyDefinition.class);
            TargetVersion target = targets.get(evaluation.targetVersionId());
            PolicyFactory.Policies p = policies.create(evaluation.mode(), journey, target.external(), evaluation.id(), runId);
            RunExecutor.RunOutcome outcome = executor.execute(new RunExecutor.RunSpec(evaluation.id(), runId, persona, journey, target),
                    p.policy(), p.reflector(), p.usage(), () -> store.cancelRequested(evaluation.id()));
            log.info("Run {} ({} / {}) finished: {} — {}", runId, persona.key(), journey.key(), outcome.status(), outcome.detail());
        } catch (RuntimeException e) {
            log.error("Run {} crashed", runId, e);
            store.finishRun(runId, RunStatus.ERROR, "Unexpected error: " + e.getMessage(), "INTERNAL", e.toString());
        } finally {
            completeIfDone(evaluation.id());
        }
    }

    void completeIfDone(UUID evaluationId) {
        List<Run> runs = store.runsOf(evaluationId);
        boolean allDone = runs.stream().allMatch(r -> RunStatus.valueOf(r.status()).terminal());
        if (!allDone) {
            return;
        }
        // Only one thread wins the transition to ANALYZING.
        int won = jdbc.sql("update evaluation set status = 'ANALYZING' where id = :id and status in ('QUEUED', 'RUNNING')")
                .param("id", evaluationId).update();
        if (won == 0) {
            return;
        }
        Evaluation e = store.findEvaluation(evaluationId).orElseThrow();
        try {
            store.setFindingsStatus(evaluationId, "RUNNING", null);
            int n = aggregator.aggregate(evaluationId);
            String message = n + " finding(s) from deterministic rules";
            for (FindingsEnricher enricher : enrichers) {
                try {
                    String note = enricher.enrich(evaluationId);
                    if (note != null) {
                        message += "; " + note;
                    }
                } catch (RuntimeException ex) {
                    log.warn("Findings enrichment failed for {}: {}", evaluationId, ex.getMessage());
                    message += "; enrichment failed: " + ex.getMessage();
                }
            }
            store.setFindingsStatus(evaluationId, "READY", message);
        } catch (RuntimeException ex) {
            log.error("Finding aggregation failed for {}", evaluationId, ex);
            store.setFindingsStatus(evaluationId, "FAILED", ex.getMessage());
        }
        store.setEvaluationStatus(evaluationId, e.cancelRequested() ? "CANCELLED" : "COMPLETED", true);
    }

    /** "Run Again": a new run with the same target, journeys, personas and mode. The earlier run is kept unchanged. */
    public Evaluation rerun(UUID evaluationId) {
        Evaluation e = store.findEvaluation(evaluationId).orElseThrow(() -> ApiErrors.notFound("Evaluation"));
        String name = e.name() == null ? null : (e.name().endsWith(" (re-run)") ? e.name() : e.name() + " (re-run)");
        return create(new CreateRequest(e.targetVersionId(), e.journeyKeys(), e.personaKeys(), e.mode(), name));
    }

    public void cancel(UUID evaluationId) {
        Evaluation e = store.findEvaluation(evaluationId).orElseThrow(() -> ApiErrors.notFound("Evaluation"));
        if (List.of("COMPLETED", "CANCELLED", "INTERRUPTED").contains(e.status())) {
            throw ApiErrors.conflict("Evaluation already finished");
        }
        store.requestCancel(evaluationId);
    }

    public void delete(UUID evaluationId) {
        Evaluation e = store.findEvaluation(evaluationId).orElseThrow(() -> ApiErrors.notFound("Evaluation"));
        if (List.of("QUEUED", "RUNNING", "ANALYZING").contains(e.status())) {
            throw ApiErrors.conflict("Cancel the evaluation and wait for it to finish before deleting it");
        }
        store.deleteEvaluation(evaluationId);
        artifacts.deleteEvaluationFiles(evaluationId);
    }
}
