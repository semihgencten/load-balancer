# Java HTTP load balancer

Run a local HTTP proxy, send traffic to three simulated backends, and watch how routing and response times affect the workload. The dashboard lets you switch between Round Robin and Random, adjust each backend's delay, and stop or restart a server.

## Run the dashboard

With JDK 25 installed, run these commands from the repository root.

```bash
bash gradlew classes
java -cp build/classes/java/main:build/resources/main org.example.Dashboard
```

Open [http://localhost:9090](http://localhost:9090) and click **Start** for continuous traffic or **Send one** for a single request. Press **Ctrl+C** in the terminal to stop the servers.

The proxy listens on port 8080 and backends A, B, and C listen on 8081–8083. The dashboard polls [its monitoring API](http://localhost:9090/api/state) every 500 ms on port 9090, so polling stays outside the measured traffic. The screenshots below use a separate instance on ports 18080–18083.

## Equal traffic, different workloads

Set the rate to **30 req/s** and use **Round Robin** with the default delays of 50, 200, and 1,000 ms. In this run, each backend received 93 requests. A had finished all 93 while C still had nine active requests. Each request stays active longer on C, so more requests overlap there.

![Round Robin at 30 requests per second with 93 selections per backend and 0, 2, and 9 active requests on A, B, and C](docs/screenshots/round-robin.png)

## What happens when a backend stops

Click **Reset metrics** to pause traffic, wait for outstanding requests, and clear the counters. Select **Random**, stop B, and start traffic again. The proxy still selects B while it is offline. Each failed connection increments **Upstream failures** and returns HTTP 502 to the client. Click **Restart** to bring B back on the same port.

![Random routing with backend B stopped and 85 upstream failures while A and C continue serving requests](docs/screenshots/backend-offline.png)

## Tests and experiments

Run the unit and integration tests with `bash gradlew test`. The [learning plan](plan.md) includes the experiments, observed results, and next steps.
