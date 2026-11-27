package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.FindingStore;
import com.uxagent.integration.jira.JiraExportService;
import com.uxagent.integration.jira.JiraExportService.Action;
import com.uxagent.review.ReviewService;
import com.uxagent.target.TargetService;

/** Jira export against a deterministic fake Jira (no real Jira was contacted by these tests). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JiraExportTest {

    static final FakeJiraServer JIRA;

    static {
        try {
            JIRA = new FakeJiraServer();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void jira(DynamicPropertyRegistry r) {
        r.add("jira.base-url", JIRA::baseUrl);
        r.add("jira.email", () -> "qa@example.test");
        r.add("jira.api-token", () -> "test-token");
        r.add("jira.project-key", () -> "UX");
        r.add("jira.timeout", () -> "1s");
        r.add("jira.reconcile-cooldown", () -> "0s");
        r.add("jira.app-public-url", () -> "https://ux-agent.example.test");
    }

    @Autowired JiraExportService jira;
    @Autowired FindingStore findings;
    @Autowired EvaluationStore store;
    @Autowired TargetService targets;
    @Autowired ReviewService reviews;

    TargetService.TargetVersion target;

    @AfterAll
    void stop() {
        JIRA.close();
    }

    @BeforeEach
    void reset() {
        JIRA.reset();
        if (target == null) {
            target = targets.create("Jira Test App", "v1", DemoSiteServer.shared().base("a"), true);
        }
    }

    /** A new accepted finding with a unique fingerprint (optionally in a fresh run of the same app). */
    long acceptedFinding(String fingerprint) {
        UUID eval = UUID.randomUUID();
        store.insertEvaluation(eval, "Jira run", target.id(), "scripted", List.of("purchase"), List.of("first-time-cautious"), Map.of());
        long id = findings.insertIfAbsent(new FindingStore.NewFinding(eval, fingerprint, "purchase", "checkout", "Unclear error = \"x\"",
                "FRICTION", "FR-04", List.of(), "desc", "impact", "fix", "HIGH", "P1", 40.0, Map.of(), 0.9, "MEASURED",
                List.of("first-time-cautious"), 1, FindingStore.correlationKey(target.appName(), "purchase", fingerprint)));
        reviews.review(id, new ReviewService.ReviewRequest("ACCEPT", "rita", null, 0, null, null, null));
        return id;
    }

    @Test
    void firstExportCreatesOneIssueAndRepeatedExportsReuseIt() {
        long id = acceptedFinding("fp-once-" + UUID.randomUUID());
        var first = jira.export(id, Action.EXPORT, "rita");
        assertThat(first.state()).isEqualTo("LINKED");
        assertThat(first.issueKey()).startsWith("UX-");
        var again = jira.export(id, Action.EXPORT, "rita");
        assertThat(again.issueKey()).isEqualTo(first.issueKey());
        assertThat(again.message()).contains("reused");
        assertThat(JIRA.creates.get()).isEqualTo(1);
        var stored = JIRA.issues.get(first.issueKey());
        assertThat(stored.labels()).contains(findings.find(id).orElseThrow().correlationKey(), "ux-agent", "severity-high", "priority-p1");
        assertThat(stored.fields().get("raw").toString()).contains("https://ux-agent.example.test/issues/").contains("Steps to reproduce")
                .contains("What happened").contains("Expected behaviour").doesNotContain("Suggested fix");
        // One history entry for the link; repeated exports that change nothing add none.
        assertThat(findings.reviewEvents(id)).filteredOn(e -> e.action().equals("JIRA_EXPORT")).hasSize(1);
        assertThat(findings.find(id).orElseThrow().status()).isEqualTo("ACCEPTED"); // export never changes review status
    }

    @Test
    void reopeningAndReacceptingDoesNotCreateASecondIssue() {
        long id = acceptedFinding("fp-reopen-" + UUID.randomUUID());
        var first = jira.export(id, Action.EXPORT, "rita");
        var f = findings.find(id).orElseThrow();
        reviews.review(id, new ReviewService.ReviewRequest("REOPEN", "rita", "needs another look", f.version(), null, null, null));
        f = findings.find(id).orElseThrow();
        reviews.review(id, new ReviewService.ReviewRequest("ACCEPT", "rita", null, f.version(), null, null, null));
        var second = jira.export(id, Action.EXPORT, "rita");
        assertThat(second.issueKey()).isEqualTo(first.issueKey());
        assertThat(JIRA.creates.get()).isEqualTo(1);
    }

    @Test
    void rejectedFindingsCannotBeExportedAndRejectingDoesNotTouchTheIssue() {
        long id = acceptedFinding("fp-reject-" + UUID.randomUUID());
        var first = jira.export(id, Action.EXPORT, "rita");
        var f = findings.find(id).orElseThrow();
        reviews.review(id, new ReviewService.ReviewRequest("REOPEN", "rita", null, f.version(), null, null, null));
        f = findings.find(id).orElseThrow();
        reviews.review(id, new ReviewService.ReviewRequest("REJECT", "rita", "false positive", f.version(), null, null, null));
        assertThatThrownBy(() -> jira.export(id, Action.EXPORT, "rita")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("Only accepted");
        assertThat(JIRA.issues).containsKey(first.issueKey());
        assertThat(findings.jiraFor(f.correlationKey())).get().satisfies(l -> assertThat(l.issueKey()).isEqualTo(first.issueKey()));
    }

    @Test
    void concurrentExportsOfTheSameFindingCreateExactlyOneIssue() throws Exception {
        long id = acceptedFinding("fp-concurrent-" + UUID.randomUUID());
        JIRA.createDelayMs = 300; // widen the race window (still below the 1 s client timeout)
        var pool = Executors.newFixedThreadPool(6);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            results.add(pool.submit((Callable<String>) () -> {
                try {
                    return jira.export(id, Action.EXPORT, "rita").state();
                } catch (ResponseStatusException e) {
                    return "CONFLICT";
                }
            }));
        }
        List<String> states = new ArrayList<>();
        for (var r : results) {
            states.add(r.get());
        }
        pool.shutdown();
        assertThat(JIRA.creates.get()).isEqualTo(1);
        assertThat(states).contains("LINKED");
        assertThat(states).allMatch(s -> s.equals("LINKED") || s.equals("CONFLICT") || s.equals("REUSED"));
    }

    @Test
    void ambiguousTimeoutIsReconciledBySearchingInsteadOfCreatingAgain() {
        long id = acceptedFinding("fp-timeout-" + UUID.randomUUID());
        JIRA.createDelayMs = 2500; // Jira stores the issue, but the client (1 s timeout) never sees the answer
        var first = jira.export(id, Action.EXPORT, "rita");
        assertThat(first.state()).isEqualTo("NEEDS_RECONCILIATION");
        assertThat(JIRA.creates.get()).isEqualTo(1);
        JIRA.createDelayMs = 0;
        var second = jira.export(id, Action.EXPORT, "rita");
        assertThat(second.state()).isEqualTo("REUSED");
        assertThat(second.issueKey()).isNotNull();
        assertThat(JIRA.creates.get()).isEqualTo(1);
    }

    @Test
    void sameIssueInALaterRunReusesTheJiraIssue() {
        String fp = "fp-recurring-" + UUID.randomUUID();
        long first = acceptedFinding(fp);
        var created = jira.export(first, Action.EXPORT, "rita");
        long later = acceptedFinding(fp); // new run of the same app, same fingerprint and journey
        var reused = jira.export(later, Action.EXPORT, "rita");
        assertThat(reused.issueKey()).isEqualTo(created.issueKey());
        long unrelated = acceptedFinding("fp-other-" + UUID.randomUUID());
        assertThat(jira.export(unrelated, Action.EXPORT, "rita").issueKey()).isNotEqualTo(created.issueKey());
        assertThat(JIRA.creates.get()).isEqualTo(2);
    }

    @Test
    void deletedJiraIssueIsReportedAndOnlyExplicitRelinkActs() {
        long id = acceptedFinding("fp-deleted-" + UUID.randomUUID());
        var first = jira.export(id, Action.EXPORT, "rita");
        JIRA.issues.remove(first.issueKey());
        var check = jira.export(id, Action.EXPORT, "rita");
        assertThat(check.state()).isEqualTo("INVALID_LINK");
        assertThat(JIRA.creates.get()).isEqualTo(1);
        assertThatThrownBy(() -> jira.export(id, Action.EXPORT, "rita")).hasMessageContaining("relink");
        var relinked = jira.export(id, Action.RELINK, "rita"); // searches first; nothing carries the marker, so it creates
        assertThat(relinked.state()).isEqualTo("LINKED");
        assertThat(JIRA.creates.get()).isEqualTo(2);
    }

    @Test
    void authPermissionAndOutageErrorsAreUnderstandableAndHarmless() {
        long id = acceptedFinding("fp-errors-" + UUID.randomUUID());
        int eventsBefore = findings.reviewEvents(id).size();
        JIRA.failAllWith = 403;
        var forbidden = jira.export(id, Action.EXPORT, "rita");
        assertThat(forbidden.state()).isEqualTo("FAILED");
        assertThat(forbidden.message()).contains("permission");
        JIRA.failAllWith = 503;
        var outage = jira.export(id, Action.EXPORT, "rita");
        assertThat(outage.state()).isEqualTo("FAILED");
        assertThat(outage.message()).contains("nothing was created");
        String good = JIRA.expectedAuth;
        JIRA.failAllWith = 0;
        JIRA.expectedAuth = "Basic other";
        assertThat(jira.export(id, Action.EXPORT, "rita").message()).contains("credentials");
        JIRA.expectedAuth = good;
        assertThat(JIRA.creates.get()).isZero();
        var f = findings.find(id).orElseThrow();
        assertThat(f.status()).isEqualTo("ACCEPTED");
        assertThat(findings.reviewEvents(id)).hasSizeGreaterThan(eventsBefore);
        // Recovers once Jira is healthy again.
        assertThat(jira.export(id, Action.EXPORT, "rita").state()).isEqualTo("LINKED");
        assertThat(jira.testConnection()).containsEntry("ok", true);
    }
}
