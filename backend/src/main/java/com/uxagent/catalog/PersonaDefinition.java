package com.uxagent.catalog;

import java.util.List;

/**
 * A persona is a configuration of browser conditions, input constraints and behavioural thresholds that the
 * agent enforces mechanically, plus descriptive text used only as context for the model. It is not a person.
 */
public record PersonaDefinition(
        String key,
        int version,
        String name,
        String title,
        String summary,
        String goal,
        String context,
        BrowserSettings browser,
        InputSettings input,
        Behaviour behaviour,
        List<String> traits,
        List<String> likelyFailures,
        List<String> frictionSignals,
        List<String> simulationLimits) {

    public record BrowserSettings(
            int viewportWidth,
            int viewportHeight,
            double deviceScaleFactor,
            String reducedMotion,
            String forcedColors,
            String colorScheme,
            String locale,
            String zoomDescription) {
    }

    public record InputSettings(boolean keyboardOnly) {
    }

    public record Behaviour(
            int stepBudget,
            int maxRetriesPerElement,
            int feedbackWaitMs,
            int maxTabPresses,
            boolean retryOnNoFeedback,
            boolean fillsOptionalFields,
            boolean submitWithEnter,
            boolean requiresTotalBeforeCommit,
            boolean languageLens,
            /** first-on-page: picks the first matching control in reading order; best-match: picks the best pattern. */
            String ambiguityStrategy,
            int abandonAfterValidationErrors,
            int abandonAfterUnnecessaryFields) {
    }

    public boolean keyboardOnly() {
        return input != null && input.keyboardOnly();
    }
}
