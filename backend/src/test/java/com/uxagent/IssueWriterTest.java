package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.uxagent.findings.IssueWriter;
import com.uxagent.findings.IssueWriter.IssueText;
import com.uxagent.findings.IssueWriter.Obs;

/** Plain-language issue text: tone, structure and the separation of technical details. */
class IssueWriterTest {

    static final List<String> JARGON = List.of("axe", "aria", "wcag", "role=", "<label", "selector", "css", "dom", "html", "landmark",
            "focus-visible", "tabindex", " ms)", "fr-0", "kbd-");

    static Obs axeObs(String rule, String page, String html, String target) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("ruleId", rule);
        d.put("impact", "critical");
        d.put("help", "Buttons must have discernible text");
        d.put("nodes", List.of(Map.of("html", html)));
        d.put("normalizedTargets", List.of(target));
        return new Obs("AXE:" + rule, page, target, "axe summary", d, "first-time-cautious");
    }

    @Test
    void referenceExamplePromotionCloseButton() {
        List<Obs> obs = new ArrayList<>();
        for (String page : List.of("index", "product", "cart", "checkout", "review", "confirmation")) {
            obs.add(axeObs("button-name", page, "<button class=\"banner-close\" type=\"button\"><svg aria-hidden=\"true\"></svg></button>",
                    "button.banner-close"));
        }
        IssueText t = IssueWriter.write("AXE:button-name", obs, "Purchase a product", null, List.of("4.1.2"));
        assertThat(t.title()).isEqualTo("Close button on the banner has no name for screen readers");
        assertThat(t.whatHappened()).isEqualTo("The close button on the banner does not have a name that screen readers can recognise."
                + " This issue was found on 6 pages.");
        assertThat(t.whyItMatters()).contains("screen readers").contains("what the close button on the banner does");
        assertThat(t.expectedBehaviour()).startsWith("The close button on the banner should be easy to identify");
        assertThat(t.technicalDetails())
                .contains("Rule: button-name (axe-core, impact critical) failed")
                .contains("Affected element: button.banner-close")
                .contains("Pages: Index, Product, Cart, Checkout, Review, Confirmation")
                .contains("WCAG: 4.1.2");
    }

    @Test
    void elementsAreNamedFromWhatTheUserSees() {
        assertThat(text("link-name", "<a class=\"cart-link\" href=\"cart.html\">").whatHappened()).startsWith("The cart link does not have a name");
        assertThat(text("image-alt", "<img src=\"assets/img/mug.svg\" width=\"240\">").whatHappened()).startsWith("The mug image has no text description");
        assertThat(text("select-name", "<select id=\"f-country\" name=\"country\">").whatHappened()).startsWith("The country dropdown has no label");
        assertThat(text("color-contrast", "<p class=\"note\">Free returns within 30 days.</p>").whatHappened())
                .startsWith("The text “Free returns within 30 days.” is too faint");
        assertThat(text("html-has-lang", "<html data-variant=\"A\">").whatHappened())
                .isEqualTo("The Checkout page does not say which language it is written in.");
    }

    @Test
    void usabilityIssuesUseTheRecordedEvidence() {
        Obs feedback = new Obs("FR-02", "product", "button \"Add to cart\"", "No visible feedback …",
                Map.of("waitedMs", 3000), "low-vision-keyboard");
        IssueText t = IssueWriter.write("FR-02", List.of(feedback), "Purchase a product", null, List.of());
        assertThat(t.title()).isEqualTo("No confirmation after clicking the “Add to cart” button");
        assertThat(t.whatHappened()).contains("After clicking the “Add to cart” button on the Product page, nothing on the page changed")
                .contains("waited up to 3 seconds");
        assertThat(t.technicalDetails()).contains("Rule: FR-02").contains("button \"Add to cart\"").contains("[low-vision-keyboard]");

        Obs error = new Obs("FR-04", "checkout", "form on checkout", "Validation message …",
                Map.of("messages", List.of("Invalid input"), "associatedWithField", false), "impatient-power-user");
        assertThat(IssueWriter.write("FR-04", List.of(error), null, null, List.of()).whatHappened())
                .contains("it shows “Invalid input”").contains("does not say which field is wrong");

        Obs unreachable = new Obs("KBD-UNREACHABLE", "cart", "div \"Have a promo code?\"", "Looks clickable …",
                Map.of("blocking", false), "low-vision-keyboard");
        IssueText k = IssueWriter.write("KBD-UNREACHABLE", List.of(unreachable), null, null, List.of("2.1.1"));
        assertThat(k.title()).isEqualTo("“Have a promo code?” cannot be used with the keyboard");
        assertThat(k.whatHappened()).isEqualTo("“Have a promo code?” looks clickable, but it cannot be reached with the Tab key on the Cart page.");
    }

    @Test
    void everyRuleProducesPlainTextWithoutJargonAndKeepsDetailsSeparate() {
        Map<String, Obs> cases = new LinkedHashMap<>();
        cases.put("FR-01", new Obs("FR-01", "cart", "button \"Pay\"", "s", Map.of(), "p"));
        cases.put("FR-03", new Obs("FR-03", "checkout", "form on checkout", "s", Map.of("attempt", 2, "messages", List.of("Invalid input")), "p"));
        cases.put("A11Y-PLACEHOLDER-LABEL", new Obs("A11Y-PLACEHOLDER-LABEL", "checkout", "page checkout", "s",
                Map.of("fields", List.of("\"Full name\"", "\"Email\"")), "p"));
        cases.put("FR-06", new Obs("FR-06", "cart", "\"Continue\"", "s", Map.of("expectedPage", "checkout", "actualPage", "index"), "p"));
        cases.put("FR-07", new Obs("FR-07", "checkout", "\"Company fax *\"", "s", Map.of("fields", List.of("\"Company fax *\"")), "p"));
        cases.put("FR-08", new Obs("FR-08", "cart", "\"Continue\" / \"Proceed\"", "s", Map.of("candidates", List.of("\"Continue\"", "\"Proceed\"")), "p"));
        cases.put("FR-10", new Obs("FR-10", null, "journey purchase", "s", Map.of("detail", "No known next step toward the goal on page 'index'."), "p"));
        cases.put("FR-11", new Obs("FR-11", "confirmation", "order-quantity", "s",
                Map.of("description", "Exactly one bottle was ordered", "expected", "1", "actual", "2"), "p"));
        cases.put("KBD-FOCUS-NOT-VISIBLE", new Obs("KBD-FOCUS-NOT-VISIBLE", "product", "page product", "s",
                Map.of("elements", List.of(Map.of("name", "Add to cart"))), "p"));
        cases.put("KBD-REFLOW", new Obs("KBD-REFLOW", "product", "page product", "s", Map.of(), "p"));
        cases.put("KBD-TRAP", new Obs("KBD-TRAP", "product", "page product", "s", Map.of(), "p"));
        cases.put("TRUST-MISSING-TOTAL", new Obs("TRUST-MISSING-TOTAL", "review", "button \"Submit\"", "s", Map.of(), "p"));
        cases.put("LANG-UNCLEAR-WORDING", new Obs("LANG-UNCLEAR-WORDING", "cart", "page cart", "s",
                Map.of("hits", List.of(Map.of("term", "Qty"))), "p"));
        cases.put("AI-NOTE", new Obs("AI-NOTE", "cart", "\"Proceed\"", "s", Map.of("quote", "Proceed", "explanation", "The label is vague"), "p"));
        cases.forEach((rule, o) -> {
            IssueText t = IssueWriter.write(rule, List.of(o), "Purchase a product", rule.equals("FR-11") ? "Order has too many items" : null, List.of());
            for (String plain : List.of(t.title(), t.whatHappened(), t.whyItMatters(), t.expectedBehaviour())) {
                assertThat(plain).as(rule).isNotBlank();
                JARGON.forEach(j -> assertThat(plain.toLowerCase()).as(rule + " should avoid '" + j + "': " + plain).doesNotContain(j));
            }
            assertThat(t.technicalDetails()).as(rule).startsWith("Rule: " + rule);
        });
    }

    @Test
    void severalElementsExternalPagesAndEdgeWordingReadNaturally() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("ruleId", "link-name");
        d.put("nodes", List.of(Map.of("html", "<a href=\"#\"></a>"), Map.of("html", "<a class=\"social-link\" href=\"https://example.com/acme\">")));
        d.put("normalizedTargets", List.of("a", "a.social-link"));
        IssueText links = IssueWriter.write("AXE:link-name", List.of(new Obs("AXE:link-name", "web/index.php/auth/login", "a", "s", d, "p")),
                null, null, List.of());
        assertThat(links.title()).isEqualTo("2 links have no name for screen readers");
        assertThat(links.whatHappened()).startsWith("The social acme link and a link without a name do not have a name")
                .contains("on the Login page");
        assertThat(links.technicalDetails()).contains("Pages: web/index.php/auth/login");

        IssueText oneLabel = IssueWriter.write("FR-08", List.of(new Obs("FR-08", "review", "\"Submit\"", "s",
                Map.of("candidates", List.of("\"Submit\"")), "p")), null, null, List.of());
        assertThat(oneLabel.whatHappened()).isEqualTo("On the Review page, the label “Submit” does not say clearly what will happen.");

        IssueText total = IssueWriter.write("TRUST-MISSING-TOTAL", List.of(new Obs("TRUST-MISSING-TOTAL", "review", "button \"Submit\"", "s",
                Map.of(), "p")), null, null, List.of());
        assertThat(total.whatHappened()).startsWith("The order total is not shown before the final step (the “Submit” button on the Review page)");

        IssueText fields = IssueWriter.write("FR-07", List.of(new Obs("FR-07", "checkout", "x", "s",
                Map.of("fields", List.of("\"Company fax *\"", "\"referral\"")), "p")), null, null, List.of());
        assertThat(fields.whatHappened()).endsWith("not needed to complete the task: “Company fax”, “referral”.");
    }

    static IssueText text(String rule, String html) {
        return IssueWriter.write("AXE:" + rule, List.of(axeObs(rule, "checkout", html, "x")), null, null, List.of());
    }
}
