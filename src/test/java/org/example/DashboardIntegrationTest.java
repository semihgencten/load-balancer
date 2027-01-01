package org.example;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import org.junit.jupiter.api.Test;

class DashboardIntegrationTest {
    @Test
    void pollingStaysSeparateAndResetDrainsOutstandingTraffic() throws Exception {
        try (var dashboard = new Dashboard(0, 0, 0); var client = HttpClient.newHttpClient()) {
            var api = new Api(client, dashboard.port());
            assertEquals(3, api.state().split("\"selections\":0").length - 1);
            api.post("delay", "A 500");
            api.post("send", "");
            api.await("\"active\":1");
            api.post("reset", "");
            String cleared = api.await("\"resetting\":false");
            assertTrue(cleared.contains("\"pending\":0"));
            assertEquals(3, cleared.split("\"selections\":0").length - 1);
        }
    }

    @Test
    void stoppedBackendFailsAndRestartRestoresTheSameRoute() throws Exception {
        try (var dashboard = new Dashboard(0, 0, 0); var client = HttpClient.newHttpClient()) {
            var api = new Api(client, dashboard.port());
            api.post("stop", "A");
            api.post("send", "");
            assertTrue(api.await("\"pending\":0").contains("\"failures\":1"));
            api.post("restart", "A");
            api.post("strategy", "round-robin");
            api.post("send", "");
            String recovered = api.await("\"pending\":0");
            assertTrue(recovered.contains("\"responses\":1"));
            assertTrue(recovered.contains("\"failures\":1"));
        }
    }

    private record Api(HttpClient client, int port) {
        String state() throws IOException, InterruptedException {
            return send(request("state").build());
        }

        void post(String action, String value) throws IOException, InterruptedException {
            send(request(action).header("X-Dashboard", "1")
                    .POST(HttpRequest.BodyPublishers.ofString(value)).build());
        }

        private HttpRequest.Builder request(String action) {
            return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/" + action))
                    .timeout(Duration.ofSeconds(2));
        }

        private String send(HttpRequest request) throws IOException, InterruptedException {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
            return response.body();
        }

        String await(String expected) throws IOException, InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                String state = state();
                if (state.contains(expected)) {
                    return state;
                }
                Thread.sleep(20);
            }
            return fail("Timed out waiting for " + expected);
        }
    }
}
