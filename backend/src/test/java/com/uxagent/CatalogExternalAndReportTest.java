package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;

import com.uxagent.agent.ActionValidator;
import com.uxagent.browser.Action;
import com.uxagent.browser.BrowserSession;
import com.uxagent.browser.OriginGuard;
import com.uxagent.catalog.CatalogService;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.PersonaDefinition;
import com.uxagent.evaluation.EvaluationService;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.evaluation.TestRunService;
import com.uxagent.findings.FindingStore;
import com.uxagent.report.ReportExporter;
import com.uxagent.review.ReviewService;
import com.uxagent.target.TargetPolicy;
import com.uxagent.target.TargetService;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CatalogExternalAndReportTest {

    @Autowired CatalogService catalog;
    @Autowired EvaluationService evaluations;
    @Autowired EvaluationStore store;
    @Autowired TestRunService testRuns;
    @Autowired TargetService targets;
    @Autowired TargetPolicy policy;
    @Autowired FindingStore findings;
    @Autowired ReviewService reviews;
    @Autowired ReportExporter exporter;
    @Autowired com.uxagent.common.Json json;

    // ---------------------------------------------------------------- personas & journeys

    @Test
    void personasCanBeCreatedEditedDuplicatedAndDeactivatedWithoutChangingHistory() {
        PersonaDefinition base = catalog.persona("impatient-power-user").orElseThrow();
        var created = catalog.createPersona(rename(base, null, "Ravi the rusher"), "tess");
        assertThat(created.definition().key()).isEqualTo("ravi-the-rusher");
        assertThat(created.source()).isEqualTo("USER");
        assertThat(created.definition().version()).isEqualTo(1);

        var target = targets.findByBaseUrl(DemoSiteServer.shared().base("a"))
                .orElseGet(() -> targets.create("Pinecone Demo Shop", "A (history)", DemoSiteServer.shared().base("a"), true));
        UUID eval = store.findEvaluation(evaluations.createFromDefinitions(target, List.of(catalog.journey("explore").orElseThrow()),
                List.of(created.definition()), "scripted", "history").id()).orElseThrow().id();
        var updated = catalog.updatePersona("ravi-the-rusher", rename(created.definition(), "ravi-the-rusher", "Ravi (edited)"), "tess");
        assertThat(updated.definition().version()).isEqualTo(2);
        assertThat(updated.versions()).isEqualTo(2);
        var run = store.runsOf(eval).get(0);
        assertThat(store.runSnapshot(run.id(), "persona_snapshot")).containsEntry("name", "Ravi the rusher"); // history kept

        var copy = catalog.duplicatePersona("ravi-the-rusher", "tess");
        assertThat(copy.definition().key()).isEqualTo("ravi-the-rusher-copy");
        assertThat(copy.definition().name()).isEqualTo("Copy of Ravi (edited)");

        catalog.setActive("persona", "ravi-the-rusher", false);
        assertThat(catalog.personas()).noneMatch(p -> p.key().equals("ravi-the-rusher"));
        assertThat(catalog.listPersonas(true)).anyMatch(e -> e.definition().key().equals("ravi-the-rusher") && !e.active());
        assertThatThrownBy(() -> evaluations.create(new EvaluationService.CreateRequest(target.id(), List.of("explore"), List.of("ravi-the-rusher"), "scripted")))
                .hasMessageContaining("inactive");
    }

    @Test
    void invalidPersonasAndJourneysAreRejectedWithClearMessages() {
        PersonaDefinition base = catalog.persona("impatient-power-user").orElseThrow();
        var bad = new PersonaDefinition(null, 0, "", base.title(), base.summary(), "", base.context(), base.browser(), base.input(),
                new PersonaDefinition.Behaviour(500, 2, 50, 40, false, false, false, false, false, "random", 0, 0), List.of(), List.of(), List.of(), List.of());
        assertThatThrownBy(() -> catalog.createPersona(bad, "tess")).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Name is required").hasMessageContaining("Maximum steps").hasMessageContaining("Feedback wait");
        var goalWithoutCriteria = goal("No criteria", null);
        assertThatThrownBy(() -> catalog.createJourney(goalWithoutCriteria, "tess")).hasMessageContaining("success criterion");
        var created = catalog.createJourney(goal("Find the bottle", new JourneyDefinition.SuccessCriteria("product", null)), "tess");
        assertThat(created.definition().type()).isEqualTo("goal");
        assertThat(catalog.journeyEntry(created.definition().key())).isPresent();
    }

    @Test
    void journeyGoalTextSurvivesStorageApiJsonAndRunSnapshots() {
        // Regression: isGoal() used to be serialized as "goal": false, overwriting the goal text.
        var created = catalog.createJourney(goal("Goal text check", new JourneyDefinition.SuccessCriteria("product", null)), "tess");
        assertThat(catalog.journey(created.definition().key()).orElseThrow().goal()).isEqualTo("Find the trail water bottle");
        JourneyDefinition purchase = catalog.journey("purchase").orElseThrow();
        assertThat(purchase.goal()).isNotBlank().isNotEqualTo("false");
        assertThat(json.write(purchase)).contains("\"goal\":\"" + purchase.goal().replace("\"", "\\\"") + "\"").doesNotContain("\"explore\":");

        var target = targets.findByBaseUrl(DemoSiteServer.shared().base("a"))
                .orElseGet(() -> targets.create("Pinecone Demo Shop", "A (goal text)", DemoSiteServer.shared().base("a"), true));
        UUID eval = evaluations.createFromDefinitions(target, List.of(catalog.journey("explore").orElseThrow()),
                List.of(catalog.persona("impatient-power-user").orElseThrow()), "scripted", "goal text").id();
        var run = store.runsOf(eval).get(0);
        assertThat(store.runSnapshot(run.id(), "journey_snapshot")).containsEntry("goal", catalog.journey("explore").orElseThrow().goal());
        await(eval);
    }

    @Test
    void scriptedJourneysOnlyRunOnTheirOwnApplication() {
        var other = targets.create("Some Other App", "v1", "http://localhost:9/other/", true);
        var problems = evaluations.configurationProblems(other, List.of(catalog.journey("purchase").orElseThrow()),
                List.of(catalog.persona("impatient-power-user").orElseThrow()), "scripted");
        assertThat(problems).anyMatch(p -> p.contains("written for Pinecone Demo Shop"));
    }

    // ---------------------------------------------------------------- external-site safety

    @Test
    void maliciousAndPrivateAddressesAreRefused() {
        assertThat(policy.check("file:///etc/passwd").allowed()).isFalse();
        assertThat(policy.check("javascript:alert(1)").allowed()).isFalse();
        assertThat(policy.check("ftp://example.com/").allowed()).isFalse();
        assertThat(policy.check("https://user:pass@example.com/").reason()).contains("passwords");
        assertThat(policy.check("http://169.254.169.254/latest/meta-data/").allowed()).isFalse();
        assertThat(policy.check("https://169.254.169.254/").reason()).contains("private, local or reserved");
        assertThat(policy.check("https://10.0.0.5/").allowed()).isFalse();
        assertThat(policy.check("https://192.168.1.1/").allowed()).isFalse();
        assertThat(policy.check("https://100.64.0.1/").allowed()).isFalse();
        assertThat(policy.check("https://[::1]/").allowed()).isFalse();
        assertThat(policy.check("https://[fd00::1]/").allowed()).isFalse();
        assertThat(policy.check("https://[::ffff:127.0.0.1]/").allowed()).isFalse();
        assertThat(policy.check("https://0.0.0.0/").allowed()).isFalse();
        assertThat(policy.check("https://metadata.google.internal/").allowed()).isFalse();
        assertThat(policy.check("https://intranet.corp/").allowed()).isFalse();
        assertThat(policy.check("http://8.8.8.8/").reason()).contains("https://");
        assertThat(policy.check("https://8.8.8.8/").allowed()).isTrue();
        assertThat(policy.check("http://localhost:8081/a/").local()).isTrue(); // explicit local-demo list only
    }

    @Test
    void preflightExplainsWhyARunCannotStart() {
        var pf = testRuns.preflight(new TestRunService.TestRunRequest(null, null, "http://169.254.169.254/", null, "explore", null, null, null, null,
                List.of("impatient-power-user"), "scripted"), "tess");
        assertThat(pf.ok()).isFalse();
        assertThat(pf.checks()).anyMatch(c -> !c.ok() && c.message().contains("https") || c.message().contains("private"));
        var goalNoAi = testRuns.preflight(new TestRunService.TestRunRequest(null, targets.findByBaseUrl(DemoSiteServer.shared().base("a")).map(t -> t.id())
                .orElseGet(() -> targets.create("Pinecone Demo Shop", "A (pf)", DemoSiteServer.shared().base("a"), true).id()), null, null, "journey", null,
                "Find a mug", "product", null, List.of("impatient-power-user"), "scripted"), "tess");
        assertThat(goalNoAi.ok()).isFalse();
        assertThat(goalNoAi.checks()).anyMatch(c -> !c.ok() && c.message().contains("Goal journeys need the AI assistant"));
    }

    @Test
    void redirectsToAnotherSiteAreBlockedBeforeTheBrowserFollowsThem() {
        DemoSiteServer site = DemoSiteServer.shared();
        String base = site.base("a");
        var guard = new OriginGuard(List.of(OriginGuard.originOf(base)));
        var persona = catalog.persona("impatient-power-user").orElseThrow();
        try (var session = BrowserSession.open(persona, guard, url -> BrowserSession.pageKey(base, url),
                new BrowserSession.Options(true, Duration.ofSeconds(5), Duration.ofSeconds(10)), h -> false)) {
            assertThatThrownBy(() -> session.navigate(base + "redirect-away.html")).hasMessageContaining("outside the allowed site");
            assertThat(session.blockedRequests()).anyMatch(u -> u.contains("127.0.0.1") && u.contains("secret.html"));
        }
        assertThat(site.hosts).noneMatch(h -> h.contains("secret.html"));
    }

    @Test
    void externalSiteRulesBlockIrreversibleActionsAndSensitiveFields() {
        var page = TestData.page("checkout", List.of(TestData.el("e1", "button", "button", "Place order"),
                TestData.element("e2", "input", "textbox", "Password", "password", null, false),
                TestData.element("e3", "input", "textbox", "Card number", "text", null, false),
                TestData.el("e4", "button", "button", "Continue")));
        assertThat(ActionValidator.externalRestrictions(Action.click("e1"), page)).get().asString().contains("never activated");
        assertThat(ActionValidator.externalRestrictions(Action.fill("e2", "pw", "x"), page)).isPresent();
        assertThat(ActionValidator.externalRestrictions(Action.fill("e3", "card", "x"), page)).isPresent();
        assertThat(ActionValidator.externalRestrictions(Action.click("e4"), page)).isEmpty();
    }

    @Test
    void exploreModeVisitsSeveralPagesWithoutSubmittingAnything() {
        var target = targets.findByBaseUrl(DemoSiteServer.shared().base("a"))
                .orElseGet(() -> targets.create("Pinecone Demo Shop", "A (explore)", DemoSiteServer.shared().base("a"), true));
        var e = testRuns.start(new TestRunService.TestRunRequest("Explore test", target.id(), null, null, "explore", null, null, null, null,
                List.of("impatient-power-user"), "scripted"), "tess");
        await(e.id());
        var run = store.runsOf(e.id()).get(0);
        assertThat(run.status()).isEqualTo("SUCCEEDED");
        var steps = store.stepsOf(run.id());
        assertThat(steps).noneMatch(s -> s.actionType().equals("FILL") || s.actionType().equals("SELECT"));
        assertThat(steps.stream().map(EvaluationStore.Step::pageKey).distinct().count()).isGreaterThanOrEqualTo(3);
        assertThat(steps).noneMatch(s -> String.valueOf(s.actionArgs().get("target")).contains("Follow us"));
        assertThat(findings.list(e.id(), null)).isNotEmpty(); // accessibility checks ran on the visited pages
    }

    // ---------------------------------------------------------------- reports

    @Test
    void reportsContainPersistedFindingsReviewerDecisionsAndEscapedCells() throws Exception {
        var target = targets.create("Report App", "v1", "http://localhost:9/report/", true);
        UUID eval = UUID.randomUUID();
        store.insertEvaluation(eval, "Report run", target.id(), "scripted", List.of("purchase"), List.of("first-time-cautious"), Map.of());
        long id = findings.insertIfAbsent(new FindingStore.NewFinding(eval, "fp-report", "purchase", "checkout", "=HYPERLINK(\"http://evil\") tab\t & ünïcödé",
                "FRICTION", "FR-04", List.of("3.3.1"), "Line one\nLine two with <b>markup</b> and \"quotes\"", "impact", "+fix it", "MEDIUM", "P2", 30.0,
                Map.of(), 0.65, "HEURISTIC", List.of("first-time-cautious"), 1, "uxa-report"));
        reviews.classify(id, new ReviewService.ClassificationRequest("CRITICAL", "P0", "blocks release", "rita", 0));
        reviews.review(id, new ReviewService.ReviewRequest("ACCEPT", "rita", "-confirmed", 1, null, null, null));

        ByteArrayOutputStream xlsx = new ByteArrayOutputStream();
        exporter.xlsx(eval, xlsx);
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx.toByteArray()))) {
            assertThat(wb.getSheetName(0)).isEqualTo("Summary");
            var sheet = wb.getSheet("Findings");
            var header = sheet.getRow(0);
            var row = sheet.getRow(1);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("Finding ID");
            assertThat(row.getCell(1).getStringCellValue()).startsWith("'=HYPERLINK"); // formula injection neutralised
            assertThat(row.getCell(1).getCellType()).isEqualTo(org.apache.poi.ss.usermodel.CellType.STRING);
            assertThat(row.getCell(3).getStringCellValue()).isEqualTo("Critical");
            assertThat(row.getCell(4).getStringCellValue()).isEqualTo("Medium");
            assertThat(row.getCell(5).getStringCellValue()).isEqualTo("P0");
            assertThat(row.getCell(7).getStringCellValue()).isEqualTo("Accepted");
            assertThat(row.getCell(18).getStringCellValue()).isEqualTo("'+fix it");
            assertThat((Object) wb.getSheet("Review history").getRow(1)).isNotNull();
            assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();
        }
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        exporter.pdf(eval, null, pdf);
        byte[] bytes = pdf.toByteArray();
        assertThat(new String(bytes, 0, 5)).isEqualTo("%PDF-");
        var reader = new org.openpdf.text.pdf.PdfReader(bytes);
        String text = new org.openpdf.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(2)
                + new org.openpdf.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1);
        assertThat(text).contains(findings.find(id).orElseThrow().publicId());
        reader.close();
    }

    @Test
    void emptyReportsAreValidFiles() throws Exception {
        var target = targets.create("Empty App", "v1", "http://localhost:9/empty/", true);
        UUID eval = UUID.randomUUID();
        store.insertEvaluation(eval, null, target.id(), "scripted", List.of("purchase"), List.of(), Map.of());
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        exporter.pdf(eval, null, pdf);
        assertThat(new String(pdf.toByteArray(), 0, 5)).isEqualTo("%PDF-");
        ByteArrayOutputStream xlsx = new ByteArrayOutputStream();
        exporter.xlsx(eval, xlsx);
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx.toByteArray()))) {
            assertThat(wb.getSheet("Findings").getLastRowNum()).isZero();
        }
        assertThatThrownBy(() -> exporter.pdf(UUID.randomUUID(), null, new ByteArrayOutputStream())).isInstanceOf(ResponseStatusException.class);
    }

    // ---------------------------------------------------------------- helpers

    void await(UUID id) {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(4));
        while (Instant.now().isBefore(deadline)) {
            if (List.of("COMPLETED", "CANCELLED", "INTERRUPTED").contains(store.findEvaluation(id).orElseThrow().status())) {
                return;
            }
            AgentEndToEndTest.sleep(1000);
        }
        throw new AssertionError("Run did not finish");
    }

    static PersonaDefinition rename(PersonaDefinition p, String key, String name) {
        return new PersonaDefinition(key, p.version(), name, p.title(), p.summary(), p.goal(), p.context(), p.browser(), p.input(), p.behaviour(),
                p.traits(), p.likelyFailures(), p.frictionSignals(), p.simulationLimits());
    }

    static JourneyDefinition goal(String name, JourneyDefinition.SuccessCriteria c) {
        return new JourneyDefinition(null, 0, name, "Find the trail water bottle", "", "/", false, Map.of(), Map.of(), List.of(), "N/A", List.of(), null,
                List.of(), null, List.of(), List.of(), "goal", null, c, 10);
    }
}
