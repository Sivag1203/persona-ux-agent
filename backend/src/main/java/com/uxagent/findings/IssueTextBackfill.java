package com.uxagent.findings;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Rewrites issues stored before plain-language text existed (technical_details is null) from their recorded evidence.
 * Runs once per issue: only text changes; detection, status, severity, priority and reviewer-edited text stay as they are.
 */
@Component
class IssueTextBackfill {

    private static final Logger log = LoggerFactory.getLogger(IssueTextBackfill.class);

    private final FindingStore findings;
    private final FindingAggregator aggregator;

    IssueTextBackfill(FindingStore findings, FindingAggregator aggregator) {
        this.findings = findings;
        this.aggregator = aggregator;
    }

    @EventListener(ApplicationReadyEvent.class)
    void rewriteOldIssues() {
        int done = 0;
        for (long id : findings.idsWithoutTechnicalDetails()) {
            try {
                FindingStore.Finding f = findings.find(id).orElse(null);
                if (f != null) {
                    findings.applyText(id, aggregator.textFor(f, findings.evidence(id)));
                    done++;
                }
            } catch (RuntimeException e) {
                log.warn("Could not rewrite the text of issue {}: {}", id, e.getMessage());
            }
        }
        if (done > 0) {
            log.info("Rewrote {} existing issue(s) in plain language", done);
        }
    }
}
