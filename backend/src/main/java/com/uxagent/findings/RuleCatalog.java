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

    private static final Map<String, String> AXE_SHORT = Map.ofEntries(
            Map.entry("color-contrast", "Text contrast is too low to read easily."),
            Map.entry("link-name", "A link has no readable name for screen-reader users."),
            Map.entry("button-name", "A button has no readable name for screen-reader users."),
            Map.entry("image-alt", "An image has no text alternative."),
            Map.entry("select-name", "A dropdown has no label."),
            Map.entry("label", "A form field has no label."),
            Map.entry("html-has-lang", "The page does not declare its language."),
            Map.entry("region", "Some content is outside the page's landmark regions."),
            Map.entry("target-size", "A control is too small to tap reliably."));

    private static final Map<String, String> SHORT = Map.ofEntries(
            Map.entry("FR-01", "Repeated attempts on {target} kept failing."),
            Map.entry("FR-02", "Nothing visibly happened after using {target}."),
            Map.entry("FR-03", "The form was rejected and had to be submitted again."),
            Map.entry("FR-04", "The error message does not say what to fix or where."),
            Map.entry("FR-05", "No control on this page leads toward the goal."),
            Map.entry("FR-06", "{target} led somewhere unexpected."),
            Map.entry("FR-07", "The form asks for information the task does not need."),
            Map.entry("FR-08", "Button labels do not say clearly what will happen."),
            Map.entry("FR-09", "The persona gave up on the journey."),
            Map.entry("FR-10", "The persona could not finish the journey."),
            Map.entry("FR-11", "The result differs from what the persona intended."),
            Map.entry("KBD-UNREACHABLE", "{target} cannot be reached with the keyboard."),
            Map.entry("KBD-FOCUS-NOT-VISIBLE", "It is not visible which element has keyboard focus."),
            Map.entry("KBD-REFLOW", "The page needs sideways scrolling when zoomed."),
            Map.entry("KBD-TRAP", "Keyboard focus may get stuck on this page."),
            Map.entry("TRUST-MISSING-TOTAL", "The order total is not shown before the final step."),
            Map.entry("LANG-UNCLEAR-WORDING", "Some wording may be hard to understand for non-native readers."),
            Map.entry("A11Y-PLACEHOLDER-LABEL", "Fields are labelled only by placeholder text."));

    private RuleCatalog() {
    }

    /**
     * One-sentence, tester-friendly explanation for replay steps and evidence captions. Uses only the rule and the
     * recorded target; detailed text stays in the finding.
     */
    public static String shortText(String ruleId, String target, Map<String, Object> data) {
        if (ruleId == null) {
            return null;
        }
        if (ruleId.startsWith("AXE:")) {
            String id = ruleId.substring(4);
            return AXE_SHORT.getOrDefault(id, data != null && data.get("help") != null ? data.get("help") + "." : "Automated accessibility check failed.");
        }
        if (ruleId.equals("AI-NOTE")) {
            Object expl = data == null ? null : data.get("explanation");
            String e = expl == null ? "" : expl.toString();
            return "AI note: " + (e.length() > 140 ? e.substring(0, 140) + "…" : e);
        }
        String t = SHORT.get(ruleId);
        if (t == null) {
            return null;
        }
        return t.replace("{target}", friendlyTarget(target));
    }

    /** {@code button "Add to cart"} → “Add to cart”; unnamed controls become "an unlabelled control". */
    public static String friendlyTarget(String descriptor) {
        if (descriptor == null || descriptor.isBlank()) {
            return "the control";
        }
        int q = descriptor.indexOf('"');
        if (q >= 0 && descriptor.lastIndexOf('"') > q) {
            return "“" + descriptor.substring(q + 1, descriptor.lastIndexOf('"')) + "”";
        }
        if (descriptor.contains("no accessible name")) {
            return "an unlabelled " + descriptor.split(" ")[0];
        }
        return descriptor;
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
