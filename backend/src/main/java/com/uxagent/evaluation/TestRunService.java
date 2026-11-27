package com.uxagent.evaluation;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.uxagent.ai.ModelGateway;
import com.uxagent.catalog.CatalogService;
import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.catalog.PersonaDefinition;
import com.uxagent.common.ApiErrors;
import com.uxagent.config.AiProperties;
import com.uxagent.evaluation.EvaluationStore.Evaluation;
import com.uxagent.target.TargetPolicy;
import com.uxagent.target.TargetService;
import com.uxagent.target.TargetService.TargetVersion;

/**
 * "New UX test run": resolves the target (registered app or a tester-entered website), the journey (saved, ad-hoc goal
 * or exploration) and personas, runs the pre-flight checks, and starts the evaluation. Nothing starts unless every
 * check passes.
 */
@Service
public class TestRunService {

    public record TestRunRequest(String name, Long targetId, String url, String startPath, String mode, String journeyKey, String goal,
            String successUrlContains, String successText, List<String> personaKeys, String decisionMode) {
    }

    public record Check(String name, boolean ok, String message) {
    }

    public record Preflight(boolean ok, List<Check> checks, TargetVersion target) {
    }

    /** Irreversible or account-changing controls; merged into every journey used on an external site. */
    static final List<String> EXTERNAL_FORBIDDEN = List.of(
            "(?i)\\b(place (your |my )?order|buy now|pay( now)?|purchase|confirm (order|payment|purchase)|delete|remove account|close account"
                    + "|unsubscribe|transfer|send money|donate|subscribe|sign up|register|log ?out|sign ?out)\\b");

    private record Resolved(TargetVersion target, List<JourneyDefinition> journeys, List<PersonaDefinition> personas, String mode) {
    }

    private final TargetPolicy policy;
    private final TargetService targets;
    private final CatalogService catalog;
    private final EvaluationService evaluations;
    private final ModelGateway gateway;
    private final AiProperties aiProps;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public TestRunService(TargetPolicy policy, TargetService targets, CatalogService catalog, EvaluationService evaluations,
            ModelGateway gateway, AiProperties aiProps) {
        this.policy = policy;
        this.targets = targets;
        this.catalog = catalog;
        this.evaluations = evaluations;
        this.gateway = gateway;
        this.aiProps = aiProps;
    }

    public Preflight preflight(TestRunRequest req, String user) {
        List<Check> checks = new ArrayList<>();
        Resolved r;
        try {
            r = resolve(req, user, checks, false);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            checks.add(new Check("request", false, e.getReason()));
            return new Preflight(false, checks, null);
        }
        if (r == null) {
            return new Preflight(false, checks, null);
        }
        return new Preflight(checks.stream().allMatch(Check::ok), checks, r.target());
    }

    public Evaluation start(TestRunRequest req, String user) {
        List<Check> checks = new ArrayList<>();
        Resolved r = resolve(req, user, checks, true);
        List<String> failed = checks.stream().filter(c -> !c.ok()).map(Check::message).toList();
        if (r == null || !failed.isEmpty()) {
            throw ApiErrors.badRequest(String.join(" ", failed));
        }
        return evaluations.createFromDefinitions(r.target(), r.journeys(), r.personas(), r.mode(), req.name());
    }

