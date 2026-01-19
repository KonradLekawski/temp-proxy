package org.example.tempproxyapi.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
@EnableCaching
public class CacheConfig {
    
    public static final String TEMPERATURE_CACHE = "temperature";
    
    @Bean
    public CacheManager cacheManager(AppProperties appProperties) {
        CaffeineCacheManager cacheManager = new CaffeineCacheManager(TEMPERATURE_CACHE);
        
        Caffeine<Object, Object> caffeineBuilder = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterWrite(Duration.ofSeconds(appProperties.cache().ttlSeconds()))
                .recordStats();
        
        cacheManager.setCaffeine(caffeineBuilder);
        cacheManager.setAllowNullValues(false);
        
        return cacheManager;
    }
}
