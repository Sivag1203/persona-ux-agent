package com.uxagent;

import java.util.List;
import java.util.Map;

import com.uxagent.browser.PageObservation;
import com.uxagent.browser.PageObservation.Element;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.PersonaDefinition;

/** Builders for unit tests. */
public final class TestData {

    private TestData() {
    }

    public static PersonaDefinition persona(boolean keyboardOnly) {
        return new PersonaDefinition("test-persona", 1, "Tess", "Tester", "summary", "goal", "context",
                new PersonaDefinition.BrowserSettings(1280, 800, 1, "no-preference", "none", "light", "en-GB", "100%"),
                new PersonaDefinition.InputSettings(keyboardOnly),
                new PersonaDefinition.Behaviour(30, 2, 1000, 40, false, false, false, false, false, "best-match", 3, 0),
                List.of("trait"), List.of(), List.of(), List.of());
    }

    public static JourneyDefinition journey() {
        return new JourneyDefinition("test-journey", 1, "Test", "Buy a thing", "desc", "index.html", true,
                Map.of("email", List.of("a@example.test"), "phone", List.of("555-0100", "555-555-0100")),
                Map.of("email", "(?i)e-?mail", "phone", "(?i)phone"), List.of("email", "phone"), "N/A",
                List.of("(?i)delete|follow us"), null,
                List.of(new JourneyDefinition.Milestone("M1", "Done", new JourneyDefinition.Predicate("done", null, null, null, null, null))),
                new JourneyDefinition.Predicate("done", null, null, null, null, null), List.of(), List.of(), "scripted", null, null, null);
    }

    public static Element el(String ref, String tag, String role, String name) {
        return element(ref, tag, role, name, null, null, false);
    }

    public static Element element(String ref, String tag, String role, String name, String type, String href, boolean focused) {
        return new Element(ref, tag, role, name, "content", type, null, null, null, null, href, name, true, true, focused, false, false,
                null, false, null, "select".equals(tag) ? List.of("Choose", "Red", "Blue") : null, "form", 10, 10, 100, 30, true,
                true, null, false);
    }

    public static PageObservation page(String pageKey, List<Element> elements, String... text) {
        return new PageObservation("http://localhost:8081/a/" + pageKey + ".html", pageKey, elements, List.of(text), List.of(),
                List.of(), 1280, 800, 1280, 1280, 0, 0, "en", pageKey);
    }
}
