package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.uxagent.auth.UserService;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.FindingStore;
import com.uxagent.target.TargetService;

/**
 * API-level authentication/authorization and the human-controlled classification workflow, exercised over HTTP with a
 * real session, real CSRF handling and PostgreSQL.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = { "INITIAL_ADMIN_USERNAME=first.admin", "INITIAL_ADMIN_PASSWORD=Bootstrap-Admin-2026!" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityAndReviewTest {

    static final String PW = "Correct-Horse-Battery-9";

    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired TargetService targets;
    @Autowired EvaluationStore store;
    @Autowired FindingStore findings;

    long findingId;
    String publicId;

    @BeforeAll
    void data() {
        users.create("tess.tester", "Tess", PW, List.of("TESTER"));
        users.create("rita.reviewer", "Rita", PW, List.of("REVIEWER"));
        var t = targets.create("Security Test App", "v1", DemoSiteServer.shared().base("a"), true);
        UUID eval = UUID.randomUUID();
        store.insertEvaluation(eval, "Security test run", t.id(), "scripted", List.of("purchase"), List.of("first-time-cautious"), Map.of());
        findingId = findings.insertIfAbsent(new FindingStore.NewFinding(eval, "fp-security-1", "purchase", "checkout",
                "Unclear validation message", "FRICTION", "FR-04", List.of("3.3.1"), "desc", "impact", "fix", "MEDIUM", "P2", 30.0,
                Map.of(), 0.65, "HEURISTIC", List.of("first-time-cautious"), 1,
                FindingStore.correlationKey("Security Test App", "purchase", "fp-security-1")));
        publicId = findings.find(findingId).orElseThrow().publicId();
    }

    MockHttpSession login(String user) throws Exception {
        var result = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + PW + "\"}")).andExpect(status().isOk()).andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    @Test
    void unauthenticatedRequestsAreRejectedButHealthIsOpen() throws Exception {
        mvc.perform(get("/api/findings")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/overview")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/artifacts/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/api/auth/status")).andExpect(status().isOk());
    }

    @Test
    void initialAdministratorIsCreatedFromEnvironmentOnly() throws Exception {
        assertThat(users.find("first.admin")).get().satisfies(u -> assertThat(u.roles()).contains("ADMIN"));
        mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"first.admin\",\"password\":\"Bootstrap-Admin-2026!\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.roles").isArray())
                .andExpect(jsonPath("$.roles[?(@ == 'FACTOR_PASSWORD')]").isEmpty()); // only application roles
    }

    @Test
    void wrongPasswordsAreThrottled() throws Exception {
        users.create("lock.me", "Lock", PW, List.of("TESTER"));
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"username\":\"lock.me\",\"password\":\"wrong-password-123\"}"))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.detail").value("Invalid username or password."));
        }
        mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"lock.me\",\"password\":\"" + PW + "\"}")).andExpect(status().isTooManyRequests());
    }

    @Test
    void rolesAreEnforcedOnTheServer() throws Exception {
        MockHttpSession tester = login("tess.tester");
        mvc.perform(get("/api/overview").session(tester)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/users").session(tester)).andExpect(status().isForbidden());
        mvc.perform(post("/api/findings/" + findingId + "/classification").session(tester).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"severity\":\"LOW\",\"expectedVersion\":0}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void dashboardOriginCanUseEveryWriteMethod() throws Exception {
        // Regression: PUT was missing from the CORS methods, so persona/journey/user edits failed behind the proxy.
        var u = users.create("cors.check", "Cors", PW, List.of("TESTER"));
        var admin = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"first.admin\",\"password\":\"Bootstrap-Admin-2026!\"}")).andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
        mvc.perform(put("/api/admin/users/" + u.id()).session(admin).with(csrf()).header("Origin", "http://localhost:5173")
                .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":\"Cors edited\",\"roles\":[\"TESTER\"],\"enabled\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Cors edited"));
    }

    @Test
    void stateChangingRequestsNeedACsrfToken() throws Exception {
        MockHttpSession reviewer = login("rita.reviewer");
        mvc.perform(post("/api/findings/" + findingId + "/classification").session(reviewer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"severity\":\"LOW\",\"expectedVersion\":0}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void severityAndPriorityChangeIndependentlyAndPersist() throws Exception {
        MockHttpSession reviewer = login("rita.reviewer");
        var f0 = findings.find(findingId).orElseThrow();
        mvc.perform(post("/api/findings/" + findingId + "/classification").session(reviewer).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"severity\":\"HIGH\",\"reason\":\"Blocks checkout for keyboard users\",\"reviewer\":\"spoofed\",\"expectedVersion\":" + f0.version() + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.finding.severity").value("HIGH"))
                .andExpect(jsonPath("$.finding.priority").value("P2"));
        var f1 = findings.find(findingId).orElseThrow();
        assertThat(f1.severityOverridden()).isTrue();
        assertThat(f1.suggestedSeverity()).isEqualTo("MEDIUM");
        mvc.perform(post("/api/findings/" + findingId + "/classification").session(reviewer).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"priority\":\"P0\",\"expectedVersion\":" + f1.version() + "}"))
                .andExpect(status().isOk());
        // Fresh read ("reload"): both human values persisted, suggestions untouched.
        mvc.perform(get("/api/findings/" + publicId).session(reviewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.finding.severity").value("HIGH")).andExpect(jsonPath("$.finding.priority").value("P0"))
                .andExpect(jsonPath("$.finding.suggestedSeverity").value("MEDIUM"))
                .andExpect(jsonPath("$.finding.suggestedPriority").value("P2"));
        var events = findings.reviewEvents(findingId);
        assertThat(events).extracting(FindingStore.ReviewEvent::field).containsExactly("severity", "priority");
        assertThat(events).allSatisfy(e -> assertThat(e.reviewer()).isEqualTo("rita.reviewer"));
        assertThat(events.get(0).oldValue()).isEqualTo("MEDIUM");
        assertThat(events.get(0).comment()).isEqualTo("Blocks checkout for keyboard users");
        // Stale version and invalid values are rejected.
        mvc.perform(post("/api/findings/" + findingId + "/classification").session(reviewer).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"priority\":\"P3\",\"expectedVersion\":" + f1.version() + "}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/findings/" + findingId + "/classification").session(reviewer).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"severity\":\"URGENT\",\"expectedVersion\":99}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void findingsCanBeLookedUpByStableId() throws Exception {
        MockHttpSession tester = login("tess.tester");
        String digits = publicId.replaceAll("\\D", "");
        mvc.perform(get("/api/findings/lookup").param("id", "uxf-" + Long.parseLong(digits)).session(tester))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publicId").value(publicId));
        mvc.perform(get("/api/findings/lookup").param("id", "not-an-id").session(tester)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/findings/lookup").param("id", "UXF-999999").session(tester)).andExpect(status().isNotFound());
        mvc.perform(get("/api/findings").param("q", publicId).session(tester)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].finding.publicId").value(publicId));
    }

    @Test
    void logoutInvalidatesTheSession() throws Exception {
        MockHttpSession tester = login("tess.tester");
        mvc.perform(get("/api/auth/me").session(tester)).andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout").session(tester).with(csrf())).andExpect(status().isNoContent());
        assertThat(tester.isInvalid()).isTrue();
        mvc.perform(get("/api/overview").session(new MockHttpSession())).andExpect(status().isUnauthorized());
    }
}
