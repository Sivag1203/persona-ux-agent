package com.uxagent.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * Limits password guessing: after 5 failed logins for the same username from the same client address, further attempts
 * are refused for 15 minutes. In-memory (single backend instance); a shared store would be needed for scale-out.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(15);

    private record Entry(int failures, Instant lockedUntil, Instant lastFailure) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public boolean isLocked(String username, String client) {
        Entry e = entries.get(key(username, client));
        return e != null && e.lockedUntil() != null && Instant.now().isBefore(e.lockedUntil());
    }

    public void failure(String username, String client) {
        entries.compute(key(username, client), (k, e) -> {
            int n = (e == null || (e.lastFailure() != null && e.lastFailure().isBefore(Instant.now().minus(LOCK)))) ? 1 : e.failures() + 1;
            return new Entry(n, n >= MAX_FAILURES ? Instant.now().plus(LOCK) : null, Instant.now());
        });
        if (entries.size() > 10_000) {
            entries.entrySet().removeIf(x -> x.getValue().lastFailure().isBefore(Instant.now().minus(LOCK)));
        }
    }

    public void success(String username, String client) {
        entries.remove(key(username, client));
    }

    private static String key(String username, String client) {
        return (username == null ? "" : username.trim().toLowerCase()) + "|" + client;
    }
}
