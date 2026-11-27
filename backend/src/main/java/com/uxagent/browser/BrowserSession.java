package com.uxagent.browser;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.ColorScheme;
import com.microsoft.playwright.options.ForcedColors;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.ReducedMotion;
import com.microsoft.playwright.options.ScreenshotType;
import com.microsoft.playwright.options.SelectOption;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.uxagent.catalog.PersonaDefinition;

/**
 * One isolated Chromium context for one run. Owns its Playwright instance (Playwright objects are not thread-safe),
 * enforces the origin allowlist on every request, dismisses dialogs, closes popups, refuses downloads.
 * Always close it (try-with-resources).
 */
public final class BrowserSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BrowserSession.class);
    private static final String OBSERVE_JS = resource("/browser/observe.js");
    private static final String KEYBOARD_JS = resource("/browser/keyboard.js");

    private final Playwright playwright;
    private final Browser browser;
    private final BrowserContext context;
    private final Page page;
    private final OriginGuard guard;
    private final Function<String, String> pageKeyResolver;
    private final Duration actionTimeout;

    private final List<String> blockedRequests = new CopyOnWriteArrayList<>();
    private final List<String> okResponses = new CopyOnWriteArrayList<>();
    private final List<String> consoleErrors = new CopyOnWriteArrayList<>();
    private final List<String> events = new CopyOnWriteArrayList<>();

    public record Options(boolean headless, Duration actionTimeout, Duration navigationTimeout) {
    }

    private volatile String lastAllowedUrl;
    private volatile String leftTargetUrl;

    /**
     * Request filter. Target-origin requests pass. Main-frame navigations are fetched with redirects disabled so every
     * redirect hop is checked against the target origin before the browser follows it. Other requests (images, fonts,
     * scripts, frames) pass only for external targets and only to public hosts; everything else is aborted and logged.
     */
    private void handleRoute(com.microsoft.playwright.Route route, OriginGuard guard, java.util.function.Predicate<String> publicHost) {
        com.microsoft.playwright.Request req = route.request();
        String url = req.url();
        boolean mainFrameNavigation = false;
        try {
            mainFrameNavigation = req.isNavigationRequest() && req.frame().parentFrame() == null;
        } catch (PlaywrightException ignored) {
            // service-worker or detached-frame requests have no frame: treat as sub-resources
        }
        if (guard.allows(url)) {
            // Local demo targets (publicHost == null) navigate normally: a document delivered through route.fulfill is treated by
            // Chromium's Private Network Access rules as public, which then blocks its own sub-resources on a private network
            // (e.g. inside Docker). Off-origin redirects there are caught by the main-frame navigation watcher instead.
            if (!mainFrameNavigation || publicHost == null) {
                route.resume();
                return;
            }
            try {
                com.microsoft.playwright.APIResponse resp = route.fetch(new com.microsoft.playwright.Route.FetchOptions().setMaxRedirects(0));
                if (resp.status() >= 300 && resp.status() < 400) {
                    String location = resp.headers().get("location");
                    String next = location == null ? null : java.net.URI.create(url).resolve(location).toString();
                    if (next != null && !guard.allows(next)) {
                        blockedRequests.add(next);
                        events.add("blocked redirect to " + next);
                        route.abort("blockedbyclient");
                        return;
                    }
                }
                route.fulfill(new com.microsoft.playwright.Route.FulfillOptions().setResponse(resp));
            } catch (RuntimeException e) {
                route.abort("failed");
            }
            return;
        }
        if (!mainFrameNavigation && publicHost != null && (url.startsWith("https://") || url.startsWith("http://"))) {
            try {
                if (publicHost.test(java.net.URI.create(url).getHost())) {
                    route.resume();
                    return;
                }
            } catch (IllegalArgumentException ignored) {
                // malformed URL: block below
            }
        }
        blockedRequests.add(url);
        route.abort("blockedbyclient");
    }

    /** True when the main frame ended up outside the target (e.g. a link or script navigated away). */
    public boolean leftTarget() {
        String url = page.url();
        return leftTargetUrl != null || url.startsWith("chrome-error:") || (!url.equals("about:blank") && !guard.allows(url));
    }

    /** Returns to the last page on the target and reports where the browser tried to go. */
    public String returnToTarget() {
        String left = leftTargetUrl != null ? leftTargetUrl : page.url();
        leftTargetUrl = null;
        if (lastAllowedUrl != null) {
            page.navigate(lastAllowedUrl);
            page.waitForLoadState(LoadState.DOMCONTENTLOADED);
        }
        return left;
    }

    private BrowserSession(PersonaDefinition persona, OriginGuard guard, Function<String, String> pageKeyResolver, Options o,
            java.util.function.Predicate<String> publicSubresourceHost) {
        this.guard = guard;
        this.pageKeyResolver = pageKeyResolver;
        this.actionTimeout = o.actionTimeout();
        this.playwright = Playwright.create();
        try {
            this.browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(o.headless()));
            var b = persona.browser();
            Browser.NewContextOptions ctx = new Browser.NewContextOptions()
                    .setViewportSize(b.viewportWidth(), b.viewportHeight())
                    .setDeviceScaleFactor(b.deviceScaleFactor())
                    .setLocale(b.locale() == null ? "en-GB" : b.locale())
                    .setReducedMotion("reduce".equals(b.reducedMotion()) ? ReducedMotion.REDUCE : ReducedMotion.NO_PREFERENCE)
                    .setForcedColors("active".equals(b.forcedColors()) ? ForcedColors.ACTIVE : ForcedColors.NONE)
                    .setColorScheme("dark".equals(b.colorScheme()) ? ColorScheme.DARK : ColorScheme.LIGHT)
                    .setAcceptDownloads(false)
                    .setServiceWorkers(ServiceWorkerPolicy.BLOCK);
            this.context = browser.newContext(ctx);
            context.setDefaultTimeout(o.actionTimeout().toMillis());
            context.setDefaultNavigationTimeout(o.navigationTimeout().toMillis());
            context.route("**/*", route -> handleRoute(route, guard, publicSubresourceHost));
            this.page = context.newPage();
            page.onFrameNavigated(frame -> {
                if (frame != page.mainFrame()) {
                    return;
                }
                String url = frame.url();
                if (guard.allows(url)) {
                    lastAllowedUrl = url;
                } else if (!url.startsWith("chrome-error:")) {
                    leftTargetUrl = url;
                }
            });
            context.onPage(p -> {
                if (p != page) {
                    events.add("popup closed: " + p.url());
                    p.close();
                }
            });
            page.onDialog(d -> {
                events.add("dialog dismissed: " + d.type());
                d.dismiss();
            });
            page.onResponse(r -> {
                if (r.status() >= 200 && r.status() < 300) {
                    okResponses.add(r.url());
                }
            });
            page.onConsoleMessage(m -> {
                if ("error".equals(m.type()) && consoleErrors.size() < 50) {
                    consoleErrors.add(m.text());
                }
            });
            page.onPageError(err -> {
                if (consoleErrors.size() < 50) {
                    consoleErrors.add("page error: " + err);
                }
            });
        } catch (RuntimeException e) {
            playwright.close();
            throw e;
        }
    }

    /** Strict session: only the target origin may be contacted (demo targets). */
    public static BrowserSession open(PersonaDefinition persona, OriginGuard guard, Function<String, String> pageKeyResolver,
            Options options) {
        return new BrowserSession(persona, guard, pageKeyResolver, options, null);
    }

    /** External-site session: navigation stays on the target origin; sub-resources only from hosts the predicate accepts. */
    public static BrowserSession open(PersonaDefinition persona, OriginGuard guard, Function<String, String> pageKeyResolver,
            Options options, java.util.function.Predicate<String> publicSubresourceHost) {
        return new BrowserSession(persona, guard, pageKeyResolver, options, publicSubresourceHost);
    }

    // ---- navigation & observation --------------------------------------------------------------------------

    public void navigate(String url) {
        if (!guard.allows(url)) {
            throw new IllegalArgumentException("URL not on the target allowlist: " + url);
        }
        com.microsoft.playwright.Response response;
        try {
            response = page.navigate(url);
        } catch (PlaywrightException e) {
            if (String.valueOf(e.getMessage()).contains("ERR_BLOCKED_BY_CLIENT")) {
                throw new IllegalStateException("The start page redirected outside the allowed site ("
                        + (blockedRequests.isEmpty() ? url : blockedRequests.get(blockedRequests.size() - 1)) + ")");
            }
            throw new IllegalStateException("The start page could not be opened: " + shortMessage(e));
        }
        page.waitForLoadState(LoadState.DOMCONTENTLOADED);
        if (leftTarget()) {
            throw new IllegalStateException("The start page redirected outside the allowed site ("
                    + (leftTargetUrl != null ? leftTargetUrl : (blockedRequests.isEmpty() ? page.url() : blockedRequests.get(blockedRequests.size() - 1))) + ")");
        }
        if (response != null && response.status() >= 400) {
            throw new IllegalStateException("The start page returned HTTP " + response.status());
        }
    }

    public PageObservation observe() {
        Object raw = withRetry(() -> page.evaluate(OBSERVE_JS, Map.of("maxElements", 80)));
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) raw;
        PageObservation o = JsonBridge.convert(map, PageObservation.class);
        return o.withPageKey(pageKeyResolver.apply(o.url()));
    }

    public byte[] screenshot() {
        return page.screenshot(new Page.ScreenshotOptions().setType(ScreenshotType.JPEG).setQuality(72));
    }

    public record FullPage(byte[] jpeg, int width, int height) {
    }

    /** Full-page evidence image plus the page size in CSS pixels (for scaling annotation boxes). */
    public FullPage fullPageScreenshot() {
        @SuppressWarnings("unchecked")
        Map<String, Object> size = (Map<String, Object>) page.evaluate(
                "() => ({w: Math.max(document.documentElement.scrollWidth, window.innerWidth), h: Math.max(document.documentElement.scrollHeight, window.innerHeight)})");
        byte[] bytes = page.screenshot(new Page.ScreenshotOptions().setType(ScreenshotType.JPEG).setQuality(70).setFullPage(true));
        return new FullPage(bytes, ((Number) size.get("w")).intValue(), ((Number) size.get("h")).intValue());
    }

    /** Page-coordinate boxes for CSS selectors (null entries for selectors that no longer match). */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> boxesFor(List<String> selectors) {
        if (selectors.isEmpty()) {
            return List.of();
        }
        try {
            return (List<Map<String, Object>>) page.evaluate("""
                    (sels) => sels.map(s => {
                      try {
                        const el = document.querySelector(s);
                        if (!el) return null;
                        const r = el.getBoundingClientRect();
                        if (r.width === 0 && r.height === 0) return null;
                        return {x: Math.round(r.x + window.scrollX), y: Math.round(r.y + window.scrollY), w: Math.round(r.width), h: Math.round(r.height)};
                      } catch (e) { return null; }
                    })""", selectors);
        } catch (PlaywrightException e) {
            return List.of();
        }
    }

    public boolean selectorPresent(String selector) {
        try {
            return page.locator(selector).count() > 0;
        } catch (PlaywrightException e) {
            return false;
        }
    }

    public String textOf(String selector) {
        try {
            Locator l = page.locator(selector).first();
            return l.count() == 0 ? null : l.innerText().trim();
        } catch (PlaywrightException e) {
            return null;
        }
    }

    public String currentUrl() {
        return page.url();
    }

    /** Raw Playwright page, for scanners that need it (axe-core). Not exposed to policies or the model. */
    public Page page() {
        return page;
    }

    public List<String> blockedRequests() {
        return Collections.unmodifiableList(blockedRequests);
    }

    public List<String> okResponses() {
        return Collections.unmodifiableList(okResponses);
    }

    public List<String> consoleErrors() {
        return Collections.unmodifiableList(consoleErrors);
    }

    public List<String> events() {
        return Collections.unmodifiableList(events);
    }

    // ---- actions ---------------------------------------------------------------------------------------------

    /**
     * Executes an already-validated action. {@code expectFeedback} makes the executor wait up to
     * {@code feedbackWaitMs} for perceivable change and report NO_EFFECT if none appears.
     */
    public ActionResult execute(Action a, PageObservation before, boolean keyboardOnly, boolean expectFeedback, int feedbackWaitMs) {
        long start = System.currentTimeMillis();
        String urlBefore = page.url();
        Set<String> linesBefore = new HashSet<>(before.textLines());
        List<Map<String, Object>> trace = List.of();
        try {
            switch (a.type()) {
                case CLICK -> locator(a.ref()).click(new Locator.ClickOptions().setTimeout(actionTimeout.toMillis()));
                case FILL -> {
                    Locator l = locator(a.ref());
                    if (keyboardOnly) {
                        if (!isFocused(l)) {
                            return ActionResult.failed("Field is not focused; keyboard-only persona cannot fill it", elapsed(start));
                        }
                        page.keyboard().press("Control+A");
                        page.keyboard().press("Backspace");
                        page.keyboard().type(a.value());
                    } else {
                        l.fill(a.value());
                    }
                }
                case SELECT -> locator(a.ref()).selectOption(new SelectOption().setLabel(a.option()));
                case CHECK -> locator(a.ref()).check();
                case PRESS_KEY -> {
                    if (a.ref() != null) {
                        Locator l = locator(a.ref());
                        if (keyboardOnly && !isFocused(l)) {
                            return ActionResult.failed("Target is not focused", elapsed(start));
                        }
                    }
                    page.keyboard().press("Space".equals(a.key()) ? " " : a.key());
                }
                case FOCUS_NEXT_UNTIL -> {
                    trace = focusUntil(a.ref(), a.maxPresses() == null ? 40 : a.maxPresses());
                    boolean reached = !trace.isEmpty() && Boolean.TRUE.equals(trace.get(trace.size() - 1).get("isTarget"));
                    if (!reached) {
                        return new ActionResult(ActionResult.Outcome.FAILED,
                                "Target not reached after " + trace.size() + " Tab presses", false, false, null, List.of(), 0,
                                trace, elapsed(start));
                    }
                }
                case SCROLL -> page.mouse().wheel(0, Math.max(200, before.viewportHeight() * 0.8));
                case NAVIGATE_BACK -> page.goBack();
                case WAIT -> page.waitForTimeout(Math.min(2000, a.waitMs() == null ? 500 : a.waitMs()));
                case ABANDON, DONE -> {
                    return ActionResult.noop();
                }
            }
        } catch (PlaywrightException e) {
            return ActionResult.failed(shortMessage(e), elapsed(start));
        }
        return settle(a, urlBefore, linesBefore, expectFeedback, feedbackWaitMs, trace, start);
    }

    private ActionResult settle(Action a, String urlBefore, Set<String> linesBefore, boolean expectFeedback, int feedbackWaitMs,
            List<Map<String, Object>> trace, long start) {
        boolean activating = a.type() == Action.Type.CLICK
                || (a.type() == Action.Type.PRESS_KEY && ("Enter".equals(a.key()) || "Space".equals(a.key())))
                || a.type() == Action.Type.NAVIGATE_BACK;
        long waitBudget = activating ? Math.max(feedbackWaitMs, 600) : 150;
        long t0 = System.currentTimeMillis();
        boolean urlChanged = false;
        List<String> newText = List.of();
        while (System.currentTimeMillis() - t0 <= waitBudget) {
            page.waitForTimeout(150);
            if (!page.url().equals(urlBefore)) {
                urlChanged = true;
                try {
                    page.waitForLoadState(LoadState.DOMCONTENTLOADED);
                } catch (PlaywrightException ignored) {
                    // navigation to a blocked origin ends in an error page; recorded via blockedRequests
                }
                break;
            }
            newText = newLines(linesBefore);
            if (!newText.isEmpty()) {
                page.waitForTimeout(150);
                newText = newLines(linesBefore);
                break;
            }
        }
        long latency = System.currentTimeMillis() - t0;
        boolean feedback = urlChanged || !newText.isEmpty();
        String kind = urlChanged ? "navigation" : (!newText.isEmpty() ? "text" : null);
        ActionResult.Outcome outcome = expectFeedback && !feedback ? ActionResult.Outcome.NO_EFFECT : ActionResult.Outcome.OK;
        return new ActionResult(outcome, outcome == ActionResult.Outcome.NO_EFFECT
                ? "No navigation and no new visible text within " + waitBudget + " ms" : null,
                urlChanged, feedback, kind, newText, feedback ? latency : 0, trace, elapsed(start));
    }

    private List<String> newLines(Set<String> before) {
        try {
            @SuppressWarnings("unchecked")
            List<String> now = (List<String>) page.evaluate(
                    "() => (document.body ? document.body.innerText : '').split('\\n').map(s => s.replace(/\\s+/g,' ').trim()).filter(Boolean).slice(0, 250)");
            List<String> added = new ArrayList<>();
            for (String l : now) {
                if (l.length() >= 3 && !before.contains(l) && added.size() < 12) {
                    added.add(l);
                }
            }
            return added;
        } catch (PlaywrightException e) {
            return List.of();
        }
    }

    private List<Map<String, Object>> focusUntil(String ref, int maxPresses) {
        List<Map<String, Object>> trace = new ArrayList<>();
        Locator target = locator(ref);
        if (isFocused(target)) {
            trace.add(Map.of("press", 0, "isTarget", true, "element", "already focused"));
            return trace;
        }
        for (int i = 1; i <= maxPresses; i++) {
            page.keyboard().press("Tab");
            @SuppressWarnings("unchecked")
            Map<String, Object> info = (Map<String, Object>) page.evaluate(KEYBOARD_JS + "\n;describeActive('" + ref + "')");
            Map<String, Object> step = new LinkedHashMap<>(info);
            step.put("press", i);
            trace.add(step);
            if (Boolean.TRUE.equals(info.get("isTarget"))) {
                break;
            }
        }
        return trace;
    }

    /** Runs the keyboard probe script (Tab traversal from the top of the page). */
    @SuppressWarnings("unchecked")
    public Map<String, Object> keyboardProbe(int maxPresses) {
        page.evaluate(KEYBOARD_JS + "\n;prepareProbe()");
        List<Map<String, Object>> stops = new ArrayList<>();
        for (int i = 1; i <= maxPresses; i++) {
            page.keyboard().press("Tab");
            Map<String, Object> s = (Map<String, Object>) page.evaluate(KEYBOARD_JS + "\n;probeStop()");
            s = new LinkedHashMap<>(s);
            s.put("press", i);
            stops.add(s);
            if (Boolean.TRUE.equals(s.get("wrapped"))) {
                break;
            }
        }
        Map<String, Object> summary = (Map<String, Object>) page.evaluate(KEYBOARD_JS + "\n;finishProbe()");
        Map<String, Object> result = new LinkedHashMap<>(summary);
        result.put("stops", stops);
        return result;
    }

    private Locator locator(String ref) {
        if (ref == null || !ref.matches("e\\d{1,4}")) {
            throw new PlaywrightException("Invalid element reference " + ref);
        }
        Locator l = page.locator("[data-uxa-ref='" + ref + "']");
        if (l.count() != 1) {
            throw new PlaywrightException("Element " + ref + " is no longer on the page");
        }
        return l;
    }

    private boolean isFocused(Locator l) {
        try {
            return Boolean.TRUE.equals(l.evaluate("e => e === document.activeElement"));
        } catch (PlaywrightException e) {
            return false;
        }
    }

    private <T> T withRetry(java.util.function.Supplier<T> s) {
        try {
            return s.get();
        } catch (PlaywrightException e) {
            // Usually "execution context was destroyed" during navigation: wait for the new document and retry once.
            page.waitForLoadState(LoadState.DOMCONTENTLOADED);
            return s.get();
        }
    }

    private static int elapsed(long start) {
        return (int) (System.currentTimeMillis() - start);
    }

    private static String shortMessage(PlaywrightException e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        int nl = m.indexOf('\n');
        m = nl > 0 ? m.substring(0, nl) : m;
        return m.length() > 300 ? m.substring(0, 300) : m;
    }

    private static String resource(String path) {
        try (InputStream in = BrowserSession.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Relative page key for a URL under a base URL: path without leading slash and ".html"; "" becomes "index". */
    public static String pageKey(String baseUrl, String url) {
        try {
            String basePath = URI.create(baseUrl).getPath();
            String path = URI.create(url).getPath();
            if (path == null) {
                return "external";
            }
            if (!OriginGuard.originOf(baseUrl).equals(OriginGuard.originOf(url))) {
                return "external";
            }
            String rel = basePath != null && path.startsWith(basePath) ? path.substring(basePath.length()) : path;
            rel = rel.replaceAll("^/+", "").replaceAll("\\.html?$", "").toLowerCase(Locale.ROOT);
            return rel.isEmpty() ? "index" : rel;
        } catch (IllegalArgumentException e) {
            return "unknown";
        }
    }

    @Override
    public void close() {
        try {
            context.close();
        } catch (RuntimeException e) {
            log.debug("context close failed", e);
        }
        try {
            browser.close();
        } catch (RuntimeException e) {
            log.debug("browser close failed", e);
        }
        playwright.close();
    }
}
