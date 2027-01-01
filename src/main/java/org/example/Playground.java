package org.example;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.example.strategy.RandomStrategy;
import org.example.strategy.RoundRobinStrategy;

/** Coordinates dashboard commands and the local HTTP client. */
final class Playground implements AutoCloseable {
    private static final int MAX_PENDING = 100;
    private final List<Backend> backends = new ArrayList<>();
    private final HttpClient client = HttpClient.newHttpClient();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private HttpLoadBalancer balancer;
    private HttpRequest request;
    private ScheduledFuture<?> traffic;
    private String strategy = "round-robin";
    private int rate = 10;
    private int pending;
    private boolean resetting;

    Playground(int proxyPort, int firstBackendPort) throws IOException {
        try {
            int[] delays = {50, 200, 1000};
            for (int i = 0; i < delays.length; i++) {
                int port = firstBackendPort == 0 ? 0 : firstBackendPort + i;
                backends.add(new Backend(String.valueOf((char) ('A' + i)), port, delays[i]));
            }
            var urls = backends.stream().map(backend -> backend.url).toList();
            balancer = new HttpLoadBalancer(urls, new RoundRobinStrategy());
            balancer.start(new InetSocketAddress("localhost", proxyPort));
            request = HttpRequest.newBuilder(URI.create("http://localhost:" + balancer.getPort() + "/"))
                    .timeout(Duration.ofSeconds(12)).build();
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    synchronized void command(String action, String value) throws IOException {
        if (resetting) {
            throw new IllegalStateException("Waiting for outstanding requests to finish");
        }
        switch (action) {
            case "send" -> {
                if (pending >= MAX_PENDING) {
                    throw new IllegalStateException("Too many outstanding requests");
                }
                send();
            }
            case "start" -> {
                if (traffic == null) {
                    start();
                }
            }
            case "pause" -> pause();
            case "reset" -> {
                pause();
                resetting = true;
                finishReset();
            }
            case "rate" -> {
                rate = number(value, 1, 100);
                if (traffic != null) {
                    pause();
                    start();
                }
            }
            case "strategy" -> {
                balancer.setStrategy(switch (value) {
                    case "round-robin" -> new RoundRobinStrategy();
                    case "random" -> new RandomStrategy();
                    default -> throw new IllegalArgumentException("Unknown strategy");
                });
                strategy = value;
            }
            case "delay" -> {
                String[] parts = value.split(" ", 2);
                if (parts.length != 2) {
                    throw new IllegalArgumentException("Expected a backend and delay");
                }
                backend(parts[0]).setDelay(number(parts[1], 0, 5000));
            }
            case "stop" -> backend(value).stop();
            case "restart" -> backend(value).restart();
            default -> throw new IllegalArgumentException("Unknown control");
        }
    }

    private static int number(String value, int min, int max) {
        int number = Integer.parseInt(value);
        if (number < min || number > max) {
            throw new IllegalArgumentException("Expected a number between " + min + " and " + max);
        }
        return number;
    }

    private Backend backend(String name) {
        return backends.stream().filter(b -> b.name.equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown backend"));
    }

    private void start() {
        traffic = scheduler.scheduleWithFixedDelay(() -> {
            synchronized (this) {
                if (traffic != null && pending < MAX_PENDING) {
                    send();
                }
            }
        }, 0, 1_000_000_000L / rate, TimeUnit.NANOSECONDS);
    }

    private void pause() {
        if (traffic != null) {
            traffic.cancel(false);
            traffic = null;
        }
    }

    private void send() {
        var response = client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
        pending++;
        response.whenComplete((result, error) -> {
            synchronized (this) {
                pending--;
                finishReset();
            }
        });
    }

    private void finishReset() {
        if (resetting && pending == 0) {
            balancer.resetMetrics();
            resetting = false;
        }
    }

    synchronized String state() {
        var metrics = balancer.metricsSnapshot();
        var rows = backends.stream().map(b -> b.json(metrics.get(b.url))).toList();
        return """
                {"proxyPort":%d,"running":%b,"resetting":%b,"pending":%d,"rate":%d,
                 "strategy":"%s","backends":%s}
                """.formatted(balancer.getPort(), traffic != null, resetting, pending, rate, strategy, rows);
    }

    @Override
    public void close() {
        synchronized (this) {
            pause();
        }
        scheduler.close();
        client.close();
        if (balancer != null) {
            balancer.stopHttpServer();
        }
        backends.forEach(Backend::stop);
    }

    private static final class Backend {
        private final String name;
        private final String url;
        private final int port;
        private int delay;
        private SimulatedBackend server;

        Backend(String name, int port, int delay) throws IOException {
            this.name = name;
            this.delay = delay;
            server = SimulatedBackend.start(port, name, Duration.ofMillis(delay));
            url = server.baseUrl();
            this.port = URI.create(url).getPort();
        }

        void setDelay(int delay) {
            this.delay = delay;
            if (server != null) {
                server.setDelay(Duration.ofMillis(delay));
            }
        }

        void stop() {
            if (server != null) {
                server.close();
                server = null;
            }
        }

        void restart() throws IOException {
            if (server == null) {
                server = SimulatedBackend.start(port, name, Duration.ofMillis(delay));
            }
        }

        String json(BackendMetrics.Snapshot stats) {
            return """
                    {"name":"%s","port":%d,"online":%b,"delay":%d,"selections":%d,"active":%d,
                     "responses":%d,"errors":%d,"failures":%d,"throughput":%s,"p50":%s,"p95":%s,"p99":%s}
                    """.formatted(name, port, server != null, delay, stats.selections(), stats.active(),
                    stats.completedResponses(), stats.completedResponses() - stats.successfulResponses(),
                    stats.upstreamFailures(), stats.responsesPerSecond(), ms(stats.p50()), ms(stats.p95()),
                    ms(stats.p99()));
        }

        private static double ms(Duration duration) {
            return duration.toNanos() / 1_000_000.0;
        }
    }
}
