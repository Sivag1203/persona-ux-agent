package com.uxagent.findings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Writes the tester-facing text of an issue in plain English: a title, what happened, why it matters and the expected
 * behaviour, plus a separate block of technical details (rule, elements, pages, WCAG, raw observations).
 * <p>
 * Text is derived only from recorded evidence (observation data, element HTML captured by axe-core, page keys); it
 * never changes what was detected, the severity or the priority.
 */
public final class IssueWriter {

    /** One piece of evidence, independent of where it was loaded from. */
    public record Obs(String type, String pageKey, String targetDescriptor, String summary, Map<String, Object> data,
            String personaKey) {
    }

    public record IssueText(String title, String whatHappened, String whyItMatters, String expectedBehaviour,
            String technicalDetails) {
    }

    private IssueWriter() {
    }

    /**
     * @param ruleId       the finding's rule (e.g. {@code FR-02}, {@code AXE:button-name})
     * @param obs          the evidence, in observation order
     * @param journeyName  display name of the journey (may be null)
     * @param ruleTitle    title derived elsewhere for rules whose title comes from data (FR-11 state checks)
     * @param wcag         WCAG success criteria
     */
    public static IssueText write(String ruleId, List<Obs> obs, String journeyName, String ruleTitle, List<String> wcag) {
        List<String> pages = obs.stream().map(Obs::pageKey).filter(p -> p != null && !p.isBlank()).distinct().toList();
        Obs first = obs.isEmpty() ? new Obs(ruleId, null, null, "", Map.of(), null) : obs.get(0);
        Parts p = ruleId.startsWith("AXE:") ? axe(ruleId.substring(4), obs, first, pages) : rule(ruleId, obs, first, pages, journeyName, ruleTitle);
        return new IssueText(p.title, p.what, p.why, p.expected, technical(ruleId, obs, first, pages, wcag));
    }

    private record Parts(String title, String what, String why, String expected) {
    }

    // ---------------------------------------------------------------- accessibility scanner (axe-core) issues

