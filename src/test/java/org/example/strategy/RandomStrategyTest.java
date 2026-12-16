package org.example.strategy;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class RandomStrategyTest {

    @Test
    void selectsBackendsDeterministicallyWithCustomRandomGenerator() {
        // Arrange
        int[] indices = {2, 0, 1, 2};
        AtomicInteger call = new AtomicInteger(0);
        RandomGenerator stubRng = new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0L;
            }

            @Override
            public int nextInt(int bound) {
                return indices[call.getAndIncrement()];
            }
        };
        RandomStrategy strategy = new RandomStrategy(() -> stubRng);
        List<String> backends = List.of("http://server-1", "http://server-2", "http://server-3");

        // Act & Assert
        assertEquals("http://server-3", strategy.selectBackendServer(backends));
        assertEquals("http://server-1", strategy.selectBackendServer(backends));
        assertEquals("http://server-2", strategy.selectBackendServer(backends));
        assertEquals("http://server-3", strategy.selectBackendServer(backends));
    }

    @Test
    void producesRepeatableSequenceWithSeededRandom() {
        // Arrange
        long seed = 42L;
        Random seededRandom = new Random(seed);
        Random referenceRandom = new Random(seed);
        RandomStrategy strategy = new RandomStrategy(() -> seededRandom);
        List<String> backends = List.of("http://server-1", "http://server-2", "http://server-3");

        // Act & Assert
        for (int i = 0; i < 20; i++) {
            String expected = backends.get(referenceRandom.nextInt(backends.size()));
            assertEquals(expected, strategy.selectBackendServer(backends));
        }
    }

    @Test
    void alwaysSelectsSingleBackendWhenOnlyOneExists() {
        // Arrange
        RandomStrategy strategy = new RandomStrategy();
        List<String> backends = List.of("http://only-server");

        // Act & Assert
        assertEquals("http://only-server", strategy.selectBackendServer(backends));
        assertEquals("http://only-server", strategy.selectBackendServer(backends));
        assertEquals("http://only-server", strategy.selectBackendServer(backends));
    }

    @Test
    void throwsWhenBackendListIsNullOrEmpty() {
        // Arrange
        RandomStrategy strategy = new RandomStrategy();

        // Act & Assert
        assertThrows(IllegalArgumentException.class, () -> strategy.selectBackendServer(null));
        assertThrows(IllegalArgumentException.class, () -> strategy.selectBackendServer(List.of()));
    }

    @Test
    void throwsWhenRandomGeneratorSupplierIsNull() {
        assertThrows(NullPointerException.class, () -> new RandomStrategy(null));
    }

    @Test
    void distributesRequestsAcrossBackendsUnderConcurrency() throws InterruptedException {
        // Arrange
        RandomStrategy strategy = new RandomStrategy();
        List<String> backends = List.of("http://server-1", "http://server-2", "http://server-3");
        int totalRequests = 10_000;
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
        int sum = hitCounts.values().stream().mapToInt(AtomicInteger::get).sum();
        assertEquals(totalRequests, sum);
        assertEquals(backends.size(), hitCounts.size());
        for (String backend : backends) {
            int count = hitCounts.get(backend).get();
            assertTrue(count > 2_500 && count < 4_200,
                    "Expected roughly 1/3 of requests for " + backend + ", got " + count);
        }
    }
}
