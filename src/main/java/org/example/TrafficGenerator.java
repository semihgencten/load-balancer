package org.example;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

final class TrafficGenerator {
    private final HttpClient client;
    private final URI endpoint;

    TrafficGenerator(HttpClient client, URI endpoint) {
        this.client = client;
        this.endpoint = endpoint;
    }

    void verifyRoundRobin() throws IOException, InterruptedException {
        var expected = List.of("A", "B", "C", "A", "B", "C");
        for (int i = 0; i < expected.size(); i++) {
            String backend = send(i + 1);
            if (!expected.get(i).equals(backend)) {
                throw new IllegalStateException("Request " + (i + 1) + " expected " + expected.get(i));
            }
        }
    }

    void runConcurrent(int count, Duration interval, int maxOutstanding)
            throws InterruptedException, ExecutionException {
        if (count < 0 || interval.isNegative() || maxOutstanding < 1) {
            throw new IllegalArgumentException("Invalid traffic settings");
        }
        var slots = new Semaphore(maxOutstanding);
        var responses = new ArrayList<Future<String>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int id = 1; id <= count; id++) {
                slots.acquire();
                int requestId = id;
                long submittedAt = System.nanoTime();
                responses.add(executor.submit(() -> {
                    try {
                        return send(requestId);
                    } finally {
                        slots.release();
                    }
                }));
                if (id < count) {
                    long elapsed = System.nanoTime() - submittedAt;
                    TimeUnit.NANOSECONDS.sleep(interval.toNanos() - elapsed);
                }
            }
            // Closing the executor waits for the remaining requests after submission stops.
        }

        Map<String, Integer> counts = new TreeMap<>();
        for (var response : responses) {
            counts.merge(response.get(), 1, Integer::sum);
        }
        System.out.println("Responses per backend " + counts);
    }

    private String send(int id) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(endpoint.resolve("?id=" + id))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        long started = System.nanoTime();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        double elapsedMs = (System.nanoTime() - started) / 1_000_000.0;
        System.out.printf("Request %02d  backend %s  HTTP %d  %.1f ms%n",
                id, response.body(), response.statusCode(), elapsedMs);
        if (response.statusCode() != 200) {
            throw new IOException("Request " + id + " returned HTTP " + response.statusCode());
        }
        return response.body();
    }
}
