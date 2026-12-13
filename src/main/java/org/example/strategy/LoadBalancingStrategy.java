package org.example.strategy;

import java.util.List;

public interface LoadBalancingStrategy {
    String selectBackendServer(List<String> backendServers);
}
