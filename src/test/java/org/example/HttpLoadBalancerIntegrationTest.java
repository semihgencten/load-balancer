package org.example;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicReference;

import org.example.strategy.LoadBalancingStrategy;
import org.example.strategy.RandomStrategy;
import org.example.strategy.RoundRobinStrategy;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

public class HttpLoadBalancerIntegrationTest {
    List<TestUtils.FakeServer> backends;
    HttpLoadBalancer loadBalancer;

    private void startWithBackends(List<TestUtils.FakeServer> servers) throws IOException {
        startWithBackends(servers, new RoundRobinStrategy());
    }

    private void startWithBackends(List<TestUtils.FakeServer> servers, LoadBalancingStrategy strategy) throws IOException {
        this.backends = servers;
        List<String> urls = servers.stream().map(TestUtils.FakeServer::baseUrl).toList();
        this.loadBalancer = new HttpLoadBalancer(urls, strategy);
        this.loadBalancer.start(0);
    }

    @AfterEach
    void tearDown() {
        TestUtils.stopServers(backends);
        if (loadBalancer != null) {
            loadBalancer.stopHttpServer();
        }
    }

    @Test
    void forwardsRequestsRoundRobin() throws Exception {
        // Arrange
        startWithBackends(TestUtils.startFakeServers(2));
        
        // Act
        HttpResponse<String> response1 = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), "/test");
        HttpResponse<String> response2 = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), "/test");
        HttpResponse<String> response3 = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), "/test");

        // Assert
        assertEquals("Server 1", response1.body());
        assertEquals("Server 2", response2.body());
        assertEquals("Server 1", response3.body());
        assertEquals(200, response1.statusCode());
        assertEquals(200, response2.statusCode());
        assertEquals(200, response3.statusCode());
    }

    @Test
    void forwardsRequestsWithPathAndQuery() throws Exception {
        // Arrange
        AtomicReference<URI> receivedUri = new AtomicReference<>();
        TestUtils.FakeServer backend = TestUtils.startFakeServer(exchange -> {
            receivedUri.set(exchange.getRequestURI());
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            } finally {
                exchange.close();
            }
        }); 
        String path = "/test";
        String query = "param1=value1&param2=value2";

        startWithBackends(List.of(backend));

        // Act
        HttpResponse<String> response = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), path + "?" + query);

        // Assert
        assertEquals("ok", response.body());
        assertEquals(200, response.statusCode());
        assertEquals("param1=value1&param2=value2", receivedUri.get().getQuery());
    }

    @Test
    void hanldePostRequests() throws Exception {
        // Arrange
        AtomicReference<String> receivedBody = new AtomicReference<>();
        AtomicReference<String> receivedMethod = new AtomicReference<>();
        TestUtils.FakeServer backend = TestUtils.startFakeServer(exchange -> {
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            receivedMethod.set(exchange.getRequestMethod());
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            } finally {
                exchange.close();
            }
        }); 
        String path = "/test";
        String requestBody = "This is a test request body";
        startWithBackends(List.of(backend));

        // Act
        HttpResponse<String> response = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), path, requestBody);

        // Assert
        assertEquals("ok", response.body());
        assertEquals(200, response.statusCode());
        assertEquals("This is a test request body", receivedBody.get());
        assertEquals("POST", receivedMethod.get());
    }

    @Test
    void forwardsRequestHeaders() throws Exception {
        // Arrange
        AtomicReference<String> receivedHeader = new AtomicReference<>();
        TestUtils.FakeServer backend = TestUtils.startFakeServer(exchange -> {
            receivedHeader.set(exchange.getRequestHeaders().getFirst("X-Custom-Header"));
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            } finally {
                exchange.close();
            }
        }); 
        String path = "/test";
        String requestBody = "This is a test request body";
        String customHeaderValue = "CustomValue";
        startWithBackends(List.of(backend));

        // Act
        HttpResponse<String> response = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), path, requestBody, customHeaderValue);

        // Assert
        assertEquals("ok", response.body());
        assertEquals(200, response.statusCode());
        assertEquals("CustomValue", receivedHeader.get());
    }

    @Test
    void handlesBackendServerError() throws Exception {
        // Arrange
        startWithBackends(TestUtils.startFakeServers(1));
        TestUtils.stopServers(backends); // Stop the backend server to simulate an unreachable upstream

        // Act
        HttpResponse<String> response = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), "/test");

        // Assert
        assertEquals(502, response.statusCode());
        assertTrue(response.body().startsWith("Upstream error:"));
    }

    @Test
    void forwardsRequestsUsingRandomStrategy() throws Exception {
        // Arrange
        startWithBackends(TestUtils.startFakeServers(2), new RandomStrategy());
        Set<String> validBodies = Set.of("Server 1", "Server 2");
        Set<String> observedBodies = new HashSet<>();

        // Act
        for (int i = 0; i < 30; i++) {
            HttpResponse<String> response = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), "/test");
            assertEquals(200, response.statusCode());
            assertTrue(validBodies.contains(response.body()), "Unexpected response body: " + response.body());
            observedBodies.add(response.body());
        }

        // Assert
        assertEquals(validBodies, observedBodies);
    }
}
