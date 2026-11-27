package com.uxagent.integration.jira;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.uxagent.common.Json;

import tools.jackson.databind.JsonNode;

/**
 * Minimal Jira REST client (Cloud v3 / Data Center v2). Credentials stay server-side and are never logged.
 * Create calls that fail after the request may have reached Jira are reported as AMBIGUOUS, never as a definite failure,
 * so callers reconcile instead of retrying blindly.
 */
@Component
public class JiraClient {

    public enum FailureKind { AUTH, PERMISSION, NOT_FOUND, VALIDATION, UNAVAILABLE, AMBIGUOUS, NOT_CONFIGURED }

    public static final class JiraException extends RuntimeException {
        private final FailureKind kind;

        public JiraException(FailureKind kind, String message) {
            super(message);
            this.kind = kind;
        }

        public FailureKind kind() {
            return kind;
        }
    }

    public record Issue(String id, String key, String url) {
    }

    private final JiraProperties props;
    private final Json json;
    private final HttpClient http;

    public JiraClient(JiraProperties props, Json json) {
        this.props = props;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public boolean configured() {
        return props.configured();
    }

    /** Verifies credentials and project access. */
    public String testConnection() {
        JsonNode me = send("GET", "/myself", null, false);
        send("GET", "/project/" + enc(props.projectKey()), null, false);
        String name = me.path("displayName").asString("");
        return "Connected" + (name.isEmpty() ? "" : " as " + name) + "; project " + props.projectKey() + " is accessible.";
    }

    /** Finds issues carrying the marker label in the configured project. */
    public List<Issue> searchByLabel(String label) {
        String jql = "project = \"" + props.projectKey().replace("\"", "") + "\" AND labels = \"" + label.replace("\"", "") + "\"";
        String path = ("3".equals(props.apiVersion()) ? "/search/jql" : "/search") + "?jql=" + enc(jql) + "&fields=key&maxResults=5";
        JsonNode r = send("GET", path, null, false);
        List<Issue> out = new ArrayList<>();
        for (JsonNode i : r.path("issues")) {
            String key = i.path("key").asString(null);
            if (key != null) {
                out.add(new Issue(i.path("id").asString(""), key, browseUrl(key)));
            }
        }
        return out;
    }

    public Optional<Issue> get(String key) {
        try {
            JsonNode r = send("GET", "/issue/" + enc(key) + "?fields=status", null, false);
            return Optional.of(new Issue(r.path("id").asString(""), r.path("key").asString(key), browseUrl(key)));
        } catch (JiraException e) {
            if (e.kind() == FailureKind.NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    public Issue create(Map<String, Object> fields) {
        JsonNode r = send("POST", "/issue", json.write(Map.of("fields", fields)), true);
        String key = r.path("key").asString(null);
        if (key == null) {
            throw new JiraException(FailureKind.AMBIGUOUS, "Jira accepted the request but returned no issue key");
        }
        return new Issue(r.path("id").asString(""), key, browseUrl(key));
    }

    public String browseUrl(String key) {
        return props.baseUrl() + "/browse/" + key;
    }

    private JsonNode send(String method, String path, String body, boolean isCreate) {
        if (!props.configured()) {
            throw new JiraException(FailureKind.NOT_CONFIGURED, "Jira is not configured");
        }
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(props.baseUrl() + "/rest/api/" + props.apiVersion() + path))
                .timeout(props.timeout()).header("Accept", "application/json").header("Authorization", authorization());
        if (body != null) {
            b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> res;
        try {
            res = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new JiraException(isCreate ? FailureKind.AMBIGUOUS : FailureKind.UNAVAILABLE,
                    isCreate ? "Jira did not answer in time; the issue may or may not have been created" : "Jira did not answer in time");
        } catch (IOException e) {
            throw new JiraException(isCreate ? FailureKind.AMBIGUOUS : FailureKind.UNAVAILABLE,
                    isCreate ? "Connection to Jira failed during the request; the issue may or may not have been created" : "Jira is unreachable");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new JiraException(isCreate ? FailureKind.AMBIGUOUS : FailureKind.UNAVAILABLE, "Interrupted");
        }
        int s = res.statusCode();
        if (s >= 200 && s < 300) {
            return res.body() == null || res.body().isBlank() ? json.tree("{}") : json.tree(res.body());
        }
        String detail = errorMessage(res.body());
        if (s == 401) {
            throw new JiraException(FailureKind.AUTH, "Jira rejected the credentials (check JIRA_EMAIL / JIRA_API_TOKEN)");
        }
        if (s == 403) {
            throw new JiraException(FailureKind.PERMISSION, "The Jira account lacks permission for project " + props.projectKey());
        }
        if (s == 404) {
            throw new JiraException(FailureKind.NOT_FOUND, "Not found in Jira" + (detail.isEmpty() ? "" : ": " + detail));
        }
        if (s == 400) {
            throw new JiraException(FailureKind.VALIDATION, "Jira rejected the issue" + (detail.isEmpty() ? "" : ": " + detail));
        }
        if (s >= 500 && isCreate) {
            throw new JiraException(FailureKind.AMBIGUOUS, "Jira returned HTTP " + s + "; the issue may or may not have been created");
        }
        throw new JiraException(FailureKind.UNAVAILABLE, "Jira returned HTTP " + s);
    }

    private String authorization() {
        if ("basic".equals(props.auth())) {
            return "Basic " + Base64.getEncoder().encodeToString((props.email() + ":" + props.apiToken()).getBytes(StandardCharsets.UTF_8));
        }
        return "Bearer " + props.apiToken();
    }

    private String errorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode n = json.tree(body);
            List<String> parts = new ArrayList<>();
            n.path("errorMessages").forEach(m -> parts.add(m.asString("")));
            n.path("errors").properties().forEach(e -> parts.add(e.getKey() + ": " + e.getValue().asString("")));
            String s = String.join("; ", parts);
            return s.length() > 300 ? s.substring(0, 300) : s;
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
