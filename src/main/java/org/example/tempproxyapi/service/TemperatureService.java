package org.example.tempproxyapi.service;

import com.github.benmanes.caffeine.cache.Cache;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.example.tempproxyapi.domain.TemperatureResponse;
import org.example.tempproxyapi.infra.openmeteo.OpenMeteoClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.stereotype.Service;

import java.util.Objects;

import static org.example.tempproxyapi.config.CacheConfig.TEMPERATURE_CACHE;

@Service
public class TemperatureService {
    
    private static final Logger log = LoggerFactory.getLogger(TemperatureService.class);
    
    private final OpenMeteoClient openMeteoClient;
    private final CoordinateQuantizer quantizer;
    private final Cache<Object, Object> caffeineCache;
    private final Counter cacheHitCounter;
    private final Counter cacheMissCounter;
    
    public TemperatureService(
            OpenMeteoClient openMeteoClient,
            CoordinateQuantizer quantizer,
            CacheManager cacheManager,
            MeterRegistry meterRegistry
    ) {
        this.openMeteoClient = openMeteoClient;
        this.quantizer = quantizer;
        
        // Get underlying Caffeine cache for atomic computeIfAbsent
        org.springframework.cache.Cache springCache = Objects.requireNonNull(
                cacheManager.getCache(TEMPERATURE_CACHE),
                "Temperature cache not configured"
        );
        this.caffeineCache = ((CaffeineCache) springCache).getNativeCache();
        
        this.cacheHitCounter = Counter.builder("cache.hit")
                .description("Number of cache hits")
                .tag("cache", TEMPERATURE_CACHE)
                .register(meterRegistry);
        this.cacheMissCounter = Counter.builder("cache.miss")
                .description("Number of cache misses")
                .tag("cache", TEMPERATURE_CACHE)
                .register(meterRegistry);
    }
    
    public TemperatureResponse getTemperature(double lat, double lon) {
        // Quantize coordinates for cache lookup
        CoordinateQuantizer.QuantizedCoordinates coords = quantizer.quantize(lat, lon);
        
        log.debug("Getting temperature for ({}, {}), quantized to ({}, {}), key: {}", 
                lat, lon, coords.lat(), coords.lon(), coords.cacheKey());
        
        // Check if already cached (for accurate hit tracking)
        TemperatureResponse cached = (TemperatureResponse) caffeineCache.getIfPresent(coords.cacheKey());
        if (cached != null) {
            cacheHitCounter.increment();
            log.debug("Cache hit for key: {}", coords.cacheKey());
            return cached;
        }
        
        // Use atomic computeIfAbsent to prevent race condition (duplicate upstream calls)
        // Even if multiple threads reach here for same key, only one will call upstream
        @SuppressWarnings("unchecked")
        TemperatureResponse response = (TemperatureResponse) caffeineCache.get(
                coords.cacheKey(),
                key -> {
                    cacheMissCounter.increment();
                    log.debug("Cache miss, fetching from upstream for key: {}", key);
                    return openMeteoClient.fetchTemperature(coords.lat(), coords.lon());
                }
        );
        
        return response;
    }
    
    /**
     * Check if response is in cache (for metrics/testing).
     */
    public boolean isCached(double lat, double lon) {
        String cacheKey = quantizer.quantize(lat, lon).cacheKey();
        return caffeineCache.getIfPresent(cacheKey) != null;
    }
}
