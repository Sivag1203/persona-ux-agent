package com.uxagent.target;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.uxagent.browser.OriginGuard;
import com.uxagent.common.ApiErrors;
import com.uxagent.common.Json;
import com.uxagent.config.AgentProperties;

/** Registered versions of the application under test, restricted to configured hosts (SSRF / scope control). */
@Service
public class TargetService {

    private static final Logger log = LoggerFactory.getLogger(TargetService.class);

    public record TargetVersion(long id, String appName, String versionLabel, String baseUrl, List<String> allowedOrigins,
            boolean syntheticContent, String kind, OffsetDateTime createdAt) {

        public boolean external() {
            return "EXTERNAL".equals(kind);
        }
    }

    /** Registered target for a tester-entered website (one per origin), created on first use. */
    public TargetVersion findOrCreateExternal(String origin, String createdBy) {
        String base = origin.endsWith("/") ? origin : origin + "/";
        return findByBaseUrl(base).orElseGet(() -> {
            String host = java.net.URI.create(base).getHost();
            long id = jdbc.sql("""
                    insert into target_version (app_name, version_label, base_url, allowed_origins, synthetic_content, kind, created_by)
                    values (:a, 'Website', :u, cast(:o as jsonb), false, 'EXTERNAL', :c) returning id""")
                    .param("a", host).param("u", base).param("o", json.write(List.of(OriginGuard.originOf(base)))).param("c", createdBy)
                    .query(Long.class).single();
            return find(id).orElseThrow();
        });
    }

    private final JdbcClient jdbc;
    private final Json json;
    private final AgentProperties props;

    public TargetService(JdbcClient jdbc, Json json, AgentProperties props) {
        this.jdbc = jdbc;
        this.json = json;
        this.props = props;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(10)
    public void registerDefaults() {
        for (var t : props.defaultTargets()) {
            try {
                if (findByBaseUrl(t.baseUrl()).isEmpty()) {
                    create(t.appName(), t.versionLabel(), t.baseUrl(), true);
                    log.info("Registered default target {} {} at {}", t.appName(), t.versionLabel(), t.baseUrl());
                }
            } catch (RuntimeException e) {
                log.warn("Could not register default target {}: {}", t.baseUrl(), e.getMessage());
            }
        }
    }

    public TargetVersion create(String appName, String versionLabel, String baseUrl, boolean syntheticContent) {
        String normalized = validateBaseUrl(baseUrl);
        List<String> origins = List.of(OriginGuard.originOf(normalized));
        long id = jdbc.sql("""
                insert into target_version (app_name, version_label, base_url, allowed_origins, synthetic_content)
                values (:a, :v, :u, cast(:o as jsonb), :s) returning id""")
                .param("a", appName).param("v", versionLabel).param("u", normalized).param("o", json.write(origins))
                .param("s", syntheticContent).query(Long.class).single();
        return find(id).orElseThrow();
    }

    public List<TargetVersion> list() {
        return jdbc.sql("select * from target_version order by id").query(this::map).list();
    }

    public Optional<TargetVersion> find(long id) {
        return jdbc.sql("select * from target_version where id = :id").param("id", id).query(this::map).optional();
    }

    public TargetVersion get(long id) {
        return find(id).orElseThrow(() -> ApiErrors.notFound("Target " + id));
    }

    public Optional<TargetVersion> findByBaseUrl(String baseUrl) {
        return jdbc.sql("select * from target_version where base_url = :u").param("u", baseUrl).query(this::map).optional();
    }

    /** Only http(s) URLs on configured hosts are accepted; the base URL must end with '/'. */
    String validateBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw ApiErrors.badRequest("baseUrl is required");
        }
        URI u;
        try {
            u = URI.create(baseUrl.trim());
        } catch (IllegalArgumentException e) {
            throw ApiErrors.badRequest("baseUrl is not a valid URL");
        }
        if (u.getScheme() == null || !(u.getScheme().equals("http") || u.getScheme().equals("https")) || u.getHost() == null) {
            throw ApiErrors.badRequest("baseUrl must be an absolute http(s) URL");
        }
        String host = u.getHost().toLowerCase(Locale.ROOT);
        if (!props.allowsLocal(host, u.getPort(), u.getScheme())) {
            throw ApiErrors.badRequest("Host '" + host + (u.getPort() == -1 ? "" : ":" + u.getPort()) + "' is not in agent.allowed-hosts " + props.allowedHosts());
        }
        String s = u.toString();
        return s.endsWith("/") ? s : s + "/";
    }

    private TargetVersion map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new TargetVersion(rs.getLong("id"), rs.getString("app_name"), rs.getString("version_label"),
                rs.getString("base_url"), json.stringList(rs.getString("allowed_origins")), rs.getBoolean("synthetic_content"),
                rs.getString("kind"), rs.getObject("created_at", OffsetDateTime.class));
    }
}
