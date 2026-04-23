# Distributed Document Search Service

## 1. Architecture Design

### Overview

This service is designed as a multi-tenant document search platform that can index and search millions of documents with low latency. The architecture separates transactional metadata storage from full-text search so that each layer can scale according to its purpose.

### High-Level System Architecture

```mermaid
flowchart TD
    A["Clients / Internal Consumers"] --> B["API Gateway / Load Balancer"]
    B --> C["Document Search Service"]
    C --> D["PostgreSQL"]
    C --> E["Elasticsearch"]
    C --> F["Redis"]
    C --> G["Message Queue"]
    G --> H["Async Indexing Worker"]
    H --> E
```

### Component Responsibilities

- `API Gateway / Load Balancer`: routes traffic, enforces request limits, and handles TLS termination.
- `Document Search Service`: exposes REST APIs for indexing, search, retrieval, and deletion.
- `PostgreSQL`: stores document metadata, tenant ownership, audit information, and operational records.
- `Elasticsearch`: stores searchable document content and supports full-text search with ranking.
- `Redis`: caches hot search results and document reads, and stores per-tenant rate-limit counters.
- `Message Queue`: decouples document submission from asynchronous indexing.
- `Async Indexing Worker`: consumes indexing events and updates the search index.

### Data Flow

#### Document Indexing Flow

```mermaid
sequenceDiagram
    participant Client
    participant API as Search Service
    participant PG as PostgreSQL
    participant MQ as Message Queue
    participant Worker as Indexing Worker
    participant ES as Elasticsearch

    Client->>API: POST /documents
    API->>PG: Save metadata and tenant ownership
    API->>MQ: Publish indexing event
    API-->>Client: 201 Created
    MQ->>Worker: Consume event
    Worker->>ES: Index searchable content
```

#### Search Flow

```mermaid
sequenceDiagram
    participant Client
    participant API as Search Service
    participant Redis
    participant ES as Elasticsearch

    Client->>API: GET /search?q=...&tenant=...
    API->>Redis: Check cache
    alt Cache hit
        Redis-->>API: Cached results
        API-->>Client: Search response
    else Cache miss
        API->>ES: Execute tenant-filtered search
        ES-->>API: Ranked search results
        API->>Redis: Store cache entry
        API-->>Client: Search response
    end
```

### Database and Storage Strategy

#### Elasticsearch

Elasticsearch is used as the main search engine because it is purpose-built for full-text search. It provides inverted indexes, relevance ranking, fuzzy matching, and horizontal scaling across shards. For a system expected to handle millions of documents, this is a better fit than using a relational database alone for search.

#### PostgreSQL

PostgreSQL is used for metadata and ownership records because it offers strong consistency and reliable transactional behavior. This is important for document identity, tenant ownership, audit trails, and operations where correctness matters more than search flexibility.

#### Redis

Redis is used as a cache and rate-limiting store. It reduces repeated load on Elasticsearch for common queries and improves response times for frequently accessed documents. It is also a good fit for per-tenant counters because increment and expiry operations are fast and simple.

### API Design

#### Endpoints

- `POST /documents`
- `GET /search?q={query}&tenant={tenantId}`
- `GET /documents/{id}`
- `DELETE /documents/{id}`
- `GET /health`

#### Example: Index Document

Request:

```http
POST /documents
X-Tenant-ID: tenant-alpha
Content-Type: application/json
```

```json
{
  "title": "Introduction to Distributed Systems",
  "content": "A distributed system is a collection of independent services working together.",
  "contentType": "text/plain",
  "metadata": {
    "author": "Jane Doe",
    "category": "engineering"
  }
}
```

Response:

```json
{
  "success": true,
  "message": "Document indexed successfully",
  "data": {
    "id": "6c9d0c7e-6e9f-4e99-bb94-2abf4d9c4f9f",
    "tenantId": "tenant-alpha",
    "title": "Introduction to Distributed Systems"
  }
}
```

#### Example: Search

Request:

