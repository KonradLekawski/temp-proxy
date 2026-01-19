package org.example.tempproxyapi.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import org.example.tempproxyapi.config.AppProperties;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Rate limiter service using Bucket4j with Caffeine cache for automatic cleanup.
 * Buckets are created per client key (IP) and automatically evicted after inactivity.
 */
@Service
public class RateLimiterService {
    
    private final Cache<String, Bucket> buckets;
    private final int requestsPerMinute;
    
    public RateLimiterService(AppProperties appProperties) {
        var rateLimitConfig = appProperties.rateLimit();
        this.requestsPerMinute = rateLimitConfig.requestsPerMinute();
        this.buckets = Caffeine.newBuilder()
                .expireAfterAccess(Duration.ofMinutes(rateLimitConfig.bucketExpireMinutes()))
                .maximumSize(rateLimitConfig.bucketCacheSize())
                .build();
    }
    
    /**
     * Try to consume a token for the given key.
     * 
     * @param key client identifier (e.g., IP address)
     * @return true if token was consumed, false if rate limit exceeded
     */
    public boolean tryConsume(String key) {
        return resolveBucket(key).tryConsume(1);
    }
    
    /**
     * Get available tokens for the given key.
     * 
     * @param key client identifier
     * @return number of available tokens
     */
    public long getAvailableTokens(String key) {
        return resolveBucket(key).getAvailableTokens();
    }
    
    private Bucket resolveBucket(String key) {
        return buckets.get(key, this::createBucket);
    }
    
    private Bucket createBucket(String key) {
        Bandwidth limit = Bandwidth.builder()
                .capacity(requestsPerMinute)
                .refillGreedy(requestsPerMinute, Duration.ofMinutes(1))
                .build();
        return Bucket.builder()
                .addLimit(limit)
                .build();
    }
}
