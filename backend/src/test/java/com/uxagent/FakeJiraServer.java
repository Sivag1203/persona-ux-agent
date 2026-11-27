package com.uxagent;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Deterministic Jira Cloud test double: /myself, /project/{key}, /search/jql (labels), POST /issue, GET /issue/{key}.
 * Knobs simulate slow creates (response after the issue was stored), search-index lag, outages, auth and permission errors.
 */
public final class FakeJiraServer implements AutoCloseable {

    public record StoredIssue(String id, String key, List<String> labels, Map<String, Object> fields, long createdAt) {
    }

    private final HttpServer server;
    public final Map<String, StoredIssue> issues = new ConcurrentHashMap<>();
    public final AtomicInteger creates = new AtomicInteger();
    private final AtomicInteger seq = new AtomicInteger(100);
    public volatile long createDelayMs;
    public volatile long searchLagMs;
    public volatile int failAllWith;
    public volatile String expectedAuth = "Basic " + Base64.getEncoder().encodeToString("qa@example.test:test-token".getBytes(StandardCharsets.UTF_8));

    public FakeJiraServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
        server.createContext("/", this::handle);
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void reset() {
        issues.clear();
        creates.set(0);
        createDelayMs = 0;
        searchLagMs = 0;
        failAllWith = 0;
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        if (!expectedAuth.equals(ex.getRequestHeaders().getFirst("Authorization"))) {
            send(ex, 401, "{\"errorMessages\":[\"Unauthorized\"]}");
            return;
        }
        if (failAllWith > 0) {
            send(ex, failAllWith, "{\"errorMessages\":[\"Simulated failure\"]}");
            return;
        }
        if (path.equals("/rest/api/3/myself")) {
            send(ex, 200, "{\"displayName\":\"QA Bot\"}");
        } else if (path.startsWith("/rest/api/3/project/")) {
            send(ex, path.endsWith("/UX") ? 200 : 404, "{\"key\":\"UX\"}");
        } else if (path.equals("/rest/api/3/search/jql")) {
            String query = URLDecoder.decode(String.valueOf(ex.getRequestURI().getRawQuery()), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("labels = \"([^\"]+)\"").matcher(query);
            String label = m.find() ? m.group(1) : "";
            long now = System.currentTimeMillis();
            List<String> hits = new ArrayList<>();
            issues.values().stream().filter(i -> i.labels().contains(label) && now - i.createdAt() >= searchLagMs)
                    .forEach(i -> hits.add("{\"id\":\"" + i.id() + "\",\"key\":\"" + i.key() + "\"}"));
            send(ex, 200, "{\"issues\":[" + String.join(",", hits) + "]}");
        } else if (path.equals("/rest/api/3/issue") && method.equals("POST")) {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            creates.incrementAndGet();
            int n = seq.incrementAndGet();
            String key = "UX-" + n;
            List<String> labels = new ArrayList<>();
            Matcher lm = Pattern.compile("\"labels\":\\[([^\\]]*)]").matcher(body);
            if (lm.find()) {
                for (String l : lm.group(1).split(",")) {
                    labels.add(l.replace("\"", "").trim());
                }
            }
            issues.put(key, new StoredIssue(String.valueOf(n), key, labels, Map.of("raw", body), System.currentTimeMillis()));
            if (createDelayMs > 0) {
                try {
                    Thread.sleep(createDelayMs); // the issue exists, but the caller times out first
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            send(ex, 201, "{\"id\":\"" + n + "\",\"key\":\"" + key + "\"}");
        } else if (path.startsWith("/rest/api/3/issue/") && method.equals("GET")) {
            String key = path.substring("/rest/api/3/issue/".length());
            StoredIssue i = issues.get(key);
            send(ex, i == null ? 404 : 200, i == null ? "{\"errorMessages\":[\"Issue does not exist\"]}" : "{\"id\":\"" + i.id() + "\",\"key\":\"" + key + "\"}");
        } else {
            send(ex, 404, "{}");
        }
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        try {
            ex.sendResponseHeaders(status, b.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(b);
            }
        } catch (IOException ignored) {
            // client already gave up (timeout simulation)
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
