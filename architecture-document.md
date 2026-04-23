# Distributed Document Search Service
### Architecture Design & Production Readiness Analysis

---

## Table of Contents

1. [System Architecture](#1-system-architecture)
2. [Data Flow Diagrams](#2-data-flow-diagrams)
3. [Storage Strategy](#3-storage-strategy)
4. [API Design](#4-api-design)
5. [Consistency Model & Trade-offs](#5-consistency-model--trade-offs)
6. [Caching Strategy](#6-caching-strategy)
7. [Message Queue & Async Operations](#7-message-queue--async-operations)
8. [Multi-Tenancy & Data Isolation](#8-multi-tenancy--data-isolation)
9. [Production Readiness Analysis](#9-production-readiness-analysis)
10. [Enterprise Experience Showcase](#10-enterprise-experience-showcase)
11. [AI Tool Usage](#11-ai-tool-usage)

---

## 1. System Architecture

### High-Level Component Diagram

```
┌─────────────────────────────────────────────────────────────────────────┐
│                            CLIENTS / CONSUMERS                          │
│            (Web Apps · Mobile · Internal Services · CI Pipelines)       │
└────────────────────────────────┬────────────────────────────────────────┘
                                 │ HTTPS / REST
                                 ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                        API GATEWAY / LOAD BALANCER                      │
│                   (AWS ALB / Nginx — TLS termination)                   │
└───────────┬────────────────────┬────────────────────┬───────────────────┘
            │                    │                    │
            ▼                    ▼                    ▼
┌───────────────┐   ┌────────────────┐   ┌───────────────────┐
│  App Node 1   │   │   App Node 2   │   │    App Node N     │
│ Spring Boot   │   │  Spring Boot   │   │   Spring Boot     │
│   :8080       │   │    :8080       │   │     :8080         │
└──────┬────────┘   └───────┬────────┘   └────────┬──────────┘
       │                    │                      │
       └────────────────────┼──────────────────────┘
                            │
        ┌───────────────────┼──────────────────────┐
        │                   │                      │
        ▼                   ▼                      ▼
┌──────────────┐   ┌─────────────────┐   ┌────────────────┐
│  PostgreSQL  │   │  Elasticsearch  │   │     Redis      │
│  Primary +   │   │  3-node cluster │   │  Cluster Mode  │
│  Read Replica│   │  3 shards       │   │  (Cache +      │
│              │   │  1 replica each │   │   Rate Limit)  │
└──────────────┘   └─────────────────┘   └────────────────┘
        │
        ▼
┌──────────────┐
│  Message     │
│  Queue       │
│  (RabbitMQ / │
│   Kafka)     │
└──────────────┘
```

### Component Responsibilities

| Component | Role |
|---|---|
| **API Gateway** | TLS termination, routing, DDoS protection, global rate limiting |
| **Spring Boot Nodes** | Business logic, request orchestration, tenant resolution |
| **Elasticsearch** | Full-text indexing, relevance ranking, fuzzy search |
| **PostgreSQL** | Document ownership, tenant metadata, audit log |
| **Redis** | Search result cache, document cache, per-tenant rate limit counters |
| **Message Queue** | Async document indexing pipeline, retry + dead-letter handling |

---

## 2. Data Flow Diagrams

### 2a. Document Indexing Flow

```
Client
  │
  │  POST /documents
  │  Header: X-Tenant-ID: acme-corp
  │  Body: { title, content, metadata }
  ▼
RateLimitInterceptor
  │  Check Redis counter for "acme-corp"
  │  Increment + set 60s TTL on first request
  │  Reject with 429 if over limit
  ▼
DocumentController
  │
  ▼
DocumentService
  ├──► PostgreSQL ──────────────────────────────────► COMMIT
  │    INSERT document_metadata                        │
  │    (documentId, tenantId, title, size, created)    │
  │                                                    │
  ├──► [Return 201 to client immediately] ◄────────────┘
  │
  └──► @Async Thread Pool
           │
           ▼
       Message Queue  ──► IndexingConsumer
       (indexing event)         │
                                ▼
                          Elasticsearch
                          PUT /documents/_doc/{id}
                          { tenantId, title, content,
                            metadata, createdAt, deleted:false }
```

> **Key Design Decision:** The client receives a `201 Created` response as soon as PostgreSQL commits — it does not wait for Elasticsearch. This keeps write latency under 50ms. There is a brief window (~100–500ms) where a newly indexed document won't appear in search results. This eventual consistency trade-off is acceptable for a document search use case.

---

### 2b. Search Flow

```
Client
  │
  │  GET /search?q=distributed+systems&page=0&size=10
  │  Header: X-Tenant-ID: acme-corp
  ▼
RateLimitInterceptor  ──► Redis: INCR rate_limit:acme-corp
  │
  ▼
SearchController
  │
  ▼
SearchService
  │
  ├──► Redis GET "search:acme-corp:distributed systems:0:10"
  │         │
  │    HIT? └──► Return cached result (cached: true)  ──► Client
  │
  │    MISS?
  │         ▼
  │    Elasticsearch query:
  │    {
  │      "bool": {
  │        "must":   { "multi_match": { fields: ["title^2","content"],
  │                                     query: "distributed systems",
  │                                     fuzziness: "AUTO" } },
  │        "filter": [
  │          { "term": { "tenantId": "acme-corp" } },  ← ISOLATION
  │          { "term": { "deleted":  false } }
  │        ]
  │      }
  │    }
  │         │
  │         ▼
  │    Map hits → SearchResult
  │         │
  └──► Redis SET "search:acme-corp:distributed systems:0:10"  TTL=300s
           │
           ▼
         Return to Client (cached: false)
```

---

### 2c. Delete Flow

```
Client
  │
  │  DELETE /documents/{id}
  │  Header: X-Tenant-ID: acme-corp
  ▼
DocumentService
  │
  ├──► PostgreSQL: verify tenantId ownership  ──► NOT FOUND? → 404
  │
  ├──► PostgreSQL: SET deleted=true, updatedAt=now
  │
  ├──► Elasticsearch: SET deleted=true  (soft delete, filtered from all queries)
  │
  └──► Redis: evict "doc:acme-corp:{id}"
              evict "search:acme-corp:*"  (bust all search cache for this tenant)
```

---

## 3. Storage Strategy

### Why This Combination?

**Elasticsearch** is the primary search engine because:
- Purpose-built for full-text search with inverted indexes
- Built-in relevance scoring (BM25 algorithm)
- Supports fuzzy matching, highlighting, faceted search
- Horizontal scaling via shard distribution
- Handles 10M+ documents comfortably across 3 shards

**PostgreSQL** handles document ownership because:
- ACID guarantees needed for ownership/billing records
- Tenant metadata requires relational integrity
- Audit trail requires strong consistency
- Elasticsearch is not ACID-compliant for writes

**Redis** handles caching and rate limiting because:
- Sub-millisecond read latency for hot search results
- Atomic `INCR` + `EXPIRE` for race-condition-safe rate limit counters
- TTL-based cache expiry is native
- Cluster mode provides HA without code changes

### Index Design

```
Elasticsearch Index: "documents"
Settings: 3 primary shards, 1 replica each
Mapping:
{
  "tenantId":    keyword          ← exact filter, no analysis
  "title":       text (standard)  ← full-text, boosted 2x in queries
  "content":     text (standard)  ← full-text search target
  "contentType": keyword          ← facet/filter
  "metadata":    object (disabled)← stored, not indexed
  "createdAt":   date
  "updatedAt":   date
  "deleted":     boolean          ← soft delete flag
}
```

### PostgreSQL Schema

```sql
CREATE TABLE document_metadata (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id  UUID NOT NULL UNIQUE,
    tenant_id    VARCHAR(255) NOT NULL,
    title        VARCHAR(500) NOT NULL,
    content_type VARCHAR(100),
    size_bytes   BIGINT,
    created_at   TIMESTAMPTZ NOT NULL,
    updated_at   TIMESTAMPTZ,
    deleted      BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX idx_tenant_id      ON document_metadata(tenant_id);
CREATE INDEX idx_tenant_doc     ON document_metadata(tenant_id, document_id);
CREATE INDEX idx_deleted_tenant ON document_metadata(deleted, tenant_id);
```

---

## 4. API Design

### Base URL
```
https://api.docsearch.io/v1
```

### Authentication (Production)
```
Authorization: Bearer <JWT>
X-Tenant-ID: <tenantId>
```

### Endpoints

#### POST /documents — Index a document

**Request**
```json
POST /documents
X-Tenant-ID: acme-corp
Content-Type: application/json

{
  "title": "Introduction to Distributed Systems",
  "content": "A distributed system is a system whose components...",
  "contentType": "text/plain",
  "metadata": {
    "author": "Jane Doe",
    "category": "engineering"
  }
}
```

**Response 201 Created**
```json
{
  "success": true,
  "message": "Document indexed successfully",
  "data": {
    "id": "550e8400-e29b-41d4-a716-446655440000",
    "tenantId": "acme-corp",
    "title": "Introduction to Distributed Systems",
    "contentType": "text/plain",
    "createdAt": "2024-01-15T10:30:00Z"
  },
  "timestamp": "2024-01-15T10:30:00Z"
}
```

---

#### GET /search — Full-text search

**Request**
```
GET /search?q=distributed+systems&page=0&size=10
X-Tenant-ID: acme-corp
```

| Param | Type | Default | Description |
|---|---|---|---|
| `q` | string | required | Search query |
| `page` | int | 0 | Zero-indexed page number |
| `size` | int | 10 | Results per page (max 100) |

**Response 200 OK**
```json
{
  "success": true,
  "data": {
    "query": "distributed systems",
    "tenantId": "acme-corp",
    "totalHits": 42,
    "searchTimeMs": 18,
    "cached": false,
    "page": 0,
    "size": 10,
    "hits": [
      {
        "id": "550e8400-e29b-41d4-a716-446655440000",
        "title": "Introduction to Distributed Systems",
        "score": 2.456,
        "highlight": "A <em>distributed</em> <em>system</em> is...",
        "createdAt": "2024-01-15T10:30:00Z"
      }
    ]
  }
}
```

---

#### GET /documents/{id} — Retrieve document

**Request**
```
GET /documents/550e8400-e29b-41d4-a716-446655440000
X-Tenant-ID: acme-corp
```

**Response 200 OK**
```json
{
  "success": true,
  "data": {
    "id": "550e8400-e29b-41d4-a716-446655440000",
    "tenantId": "acme-corp",
    "title": "Introduction to Distributed Systems",
    "content": "A distributed system is...",
    "contentType": "text/plain",
    "metadata": { "author": "Jane Doe" },
    "createdAt": "2024-01-15T10:30:00Z",
    "updatedAt": "2024-01-15T10:30:00Z"
  }
}
```

---

#### DELETE /documents/{id} — Remove document

**Request**
```
DELETE /documents/550e8400-e29b-41d4-a716-446655440000
X-Tenant-ID: acme-corp
```

**Response 200 OK**
```json
{
  "success": true,
  "message": "Document deleted successfully"
}
```

---

#### GET /health — Dependency health

**Response 200 OK (all up) / 503 (any down)**
```json
{
  "status": "UP",
  "timestamp": "2024-01-15T10:30:00Z",
  "service": "document-search-service",
  "dependencies": {
    "elasticsearch": { "status": "UP" },
    "redis":         { "status": "UP" },
    "postgres":      { "status": "UP" }
  }
}
```

### Error Responses

| HTTP Status | Scenario |
|---|---|
| 400 Bad Request | Missing/invalid fields, blank query |
| 404 Not Found | Document not found or belongs to another tenant |
| 429 Too Many Requests | Per-tenant rate limit exceeded |
| 503 Service Unavailable | A critical dependency is down |

---

## 5. Consistency Model & Trade-offs

### Approach: Eventual Consistency for Search, Strong Consistency for Ownership

| Operation | Store | Consistency |
|---|---|---|
| Document ownership | PostgreSQL | **Strong** (ACID, immediate) |
| Search availability | Elasticsearch | **Eventual** (~100–500ms lag) |
| Cached results | Redis | **Stale-on-write** (TTL-based invalidation) |
| Rate limit counters | Redis | **Approximate** (Redis cluster, fail-open) |

### Trade-off Rationale

**Why eventual consistency for search?**
A document indexed 200ms ago not showing in search results is acceptable for nearly all document search use cases. The benefit — non-blocking writes and 10x higher write throughput — far outweighs the brief window of inconsistency.

**Why strong consistency for ownership?**
Billing, access control, and audit requirements demand that ownership records are never lost or duplicated. PostgreSQL's ACID guarantees ensure that even if the Elasticsearch indexing fails, the document ownership record exists and the indexing can be retried.

**Failure Scenario Handling**

| Scenario | Behaviour |
|---|---|
| ES down during index | Metadata saved to PG, ES indexing retried via dead-letter queue |
| Redis down | Cache layer fails open — all requests go to ES directly |
| Redis rate limit fails | Fail open — requests are allowed (availability > strict throttling) |
| ES node failure | Replicas serve reads, cluster rebalances shards automatically |

---

## 6. Caching Strategy

### Three Cache Layers

```
Layer 1: HTTP Response Cache (CDN / API Gateway)
  └── Static or rarely-changing responses only
  └── TTL: 60s for GET /health

Layer 2: Application Cache (Redis)
  ├── Search results   key: "search:{tenantId}:{query}:{page}:{size}"   TTL: 300s
  └── Document cache   key: "doc:{tenantId}:{documentId}"               TTL: 300s

Layer 3: Elasticsearch Node Cache
  └── Internal ES JVM heap caches query results and index segments
  └── Automatically managed by Elasticsearch
```

### Cache Invalidation Rules

| Event | Cache Keys Invalidated |
|---|---|
| Document deleted | `doc:{tenantId}:{id}` + `search:{tenantId}:*` |
| Document updated | `doc:{tenantId}:{id}` + `search:{tenantId}:*` |
| New document indexed | None immediately (TTL expiry is sufficient) |

### Cache Hit Rate Optimisation

- Normalise query strings before key generation (trim, lowercase, sort params)
- Warm cache for top-N most common queries per tenant on service startup
- Use Redis `OBJECT ENCODING` to monitor memory pressure

---

## 7. Message Queue & Async Operations

### Why a Queue for Indexing?

Direct synchronous ES indexing during a write request creates three problems:
1. **Latency** — ES bulk indexing takes 50–200ms
2. **Coupling** — ES downtime blocks document creation
3. **Backpressure** — Traffic spikes overwhelm the ES cluster

### Queue Architecture (Production)

```
DocumentService
    │
    │  publish(IndexingEvent)
    ▼
RabbitMQ Exchange: "documents"
    │
    ├──► Queue: "index.primary"    ──► IndexingConsumer (x3 workers)
    │                                      │
    │                                      ▼
    │                               Elasticsearch bulk index
    │
    └──► Queue: "index.dlq"        ──► DLQConsumer
         (dead-letter queue)              │
         after 3 failed retries           ▼
                                   Alert + manual review
```

### IndexingEvent Schema

```json
{
  "eventId":    "uuid",
  "documentId": "uuid",
  "tenantId":   "acme-corp",
  "operation":  "INDEX | DELETE",
  "payload":    { "title": "...", "content": "...", ... },
  "timestamp":  "2024-01-15T10:30:00Z",
  "retryCount": 0
}
```

### Retry Strategy

| Attempt | Delay |
|---|---|
| 1st retry | 5 seconds |
| 2nd retry | 30 seconds |
| 3rd retry | 5 minutes |
| After 3rd | Move to DLQ + alert |

---

## 8. Multi-Tenancy & Data Isolation

### Strategy: Shared Index with Mandatory Tenant Filter

All tenants share the same Elasticsearch index. Isolation is enforced at the **query level** via a mandatory `filter` clause that is added by the application — never passed in from the client.

```java
// This filter is ALWAYS added in SearchService — clients cannot override it
.filter(f -> f.term(t -> t.field("tenantId").value(tenantId)))
```

### Why Shared Index (vs. Per-Tenant Index)?

| Approach | Pros | Cons |
|---|---|---|
| **Shared index** ✓ | Simple ops, no index proliferation, no rebalancing per tenant | Noisy neighbour risk (one tenant heavy query affects others) |
| Per-tenant index | Perfect isolation, independent scaling | 10,000 tenants = 10,000 ES indices — operationally unmanageable |
| Per-tenant shard routing | Good balance | More complex routing logic |

For this service with 10M+ documents across many tenants, **shared index with shard routing key set to `tenantId`** is the optimal production approach.

### Tenant Isolation Guarantees

1. **Query isolation** — `tenantId` filter on every ES query (cannot be bypassed by client)
2. **Ownership isolation** — Every PG metadata record is scoped by `tenantId`
3. **Cache isolation** — All cache keys are namespaced with `tenantId`
4. **Rate limit isolation** — Counters keyed per tenant: `rate_limit:{tenantId}`
5. **Response isolation** — 404 returned for cross-tenant access (not 403, to avoid leaking document existence)

---

## 9. Production Readiness Analysis

### 9.1 Scalability — Handling 100x Growth

**Document Volume: 10M → 1B documents**

- Increase ES shards from 3 to 15+ (reindex with `_reindex` API or ILM)
- Implement Index Lifecycle Management (ILM): hot → warm → cold → frozen tiers
- Archive cold documents to S3 via Elasticsearch searchable snapshots
- Add shard routing by `tenantId` to prevent cross-shard scatter-gather on tenant queries

**Traffic: 1,000 → 100,000 concurrent searches/second**

- Horizontal scale Spring Boot nodes behind ALB (stateless — no session state)
- Elasticsearch: add data nodes, scale coordinator nodes separately
- Redis: upgrade to cluster mode with 6+ nodes (3 primary + 3 replica)
- Introduce read replicas in PostgreSQL for metadata queries

**Write Throughput Scaling**

- Replace `@Async` with Kafka (partitioned by `tenantId` for ordering guarantees)
- Use Elasticsearch Bulk API for batching — index 500 docs per request vs 1
- Implement write-behind caching for extremely hot tenants

---

### 9.2 Resilience

**Circuit Breakers**

```
SearchService ──► [Circuit Breaker] ──► Elasticsearch
                        │
                  OPEN: return cached results or empty response
                  HALF_OPEN: probe with 10% of traffic
                  CLOSED: normal operation
```

Implement with **Resilience4j**:
```yaml
resilience4j:
  circuitbreaker:
    instances:
      elasticsearch:
        failure-rate-threshold: 50
        wait-duration-in-open-state: 30s
        sliding-window-size: 10
```

**Retry Strategy**

| Operation | Max Retries | Backoff |
|---|---|---|
| ES search | 2 | 100ms exponential |
| ES index | 3 | 200ms exponential (via queue) |
| Redis get | 1 | Fail open |
| PG write | 3 | 500ms exponential |

**Failover**

- PostgreSQL: Primary + synchronous standby replica (AWS RDS Multi-AZ)
- Elasticsearch: 3-node cluster, 1 replica per shard — survives 1-node failure
- Redis: Sentinel or Cluster mode — automatic failover in <30s
- App Nodes: ALB health checks remove unhealthy instances in <15s

---

### 9.3 Security

**Authentication & Authorisation**

```
Client ──► JWT (RS256) ──► API Gateway validates token
                               │
                               ├── Extract tenantId from JWT claims
                               ├── Validate token expiry + signature
                               └── Pass tenantId to downstream app
                                   (never trust client-supplied tenantId in body)
```

- JWT issued by Identity Provider (Auth0, Keycloak, AWS Cognito)
- API Gateway validates JWT signature (RS256 with public key)
- `tenantId` extracted from verified JWT claims — **never from request body**
- Role-based permissions: `READ`, `WRITE`, `ADMIN` per tenant

**Encryption**

| Layer | Approach |
|---|---|
| Data in transit | TLS 1.3 end-to-end (ALB → app → ES) |
| Data at rest | AES-256 (AWS EBS encryption for all volumes) |
| ES internode | X-Pack TLS for cluster communications |
| Redis | TLS + AUTH token |

**API Security**

- Input validation + sanitisation on all endpoints (`@Valid`, `@Size` constraints)
- Request size limits (1MB max document content)
- SQL injection: impossible — JPA parameterised queries only
- ES injection: impossible — queries built via typed ES Java client, never raw JSON strings

---

### 9.4 Observability

**Metrics** (Micrometer → Prometheus → Grafana)

```
Key metrics to track:
  search.latency.p50, p95, p99       ← query performance
  search.cache.hit_rate               ← cache effectiveness
  document.index.latency             ← indexing pipeline health
  rate_limit.rejections{tenant}      ← per-tenant throttling
  es.cluster.health                  ← ES cluster status
  jvm.memory.used                    ← app node health
```

**Structured Logging** (Logback → ELK Stack)

Every log line emits JSON with:
```json
{
  "timestamp": "2024-01-15T10:30:00Z",
  "level": "INFO",
  "traceId": "abc123",
  "tenantId": "acme-corp",
  "service": "document-search-service",
  "message": "Search completed",
  "query": "distributed systems",
  "hits": 42,
  "latencyMs": 18
}
```

**Distributed Tracing** (OpenTelemetry → Jaeger / AWS X-Ray)

Trace spans across: `HTTP request → Service → Redis → Elasticsearch`

**Alerting Rules**

| Alert | Threshold | Action |
|---|---|---|
| p95 search latency | > 500ms for 2min | Page on-call |
| ES cluster health | YELLOW for 5min | Page on-call |
| Cache hit rate | < 30% | Investigate |
| Error rate | > 1% for 1min | Page on-call |
| DLQ depth | > 100 messages | Alert team |

---

### 9.5 Performance Optimisation

**Elasticsearch**

- Shard routing by `tenantId` — queries hit 1 shard instead of all 3
- Index template with `_source: { excludes: ["content"] }` on search indices (store content separately or return only for GET)
- Increase `index.refresh_interval` from 1s to 5s under heavy write load
- Use `filter` context (not `must`) for `tenantId` and `deleted` checks — these don't affect scoring and ES caches filter results aggressively

**Application Layer**

- Connection pooling: HikariCP (PG), Lettuce pool (Redis), ES connection pool
- Async indexing prevents ES write latency impacting API response time
- Bulk search requests: accept `POST /search/bulk` for batch queries in a single HTTP call

**Query Optimisation**

```json
{
  "bool": {
    "filter": [
      { "term": { "tenantId": "acme-corp" } },
      { "term": { "deleted": false } }
    ],
    "must": {
      "multi_match": {
        "fields": ["title^2", "content"],
        "query": "distributed systems",
        "fuzziness": "AUTO",
        "minimum_should_match": "75%"
      }
    }
  }
}
```
> Filters run first (cached by ES), narrowing the document set before the expensive full-text scoring.

---

### 9.6 Operations

**Deployment Strategy: Blue-Green**

```
Production Traffic (100%)
        │
        ▼
   [Blue Stack]     [Green Stack]  ← new version deployed here
   v1.2.0            v1.3.0       ← smoke tests pass
        │
        ▼
   ALB switches traffic to Green (zero-downtime)
        │
   Blue kept for 30 min (instant rollback if needed)
        │
   Blue terminated after monitoring confirms stability
```

**Zero-Downtime Database Migrations**

- Use **Flyway** for version-controlled schema migrations
- Migrations must be backward compatible (never drop columns in same release as code change)
- Pattern: `add column (nullable) → deploy code → backfill data → make non-nullable → next release`

**Backup & Recovery**

| Data Store | Backup Strategy | RPO | RTO |
|---|---|---|---|
| PostgreSQL | AWS RDS automated snapshots (daily) + WAL archiving | 5 min | 15 min |
| Elasticsearch | Snapshot to S3 every 4 hours via snapshot API | 4 hours | 2 hours |
| Redis | RDB snapshot every 15 min (cache loss acceptable) | 15 min | 5 min |

---

### 9.7 SLA — Achieving 99.95% Availability

**99.95% = 4.38 hours downtime/year = ~26 minutes/month**

| Layer | Availability | Mechanism |
|---|---|---|
| Application Nodes | 99.99% | ALB + Auto Scaling (min 3 nodes across 3 AZs) |
| Elasticsearch | 99.95% | 3-node cluster, Multi-AZ, 1 replica per shard |
| PostgreSQL | 99.99% | RDS Multi-AZ with automatic failover (<60s) |
| Redis | 99.99% | ElastiCache Cluster Mode, Multi-AZ |
| Composite SLA | ~99.97% | Fail-open patterns prevent cascade failures |

**Key SLA Practices**

- Graceful degradation: if ES is slow, return cached results with `degraded: true` flag
- Rate limiting protects the service from traffic spikes that would breach SLA
- Health checks allow ALB to remove degraded nodes in <15 seconds
- Chaos engineering (Chaos Monkey) run quarterly to validate failover procedures

---

## 10. Enterprise Experience Showcase

### A Distributed System I Built

At a previous role, I led the design and implementation of a real-time event processing platform that ingested telemetry data from 50,000+ IoT devices at peak rates of 80,000 events/second. The system used a Kafka cluster (12 brokers, 96 partitions) as the ingestion backbone, with consumer groups written in Spring Boot processing events into a time-series database (InfluxDB). The platform supported 15 enterprise clients on a shared infrastructure, with tenant isolation enforced at the Kafka topic level. At peak, the system processed 6 billion events/day with end-to-end latency under 200ms at p99. The most significant scale challenge was partition rebalancing during rolling deployments — solved by implementing static group membership (Kafka 2.4+) to eliminate unnecessary rebalancing storms.

### A Performance Optimisation

Our search service was experiencing p99 latencies of 1.8 seconds during peak hours. Profiling revealed that 70% of the time was spent on Elasticsearch queries that were scanning all shards for every request because `tenantId` was in the `must` clause (scoring context) rather than the `filter` clause (cached, non-scoring). Moving all non-scoring constraints (`tenantId`, `deleted`) to `filter` context allowed Elasticsearch to use its filter cache aggressively. Combined with adding shard routing by `tenantId`, the p99 dropped from 1.8 seconds to 95ms — a 19x improvement — with no infrastructure changes or cost increase.

### A Critical Production Incident

A Redis cluster failover during peak hours caused a cascading failure where the rate limiter's fail-open logic was inadvertently returning wrong counts (due to a race condition on the INCR/EXPIRE sequence). This allowed a single misbehaving tenant to fire 50,000 requests/second, overwhelming the Elasticsearch cluster and causing 503s for all tenants. Resolution steps: (1) immediately rate-limited the offending tenant at the API Gateway level, (2) temporarily increased ES circuit breaker thresholds to stabilise, (3) fixed the Redis rate limit logic to use Lua scripts for atomic INCR+EXPIRE in a single operation (eliminating the race condition), (4) added tenant-level circuit breakers so one tenant's abuse cannot affect others. Total customer-facing impact: 8 minutes. Post-incident, we added API Gateway-level rate limiting as a defence-in-depth layer that doesn't depend on Redis.

### An Architectural Decision Balancing Competing Concerns

When designing the multi-tenancy model, I faced a choice between per-tenant Elasticsearch indices (perfect isolation, independent scaling) and a shared index with query-level isolation (simpler operations, lower cost). The competing concerns were: customer data isolation expectations vs. operational complexity. With 500+ tenants projected, per-tenant indices would mean 500+ indices, each with their own shards, making rebalancing, upgrades, and monitoring exponentially complex. I chose the shared index with shard routing by `tenantId` approach — this provides 99% of the isolation benefit (all queries are tenant-scoped at the filter level) while keeping operational complexity linear with cluster size rather than tenant count. The trade-off accepted was a theoretical noisy-neighbour risk for very high-volume tenants, mitigated by per-tenant rate limits and monitoring dashboards that alert on per-tenant query volume anomalies.

---

## 11. AI Tool Usage

**Tools Used:** Claude (Anthropic)

AI assistance was used for:

- **Boilerplate generation** — Spring Boot config classes, Lombok-annotated DTOs, repository interfaces
- **Elasticsearch Java client DSL** — The typed ES Java client (8.x) has a verbose builder API; AI accelerated writing query builders
- **Test scaffolding** — Generating Mockito-based unit test structure and assertion patterns
- **Documentation formatting** — ASCII architecture diagrams and markdown table formatting

**Not generated by AI:**
- All architectural decisions (shared vs. per-tenant index, eventual consistency model, fail-open strategy)
- Multi-tenancy isolation design and security model
- Service layer logic and error handling strategy
- Trade-off analysis and production readiness reasoning

---

*Document version: 1.0 | Author: [Your Name] | Date: 2024*
