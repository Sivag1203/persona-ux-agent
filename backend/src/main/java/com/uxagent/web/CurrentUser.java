package com.uxagent.web;

import java.util.Collection;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The signed-in user as seen by controllers. Reviewer names in the audit trail come from the authenticated principal,
 * not from request bodies, so they cannot be spoofed. Outside a web request (tests calling services) callers supply names.
 */
@Component
public class CurrentUser {

    public String nameOr(String fallback) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a != null && a.isAuthenticated() && a.getName() != null && !"anonymousUser".equals(a.getName())) {
            return a.getName();
        }
        return fallback;
    }

    public boolean hasRole(String role) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) {
            return false;
        }
        Collection<? extends GrantedAuthority> auths = a.getAuthorities();
        return auths.stream().anyMatch(g -> g.getAuthority().equals("ROLE_" + role));
    }

    public boolean canReview() {
        return hasRole("REVIEWER") || hasRole("ADMIN");
    }
}
