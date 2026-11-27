package com.uxagent.target;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.uxagent.config.AgentProperties;

/**
 * Decides which website addresses a tester may test. This is the SSRF boundary:
 * <ul>
 * <li>only http/https, no credentials in the URL;</li>
 * <li>HTTPS is required for non-local sites unless {@code target.allow-http=true};</li>
 * <li>every address the host resolves to must be public — loopback, private, link-local (incl. cloud metadata
 * 169.254.169.254), CGNAT, multicast, unique-local IPv6 and other reserved ranges are refused;</li>
 * <li>hosts on the explicit local-demo list ({@code agent.allowed-hosts}) are the only exception.</li>
 * </ul>
 * The same host check is applied by the browser to every sub-resource request of external targets.
 */
@Component
public class TargetPolicy {

    public record Decision(boolean allowed, String reason, String origin, boolean local) {
        static Decision deny(String reason) {
            return new Decision(false, reason, null, false);
        }
    }

    private static final List<String> BLOCKED_SUFFIXES = List.of(".localhost", ".local", ".internal", ".lan", ".home.arpa", ".intranet", ".corp");
    private static final Map<String, Boolean> BLOCKED_NAMES = Map.of("localhost", true, "metadata", true, "metadata.google.internal", true,
            "host.docker.internal", true, "gateway.docker.internal", true, "kubernetes.default", true);

    private record Cached(boolean ok, Instant at) {
    }

    private final AgentProperties props;
    private final boolean allowHttp;
    private final Map<String, Cached> hostCache = new ConcurrentHashMap<>();

    public TargetPolicy(AgentProperties props, @Value("${target.allow-http:false}") boolean allowHttp) {
        this.props = props;
        this.allowHttp = allowHttp;
    }

    public Decision check(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return Decision.deny("Enter a website address.");
        }
        URI u;
        try {
            u = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException e) {
            return Decision.deny("That is not a valid web address.");
        }
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return Decision.deny("Only http:// and https:// addresses can be tested (got '" + (scheme.isEmpty() ? "none" : scheme) + "').");
        }
        if (u.getRawUserInfo() != null) {
            return Decision.deny("Addresses with embedded user names or passwords are not allowed.");
        }
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT).replaceAll("\\.$", "");
        if (host.isEmpty()) {
            return Decision.deny("The address has no host name.");
        }
        int port = u.getPort();
        String origin = scheme + "://" + (host.contains(":") ? "[" + host + "]" : host) + (port == -1 ? "" : ":" + port);
        if (props.allowsLocal(host, port, scheme)) {
            return new Decision(true, "Local demo target (explicitly allowed).", origin, true);
        }
        if (scheme.equals("http") && !allowHttp) {
            return Decision.deny("Use an https:// address. Plain http is only allowed when an administrator enables it.");
        }
        String nameProblem = blockedName(host);
        if (nameProblem != null) {
            return Decision.deny(nameProblem);
        }
        String ipProblem = resolvesToPublic(host);
        if (ipProblem != null) {
            return Decision.deny(ipProblem);
        }
        return new Decision(true, "Public website.", origin, false);
    }

    /** Fast check used by the browser for sub-resources of external targets (cached for 5 minutes). */
    public boolean isPublicHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT).replaceAll("\\.$", "");
        Cached c = hostCache.get(h);
        if (c != null && c.at().isAfter(Instant.now().minusSeconds(300))) {
            return c.ok();
        }
        boolean ok = blockedName(h) == null && resolvesToPublic(h) == null;
        if (hostCache.size() > 5000) {
            hostCache.clear();
        }
        hostCache.put(h, new Cached(ok, Instant.now()));
        return ok;
    }

    static String blockedName(String host) {
        if (BLOCKED_NAMES.containsKey(host) || BLOCKED_SUFFIXES.stream().anyMatch(host::endsWith)) {
            return "Internal or local host names cannot be tested.";
        }
        if (!host.contains(".") && !host.contains(":")) {
            return "Use a full public host name (for example www.example.com).";
        }
        return null;
    }

    static String resolvesToPublic(String host) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            return "The host name could not be found.";
        } catch (SecurityException e) {
            return "The host name could not be resolved.";
        }
        if (addresses.length == 0) {
            return "The host name could not be found.";
        }
        for (InetAddress a : addresses) {
            if (!isPublic(a)) {
                return "This address points to a private, local or reserved network (" + a.getHostAddress()
                        + "), which cannot be tested for security reasons.";
            }
        }
        return null;
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int o0 = b[0] & 0xff;
            int o1 = b[1] & 0xff;
            if (o0 == 0 || o0 >= 224) return false;                     // "this network", multicast, reserved, broadcast
            if (o0 == 100 && o1 >= 64 && o1 <= 127) return false;       // CGNAT 100.64.0.0/10
            if (o0 == 192 && o1 == 0 && (b[2] & 0xff) == 0) return false; // 192.0.0.0/24 IETF protocol assignments
            if (o0 == 192 && o1 == 0 && (b[2] & 0xff) == 2) return false; // TEST-NET-1
            if (o0 == 198 && (o1 == 18 || o1 == 19)) return false;      // benchmarking 198.18.0.0/15
            if (o0 == 198 && o1 == 51 && (b[2] & 0xff) == 100) return false; // TEST-NET-2
            if (o0 == 203 && o1 == 0 && (b[2] & 0xff) == 113) return false;  // TEST-NET-3
            return true;
        }
        if (a instanceof Inet6Address) {
            if ((b[0] & 0xfe) == 0xfc) return false;                     // unique local fc00::/7
            if ((b[0] & 0xff) == 0x20 && (b[1] & 0xff) == 0x01 && (b[2] & 0xff) == 0x0d && (b[3] & 0xff) == 0xb8) return false; // doc 2001:db8::/32
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                mapped &= b[i] == 0;
            }
            if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {   // IPv4-mapped ::ffff:a.b.c.d
                try {
                    return isPublic(InetAddress.getByAddress(new byte[] { b[12], b[13], b[14], b[15] }));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }
}
