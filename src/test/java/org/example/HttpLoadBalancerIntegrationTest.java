package org.example;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.example.strategy.LoadBalancingStrategy;
import org.example.strategy.RandomStrategy;
import org.example.strategy.RoundRobinStrategy;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void forwardsSecondRequestWhileFirstBackendIsBlocked() throws Exception {
        var firstArrived = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var first = TestUtils.startFakeServer(exchange -> {
            try (exchange) {
                firstArrived.countDown();
                try {
                    if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                        exchange.sendResponseHeaders(504, -1);
                        return;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
                exchange.sendResponseHeaders(200, 1);
                exchange.getResponseBody().write('A');
            }
        });
        backends = List.of(first);
        startWithBackends(List.of(first, TestUtils.startFakeServer(200, "B")));

        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + loadBalancer.getPort() + "/"))
                .build();
        try (var client = HttpClient.newHttpClient()) {
            var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            try {
                assertTrue(firstArrived.await(2, TimeUnit.SECONDS), "First request did not reach A");
                var second = client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                        .get(2, TimeUnit.SECONDS);
                assertEquals(200, second.statusCode());
                assertEquals("B", second.body());
                assertFalse(pending.isDone(), "A should still be waiting");
                var stats = loadBalancer.metricsSnapshot();
                assertEquals(1, stats.get(first.baseUrl()).active());
                assertEquals(0, stats.get(first.baseUrl()).completedResponses());
                assertEquals(0, stats.get(backends.get(1).baseUrl()).active());
                assertEquals(1, stats.get(backends.get(1).baseUrl()).completedResponses());
            } finally {
                releaseFirst.countDown();
            }
            var response = pending.get(2, TimeUnit.SECONDS);
            assertEquals(200, response.statusCode());
            assertEquals("A", response.body());
            var finished = loadBalancer.metricsSnapshot().get(first.baseUrl());
            assertEquals(0, finished.active());
            assertEquals(1, finished.completedResponses());
        }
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
    void distinguishesHttpErrorsFromConnectionFailures() throws Exception {
        var backend = TestUtils.startFakeServer(exchange -> {
            try (exchange) {
                int status = exchange.getRequestURI().getPath().equals("/ok") ? 200 : 500;
                exchange.sendResponseHeaders(status, -1);
            }
        });
        startWithBackends(List.of(backend));
        int port = loadBalancer.getPort();
        assertEquals(200, TestUtils.sendRequestToLoadBalancer(port, "/ok").statusCode());
        assertEquals(500, TestUtils.sendRequestToLoadBalancer(port, "/error").statusCode());
        var responses = loadBalancer.metricsSnapshot().get(backend.baseUrl());
        assertEquals(2, responses.completedResponses());
        assertEquals(0, responses.upstreamFailures());
        assertEquals(0.5, responses.successRate());

        backend.stop();
        assertEquals(502, TestUtils.sendRequestToLoadBalancer(port, "/offline").statusCode());
        var stats = loadBalancer.metricsSnapshot().get(backend.baseUrl());
        assertEquals(3, stats.selections());
        assertEquals(0, stats.active());
        assertEquals(2, stats.completedResponses());
        assertEquals(1, stats.upstreamFailures());
        assertEquals(1.0 / 3, stats.successRate());
        assertEquals(responses.p95(), stats.p95());
        assertEquals(2, responses.selections());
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
