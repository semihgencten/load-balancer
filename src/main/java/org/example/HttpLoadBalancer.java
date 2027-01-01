package org.example;


import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.example.strategy.LoadBalancingStrategy;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

public class HttpLoadBalancer {
    // List of backend servers urls to which the load balancer will forward requests
    private final List<String> backendServers;
    // client to send requests to backend servers
    private final HttpClient httpClient;
    private final ExecutorService clientExecutor;
    private final ExecutorService serverExecutor;

    private HttpServer httpServer;

    private final LoadBalancingStrategy loadBalancingStrategy;


    public HttpLoadBalancer(List<String> backendServers, LoadBalancingStrategy loadBalancingStrategy) {
        this.backendServers = backendServers;
        this.loadBalancingStrategy = Objects.requireNonNull(loadBalancingStrategy, "Load balancing strategy cannot be null");
        this.clientExecutor = Executors.newVirtualThreadPerTaskExecutor();
        this.serverExecutor = Executors.newVirtualThreadPerTaskExecutor();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(2))
                .executor(clientExecutor)
                .build();
    }
    /**
     * Function to start the load balancer and listen for incoming requests.
     */
    public void start(int port) throws IOException {
        start(new InetSocketAddress(port));
    }

    void start(InetSocketAddress address) throws IOException {
        this.httpServer = HttpServer.create(address, 0);
        httpServer.createContext("/", this::handle);
        httpServer.setExecutor(serverExecutor);
        httpServer.start();
        System.out.println("Load balancer started on port " + getPort());
    }

    public void handle(HttpExchange httpExchange) throws IOException {
        // selects which backend server to forward the request to
        String targetBaseUrl = loadBalancingStrategy.selectBackendServer(backendServers);
        // constructs the full URL to which the request will be forwarded
        String pathAndQuery = httpExchange.getRequestURI().getRawPath()
                + (httpExchange.getRequestURI().getRawQuery() != null
                ? "?" + httpExchange.getRequestURI().getRawQuery()
                : "");

        URI targetUri = URI.create(targetBaseUrl + pathAndQuery);
        // create the request to be forwarded to the backend server
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(targetUri)
                .timeout(java.time.Duration.ofSeconds(10));

        copyRequestHeaders(httpExchange, requestBuilder);
        byte[] requestBody = httpExchange.getRequestBody().readAllBytes();

        String method = httpExchange.getRequestMethod();
        if (method.equalsIgnoreCase("POST") || method.equalsIgnoreCase("PUT") || method.equalsIgnoreCase("PATCH")) {
            requestBuilder.method(method, HttpRequest.BodyPublishers.ofByteArray(requestBody));
        } else {
            requestBuilder.method(method, HttpRequest.BodyPublishers.noBody());
        }

        try {
            // send the request to the selected backend server and get the response
            HttpResponse<byte[]> upStreamResponse = httpClient.send(
                    requestBuilder.build(),
                    HttpResponse.BodyHandlers.ofByteArray()
            );
            copyResponseHeaders(upStreamResponse, httpExchange);

            byte[] responseBody = upStreamResponse.body();
            httpExchange.sendResponseHeaders(upStreamResponse.statusCode(), responseBody.length);
            try (OutputStream outputStream = httpExchange.getResponseBody()) {
                outputStream.write(responseBody);
            }

        } catch (Exception e) {
            byte[] err = ("Upstream error: " + e.getMessage()).getBytes(StandardCharsets.UTF_8);
            httpExchange.sendResponseHeaders(502, err.length);
            try (OutputStream os = httpExchange.getResponseBody()) {
                os.write(err);
            }
            throw new RuntimeException(e);
        } finally {
            httpExchange.close();
        }

    }

    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade", "content-length"
    );

    private void copyResponseHeaders(HttpResponse<?> upstreamResp, HttpExchange exchange) {
        Headers downstreamHeaders = exchange.getResponseHeaders();
        upstreamResp.headers().map().forEach((name, values) -> {
            if (!HOP_BY_HOP_HEADERS.contains(name.toLowerCase())) {
                downstreamHeaders.put(name, values);
            }
        });
    }

    public void stopHttpServer() {
        // Close in reverse order so handlers can finish using the client.
        try (clientExecutor; httpClient; serverExecutor) {
            if (httpServer != null) {
                httpServer.stop(0);
            }
        }
    }

    int getPort() {
        if (httpServer != null) {
            return httpServer.getAddress().getPort();
        }
        throw new IllegalStateException("HTTP server is not started yet.");
    }

    private static final Set<String> RESTRICTED_REQUEST_HEADERS = Set.of(
            "host", "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade",
            "content-length", "expect"
    );

    private void copyRequestHeaders(HttpExchange exchange, HttpRequest.Builder requestBuilder) {
        exchange.getRequestHeaders().forEach((name, values) -> {
            if (!RESTRICTED_REQUEST_HEADERS.contains(name.toLowerCase())) {
                for (String value : values) {
                    requestBuilder.header(name, value);
                }
            }
        });
    }

}
