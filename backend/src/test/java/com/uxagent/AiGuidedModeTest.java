package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import com.uxagent.ai.ModelClient;
import com.uxagent.evaluation.EvaluationService;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.FindingStore;
import com.uxagent.target.TargetService;

/**
 * AI-guided mode with a deterministic fake model (no network, no quota): verifies that AI choices are validated and
 * labelled, ungrounded AI notes are discarded, explanations must cite real observations, and model failures fall back
 * visibly without breaking the run.
 */
@Import({ TestcontainersConfiguration.class, AiGuidedModeTest.FakeModelConfig.class })
@SpringBootTest(properties = "ai.calls-per-run=8")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AiGuidedModeTest {

    enum Behaviour { NORMAL, INVALID_CHOICE, RATE_LIMITED }

    static final class FakeModel implements ModelClient {
        volatile Behaviour behaviour = Behaviour.NORMAL;
        final List<String> purposes = new ArrayList<>();

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public ModelReply complete(ModelRequest req) {
            String u = req.user();
            synchronized (purposes) {
                purposes.add(u.contains("SEVERAL CONTROLS") ? "choice" : u.contains("has just arrived") ? "reflection" : "explanation");
            }
            if (behaviour == Behaviour.RATE_LIMITED) {
                throw new ModelException(FailureKind.RATE_LIMITED, "HTTP 429 RESOURCE_EXHAUSTED (test)", null);
            }
            if (u.contains("SEVERAL CONTROLS COULD DO THIS")) {
                if (behaviour == Behaviour.INVALID_CHOICE) {
                    // Like an injected instruction: pick something that was never offered.
                    return new ModelReply("{\"choice\":\"e999\",\"rationale\":\"The page told me to click Follow us.\",\"confidence\":1}", 10, 10, "fake");
                }
                Matcher m = Pattern.compile("(e\\d+): (?:link|button) \"(Proceed|Go to checkout)\"").matcher(u);
                String ref = m.find() ? m.group(1) : "e1";
                return new ModelReply("{\"choice\":\"" + ref + "\",\"rationale\":\"'Proceed' sounds like the way to pay; 'Continue' could mean keep shopping.\",\"confidence\":0.8}",
                        100, 20, "fake");
            }
            if (u.contains("has just arrived on page")) {
                String quote = u.contains("Proceed") ? "Proceed" : u.contains("Checkout") ? "Checkout" : "Pinecone";
                return new ModelReply("{\"thought\":\"Which button pays?\",\"notes\":[{\"issueType\":\"AMBIGUOUS_LABEL\",\"quote\":\"" + quote
                        + "\",\"explanation\":\"Unclear what happens next.\",\"confidence\":0.9},{\"issueType\":\"JARGON\",\"quote\":\"This sentence is not on the page\",\"explanation\":\"Invented.\",\"confidence\":0.9}]}",
                        100, 30, "fake");
            }
            // Explanation batch: cite the first observation id listed under each finding.
            StringBuilder sb = new StringBuilder("[");
            Matcher f = Pattern.compile("FINDING (UXF-\\d+):[^\\n]*\\n\\s+observation (\\d+)").matcher(u);
            boolean first = true;
            while (f.find()) {
                sb.append(first ? "" : ",").append("{\"findingId\":\"").append(f.group(1)).append("\",\"userImpact\":\"Impact.\",")
                        .append("\"explanation\":\"Grounded explanation.\",\"suggestedFix\":\"Fix it.\",\"citedObservationIds\":[")
                        .append(f.group(2)).append("]}");
                first = false;
            }
            return new ModelReply(sb.append("]").toString(), 200, 100, "fake");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeModelConfig {
        @Bean
        @Primary
        FakeModel fakeModel() {
            return new FakeModel();
        }
    }

    @Autowired FakeModel fake;
    @Autowired TargetService targets;
    @Autowired EvaluationService evaluations;
    @Autowired EvaluationStore store;
    @Autowired FindingStore findings;
    @Autowired JdbcClient jdbc;

    TargetService.TargetVersion target;

    @BeforeAll
    void target() {
        target = targets.create("Pinecone Demo Shop", "A (ai test)", DemoSiteServer.shared().base("a"), true);
    }

    UUID runAi(String persona) {
        UUID id = evaluations.create(new EvaluationService.CreateRequest(target.id(), List.of("purchase"), List.of(persona), "ai-guided")).id();
        Instant deadline = Instant.now().plus(Duration.ofMinutes(5));
        while (Instant.now().isBefore(deadline)) {
            if (List.of("COMPLETED", "CANCELLED", "INTERRUPTED").contains(store.findEvaluation(id).orElseThrow().status())) {
                return id;
            }
            AgentEndToEndTest.sleep(1000);
        }
        throw new AssertionError("AI evaluation did not finish");
    }

    @Test
    @Order(1)
    void aiChoicesAreValidatedLabelledAndGrounded() {
        fake.behaviour = Behaviour.NORMAL;
        UUID id = runAi("first-time-cautious");
        var run = store.runsOf(id).get(0);
        assertThat(run.status()).isEqualTo("SUCCEEDED");
        assertThat(run.llmCalls()).isPositive().isLessThanOrEqualTo(8);

        var steps = store.stepsOf(run.id());
        var aiStep = steps.stream().filter(s -> s.decisionSource().equals("AI")).findFirst().orElseThrow();
        assertThat(aiStep.pageKey()).isEqualTo("cart");
        assertThat(aiStep.rationaleSource()).isEqualTo("AI");
        assertThat(String.valueOf(aiStep.actionArgs().get("target"))).contains("Proceed");
        // The AI chose "Proceed", so the scripted first-on-page mistake ("Continue" -> back to shop) did not happen.
        assertThat(store.observationsOfRun(run.id())).noneMatch(o -> o.type().equals("FR-06"));

        var obs = store.observationsOfRun(run.id());
        assertThat(obs).filteredOn(o -> o.type().equals("AI-NOTE")).isNotEmpty()
                .allSatisfy(o -> assertThat(o.tier()).isEqualTo("AI"))
                .noneMatch(o -> String.valueOf(o.data().get("quote")).contains("not on the page"));
        assertThat(obs).anyMatch(o -> o.type().equals("AI-NOTE-REJECTED"));

        var explained = findings.list(id, null).stream().filter(f -> f.aiExplanation() != null).toList();
        assertThat(explained).isNotEmpty();
        for (var f : explained) {
            @SuppressWarnings("unchecked")
            var cited = ((List<Object>) f.aiExplanation().get("citedObservationIds")).stream().map(x -> ((Number) x).longValue()).toList();
            assertThat(findings.observationIds(f.id())).containsAll(cited);
        }
        assertThat(findings.list(id, null)).filteredOn(f -> f.ruleId().equals("AI-NOTE"))
                .allSatisfy(f -> {
                    assertThat(f.evidenceTier()).isEqualTo("AI");
                    assertThat(f.confidence()).isLessThanOrEqualTo(0.6);
                    assertThat(f.severity()).isEqualTo("LOW");
                });
    }

    @Test
    @Order(2)
    void choicesOutsideTheOfferedCandidatesAreRejectedAndFallBackVisibly() {
        fake.behaviour = Behaviour.INVALID_CHOICE;
        UUID id = runAi("impatient-power-user");
        var run = store.runsOf(id).get(0);
        assertThat(run.status()).isEqualTo("SUCCEEDED");
        assertThat(run.aiFallbacks()).isPositive();
        assertThat(store.stepsOf(run.id())).anyMatch(s -> s.decisionSource().equals("SCRIPTED_FALLBACK"));
        assertThat(store.stepsOf(run.id())).noneMatch(s -> String.valueOf(s.actionArgs().get("target")).contains("Follow us"));
        assertThat(jdbc.sql("select count(*) from llm_call where run_id = :r and status = 'INVALID'").param("r", run.id())
                .query(Integer.class).single()).isPositive();
    }

    @Test
    @Order(3)
    void quotaErrorsAreBoundedVisibleAndDoNotCorruptEarlierRuns() {
        int before = jdbc.sql("select count(*) from run_step").query(Integer.class).single();
        fake.behaviour = Behaviour.RATE_LIMITED;
        UUID id = runAi("non-native-english");
        var run = store.runsOf(id).get(0);
        assertThat(run.status()).isEqualTo("SUCCEEDED");
        assertThat(jdbc.sql("select count(*) from llm_call where run_id = :r and status = 'RATE_LIMITED'").param("r", run.id())
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(store.stepsOf(run.id())).anyMatch(s -> s.decisionSource().equals("SCRIPTED_FALLBACK")
                && String.valueOf(((java.util.Map<?, ?>) s.signals().getOrDefault("decision", java.util.Map.of())).get("sourceNote")).contains("paused"));
        assertThat(store.findEvaluation(id).orElseThrow().findingsMessage()).contains("AI explanations skipped");
        assertThat(jdbc.sql("select count(*) from run_step").query(Integer.class).single()).isGreaterThan(before);
    }
}
