package org.example;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class BackendMetricsTest {
    @Test
    void calculatesPercentilesAndExpiresResponsesByCompletionTime() {
        var clock = new AtomicLong();
        var metrics = new BackendMetrics(clock::get);
        for (int ms = 1; ms <= 100; ms++) {
            metrics.selected();
            long start = metrics.start();
            clock.addAndGet(Duration.ofMillis(ms).toNanos());
            metrics.finish(start, 200);
        }

        var stats = metrics.snapshot();
        assertEquals(10.0, stats.responsesPerSecond());
        assertEquals(Duration.ofMillis(50), stats.p50());
        assertEquals(Duration.ofMillis(95), stats.p95());
        assertEquals(Duration.ofMillis(99), stats.p99());
        assertEquals(Duration.ofMillis(5050), stats.totalElapsed());

        clock.set(Duration.ofMillis(10001).toNanos());
        assertEquals(9.9, metrics.snapshot().responsesPerSecond());
        clock.addAndGet(Duration.ofSeconds(10).toNanos());
        var expired = metrics.snapshot();
        assertEquals(0.0, expired.responsesPerSecond());
        assertEquals(Duration.ZERO, expired.p99());
        assertEquals(100, expired.completedResponses());
        assertEquals(stats.totalElapsed(), expired.totalElapsed());
    }

    @Test
    void countsConcurrentUpdatesWithoutLosingRequests() throws Exception {
        var metrics = new BackendMetrics();
        var start = new CountDownLatch(1);
        var workers = new ArrayList<Future<?>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                workers.add(executor.submit(() -> {
                    start.await();
                    for (int request = 0; request < 100; request++) {
                        metrics.selected();
                        metrics.finish(metrics.start(), 200);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var worker : workers) {
                worker.get(5, TimeUnit.SECONDS);
            }
        }
        var stats = metrics.snapshot();
        assertEquals(2000, stats.selections());
        assertEquals(2000, stats.completedResponses());
        assertEquals(0, stats.active());
        assertEquals(1.0, stats.successRate());
    }
}
