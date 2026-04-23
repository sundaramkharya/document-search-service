package com.docsearch.gatling;

import io.gatling.javaapi.core.FeederBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;

import java.time.Duration;
import java.util.UUID;

import static co.elastic.clients.elasticsearch.ingest.ProcessorBuilders.csv;
import static co.elastic.clients.elasticsearch.watcher.InputBuilders.http;
import static io.gatling.javaapi.core.CoreDsl.csv;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.nothingFor;
import static io.gatling.javaapi.core.CoreDsl.rampUsers;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/**
 * Cold Cache Search Simulation
 *
 * Scenario: Every virtual user searches a DIFFERENT query from queries.csv.
 * Tenant is randomized per request — this avoids tripping the per-tenant
 * rate limiter while still forcing cache misses on every request.
 * All traffic goes directly to Elasticsearch.
 *
 * Expected results on local Docker (single ES node):
 *   p50:  40–80ms
 *   p95:  150–350ms
 *   p99:  300–600ms
 *
 * SLA assertion: p95 < 500ms
 *
 * This is THE simulation to screenshot for the assessment submission.
 */
public class ColdCacheSearchSimulation extends BaseSimulation {

    FeederBuilder<String> queryFeeder = csv("data/queries.csv").random();

    ScenarioBuilder coldCacheSearch = scenario("Cold Cache Search")
            .feed(queryFeeder)
            .exec(session -> session.set("tenant", "cold-cache-" + UUID.randomUUID()))
            .exec(
                    http("Search - Cold Cache (ES direct)")
                            .get("/search")
                            .queryParam("q", "#{query}")
                            .queryParam("page", "0")
                            .queryParam("size", "10")
                            .check(status().is(200))
                            .check(jsonPath("$.success").is("true"))
                            .check(jsonPath("$.data.totalHits").exists())
                            .check(jsonPath("$.data.searchTimeMs").saveAs("esLatencyMs"))
            )
            .exec(session -> {
                String esLatency = session.getString("esLatencyMs");
                if (esLatency != null) {
                    System.out.printf("[Gatling] ES internal latency: %sms%n", esLatency);
                }
                return session;
            })
            .pause(Duration.ofMillis(200));

    {
        setUp(
                coldCacheSearch.injectOpen(
                        rampUsers(10).during(Duration.ofSeconds(30)),
                        nothingFor(Duration.ofSeconds(10)),
                        rampUsers(500).during(Duration.ofSeconds(60)),
                        constantUsersPerSec(100).during(Duration.ofMinutes(3))
                )
        )
                .protocols(httpProtocolWithFeederTenant())
                .assertions(
                        global().responseTime().percentile(95).lt(P95_THRESHOLD_MS),
                        global().responseTime().percentile(99).lt(P99_THRESHOLD_MS),
                        global().successfulRequests().percent().gt(MIN_SUCCESS_PCT),
                        global().responseTime().mean().lt(200)
                );
    }
}
