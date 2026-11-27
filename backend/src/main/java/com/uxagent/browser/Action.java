package com.uxagent.browser;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A browser action from the closed allowlist. There is deliberately no "navigate to URL", no script evaluation,
 * no upload and no download action. Elements are addressed by observation refs, never by selectors.
 */
public record Action(Type type, String ref, String dataKey, String value, String key, String option, Integer maxPresses,
        Integer waitMs, String reason) {

    public enum Type {
        CLICK, FILL, SELECT, CHECK, PRESS_KEY, FOCUS_NEXT_UNTIL, SCROLL, NAVIGATE_BACK, WAIT, ABANDON, DONE
    }

    /** Keys the agent may press. */
    public static final java.util.Set<String> ALLOWED_KEYS = java.util.Set.of("Tab", "Shift+Tab", "Enter", "Space",
            "Escape", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight");

    public static Action click(String ref) {
        return new Action(Type.CLICK, ref, null, null, null, null, null, null, null);
    }

    public static Action fill(String ref, String dataKey, String value) {
        return new Action(Type.FILL, ref, dataKey, value, null, null, null, null, null);
    }

    public static Action select(String ref, String dataKey, String option) {
        return new Action(Type.SELECT, ref, dataKey, null, null, option, null, null, null);
    }

    public static Action check(String ref) {
        return new Action(Type.CHECK, ref, null, null, null, null, null, null, null);
    }

    public static Action press(String key) {
        return new Action(Type.PRESS_KEY, null, null, null, key, null, null, null, null);
    }

    public static Action pressOn(String ref, String key) {
        return new Action(Type.PRESS_KEY, ref, null, null, key, null, null, null, null);
    }

    public static Action focusUntil(String ref, int maxPresses) {
        return new Action(Type.FOCUS_NEXT_UNTIL, ref, null, null, null, null, maxPresses, null, null);
    }

    public static Action scroll() {
        return new Action(Type.SCROLL, null, null, null, null, null, null, null, null);
    }

    public static Action back() {
        return new Action(Type.NAVIGATE_BACK, null, null, null, null, null, null, null, null);
    }

    public static Action abandon(String reason) {
        return new Action(Type.ABANDON, null, null, null, null, null, null, null, reason);
    }

    /**
     * Arguments as stored in the step record. Values typed into fields are masked: only the data key is kept, plus
     * the literal value when the data key is a non-sensitive one (all journey data is synthetic anyway).
     */
    public Map<String, Object> maskedArgs() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (ref != null) m.put("ref", ref);
        if (dataKey != null) m.put("dataKey", dataKey);
        if (value != null) m.put("value", isSensitive(dataKey) ? "[masked]" : value);
        if (key != null) m.put("key", key);
        if (option != null) m.put("option", option);
        if (maxPresses != null) m.put("maxPresses", maxPresses);
        if (waitMs != null) m.put("waitMs", waitMs);
        if (reason != null) m.put("reason", reason);
        return m;
    }

    public static boolean isSensitive(String dataKey) {
        if (dataKey == null) {
            return false;
        }
        String k = dataKey.toLowerCase(java.util.Locale.ROOT);
        return k.contains("password") || k.contains("email") || k.contains("phone") || k.contains("card")
                || k.contains("token") || k.contains("iban") || k.contains("ssn");
    }
}