    private static Parts axe(String id, List<Obs> obs, Obs first, List<String> pages) {
        Map<String, Object> d = first.data() == null ? Map.of() : first.data();
        boolean bestPractice = Boolean.TRUE.equals(d.get("bestPractice"));
        List<String> elements = elementPhrases(obs);
        String el = joinAnd(elements, 3);
        String elCap = cap(el);
        String plural = elements.size() > 1 ? "s" : "";
        String on = pages.size() == 1 ? " on the " + pageName(pages.get(0)) + " page" : "";
        String more = pages.size() > 1 ? " This issue was found on " + pages.size() + " pages." : "";
        String nouns = switch (id) {
            case "button-name" -> "buttons";
            case "link-name" -> "links";
            case "image-alt" -> "images";
            case "select-name" -> "dropdowns";
            case "label" -> "fields";
            default -> "controls";
        };
        // One element: "Close button on the banner has …"; several: "3 links have …".
        boolean many = elements.size() > 1;
        String titleEl = many ? elements.size() + " " + nouns : cap(stripThe(elements.isEmpty() ? "element" : elements.get(0)));
        String has = many ? " have" : " has";
        String help = d.get("help") == null ? "accessibility check" : String.valueOf(d.get("help"));
        String bp = bestPractice ? " This is a recommended practice rather than a strict accessibility requirement." : "";
        Parts parts = switch (id) {
            case "button-name" -> new Parts(titleEl + has + " no name for screen readers",
                    elCap + (elements.size() > 1 ? " do" : " does") + " not have a name that screen readers can recognise" + on + "." + more,
                    "People using screen readers hear only “button” and may not understand what " + el + (elements.size() > 1 ? " do." : " does."),
                    elCap + " should be easy to identify and should clearly say what " + (elements.size() > 1 ? "each one does" : "it does")
                            + " (for example “Close”).");
            case "link-name" -> new Parts(titleEl + has + " no name for screen readers",
                    elCap + (elements.size() > 1 ? " do" : " does") + " not have a name that screen readers can recognise" + on + "." + more,
                    "People using screen readers hear only “link” and cannot tell where " + el + (elements.size() > 1 ? " lead." : " leads."),
                    elCap + " should clearly say where " + (elements.size() > 1 ? "each one leads" : "it leads") + " (for example “Cart”).");
            case "image-alt" -> new Parts(titleEl + has + " no text description",
                    elCap + (elements.size() > 1 ? " have" : " has") + " no text description" + on + "." + more,
                    "People who cannot see images, such as screen-reader users, miss the information the image" + plural + " show"
                            + (elements.size() > 1 ? "." : "s."),
                    "Each image should have a short text description of what it shows, or be marked as decorative if it adds no information.");
            case "color-contrast" -> new Parts("Hard-to-read text (low contrast)" + on,
                    elCap + (elements.size() > 1 ? " are" : " is") + " too faint to read easily against the background" + on + "." + more,
                    "People with low vision, or anyone using a screen in bright light, may struggle to read it.",
                    "Text should stand out clearly from its background so it can be read easily.");
            case "select-name" -> new Parts(titleEl + has + " no label",
                    elCap + (elements.size() > 1 ? " have" : " has") + " no label" + on + ", so it is not clear what should be chosen." + more,
                    "People using screen readers are not told what the dropdown" + plural + " " + (elements.size() > 1 ? "are" : "is")
                            + " for, and others have to guess from the options.",
                    "Each dropdown should have a visible label that says what it is for, such as “Country”.");
            case "label" -> new Parts(titleEl + has + " no label",
                    elCap + (elements.size() > 1 ? " have" : " has") + " no label" + on + ", so it is not clear what to enter." + more,
                    "People using screen readers are not told what to type, and others may not know what the field is for.",
                    "Each field should have a visible label that says what to enter.");
            case "html-has-lang" -> new Parts("Page language is not set" + on,
                    pageSubject(pages, "does not say which language it is written in.", "do not say which language they are written in."),
                    "Screen readers may read the page aloud with the wrong pronunciation, and translation tools may not work correctly.",
                    "Each page should state the language it is written in (for example English).");
            case "landmark-one-main" -> new Parts("No main content area marked" + on,
                    pageSubject(pages, "has no area marked as the main content.", "have no area marked as the main content."),
                    "Screen-reader users cannot jump straight to the main content and have to listen through everything before it." + bp,
                    "Each page should mark one area as its main content.");
            case "page-has-heading-one" -> new Parts("Main heading is missing" + on,
                    pageSubject(pages, "has no main heading.", "have no main heading."),
                    "Screen-reader users rely on the main heading to know which page they are on." + bp,
                    "Each page should have one main heading that describes the page.");
            case "region" -> new Parts("Some content is outside the page's main sections",
                    "Some content (" + el + ") sits outside the page's main sections" + on + "." + more,
                    "People who use screen readers to jump between sections of the page may miss this content." + bp,
                    "All content should be inside one of the page's main sections, such as the header, navigation, main content or footer.");
            case "heading-order" -> new Parts("Headings skip levels" + on,
                    "Headings" + on + " skip levels, for example going from a main heading straight to a third-level heading." + more,
                    "Screen-reader users who move between headings may think content is missing." + bp,
                    "Headings should go in order without skipping levels.");
            case "target-size" -> new Parts(titleEl + (many ? " are" : " is") + " too small to tap easily",
                    elCap + (elements.size() > 1 ? " are" : " is") + " very small" + on + ", so it is hard to tap." + more,
                    "People with limited hand control, or using a touchscreen, may miss it or tap the wrong thing.",
                    "Controls should be large enough to tap easily, or have more space around them.");
            default -> new Parts(help + (bestPractice ? " (best practice)" : ""),
                    "An automatic accessibility check failed" + on + ": “" + help + "”."
                            + (elements.isEmpty() ? "" : " Affected: " + el + ".") + more,
                    "This can make the page harder to use for people with disabilities, especially people using assistive technology." + bp,
                    "The page should pass this accessibility check. The technical details name the exact rule.");
        };
        if (bestPractice && !parts.title.contains("best practice")) {
            parts = new Parts(parts.title + " (best practice)", parts.what, parts.why, parts.expected);
        }
        return parts;
    }

    private static String pageSubject(List<String> pages, String singular, String plural) {
        if (pages.size() <= 1) {
            return (pages.isEmpty() ? "The page " : "The " + pageName(pages.get(0)) + " page ") + singular;
        }
        return pages.size() + " pages " + plural;
    }

    // ---------------------------------------------------------------- usability, keyboard, content and trust issues

