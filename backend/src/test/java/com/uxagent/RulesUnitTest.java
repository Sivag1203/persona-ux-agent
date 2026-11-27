package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.uxagent.ai.AiReflectorAccess;
import com.uxagent.ai.ModelGatewayAccess;
import com.uxagent.analysis.AxeScanner;
import com.uxagent.analysis.LanguageAnalyzer;
import com.uxagent.analysis.WcagMapper;
import com.uxagent.browser.Action;
import com.uxagent.browser.BrowserSession;
import com.uxagent.browser.OriginGuard;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.FindingAggregatorAccess;

/** Deterministic rules that need no browser or database. */
class RulesUnitTest {

    @Test
    void originGuardAllowsOnlyConfiguredOrigins() {
        OriginGuard g = new OriginGuard(List.of("http://localhost:8081"));
        assertThat(g.allows("http://localhost:8081/a/index.html")).isTrue();
        assertThat(g.allows("http://localhost:8082/")).isFalse();
        assertThat(g.allows("https://social.example.com/x")).isFalse();
        assertThat(g.allows("data:image/png;base64,AA==")).isTrue();
        assertThat(g.allows("not a url")).isFalse();
    }

    @Test
    void localDemoAllowListEntriesWithAPortMatchOnlyThatPort() {
        var props = new com.uxagent.config.AgentProperties(List.of("demo-app:8081", "test-host"), 0, null, null, null, null, true, null);
        assertThat(props.allowsLocal("demo-app", 8081, "http")).isTrue();
        assertThat(props.allowsLocal("demo-app", 8080, "http")).isFalse();
        assertThat(props.allowsLocal("demo-app", -1, "http")).isFalse();     // default port 80
        assertThat(props.allowsLocal("localhost", 8081, "http")).isFalse();  // not listed
        assertThat(props.allowsLocal("test-host", 5432, "http")).isTrue();   // bare host: any port
        var docker = new com.uxagent.target.TargetPolicy(new com.uxagent.config.AgentProperties(List.of("demo-app:8081"), 0, null, null, null, null, true, null), false);
        assertThat(docker.check("http://localhost:5432/").allowed()).isFalse();
        assertThat(docker.check("http://demo-app:8080/actuator").allowed()).isFalse();
        assertThat(docker.check("http://demo-app:8081/a/").local()).isTrue();
    }

    @Test
    void pageKeysAreVariantIndependent() {
        assertThat(BrowserSession.pageKey("http://localhost:8081/a/", "http://localhost:8081/a/product.html?id=bottle")).isEqualTo("product");
        assertThat(BrowserSession.pageKey("http://localhost:8081/b/", "http://localhost:8081/b/")).isEqualTo("index");
        assertThat(BrowserSession.pageKey("http://localhost:8081/a/", "https://social.example.com/x")).isEqualTo("external");
    }

    @Test
    void wcagTagsMapToSuccessCriteria() {
        assertThat(WcagMapper.successCriteria(List.of("cat.color", "wcag2aa", "wcag143"))).containsExactly("1.4.3");
        assertThat(WcagMapper.successCriteria(List.of("wcag1410", "wcag21aa"))).containsExactly("1.4.10");
        assertThat(WcagMapper.bestPracticeOnly(List.of("best-practice", "cat.keyboard"))).isTrue();
    }

    @Test
    void axeElementSignatureIsStableAcrossPages() {
        String html = "<button class=\"banner-close\" type=\"button\"><svg></svg></button>";
        assertThat(AxeScanner.signature(html, "button")).isEqualTo(AxeScanner.signature(html, ".promo-banner > .wrap > button"));
        assertThat(AxeScanner.signature("<img src=\"assets/img/mug.svg\" width=\"240\">", "li:nth-child(4) > a > img")).isEqualTo("img[mug.svg]");
        assertThat(AxeScanner.normalizeSelector("ul > li:nth-child(3) > a")).isEqualTo("ul > li > a");
    }

    @Test
    void languageLensFindsIdiomsAndAbbreviations() {
        var obs = TestData.page("confirmation", List.of(), "You're all set!", "Hang tight while we get your goodies out the door.");
        var hits = LanguageAnalyzer.analyze(obs);
        assertThat(hits).extracting(LanguageAnalyzer.Hit::term).contains("you're all set", "hang tight", "goodies");
        assertThat(hits).extracting(LanguageAnalyzer.Hit::term).doesNotContain("all set");
        var plain = TestData.page("confirmation", List.of(), "Order confirmed", "We will send your order within 2 working days.");
        assertThat(LanguageAnalyzer.analyze(plain)).isEmpty();
    }

    @Test
    void targetsMatchByAccessibleNameAndFallBackForUnlabelledIcons() {
        var targets = List.of(new JourneyDefinition.Target(List.of("link", "button"), "(?i)^(?!.*\\badd\\b).*\\b(cart|basket|bag)\\b"));
        assertThat(ScriptedPolicyAccess.match(TestData.el("e1", "button", "button", "Add to cart"), targets)).isEqualTo(-1);
        assertThat(ScriptedPolicyAccess.match(TestData.element("e2", "a", "link", "", null, "cart.html", false), targets)).isEqualTo(0);
        assertThat(ScriptedPolicyAccess.match(TestData.element("e3", "a", "link", "Cart 1", null, "cart.html", false), targets)).isEqualTo(0);
    }

