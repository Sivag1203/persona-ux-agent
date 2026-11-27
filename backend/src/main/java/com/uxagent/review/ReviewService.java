package com.uxagent.review;

import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.uxagent.common.ApiErrors;
import com.uxagent.findings.FindingStore;
import com.uxagent.findings.FindingStore.Finding;

/**
 * UX-lead review workflow. Every decision is an append-only review event; optimistic locking (expectedVersion)
 * prevents two reviewers from silently overwriting each other.
 */
@Service
public class ReviewService {

    public enum Decision {
        ACCEPT, REJECT, REQUEST_REVISION, MARK_DUPLICATE, REVISE, REOPEN
    }

    public record ReviewRequest(String decision, String reviewer, String comment, Integer expectedVersion, Long duplicateOfId,
            String revisedDescription, String revisedSuggestedFix) {
    }

    private static final Map<Decision, Set<String>> ALLOWED_FROM = Map.of(
            Decision.ACCEPT, Set.of("OPEN"),
            Decision.REJECT, Set.of("OPEN"),
            Decision.REQUEST_REVISION, Set.of("OPEN"),
            Decision.MARK_DUPLICATE, Set.of("OPEN"),
            Decision.REVISE, Set.of("NEEDS_REVISION"),
            Decision.REOPEN, Set.of("ACCEPTED", "REJECTED", "DUPLICATE", "NEEDS_REVISION"));

    private final FindingStore findings;

    public ReviewService(FindingStore findings) {
        this.findings = findings;
    }

    @Transactional
    public Finding review(long findingId, ReviewRequest req) {
        Finding f = findings.find(findingId).orElseThrow(() -> ApiErrors.notFound("Finding"));
        Decision d = parse(req.decision());
        String reviewer = req.reviewer() == null ? "" : req.reviewer().trim();
        if (reviewer.isEmpty() || reviewer.length() > 80) {
            throw ApiErrors.badRequest("reviewer name is required (max 80 characters)");
        }
        String comment = req.comment() == null ? null : req.comment().trim();
        if (comment != null && comment.length() > 2000) {
            throw ApiErrors.badRequest("comment is limited to 2000 characters");
        }
        if (req.expectedVersion() == null) {
            throw ApiErrors.badRequest("expectedVersion is required");
        }
        if (!ALLOWED_FROM.get(d).contains(f.status())) {
            throw ApiErrors.conflict("Cannot " + d + " a finding in status " + f.status());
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
            case REVISE, REOPEN -> "OPEN";
        };
        boolean ok;
        if (d == Decision.MARK_DUPLICATE) {
            if (req.duplicateOfId() == null || req.duplicateOfId() == findingId) {
                throw ApiErrors.badRequest("duplicateOfId must reference another finding");
            }
            Finding other = findings.find(req.duplicateOfId()).orElseThrow(() -> ApiErrors.badRequest("duplicateOfId not found"));
            if (!other.evaluationId().equals(f.evaluationId())) {
                throw ApiErrors.badRequest("A duplicate must belong to the same evaluation");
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

    private static Decision parse(String s) {
        try {
            return Decision.valueOf(s == null ? "" : s.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw ApiErrors.badRequest("decision must be one of ACCEPT, REJECT, REQUEST_REVISION, MARK_DUPLICATE, REVISE, REOPEN");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
