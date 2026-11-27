package com.uxagent.ai;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import com.uxagent.agent.AiUsage;
import com.uxagent.catalog.CatalogService;
import com.uxagent.common.Json;
import com.uxagent.config.AiProperties;
import com.uxagent.system.SystemStatusService;

/**
 * Every model call goes through here: availability, per-run and per-day budgets, a client-side requests-per-minute
 * limit, a hard timeout, a pause after auth/quota/model errors, JSON parsing, schema/business validation and at most
 * one repair call. Each attempt is written to llm_call for audit. Callers get either a validated value or a reason.
 */
@Component
public class ModelGateway {

    private static final Logger log = LoggerFactory.getLogger(ModelGateway.class);

    /** {@code maxWaitSeconds}: how long to wait for a rate-limit slot (0 = skip immediately if none is free). */
    public record CallSpec(String purpose, UUID evaluationId, UUID runId, Integer stepSeq, String model, String system,
            String user, AiUsage usage, int perScopeLimit, int maxWaitSeconds) {
    }

    public record Result<T>(T value, String failure, String model) {
        public boolean ok() {
            return value != null;
        }

        static <T> Result<T> fail(String reason) {
            return new Result<>(null, reason, null);
        }
    }

    private final ModelClient client;
    private final AiProperties props;
    private final JdbcClient jdbc;
    private final Json json;
    private final ThreadPoolTaskExecutor aiExecutor;
    private final SystemStatusService status;
    private final Deque<Instant> window = new ArrayDeque<>();
    private volatile Instant pausedUntil = Instant.EPOCH;
    private volatile String pauseReason;

    public ModelGateway(ModelClient client, AiProperties props, JdbcClient jdbc, Json json, ThreadPoolTaskExecutor aiExecutor,
            SystemStatusService status) {
        this.client = client;
        this.props = props;
        this.jdbc = jdbc;
        this.json = json;
        this.aiExecutor = aiExecutor;
        this.status = status;
    }

    public boolean available() {
        return client.available() && Instant.now().isAfter(pausedUntil);
    }

    public String unavailableReason() {
        if (!client.available()) {
            return "AI not configured (no GEMINI_API_KEY)";
        }
        if (!Instant.now().isAfter(pausedUntil)) {
            return "AI paused until " + pausedUntil + " after " + pauseReason;
        }
        return null;
    }

    public <T> Result<T> call(CallSpec spec, Class<T> type, Function<T, Optional<String>> validator) {
        String reason = unavailableReason();
        if (reason != null) {
            return Result.fail(reason);
        }
        if (spec.usage() != null && spec.usage().llmCalls() >= spec.perScopeLimit()) {
            log(spec, 0, 0, 0, "BUDGET_DENIED", "Per-run budget of " + spec.perScopeLimit() + " calls reached", null);
            return Result.fail("AI budget for this run used up (" + spec.perScopeLimit() + " calls)");
        }
        if (status.callsToday() >= props.callsPerDay()) {
            log(spec, 0, 0, 0, "BUDGET_DENIED", "Daily budget of " + props.callsPerDay() + " calls reached", null);
            return Result.fail("Daily AI budget used up (" + props.callsPerDay() + " calls)");
        }
        String user = spec.user();
        for (int attempt = 1; attempt <= 2; attempt++) {
            if (!acquireSlot(spec.maxWaitSeconds())) {
                log(spec, 0, 0, 0, "BUDGET_DENIED", "Local rate limit of " + props.requestsPerMinute() + " requests/minute", null);
                return Result.fail("Local rate limit reached (" + props.requestsPerMinute() + "/min)");
            }
            long start = System.currentTimeMillis();
            ModelClient.ModelReply reply;
            try {
                reply = invoke(new ModelClient.ModelRequest(spec.model(), spec.system(), user, props.temperature(), props.maxOutputTokens()));
            } catch (ModelClient.ModelException e) {
                int ms = (int) (System.currentTimeMillis() - start);
                String st = switch (e.kind()) {
                    case AUTH -> "AUTH_ERROR";
                    case RATE_LIMITED -> "RATE_LIMITED";
                    case MODEL_UNAVAILABLE -> "MODEL_UNAVAILABLE";
                    case TIMEOUT -> "TIMEOUT";
                    default -> "ERROR";
                };
                log(spec, 0, 0, ms, st, e.getMessage(), null);
                if (spec.usage() != null) {
                    spec.usage().call(0, 0);
                }
                if (e.kind() == ModelClient.FailureKind.AUTH || e.kind() == ModelClient.FailureKind.MODEL_UNAVAILABLE) {
                    pause(Duration.ofMinutes(10), st);
                } else if (e.kind() == ModelClient.FailureKind.RATE_LIMITED) {
                    pause(Duration.ofMinutes(2), st);
                }
                return Result.fail(st + ": " + e.getMessage());
            }
            int ms = (int) (System.currentTimeMillis() - start);
            if (spec.usage() != null) {
                spec.usage().call(reply.tokensIn(), reply.tokensOut());
            }
            String problem;
            T value = null;
            try {
                value = json.read(wrapBareArray(stripFences(reply.text()), type), type);
                problem = value == null ? "empty JSON" : validator.apply(value).orElse(null);
            } catch (RuntimeException e) {
                problem = "not valid JSON for the schema: " + firstLine(e.getMessage());
            }
            if (problem == null) {
                log(spec, reply.tokensIn(), reply.tokensOut(), ms, "OK", null, reply.text());
                return new Result<>(value, null, reply.model());
            }
            log(spec, reply.tokensIn(), reply.tokensOut(), ms, "INVALID", problem, reply.text());
            boolean canRepair = attempt == 1 && (spec.usage() == null || spec.usage().llmCalls() < spec.perScopeLimit());
            if (!canRepair) {
                return Result.fail("Model output rejected: " + problem);
            }
            user = spec.user() + "\n\nYOUR PREVIOUS REPLY WAS REJECTED: " + problem
                    + "\nReply again with ONLY a JSON object that follows the schema and the rules.";
        }
        return Result.fail("Model output rejected after repair");
    }

