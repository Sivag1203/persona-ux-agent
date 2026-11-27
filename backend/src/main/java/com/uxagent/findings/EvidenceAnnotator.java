package com.uxagent.findings;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.findings.FindingStore.Evidence;

/**
 * Resolves, for one piece of evidence, which screenshot to show and which boxes to draw on it. Boxes come only from
 * measurements stored with the observation (action targets, axe element boxes, keyboard probe positions). When none
 * exist the screenshot is shown without a highlight and the response says the area could not be pinpointed.
 * Original screenshots are never modified; the dashboard draws the boxes as an overlay.
 */
@Component
public class EvidenceAnnotator {

    public record Annotation(UUID imageArtifactId, String space, int imageWidth, int imageHeight, List<Map<String, Object>> boxes,
            boolean pinpointed, String note) {
    }

    public record EvidenceView(Evidence evidence, String explanation, Annotation annotation) {
    }

    private final EvaluationStore store;

    public EvidenceAnnotator(EvaluationStore store) {
        this.store = store;
    }

    public EvidenceView view(Evidence e, String ruleId, String target) {
        return new EvidenceView(e, RuleCatalog.shortText(ruleId, target, e.data()), annotate(e));
    }

    @SuppressWarnings("unchecked")
    Annotation annotate(Evidence e) {
        Object raw = e.data().get("annotation");
        if (raw instanceof Map<?, ?> m) {
            Map<String, Object> a = (Map<String, Object>) m;
            List<Map<String, Object>> boxes = a.get("boxes") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
            int w = num(a.get("imageWidth"));
            int h = num(a.get("imageHeight"));
            if (!boxes.isEmpty() && w > 0 && h > 0) {
                if ("page".equals(a.get("space")) && a.get("imageArtifactId") != null) {
                    return new Annotation(UUID.fromString(a.get("imageArtifactId").toString()), "page", w, h, boxes, true,
                            "Full-page screenshot captured when the page was checked; highlighted areas are the measured element positions.");
                }
                if ("viewport".equals(a.get("space"))) {
                    Integer seq = a.get("stepSeq") instanceof Number n ? n.intValue() : e.stepSeq();
                    UUID shot = seq == null ? null : store.screenshotOf(e.runId(), seq).orElse(null);
                    if (shot != null) {
                        return new Annotation(shot, "viewport", w, h, boxes, true,
                                "Screenshot taken just before step " + seq + "; the highlight is the element the persona used or the check measured.");
                    }
                }
            }
        }
        return new Annotation(e.screenshotArtifactId(), null, 0, 0, List.of(), false,
                "The affected area could not be pinpointed for this observation; the screenshot shows the page where it was recorded.");
    }

    private static int num(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }
}
