package com.uxagent.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.uxagent.browser.PageObservation;
import com.uxagent.browser.PageObservation.Element;

/**
 * Builds the "annotation" block stored with an observation: which image the boxes refer to and the boxes themselves,
 * all from real measurements. Two coordinate spaces exist:
 * <ul>
 * <li>viewport — boxes from the observation used for the step's own screenshot (taken before the action);</li>
 * <li>page — boxes in full-page CSS coordinates for a full-page evidence screenshot.</li>
 * </ul>
 * Nothing here guesses a location; callers pass only elements or boxes they actually measured.
 */
public final class Annotations {

    private Annotations() {
    }

    /** Elements from the current observation, drawn on the screenshot of {@code stepSeq} (null = the observation's step). */
    public static Map<String, Object> viewport(PageObservation obs, List<Element> elements, Integer stepSeq) {
        List<Map<String, Object>> boxes = elements.stream().filter(Objects::nonNull).filter(e -> e.w() > 0 && e.h() > 0)
                .map(e -> box(e.x(), e.y(), e.w(), e.h(), e.descriptor())).toList();
        if (boxes.isEmpty()) {
            return null;
        }
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("space", "viewport");
        if (stepSeq != null) {
            a.put("stepSeq", stepSeq);
        }
        a.put("imageWidth", obs.viewportWidth());
        a.put("imageHeight", obs.viewportHeight());
        a.put("boxes", boxes);
        return a;
    }

    /** Boxes in page coordinates on a full-page evidence image. */
    public static Map<String, Object> page(UUID imageArtifactId, int pageWidth, int pageHeight, List<Map<String, Object>> boxes) {
        List<Map<String, Object>> valid = new ArrayList<>();
        for (Map<String, Object> b : boxes) {
            if (b != null && num(b.get("w")) > 0 && num(b.get("h")) > 0) {
                valid.add(b);
            }
        }
        if (imageArtifactId == null || valid.isEmpty()) {
            return null;
        }
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("space", "page");
        a.put("imageArtifactId", imageArtifactId.toString());
        a.put("imageWidth", pageWidth);
        a.put("imageHeight", pageHeight);
        a.put("boxes", valid);
        return a;
    }

    public static Map<String, Object> box(int x, int y, int w, int h, String label) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("x", x);
        b.put("y", y);
        b.put("w", w);
        b.put("h", h);
        if (label != null) {
            b.put("label", label);
        }
        return b;
    }

    /** Adds the annotation to an observation data map when one exists. */
    public static Map<String, Object> with(Map<String, Object> data, Map<String, Object> annotation) {
        if (annotation == null) {
            return data;
        }
        Map<String, Object> d = new LinkedHashMap<>(data);
        d.put("annotation", annotation);
        return d;
    }

    static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }
}
