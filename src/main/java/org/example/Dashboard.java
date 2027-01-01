package org.example;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

public final class Dashboard implements AutoCloseable {
    private final Playground playground;
    private final HttpServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public static void main(String[] args) throws IOException {
        var dashboard = new Dashboard(9090, 8080, 8081);
        Runtime.getRuntime().addShutdownHook(new Thread(dashboard::close));
        System.out.println("Dashboard at http://localhost:" + dashboard.port());
    }

    Dashboard(int monitorPort, int proxyPort, int firstBackendPort) throws IOException {
        playground = new Playground(proxyPort, firstBackendPort);
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", monitorPort), 0);
            server.createContext("/", this::handle);
            server.setExecutor(executor);
            server.start();
        } catch (IOException | RuntimeException failure) {
            playground.close();
            executor.close();
            throw failure;
        }
    }

    int port() {
        return server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (method.equals("GET")) {
                switch (path) {
                    case "/" -> resource(exchange, "/dashboard/index.html", "text/html");
                    case "/style.css" -> resource(exchange, "/dashboard/style.css", "text/css");
                    case "/app.js" -> resource(exchange, "/dashboard/app.js", "text/javascript");
                    case "/api/state" -> state(exchange);
                    default -> error(exchange, 404, "Unknown path");
                }
            } else if (method.equals("POST") && path.startsWith("/api/")) {
                control(exchange, path.substring("/api/".length()));
            } else {
                error(exchange, 405, "Unsupported method");
            }
        }
    }

    private void control(HttpExchange exchange, String action) throws IOException {
        // Cross-origin browser requests cannot set this header without a successful preflight.
        if (!"1".equals(exchange.getRequestHeaders().getFirst("X-Dashboard"))) {
            error(exchange, 403, "Missing dashboard header");
            return;
        }
        byte[] body = exchange.getRequestBody().readNBytes(65);
        if (body.length > 64) {
            error(exchange, 413, "Control value too long");
            return;
        }
        try {
            playground.command(action, new String(body, StandardCharsets.UTF_8).strip());
        } catch (IllegalArgumentException invalid) {
            error(exchange, 400, invalid.getMessage());
            return;
        } catch (IllegalStateException busy) {
            error(exchange, 409, busy.getMessage());
            return;
        } catch (IOException failure) {
            error(exchange, 503, "Unable to start backend");
            return;
        }
        state(exchange);
    }

    private void state(HttpExchange exchange) throws IOException {
        respond(exchange, 200, "application/json", playground.state().getBytes(StandardCharsets.UTF_8));
    }

    private static void resource(HttpExchange exchange, String path, String type) throws IOException {
        try (var stream = Dashboard.class.getResourceAsStream(path)) {
            if (stream == null) {
                error(exchange, 500, "Missing dashboard resource");
                return;
            }
            respond(exchange, 200, type, stream.readAllBytes());
        }
    }

    private static void error(HttpExchange exchange, int status, String message) throws IOException {
        respond(exchange, status, "text/plain", message.getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    @Override
    public void close() {
        server.stop(0);
        executor.close();
        playground.close();
    }
}
