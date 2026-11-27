package com.uxagent.agent;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import com.uxagent.browser.Action;
import com.uxagent.browser.OriginGuard;
import com.uxagent.browser.PageObservation;
import com.uxagent.browser.PageObservation.Element;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.PersonaDefinition;

/**
 * The single gate every proposed action passes before it reaches the browser, whether it came from the
 * deterministic policy or from the model. Returns a rejection reason, or empty when the action is allowed.
 */
public final class ActionValidator {

    private ActionValidator() {
    }

    public static Optional<String> validate(Action a, PageObservation obs, PersonaDefinition persona, JourneyDefinition journey,
            Map<String, List<String>> data, OriginGuard guard) {
        if (a == null || a.type() == null) {
            return Optional.of("No action");
        }
        boolean keyboardOnly = persona.keyboardOnly();
        Element el = null;
        if (needsRef(a.type()) && a.ref() == null) {
            return Optional.of(a.type() + " requires an element reference");
        }
        if (a.ref() != null) {
            el = obs.element(a.ref()).orElse(null);
            if (el == null) {
                return Optional.of("Unknown element reference " + a.ref() + " (not in the current observation)");
            }
            if (!el.enabled()) {
                return Optional.of("Element " + a.ref() + " is disabled");
            }
            Optional<String> forbidden = forbiddenName(el, journey);
            if (forbidden.isPresent()) {
                return forbidden;
            }
            if (el.href() != null && !el.href().startsWith("#") && !el.href().startsWith("javascript:")) {
                String abs = resolve(obs.url(), el.href());
                if (abs != null && !guard.allows(abs) && (a.type() == Action.Type.CLICK || a.type() == Action.Type.PRESS_KEY)) {
                    return Optional.of("Link target " + abs + " is outside the allowed origins");
                }
            }
        }
        switch (a.type()) {
            case CLICK, CHECK -> {
                if (keyboardOnly) {
                    return Optional.of("Keyboard-only persona cannot use pointer actions (" + a.type() + ")");
                }
                if (a.type() == Action.Type.CHECK && !("checkbox".equals(el.type()) || "radio".equals(el.type()))) {
                    return Optional.of("CHECK is only valid on checkboxes and radio buttons");
                }
            }
            case FILL -> {
                if (!el.isTextEntry()) {
                    return Optional.of("FILL is only valid on text inputs and text areas");
                }
                if ("file".equals(el.type())) {
                    return Optional.of("File inputs are not allowed");
                }
                if (keyboardOnly && !el.focused()) {
                    return Optional.of("Keyboard-only persona can only type into the focused field");
                }
                if (a.value() == null || a.value().length() > 200) {
                    return Optional.of("FILL value missing or longer than 200 characters");
                }
                if (!allowedValue(a, journey, data)) {
                    return Optional.of("FILL value must come from the journey's synthetic test data");
                }
            }
            case SELECT -> {
                if (!"select".equals(el.tag())) {
                    return Optional.of("SELECT is only valid on select elements");
                }
                if (el.options() == null || !el.options().contains(a.option())) {
                    return Optional.of("Option '" + a.option() + "' does not exist on " + a.ref());
                }
                if (keyboardOnly && !el.focused()) {
                    return Optional.of("Keyboard-only persona can only change the focused field");
                }
            }
            case PRESS_KEY -> {
                if (a.key() == null || !Action.ALLOWED_KEYS.contains(a.key())) {
                    return Optional.of("Key '" + a.key() + "' is not allowed");
                }
            }
            case FOCUS_NEXT_UNTIL -> {
                int max = a.maxPresses() == null ? 0 : a.maxPresses();
                if (max < 1 || max > Math.max(1, persona.behaviour().maxTabPresses())) {
                    return Optional.of("maxPresses must be 1.." + persona.behaviour().maxTabPresses());
                }
            }
            case WAIT -> {
                if (a.waitMs() != null && (a.waitMs() < 0 || a.waitMs() > 2000)) {
                    return Optional.of("WAIT must be at most 2000 ms");
                }
            }
            case SCROLL, NAVIGATE_BACK, ABANDON, DONE -> {
                // no arguments to check
            }
        }
        return Optional.empty();
    }

    /** Controls whose activation could have real consequences on a live site. Never activated on external targets. */
    static final Pattern IRREVERSIBLE = Pattern.compile(
            "(?i)\\b(place (your |my )?order|buy now|pay( now)?|purchase|complete (purchase|order|payment)|confirm (order|payment|purchase)"
                    + "|submit (order|payment)|delete|remove (account|all|item)|close (my )?account|deactivate|unsubscribe|transfer|send money"
                    + "|donate|subscribe|sign up|register|log ?out|sign ?out)\\b");
    static final Pattern SENSITIVE_FIELD = Pattern.compile("(?i)(password|passcode|pin\\b|card|cvv|cvc|iban|account number|sort code|ssn|social security|passport)");

    /**
     * Extra rules for tester-entered (external, real) websites: no irreversible actions, no passwords or payment data,
     * no file inputs. Applied on top of {@link #validate}.
     */
    public static Optional<String> externalRestrictions(Action a, PageObservation obs) {
        if (a.ref() == null) {
            return Optional.empty();
        }
        Element el = obs.element(a.ref()).orElse(null);
        if (el == null) {
            return Optional.empty();
        }
        String hay = String.join(" ", el.name() == null ? "" : el.name(), el.text() == null ? "" : el.text());
        if ((a.type() == Action.Type.CLICK || a.type() == Action.Type.PRESS_KEY) && IRREVERSIBLE.matcher(hay).find()) {
            return Optional.of("\"" + el.name() + "\" could trigger a real action on a live site (order, payment, deletion, sign-up or sign-out) and is never activated");
        }
        if (a.type() == Action.Type.FILL || a.type() == Action.Type.SELECT) {
            String field = String.join(" ", el.matchText(), el.type() == null ? "" : el.type());
            if ("password".equals(el.type()) || SENSITIVE_FIELD.matcher(field).find()) {
                return Optional.of("Passwords and payment or identity fields are never filled on external sites");
            }
        }
        if ("file".equals(el.type())) {
            return Optional.of("File uploads are not allowed");
        }
        return Optional.empty();
    }

    static boolean needsRef(Action.Type t) {
        return t == Action.Type.CLICK || t == Action.Type.FILL || t == Action.Type.SELECT || t == Action.Type.CHECK
                || t == Action.Type.FOCUS_NEXT_UNTIL;
    }

    static Optional<String> forbiddenName(Element el, JourneyDefinition journey) {
        if (journey.forbiddenNamePatterns() == null) {
            return Optional.empty();
        }
        String hay = (el.name() == null ? "" : el.name()) + " " + (el.text() == null ? "" : el.text());
        for (String p : journey.forbiddenNamePatterns()) {
            if (Pattern.compile(p).matcher(hay).find()) {
                return Optional.of("Control \"" + el.name() + "\" matches a forbidden pattern and is never activated");
            }
        }
        return Optional.empty();
    }

    private static boolean allowedValue(Action a, JourneyDefinition journey, Map<String, List<String>> data) {
        if (a.value().equals(journey.fillerText())) {
            return true;
        }
        if (a.dataKey() == null) {
            return false;
        }
        List<String> values = data.get(a.dataKey());
        return values != null && values.contains(a.value());
    }

    static String resolve(String base, String href) {
        try {
            return java.net.URI.create(base).resolve(href).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Convenience used by tests and the AI path: is this origin allowed at all. */
    static boolean originAllowed(OriginGuard guard, String url) {
        return guard.allows(url);
    }
}
