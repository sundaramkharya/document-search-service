package com.docsearch.gatling;

import io.gatling.javaapi.core.ScenarioBuilder;

import java.time.Duration;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.pause;
import static io.gatling.javaapi.core.CoreDsl.rampUsers;
import static io.gatling.javaapi.core.CoreDsl.repeat;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/**
 * Warm Cache Search Simulation
 *
 * Scenario: All virtual users search for the SAME query ("distributed systems").
 * After the first request, all subsequent results come from Redis cache.
 *
 * Expected results on local Docker:
 *   Cache hit path:  p95 < 50ms
 *   Cache miss path: p95 < 300ms (first 10-20 requests only)
 *
 * SLA assertion: p95 < 500ms (generous — this should pass easily if Redis is up)
 */
public class WarmCacheSearchSimulation extends BaseSimulation {

    private static final String TENANT_ID = "warm-cache-tenant";
    private static final String FIXED_QUERY = "distributed+systems";

    ScenarioBuilder warmCacheSearch = scenario("Warm Cache Search")
            .exec(
                    http("Search - Cache Miss (first hit)")
                            .get("/search?q=" + FIXED_QUERY + "&page=0&size=10")
                            .check(status().is(200))
                            .check(jsonPath("$.success").is("true"))
                            .check(jsonPath("$.data.hits").exists())
            )
            .pause(Duration.ofMillis(100))
            .repeat(10).on(
                    exec(
                            http("Search - Cache Hit")
                                    .get("/search?q=" + FIXED_QUERY + "&page=0&size=10")
                                    .check(status().is(200))
                                    .check(jsonPath("$.success").is("true"))
                                    .check(jsonPath("$.data.cached").is("true"))
                    )
                            .pause(Duration.ofMillis(50))
            );

    {
        setUp(
                warmCacheSearch.injectOpen(
                        rampUsers(200).during(Duration.ofSeconds(30)),
                        constantUsersPerSec(50).during(Duration.ofMinutes(2))
                )
        )
                .protocols(httpProtocol(TENANT_ID))
                .assertions(
                        global().responseTime().percentile(95).lt(P95_THRESHOLD_MS),
                        global().responseTime().percentile(99).lt(P99_THRESHOLD_MS),
                        global().successfulRequests().percent().gt(MIN_SUCCESS_PCT),
                        global().requestsPerSec().gt(500.0)
                );
    }
}