    private static Parts rule(String rule, List<Obs> obs, Obs first, List<String> pages, String journeyName, String ruleTitle) {
        Map<String, Object> d = first.data() == null ? Map.of() : first.data();
        String page = pages.isEmpty() ? "this" : "the " + pageName(pages.get(0));
        String pageTitle = pages.isEmpty() ? "" : " on the " + pageName(pages.get(0)) + " page";
        String target = targetPhrase(first.targetDescriptor());
        String targetCap = cap(target);
        int personas = (int) obs.stream().map(Obs::personaKey).filter(k -> k != null).distinct().count();
        String who = personas > 1 ? " This happened for " + personas + " of the test personas." : "";
        String journey = journeyName == null ? "the task" : "“" + journeyName + "”";
        return switch (rule) {
            case "FR-01" -> new Parts(targetCap + " does not respond after repeated attempts",
                    targetCap + " did not respond after several attempts" + pageTitle + "." + who,
                    "People who keep trying something that does not work lose confidence and may give up.",
                    targetCap + " should work the first time, or clearly explain why it is not available.");
            case "FR-02" -> {
                long waited = obs.stream().map(o -> num(o.data(), "waitedMs")).max(Long::compare).orElse(0L);
                String wait = waited >= 1000 ? " (the tester waited up to " + seconds(waited) + ")" : "";
                yield new Parts("No confirmation after clicking " + target,
                        "After clicking " + target + pageTitle + ", nothing on the page changed to show that it had worked" + wait + "." + who,
                        "People cannot tell whether their action worked, so they may click again (for example adding the item twice) or give up.",
                        "After clicking " + target + ", the page should clearly confirm what happened, for example with a message such as “Added to cart”.");
            }
            case "FR-03" -> {
                long attempts = obs.stream().map(o -> num(o.data(), "attempt")).max(Long::compare).orElse(1L);
                String msg = quoteList(strings(d.get("messages")), 2);
                yield new Parts("Form has to be submitted again" + pageTitle,
                        "The form on " + page + " page was rejected after submitting, so it had to be corrected and sent again"
                                + (attempts >= 2 ? " (" + attempts + " attempts)" : "") + "."
                                + (msg.isEmpty() ? "" : " The message shown was " + msg + ".") + who,
                        "Having to fix and resend a form costs time and patience, especially when the rules are only explained after submitting.",
                        "The form should explain what is expected before submitting (for example the required format next to each field) and accept common formats.");
            }
            case "FR-04" -> {
                String msg = quoteList(strings(d.get("messages")), 2);
                boolean linked = Boolean.TRUE.equals(d.get("associatedWithField"));
                yield new Parts("Unclear error message" + pageTitle,
                        "When the form on " + page + " page has a mistake, it shows " + (msg.isEmpty() ? "an error message" : msg)
                                + ". This message does not say which field is wrong or how to fix it"
                                + (linked ? "." : ", and it is not shown next to the field with the problem.") + who,
                        "People have to guess what to change, which is frustrating and may make them give up.",
                        "Each error message should appear next to the field with the problem and say exactly how to fix it, for example “Enter a phone number using digits only”.");
            }
            case "A11Y-PLACEHOLDER-LABEL" -> {
                List<String> fields = strings(d.get("fields"));
                yield new Parts("Form fields have no visible labels" + pageTitle,
                        (fields.isEmpty() ? "Some fields" : fields.size() + (fields.size() == 1 ? " field" : " fields")) + " on " + page
                                + " page " + (fields.size() == 1 ? "has" : "have") + " no visible label; the name is shown only as grey hint text inside the box"
                                + (fields.isEmpty() ? "" : " (for example " + quoteList(fields, 3) + ")") + ". The hint disappears as soon as you start typing.",
                        "Once people start typing, they can no longer see what the field was for. The grey hint text is also often hard to read and may not be read out by screen readers.",
                        "Every field should have a visible label next to it that stays visible while typing.");
            }
            case "FR-06" -> {
                String expected = str(d.get("expectedPage"));
                String actual = str(d.get("actualPage"));
                yield new Parts(targetCap + " leads to the wrong page",
                        "Clicking " + target + " took the user to " + (actual.isEmpty() ? "an unexpected page" : "the " + pageName(actual) + " page")
                                + (expected.isEmpty() ? "" : " instead of the " + pageName(expected) + " page") + ", so they had to go back." + who,
                        "People have to go back and try again, which wastes time and can make them lose trust or progress.",
                        targetCap + " should take the user where its label suggests (for example “Go to checkout” should open the checkout page).");
            }
            case "FR-07" -> {
                List<String> fields = strings(d.get("fields"));
                yield new Parts("Form asks for unnecessary information" + pageTitle,
                        "The form on " + page + " page makes " + (fields.isEmpty() ? "some fields" : "these fields") + " required even though "
                                + (fields.size() == 1 ? "it is" : "they are") + " not needed to complete the task"
                                + (fields.isEmpty() ? "" : ": " + quoteList(fields, 5)) + "." + who,
                        "Extra required fields take more time and can make people worry about their privacy, so some may give up.",
                        "Only information that is really needed for the task should be required; other fields should be optional or removed.");
            }
            case "FR-08" -> {
                List<String> options = strings(d.get("candidates"));
                yield new Parts("Unclear button labels" + pageTitle,
                        (options.size() == 1
                                ? "On " + page + " page, the label " + quoteList(options, 1) + " does not say clearly what will happen."
                                : "On " + page + " page, several buttons or links seem to do the same thing"
                                        + (options.isEmpty() ? "" : " (" + quoteList(options, 4) + ")") + ", so it is not clear which one to use.") + who,
                        "People hesitate or choose the wrong option when labels do not say what will happen.",
                        "Each button or link should say clearly what it does, for example “Go to checkout” or “Place order”.");
            }
            case "FR-10" -> {
                String reason = obs.stream().map(o -> str(o.data() == null ? null : firstNonNull(o.data().get("detail"), o.data().get("reason"))))
                        .filter(s -> !s.isEmpty()).findFirst().orElse("");
                String stopPage = Pattern.compile("page '([^']+)'").matcher(reason).results().map(m -> m.group(1)).findFirst().orElse(null);
                String plainReason = reason.startsWith("No known next step") || reason.startsWith("Dead end")
                        ? "it could not find any link or button leading towards the goal" : lowerFirst(trimDot(reason));
                yield new Parts("Could not complete " + journey,
                        "The test persona could not complete " + journey + "."
                                + (stopPage == null ? "" : " It stopped on the " + pageName(stopPage) + " page")
                                + (plainReason.isEmpty() ? (stopPage == null ? "" : ".") : (stopPage == null ? " It stopped because " : " because ") + plainReason + ".")
                                + who,
                        "Real users with similar needs may also be unable to complete this task.",
                        "Users should be able to complete " + journey + " from start to finish.");
            }
            case "FR-11" -> {
                String description = str(d.get("description"));
                String expected = str(d.get("expected"));
                String actual = str(d.get("actual"));
                yield new Parts(ruleTitle == null ? "Result differs from what was intended" : ruleTitle,
                        "The final result did not match what the user intended."
                                + (description.isEmpty() ? "" : " Expected: " + trimDot(description) + ".")
                                + (expected.isEmpty() || actual.isEmpty() ? "" : " The page showed " + actual + " where " + expected + " was expected.") + who,
                        "The user ends up with something different from what they wanted, for example ordering an item twice.",
                        "The final result should match what the user chose, and important actions should be clearly confirmed before they are completed.");
            }
            case "KBD-UNREACHABLE" -> {
                boolean blocking = obs.stream().anyMatch(o -> o.data() != null && Boolean.TRUE.equals(o.data().get("blocking")));
                yield new Parts(targetCap + " cannot be used with the keyboard",
                        targetCap + " looks clickable, but it cannot be reached with the Tab key" + pageTitle + "."
                                + (blocking ? " It is needed to complete the task." : ""),
                        "People who use only a keyboard cannot use it at all.",
                        targetCap + " should be reachable with the Tab key and work when Enter or Space is pressed.");
            }
            case "KBD-FOCUS-NOT-VISIBLE" -> {
                Set<String> names = new LinkedHashSet<>();
                for (Obs o : obs) {
                    for (Object e : list(o.data() == null ? null : o.data().get("elements"))) {
                        if (e instanceof Map<?, ?> m && m.get("name") != null && !String.valueOf(m.get("name")).isBlank()) {
                            names.add(String.valueOf(m.get("name")));
                        }
                    }
                }
                String where = pages.size() == 1 ? "This was found on the " + pageName(pages.get(0)) + " page" : pages.size() > 1 ? "This was found on " + pages.size() + " pages" : "";
                String examples = names.isEmpty() ? "" : "for example on " + quoteList(new ArrayList<>(names), 3);
                yield new Parts("Keyboard focus is not visible",
                        "When moving through the page with the Tab key, you cannot see which item is currently selected."
                                + (where.isEmpty() && examples.isEmpty() ? ""
                                        : " " + (where.isEmpty() ? cap(examples) : where + (examples.isEmpty() ? "" : ", " + examples)) + "."),
                        "Keyboard users cannot see where they are on the page, so they may activate the wrong thing or get lost.",
                        "The selected item should always be clearly highlighted while moving through the page with the Tab key, for example with a visible outline.");
            }
            case "KBD-REFLOW" -> new Parts("Sideways scrolling needed when zoomed in" + pageTitle,
                    "When " + page + " page is zoomed in, the content does not fit the screen, so you have to scroll sideways to read it.",
                    "People who zoom in to read have to scroll in two directions, which is tiring and makes it easy to lose your place.",
                    "When zoomed in, the content should rearrange to fit the width of the screen.");
            case "KBD-TRAP" -> new Parts("Keyboard focus may get stuck" + pageTitle,
                    "On " + page + " page, pressing Tab did not move through the whole page; keyboard focus may get stuck in one part of it.",
                    "Keyboard users may be unable to leave that part of the page.",
                    "It should always be possible to move into and out of every part of the page using Tab and Shift+Tab.");
            case "TRUST-MISSING-TOTAL" -> new Parts("Order total not shown before placing the order",
                    "The order total is not shown before the final step" + (target.equals("the control") ? "" : " (" + target + pageTitle + ")")
                            + ", so the user cannot see what they will pay before placing the order." + who,
                    "People are reluctant to place an order when they cannot see how much they will pay.",
                    "The last step before ordering should show the item prices, delivery cost and total, next to the button that places the order.");
            case "LANG-UNCLEAR-WORDING" -> {
                Set<String> terms = new LinkedHashSet<>();
                for (Obs o : obs) {
                    for (Object h : list(o.data() == null ? null : o.data().get("hits"))) {
                        if (h instanceof Map<?, ?> m && m.get("term") != null) {
                            terms.add(String.valueOf(m.get("term")));
                        }
                    }
                }
                yield new Parts("Hard-to-understand wording" + pageTitle,
                        (pages.isEmpty() ? "The page uses" : cap(page) + " page uses") + " abbreviations or expressions that may be hard to understand"
                                + (terms.isEmpty() ? "." : ": " + quoteList(new ArrayList<>(terms), 5) + "."),
                        "People reading in a second language, or using translation tools, may not understand abbreviations and expressions.",
                        "Use plain, complete words instead of abbreviations or expressions (for example “Quantity” instead of “Qty”).");
            }
            case "AI-NOTE" -> {
                String quote = str(d.get("quote"));
                String explanation = str(d.get("explanation"));
                yield new Parts(ruleTitle == null ? "AI note" : ruleTitle,
                        "The AI assistant flagged " + (quote.isEmpty() ? "some text" : "the text “" + truncate(quote, 120) + "”") + pageTitle
                                + (explanation.isEmpty() ? "." : ": " + trimDot(explanation) + "."),
                        "This is the AI assistant's opinion about how this persona might experience the page. It was not measured, so please check it yourself.",
                        "Decide whether the quoted text should be changed for people like this persona.");
            }
            default -> new Parts(ruleTitle == null ? rule : ruleTitle,
                    first.summary() == null ? "See the evidence below." : first.summary(),
                    "See the evidence for how this affects the user.",
                    "Review the evidence and decide what the page should do instead.");
        };
    }

