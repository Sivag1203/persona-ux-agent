package com.uxagent.review;

import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.uxagent.common.ApiErrors;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Finding;

/**
 * Reviewer workflow. Every decision is an append-only review event; optimistic locking (expectedVersion) prevents two
 * reviewers from silently overwriting each other. Review status is independent of Jira export status.
 *
 * <p>Lifecycle: OPEN ("Needs review") → ACCEPTED | REJECTED | NEEDS_REVISION | DUPLICATE; ACCEPTED → FIXED;
 * any decided state → REOPENED (behaves like OPEN). Accepted is not Fixed: Fixed means the team verified a fix.
 */
@Service
public class ReviewService {

    public enum Decision {
        ACCEPT, REJECT, REQUEST_REVISION, MARK_DUPLICATE, REVISE, REOPEN, MARK_FIXED
    }

    public record ReviewRequest(String decision, String reviewer, String comment, Integer expectedVersion, Long duplicateOfId,
            String revisedDescription, String revisedSuggestedFix) {
    }

    public record ClassificationRequest(String severity, String priority, String reason, String reviewer, Integer expectedVersion) {
    }

    private static final Set<String> NEEDS_REVIEW = Set.of("OPEN", "REOPENED");
    private static final Map<Decision, Set<String>> ALLOWED_FROM = Map.of(
            Decision.ACCEPT, NEEDS_REVIEW,
            Decision.REJECT, NEEDS_REVIEW,
            Decision.REQUEST_REVISION, NEEDS_REVIEW,
            Decision.MARK_DUPLICATE, NEEDS_REVIEW,
            Decision.REVISE, Set.of("NEEDS_REVISION"),
            Decision.MARK_FIXED, Set.of("ACCEPTED"),
            Decision.REOPEN, Set.of("ACCEPTED", "REJECTED", "DUPLICATE", "NEEDS_REVISION", "FIXED"));

    private final FindingStore findings;

    public ReviewService(FindingStore findings) {
        this.findings = findings;
    }

    @Transactional
    public Finding review(long findingId, ReviewRequest req) {
        Finding f = findings.find(findingId).orElseThrow(() -> ApiErrors.notFound("Finding"));
        Decision d = parse(req.decision());
        String reviewer = reviewer(req.reviewer());
        String comment = comment(req.comment());
        if (req.expectedVersion() == null) {
            throw ApiErrors.badRequest("expectedVersion is required");
        }
        if (!ALLOWED_FROM.get(d).contains(f.status())) {
            throw ApiErrors.conflict("Cannot " + d.name().toLowerCase().replace('_', ' ') + " a finding in status " + f.status());
        }
        if ((d == Decision.REJECT || d == Decision.REQUEST_REVISION) && (comment == null || comment.isEmpty())) {
            throw ApiErrors.badRequest(d == Decision.REJECT ? "A reason is required to reject a finding"
                    : "Describe what should be revised");
        }
        String to = switch (d) {
            case ACCEPT -> "ACCEPTED";
            case REJECT -> "REJECTED";
            case REQUEST_REVISION -> "NEEDS_REVISION";
            case MARK_DUPLICATE -> "DUPLICATE";
            case MARK_FIXED -> "FIXED";
            case REVISE -> "OPEN";
            case REOPEN -> "REOPENED";
        };
        boolean ok;
        if (d == Decision.MARK_DUPLICATE) {
            if (req.duplicateOfId() == null || req.duplicateOfId() == findingId) {
                throw ApiErrors.badRequest("duplicateOfId must reference another finding");
            }
            Finding other = findings.find(req.duplicateOfId()).orElseThrow(() -> ApiErrors.badRequest("duplicateOfId not found"));
            if (!other.evaluationId().equals(f.evaluationId())) {
                throw ApiErrors.badRequest("A duplicate must belong to the same test run");
            }
            ok = findings.updateStatus(findingId, req.expectedVersion(), to, req.duplicateOfId());
            comment = (comment == null || comment.isEmpty() ? "" : comment + " ") + "(duplicate of " + other.publicId() + ")";
        } else if (d == Decision.REVISE) {
            ok = findings.revise(findingId, req.expectedVersion(), blankToNull(req.revisedDescription()),
                    blankToNull(req.revisedSuggestedFix()), to);
        } else {
            ok = findings.updateStatus(findingId, req.expectedVersion(), to, null);
        }
        if (!ok) {
            throw ApiErrors.conflict("The finding was changed by someone else; reload and try again");
        }
        findings.insertReviewEvent(findingId, d.name(), f.status(), to, reviewer, comment);
        return findings.find(findingId).orElseThrow();
    }

