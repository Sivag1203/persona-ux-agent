package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import com.uxagent.auth.UserService;

/**
 * Error responses through a real servlet container. MockMvc never performs the container's error forward, so it could
 * not show that every 400/404/409 used to reach the browser as an empty 403 (the /error forward was denied).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ErrorResponsesOverHttpTest {

    static final String PW = "Correct-Horse-Battery-9";

    @Autowired Environment env;
    @Autowired UserService users;

    final CookieManager cookies = new CookieManager();
    final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
    String base;

    @BeforeAll
    void signIn() throws Exception {
        base = "http://localhost:" + env.getProperty("local.server.port");
        users.create("http.reviewer", "Http", PW, List.of("TESTER", "REVIEWER"));
        send("GET", "/api/auth/csrf", null);
        HttpResponse<String> login = send("POST", "/api/auth/login", "{\"username\":\"http.reviewer\",\"password\":\"" + PW + "\"}");
        assertThat(login.statusCode()).isEqualTo(200);
        send("GET", "/api/auth/csrf", null);
    }

    HttpResponse<String> send(String method, String path, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
        String xsrf = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElse("");
        b.header("X-XSRF-TOKEN", xsrf);
        b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void notFoundKeepsItsStatusAndMessage() throws Exception {
        HttpResponse<String> r = send("GET", "/api/findings/999999", null);
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.body()).contains("not found");
    }

    @Test
    void validationErrorsReachTheUser() throws Exception {
        HttpResponse<String> r = send("POST", "/api/personas", "{\"name\":\"\"}");
        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(r.body()).contains("Please fix");
    }

    @Test
    void conflictsExplainThemselves() throws Exception {
        HttpResponse<String> r = send("POST", "/api/findings/999999/jira", "{\"action\":\"EXPORT\"}");
        assertThat(r.statusCode()).isIn(404, 409);
        assertThat(r.body()).isNotBlank();
    }

    @Test
    void permissionProblemsAreStillForbidden() throws Exception {
        assertThat(send("GET", "/api/admin/users", null).statusCode()).isEqualTo(403);
    }
}
