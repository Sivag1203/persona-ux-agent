package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;

import com.uxagent.artifacts.ArtifactStore;
import com.uxagent.browser.BrowserSession;
import com.uxagent.browser.OriginGuard;
import com.uxagent.catalog.CatalogService;
import com.uxagent.common.Json;
import com.uxagent.comparison.ComparisonService;
import com.uxagent.evaluation.EvaluationService;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Finding;
import com.uxagent.review.ReviewService;
import com.uxagent.target.TargetService;

/**
 * Real end-to-end: Testcontainers PostgreSQL, real headless Chromium, the real demo site, scripted personas.
 * Runs the primary journey on Version A and Version B once and checks the acceptance criteria against that data.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AgentEndToEndTest {

    static final List<String> PERSONAS = List.of("first-time-cautious", "low-vision-keyboard", "impatient-power-user", "non-native-english");

    @Autowired TargetService targets;
    @Autowired EvaluationService evaluations;
    @Autowired EvaluationStore store;
    @Autowired FindingStore findings;
    @Autowired ComparisonService comparison;
    @Autowired ReviewService reviews;
    @Autowired ArtifactStore artifacts;
    @Autowired CatalogService catalog;
    @Autowired Json json;

    UUID evalA;
    UUID evalB;
    TargetService.TargetVersion targetA;

    @BeforeAll
    void runBothVersions() {
        DemoSiteServer site = DemoSiteServer.shared();
        targetA = targets.create("Pinecone Demo Shop", "A (test)", site.base("a"), true);
        var targetB = targets.create("Pinecone Demo Shop", "B (test)", site.base("b"), true);
        evalA = evaluations.create(new EvaluationService.CreateRequest(targetA.id(), List.of("purchase"), PERSONAS, "scripted")).id();
        evalB = evaluations.create(new EvaluationService.CreateRequest(targetB.id(), List.of("purchase"), PERSONAS, "scripted")).id();
        await(evalA);
        await(evalB);
    }

    void await(UUID id) {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(8));
        while (Instant.now().isBefore(deadline)) {
            var e = store.findEvaluation(id).orElseThrow();
            if (List.of("COMPLETED", "CANCELLED", "INTERRUPTED").contains(e.status())) {
                return;
            }
            sleep(1000);
        }
        throw new AssertionError("Evaluation " + id + " did not finish in time");
    }

    @Test
    void atLeastThreePersonasCompleteThePrimaryJourneyOnBothVersions() {
        for (UUID id : List.of(evalA, evalB)) {
            var runs = store.runsOf(id);
            long ok = runs.stream().filter(r -> r.status().equals("SUCCEEDED")).count();
            assertThat(ok).as("successful runs in %s: %s", id, runs).isGreaterThanOrEqualTo(3);
            assertThat(store.findEvaluation(id).orElseThrow().findingsStatus()).isEqualTo("READY");
        }
    }

    @Test
    void everyStepIsOrderedAndHasAVerifiableScreenshot() throws Exception {
        for (var run : store.runsOf(evalA)) {
            var steps = store.stepsOf(run.id());
            assertThat(steps).isNotEmpty();
            for (int i = 0; i < steps.size(); i++) {
                var s = steps.get(i);
                assertThat(s.seq()).isEqualTo(i + 1);
                if (i > 0) {
                    assertThat(s.startedAt()).isAfterOrEqualTo(steps.get(i - 1).startedAt());
                }
                assertThat(s.screenshotArtifactId()).as("screenshot for step %d of %s", s.seq(), run.personaKey()).isNotNull();
                var artifact = store.findArtifact(s.screenshotArtifactId()).orElseThrow();
                Path file = artifacts.fileOf(artifact).orElseThrow();
                assertThat(ArtifactStore.sha256(Files.readAllBytes(file))).isEqualTo(artifact.sha256());
            }
            assertThat(steps.get(0).actionType()).isEqualTo("OPEN");
            assertThat(steps.get(steps.size() - 1).actionType()).isEqualTo("END");
        }
    }

    @Test
    void everyIssueHasPlainTextAndSeparateTechnicalDetails() {
        List<Finding> all = new java.util.ArrayList<>(findings.list(evalA, null));
        all.addAll(findings.list(evalB, null));
        assertThat(all).isNotEmpty();
        for (Finding f : all) {
            for (String plain : List.of(f.title(), f.description(), f.userImpact(), f.suggestedFix())) {
                assertThat(plain).as("%s %s", f.publicId(), f.ruleId()).isNotBlank()
                        .doesNotContain("axe-core").doesNotContain("aria-").doesNotContain("WCAG").doesNotContain("[impatient")
                        .doesNotContainIgnoringCase("discernible");
            }
            assertThat(f.technicalDetails()).as("%s technical details", f.publicId()).startsWith("Rule: ").contains("Observations (");
        }
    }

    @Test
    void everyFindingIsBackedByStoredEvidenceAndSortedByPriority() {
        List<Finding> list = findings.list(evalA, null);
        assertThat(list).isNotEmpty();
        for (Finding f : list) {
            assertThat(findings.evidence(f.id())).as("evidence for %s", f.publicId()).isNotEmpty();
            assertThat(f.severity()).isIn("CRITICAL", "HIGH", "MEDIUM", "LOW");
            assertThat(f.scoreBreakdown()).containsKey("formula");
            if (f.ruleId().startsWith("AXE:")) {
                assertThat(findings.evidence(f.id())).allSatisfy(e -> assertThat(e.data()).containsKeys("ruleId", "nodes", "artifactId"));
            }
        }
        // Default order: human-controlled priority (P0 first), then severity.
        List<String> sev = List.of("CRITICAL", "HIGH", "MEDIUM", "LOW");
        for (int i = 1; i < list.size(); i++) {
            Finding prev = list.get(i - 1);
            Finding cur = list.get(i);
            assertThat(cur.priority().compareTo(prev.priority())).isGreaterThanOrEqualTo(0);
            if (cur.priority().equals(prev.priority())) {
                assertThat(sev.indexOf(cur.severity())).isGreaterThanOrEqualTo(sev.indexOf(prev.severity()));
            }
        }
    }

    @Test
    void plantedIssuesAreDetectedOnVersionA() throws Exception {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> issues = (List<Map<String, Object>>) json.map(Files.readString(Path.of("..", "demo-app", "planted-issues.json")))
                .get("issues");
        List<Finding> list = findings.list(evalA, null);
        List<String> missed = new ArrayList<>();
        int expected = 0;
        for (var issue : issues) {
            if (!Boolean.TRUE.equals(issue.get("inA")) || !"purchase".equals(issue.get("journey"))) {
                continue;
            }
            expected++;
            String rule = (String) issue.get("rule");
            String page = (String) issue.get("page");
            boolean found = list.stream().anyMatch(f -> f.ruleId().equals(rule) && pages(f).contains(page));
            if (!found) {
                missed.add(issue.get("id") + " " + rule + "@" + page);
            }
        }
        double rate = (expected - missed.size()) / (double) expected;
        assertThat(rate).as("detection rate %.2f, missed %s", rate, missed).isGreaterThanOrEqualTo(0.8);
    }

    @Test
    void comparisonClassifiesFixedPersistentAndNewIssues() {
        Map<String, Object> result = comparison.compare(evalA, evalB);
        @SuppressWarnings("unchecked")
        var items = (List<ComparisonService.Item>) result.get("items");
        assertThat(items).anySatisfy(i -> {
            assertThat(i.ruleId()).isEqualTo("AXE:link-name");
            assertThat(i.status()).isEqualTo("FIXED");
        });
        assertThat(items).anySatisfy(i -> {
            assertThat(i.ruleId()).isEqualTo("AXE:image-alt");
            assertThat(i.status()).isEqualTo("PERSISTENT");
        });
        assertThat(items).anySatisfy(i -> {
            assertThat(i.ruleId()).isEqualTo("AXE:button-name");
            assertThat(i.status()).isEqualTo("NEW");
        });
        assertThat(items).anySatisfy(i -> {
            assertThat(i.ruleId()).isEqualTo("KBD-UNREACHABLE");
            assertThat(i.status()).isEqualTo("PERSISTENT");
        });
    }

    @Test
    void reviewDecisionsPersistAndStaleUpdatesAreRejected() {
        Finding f = findings.list(evalA, null).stream().filter(x -> x.status().equals("OPEN")).findFirst().orElseThrow();
        assertThatThrownBy(() -> reviews.review(f.id(), new ReviewService.ReviewRequest("REJECT", "Lee", "", f.version(), null, null, null)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("reason");
        var accepted = reviews.review(f.id(), new ReviewService.ReviewRequest("ACCEPT", "Lee", "Confirmed in replay", f.version(), null, null, null));
        assertThat(accepted.status()).isEqualTo("ACCEPTED");
        assertThat(findings.find(f.id()).orElseThrow().status()).isEqualTo("ACCEPTED");
        assertThatThrownBy(() -> reviews.review(f.id(), new ReviewService.ReviewRequest("REOPEN", "Kim", null, f.version(), null, null, null)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("changed by someone else");
        assertThat(findings.reviewEvents(f.id())).singleElement().satisfies(e -> {
            assertThat(e.reviewer()).isEqualTo("Lee");
            assertThat(e.toStatus()).isEqualTo("ACCEPTED");
        });
    }

    @Test
    void browserBlocksOtherOriginsAndRefusesDirectNavigation() {
        var persona = catalog.persona("impatient-power-user").orElseThrow();
        var guard = new OriginGuard(targetA.allowedOrigins());
        try (var session = BrowserSession.open(persona, guard, url -> BrowserSession.pageKey(targetA.baseUrl(), url),
                new BrowserSession.Options(true, Duration.ofSeconds(5), Duration.ofSeconds(15)))) {
            assertThatThrownBy(() -> session.navigate("https://social.example.com/pinecone-demo"))
                    .isInstanceOf(IllegalArgumentException.class);
            session.navigate(targetA.baseUrl() + "product.html?id=bottle");
            // Simulate a page-initiated request to another origin (as an injected script or link would make).
            session.page().evaluate("() => fetch('https://social.example.com/track').catch(() => null)");
            session.page().waitForTimeout(500);
            assertThat(session.blockedRequests()).anyMatch(u -> u.startsWith("https://social.example.com"));
        }
    }

    @Test
    void invalidRequestsAreRejectedWithClearMessages() {
        assertThatThrownBy(() -> evaluations.create(new EvaluationService.CreateRequest(targetA.id(), List.of("purchase"), List.of("nobody"), "scripted")))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unknown or inactive persona");
        assertThatThrownBy(() -> targets.create("Evil", "x", "http://169.254.169.254/", true))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("allowed-hosts");
    }

    @Autowired com.uxagent.findings.EvidenceAnnotator annotator;
    @Autowired com.uxagent.evaluation.ReplayService replay;

    @Test
    void evidenceHighlightsUseOnlyMeasuredLocations() throws Exception {
        List<Finding> list = findings.list(evalA, null);
        Finding noFeedback = list.stream().filter(f -> f.ruleId().equals("FR-02")).findFirst().orElseThrow();
        var views = findings.evidence(noFeedback.id()).stream().map(e -> annotator.view(e, e.type(), e.targetDescriptor())).toList();
        assertThat(views).anySatisfy(v -> {
            assertThat(v.annotation().pinpointed()).isTrue();
            assertThat(v.annotation().space()).isEqualTo("viewport");
            assertThat(v.annotation().boxes()).isNotEmpty();
            assertThat(v.explanation()).contains("Nothing visibly happened").contains("Add to cart");
        });
        Finding contrast = list.stream().filter(f -> f.ruleId().equals("AXE:color-contrast") && pages(f).contains("product")).findFirst().orElseThrow();
        var cv = annotator.view(findings.evidence(contrast.id()).get(0), "AXE:color-contrast", null);
        assertThat(cv.annotation().pinpointed()).isTrue();
        assertThat(cv.annotation().space()).isEqualTo("page");
        var image = store.findArtifact(cv.annotation().imageArtifactId()).orElseThrow();
        assertThat(image.kind()).isEqualTo("EVIDENCE_FULLPAGE");
        assertThat(artifacts.fileOf(image)).isPresent();
        Finding wording = list.stream().filter(f -> f.ruleId().equals("LANG-UNCLEAR-WORDING")).findFirst().orElseThrow();
        var wv = annotator.view(findings.evidence(wording.id()).get(0), "LANG-UNCLEAR-WORDING", null);
        assertThat(wv.annotation().pinpointed()).isFalse();
        assertThat(wv.annotation().boxes()).isEmpty();
        assertThat(wv.annotation().note()).contains("could not be pinpointed");
    }

    @Test
    void replayStepsExplainWhatHappenedInPlainLanguage() {
        var run = store.runsOf(evalA).stream().filter(r -> r.personaKey().equals("first-time-cautious")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        var steps = (List<com.uxagent.evaluation.ReplayService.StepView>) replay.replay(run.id()).get("steps");
        assertThat(steps).anySatisfy(s -> {
            assertThat(s.action()).isEqualTo("Click “Add to cart”");
            assertThat(s.result()).isEqualTo("NO_RESPONSE");
        });
        assertThat(steps).anySatisfy(s -> assertThat(s.issues()).anySatisfy(i -> assertThat(i.findingPublicId()).startsWith("UXF-")));
        assertThat(steps).noneMatch(s -> s.action().matches(".*\\be\\d+\\b.*"));
        assertThat(steps.get(steps.size() - 1).result()).isEqualTo("COMPLETED");
    }

    @Test
    void reviewerOverridesCarryOverToLaterRunsOfTheSameApp() {
        Finding original = findings.list(evalA, null).stream().filter(f -> f.ruleId().equals("FR-02")).findFirst().orElseThrow();
        reviews.classify(original.id(), new ReviewService.ClassificationRequest("LOW", "P3", "Known, accepted for this release", "Lee",
                findings.find(original.id()).orElseThrow().version()));
        UUID rerun = evaluations.create(new EvaluationService.CreateRequest(targetA.id(), List.of("purchase"),
                List.of("first-time-cautious"), "scripted", "Re-run for carry-over")).id();
        await(rerun);
        Finding again = findings.list(rerun, null).stream().filter(f -> f.fingerprint().equals(original.fingerprint())).findFirst().orElseThrow();
        assertThat(again.occurrence()).isEqualTo("RECURRING");
        assertThat(again.previousFindingId()).isEqualTo(original.id());
        assertThat(again.severity()).isEqualTo("LOW");
        assertThat(again.severityOverridden()).isTrue();
        assertThat(again.priority()).isEqualTo("P3");
        assertThat(again.suggestedSeverity()).isEqualTo(original.suggestedSeverity());
    }

    @SuppressWarnings("unchecked")
    static List<String> pages(Finding f) {
        Object p = f.scoreBreakdown().get("pages");
        return p instanceof List<?> l ? (List<String>) l : List.of(String.valueOf(f.pageKey()));
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
