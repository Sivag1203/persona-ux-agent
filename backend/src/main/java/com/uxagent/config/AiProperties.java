package com.uxagent.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Model usage limits. Bound from {@code ai.*}. Budgets exist to stay inside the Gemini free-tier quota. */
@ConfigurationProperties("ai")
public record AiProperties(
        String mode,
        String actionModel,
        String explainModel,
        int callsPerRun,
        int callsPerDay,
        int explainCallsPerEvaluation,
        int requestsPerMinute,
        Duration callTimeout,
        double temperature,
        int maxOutputTokens) {

    public static final String MODE_AI_GUIDED = "ai-guided";
    public static final String MODE_SCRIPTED = "scripted";

    public AiProperties {
        mode = mode == null || mode.isBlank() ? MODE_SCRIPTED : mode.trim().toLowerCase();
        callsPerRun = callsPerRun <= 0 ? 8 : callsPerRun;
        callsPerDay = callsPerDay <= 0 ? 150 : callsPerDay;
        explainCallsPerEvaluation = explainCallsPerEvaluation < 0 ? 0 : explainCallsPerEvaluation;
        requestsPerMinute = requestsPerMinute <= 0 ? 12 : requestsPerMinute;
        callTimeout = callTimeout == null ? Duration.ofSeconds(20) : callTimeout;
        maxOutputTokens = maxOutputTokens <= 0 ? 1024 : maxOutputTokens;
    }
}