    /**
     * Changes severity and/or priority independently. Null leaves a field as it is. Setting a value equal to the rule
     * suggestion clears the override flag. Each changed field is audited with old value, new value and reason.
     */
    @Transactional
    public Finding classify(long findingId, ClassificationRequest req) {
        Finding f = findings.find(findingId).orElseThrow(() -> ApiErrors.notFound("Finding"));
        String reviewer = reviewer(req.reviewer());
        String reason = comment(req.reason());
        if (req.expectedVersion() == null) {
            throw ApiErrors.badRequest("expectedVersion is required");
        }
        String severity = req.severity() == null || req.severity().isBlank() ? null : req.severity().trim().toUpperCase();
        String priority = req.priority() == null || req.priority().isBlank() ? null : req.priority().trim().toUpperCase();
        if (severity == null && priority == null) {
            throw ApiErrors.badRequest("Provide a severity, a priority, or both");
        }
        if (severity != null && !FindingStore.SEVERITIES.contains(severity)) {
            throw ApiErrors.badRequest("severity must be one of CRITICAL, HIGH, MEDIUM, LOW");
        }
        if (priority != null && !FindingStore.PRIORITIES.contains(priority)) {
            throw ApiErrors.badRequest("priority must be one of P0, P1, P2, P3");
        }
        String newSeverity = severity == null ? f.severity() : severity;
        String newPriority = priority == null ? f.priority() : priority;
        boolean sevOverridden = severity == null ? f.severityOverridden() : !severity.equals(f.suggestedSeverity());
        boolean priOverridden = priority == null ? f.priorityOverridden() : !priority.equals(f.suggestedPriority());
        if (!findings.updateClassification(findingId, req.expectedVersion(), newSeverity, sevOverridden, newPriority, priOverridden)) {
            throw ApiErrors.conflict("The finding was changed by someone else; reload and try again");
        }
        if (severity != null && !severity.equals(f.severity())) {
            findings.insertReviewEvent(findingId, "CHANGE_SEVERITY", f.status(), f.status(), reviewer, reason, "severity",
                    f.severity(), severity);
        }
        if (priority != null && !priority.equals(f.priority())) {
            findings.insertReviewEvent(findingId, "CHANGE_PRIORITY", f.status(), f.status(), reviewer, reason, "priority",
                    f.priority(), priority);
        }
        return findings.find(findingId).orElseThrow();
    }

    private static String reviewer(String raw) {
        String reviewer = raw == null ? "" : raw.trim();
        if (reviewer.isEmpty() || reviewer.length() > 80) {
            throw ApiErrors.badRequest("reviewer name is required (max 80 characters)");
        }
        return reviewer;
    }

    private static String comment(String raw) {
        String comment = raw == null ? null : raw.trim();
        if (comment != null && comment.length() > 2000) {
            throw ApiErrors.badRequest("comment is limited to 2000 characters");
        }
        return comment;
    }

    private static Decision parse(String s) {
        try {
            return Decision.valueOf(s == null ? "" : s.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw ApiErrors.badRequest("decision must be one of ACCEPT, REJECT, REQUEST_REVISION, MARK_DUPLICATE, REVISE, REOPEN, MARK_FIXED");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