    // ---------------------------------------------------------------- technical details

    private static String technical(String ruleId, List<Obs> obs, Obs first, List<String> pages, List<String> wcag) {
        List<String> lines = new ArrayList<>();
        Map<String, Object> d = first.data() == null ? Map.of() : first.data();
        if (ruleId.startsWith("AXE:")) {
            lines.add("Rule: " + ruleId.substring(4) + " (axe-core" + (d.get("impact") == null ? "" : ", impact " + d.get("impact"))
                    + (Boolean.TRUE.equals(d.get("bestPractice")) ? ", best practice" : "") + ") failed");
            if (d.get("help") != null) {
                lines.add("Check: " + d.get("help"));
            }
            Set<String> targets = new LinkedHashSet<>();
            obs.forEach(o -> targets.addAll(strings(o.data() == null ? null : o.data().get("normalizedTargets"))));
            if (!targets.isEmpty()) {
                lines.add("Affected element" + (targets.size() > 1 ? "s" : "") + ": " + String.join(", ", targets));
            }
        } else {
            lines.add("Rule: " + ruleId);
            Set<String> targets = obs.stream().map(Obs::targetDescriptor).filter(t -> t != null && !t.isBlank())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            if (!targets.isEmpty()) {
                lines.add("Affected element" + (targets.size() > 1 ? "s" : "") + ": " + String.join(", ", targets));
            }
        }
        if (!pages.isEmpty()) {
            lines.add("Pages: " + pages.stream().map(k -> k.contains("/") || k.contains(".") ? k : pageName(k)).collect(Collectors.joining(", ")));
        }
        if (wcag != null && !wcag.isEmpty()) {
            lines.add("WCAG: " + String.join(", ", wcag));
        }
        Set<String> personas = obs.stream().map(Obs::personaKey).filter(k -> k != null).collect(Collectors.toCollection(LinkedHashSet::new));
        if (!personas.isEmpty()) {
            lines.add("Personas: " + String.join(", ", personas));
        }
        Set<String> seen = new LinkedHashSet<>();
        List<String> raw = new ArrayList<>();
        for (Obs o : obs) {
            if (o.summary() != null && seen.add(o.summary()) && raw.size() < 5) {
                raw.add("- " + o.summary() + (o.personaKey() == null ? "" : " [" + o.personaKey() + "]"));
            }
        }
        if (!raw.isEmpty()) {
            lines.add("Observations (" + obs.size() + " in total):");
            lines.addAll(raw);
        }
        return String.join("\n", lines);
    }