    private Resolved resolve(TestRunRequest req, String user, List<Check> checks, boolean createTarget) {
        // 1. Target
        TargetVersion target;
        if (req.url() != null && !req.url().isBlank()) {
            TargetPolicy.Decision d = policy.check(req.url());
            checks.add(new Check("url", d.allowed(), d.allowed() ? "Address allowed: " + d.reason() : d.reason()));
            if (!d.allowed()) {
                return null;
            }
            if (d.local()) {
                String base = d.origin() + "/";
                target = targets.findByBaseUrl(base).orElse(null);
                if (target == null) {
                    target = createTarget ? targets.create("Local site " + URI.create(base).getHost(), "Local", base, false) : null;
                }
            } else {
                target = createTarget ? targets.findOrCreateExternal(d.origin(), user) : targets.findByBaseUrl(d.origin() + "/").orElse(null);
            }
            if (target == null) {
                // Preflight for a new website: describe it without persisting anything.
                target = new TargetVersion(0, URI.create(d.origin()).getHost(), "Website", d.origin() + "/", List.of(d.origin()), false,
                        d.local() ? "DEMO" : "EXTERNAL", null);
            }
            checks.add(reachable(target, req.startPath()));
        } else if (req.targetId() != null) {
            target = targets.get(req.targetId());
            checks.add(new Check("target", true, "Target: " + target.appName() + " — " + target.versionLabel()));
        } else {
            checks.add(new Check("target", false, "Choose a registered app or enter a website address."));
            return null;
        }

        // 2. Journey
        String mode = req.mode() == null ? "journey" : req.mode().trim().toLowerCase();
        JourneyDefinition journey;
        if (mode.equals("explore")) {
            journey = catalog.journeyEntry("explore").map(CatalogService.Entry::definition)
                    .orElseThrow(() -> ApiErrors.badRequest("The built-in exploration journey is missing"));
        } else if (req.journeyKey() != null && !req.journeyKey().isBlank()) {
            var entry = catalog.journeyEntry(req.journeyKey()).orElse(null);
            if (entry == null || !entry.active()) {
                checks.add(new Check("journey", false, "Journey '" + req.journeyKey() + "' does not exist or is inactive."));
                return null;
            }
            journey = entry.definition();
        } else if (req.goal() != null && !req.goal().isBlank()) {
            journey = adHocGoal(req);
        } else {
            checks.add(new Check("journey", false, "Choose a journey, describe a goal, or choose Explore."));
            return null;
        }
        journey = toGoalJourney(journey);
        if (req.startPath() != null && !req.startPath().isBlank()) {
            journey = withStartPath(journey, req.startPath().trim());
        }
        if (target.external()) {
            journey = withExternalRestrictions(journey);
        }
        checks.add(new Check("journey", true, "Journey: " + journey.name()));

        // 3. Personas
        List<PersonaDefinition> personas = new ArrayList<>();
        for (String key : req.personaKeys() == null ? List.<String>of() : req.personaKeys()) {
            var e = catalog.personaEntry(key).orElse(null);
            if (e == null || !e.active()) {
                checks.add(new Check("persona", false, "Persona '" + key + "' does not exist or is inactive."));
            } else {
                personas.add(e.definition());
            }
        }
        if (personas.isEmpty()) {
            checks.add(new Check("personas", false, "Choose at least one active persona."));
        } else {
            checks.add(new Check("personas", true, personas.size() + " persona(s): " + String.join(", ", personas.stream().map(PersonaDefinition::name).toList())));
        }

        // 4. Decision mode / AI
        String decision = req.decisionMode() == null ? AiProperties.MODE_SCRIPTED : req.decisionMode().trim().toLowerCase();
        if (journey.goalJourney()) {
            decision = AiProperties.MODE_AI_GUIDED;
        }
        if (AiProperties.MODE_AI_GUIDED.equals(decision)) {
            String why = gateway.unavailableReason();
            if (journey.goalJourney()) {
                checks.add(new Check("ai", why == null, why == null ? "AI assistant available for the goal journey." : "Goal journeys need the AI assistant: " + why));
            } else {
                checks.add(new Check("ai", true, why == null ? "AI assistant available." : "AI assistant unavailable (" + why + "); unclear choices will use deterministic rules."));
            }
        } else {
            checks.add(new Check("ai", true, "Deterministic rules only (no AI)."));
        }
        for (String p : evaluations.configurationProblems(target, List.of(journey), personas, decision)) {
            checks.add(new Check("config", false, p));
        }
        return new Resolved(target, List.of(journey), personas, decision);
    }

