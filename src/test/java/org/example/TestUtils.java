package org.example;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.Builder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

public final class TestUtils {

    private TestUtils() {
        // Private constructor to prevent instantiation
    }

    public record FakeServer(HttpServer httpServer, String baseUrl) {
        public void stop() {
            httpServer.stop(0);
        }
    }
    // 
    public static FakeServer startFakeServer(HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", handler);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();

        String baseUrl = "http://localhost:" + server.getAddress().getPort();
        return new FakeServer(server, baseUrl);
    }

    // Overload to start a fake server with a specific response
    public static FakeServer startFakeServer(int statusCode, String responseBody) throws IOException {
        return startFakeServer(exchange -> {
            exchange.getRequestBody().readAllBytes(); // Consume the request body
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusCode, bytes.length);
            
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            } finally {
                exchange.close();
            }
        });
    }

    public static List<FakeServer> startFakeServers(int count) {
        List<FakeServer> servers = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                servers.add(startFakeServer(200, "Server " + (i + 1)));
            }
            return servers;
        } catch (IOException e) {
            stopServers(servers);
            throw new RuntimeException("Failed to start fake servers", e);
        }
    }



    public static void stopServers(List<FakeServer> servers) {
        if (servers == null) return;
        for (FakeServer server : servers) {
            if (server != null) {
                server.stop();
            }
        }
    }

    public static HttpResponse<String> sendRequestToLoadBalancer(int port, String path) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .build();
        
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    public static HttpResponse<String> sendRequestToLoadBalancer(int port, String path, String body) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path));
                
        if (body != null) {
            ((Builder) requestBuilder).POST(HttpRequest.BodyPublishers.ofString(body));
        } else {
            ((Builder) requestBuilder).GET();
        }
        HttpRequest request = requestBuilder.build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

        public static HttpResponse<String> sendRequestToLoadBalancer(int port, String path, String body, String customHeader) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path));
                
        if (body != null) {
            ((Builder) requestBuilder).POST(HttpRequest.BodyPublishers.ofString(body));
        } else {
            ((Builder) requestBuilder).GET();
        }
        if (customHeader != null) {
            requestBuilder.header("X-Custom-Header", customHeader);
        }
        HttpRequest request = requestBuilder.build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
