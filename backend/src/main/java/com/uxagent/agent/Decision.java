package com.uxagent.agent;

import java.util.LinkedHashMap;
import java.util.Map;

import com.uxagent.browser.Action;

/**
 * A proposed action plus provenance. {@code source} says who chose it: SCRIPTED (deterministic policy),
 * AI (model choice, validated), SCRIPTED_FALLBACK (AI was wanted but unavailable/invalid), RULE (a persona rule such as
 * abandonment). {@code rationaleSource} says whether the rationale text was produced by a TEMPLATE or by the AI.
 */
public record Decision(
        Action action,
        String source,
        String rationale,
        String rationaleSource,
        String intentId,
        boolean expectFeedback,
        boolean activation,
        String targetDescriptor,
        Map<String, Object> meta) {

    public static final String SCRIPTED = "SCRIPTED";
    public static final String AI = "AI";
    public static final String SCRIPTED_FALLBACK = "SCRIPTED_FALLBACK";
    public static final String RULE = "RULE";

    public Decision {
        meta = meta == null ? new LinkedHashMap<>() : new LinkedHashMap<>(meta);
    }

    public boolean stuck() {
        return Boolean.TRUE.equals(meta.get("stuck"));
    }

    public boolean ambiguous() {
        return Boolean.TRUE.equals(meta.get("ambiguous"));
    }

    public Decision withSource(String newSource, String note) {
        Map<String, Object> m = new LinkedHashMap<>(meta);
        if (note != null) {
            m.put("sourceNote", note);
        }
        return new Decision(action, newSource, rationale, rationaleSource, intentId, expectFeedback, activation,
                targetDescriptor, m);
    }

    public Decision withRationale(String text, String rationaleSrc) {
        return new Decision(action, source, text, rationaleSrc, intentId, expectFeedback, activation, targetDescriptor, meta);
    }
}
