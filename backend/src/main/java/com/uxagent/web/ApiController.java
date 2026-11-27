package com.uxagent.web;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.uxagent.artifacts.ArtifactStore;
import com.uxagent.catalog.CatalogService;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.PersonaDefinition;
import com.uxagent.common.ApiErrors;
import com.uxagent.evaluation.EvaluationService;
import com.uxagent.evaluation.TestRunService;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.evaluation.EvaluationStore.Evaluation;
import com.uxagent.evaluation.EvaluationStore.Run;
import com.uxagent.findings.FindingStore;
import com.uxagent.system.SystemStatusService;
import com.uxagent.target.TargetService;
import com.uxagent.target.TargetService.TargetVersion;

/** Catalogue, targets, evaluations, runs, artifacts and system status. */
@RestController
@RequestMapping("/api")
public class ApiController {

    private final CatalogService catalog;
    private final TargetService targets;
    private final EvaluationService evaluations;
    private final EvaluationStore store;
    private final FindingStore findings;
    private final ArtifactStore artifacts;
    private final SystemStatusService status;
    private final com.uxagent.overview.OverviewService overview;
    private final com.uxagent.evaluation.ReplayService replay;
    private final com.uxagent.evaluation.TestRunService testRuns;
    private final CurrentUser currentUser;

    public ApiController(CatalogService catalog, TargetService targets, EvaluationService evaluations, EvaluationStore store,
            FindingStore findings, ArtifactStore artifacts, SystemStatusService status,
            com.uxagent.overview.OverviewService overview, com.uxagent.evaluation.ReplayService replay,
            com.uxagent.evaluation.TestRunService testRuns, CurrentUser currentUser) {
        this.testRuns = testRuns;
        this.currentUser = currentUser;
        this.catalog = catalog;
        this.targets = targets;
        this.evaluations = evaluations;
        this.store = store;
        this.findings = findings;
        this.artifacts = artifacts;
        this.status = status;
        this.overview = overview;
        this.replay = replay;
    }

    @GetMapping("/system/status")
    public Map<String, Object> systemStatus() {
        return status.status();
    }

    // ---- targets ----

    public record CreateTarget(String appName, String versionLabel, String baseUrl, Boolean syntheticContent) {
    }

    @GetMapping("/targets")
    public List<TargetVersion> targets() {
        return targets.list();
    }

    @PostMapping("/targets")
    @ResponseStatus(HttpStatus.CREATED)
    public TargetVersion createTarget(@RequestBody CreateTarget req) {
        if (req.appName() == null || req.appName().isBlank() || req.versionLabel() == null || req.versionLabel().isBlank()) {
            throw ApiErrors.badRequest("appName and versionLabel are required");
        }
        return targets.create(req.appName().trim(), req.versionLabel().trim(), req.baseUrl(), Boolean.TRUE.equals(req.syntheticContent()));
    }

    // ---- evaluations ----

    @PostMapping("/evaluations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> createEvaluation(@RequestBody EvaluationService.CreateRequest req) {
        return view(evaluations.create(req));
    }

    @GetMapping("/evaluations")
    public List<Map<String, Object>> listEvaluations(@RequestParam(defaultValue = "50") int limit) {
        return store.listEvaluations(Math.min(200, Math.max(1, limit))).stream().map(this::view).toList();
    }

    @GetMapping("/evaluations/{id}")
    public Map<String, Object> evaluation(@PathVariable UUID id) {
        return view(store.findEvaluation(id).orElseThrow(() -> ApiErrors.notFound("Evaluation")));
    }

    @PostMapping("/test-runs/preflight")
    public TestRunService.Preflight preflight(@RequestBody TestRunService.TestRunRequest req) {
        return testRuns.preflight(req, currentUser.nameOr("system"));
    }

    @PostMapping("/test-runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> startTestRun(@RequestBody TestRunService.TestRunRequest req) {
        return view(testRuns.start(req, currentUser.nameOr("system")));
    }

    @PostMapping("/evaluations/{id}/rerun")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> rerun(@PathVariable UUID id) {
        return view(evaluations.rerun(id));
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return overview.summary();
    }

    @GetMapping("/runs/{id}/replay")
    public Map<String, Object> replay(@PathVariable UUID id) {
        return replay.replay(id);
    }

    @PostMapping("/evaluations/{id}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void cancel(@PathVariable UUID id) {
        evaluations.cancel(id);
    }

    @DeleteMapping("/evaluations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        evaluations.delete(id);
    }

    private Map<String, Object> view(Evaluation e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("name", e.name());
        m.put("status", e.status());
        m.put("mode", e.mode());
        m.put("target", targets.find(e.targetVersionId()).orElse(null));
        m.put("journeyKeys", e.journeyKeys());
        m.put("personaKeys", e.personaKeys());
        m.put("findingsStatus", e.findingsStatus());
        m.put("findingsMessage", e.findingsMessage());
        m.put("cancelRequested", e.cancelRequested());
        m.put("createdAt", e.createdAt());
        m.put("startedAt", e.startedAt());
        m.put("finishedAt", e.finishedAt());
        m.put("config", e.configSnapshot());
        List<Run> runs = store.runsOf(e.id());
        m.put("runs", runs);
        m.put("findingCounts", findings.statusCounts(e.id()));
        return m;
    }

    // ---- runs ----

    @GetMapping("/runs/{id}")
    public Map<String, Object> run(@PathVariable UUID id) {
        Run r = store.findRun(id).orElseThrow(() -> ApiErrors.notFound("Run"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("run", r);
        m.put("persona", store.runSnapshot(id, "persona_snapshot"));
        m.put("journey", store.runSnapshot(id, "journey_snapshot"));
        m.put("steps", store.stepsOf(id));
        m.put("observations", store.observationsOfRun(id));
        store.findEvaluation(r.evaluationId()).ifPresent(e -> {
            m.put("evaluationMode", e.mode());
            m.put("target", targets.find(e.targetVersionId()).orElse(null));
        });
        return m;
    }

    @GetMapping("/runs/{id}/steps")
    public List<EvaluationStore.Step> steps(@PathVariable UUID id) {
        return store.stepsOf(id);
    }

    // ---- artifacts ----

    @GetMapping("/artifacts/{id}")
    public ResponseEntity<Resource> artifact(@PathVariable UUID id) {
        EvaluationStore.Artifact a = store.findArtifact(id).orElseThrow(() -> ApiErrors.notFound("Artifact"));
        var file = artifacts.fileOf(a).orElseThrow(() -> ApiErrors.notFound("Artifact file"));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(a.contentType()))
                .cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(1)).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Artifact-SHA256", a.sha256())
                .body(new FileSystemResource(file));
    }
}
