package com.docsearch.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/health")
@RequiredArgsConstructor
public class HealthController {

    private final ElasticsearchOperations elasticsearchOperations;
    private final RedisTemplate<String, Object> redisTemplate;
    private final JdbcTemplate jdbcTemplate;

    @GetMapping
    public ResponseEntity<Map<String, Object>> health() {
        var deps = new HashMap<String, Object>();

        boolean esOk = checkElasticsearch(deps);
        boolean redisOk = checkRedis(deps);
        boolean pgOk = checkPostgres(deps);

        var body = new HashMap<String, Object>();
        body.put("status", (esOk && redisOk && pgOk) ? "UP" : "DEGRADED");
        body.put("timestamp", Instant.now().toString());
        body.put("service", "document-search-service");
        body.put("dependencies", deps);

        return (esOk && redisOk && pgOk)
                ? ResponseEntity.ok(body)
                : ResponseEntity.status(503).body(body);
    }

    private boolean checkElasticsearch(Map<String, Object> deps) {
        try {
            elasticsearchOperations.indexOps(
                    org.springframework.data.elasticsearch.core.mapping.IndexCoordinates.of("documents")
            ).exists();
            deps.put("elasticsearch", Map.of("status", "UP"));
            return true;
        } catch (Exception e) {
            deps.put("elasticsearch", Map.of("status", "DOWN", "error", e.getMessage()));
            return false;
        }
    }

    private boolean checkRedis(Map<String, Object> deps) {
        try {
            var connectionFactory = redisTemplate.getConnectionFactory();
            if (connectionFactory == null) {
                throw new IllegalStateException("Redis connection factory is not configured");
            }
            connectionFactory.getConnection().ping();
            deps.put("redis", Map.of("status", "UP"));
            return true;
        } catch (Exception e) {
            deps.put("redis", Map.of("status", "DOWN", "error", e.getMessage()));
            return false;
        }
    }

    private boolean checkPostgres(Map<String, Object> deps) {
        try {
            jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            deps.put("postgres", Map.of("status", "UP"));
            return true;
        } catch (Exception e) {
            deps.put("postgres", Map.of("status", "DOWN", "error", e.getMessage()));
            return false;
        }
    }
}
