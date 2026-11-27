package com.uxagent.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.uxagent.common.ApiErrors;
import com.uxagent.common.Json;

import jakarta.annotation.PostConstruct;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Personas and journeys, stored as immutable versions in PostgreSQL. Shipped YAML seeds keys that do not exist yet (or a
 * newer seed version of an item nobody edited). Editing creates a new version; deactivating hides an item from new runs.
 * Rows are never deleted, and runs store their own snapshot, so historical results stay interpretable.
 */
@Service
public class CatalogService {

    private static final Logger log = LoggerFactory.getLogger(CatalogService.class);

    public record Entry<T>(T definition, boolean active, String source, OffsetDateTime updatedAt, int versions) {
    }

    private final JdbcClient jdbc;
    private final Json json;
    private final YAMLMapper yaml = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // Jackson 3 fails on absent primitives by default; an omitted boolean/int means false/0 in our YAML.
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    public CatalogService(JdbcClient jdbc, Json json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @PostConstruct
    void seed() throws IOException {
        var resolver = new PathMatchingResourcePatternResolver();
        for (Resource r : sorted(resolver.getResources("classpath:catalog/personas/*.yaml"))) {
            PersonaDefinition p = readYaml(r, PersonaDefinition.class);
            validatePersona(p, r.getFilename());
            seedRow("persona", p.key(), p.version(), p.name(), p);
        }
        for (Resource r : sorted(resolver.getResources("classpath:catalog/journeys/*.yaml"))) {
            JourneyDefinition j = readYaml(r, JourneyDefinition.class);
            validateJourney(j, r.getFilename());
            seedRow("journey", j.key(), j.version(), j.name(), j);
        }
        log.info("Catalog ready: {} personas, {} journeys", personas().size(), journeys().size());
    }

    // ---- reads -------------------------------------------------------------------------------------------------

    /** Latest version of every active persona (what new runs may use). */
    public Collection<PersonaDefinition> personas() {
        return listPersonas(false).stream().map(Entry::definition).toList();
    }

    public Collection<JourneyDefinition> journeys() {
        return listJourneys(false).stream().map(Entry::definition).toList();
    }

    public List<Entry<PersonaDefinition>> listPersonas(boolean includeInactive) {
        return latest("persona", includeInactive, PersonaDefinition.class);
    }

    public List<Entry<JourneyDefinition>> listJourneys(boolean includeInactive) {
        return latest("journey", includeInactive, JourneyDefinition.class);
    }

    /** Latest version of a persona, active or not. */
    public Optional<PersonaDefinition> persona(String key) {
        return entry("persona", key, PersonaDefinition.class).map(Entry::definition);
    }

    public Optional<JourneyDefinition> journey(String key) {
        return entry("journey", key, JourneyDefinition.class).map(Entry::definition);
    }

    public Optional<Entry<PersonaDefinition>> personaEntry(String key) {
        return entry("persona", key, PersonaDefinition.class);
    }

    public Optional<Entry<JourneyDefinition>> journeyEntry(String key) {
        return entry("journey", key, JourneyDefinition.class);
    }

    // ---- writes ------------------------------------------------------------------------------------------------

    @Transactional
    public Entry<PersonaDefinition> createPersona(PersonaDefinition p, String user) {
        String key = uniqueKey("persona", p.key() == null || p.key().isBlank() ? slug(p.name()) : slug(p.key()));
        PersonaDefinition d = withKeyVersion(p, key, 1);
        validatePersona(d, "request");
        insert("persona", key, 1, d.name(), d, "USER", user, true);
        return personaEntry(key).orElseThrow();
    }

    @Transactional
    public Entry<PersonaDefinition> updatePersona(String key, PersonaDefinition p, String user) {
        Entry<PersonaDefinition> current = personaEntry(key).orElseThrow(() -> ApiErrors.notFound("Persona " + key));
        int next = current.definition().version() + 1;
        PersonaDefinition d = withKeyVersion(p, key, next);
        validatePersona(d, "request");
        insert("persona", key, next, d.name(), d, "USER", user, current.active());
        return personaEntry(key).orElseThrow();
    }

    @Transactional
    public Entry<PersonaDefinition> duplicatePersona(String key, String user) {
        PersonaDefinition src = persona(key).orElseThrow(() -> ApiErrors.notFound("Persona " + key));
        String newKey = uniqueKey("persona", key + "-copy");
        PersonaDefinition copy = new PersonaDefinition(newKey, 1, "Copy of " + src.name(), src.title(), src.summary(), src.goal(),
                src.context(), src.browser(), src.input(), src.behaviour(), src.traits(), src.likelyFailures(), src.frictionSignals(),
                src.simulationLimits());
        insert("persona", newKey, 1, copy.name(), copy, "USER", user, true);
        return personaEntry(newKey).orElseThrow();
    }

    @Transactional
    public Entry<JourneyDefinition> createJourney(JourneyDefinition j, String user) {
        String key = uniqueKey("journey", j.key() == null || j.key().isBlank() ? slug(j.name()) : slug(j.key()));
        JourneyDefinition d = withKeyVersion(j, key, 1);
        validateJourney(d, "request");
        insert("journey", key, 1, d.name(), d, "USER", user, true);
        return journeyEntry(key).orElseThrow();
    }

    @Transactional
    public Entry<JourneyDefinition> updateJourney(String key, JourneyDefinition j, String user) {
        Entry<JourneyDefinition> current = journeyEntry(key).orElseThrow(() -> ApiErrors.notFound("Journey " + key));
        int next = current.definition().version() + 1;
        JourneyDefinition d = withKeyVersion(j, key, next);
        validateJourney(d, "request");
        insert("journey", key, next, d.name(), d, "USER", user, current.active());
        return journeyEntry(key).orElseThrow();
    }

    @Transactional
    public Entry<JourneyDefinition> duplicateJourney(String key, String user) {
        JourneyDefinition src = journey(key).orElseThrow(() -> ApiErrors.notFound("Journey " + key));
        String newKey = uniqueKey("journey", key + "-copy");
        JourneyDefinition copy = rename(withKeyVersion(src, newKey, 1), "Copy of " + src.name());
        insert("journey", newKey, 1, copy.name(), copy, "USER", user, true);
        return journeyEntry(newKey).orElseThrow();
    }

    public void setActive(String table, String key, boolean active) {
        checkTable(table);
        int n = jdbc.sql("update " + table + " set active = :a where key = :k").param("a", active).param("k", key).update();
        if (n == 0) {
            throw ApiErrors.notFound(table + " " + key);
        }
    }

    // ---- internals ---------------------------------------------------------------------------------------------

    private <T> List<Entry<T>> latest(String table, boolean includeInactive, Class<T> type) {
        checkTable(table);
        return jdbc.sql("""
                select distinct on (key) key, definition, active, source, created_at,
                       count(*) over (partition by key) as versions
                from %s order by key, version desc""".formatted(table))
                .query((rs, i) -> new Entry<>(json.read(rs.getString("definition"), type), rs.getBoolean("active"), rs.getString("source"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getInt("versions")))
                .list().stream().filter(e -> includeInactive || e.active()).toList();
    }

    private <T> Optional<Entry<T>> entry(String table, String key, Class<T> type) {
        checkTable(table);
        return jdbc.sql("""
                select definition, active, source, created_at, (select count(*) from %1$s x where x.key = t.key) as versions
                from %1$s t where key = :k order by version desc limit 1""".formatted(table)).param("k", key)
                .query((rs, i) -> new Entry<>(json.read(rs.getString("definition"), type), rs.getBoolean("active"), rs.getString("source"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getInt("versions")))
                .optional();
    }

    private void seedRow(String table, String key, int version, String name, Object definition) {
        record Latest(int version, String source, String checksum) {
        }
        Optional<Latest> latest = jdbc.sql("select version, source, checksum from " + table + " where key = :k order by version desc limit 1")
                .param("k", key).query((rs, i) -> new Latest(rs.getInt(1), rs.getString(2), rs.getString(3))).optional();
        String doc = json.write(definition);
        if (latest.isEmpty()) {
            insert(table, key, version, name, definition, "SEED", "system", true);
            return;
        }
        Latest l = latest.get();
        if (!"SEED".equals(l.source())) {
            return; // edited by a user: never overwrite their versions with shipped content
        }
        if (version > l.version()) {
            boolean active = jdbc.sql("select active from " + table + " where key = :k order by version desc limit 1").param("k", key)
                    .query(Boolean.class).single();
            insert(table, key, version, name, definition, "SEED", "system", active);
        } else if (version == l.version() && "needs-reseed".equals(l.checksum())) {
            // Marked by migration V6 (corrupted goal text): rewrite the shipped definition in place.
            jdbc.sql("update " + table + " set definition = cast(:d as jsonb), checksum = :c where key = :k and version = :v")
                    .param("d", doc).param("c", sha256(doc)).param("k", key).param("v", version).update();
            log.info("Repaired shipped {} '{}' version {}", table, key, version);
        } else if (version == l.version() && !sha256(doc).equals(l.checksum())) {
            throw new IllegalStateException(table + " '" + key + "' version " + version
                    + " changed without a version bump. Increment 'version' in the YAML file.");
        }
    }

    private void insert(String table, String key, int version, String name, Object definition, String source, String user, boolean active) {
        checkTable(table);
        String doc = json.write(definition);
        jdbc.sql("insert into " + table + " (key, version, name, definition, checksum, source, created_by, active) "
                + "values (:k, :v, :n, cast(:d as jsonb), :c, :s, :u, :a)")
                .param("k", key).param("v", version).param("n", name).param("d", doc).param("c", sha256(doc)).param("s", source)
                .param("u", user).param("a", active).update();
    }

    private String uniqueKey(String table, String base) {
        checkTable(table);
        String k = base.isBlank() ? table : base;
        String candidate = k;
        for (int i = 2; jdbc.sql("select count(*) from " + table + " where key = :k").param("k", candidate).query(Integer.class).single() > 0; i++) {
            candidate = k + "-" + i;
        }
        return candidate;
    }

    static String slug(String s) {
        String out = (s == null ? "" : s).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
        return out.length() > 50 ? out.substring(0, 50).replaceAll("-+$", "") : out;
    }

    private static void checkTable(String table) {
        if (!table.equals("persona") && !table.equals("journey")) {
            throw new IllegalArgumentException(table);
        }
    }

    static PersonaDefinition withKeyVersion(PersonaDefinition p, String key, int version) {
        return new PersonaDefinition(key, version, p.name(), p.title(), p.summary(), p.goal(), p.context(), p.browser(), p.input(),
                p.behaviour(), nz(p.traits()), nz(p.likelyFailures()), nz(p.frictionSignals()), nz(p.simulationLimits()));
    }

    static JourneyDefinition withKeyVersion(JourneyDefinition j, String key, int version) {
        return new JourneyDefinition(key, version, j.name(), j.goal(), j.description(), j.startPath(), j.primary(), j.testData(),
                j.fieldMatchers(), j.essentialData(), j.fillerText() == null ? "N/A" : j.fillerText(), j.forbiddenNamePatterns(),
                j.totalPattern(), j.milestones() == null ? List.of() : j.milestones(), j.success(), j.plan() == null ? List.of() : j.plan(),
                j.stateChecks() == null ? List.of() : j.stateChecks(), j.typeOrDefault(), blankToNull(j.targetApp()), j.successCriteria(),
                j.maxPages());
    }

    static JourneyDefinition rename(JourneyDefinition j, String name) {
        return new JourneyDefinition(j.key(), j.version(), name, j.goal(), j.description(), j.startPath(), false, j.testData(),
                j.fieldMatchers(), j.essentialData(), j.fillerText(), j.forbiddenNamePatterns(), j.totalPattern(), j.milestones(), j.success(),
                j.plan(), j.stateChecks(), j.type(), j.targetApp(), j.successCriteria(), j.maxPages());
    }

    private static <T> List<T> nz(List<T> l) {
        return l == null ? List.of() : l;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private <T> T readYaml(Resource r, Class<T> type) throws IOException {
        try (InputStream in = r.getInputStream()) {
            return yaml.readValue(in, type);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Invalid catalog file " + r.getFilename() + ": " + e.getMessage(), e);
        }
    }

    // ---- validation -------------------------------------------------------------------------------------

    static void validatePersona(PersonaDefinition p, String file) {
        List<String> errors = new ArrayList<>();
        require(errors, p.key() != null && p.key().matches("[a-z0-9-]+"), "key must be kebab-case");
        require(errors, p.version() > 0, "version must be > 0");
        require(errors, notBlank(p.name()), "Name is required");
        require(errors, p.name() == null || p.name().length() <= 80, "Name is limited to 80 characters");
        require(errors, notBlank(p.goal()), "User goal is required");
        require(errors, p.browser() != null, "Browser settings are required");
        if (p.browser() != null) {
            require(errors, p.browser().viewportWidth() >= 320 && p.browser().viewportHeight() >= 240, "Viewport must be at least 320×240");
            require(errors, p.browser().viewportWidth() <= 3840 && p.browser().viewportHeight() <= 2160, "Viewport is too large");
            require(errors, p.browser().deviceScaleFactor() >= 1 && p.browser().deviceScaleFactor() <= 3, "Zoom must be between 100% and 300%");
            require(errors, p.browser().locale() == null || p.browser().locale().matches("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})?"),
                    "Browser language must look like en-GB");
        }
        require(errors, p.behaviour() != null, "Behaviour settings are required");
        if (p.behaviour() != null) {
            var b = p.behaviour();
            require(errors, b.stepBudget() >= 5 && b.stepBudget() <= 150, "Maximum steps must be 5–150");
            require(errors, b.feedbackWaitMs() >= 200 && b.feedbackWaitMs() <= 10_000, "Feedback wait must be 200–10000 ms");
            require(errors, b.maxTabPresses() >= 0 && b.maxTabPresses() <= 120, "Tab presses must be 0–120");
            require(errors, b.maxRetriesPerElement() >= 0 && b.maxRetriesPerElement() <= 5, "Retries must be 0–5");
            require(errors, Set.of("first-on-page", "best-match").contains(b.ambiguityStrategy()),
                    "ambiguityStrategy must be first-on-page or best-match");
        }
        fail(errors, "persona", file);
    }

    static void validateJourney(JourneyDefinition j, String file) {
        List<String> errors = new ArrayList<>();
        require(errors, j.key() != null && j.key().matches("[a-z0-9-]+"), "key must be kebab-case");
        require(errors, j.version() > 0, "version must be > 0");
        require(errors, notBlank(j.name()), "Name is required");
        require(errors, notBlank(j.goal()), "Goal is required");
        require(errors, notBlank(j.startPath()), "Start page is required");
        require(errors, j.startPath() == null || !j.startPath().matches("(?i)^[a-z][a-z0-9+.-]*:.*"),
                "Start page must be a path on the target (e.g. /shop), not a full address");
        require(errors, Set.of("scripted", "goal", "explore").contains(j.typeOrDefault()), "type must be scripted, goal or explore");
        require(errors, j.maxPages() == null || (j.maxPages() >= 1 && j.maxPages() <= 40), "Maximum pages must be 1–40");
        Set<String> dataKeys = j.testData() == null ? Set.of() : j.testData().keySet();
        if (j.testData() != null) {
            j.testData().forEach((k, values) -> {
                require(errors, k.matches("[A-Za-z][A-Za-z0-9_]{0,40}"), "Test data key '" + k + "' must be a simple name");
                require(errors, values != null && !values.isEmpty(), "Test data '" + k + "' needs at least one value");
            });
        }
        if (j.forbiddenNamePatterns() != null) {
            j.forbiddenNamePatterns().forEach(r -> checkRegex(errors, r, "Restricted control pattern"));
        }
        if (j.goalJourney()) {
            var c = j.successCriteria();
            require(errors, c != null && (notBlank(c.urlContains()) || notBlank(c.textVisible())),
                    "Goal journeys need at least one success criterion (address contains or text visible)");
        } else if (!j.exploreJourney()) {
            require(errors, j.milestones() != null && !j.milestones().isEmpty(), "At least one checkpoint (milestone) is required");
            require(errors, j.success() != null, "A success condition is required");
            require(errors, j.plan() != null && !j.plan().isEmpty(), "Scripted journeys need intent hints (plan)");
            Set<String> milestoneIds = j.milestones() == null ? Set.of()
                    : j.milestones().stream().map(JourneyDefinition.Milestone::id).collect(Collectors.toSet());
            Set<String> intentIds = j.plan() == null ? Set.of()
                    : j.plan().stream().map(JourneyDefinition.Intent::id).collect(Collectors.toSet());
            if (j.fieldMatchers() != null) {
                j.fieldMatchers().forEach((k, regex) -> {
                    require(errors, dataKeys.contains(k), "fieldMatchers key '" + k + "' has no testData");
                    checkRegex(errors, regex, "fieldMatchers." + k);
                });
            }
            if (j.essentialData() != null) {
                j.essentialData().forEach(k -> require(errors, dataKeys.contains(k), "essentialData '" + k + "' has no testData"));
            }
            checkRegex(errors, j.totalPattern(), "totalPattern");
            if (j.plan() != null) {
                for (var i : j.plan()) {
                    require(errors, Set.of("click", "fillForm").contains(i.type()), "intent " + i.id() + ": type must be click or fillForm");
                    require(errors, i.onPages() != null && !i.onPages().isEmpty(), "intent " + i.id() + ": onPages required");
                    require(errors, i.untilMilestone() == null || milestoneIds.contains(i.untilMilestone()),
                            "intent " + i.id() + ": unknown untilMilestone " + i.untilMilestone());
                    require(errors, i.afterIntent() == null || intentIds.contains(i.afterIntent()),
                            "intent " + i.id() + ": unknown afterIntent " + i.afterIntent());
                    require(errors, i.unlessIntent() == null || intentIds.contains(i.unlessIntent()),
                            "intent " + i.id() + ": unknown unlessIntent " + i.unlessIntent());
                    List<JourneyDefinition.Target> targets = "fillForm".equals(i.type()) ? i.submitTargets() : i.targets();
                    require(errors, targets != null && !targets.isEmpty(), "intent " + i.id() + ": targets required");
                    if (targets != null) {
                        targets.forEach(t -> checkRegex(errors, t.namePattern(), "intent " + i.id() + " target"));
                    }
                }
            }
        }
        fail(errors, "journey", file);
    }

    private static void checkRegex(List<String> errors, String regex, String where) {
        if (regex == null) {
            return;
        }
        try {
            Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            errors.add(where + ": invalid regex " + regex);
        }
    }

    private static void require(List<String> errors, boolean ok, String message) {
        if (!ok) {
            errors.add(message);
        }
    }

    private static void fail(List<String> errors, String kind, String file) {
        if (errors.isEmpty()) {
            return;
        }
        if ("request".equals(file)) {
            throw ApiErrors.badRequest("Please fix: " + String.join("; ", errors));
        }
        throw new IllegalStateException("Invalid " + kind + " definition " + file + ": " + String.join("; ", errors));
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static List<Resource> sorted(Resource[] resources) {
        List<Resource> list = new ArrayList<>(List.of(resources));
        list.sort((a, b) -> String.valueOf(a.getFilename()).compareTo(String.valueOf(b.getFilename())));
        return list;
    }

    public static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
