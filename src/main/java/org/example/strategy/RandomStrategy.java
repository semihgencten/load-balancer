package org.example.strategy;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

public class RandomStrategy implements LoadBalancingStrategy {
    private final Supplier<RandomGenerator> randomGeneratorSupplier;

    public RandomStrategy() {
        this(ThreadLocalRandom::current);
    }

    public RandomStrategy(Supplier<RandomGenerator> randomGeneratorSupplier) {
        this.randomGeneratorSupplier = Objects.requireNonNull(
                randomGeneratorSupplier,
                "Random generator supplier cannot be null"
        );
    }

    @Override
    public String selectBackendServer(List<String> backendServers) {
        if (backendServers == null || backendServers.isEmpty()) {
            throw new IllegalArgumentException("Backend servers must not be null or empty");
        }
        int index = randomGeneratorSupplier.get().nextInt(backendServers.size());
        return backendServers.get(index);
    }
}
