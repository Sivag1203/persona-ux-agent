package com.uxagent.findings;

import java.util.List;
import java.util.Map;

/**
 * Deterministic templates for every rule: category, base severity, WCAG references (only where the rule genuinely
 * maps to a success criterion), user impact and a concrete fix. The model never sets severity.
 */
public final class RuleCatalog {

    public record Template(String category, String severity, List<String> wcag, String title, String userImpact, String fix) {
    }

    private static final Map<String, Template> RULES = Map.ofEntries(
            Map.entry("FR-01", new Template("FRICTION", "HIGH", List.of(), "Repeated failed attempts on {target}",
                    "Users who repeat an action that keeps failing lose confidence and often give up.",
                    "Make the control reliably actionable (visible, enabled, not covered) and explain why it is unavailable when it is.")),
            Map.entry("FR-02", new Template("FRICTION", "HIGH", List.of(), "No visible feedback after {target}",
                    "People cannot tell whether the action worked, so they repeat it (creating duplicates) or abandon the task.",
                    "Show a visible confirmation next to the control (for example \"Added to cart\") and expose it to assistive technology with role=\"status\" or aria-live=\"polite\".")),
            Map.entry("FR-03", new Template("FRICTION", "MEDIUM", List.of(), "Validation forces resubmission on {page}",
                    "Each failed submission costs time and patience; requirements discovered only after submitting feel like traps.",
                    "State format requirements up front (hint text next to the field), accept common formats, and validate inline before submit.")),
            Map.entry("FR-04", new Template("FRICTION", "MEDIUM", List.of("3.3.1", "3.3.3"), "Unclear validation message on {page}",
                    "A message that does not say which field is wrong or how to fix it leaves people guessing.",
                    "Put a specific message next to each invalid field (\"Enter a phone number using digits, for example 555-0100\"), link it with aria-describedby, set aria-invalid=\"true\", and add an error summary with role=\"alert\".")),
            Map.entry("A11Y-PLACEHOLDER-LABEL", new Template("ACCESSIBILITY", "MEDIUM", List.of("3.3.2"),
                    "Form fields labelled only by placeholder text on {page}",
                    "Placeholder text disappears as soon as people type, so they cannot check what a field was for; it is often low contrast and not reliably announced.",
                    "Add a visible <label for> to every field and keep placeholders, if any, for examples only.")),
            Map.entry("FR-06", new Template("FRICTION", "MEDIUM", List.of(), "{target} leads somewhere unexpected",
                    "When a call to action goes somewhere other than expected, people have to backtrack and may lose trust or progress.",
                    "Label calls to action with their destination or result (\"Keep shopping\", \"Go to checkout\").")),
            Map.entry("FR-07", new Template("FRICTION", "MEDIUM", List.of(), "Unnecessary required fields on {page}",
                    "Every extra required field adds effort and raises privacy concerns, increasing abandonment.",
                    "Remove fields the task does not need, or make them optional and clearly marked as such.")),
            Map.entry("FR-08", new Template("CONTENT", "MEDIUM", List.of("2.4.6"), "Ambiguous call-to-action labels on {page}",
                    "Generic labels such as \"Continue\", \"Proceed\" or \"Submit\" do not tell people what will happen.",
                    "Use specific, distinct labels that describe the outcome (\"Go to checkout\", \"Place order\").")),
            Map.entry("FR-10", new Template("FRICTION", "CRITICAL", List.of(), "Journey abandoned: {journey}",
                    "The persona could not complete the task under its configured constraints; real users with similar constraints may fail too.",
                    "Review the evidence for the step where the persona stopped and remove the blocking problem first.")),
            Map.entry("FR-11", new Template("FRICTION", "HIGH", List.of(), "{title}",
                    "The resulting state differs from what the person intended (for example a duplicate item ordered).",
                    "Confirm actions visibly, prevent accidental duplicates, and show quantities and totals before commit.")),
            Map.entry("KBD-UNREACHABLE", new Template("ACCESSIBILITY", "HIGH", List.of("2.1.1"), "Not reachable by keyboard: {target}",
                    "Keyboard and switch users cannot operate this control at all.",
                    "Use a native <button> (or add tabindex=\"0\", role=\"button\" and Enter/Space handlers).")),
            Map.entry("KBD-FOCUS-NOT-VISIBLE", new Template("ACCESSIBILITY", "HIGH", List.of("2.4.7"), "Keyboard focus is not visible",
                    "Keyboard users lose track of where they are on the page.",
                    "Do not remove outlines; provide a clear :focus-visible style (for example a 3px outline with sufficient contrast).")),
            Map.entry("KBD-REFLOW", new Template("ACCESSIBILITY", "MEDIUM", List.of("1.4.10"), "Horizontal scrolling when zoomed on {page}",
                    "People who zoom have to scroll in two directions to read content.",
                    "Use responsive layouts that reflow to a single column at narrow widths (WCAG tests at 320 CSS px).")),
            Map.entry("KBD-TRAP", new Template("ACCESSIBILITY", "HIGH", List.of("2.1.2"), "Possible keyboard trap on {page}",
                    "Keyboard users can get stuck and be unable to leave a component.",
                    "Make sure focus can move into and out of every component with Tab and Shift+Tab.")),
            Map.entry("TRUST-MISSING-TOTAL", new Template("TRUST", "HIGH", List.of(), "No order total before the final step",
                    "People hesitate to commit to a purchase when they cannot see what they will pay.",
                    "Show item prices, delivery cost and the total on the final review step, next to the commit button.")),
            Map.entry("LANG-UNCLEAR-WORDING", new Template("CONTENT", "LOW", List.of(), "Idioms or abbreviations on {page}",
                    "Idioms and abbreviations are harder for non-native readers and for people using translation tools.",
                    "Use plain, literal wording (\"Your order is confirmed\") and spell out abbreviations (\"Postcode or ZIP code\").")),
            Map.entry("AI-NOTE", new Template("CONTENT", "LOW", List.of(), "{title}",
                    "AI interpretation of how this persona may experience the page (inference, not measurement).",
                    "Review the quoted text with the persona's needs in mind.")));

