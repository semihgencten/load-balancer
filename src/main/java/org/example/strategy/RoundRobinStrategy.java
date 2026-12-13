package org.example.strategy;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class RoundRobinStrategy implements LoadBalancingStrategy {
    private AtomicInteger counter = new AtomicInteger(0);

    @Override
    public synchronized String selectBackendServer(List<String> backendServers) {
        int index = Math.floorMod(counter.getAndIncrement(), backendServers.size());
        return backendServers.get(index);
    }
}
