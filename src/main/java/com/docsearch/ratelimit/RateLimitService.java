package com.docsearch.ratelimit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimitService {

    private final RedisTemplate<String, Object> redisTemplate;

    @Value("${app.rate-limit.requests-per-minute:100}")
    private int requestsPerMinute;

    public boolean isAllowed(String tenantId) {
        var key = "rate_limit:" + tenantId;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count == null) {
                return true;
            }
            if (count == 1L) {
                redisTemplate.expire(key, Duration.ofMinutes(1));
            }
            if (count > requestsPerMinute) {
                log.warn("Rate limit exceeded tenant={} count={}", tenantId, count);
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("Rate limit check failed tenant={} error={} — failing open", tenantId, e.getMessage());
            return true;
        }
    }

    public long getRemainingRequests(String tenantId) {
        try {
            var raw = redisTemplate.opsForValue().get("rate_limit:" + tenantId);
            if (raw == null) {
                return requestsPerMinute;
            }
            return Math.max(0L, requestsPerMinute - Long.parseLong(raw.toString()));
        } catch (Exception e) {
            return requestsPerMinute;
        }
    }

    public int getLimit() {
        return requestsPerMinute;
    }
}