    @Test
    void selectOptionsPreferTheWantedValueElseFirstRealOption() {
        assertThat(ScriptedPolicyAccess.option(List.of("Country", "United Kingdom", "Ireland"), "United Kingdom")).isEqualTo("United Kingdom");
        assertThat(ScriptedPolicyAccess.option(List.of("How did you hear?", "Search engine", "Friend"), null)).isEqualTo("Search engine");
    }

    @Test
    void maskedArgumentsNeverContainSensitiveValues() {
        assertThat(Action.fill("e1", "password", "Secret-1").maskedArgs().get("value")).isEqualTo("[masked]");
        assertThat(Action.fill("e1", "email", "a@example.test").maskedArgs().get("value")).isEqualTo("[masked]");
        assertThat(Action.fill("e1", "city", "Testville").maskedArgs().get("value")).isEqualTo("Testville");
    }

    @Test
    void confidenceIsCappedByEvidenceTier() {
        assertThat(FindingAggregatorAccess.confidence("MEASURED", 4)).isEqualTo(0.95);
        assertThat(FindingAggregatorAccess.confidence("HEURISTIC", 1)).isEqualTo(0.65);
        assertThat(FindingAggregatorAccess.confidence("AI", 4)).isEqualTo(0.5);
        assertThat(FindingAggregatorAccess.confidence("AI", 1)).isLessThanOrEqualTo(0.6);
    }

    @Test
    void abandonmentOnlyCountsWhenThePersonaGaveUp() {
        UUID runId = UUID.randomUUID();
        var obs = new EvaluationStore.Observation(1, runId, 3, "FR-09", "MEASURED", "checkout", null, "gave up", Map.of(), null, null);
        assertThat(FindingAggregatorAccess.ruleFor(obs, "ABANDONED")).isEqualTo("FR-10");
        assertThat(FindingAggregatorAccess.ruleFor(obs, "ERROR")).isNull();
        assertThat(FindingAggregatorAccess.ruleFor(obs, "CANCELLED")).isNull();
    }

    @Test
    void severityEscalatesForBlockingKeyboardBarriersAndRepeatedValidation() {
        UUID runId = UUID.randomUUID();
        var blocking = new EvaluationStore.Observation(1, runId, 3, "KBD-UNREACHABLE", "MEASURED", "cart", "x", "s", Map.of("blocking", true), null, null);
        assertThat(FindingAggregatorAccess.escalate("KBD-UNREACHABLE", "HIGH", List.of(blocking))).isEqualTo("CRITICAL");
        var second = new EvaluationStore.Observation(2, runId, 4, "FR-03", "MEASURED", "checkout", "x", "s", Map.of("attempt", 2), null, null);
        assertThat(FindingAggregatorAccess.escalate("FR-03", "MEDIUM", List.of(second))).isEqualTo("HIGH");
    }

    @Test
    void bareJsonArraysAreWrappedForSingleListSchemas() {
        assertThat(ModelGatewayAccess.wrap("[{\"a\":1}]", com.uxagent.ai.Prompts.ExplanationReply.class))
                .isEqualTo("{\"explanations\": [{\"a\":1}]}");
        assertThat(ModelGatewayAccess.wrap("[1]", com.uxagent.ai.Prompts.ChoiceReply.class)).isEqualTo("[1]");
        assertThat(ModelGatewayAccess.strip("```json\n{\"x\":1}\n```")).isEqualTo("{\"x\":1}");
    }

    @Test
    void aiQuotesAreNormalisedForGroundingChecks() {
        assertThat(AiReflectorAccess.normalize("You’re  all\nset!")).isEqualTo(AiReflectorAccess.normalize("you're all set!"));
    }

    @Test
    void catalogValidationRejectsBrokenDefinitions() {
        var broken = new JourneyDefinition("bad key", 0, "x", "", null, null, false, Map.of(), Map.of("missing", "(?i)x"), List.of(), "N/A",
                List.of("(unclosed"), null, List.of(), null, List.of(), List.of(), "scripted", null, null, null);
        assertThatThrownBy(() -> CatalogAccess.validateJourney(broken)).hasMessageContaining("key must be kebab-case")
                .hasMessageContaining("invalid regex").hasMessageContaining("has no testData");
    }

    /** Package-private access helpers live in the same packages as the code under test. */
    static final class ScriptedPolicyAccess {
        static int match(com.uxagent.browser.PageObservation.Element e, List<JourneyDefinition.Target> t) {
            return com.uxagent.agent.ScriptedPolicyAccess.matchTarget(e, t);
        }

        static String option(List<String> options, String wanted) {
            return com.uxagent.agent.ScriptedPolicyAccess.chooseOption(options, wanted);
        }
    }

    static final class CatalogAccess {
        static void validateJourney(JourneyDefinition j) {
            com.uxagent.catalog.CatalogAccess.validateJourney(j);
        }
    }
}