    // ---------------------------------------------------------------- element and target naming

    private static final Set<String> GENERIC = Set.of("btn", "button", "link", "icon", "js", "f", "field", "input", "img", "image",
            "assets", "asset", "svg", "png", "jpg", "jpeg", "gif", "webp", "html", "htm", "php", "a", "the", "data", "item", "wrapper",
            "container", "primary", "secondary", "lg", "sm", "md", "xs", "uxa", "ref", "el", "elem", "element", "component", "wrap",
            "inner", "outer", "box", "col", "row", "text", "label", "control", "form", "select", "dropdown", "src", "static", "media",
            "www", "http", "https", "com", "index");
    private static final List<String> ACTIONS = List.of("close", "dismiss", "open", "menu", "search", "cart", "next", "previous", "prev",
            "back", "submit", "delete", "remove", "share", "play", "pause", "login", "logout", "toggle", "expand", "collapse", "edit",
            "save", "cancel", "add", "home");
    private static final Map<String, String> CONTAINERS = Map.ofEntries(Map.entry("banner", "banner"), Map.entry("promo", "promotion banner"),
            Map.entry("promotion", "promotion banner"), Map.entry("modal", "pop-up"), Map.entry("dialog", "dialog"), Map.entry("popup", "pop-up"),
            Map.entry("header", "header"), Map.entry("footer", "footer"), Map.entry("nav", "navigation"), Map.entry("navigation", "navigation"),
            Map.entry("sidebar", "sidebar"), Map.entry("toast", "notification"), Map.entry("cookie", "cookie notice"),
            Map.entry("carousel", "carousel"), Map.entry("slider", "slider"), Map.entry("hero", "top banner"));

