package com.uxagent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.uxagent.TestData;
import com.uxagent.browser.Action;
import com.uxagent.browser.OriginGuard;
import com.uxagent.browser.PageObservation;

class ActionValidatorTest {

    private final OriginGuard guard = new OriginGuard(List.of("http://localhost:8081"));
    private final Map<String, List<String>> data = Map.of("email", List.of("a@example.test"));
    private final PageObservation page = TestData.page("checkout", List.of(
            TestData.el("e1", "button", "button", "Continue"),
            TestData.element("e2", "input", "textbox", "Email", "email", null, false),
            TestData.element("e3", "input", "textbox", "Phone", "tel", null, true),
            TestData.el("e4", "select", "combobox", "Colour"),
            TestData.element("e5", "a", "link", "Follow us", null, "https://social.example.com/x", false),
            TestData.element("e6", "a", "link", "Elsewhere", null, "https://evil.example.com/", false),
            TestData.el("e7", "button", "button", "Delete account")));

    private java.util.Optional<String> check(Action a, boolean keyboard) {
        return ActionValidator.validate(a, page, TestData.persona(keyboard), TestData.journey(), data, guard);
    }

    @Test
    void allowsAClickOnAKnownElement() {
        assertThat(check(Action.click("e1"), false)).isEmpty();
    }

    @Test
    void rejectsUnknownReferences() {
        assertThat(check(Action.click("e99"), false)).get().asString().contains("Unknown element");
    }

    @Test
    void keyboardOnlyPersonaCannotClick() {
        assertThat(check(Action.click("e1"), true)).get().asString().contains("Keyboard-only");
    }

    @Test
    void keyboardOnlyPersonaCanOnlyTypeIntoFocusedField() {
        assertThat(check(Action.fill("e2", "email", "a@example.test"), true)).get().asString().contains("focused");
        assertThat(check(Action.fill("e3", "email", "a@example.test"), true)).isEmpty();
    }

    @Test
    void fillValuesMustComeFromSyntheticTestData() {
        assertThat(check(Action.fill("e2", "email", "real.person@gmail.com"), false)).get().asString().contains("synthetic");
        assertThat(check(Action.fill("e2", null, "anything"), false)).isPresent();
        assertThat(check(Action.fill("e2", "email", "a@example.test"), false)).isEmpty();
        assertThat(check(Action.fill("e2", null, "N/A"), false)).isEmpty();
    }

    @Test
    void selectMustUseAnExistingOption() {
        assertThat(check(Action.select("e4", null, "Green"), false)).get().asString().contains("does not exist");
        assertThat(check(Action.select("e4", null, "Red"), false)).isEmpty();
    }

    @Test
    void forbiddenControlsAreNeverActivated() {
        assertThat(check(Action.click("e7"), false)).get().asString().contains("forbidden");
        assertThat(check(Action.click("e5"), false)).get().asString().contains("forbidden");
    }

    @Test
    void linksToOtherOriginsAreRejected() {
        assertThat(check(Action.click("e6"), false)).get().asString().contains("outside the allowed origins");
    }

    @Test
    void onlyAllowlistedKeysMayBePressed() {
        assertThat(check(Action.press("Control+W"), false)).isPresent();
        assertThat(check(Action.press("Tab"), false)).isEmpty();
    }

    @Test
    void focusMacroIsBoundedByThePersona() {
        assertThat(check(Action.focusUntil("e1", 500), true)).isPresent();
        assertThat(check(Action.focusUntil("e1", 10), true)).isEmpty();
    }
}
