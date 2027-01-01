package org.example;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;

public final class SimulatedBackend implements AutoCloseable {
    private final HttpServer server;
    private final ExecutorService executor;
    private volatile Duration delay;

    private SimulatedBackend(HttpServer server, ExecutorService executor) {
        this.server = server;
        this.executor = executor;
    }

    /** Starts a loopback server. Pass port 0 to let the OS choose an available port. */
    public static SimulatedBackend start(int port, String identity) throws IOException {
        return start(port, identity, Duration.ZERO);
    }

    public static SimulatedBackend start(int port, String identity, Duration delay) throws IOException {
        byte[] body = identity.getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", port), 0);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        SimulatedBackend backend = new SimulatedBackend(server, executor);

        try {
            backend.setDelay(delay);
            server.createContext("/", exchange -> {
                try (exchange) {
                    exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
                    try {
                        Thread.sleep(backend.delay);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Backend delay interrupted", e);
                    }
                    exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.setExecutor(executor);
            server.start();
            return backend;
        } catch (RuntimeException failure) {
            backend.close();
            throw failure;
        }
    }

    void setDelay(Duration delay) {
        if (delay.isNegative()) {
            throw new IllegalArgumentException("Backend delay must be nonnegative");
        }
        this.delay = delay;
    }

    public String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        try {
            server.stop(0);
        } finally {
            executor.close();
        }
    }
}