    /** Plain names for the elements axe-core flagged, e.g. {@code <button class="banner-close">} → "the close button on the banner". */
    static List<String> elementPhrases(List<Obs> obs) {
        Set<String> out = new LinkedHashSet<>();
        for (Obs o : obs) {
            for (Object n : list(o.data() == null ? null : o.data().get("nodes"))) {
                if (n instanceof Map<?, ?> m && m.get("html") != null) {
                    out.add(elementPhrase(String.valueOf(m.get("html"))));
                }
            }
        }
        out.remove(null);
        // Named elements first; drop vague "an element" when anything more specific is listed.
        List<String> named = out.stream().filter(s -> s.startsWith("the ")).toList();
        List<String> rest = out.stream().filter(s -> !s.startsWith("the ") && !(s.equals("an element") && out.size() > 1)).toList();
        List<String> ordered = new ArrayList<>(named);
        ordered.addAll(rest);
        return ordered;
    }

    static String elementPhrase(String html) {
        String h = html == null ? "" : html.trim();
        Matcher tm = Pattern.compile("^<\\s*([a-zA-Z0-9-]+)").matcher(h);
        String tag = tm.find() ? tm.group(1).toLowerCase(Locale.ROOT) : "";
        String noun = switch (tag) {
            case "button" -> "button";
            case "a" -> "link";
            case "img", "svg", "picture" -> "image";
            case "select" -> "dropdown";
            case "textarea" -> "text box";
            case "input" -> inputNoun(attr(h, "type"));
            case "html", "body" -> "page";
            case "h1", "h2", "h3", "h4", "h5", "h6" -> "heading";
            default -> null;
        };
        String label = firstNonBlank(attr(h, "aria-label"), attr(h, "alt"), attr(h, "title"));
        String text = visibleText(h);
        if (noun == null) {
            // Text-like elements (p, span, div, li …): quote what the user sees.
            return text.isEmpty() ? "an element" : "the text “" + truncate(text, 60) + "”";
        }
        if ("page".equals(noun)) {
            return "the page";
        }
        String name = firstNonBlank(label, "button".equals(noun) || "link".equals(noun) || "heading".equals(noun) ? text : null);
        if (name != null) {
            return "the “" + truncate(name, 50) + "” " + noun;
        }
        List<String> words = new ArrayList<>();
        for (String source : new String[] { attr(h, "id"), attr(h, "name"), attr(h, "class"), fileName(attr(h, "src")), fileName(attr(h, "href")) }) {
            for (String w : words(source)) {
                if (!GENERIC.contains(w) && w.length() > 1 && !w.matches("e?\\d+") && !words.contains(w)) {
                    words.add(w);
                }
            }
        }
        if (words.isEmpty()) {
            return "a " + noun + " without a name";
        }
        String action = words.stream().filter(ACTIONS::contains).findFirst().orElse(null);
        String container = words.stream().filter(CONTAINERS::containsKey).findFirst().map(CONTAINERS::get).orElse(null);
        if (action != null && container != null) {
            return "the " + action + " " + noun + " on the " + container;
        }
        List<String> shown = words.subList(0, Math.min(3, words.size()));
        return "the " + String.join(" ", shown) + " " + noun;
    }

