package com.uxagent.agent;

import java.net.URI;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.uxagent.browser.Action;
import com.uxagent.browser.ActionResult;
import com.uxagent.browser.PageObservation.Element;

/**
 * Bounded, deterministic exploration of a website: follows same-site links (never buttons or forms) until the page
 * limit is reached, so every visited page gets the arrival checks (axe-core, labels, keyboard probe, language lens).
 * It never submits forms, never activates restricted controls and never leaves the target origin.
 */
public class ExplorePolicy implements ActionPolicy {

    static final Pattern SKIP_LINK = Pattern.compile(
            "(?i)(log ?out|sign ?out|log ?in|sign ?in|register|sign up|delete|unsubscribe|cart/add|add[-_ ]to|checkout|download|print|share)");
    static final Pattern SKIP_HREF = Pattern.compile("(?i)(^#|^mailto:|^tel:|^javascript:|\\.(pdf|zip|docx?|xlsx?|pptx?|exe|dmg|apk|mp4|mp3)(\\?|$))");

    private final int maxPages;
    private final Set<String> visited = new HashSet<>();
    private final Set<String> tried = new HashSet<>();
    private int backtracks;

    public ExplorePolicy(int maxPages) {
        this.maxPages = Math.max(1, Math.min(40, maxPages));
    }

    @Override
    public String label() {
        return "Explore (deterministic, links only)";
    }

    @Override
    public Decision decide(RunContext ctx) {
        visited.add(normalize(ctx.observation.url()));
        if (visited.size() >= maxPages) {
            return done("Explored " + visited.size() + " page(s); page limit reached.");
        }
        Element next = null;
        for (Element e : ctx.observation.elements()) {
            if (!"link".equals(e.role()) || e.href() == null || !e.visible() || !e.enabled()) {
                continue;
            }
            if (SKIP_HREF.matcher(e.href().trim()).find()) {
                continue;
            }
            String abs = ActionValidator.resolve(ctx.observation.url(), e.href());
            if (abs == null || !ctx.guard.allows(abs)) {
                continue;
            }
            String norm = normalize(abs);
            String hay = (e.name() == null ? "" : e.name()) + " " + e.href();
            if (visited.contains(norm) || tried.contains(norm) || SKIP_LINK.matcher(hay).find()
                    || ActionValidator.forbiddenName(e, ctx.journey).isPresent()) {
                continue;
            }
            next = e;
            break;
        }
        if (next == null) {
            if (backtracks < 3 && ctx.history.size() > 1) {
                backtracks++;
                return new Decision(Action.back(), Decision.SCRIPTED, "No unvisited links on this page; goes back.", "TEMPLATE", null,
                        false, false, null, Map.of());
            }
            return done("Explored " + visited.size() + " page(s); no further same-site links to follow.");
        }
        tried.add(normalize(ActionValidator.resolve(ctx.observation.url(), next.href())));
        Map<String, Object> meta = new LinkedHashMap<>(Map.of("candidateName", String.valueOf(next.name())));
        String why = ctx.persona.name() + " explores the site: opens " + next.descriptor();
        if (ctx.persona.keyboardOnly()) {
            if (!next.focused()) {
                return new Decision(Action.focusUntil(next.ref(), ctx.persona.behaviour().maxTabPresses()), Decision.SCRIPTED,
                        why + ". Presses Tab until it has focus.", "TEMPLATE", null, false, false, next.descriptor(), meta);
            }
            return new Decision(Action.pressOn(next.ref(), "Enter"), Decision.SCRIPTED, why + " with Enter.", "TEMPLATE", null, true, true,
                    next.descriptor(), meta);
        }
        return new Decision(Action.click(next.ref()), Decision.SCRIPTED, why + ".", "TEMPLATE", null, true, true, next.descriptor(), meta);
    }

    @Override
    public void onResult(Decision decision, ActionResult result, RunContext ctx) {
        // Exploration state is driven by visited URLs; nothing else to track.
    }

    private static Decision done(String reason) {
        return new Decision(new Action(Action.Type.DONE, null, null, null, null, null, null, null, reason), Decision.SCRIPTED, reason,
                "TEMPLATE", null, false, false, null, Map.of());
    }

    static String normalize(String url) {
        try {
            URI u = URI.create(url);
            String path = u.getPath() == null || u.getPath().isEmpty() ? "/" : u.getPath();
            return u.getScheme() + "://" + u.getHost() + (u.getPort() == -1 ? "" : ":" + u.getPort()) + path.replaceAll("/+$", "/")
                    + (u.getQuery() == null ? "" : "?" + u.getQuery());
        } catch (RuntimeException e) {
            return url;
        }
    }
}