```http
GET /search?q=distributed systems&tenant=tenant-alpha&page=0&size=10
```

Response:

```json
{
  "success": true,
  "data": {
    "query": "distributed systems",
    "tenantId": "tenant-alpha",
    "totalHits": 42,
    "searchTimeMs": 28,
    "cached": false,
    "page": 0,
    "size": 10,
    "hits": [
      {
        "id": "6c9d0c7e-6e9f-4e99-bb94-2abf4d9c4f9f",
        "title": "Introduction to Distributed Systems",
        "contentType": "text/plain",
        "score": 1.92
      }
    ]
  }
}
```

### Consistency Model and Trade-Offs

The service uses a mixed consistency model:

- `PostgreSQL writes`: strongly consistent
- `Elasticsearch indexing`: eventually consistent
- `Redis cache`: eventually consistent and best-effort

This means a newly created document can be accepted and committed in PostgreSQL before it becomes searchable in Elasticsearch. That trade-off reduces write latency and improves throughput, but it introduces a short delay before the document appears in search results.

This is acceptable for search workloads because fast ingestion and search scale are usually more important than immediate search visibility.

### Caching Strategy

Caching is used at multiple layers:

- `Search result cache`: stores hot tenant-specific queries in Redis with a short TTL.
- `Document cache`: stores frequently fetched document details in Redis.
- `Connection pooling`: reduces repeated connection setup overhead at the application layer.

Cache keys are tenant-aware so that results are isolated by tenant and cannot leak across customers.

### Message Queue for Asynchronous Operations

A message queue is used between document submission and Elasticsearch indexing. This prevents clients from waiting on indexing and improves resilience under burst load.

Benefits:

- absorbs spikes in document ingestion
- supports retries for temporary Elasticsearch failures
- allows dead-letter handling for failed indexing events
- separates API performance from indexing performance

### Multi-Tenancy and Data Isolation

The service follows a shared-platform, tenant-isolated design.

Isolation is enforced through:

- tenant-scoped metadata records in PostgreSQL
- tenant filters on every Elasticsearch query
- tenant-specific cache keys in Redis
- per-tenant rate limiting

This approach keeps operations simpler than maintaining one search cluster or index per tenant, while still providing practical tenant isolation at the application and data-access layers.

## 2. Production Readiness Analysis

### Scalability

To support 100x growth in documents and traffic, the system should scale horizontally across all stateless and distributed components.

- Add more application instances behind a load balancer.
- Expand Elasticsearch with more data nodes and shard planning.
- Use Redis cluster mode for cache and rate limiting.
- Add PostgreSQL read replicas for read-heavy metadata access.
- Move high-volume indexing fully to queue-based batch processing.

For very large datasets, index lifecycle policies should be used so older data can be moved to lower-cost storage tiers while remaining searchable if needed.

### Resilience

Production resilience would require:

- circuit breakers around Elasticsearch and Redis calls
- retry policies with backoff for transient failures
- dead-letter queues for failed indexing events
- health checks and automatic instance replacement
- failover support for PostgreSQL, Elasticsearch, and Redis

If Elasticsearch becomes unavailable, the service should fail gracefully, return a controlled error, and continue to serve cached responses where possible.

### Security

Security should include:

- authentication using JWT or an enterprise identity provider
- role-based authorization per tenant
- encrypted traffic using TLS in transit
- encryption at rest for databases, indexes, and backups
- request validation and payload size limits
- audit logs for sensitive actions

Tenant identity should come from validated authentication claims rather than relying only on a request header in production.

### Observability

The production service should expose:

- metrics for latency, throughput, error rate, cache hit rate, and indexing lag
- structured logs with tenant ID, trace ID, request path, and failure reason
- distributed tracing across API, cache, database, queue, and search engine

This would help engineers quickly identify whether a slowdown comes from PostgreSQL, Redis, Elasticsearch, or the indexing pipeline.

### Performance

Performance can be improved through:

- careful PostgreSQL indexing for metadata queries
- good Elasticsearch shard sizing and refresh settings
- tenant-aware query filters
- cache warming for common searches
- bulk indexing for write-heavy workloads
- regular cleanup of stale or archived data

Load testing should be run regularly to validate p95 latency, throughput, and behavior under concurrency.

### Operations

For production deployment:

- containerize the service and deploy with rolling or blue-green deployments
- use infrastructure as code for repeatable environments
- implement automated backups and restore testing
- monitor queue depth, disk usage, and search cluster health
- support zero-downtime deployments and rollback procedures

Backup and recovery should cover PostgreSQL, Elasticsearch snapshots, and important Redis operational state where needed.

### SLA Considerations: 99.95% Availability

To achieve 99.95% availability, the service must minimize both planned and unplanned downtime.

This requires:

- multi-zone or multi-region deployment for critical dependencies
- no single point of failure in the API or search tier
- fast failover for data stores
- proactive alerting and on-call response
- tested incident runbooks
- controlled release strategies with rollback support

High availability is not only about infrastructure. It also depends on strong monitoring, quick recovery, and safe operational practices.

## 3. Enterprise Experience Showcase

### Similar Distributed System

I worked on an ETL-based enterprise system that had already been built and was later moved from an on-premises environment to the cloud. The platform handled more than a million transactions a day and supported business-critical data processing for about six to seven downstream teams and stakeholders. My role was to make sure the daily processing ran smoothly, the mapped data remained correct, and all dependent teams received accurate outputs on time.

The system was important because any delay or data issue affected business users as well as other dependent teams. My work focused on reliability, daily operational stability, and making sure the delivered data could be trusted. That experience helped me build a strong understanding of how distributed data systems behave in real business environments, especially when accuracy matters as much as scale.

### Performance Optimization

In one case, I noticed during daily monitoring that a data mapping and data engineering process was taking longer than expected. The job had to query multiple large tables and perform joins and unions on tables containing millions of records. As data volume grew, those operations became slower and reports started getting close to the SLA limit.

I proposed cleaning out old records from the tables so the queries would scan less unnecessary data. After that change, query execution improved significantly, dropping from minutes to milliseconds in the affected flow. The overall job started finishing around 30 to 40 minutes earlier, reports were generated on time, and the process stayed within SLA.

### Critical Production Incident

During one daily production run, an Apache NiFi pipeline used for data mapping and transformation became stuck. The root cause was an illegal character in the source file. Because of that bad input, the flow was not able to split and process rows correctly, which delayed both reporting and downstream data delivery. The delay lasted around two to three hours and caused an SLA miss.

I debugged the NiFi flow, traced the issue back to the incoming file format, and confirmed that the bad character was breaking row parsing. After identifying the problem, I coordinated with the source team and asked them to resend the file with corrected data. Once the corrected file arrived, the pipeline resumed and the delayed delivery was completed. After the incident, record-level validation was added so that similar issues could be detected earlier and handled more safely.

### Architectural Decision

One architectural decision I had to support during the move from on-premises infrastructure to the cloud was how aggressively to change the existing ETL system. One option was to redesign major parts of the platform during migration. Another option was to move the existing workloads first, stabilize them in the new environment, and improve the design step by step afterward.

The phased approach was the better choice because the system was already business-critical and supported multiple dependent teams. The main priority was to keep daily processing stable and preserve data correctness during the move. A full redesign during migration would have increased delivery risk. By moving in stages, the team reduced disruption, protected daily operations, and created room for later improvements once the system was stable in the cloud.

## 4. AI Tool Usage

I used AI tools as support during analysis, debugging, and documentation. I used Azure AI to help analyze logs while troubleshooting Azure VM and Azure File Share issues. I also used Cursor to support code development, code review, and debugging.

All final decisions, fixes, and written content were still reviewed by me. I manually checked the logs, validated the conclusions, and reviewed the generated code and documentation before accepting them. AI helped speed up investigation and drafting, but I remained responsible for the final output.
