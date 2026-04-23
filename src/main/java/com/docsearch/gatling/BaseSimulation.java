package com.docsearch.gatling;

import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

import static io.gatling.javaapi.http.HttpDsl.http;

/**
 * Base class for all Document Search Service simulations.
 *
 * Responsibilities:
 * - Define shared HTTP protocol (base URL, headers, connection settings)
 * - Provide constants for SLA thresholds used in assertions
 * - Provide helper to build the base URL from system property or default
 *
 * All simulations MUST extend this class.
 */
public abstract class BaseSimulation extends Simulation {

    protected static final int P95_THRESHOLD_MS = 500;
    protected static final int P99_THRESHOLD_MS = 1000;
    protected static final double MIN_SUCCESS_PCT = 99.0;
    protected static final double TARGET_RPS = 1000.0;

    protected static final String BASE_URL = System.getProperty(
            "baseUrl", "http://localhost:8080"
    );

    protected HttpProtocolBuilder httpProtocol(String tenantId) {
        return http
                .baseUrl(BASE_URL)
                .header("X-Tenant-ID", tenantId)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .shareConnections();
    }

    protected HttpProtocolBuilder httpProtocolWithFeederTenant() {
        return http
                .baseUrl(BASE_URL)
                .header("X-Tenant-ID", "#{tenant}")
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .shareConnections();
    }
}
