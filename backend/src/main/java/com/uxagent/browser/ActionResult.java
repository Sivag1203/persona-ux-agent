package com.uxagent.browser;

import java.util.List;
import java.util.Map;

/**
 * Measured outcome of one action. {@code feedback} means something perceivable changed: the URL, or new visible
 * text of at least three characters (which includes live-region announcements). A badge number change is not
 * feedback by this definition.
 */
public record ActionResult(
        Outcome outcome,
        String detail,
        boolean urlChanged,
        boolean feedback,
        String feedbackKind,
        List<String> newText,
        long feedbackLatencyMs,
        List<Map<String, Object>> keyboardTrace,
        int durationMs) {

    public enum Outcome {
        /** The action ran. */
        OK,
        /** The action ran but nothing perceivable changed when change was expected. */
        NO_EFFECT,
        /** The action could not run (element missing, timeout, not focusable...). */
        FAILED,
        /** The validator or origin guard refused the action. */
        BLOCKED
    }

    public static ActionResult failed(String detail, int durationMs) {
        return new ActionResult(Outcome.FAILED, detail, false, false, null, List.of(), 0, List.of(), durationMs);
    }

    public static ActionResult blocked(String detail) {
        return new ActionResult(Outcome.BLOCKED, detail, false, false, null, List.of(), 0, List.of(), 0);
    }

    public static ActionResult noop() {
        return new ActionResult(Outcome.OK, null, false, false, null, List.of(), 0, List.of(), 0);
    }
}
