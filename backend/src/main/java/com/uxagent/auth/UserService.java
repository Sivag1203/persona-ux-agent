package com.uxagent.auth;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.uxagent.common.ApiErrors;
import com.uxagent.common.Json;

/**
 * Local dashboard accounts. Roles: TESTER (runs, personas, journeys), REVIEWER (review decisions, severity/priority,
 * Jira export), ADMIN (users, diagnostics, integration settings). The first administrator is created only from
 * INITIAL_ADMIN_USERNAME / INITIAL_ADMIN_PASSWORD when no user exists; there is no default password.
 */
@Service
public class UserService implements UserDetailsService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);
    public static final Set<String> ROLES = Set.of("TESTER", "REVIEWER", "ADMIN");
    static final int MIN_PASSWORD = 12;

    public record AppUser(long id, String username, String displayName, List<String> roles, boolean enabled,
            OffsetDateTime createdAt, OffsetDateTime lastLoginAt) {
    }

    private final JdbcClient jdbc;
    private final Json json;
    private final PasswordEncoder encoder;
    private final Environment env;

    public UserService(JdbcClient jdbc, Json json, PasswordEncoder encoder, Environment env) {
        this.jdbc = jdbc;
        this.json = json;
        this.encoder = encoder;
        this.env = env;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(5)
    public void bootstrapInitialAdmin() {
        if (count() > 0) {
            return;
        }
        String username = env.getProperty("INITIAL_ADMIN_USERNAME", "").trim().toLowerCase();
        String password = env.getProperty("INITIAL_ADMIN_PASSWORD", "");
        if (username.isEmpty() || password.isEmpty()) {
            log.warn("No dashboard users exist. Set INITIAL_ADMIN_USERNAME and INITIAL_ADMIN_PASSWORD (min {} characters) and restart"
                    + " to create the first administrator.", MIN_PASSWORD);
            return;
        }
        create(username, username, password, List.of("ADMIN", "REVIEWER", "TESTER"));
        log.info("Created initial administrator '{}'. Remove INITIAL_ADMIN_PASSWORD from the environment now.", username);
    }

    public int count() {
        return jdbc.sql("select count(*) from app_user").query(Integer.class).single();
    }

    public AppUser create(String username, String displayName, String password, List<String> roles) {
        String u = username == null ? "" : username.trim().toLowerCase();
        if (!u.matches("^[a-z0-9._-]{3,40}$")) {
            throw ApiErrors.badRequest("Username must be 3–40 characters: lowercase letters, digits, dot, dash or underscore");
        }
        validatePassword(password);
        List<String> r = validRoles(roles);
        if (find(u).isPresent()) {
            throw ApiErrors.conflict("Username already exists");
        }
        jdbc.sql("insert into app_user (username, display_name, password_hash, roles) values (:u, :d, :p, cast(:r as jsonb))")
                .param("u", u).param("d", displayName == null || displayName.isBlank() ? u : displayName.trim())
                .param("p", encoder.encode(password)).param("r", json.write(r)).update();
        return find(u).orElseThrow();
    }

    public AppUser update(long id, String displayName, List<String> roles, Boolean enabled, String newPassword, String actingUser) {
        AppUser existing = list().stream().filter(x -> x.id() == id).findFirst().orElseThrow(() -> ApiErrors.notFound("User"));
        List<String> r = roles == null ? existing.roles() : validRoles(roles);
        boolean en = enabled == null ? existing.enabled() : enabled;
        if (existing.username().equals(actingUser) && (!en || !r.contains("ADMIN"))) {
            throw ApiErrors.badRequest("You cannot remove your own administrator access or disable yourself");
        }
        jdbc.sql("update app_user set display_name = :d, roles = cast(:r as jsonb), enabled = :e, updated_at = now() where id = :id")
                .param("d", displayName == null || displayName.isBlank() ? existing.displayName() : displayName.trim())
                .param("r", json.write(r)).param("e", en).param("id", id).update();
        if (newPassword != null && !newPassword.isEmpty()) {
            validatePassword(newPassword);
            jdbc.sql("update app_user set password_hash = :p, updated_at = now() where id = :id")
                    .param("p", encoder.encode(newPassword)).param("id", id).update();
        }
        return list().stream().filter(x -> x.id() == id).findFirst().orElseThrow();
    }

    public List<AppUser> list() {
        return jdbc.sql("select * from app_user order by username").query((rs, i) -> new AppUser(rs.getLong("id"),
                rs.getString("username"), rs.getString("display_name"), json.stringList(rs.getString("roles")), rs.getBoolean("enabled"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("last_login_at", OffsetDateTime.class))).list();
    }

    public Optional<AppUser> find(String username) {
        return list().stream().filter(u -> u.username().equals(username)).findFirst();
    }

    public void recordLogin(String username) {
        jdbc.sql("update app_user set last_login_at = now() where username = :u").param("u", username).update();
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        record Row(String username, String hash, List<String> roles, boolean enabled) {
        }
        Row row = jdbc.sql("select username, password_hash, roles, enabled from app_user where username = :u")
                .param("u", username == null ? "" : username.trim().toLowerCase())
                .query((rs, i) -> new Row(rs.getString(1), rs.getString(2), json.stringList(rs.getString(3)), rs.getBoolean(4)))
                .optional().orElseThrow(() -> new UsernameNotFoundException("unknown"));
        return User.withUsername(row.username()).password(row.hash()).disabled(!row.enabled())
                .authorities(row.roles().stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()).build();
    }

    static void validatePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > 200) {
            throw ApiErrors.badRequest("Password must be at least " + MIN_PASSWORD + " characters");
        }
        if (password.isBlank() || password.chars().distinct().count() < 5) {
            throw ApiErrors.badRequest("Password is too simple");
        }
    }

    static List<String> validRoles(List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            throw ApiErrors.badRequest("At least one role is required");
        }
        List<String> r = roles.stream().map(x -> x.trim().toUpperCase()).distinct().toList();
        if (!ROLES.containsAll(r)) {
            throw ApiErrors.badRequest("Roles must be TESTER, REVIEWER or ADMIN");
        }
        return r;
    }
}
