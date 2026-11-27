package com.uxagent;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Serves ../demo-app/site at /a/ and /b/ (same behaviour as demo-app/server.mjs) so backend tests do not need Node.
 */
public final class DemoSiteServer implements AutoCloseable {

    private static final Map<String, String> TYPES = Map.of(".html", "text/html; charset=utf-8", ".js", "text/javascript",
            ".css", "text/css", ".svg", "image/svg+xml");
    private static DemoSiteServer shared;

    private final HttpServer server;
    private final Path root;

    private DemoSiteServer() throws IOException {
        root = Path.of("..", "demo-app", "site").toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalStateException("Demo site not found at " + root);
        }
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    public static synchronized DemoSiteServer shared() {
        if (shared == null) {
            try {
                shared = new DemoSiteServer();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return shared;
    }

    public String base(String variant) {
        return "http://localhost:" + server.getAddress().getPort() + "/" + variant + "/";
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.equals("/api/support") && ex.getRequestMethod().equals("POST")) {
            ex.getRequestBody().readAllBytes();
            send(ex, 200, "application/json", "{\"ticket\":\"T-1234\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (!path.matches("^/(a|b)/.*")) {
            send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String rel = path.substring(3);
        if (rel.isEmpty()) {
            rel = "index.html";
        }
        Path file = root.resolve(rel).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) {
            send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String name = file.getFileName().toString();
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.')) : "";
        send(ex, 200, TYPES.getOrDefault(ext, "application/octet-stream"), Files.readAllBytes(file));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
