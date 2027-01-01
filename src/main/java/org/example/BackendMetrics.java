package org.example;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.function.LongSupplier;

/** One collector per backend. All timestamps use the same monotonic clock. */
public final class BackendMetrics {
    private static final int WINDOW_SECONDS = 10;
    private static final long WINDOW_NANOS = Duration.ofSeconds(WINDOW_SECONDS).toNanos();

    private final LongSupplier clock;
    private final ArrayDeque<Sample> recent = new ArrayDeque<>();
    private long selections;
    private long active;
    private long completedResponses;
    private long successfulResponses;
    private long upstreamFailures;
    private long totalElapsedNanos;

    private record Sample(long finishedAt, long latencyNanos) {}

    public record Snapshot(long selections, long active, long completedResponses,
                           long successfulResponses, long upstreamFailures, Duration totalElapsed,
                           double successRate, double responsesPerSecond,
                           Duration p50, Duration p95, Duration p99) {}

    BackendMetrics() {
        this(System::nanoTime);
    }

    BackendMetrics(LongSupplier clock) {
        this.clock = clock;
    }

    synchronized void selected() {
        selections++;
    }

    synchronized long start() {
        active++;
        return clock.getAsLong();
    }

    // A missing status means the upstream call failed before returning a complete response.
    synchronized void finish(long startedAt, Integer statusCode) {
        long now = clock.getAsLong();
        long elapsed = now - startedAt;
        active--;
        totalElapsedNanos += elapsed;
        expireSamples(now);
        if (statusCode == null) {
            upstreamFailures++;
            return;
        }
        completedResponses++;
        if (statusCode >= 200 && statusCode < 300) {
            successfulResponses++;
        }
        recent.addLast(new Sample(now, elapsed));
    }

    public synchronized Snapshot snapshot() {
        expireSamples(clock.getAsLong());
        long[] latencies = recent.stream().mapToLong(Sample::latencyNanos).toArray();
        Arrays.sort(latencies);
        long finished = completedResponses + upstreamFailures;
        double successRate = finished == 0 ? 0 : (double) successfulResponses / finished;
        return new Snapshot(selections, active, completedResponses, successfulResponses,
                upstreamFailures, Duration.ofNanos(totalElapsedNanos), successRate,
                (double) latencies.length / WINDOW_SECONDS,
                percentile(latencies, 50), percentile(latencies, 95), percentile(latencies, 99));
    }

    private void expireSamples(long now) {
        while (!recent.isEmpty() && now - recent.getFirst().finishedAt() >= WINDOW_NANOS) {
            recent.removeFirst();
        }
    }

    private static Duration percentile(long[] sorted, int percentile) {
        if (sorted.length == 0) {
            return Duration.ZERO;
        }
        int rank = (int) Math.ceil(percentile * sorted.length / 100.0);
        return Duration.ofNanos(sorted[rank - 1]);
    }
}
