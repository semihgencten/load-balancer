# Java load balancer learning plan

Build an interactive playground around the existing Java HTTP load balancer. Use real HTTP traffic to see how routing decisions affect workload, latency and failures.

**Next** — Phase 2, milestone 3. Check off tasks as you finish them. Record your results in the [session log](#session-log).

## How to use this plan across sessions

1. Read the latest log entry and choose one unchecked task.
2. Predict what you expect to observe. Ask for an explanation of the concept and design trade-offs before implementing it.
3. Write a focused test, implement the smallest change that passes it, then run the full suite with `bash gradlew test`.
4. Run the experiment, compare the results with your prediction and explain any difference.
5. Record what changed, what you learned and the next question to explore.

Suggested prompt for a new session:

> Read AGENTS.md and plan.md. Review my progress and guide me through the next unchecked task. Explain the concept using this project's Java code, help me design a test and let me try the implementation. Only edit code when I explicitly ask.

## Starting point

The initial review found 16 passing tests. Recheck the baseline when resuming after changes.

- [HttpLoadBalancer](src/main/java/org/example/HttpLoadBalancer.java) accepts HTTP requests, chooses a backend and forwards traffic using Java HttpClient and virtual threads.
- [LoadBalancingStrategy](src/main/java/org/example/strategy/LoadBalancingStrategy.java) separates selection from forwarding. Round Robin uses an atomic counter. Random supports an injectable random generator.
- [TestUtils](src/test/java/org/example/TestUtils.java) provides local HTTP servers on dynamically allocated ports.
- [Integration tests](src/test/java/org/example/HttpLoadBalancerIntegrationTest.java) exercise real HTTP forwarding. [Strategy tests](src/test/java/org/example/strategy) cover selection and concurrent calls.

## Phase 1 — Run the playground outside JUnit

**Goal** — Observe how request assignment order differs from completion order.

### Milestone 1 — Start three simulated backends

- [x] Add a standalone entry point that owns startup and shutdown.
- [x] Start backends A, B and C with distinct response identities. Suggested local ports are 8081, 8082 and 8083. Keep tests on dynamically assigned ports.
- [x] Start the existing load balancer on localhost port 8080 with Round Robin.
- [x] Send six sequential requests through the balancer. Verify the responses identify A, B, C, A, B, C.
- [x] Stop servers and release owned executors and clients, including after partial startup failures.

**Design exercise** — Review TestUtils.FakeServer. Which responsibilities could move into a reusable SimulatedBackend shared by tests and the playground? Keep the application independent of test sources.

### Milestone 2 — Introduce delays and concurrent traffic

- [x] Give A, B and C configurable delays of 50 ms, 200 ms and 1,000 ms.
- [x] Reuse one HttpClient in a traffic generator. Compare sequential requests with asynchronous requests or virtual threads.
- [x] Control request rate and limit outstanding work. Stop generating new traffic separately from waiting for outstanding responses.
- [x] Print request ID, responding backend, HTTP status and elapsed time measured with System.nanoTime().
- [x] Test concurrent forwarding through the entire proxy. Use a latch with a bounded wait to hold one request open while another finishes.

**Experiment** — Send 30 requests at 10 requests per second. Let all requests finish. With three available servers and no failures, each should receive 10 requests. Which responses finish out of order? Why would a sequential client hide this behavior?

**Checkpoint** — Run the experiment outside JUnit, shut down cleanly and rerun the original suite.

## Phase 2 — Measure and visualize real traffic

**Goal** — See how evenly distributed requests can produce uneven workloads.

### Milestone 3 — Collect thread-safe metrics

- [x] Track selections, active requests, completed responses, upstream failures and elapsed time per backend.
- [x] Define when a request becomes active and when it stops being active. Release the count on every exit path, including exceptions.
- [x] Distinguish a backend returning HTTP 500 from a failed connection. Decide how each contributes to the displayed success rate.
- [x] Calculate throughput over a time window. Add p50, p95 and p99 latency after the basic counters work.
- [x] Test successful requests, failed requests and concurrent increments. Hold a request open to verify the active count rises and returns to zero.

The balancer counts a selection when the strategy chooses a URL. The request becomes active just before `HttpClient.send()` and finishes when the response body arrives or the call throws. Total elapsed time includes both outcomes.

Success rate divides lifetime HTTP 2xx responses by all completed responses plus upstream failures. HTTP 500 counts as a completed response. A failed connection counts as an upstream failure and the proxy returns HTTP 502. Both lower the success rate.

Throughput divides the number of responses completed in the last 10 seconds by 10. The p50, p95 and p99 use the same responses and the nearest-rank method. An empty window reports zero throughput and zero latency.

Start with one metrics collector. When several consumers need the same events, explore the Observer pattern with RequestReceived, BackendSelected, RequestCompleted and RequestFailed. Keep rendering outside the routing strategies.

### Milestone 4 — Build a small dashboard

- [x] Serve a local monitoring API and dashboard on a separate port such as 9090 so polling stays out of the measured traffic.
- [x] Begin with HTML, CSS, vanilla JavaScript and periodic HTTP polling.
- [x] Show the client, balancer and backends. Display distribution bars, active counts, latency, throughput and errors.
- [x] Add controls for one request, start, pause, traffic rate, backend delay and strategy selection. Define what happens to outstanding requests on reset.
- [x] Add backend stop and restart controls for Phase 3.
- [ ] Optionally stream individual events with Server-Sent Events and animate real request paths using SVG. Use request IDs to match starts and completions.

Run `bash gradlew classes` followed by `java -cp build/classes/java/main:build/resources/main org.example.Dashboard` and open [the dashboard](http://localhost:9090). Press Ctrl+C to shut down the servers. The page polls `/api/state` every 500 ms. The client sends requests through port 8080 at a target rate of 1–100 requests per second with up to 100 outstanding.

Pause stops new scheduled requests. Reset pauses and waits for the dashboard client's outstanding requests to finish before replacing the metrics collectors. It preserves the settings and backend states. A stopped backend remains in the rotation until Phase 3 adds health checks.

**Experiment** — Run 1,000 requests against identical servers with each strategy. Compare counts. Then slow C to 1,000 ms and repeat under sustained concurrent traffic. Compare active counts while traffic is running and totals after it drains.

**Checkpoint** — Explain why C can have more active requests despite receiving the same number of assignments as A. Verify dashboard totals against backend observations.

## Phase 3 — Detect failures and manage the backend pool

**Goal** — Route around failed servers and bring recovered servers back safely.

### Milestone 5 — Model backends and availability

- [ ] Introduce a BackendServer abstraction as routing begins to need more than a URL. Separate stable configuration from mutable runtime state.
- [ ] Give a BackendPool responsibility for providing a consistent snapshot of eligible backends during concurrent health updates.
- [ ] Decide how to handle invalid initial configuration. Make null and empty input behavior consistent across strategies.
- [ ] Return HTTP 503 when no healthy backend is available at runtime. Test that selection is skipped.

### Milestone 6 — Implement active health checks

- [ ] Add a lightweight /health endpoint to simulated backends.
- [ ] Use ScheduledExecutorService to probe every configured backend, including unhealthy ones. Shut down the scheduler with the application.
- [ ] Start with a 2-second interval, 500 ms timeout, three consecutive failures to remove a backend and two consecutive successes to restore it.
- [ ] Reset the opposite streak after each result. Display health and recent transitions on the dashboard.
- [ ] Unit-test transitions with sequences of probe results. Avoid real-time sleeps in these tests.
- [ ] Integration-test removal, recovery, all servers unavailable and selection during health updates.
- [ ] Explore passive health checks using real traffic failures. Decide which failures indicate backend health problems.

**Experiment** — Stop C during steady traffic. Count failures before exclusion, measure detection time and restart C. Repeat with a single transient failure. What trade-off do the thresholds introduce?

**Checkpoint** — Healthy servers keep receiving traffic, an excluded server receives only probes, and a recovered server rejoins automatically.

## Phase 4 — Compare routing algorithms

**Goal** — Choose an algorithm based on measured workload and backend capacity. Replay the same traffic profile for each strategy.

### Milestone 7 — Least Active Requests

- [ ] Select the eligible backend with the fewest in-flight requests. Define a fair tie-breaker.
- [ ] Decide how selection and incrementing the active count work together when several threads choose simultaneously.
- [ ] Release the selected backend's reservation exactly once on success, failure, interruption and timeout.
- [ ] Unit-test ties and unequal loads. In an integration test, block one backend and verify the next request favors an idle one.

HTTP clients can reuse connections. Count active HTTP requests explicitly and explain how this differs from counting TCP connections.

**Experiment** — Repeat the slow-C scenario from Phase 2. Compare distribution, active requests, throughput and p95 latency with Round Robin. Does the result change when traffic is sequential?

### Milestone 8 — Weighted Round Robin

- [ ] Assign weights 5, 3 and 2. Define how invalid weights are handled.
- [ ] Test that a full ten-selection cycle allocates five, three and two selections respectively for a stable pool.
- [ ] Compare a simple weighted schedule with Smooth Weighted Round Robin. Measure consecutive selections of the same backend.
- [ ] Test removal and recovery of a weighted backend.

**Experiment** — Give each backend a different concurrency limit to simulate capacity. Compare equal and weighted routing under load. A delay alone allows many requests to run in parallel, so it may hide saturation.

**Optional extensions** — Explore weighted least connections for unequal capacities, IP hash for affinity, consistent hashing for membership changes, power of two choices for large pools and least response time for adaptive routing.

**Checkpoint** — Use measurements to explain when you would choose Round Robin, Random, Least Active Requests or Weighted Round Robin.

## Phase 5 — Resilience and HTTP behavior

**Goal** — Keep behavior predictable when requests fail, traffic spikes or servers shut down.

### Milestone 9 — Timeouts, retries and circuit breakers

- [ ] Make connection and request timeouts configurable. Test connection refusal (502), upstream timeout (504), no eligible backend (503) and forwarded backend responses (404 or 500).
- [ ] Review the broad exception handler in HttpLoadBalancer.handle. Avoid sending a second response after headers have been committed. Preserve interruption and ensure cleanup covers early failures.
- [ ] Begin retries with safe GET requests, a small attempt limit and an overall deadline. Track client requests separately from backend attempts.
- [ ] Simulate an order being created before its response times out. Explain how retrying POST could duplicate the operation.
- [ ] Implement closed, open and half-open circuit breaker states. Test transitions with a controllable clock and compare the breaker with health checks.

### Milestone 10 — Overload, shutdown and HTTP correctness

- [ ] Add a maximum in-flight request limit and explore rate limiting. Compare a burst with sustained traffic.
- [ ] Drain a backend by stopping new assignments while allowing existing requests to finish. Test graceful shutdown with a deadline.
- [ ] Test HEAD, 204 responses, DELETE with a body, encoded paths and queries, response headers and client disconnects.
- [ ] Review hop-by-hop headers and how forwarded client information should be handled.
- [ ] Compare buffered and streaming bodies under concurrent large transfers. Measure memory and latency.
- [ ] Increase local traffic gradually from 10 toward 500 requests per second within a fixed concurrency limit. Record achieved throughput, errors and the first bottleneck.

**Checkpoint** — Demonstrate a timeout, recovery, overload and graceful removal. Explain what the client observes and verify that active counts return to zero.

## Small improvements to make along the way

- [ ] Assert the received path as well as the query in forwardsRequestsWithPathAndQuery.
- [ ] Use the existing injectable random generator for deterministic routing assertions. Keep statistical distribution experiments separate from exact correctness checks.
- [ ] Give concurrency tests bounded waits so failures produce useful diagnostics.
- [ ] Keep simulation, routing, health checks and monitoring separate as they grow. Introduce abstractions when a concrete feature needs them.

## Session log

### Session — 2027-01-01

- **Phase and task** — Phase 1, milestones 1 and 2. Compare sequential and concurrent forwarding.
- **Prediction** — Round Robin will send 10 of the 30 concurrent requests to each backend. Later requests to A and B will finish while C is still processing earlier requests.
- **Setup** — Run `bash gradlew classes` then `java -cp build/classes/java/main org.example.Main`. The proxy listens on localhost port 8080. A, B and C use ports 8081–8083 with delays of 50, 200 and 1,000 ms. After six sequential requests, the generator submits 30 requests at 100 ms intervals with at most 10 outstanding and waits for all responses.
- **Observed results** — The sequential responses were A, B, C, A, B, C. All 30 concurrent responses returned HTTP 200, with 10 per backend. The first eight completions were requests 1, 2, 4, 5, 7, 8, 10 and 3. Request 3 took 1,014.4 ms on C. Request 10 took 58.7 ms on A. The program exited cleanly.
- **Explanation** — The sequential client waits for each response before sending the next request. With concurrent traffic, the proxy can forward more requests while C is busy. Round Robin chooses a backend when the proxy handles a request. Completion time depends on how long that backend takes to respond.
- **Tests run and outcome** — `bash gradlew test` passed all 18 tests. The new integration test held A open with a latch and verified that B returned HTTP 200 before A was released.
- **Next task or open question** — Phase 2, milestone 3. Track selections and active requests per backend. How many requests are active on C when A finishes its next request?

### Session — 2027-01-01

- **Phase and task** — Phase 2, milestone 3. Measure each backend's workload and response time.
- **Prediction** — Each backend will complete 12 requests. C will have the highest median latency.
- **Setup** — Run `bash gradlew test` and `java -cp build/classes/java/main org.example.Main`. Round Robin sends six sequential requests followed by 30 at 10 requests per second with at most 10 outstanding. A, B and C delay responses by 50, 200 and 1,000 ms.
- **Observed results** — Each backend received 12 selections and completed 12 responses with zero failures and zero active requests at shutdown. Each averaged 1.2 responses per second over the last 10 seconds. Median latencies were 57.7 ms on A, 208.1 ms on B and 1,006.3 ms on C.
- **Explanation** — Round Robin distributes selections evenly. C takes longer to finish each request, so more requests can overlap there.
- **Tests run and outcome** — All 21 tests passed. The collector counted 2,000 concurrent updates and expired samples at the 10-second boundary. Integration tests verified HTTP 500 versus connection failure and observed A's active count fall from one to zero after release.
- **Next task or open question** — Phase 2, milestone 4. Expose the snapshots on a separate monitoring port and display the active counts during traffic.

### Session — 2027-01-01

- **Phase and task** — Phase 2, milestone 4. Compare the dashboard metrics with actual backend responses.
- **Prediction** — Round Robin will distribute selections evenly. Slowing C will increase its active count.
- **Setup** — Start the dashboard and keep its client paused. Set all delays to 50 ms. For each strategy, reset metrics and send 1,000 GET requests to `http://localhost:8080/` at 100 requests per second with up to 100 concurrent clients. Sample `http://localhost:9090/api/state` every 25 submissions after the first 100. Repeat with C at 1,000 ms.
- **Observed results** — Each row reports A, B and C in order. All response bodies matched the dashboard totals and all active counts returned to zero.

| Strategy | C delay | Responses | Peak sampled active |
| --- | ---: | --- | --- |
| Round Robin | 50 ms | 334, 333, 333 | 2, 2, 2 |
| Round Robin | 1,000 ms | 334, 333, 333 | 2, 2, 34 |
| Random | 50 ms | 320, 340, 340 | 4, 4, 4 |
| Random | 1,000 ms | 325, 316, 359 | 4, 5, 49 |

- **Explanation** — Round Robin assigns about 33 requests per second to each backend. At 1,000 ms per response, C has roughly 33 requests in progress at once. At 50 ms, A and B each average fewer than two.
- **Tests run and outcome** — All 23 tests passed. WebKit verified the controls, polling and mobile layout. The integration tests covered reset during an active request and stop and restart on the same port.
- **Next task or open question** — Phase 3, milestone 5. Model backend availability and route only to eligible servers.

Copy this template after each session. Include enough detail to reproduce the experiment.

### Session — YYYY-MM-DD

- **Phase and task**
- **Prediction**
- **Setup** — Strategy, delays, request rate, concurrency limit and duration
- **Observed results** — Counts, latency, failures and unexpected behavior
- **Explanation**
- **Tests run and outcome**
- **Next task or open question**