    private Check reachable(TargetVersion target, String startPath) {
        String url;
        try {
            url = com.uxagent.agent.RunExecutor.startUrl(target.baseUrl(), startPath);
        } catch (IllegalArgumentException e) {
            return new Check("reachable", false, "The start page must be on the same site.");
        }
        try {
            for (int hop = 0; hop < 4; hop++) {
                HttpResponse<Void> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).GET()
                        .header("User-Agent", "Mozilla/5.0 (UX test agent preflight)").build(), HttpResponse.BodyHandlers.discarding());
                if (r.statusCode() >= 300 && r.statusCode() < 400) {
                    String loc = r.headers().firstValue("location").orElse(null);
                    if (loc == null) {
                        break;
                    }
                    String next = URI.create(url).resolve(loc).toString();
                    if (!com.uxagent.browser.OriginGuard.originOf(next).equals(com.uxagent.browser.OriginGuard.originOf(url))) {
                        return new Check("reachable", false, "The site redirects to a different site (" + com.uxagent.browser.OriginGuard.originOf(next)
                                + "). Enter that address instead.");
                    }
                    url = next;
                    continue;
                }
                if (r.statusCode() == 401 || r.statusCode() == 403) {
                    return new Check("reachable", false, "The site refused access (HTTP " + r.statusCode() + "). Sites that need sign-in or block automation are not supported.");
                }
                if (r.statusCode() >= 400) {
                    return new Check("reachable", false, "The start page returned HTTP " + r.statusCode() + ".");
                }
                return new Check("reachable", true, "Start page reachable (HTTP " + r.statusCode() + ").");
            }
            return new Check("reachable", false, "Too many redirects.");
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new Check("reachable", false, "The start page could not be reached (" + e.getClass().getSimpleName() + ").");
        }
    }

    static JourneyDefinition adHocGoal(TestRunRequest req) {
        String goal = req.goal().trim();
        if (goal.length() > 500) {
            throw ApiErrors.badRequest("Goal is limited to 500 characters");
        }
        String name = "Goal: " + (goal.length() > 48 ? goal.substring(0, 48) + "…" : goal);
        String key = "goal-" + UUID.randomUUID().toString().substring(0, 8);
        var criteria = new JourneyDefinition.SuccessCriteria(blank(req.successUrlContains()), blank(req.successText()));
        return toGoalJourney(new JourneyDefinition(key, 1, name, goal, "Ad-hoc goal entered for one test run", "/", false, Map.of(), Map.of(),
                List.of(), "N/A", List.of(), null, List.of(), null, List.of(), List.of(), "goal", null, criteria, 15));
    }

    /** Goal journeys get a success predicate and a single checkpoint built from the tester's success criteria. */
    public static JourneyDefinition toGoalJourney(JourneyDefinition j) {
        if (!j.goalJourney() || j.successCriteria() == null) {
            return j;
        }
        List<JourneyDefinition.Predicate> any = new ArrayList<>();
        if (j.successCriteria().urlContains() != null && !j.successCriteria().urlContains().isBlank()) {
            any.add(new JourneyDefinition.Predicate(null, Pattern.quote(j.successCriteria().urlContains().trim()), null, null, null, null));
        }
        if (j.successCriteria().textVisible() != null && !j.successCriteria().textVisible().isBlank()) {
            any.add(new JourneyDefinition.Predicate(null, null, null, "(?i)" + Pattern.quote(j.successCriteria().textVisible().trim()), null, null));
        }
        if (any.isEmpty()) {
            throw ApiErrors.badRequest("Give at least one success criterion (address contains or text visible)");
        }
        var success = new JourneyDefinition.Predicate(null, null, null, null, null, any);
        return new JourneyDefinition(j.key(), j.version(), j.name(), j.goal(), j.description(), j.startPath(), j.primary(),
                j.testData() == null ? Map.of() : j.testData(), j.fieldMatchers() == null ? Map.of() : j.fieldMatchers(),
                j.essentialData() == null ? List.of() : j.essentialData(), j.fillerText() == null ? "N/A" : j.fillerText(),
                j.forbiddenNamePatterns() == null ? List.of() : j.forbiddenNamePatterns(), null,
                List.of(new JourneyDefinition.Milestone("M1", "Goal reached", success)), success, List.of(), List.of(), "goal", j.targetApp(),
                j.successCriteria(), j.maxPages());
    }

    static JourneyDefinition withStartPath(JourneyDefinition j, String startPath) {
        if (startPath.matches("(?i)^[a-z][a-z0-9+.-]*:.*") || startPath.startsWith("//")) {
            throw ApiErrors.badRequest("Start page must be a path on the site, such as /shop");
        }
        return new JourneyDefinition(j.key(), j.version(), j.name(), j.goal(), j.description(), startPath, j.primary(), j.testData(),
                j.fieldMatchers(), j.essentialData(), j.fillerText(), j.forbiddenNamePatterns(), j.totalPattern(), j.milestones(), j.success(),
                j.plan(), j.stateChecks(), j.type(), j.targetApp(), j.successCriteria(), j.maxPages());
    }

    static JourneyDefinition withExternalRestrictions(JourneyDefinition j) {
        List<String> forbidden = new ArrayList<>(j.forbiddenNamePatterns() == null ? List.of() : j.forbiddenNamePatterns());
        EXTERNAL_FORBIDDEN.stream().filter(p -> !forbidden.contains(p)).forEach(forbidden::add);
        JourneyDefinition base = toGoalJourney(j);
        return new JourneyDefinition(base.key(), base.version(), base.name(), base.goal(), base.description(), base.startPath(), base.primary(),
                base.testData(), base.fieldMatchers(), base.essentialData(), base.fillerText(), forbidden, base.totalPattern(), base.milestones(),
                base.success(), base.plan(), base.stateChecks(), base.type(), base.targetApp(), base.successCriteria(), base.maxPages());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
