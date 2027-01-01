package org.example;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;

import org.example.strategy.RoundRobinStrategy;

public class Main {
    public static void main(String[] args) throws IOException, InterruptedException, ExecutionException {
        try (var a = SimulatedBackend.start(8081, "A", Duration.ofMillis(50));
             var b = SimulatedBackend.start(8082, "B", Duration.ofMillis(200));
             var c = SimulatedBackend.start(8083, "C", Duration.ofSeconds(1));
             var client = HttpClient.newHttpClient()) {
            var urls = List.of(a.baseUrl(), b.baseUrl(), c.baseUrl());
            var balancer = new HttpLoadBalancer(urls, new RoundRobinStrategy());
            try {
                balancer.start(new InetSocketAddress("localhost", 8080));
                var traffic = new TrafficGenerator(client, URI.create("http://localhost:8080/"));
                System.out.println("Sequential requests");
                traffic.verifyRoundRobin();
                System.out.println("Concurrent requests");
                traffic.runConcurrent(30, Duration.ofMillis(100), 10);
                System.out.println("Backend metrics (sequential and concurrent requests)");
                balancer.metricsSnapshot().forEach((url, stats) ->
                        System.out.printf("%s selections=%d active=%d responses=%d failures=%d success=%.1f%% "
                                        + "last 10s=%.1f responses/s p50=%.1f ms p95=%.1f ms p99=%.1f ms%n",
                                url, stats.selections(), stats.active(), stats.completedResponses(),
                                stats.upstreamFailures(), stats.successRate() * 100, stats.responsesPerSecond(),
                                stats.p50().toNanos() / 1_000_000.0, stats.p95().toNanos() / 1_000_000.0,
                                stats.p99().toNanos() / 1_000_000.0));
            } finally {
                balancer.stopHttpServer();
            }
        }
    }
}
