package com.uxagent.integration.jira;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Jira connection, from environment variables only (never from the dashboard). Cloud uses REST v3 with an Atlassian
 * account email + API token (basic auth); Data Center uses REST v2 with a personal access token (bearer).
 */
@ConfigurationProperties("jira")
public record JiraProperties(
        String baseUrl,
        String deployment,
        String auth,
        String email,
        String apiToken,
        String projectKey,
        String issueType,
        List<String> labels,
        /** Public address of this dashboard, used for backlinks in Jira issues. Leave empty to omit links. */
        String appPublicUrl,
        Duration timeout,
        /** Wait this long after an unconfirmed create before searching Jira again (search indexing can lag). */
        Duration reconcileCooldown,
        /** A PENDING claim older than this is considered abandoned (e.g. the backend restarted mid-export). */
        Duration staleClaim) {

    public JiraProperties {
        deployment = deployment == null || deployment.isBlank() ? "cloud" : deployment.trim().toLowerCase();
        auth = auth == null || auth.isBlank() ? ("cloud".equals(deployment) ? "basic" : "bearer") : auth.trim().toLowerCase();
        issueType = issueType == null || issueType.isBlank() ? "Bug" : issueType.trim();
        labels = labels == null ? List.of() : labels.stream().filter(l -> l != null && !l.isBlank()).map(String::trim).toList();
        timeout = timeout == null ? Duration.ofSeconds(15) : timeout;
        reconcileCooldown = reconcileCooldown == null ? Duration.ofSeconds(30) : reconcileCooldown;
        staleClaim = staleClaim == null ? Duration.ofMinutes(2) : staleClaim;
        baseUrl = baseUrl == null ? null : baseUrl.trim().replaceAll("/+$", "");
    }

    public boolean configured() {
        boolean credentials = apiToken != null && !apiToken.isBlank() && (!"basic".equals(auth) || (email != null && !email.isBlank()));
        return baseUrl != null && !baseUrl.isBlank() && projectKey != null && !projectKey.isBlank() && credentials;
    }

    public String apiVersion() {
        return "cloud".equals(deployment) ? "3" : "2";
    }
}
