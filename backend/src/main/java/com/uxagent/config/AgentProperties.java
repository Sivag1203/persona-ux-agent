package com.uxagent.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Browser-agent limits and target restrictions. Bound from {@code agent.*}. */
@ConfigurationProperties("agent")
public record AgentProperties(
        List<String> allowedHosts,
        int concurrency,
        Duration runTimeout,
        Duration actionTimeout,
        Duration navigationTimeout,
        Path artifactsDir,
        boolean headless,
        List<DefaultTarget> defaultTargets) {

    public AgentProperties {
        allowedHosts = allowedHosts == null ? List.of("localhost", "127.0.0.1") : List.copyOf(allowedHosts);
        concurrency = concurrency <= 0 ? 2 : concurrency;
        runTimeout = runTimeout == null ? Duration.ofMinutes(5) : runTimeout;
        actionTimeout = actionTimeout == null ? Duration.ofSeconds(5) : actionTimeout;
        navigationTimeout = navigationTimeout == null ? Duration.ofSeconds(15) : navigationTimeout;
        artifactsDir = artifactsDir == null ? Path.of("./data/artifacts") : artifactsDir;
        defaultTargets = defaultTargets == null ? List.of() : List.copyOf(defaultTargets);
    }

    public record DefaultTarget(String appName, String versionLabel, String baseUrl) {
    }
}
