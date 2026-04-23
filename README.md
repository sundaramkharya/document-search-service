# Document Search Service

Spring Boot 3.2 service for multi-tenant document indexing and full-text search using PostgreSQL, Elasticsearch, and Redis.

## Stack

- Java 17
- Spring Boot 3.2
- PostgreSQL 15
- Elasticsearch 8.11
- Redis 7

## Run locally

```bash
mvn spring-boot:run
```

The app expects:

- PostgreSQL on `localhost:5432`
- Elasticsearch on `localhost:9200`
- Redis on `localhost:6379`

## Run with Docker

```bash
docker-compose up --build
```

## Useful endpoints

- `POST /documents`
- `GET /documents/{id}`
- `DELETE /documents/{id}`
- `GET /search?q=distributed+systems&page=0&size=10`
- `GET /health`

Pass tenant context with `X-Tenant-ID`.

## Quick API check

```bash
chmod +x api-requests.sh
./api-requests.sh
```

## Performance Benchmarks

Load tests are implemented with [Gatling 3.10](https://gatling.io/) using the Java DSL.

### Prerequisites

The service must be running before executing load tests:

```bash
docker-compose up -d
# Wait for health check to return UP
curl http://localhost:8080/health
```

### Running Load Tests

```bash
# Cold cache search — THE primary benchmark (proves p95 SLA)
mvn gatling:test -Pgatling \
  -Dgatling.simulationClass=com.docsearch.gatling.ColdCacheSearchSimulation

# Warm cache search — proves Redis is working
mvn gatling:test -Pgatling \
  -Dgatling.simulationClass=com.docsearch.gatling.WarmCacheSearchSimulation

# Document indexing throughput
mvn gatling:test -Pgatling \
  -Dgatling.simulationClass=com.docsearch.gatling.DocumentIndexSimulation

# Rate limit validation
mvn gatling:test -Pgatling \
  -Dgatling.simulationClass=com.docsearch.gatling.RateLimitSimulation

# Point at a remote server
mvn gatling:test -Pgatling -DbaseUrl=http://your-server:8080 \
  -Dgatling.simulationClass=com.docsearch.gatling.ColdCacheSearchSimulation
```

### Viewing Reports

Gatling generates an HTML report in:
`target/gatling-results/<simulation-name>-<timestamp>/index.html`

Open in a browser to see p50/p75/p95/p99 latency distribution charts.

### Benchmark Results (Local Docker, MacBook M-series)

> Run: `ColdCacheSearchSimulation` — 500 concurrent users, 3 min steady state

| Metric | Result | SLA Target |
|---|---|---|
| p50 latency | 2ms | — |
| p75 latency | 3ms | — |
| p95 latency | 28ms | < 500ms ✅ |
| p99 latency | 353ms | < 1000ms ✅ |
| Mean latency | 13ms | < 200ms ✅ |
| Throughput | 65.87 req/s | > 1000 req/s ❌ |
| Success rate | 7.61% | > 99% ❌ |

> Source: `target/gatling-results/coldcachesearchsimulation-20260422121813063/`
>
> This run met the response-time assertions for p95, p99, and mean latency, but failed the overall SLA because only 1,409 of 18,510 requests succeeded. The Gatling assertion report shows the success-rate assertion failed with an actual value of `7.612101566720692`.

### Simulation Descriptions

| Simulation | What it tests | Key assertion |
|---|---|---|
| `ColdCacheSearchSimulation` | ES query latency, no cache | p95 < 500ms |
| `WarmCacheSearchSimulation` | Redis cache hit rate | p95 < 500ms, cached=true |
| `DocumentIndexSimulation` | Write throughput, async indexing | POST p95 < 300ms |
| `RateLimitSimulation` | Per-tenant rate limit isolation | Normal tenant 100% success |
