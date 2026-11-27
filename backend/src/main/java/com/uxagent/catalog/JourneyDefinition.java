package com.uxagent.catalog;

import java.util.List;
import java.util.Map;

/**
 * A journey is a goal with verifiable checkpoints and a set of intent hints. It is not a click script: intents
 * describe what the user is trying to do on a kind of page and which controls could achieve it; the agent
 * resolves them against the live page and records what actually happened.
 */
public record JourneyDefinition(
        String key,
        int version,
        String name,
        String goal,
        String description,
        String startPath,
        boolean primary,
        /** dataKey -> candidate values. The first value is used first; later values are alternatives after a validation error. */
        Map<String, List<String>> testData,
        /** dataKey -> regex matched against a field's label, placeholder, name or id. */
        Map<String, String> fieldMatchers,
        /** dataKeys the journey genuinely needs. Required fields outside this set count as unnecessary effort. */
        List<String> essentialData,
        /** Value typed into required fields that match no data key. */
        String fillerText,
        /** Controls whose accessible name matches one of these are never activated (safety). */
        List<String> forbiddenNamePatterns,
        /** Regex that must match visible text before a commit step for personas that require a visible total. */
        String totalPattern,
        List<Milestone> milestones,
        Predicate success,
        List<Intent> plan,
        List<StateCheck> stateChecks,
        /** scripted (default: intent hints for one app) | goal (AI-driven, any allowed site) | explore (bounded link exploration). */
        String type,
        /** Scripted journeys only run against targets of this application name. Null = any. */
        String targetApp,
        /** Goal journeys: how success is verified. At least one criterion is required. */
        SuccessCriteria successCriteria,
        /** Goal/explore journeys: maximum distinct pages to visit. */
        Integer maxPages) {

    public record SuccessCriteria(String urlContains, String textVisible) {
    }

    public String typeOrDefault() {
        return type == null || type.isBlank() ? "scripted" : type;
    }

    // Deliberately not named isGoal()/isExplore(): Jackson would treat those as the "goal" property and overwrite the
    // goal text when storing journeys and run snapshots (fixed by migration V6).
    public boolean goalJourney() {
        return "goal".equals(typeOrDefault());
    }

    public boolean exploreJourney() {
        return "explore".equals(typeOrDefault());
    }

    public record Milestone(String id, String name, Predicate reached) {
    }

    /** All non-null conditions must hold. {@code anyOf} holds if any nested predicate holds. */
    public record Predicate(
            String pageKey,
            String urlRegex,
            String selectorPresent,
            String textRegex,
            String responseOk,
            List<Predicate> anyOf) {
    }

    public record Intent(
            String id,
            String description,
            /** click | fillForm */
            String type,
            /** Page keys (relative path without extension) on which the intent applies. */
            List<String> onPages,
            /** Candidate controls, in order of preference. */
            List<Target> targets,
            /** Submit-control candidates for fillForm. */
            List<Target> submitTargets,
            Integer maxTimes,
            /** Applies only after this intent succeeded at least once. */
            String afterIntent,
            /** Does not apply once this intent succeeded. */
            String unlessIntent,
            /** Does not apply once this milestone is reached. */
            String untilMilestone,
            /** If set, the page key expected after this intent; anything else is recorded as an unexpected destination. */
            String expectPage,
            boolean expectFeedback,
            boolean commit) {
    }

    public record Target(List<String> roles, String namePattern) {
    }

    public record StateCheck(String id, String description, String onPage, String selector, String expectText,
            String findingTitle) {
    }
}