    private ModelClient.ModelReply invoke(ModelClient.ModelRequest req) {
        Future<ModelClient.ModelReply> f = aiExecutor.submit(() -> client.complete(req));
        try {
            return f.get(props.callTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new ModelClient.ModelException(ModelClient.FailureKind.TIMEOUT,
                    "No reply within " + props.callTimeout().toSeconds() + " s", e);
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof ModelClient.ModelException me) {
                throw me;
            }
            throw GeminiModelClient.classify(c == null ? e : c);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelClient.ModelException(ModelClient.FailureKind.ERROR, "Interrupted", e);
        }
    }

    private synchronized boolean acquireSlot(int maxWaitSeconds) {
        Instant deadline = Instant.now().plusSeconds(Math.max(0, maxWaitSeconds));
        while (true) {
            Instant cutoff = Instant.now().minusSeconds(60);
            while (!window.isEmpty() && window.peekFirst().isBefore(cutoff)) {
                window.removeFirst();
            }
            if (window.size() < props.requestsPerMinute()) {
                window.addLast(Instant.now());
                return true;
            }
            if (Instant.now().isAfter(deadline)) {
                return false;
            }
            try {
                wait(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private void pause(Duration d, String reason) {
        pausedUntil = Instant.now().plus(d);
        pauseReason = reason;
        log.warn("AI calls paused for {} after {}", d, reason);
    }

    private void log(CallSpec spec, int in, int out, int ms, String st, String error, String response) {
        try {
            jdbc.sql("""
                    insert into llm_call (evaluation_id, run_id, step_seq, purpose, model, prompt_version, prompt_hash,
                                          tokens_in, tokens_out, latency_ms, status, error, response_excerpt)
                    values (:e, :r, :s, :p, :m, :pv, :ph, :ti, :to, :ms, :st, :err, :resp)""")
                    .param("e", spec.evaluationId()).param("r", spec.runId()).param("s", spec.stepSeq())
                    .param("p", spec.purpose()).param("m", String.valueOf(spec.model())).param("pv", Prompts.VERSION)
                    .param("ph", CatalogService.sha256(spec.system() + "\n" + spec.user()).substring(0, 16))
                    .param("ti", in).param("to", out).param("ms", ms).param("st", st)
                    .param("err", error == null ? null : truncate(error, 500))
                    .param("resp", response == null ? null : truncate(response, 2000)).update();
        } catch (RuntimeException e) {
            log.warn("Could not record llm_call: {}", e.getMessage());
        }
    }

    /**
     * Models sometimes return the list itself instead of {"items": [...]}. When the schema is a record with exactly one
     * List component, wrap a bare array under that component's name. Content is unchanged and still fully validated.
     */
    static String wrapBareArray(String text, Class<?> type) {
        if (!text.startsWith("[") || !type.isRecord()) {
            return text;
        }
        var components = type.getRecordComponents();
        if (components.length == 1 && java.util.List.class.isAssignableFrom(components[0].getType())) {
            return "{\"" + components[0].getName() + "\": " + text + "}";
        }
        return text;
    }

    static String stripFences(String s) {
        String t = s.trim();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\s*", "");
            int end = t.lastIndexOf("```");
            if (end >= 0) {
                t = t.substring(0, end);
            }
        }
        return t.trim();
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        return truncate(nl > 0 ? s.substring(0, nl) : s, 200);
    }

    private static String truncate(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n);
    }
}
