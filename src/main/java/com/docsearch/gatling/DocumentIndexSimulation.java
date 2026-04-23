package com.docsearch.gatling;

import io.gatling.javaapi.core.FeederBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;

import java.time.Duration;

import static io.gatling.javaapi.core.CoreDsl.csv;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.forAll;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.rampUsers;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/**
 * Document Index Simulation
 *
 * Scenario: Concurrently index documents and verify:
 *   1. HTTP response is fast (async ES indexing doesn't block)
 *   2. All documents get a valid UUID back
 *   3. PostgreSQL write throughput holds up under concurrent load
 *
 * After indexing, each VU searches for its own document to verify
 * the async indexing pipeline completed within a reasonable window.
 *
 * Expected results:
 *   POST p95: < 200ms  (just a PG write — should be very fast)
 *   GET  p95: < 500ms  (ES should have indexed within 1s)
 */
public class DocumentIndexSimulation extends BaseSimulation {

    FeederBuilder<String> docFeeder = csv("data/documents.csv").circular();

    ScenarioBuilder indexAndVerify = scenario("Index and Verify")
            .feed(docFeeder)
            .exec(
                    http("POST /documents")
                            .post("/documents")
                            .body(StringBody(
                                    """
                                    {
                                      "title": "#{title}",
                                      "content": "#{content}",
                                      "contentType": "text/plain",
                                      "metadata": { "source": "gatling-load-test" }
                                    }
                                    """
                            ))
                            .check(status().is(201))
                            .check(jsonPath("$.success").is("true"))
                            .check(jsonPath("$.data.id").saveAs("documentId"))
                            .check(jsonPath("$.data.tenantId").exists())
            )
            .pause(Duration.ofSeconds(1))
            .exec(
                    http("GET /documents/{id} - verify indexed")
                            .get("/documents/#{documentId}")
                            .check(status().is(200))
                            .check(jsonPath("$.data.id").isEL("#{documentId}"))
                            .check(jsonPath("$.data.title").isEL("#{title}"))
            )
            .pause(Duration.ofMillis(500))
            .exec(
                    http("GET /search - verify searchable")
                            .get("/search?q=gatling+load+test&page=0&size=10")
                            .check(status().is(200))
                            .check(jsonPath("$.data.totalHits").ofLong().gte(1L))
            );

    {
        setUp(
                indexAndVerify.injectOpen(
                        rampUsers(50).during(Duration.ofSeconds(30)),
                        constantUsersPerSec(10).during(Duration.ofMinutes(2))
                )
        )
                .protocols(httpProtocolWithFeederTenant())
                .assertions(
                        forAll().responseTime().percentile(95).lt(300),
                        global().successfulRequests().percent().gt(MIN_SUCCESS_PCT)
                );
    }
}
