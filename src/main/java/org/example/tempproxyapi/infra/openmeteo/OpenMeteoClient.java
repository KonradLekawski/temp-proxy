package org.example.tempproxyapi.infra.openmeteo;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.netty.handler.timeout.ReadTimeoutException;
import io.netty.handler.timeout.WriteTimeoutException;
import org.example.tempproxyapi.config.AppProperties;
import org.example.tempproxyapi.domain.CurrentWeather;
import org.example.tempproxyapi.domain.Location;
import org.example.tempproxyapi.domain.TemperatureResponse;
import org.example.tempproxyapi.exception.UpstreamException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.util.retry.Retry;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeoutException;

@Component
public class OpenMeteoClient {
    
    private static final Logger log = LoggerFactory.getLogger(OpenMeteoClient.class);
    
    private final WebClient webClient;
    private final AppProperties appProperties;
    private final Timer upstreamLatencyTimer;
    private final Counter upstreamErrorCounter;
    private final Counter upstreamSuccessCounter;
    
    public OpenMeteoClient(WebClient openMeteoWebClient, AppProperties appProperties, MeterRegistry meterRegistry) {
        this.webClient = openMeteoWebClient;
        this.appProperties = appProperties;
        this.upstreamLatencyTimer = Timer.builder("upstream.latency")
                .description("Latency of upstream Open-Meteo calls")
                .register(meterRegistry);
        this.upstreamErrorCounter = Counter.builder("upstream.errors")
                .description("Number of upstream errors")
                .register(meterRegistry);
        this.upstreamSuccessCounter = Counter.builder("upstream.success")
                .description("Number of successful upstream calls")
                .register(meterRegistry);
    }
    
    @CircuitBreaker(name = "openMeteo", fallbackMethod = "fetchTemperatureFallback")
    public TemperatureResponse fetchTemperature(double lat, double lon) {
        var start = Instant.now();
        var retryConfig = appProperties.openMeteo().retry();
        
        try {
            OpenMeteoResponse response = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .queryParam("latitude", lat)
                            .queryParam("longitude", lon)
                            .queryParam("current", "temperature_2m,wind_speed_10m")
                            .build())
                    .retrieve()
                    .bodyToMono(OpenMeteoResponse.class)
                    .retryWhen(Retry.backoff(retryConfig.maxAttempts(), Duration.ofMillis(retryConfig.delayMs()))
                            .filter(this::isRetryable)
                            .onRetryExhaustedThrow((spec, signal) -> signal.failure()))
                    .block();
            
            var duration = Duration.between(start, Instant.now());
            upstreamLatencyTimer.record(duration);
            upstreamSuccessCounter.increment();
            
            log.debug("Fetched temperature for ({}, {}) in {}ms", lat, lon, duration.toMillis());
            
            return mapToResponse(response, lat, lon);
            
        } catch (WebClientResponseException e) {
            upstreamErrorCounter.increment();
            log.error("Upstream error for ({}, {}): {} {}", lat, lon, e.getStatusCode(), e.getMessage());
            throw new UpstreamException("Upstream returned error: " + e.getStatusCode(), e);
        } catch (Exception e) {
            upstreamErrorCounter.increment();
            if (isTimeoutException(e)) {
                log.error("Upstream timeout for ({}, {}): {}", lat, lon, e.getMessage());
                throw new UpstreamException("Upstream timeout", e, true);
            }
            log.error("Upstream error for ({}, {}): {}", lat, lon, e.getMessage(), e);
            throw new UpstreamException("Upstream error: " + e.getMessage(), e);
        }
    }
    
    /**
     * Fallback when circuit breaker is OPEN.
     * Returns a service unavailable error instead of trying to call upstream.
     */
    private TemperatureResponse fetchTemperatureFallback(double lat, double lon, CallNotPermittedException e) {
        log.warn("Circuit breaker OPEN for ({}, {}): {}", lat, lon, e.getMessage());
        throw new UpstreamException("Service temporarily unavailable - circuit breaker open", e);
    }
    
    /**
     * Fallback for other exceptions (recorded by circuit breaker).
     */
    private TemperatureResponse fetchTemperatureFallback(double lat, double lon, Exception e) {
        // Re-throw the original exception - circuit breaker has already recorded it
        if (e instanceof UpstreamException) {
            throw (UpstreamException) e;
        }
        throw new UpstreamException("Upstream error: " + e.getMessage(), e);
    }
    
    private boolean isRetryable(Throwable t) {
        if (t instanceof WebClientResponseException e) {
            return e.getStatusCode().is5xxServerError();
        }
        return isTimeoutException(t);
    }
    
    private boolean isTimeoutException(Throwable t) {
        if (t == null) {
            return false;
        }
        
        // Check direct instance
        if (t instanceof TimeoutException
                || t instanceof SocketTimeoutException
                || t instanceof ReadTimeoutException
                || t instanceof WriteTimeoutException) {
            return true;
        }
        
        // Check class name for Netty timeout exceptions
        String className = t.getClass().getName();
        if (className.contains("Timeout") || className.contains("timeout")) {
            return true;
        }
        
        // Check message
        String message = t.getMessage();
        if (message != null && message.toLowerCase().contains("timeout")) {
            return true;
        }
        
        // Check cause recursively
        return isTimeoutException(t.getCause());
    }
    
    private TemperatureResponse mapToResponse(OpenMeteoResponse response, double lat, double lon) {
        if (response == null || response.current() == null) {
            throw new UpstreamException("Invalid upstream response: missing data");
        }
        
        var current = response.current();
        if (current.temperature2m() == null || current.windSpeed10m() == null) {
            throw new UpstreamException("Invalid upstream response: missing temperature or wind speed");
        }
        
        return TemperatureResponse.of(
                new Location(lat, lon),
                new CurrentWeather(current.temperature2m(), current.windSpeed10m())
        );
    }
}
