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

    /**
     * Whether a host (and port) is on the trusted local-demo list. An entry {@code host:port} matches only that port;
     * a bare {@code host} matches any port (use bare names only where every port on that host is a test target).
     */
    public boolean allowsLocal(String host, int port, String scheme) {
        if (host == null) {
            return false;
        }
        int effectivePort = port != -1 ? port : "https".equalsIgnoreCase(scheme) ? 443 : 80;
        for (String entry : allowedHosts) {
            String e = entry.trim().toLowerCase(java.util.Locale.ROOT);
            int colon = e.lastIndexOf(':');
            if (colon > 0 && !e.startsWith("[") && e.indexOf(':') == colon) {
                String entryHost = e.substring(0, colon);
                String entryPort = e.substring(colon + 1);
                if (entryHost.equalsIgnoreCase(host) && entryPort.equals(String.valueOf(effectivePort))) {
                    return true;
                }
            } else if (e.equalsIgnoreCase(host)) {
                return true;
            }
        }
        return false;
    }

    public record DefaultTarget(String appName, String versionLabel, String baseUrl) {
    }
}
