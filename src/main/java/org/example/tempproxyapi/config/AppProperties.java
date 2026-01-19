package org.example.tempproxyapi.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "app")
@Validated
public record AppProperties(
        OpenMeteo openMeteo,
        Cache cache,
        RateLimit rateLimit,
        @Positive long requestTimeoutMs
) {
    public record OpenMeteo(
            @NotBlank String baseUrl,
            @Positive long timeoutMs,
            Retry retry
    ) {
        public record Retry(
                @Min(0) @Max(5) int maxAttempts,
                @Positive long delayMs
        ) {}
    }
    
    public record Cache(
            @Positive long ttlSeconds,
            @DecimalMin("0.01") @DecimalMax("0.1") double gridPrecision
    ) {
        /**
         * Grid precision estimation in kilometers (latitude).
         * 1° latitude ≈ 111.32 km
         * 
         * Examples:
         * - 0.01° ≈ 1.11 km
         * - 0.05° ≈ 5.57 km
         * - 0.1° ≈ 11.13 km
         * 
         * @return estimated grid size in km
         */
        public double gridSizeKm() {
            return gridPrecision * 111.32;
        }
    }
    
    public record RateLimit(
            @Positive int requestsPerMinute,
            @Positive int bucketCacheSize,
            @Positive long bucketExpireMinutes
    ) {}
}
