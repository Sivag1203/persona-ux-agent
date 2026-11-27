package com.uxagent.artifacts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.uxagent.config.AgentProperties;
import com.uxagent.evaluation.EvaluationStore;
import com.uxagent.evaluation.EvaluationStore.Artifact;

/** Evidence files on disk (screenshots, scanner JSON, keyboard traces); metadata and SHA-256 in Postgres. */
@Component
public class ArtifactStore {

    private final Path root;
    private final EvaluationStore store;

    public ArtifactStore(AgentProperties props, EvaluationStore store) {
        this.root = props.artifactsDir().toAbsolutePath().normalize();
        this.store = store;
    }

    public Artifact save(UUID evaluationId, UUID runId, String name, String kind, String contentType, byte[] bytes) {
        UUID id = UUID.randomUUID();
        String rel = evaluationId + "/" + runId + "/" + name;
        Path file = resolve(rel);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write artifact " + rel, e);
        }
        Artifact a = new Artifact(id, runId, kind, rel, sha256(bytes), contentType, bytes.length);
        store.insertArtifact(a);
        return a;
    }

    public Artifact saveJson(UUID evaluationId, UUID runId, String name, String kind, String json) {
        return save(evaluationId, runId, name, kind, "application/json", json.getBytes(StandardCharsets.UTF_8));
    }

    public Optional<Path> fileOf(Artifact a) {
        Path p = resolve(a.relativePath());
        return Files.isRegularFile(p) ? Optional.of(p) : Optional.empty();
    }

    public boolean writable() {
        try {
            Files.createDirectories(root);
            Path probe = Files.createTempFile(root, "probe", ".tmp");
            Files.delete(probe);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    public void deleteEvaluationFiles(UUID evaluationId) {
        Path dir = resolve(evaluationId.toString());
        if (!Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path root() {
        return root;
    }

    /** Resolves a relative path strictly inside the artifact root (no traversal). */
    Path resolve(String relative) {
        Path p = root.resolve(relative).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("Artifact path escapes the artifact root: " + relative);
        }
        return p;
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
