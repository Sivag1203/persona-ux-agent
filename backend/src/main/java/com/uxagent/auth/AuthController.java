package com.uxagent.auth;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.uxagent.system.SystemStatusService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Login, current user, CSRF bootstrap, and administrator endpoints (users, diagnostics). */
@RestController
public class AuthController {

    public record LoginRequest(String username, String password) {
    }

    public record UserRequest(String username, String displayName, String password, List<String> roles, Boolean enabled) {
    }

    private final AuthenticationManager authManager;
    private final SecurityContextRepository contextRepository;
    private final LoginThrottle throttle;
    private final UserService users;
    private final SystemStatusService status;

    public AuthController(AuthenticationManager authManager, SecurityContextRepository contextRepository, LoginThrottle throttle,
            UserService users, SystemStatusService status) {
        this.authManager = authManager;
        this.contextRepository = contextRepository;
        this.throttle = throttle;
        this.users = users;
        this.status = status;
    }

    @PostMapping("/api/auth/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest body, HttpServletRequest req, HttpServletResponse res) {
        String username = body.username() == null ? "" : body.username().trim().toLowerCase();
        String client = req.getRemoteAddr();
        if (throttle.isLocked(username, client)) {
            return problem(HttpStatus.TOO_MANY_REQUESTS, "Too many failed sign-in attempts. Try again in 15 minutes.");
        }
        Authentication auth;
        try {
            auth = authManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(username,
                    body.password() == null ? "" : body.password()));
        } catch (AuthenticationException e) {
            throttle.failure(username, client);
            return problem(HttpStatus.UNAUTHORIZED, "Invalid username or password.");
        }
        throttle.success(username, client);
        req.getSession(true);
        req.changeSessionId();
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
        contextRepository.saveContext(ctx, req, res);
        users.recordLogin(auth.getName());
        return ResponseEntity.ok(me(auth));
    }

    @GetMapping("/api/auth/me")
    public ResponseEntity<?> me() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !a.isAuthenticated() || "anonymousUser".equals(a.getName())) {
            return problem(HttpStatus.UNAUTHORIZED, "Not signed in.");
        }
        return ResponseEntity.ok(me(a));
    }

    /** Touching the token makes Spring Security write the XSRF-TOKEN cookie for the SPA. */
    @GetMapping("/api/auth/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        token.getToken();
        return Map.of("headerName", token.getHeaderName());
    }

    @GetMapping("/api/auth/status")
    public Map<String, Object> status() {
        return Map.of("setupRequired", users.count() == 0);
    }

    @GetMapping("/api/admin/users")
    public List<UserService.AppUser> listUsers() {
        return users.list();
    }

    @PostMapping("/api/admin/users")
    public UserService.AppUser createUser(@RequestBody UserRequest r) {
        return users.create(r.username(), r.displayName(), r.password(), r.roles());
    }

    @PutMapping("/api/admin/users/{id}")
    public UserService.AppUser updateUser(@PathVariable long id, @RequestBody UserRequest r, Authentication auth) {
        return users.update(id, r.displayName(), r.roles(), r.enabled(), r.password(), auth.getName());
    }

    @GetMapping("/api/admin/diagnostics")
    public Map<String, Object> diagnostics() {
        return status.status();
    }

    private Map<String, Object> me(Authentication a) {
        var user = users.find(a.getName());
        return Map.of("username", a.getName(), "displayName", user.map(UserService.AppUser::displayName).orElse(a.getName()),
                // Only application roles: Spring Security 7 also adds factor authorities such as FACTOR_PASSWORD.
                "roles", a.getAuthorities().stream().map(GrantedAuthority::getAuthority).filter(x -> x.startsWith("ROLE_"))
                        .map(x -> x.substring("ROLE_".length())).toList());
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail) {
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, detail));
    }
}
