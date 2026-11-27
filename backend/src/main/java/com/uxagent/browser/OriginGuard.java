package com.uxagent.browser;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides whether the browser may load a URL. Only the target's own origins (scheme + host + port) and inert
 * schemes (data:, blob:, about:) are allowed. Everything else is aborted and recorded.
 */
public final class OriginGuard {

    private final Set<String> allowedOrigins;

    public OriginGuard(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins.stream().map(OriginGuard::normalize).collect(Collectors.toUnmodifiableSet());
    }

    public boolean allows(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("data:") || lower.startsWith("blob:") || lower.startsWith("about:")) {
            return true;
        }
        try {
            return allowedOrigins.contains(normalize(originOf(url)));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public Set<String> allowedOrigins() {
        return allowedOrigins;
    }

    public static String originOf(String url) {
        URI u = URI.create(url);
        if (u.getScheme() == null || u.getHost() == null) {
            throw new IllegalArgumentException("Not an absolute URL: " + url);
        }
        int port = u.getPort() != -1 ? u.getPort() : ("https".equalsIgnoreCase(u.getScheme()) ? 443 : 80);
        return u.getScheme() + "://" + u.getHost() + ":" + port;
    }

    private static String normalize(String origin) {
        return originOf(origin.endsWith("/") ? origin : origin + "/").toLowerCase(Locale.ROOT);
    }
}
