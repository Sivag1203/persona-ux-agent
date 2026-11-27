package com.uxagent.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

import com.uxagent.common.Json;

import jakarta.annotation.PostConstruct;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Loads persona and journey YAML from {@code classpath:catalog/}, validates it (fail fast at startup) and upserts
 * each (key, version) into the database so runs can reference exactly what they executed.
 */
@Service
public class CatalogService {

    private static final Logger log = LoggerFactory.getLogger(CatalogService.class);

    private final JdbcClient jdbc;
    private final Json json;
    private final YAMLMapper yaml = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // Jackson 3 fails on absent primitives by default; an omitted boolean/int means false/0 in our YAML.
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    private final Map<String, PersonaDefinition> personas = new LinkedHashMap<>();
    private final Map<String, JourneyDefinition> journeys = new LinkedHashMap<>();

    public CatalogService(JdbcClient jdbc, Json json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @PostConstruct
    void load() throws IOException {
        var resolver = new PathMatchingResourcePatternResolver();
        for (Resource r : sorted(resolver.getResources("classpath:catalog/personas/*.yaml"))) {
            PersonaDefinition p = readYaml(r, PersonaDefinition.class);
            validatePersona(p, r.getFilename());
            personas.put(p.key(), p);
            upsert("persona", p.key(), p.version(), p.name(), p);
        }
        for (Resource r : sorted(resolver.getResources("classpath:catalog/journeys/*.yaml"))) {
            JourneyDefinition j = readYaml(r, JourneyDefinition.class);
            validateJourney(j, r.getFilename());
            journeys.put(j.key(), j);
            upsert("journey", j.key(), j.version(), j.name(), j);
        }
        log.info("Catalog loaded: {} personas {}, {} journeys {}", personas.size(), personas.keySet(), journeys.size(),
                journeys.keySet());
    }

    public Collection<PersonaDefinition> personas() {
        return personas.values();
    }

    public Collection<JourneyDefinition> journeys() {
        return journeys.values();
    }

    public Optional<PersonaDefinition> persona(String key) {
        return Optional.ofNullable(personas.get(key));
    }

    public Optional<JourneyDefinition> journey(String key) {
        return Optional.ofNullable(journeys.get(key));
    }

    private <T> T readYaml(Resource r, Class<T> type) throws IOException {
        try (InputStream in = r.getInputStream()) {
            return yaml.readValue(in, type);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Invalid catalog file " + r.getFilename() + ": " + e.getMessage(), e);
        }
    }

    private void upsert(String table, String key, int version, String name, Object definition) {
        String doc = json.write(definition);
        String checksum = sha256(doc);
        Optional<String> existing = jdbc.sql("select checksum from " + table + " where key = :k and version = :v")
                .param("k", key).param("v", version).query(String.class).optional();
        if (existing.isEmpty()) {
            jdbc.sql("insert into " + table + " (key, version, name, definition, checksum) values (:k, :v, :n, cast(:d as jsonb), :c)")
                    .param("k", key).param("v", version).param("n", name).param("d", doc).param("c", checksum).update();
        } else if (!existing.get().equals(checksum)) {
            // Same version, changed content: keep history honest by refusing silent edits.
            throw new IllegalStateException(table + " '" + key + "' version " + version
                    + " changed without a version bump. Increment 'version' in the YAML file.");
        }
    }

    // ---- validation -------------------------------------------------------------------------------------

    static void validatePersona(PersonaDefinition p, String file) {
        List<String> errors = new ArrayList<>();
        require(errors, p.key() != null && p.key().matches("[a-z0-9-]+"), "key must be kebab-case");
        require(errors, p.version() > 0, "version must be > 0");
        require(errors, notBlank(p.name()), "name is required");
        require(errors, notBlank(p.goal()), "goal is required");
        require(errors, p.browser() != null, "browser settings are required");
        if (p.browser() != null) {
            require(errors, p.browser().viewportWidth() >= 320 && p.browser().viewportHeight() >= 240, "viewport too small");
            require(errors, p.browser().deviceScaleFactor() >= 1 && p.browser().deviceScaleFactor() <= 3,
                    "deviceScaleFactor must be 1..3");
        }
        require(errors, p.behaviour() != null, "behaviour is required");
        if (p.behaviour() != null) {
            var b = p.behaviour();
            require(errors, b.stepBudget() >= 5 && b.stepBudget() <= 150, "stepBudget must be 5..150");
            require(errors, b.feedbackWaitMs() >= 200 && b.feedbackWaitMs() <= 10_000, "feedbackWaitMs must be 200..10000");
            require(errors, b.maxTabPresses() >= 0 && b.maxTabPresses() <= 120, "maxTabPresses must be 0..120");
            require(errors, Set.of("first-on-page", "best-match").contains(b.ambiguityStrategy()),
                    "ambiguityStrategy must be first-on-page or best-match");
        }
        fail(errors, "persona", file);
    }

    static void validateJourney(JourneyDefinition j, String file) {
        List<String> errors = new ArrayList<>();
        require(errors, j.key() != null && j.key().matches("[a-z0-9-]+"), "key must be kebab-case");
        require(errors, j.version() > 0, "version must be > 0");
        require(errors, notBlank(j.goal()), "goal is required");
        require(errors, notBlank(j.startPath()), "startPath is required");
        require(errors, j.milestones() != null && !j.milestones().isEmpty(), "at least one milestone is required");
        require(errors, j.success() != null, "success predicate is required");
        require(errors, j.plan() != null && !j.plan().isEmpty(), "plan (intent hints) is required");
        Set<String> milestoneIds = j.milestones() == null ? Set.of()
                : j.milestones().stream().map(JourneyDefinition.Milestone::id).collect(Collectors.toSet());
        Set<String> intentIds = j.plan() == null ? Set.of()
                : j.plan().stream().map(JourneyDefinition.Intent::id).collect(Collectors.toSet());
        Set<String> dataKeys = j.testData() == null ? Set.of() : j.testData().keySet();
        if (j.fieldMatchers() != null) {
            j.fieldMatchers().forEach((k, regex) -> {
                require(errors, dataKeys.contains(k), "fieldMatchers key '" + k + "' has no testData");
                checkRegex(errors, regex, "fieldMatchers." + k);
            });
        }
        if (j.essentialData() != null) {
            j.essentialData().forEach(k -> require(errors, dataKeys.contains(k), "essentialData '" + k + "' has no testData"));
        }
        if (j.forbiddenNamePatterns() != null) {
            j.forbiddenNamePatterns().forEach(r -> checkRegex(errors, r, "forbiddenNamePatterns"));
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
        if (!errors.isEmpty()) {
            throw new IllegalStateException("Invalid " + kind + " definition " + file + ": " + String.join("; ", errors));
        }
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
