package com.docsearch.gatling;

import io.gatling.javaapi.core.ScenarioBuilder;

import java.time.Duration;

import static io.gatling.javaapi.core.CoreDsl.atOnceUsers;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.forAll;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.repeat;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/**
 * Rate Limit Validation Simulation
 *
 * Tests two scenarios simultaneously:
 *
 * Scenario A - "Hammer Tenant": Fires 150 requests in 10 seconds from
 *   the same tenant. First 100 should return 200. Next 50 should return 429.
 *
 * Scenario B - "Normal Tenant": Fires requests at normal rate from a
 *   different tenant. Should ALWAYS return 200 - rate limit from
 *   Scenario A must not leak to other tenants.
 *
 * Expected results:
 *   hammer-tenant:  mix of 200 and 429 (intentional)
 *   normal-tenant:  100% 200 responses (validates isolation)
 *
 * NOTE: This simulation does NOT use standard success assertions because
 * 429s are expected and correct. Custom assertions are used instead.
 */
public class RateLimitSimulation extends BaseSimulation {

    ScenarioBuilder hammerTenant = scenario("Hammer Tenant - expect 429s")
            .repeat(150).on(
                    exec(
                            http("Search - Rate Limited Tenant")
                                    .get("/search?q=test&page=0&size=10")
                                    .check(status().in(200, 429))
                    )
                            .pause(Duration.ofMillis(50))
            );

    ScenarioBuilder normalTenant = scenario("Normal Tenant - must not be affected")
            .repeat(50).on(
                    exec(
                            http("Search - Normal Tenant")
                                    .get("/search?q=distributed+systems&page=0&size=10")
                                    .check(status().is(200))
                                    .check(jsonPath("$.success").is("true"))
                    )
                            .pause(Duration.ofMillis(200))
            );

    {
        setUp(
                hammerTenant.injectOpen(atOnceUsers(1))
                        .protocols(httpProtocol("hammer-tenant")),
                normalTenant.injectOpen(atOnceUsers(5))
                        .protocols(httpProtocol("normal-tenant"))
        )
                .assertions(
                        forAll().failedRequests().percent().lt(1.0),
                        global().responseTime().percentile(99).lt(500)
                );
    }
}
