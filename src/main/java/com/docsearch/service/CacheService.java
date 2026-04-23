package com.docsearch.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class CacheService {

    private final RedisTemplate<String, Object> redisTemplate;

    @Value("${app.cache.ttl-seconds:300}")
    private long ttlSeconds;

    public void put(String key, Object value) {
        try {
            redisTemplate.opsForValue().set(key, value, Duration.ofSeconds(ttlSeconds));
            log.debug("Cache PUT key={}", key);
        } catch (Exception e) {
            log.warn("Cache PUT failed key={} error={}", key, e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    public <T> Optional<T> get(String key) {
        try {
            T value = (T) redisTemplate.opsForValue().get(key);
            if (value != null) {
                log.debug("Cache HIT key={}", key);
            } else {
                log.debug("Cache MISS key={}", key);
            }
            return Optional.ofNullable(value);
        } catch (Exception e) {
            log.warn("Cache GET failed key={} error={}", key, e.getMessage());
            return Optional.empty();
        }
    }

    public void evict(String key) {
        try {
            redisTemplate.delete(key);
        } catch (Exception e) {
            log.warn("Cache EVICT failed key={}", key);
        }
    }

    public void evictByPattern(String pattern) {
        try {
            Set<String> keys = redisTemplate.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
                log.debug("Cache EVICT pattern={} count={}", pattern, keys.size());
            }
        } catch (Exception e) {
            log.warn("Cache EVICT pattern failed pattern={}", pattern);
        }
    }

    public String documentKey(String tenantId, String documentId) {
        return "doc:" + tenantId + ":" + documentId;
    }

    public String searchKey(String tenantId, String query, int page, int size) {
        return "search:" + tenantId + ":" + query.toLowerCase().trim() + ":" + page + ":" + size;
    }

    public String tenantSearchPattern(String tenantId) {
        return "search:" + tenantId + ":*";
    }
}
