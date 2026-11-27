package com.uxagent.system;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.uxagent.artifacts.ArtifactStore;
import com.uxagent.config.AiProperties;
import com.uxagent.target.TargetService;

/** Aggregated readiness of every dependency, shown on the dashboard. Never exposes secret values. */
@Service
public class SystemStatusService {

    public record Check(String name, String status, String detail) {
    }

    private final JdbcClient jdbc;
    private final ArtifactStore artifacts;
    private final TargetService targets;
    private final AiProperties ai;
    private final Environment env;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public SystemStatusService(JdbcClient jdbc, ArtifactStore artifacts, TargetService targets, AiProperties ai, Environment env) {
        this.jdbc = jdbc;
        this.artifacts = artifacts;
        this.targets = targets;
        this.ai = ai;
        this.env = env;
    }

    public Map<String, Object> status() {
        List<Check> checks = new ArrayList<>();
        try {
            jdbc.sql("select 1").query(Integer.class).single();
            checks.add(new Check("database", "UP", "PostgreSQL reachable"));
        } catch (RuntimeException e) {
            checks.add(new Check("database", "DOWN", e.getClass().getSimpleName()));
        }
        checks.add(artifacts.writable() ? new Check("artifactStorage", "UP", artifacts.root().toString())
                : new Check("artifactStorage", "DOWN", "Not writable: " + artifacts.root()));
        checks.add(browserCheck());
        try {
            for (var t : targets.list()) {
                checks.add(reach("target: " + t.appName() + " " + t.versionLabel(), t.baseUrl()));
            }
        } catch (RuntimeException e) {
            checks.add(new Check("targets", "DOWN", e.getMessage()));
        }
        boolean keyConfigured = !env.getProperty("spring.ai.google.genai.api-key", "").isBlank();
        boolean providerEnabled = !"none".equalsIgnoreCase(env.getProperty("spring.ai.model.chat", "google-genai"));
        Map<String, Object> aiInfo = new LinkedHashMap<>();
        aiInfo.put("defaultMode", ai.mode());
        aiInfo.put("configured", keyConfigured && providerEnabled);
        aiInfo.put("actionModel", ai.actionModel());
        aiInfo.put("explainModel", ai.explainModel());
        aiInfo.put("callsPerRun", ai.callsPerRun());
        aiInfo.put("callsPerDay", ai.callsPerDay());
        int usedToday = callsToday();
        aiInfo.put("callsToday", usedToday);
        aiInfo.put("remainingToday", Math.max(0, ai.callsPerDay() - usedToday));
        aiInfo.put("lastError", lastAiError());
        checks.add(keyConfigured && providerEnabled ? new Check("ai", "UP", "Gemini API key configured (value hidden)")
                : new Check("ai", "DISABLED", "No GEMINI_API_KEY; AI-guided runs fall back to the scripted policy and say so"));
        String overall = checks.stream().anyMatch(c -> c.status().equals("DOWN")) ? "DEGRADED" : "UP";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", overall);
        out.put("checks", checks);
        out.put("ai", aiInfo);
        return out;
    }

    /** Model calls counted against today's quota (Gemini quotas reset at midnight Pacific time). */
    public int callsToday() {
        try {
            // Gemini quotas reset at midnight Pacific time.
            LocalDate today = LocalDate.now(ZoneId.of("America/Los_Angeles"));
            return jdbc.sql("""
                    select count(*) from llm_call
                    where (created_at at time zone 'America/Los_Angeles')::date = :d and status <> 'BUDGET_DENIED'""")
                    .param("d", today).query(Integer.class).single();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private String lastAiError() {
        try {
            return jdbc.sql("select status || ': ' || coalesce(error, '') from llm_call where status not in ('OK') order by id desc limit 1")
                    .query(String.class).optional().orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Check reach(String name, String url) {
        try {
            HttpResponse<Void> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            return r.statusCode() < 400 ? new Check(name, "UP", url) : new Check(name, "DOWN", "HTTP " + r.statusCode() + " " + url);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new Check(name, "DOWN", "Unreachable: " + url);
        }
    }

    private Check browserCheck() {
        String custom = System.getenv("PLAYWRIGHT_BROWSERS_PATH");
        Path dir;
        if (custom != null && !custom.isBlank() && !custom.equals("0")) {
            dir = Path.of(custom);
        } else if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
            dir = Path.of(System.getenv().getOrDefault("LOCALAPPDATA", System.getProperty("user.home")), "ms-playwright");
        } else {
            dir = Path.of(System.getProperty("user.home"), ".cache", "ms-playwright");
        }
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                List<String> chromium = s.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("chromium")).toList();
                if (!chromium.isEmpty()) {
                    return new Check("browser", "UP", "Chromium installed (" + String.join(", ", chromium) + ")");
                }
            } catch (Exception ignored) {
                // fall through
            }
        }
        return new Check("browser", "PENDING", "Chromium not found in " + dir + "; Playwright downloads it on the first run");
    }
}
