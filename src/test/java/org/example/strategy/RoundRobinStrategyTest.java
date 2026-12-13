package org.example.strategy;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class RoundRobinStrategyTest {

    @Test
    void selectsBackendsInRoundRobinOrder() {
        // Arrange
        RoundRobinStrategy strategy = new RoundRobinStrategy();
        List<String> backends = List.of("http://server-1", "http://server-2", "http://server-3");

        // Act & Assert
        assertEquals("http://server-1", strategy.selectBackendServer(backends));
        assertEquals("http://server-2", strategy.selectBackendServer(backends));
        assertEquals("http://server-3", strategy.selectBackendServer(backends));
        assertEquals("http://server-1", strategy.selectBackendServer(backends));
        assertEquals("http://server-2", strategy.selectBackendServer(backends));
    }

    @Test
    void alwaysSelectsSingleBackendWhenOnlyOneExists() {
        // Arrange
        RoundRobinStrategy strategy = new RoundRobinStrategy();
        List<String> backends = List.of("http://only-server");

        // Act & Assert
        assertEquals("http://only-server", strategy.selectBackendServer(backends));
        assertEquals("http://only-server", strategy.selectBackendServer(backends));
        assertEquals("http://only-server", strategy.selectBackendServer(backends));
    }

    @Test
    void maintainsIndependentStatePerInstance() {
        // Arrange
        RoundRobinStrategy strategyA = new RoundRobinStrategy();
        RoundRobinStrategy strategyB = new RoundRobinStrategy();
        List<String> backends = List.of("http://server-1", "http://server-2");

        // Act
        assertEquals("http://server-1", strategyA.selectBackendServer(backends));
        assertEquals("http://server-2", strategyA.selectBackendServer(backends));

        // Assert - strategyB starts from the first backend independently
        assertEquals("http://server-1", strategyB.selectBackendServer(backends));
    }

    @Test
    void distributesRequestsEvenlyUnderConcurrency() throws InterruptedException {
        // Arrange
        RoundRobinStrategy strategy = new RoundRobinStrategy();
        List<String> backends = List.of("http://server-1", "http://server-2");
        int totalRequests = 1_000;
        Map<String, AtomicInteger> hitCounts = new ConcurrentHashMap<>();
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalRequests);

        // Act
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < totalRequests; i++) {
                executor.submit(() -> {
                    try {
                        startGate.await();
                        String selected = strategy.selectBackendServer(backends);
                        hitCounts.computeIfAbsent(selected, k -> new AtomicInteger()).incrementAndGet();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }
            startGate.countDown();
            doneLatch.await();
        }

        // Assert
        assertEquals(totalRequests / 2, hitCounts.get("http://server-1").get());
        assertEquals(totalRequests / 2, hitCounts.get("http://server-2").get());
    }
}
