package com.uxagent.auth;

import jakarta.servlet.DispatcherType;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * Session-based authentication for the dashboard API. Every /api endpoint except login/status/CSRF requires a signed-in
 * user; role rules are enforced here on the server, not only in the UI. CSRF protection uses Spring Security's SPA
 * support (XSRF-TOKEN cookie + X-XSRF-TOKEN header). Unauthenticated calls get 401, never a login redirect.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    AuthenticationManager authenticationManager(UserService users, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository contextRepository) throws Exception {
        String[] writeRoles = { "TESTER", "ADMIN" };
        String[] reviewRoles = { "REVIEWER", "ADMIN" };
        http
                .csrf(c -> c.spa())
                .securityContext(s -> s.securityContextRepository(contextRepository))
                .authorizeHttpRequests(a -> a
                        // The container's error forward must keep the original status; without this every error
                        // response turned into an empty 403 because /error fell under denyAll().
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/me", "/api/auth/csrf", "/api/auth/status").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/system/status").hasRole("ADMIN")
                        // Raw run records (selectors, payloads) are a troubleshooting view; testers use /replay.
                        .requestMatchers(HttpMethod.GET, "/api/runs/*", "/api/runs/*/steps").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/findings/*/reviews", "/api/findings/*/classification",
                                "/api/findings/*/jira", "/api/findings/*/jira/**").hasAnyRole(reviewRoles)
                        .requestMatchers(HttpMethod.POST, "/api/evaluations", "/api/evaluations/**", "/api/test-runs",
                                "/api/test-runs/**", "/api/targets").hasAnyRole(writeRoles)
                        .requestMatchers(HttpMethod.DELETE, "/api/evaluations/*").hasAnyRole(writeRoles)
                        .requestMatchers(HttpMethod.POST, "/api/personas", "/api/personas/**", "/api/journeys", "/api/journeys/**")
                                .hasAnyRole(writeRoles)
                        .requestMatchers(HttpMethod.PUT, "/api/personas/**", "/api/journeys/**").hasAnyRole(writeRoles)
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable())
                .logout(l -> l.logoutUrl("/api/auth/logout").invalidateHttpSession(true).clearAuthentication(true)
                        .deleteCookies("JSESSIONID")
                        .logoutSuccessHandler((req, res, auth) -> res.setStatus(HttpStatus.NO_CONTENT.value())))
                .sessionManagement(s -> s.sessionFixation(f -> f.changeSessionId()));
        return http.build();
    }
}