    private static final Map<String, String> AXE_FIXES = Map.ofEntries(
            Map.entry("color-contrast", "Increase the text/background contrast to at least 4.5:1 for normal text (3:1 for large text)."),
            Map.entry("link-name", "Give the link an accessible name: visible text, or aria-label on icon-only links (\"Cart, 1 item\")."),
            Map.entry("button-name", "Give the button an accessible name: visible text or aria-label (\"Close promotion\")."),
            Map.entry("image-alt", "Add an alt attribute describing the image, or alt=\"\" if it is decorative."),
            Map.entry("label", "Associate a visible <label for> with every form field; placeholders are not labels."),
            Map.entry("select-name", "Associate a visible <label for> with the select element."),
            Map.entry("html-has-lang", "Set the page language: <html lang=\"en\">."),
            Map.entry("region", "Place all content inside landmarks (header, nav, main, footer)."),
            Map.entry("landmark-one-main", "Provide exactly one <main> landmark."),
            Map.entry("page-has-heading-one", "Start the page content with a single <h1>."),
            Map.entry("heading-order", "Use heading levels in order without skipping levels."),
            Map.entry("target-size", "Make touch targets at least 24 by 24 CSS pixels or space them apart."));

    private RuleCatalog() {
    }

    public static Template template(String ruleId) {
        return RULES.get(ruleId);
    }

    public static String axeFix(String ruleId, String helpUrl) {
        return AXE_FIXES.getOrDefault(ruleId, "Follow the axe-core guidance for this rule" + (helpUrl == null ? "." : ": " + helpUrl));
    }

    public static String severityForAxe(String impact, boolean bestPractice) {
        if (bestPractice) {
            return "LOW";
        }
        return switch (impact == null ? "" : impact) {
            case "critical", "serious" -> "HIGH";
            case "moderate" -> "MEDIUM";
            default -> "LOW";
        };
    }

    public static int severityWeight(String severity) {
        return switch (severity) {
            case "CRITICAL" -> 4;
            case "HIGH" -> 3;
            case "MEDIUM" -> 2;
            default -> 1;
        };
    }
}