    private static String inputNoun(String type) {
        return switch (type == null ? "text" : type.toLowerCase(Locale.ROOT)) {
            case "checkbox" -> "checkbox";
            case "radio" -> "option button";
            case "submit", "button", "reset", "image" -> "button";
            case "search" -> "search box";
            default -> "field";
        };
    }

    /** {@code button "Add to cart"} → the “Add to cart” button; {@code "Continue"} → “Continue”. */
    static String targetPhrase(String descriptor) {
        if (descriptor == null || descriptor.isBlank()) {
            return "the control";
        }
        int q = descriptor.indexOf('"');
        int last = descriptor.lastIndexOf('"');
        if (q >= 0 && last > q) {
            String name = descriptor.substring(q + 1, last);
            String role = q > 0 ? descriptor.substring(0, q).trim() : "";
            String noun = switch (role) {
                case "button" -> "button";
                case "link" -> "link";
                case "textbox" -> "field";
                case "combobox" -> "dropdown";
                case "checkbox" -> "checkbox";
                default -> null;
            };
            if (name.contains("\" / \"") || descriptor.contains("\", \"")) {
                return descriptor.replace("\"", "”").replaceAll("(^|\\s)”", "$1“");
            }
            return noun == null ? "“" + name + "”" : "the “" + name + "” " + noun;
        }
        if (descriptor.contains("no accessible name")) {
            return "an unlabelled " + descriptor.split(" ")[0];
        }
        return descriptor;
    }

    // ---------------------------------------------------------------- small helpers

