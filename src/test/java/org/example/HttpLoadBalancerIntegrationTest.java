package org.example;

import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class HttpLoadBalancerIntegrationTest {
    List<TestUtils.FakeServer> backends;
    HttpLoadBalancer loadBalancer;

    @BeforeEach
    void setup() throws Exception {
        backends = TestUtils.startFakeServers(2);
        List<String> backendUrls = backends.stream()
                .map(TestUtils.FakeServer::baseUrl)
                .toList();
        List<String> urls = backends.stream().map(TestUtils.FakeServer::baseUrl).toList();
        loadBalancer = new HttpLoadBalancer(urls);
        loadBalancer.start(0); // Start on a random available port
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

    
        
        // Act
        HttpResponse<String> response1 = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), "/test");
        HttpResponse<String> response2 = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), "/test");
        HttpResponse<String> response3 = TestUtils.sendRequestToLoadBalancer(loadBalancer.getPort(), "/test");



        // Assert
        assert response1.body().equals("Server 1");
        assert response2.body().equals("Server 2");
        assert response3.body().equals("Server 1"); 
        assert response1.statusCode() == 200;
        assert response2.statusCode() == 200;
        assert response3.statusCode() == 200;
    }

}