    static String pageName(String key) {
        if (key == null || key.isBlank()) {
            return "this";
        }
        String s = key;
        if (key.contains("/") || key.contains(".")) {
            // External sites: "web/index.php/auth/login" → "Login" (the full path stays in the technical details).
            String last = Arrays.stream(key.split("/")).filter(seg -> !seg.isBlank()).reduce((a, b) -> b).orElse(key);
            s = last.replaceAll("\\.[A-Za-z0-9]+$", "");
            if (s.isBlank() || s.equalsIgnoreCase("index")) {
                s = "home";
            }
        }
        s = s.replace('-', ' ').replace('_', ' ').trim();
        return s.isEmpty() ? key : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String attr(String html, String name) {
        Matcher m = Pattern.compile("\\s" + Pattern.quote(name) + "\\s*=\\s*(\"([^\"]*)\"|'([^']*)')", Pattern.CASE_INSENSITIVE).matcher(html);
        if (!m.find()) {
            return null;
        }
        String v = m.group(2) != null ? m.group(2) : m.group(3);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String visibleText(String html) {
        String t = html.replaceAll("(?s)<svg.*?</svg>", " ").replaceAll("(?s)<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        return t.replace("&amp;", "&").replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'");
    }

    private static String fileName(String url) {
        if (url == null) {
            return null;
        }
        String s = url.replaceAll("[?#].*$", "");
        int slash = s.lastIndexOf('/');
        s = slash >= 0 ? s.substring(slash + 1) : s;
        int dot = s.lastIndexOf('.');
        return dot > 0 ? s.substring(0, dot) : s;
    }

    private static List<String> words(String source) {
        if (source == null) {
            return List.of();
        }
        String spaced = source.replaceAll("([a-z])([A-Z])", "$1 $2");
        return Arrays.stream(spaced.split("[^A-Za-z0-9]+")).filter(w -> !w.isBlank()).map(w -> w.toLowerCase(Locale.ROOT)).toList();
    }

    private static String joinAnd(List<String> items, int max) {
        if (items.isEmpty()) {
            return "an element";
        }
        List<String> shown = items.subList(0, Math.min(max, items.size()));
        String extra = items.size() > max ? " and " + (items.size() - max) + " more" : "";
        if (shown.size() == 1) {
            return shown.get(0) + extra;
        }
        if (!extra.isEmpty()) {
            return String.join(", ", shown) + extra;
        }
        return String.join(", ", shown.subList(0, shown.size() - 1)) + " and " + shown.get(shown.size() - 1);
    }

    /** Values such as {@code "Full name"} (stored with straight quotes) → “Full name”, “Email”. */
    private static String quoteList(List<String> values, int max) {
        // Strip storage quotes and the required-field asterisk ("Company fax *" → “Company fax”).
        List<String> q = values.stream().map(v -> v.replaceAll("^\"|\"$", "").replaceAll("\\s*\\*$", "").trim()).filter(v -> !v.isEmpty())
                .distinct().map(v -> "“" + v + "”").toList();
        if (q.isEmpty()) {
            return "";
        }
        String shown = String.join(", ", q.subList(0, Math.min(max, q.size())));
        return q.size() > max ? shown + " and " + (q.size() - max) + " more" : shown;
    }

    private static List<String> strings(Object o) {
        return list(o).stream().filter(x -> x != null).map(String::valueOf).toList();
    }

    private static List<?> list(Object o) {
        return o instanceof List<?> l ? l : List.of();
    }

    private static long num(Map<String, Object> data, String key) {
        return data != null && data.get(key) instanceof Number n ? n.longValue() : 0L;
    }

    private static String seconds(long ms) {
        double s = ms / 1000.0;
        return (s == Math.floor(s) ? String.valueOf((long) s) : String.format(Locale.ROOT, "%.1f", s)) + (s == 1 ? " second" : " seconds");
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static Object firstNonNull(Object a, Object b) {
        return a != null ? a : b;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    static String cap(String s) {
        return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String stripThe(String s) {
        return s.startsWith("the ") ? s.substring(4) : s.startsWith("a ") ? s.substring(2) : s.startsWith("an ") ? s.substring(3) : s;
    }

    private static String lowerFirst(String s) {
        return s == null || s.isEmpty() ? "" : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    private static String trimDot(String s) {
        return s == null ? "" : s.trim().replaceAll("[.\\s]+$", "");
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1).trim() + "…";
    }
}
