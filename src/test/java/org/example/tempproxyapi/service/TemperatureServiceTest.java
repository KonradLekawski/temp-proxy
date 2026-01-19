package org.example.tempproxyapi.service;

import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.example.tempproxyapi.config.AppProperties;
import org.example.tempproxyapi.domain.CurrentWeather;
import org.example.tempproxyapi.domain.Location;
import org.example.tempproxyapi.domain.TemperatureResponse;
import org.example.tempproxyapi.infra.openmeteo.OpenMeteoClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.caffeine.CaffeineCacheManager;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TemperatureServiceTest {

    @Mock
    private OpenMeteoClient openMeteoClient;

    private TemperatureService temperatureService;
    private SimpleMeterRegistry meterRegistry;
    private CoordinateQuantizer quantizer;

    @BeforeEach
    void setUp() {
        var appProperties = new AppProperties(
                new AppProperties.OpenMeteo("http://test", 1000, new AppProperties.OpenMeteo.Retry(1, 100)),
                new AppProperties.Cache(60, 0.01),
                new AppProperties.RateLimit(60, 10000, 5),
                2000
        );

        quantizer = new CoordinateQuantizer(appProperties);
        meterRegistry = new SimpleMeterRegistry();

        CaffeineCacheManager cacheManager = new CaffeineCacheManager("temperature");
        cacheManager.setCaffeine(Caffeine.newBuilder().maximumSize(1000));

        temperatureService = new TemperatureService(
                openMeteoClient,
                quantizer,
                cacheManager,
                meterRegistry
        );
    }

    @Test
    void shouldReturnResponseFromUpstreamOnCacheMiss() {
        // Given
        var expectedResponse = createResponse(52.52, 13.41, 5.2, 12.3);
        when(openMeteoClient.fetchTemperature(anyDouble(), anyDouble())).thenReturn(expectedResponse);

        // When
        var result = temperatureService.getTemperature(52.52, 13.41);

        // Then
        assertThat(result).isEqualTo(expectedResponse);
        verify(openMeteoClient, times(1)).fetchTemperature(52.52, 13.41);
    }

    @Test
    void shouldReturnCachedResponseOnSecondCall() {
        // Given
        var response = createResponse(52.52, 13.41, 5.2, 12.3);
        when(openMeteoClient.fetchTemperature(anyDouble(), anyDouble())).thenReturn(response);

        // When
        temperatureService.getTemperature(52.52, 13.41); // First call - cache miss
        var result = temperatureService.getTemperature(52.52, 13.41); // Second call - cache hit

        // Then
        assertThat(result).isEqualTo(response);
        verify(openMeteoClient, times(1)).fetchTemperature(anyDouble(), anyDouble()); // Only called once
    }

    @Test
    void shouldUseCacheForNearbyCoordinatesWithinGridPrecision() {
        // Given: grid precision is 0.01°
        var response = createResponse(52.52, 13.41, 5.2, 12.3);
        when(openMeteoClient.fetchTemperature(anyDouble(), anyDouble())).thenReturn(response);

        // When: request slightly different coordinates (within 0.01° grid)
        temperatureService.getTemperature(52.5200, 13.4100); // First call
        temperatureService.getTemperature(52.5201, 13.4101); // Should use cache (same grid cell)
        temperatureService.getTemperature(52.5249, 13.4149); // Should use cache (same grid cell)

        // Then: upstream should be called only once
        verify(openMeteoClient, times(1)).fetchTemperature(52.52, 13.41);
    }

    @Test
    void shouldCallUpstreamForDifferentGridCells() {
        // Given
        var response1 = createResponse(52.52, 13.41, 5.2, 12.3);
        var response2 = createResponse(52.53, 13.41, 6.0, 10.0);
        when(openMeteoClient.fetchTemperature(52.52, 13.41)).thenReturn(response1);
        when(openMeteoClient.fetchTemperature(52.53, 13.41)).thenReturn(response2);

        // When: request coordinates in different grid cells
        temperatureService.getTemperature(52.52, 13.41);
        temperatureService.getTemperature(52.53, 13.41); // Different grid cell

        // Then: upstream should be called twice
        verify(openMeteoClient, times(1)).fetchTemperature(52.52, 13.41);
        verify(openMeteoClient, times(1)).fetchTemperature(52.53, 13.41);
    }

    @Test
    void shouldIncrementCacheMissCounterOnFirstRequest() {
        // Given
        var response = createResponse(52.52, 13.41, 5.2, 12.3);
        when(openMeteoClient.fetchTemperature(anyDouble(), anyDouble())).thenReturn(response);

        // When
        temperatureService.getTemperature(52.52, 13.41);

        // Then
        var cacheMissCounter = meterRegistry.counter("cache.miss", "cache", "temperature");
        assertThat(cacheMissCounter.count()).isEqualTo(1.0);
    }

    @Test
    void shouldIncrementCacheHitCounterOnCachedRequest() {
        // Given
        var response = createResponse(52.52, 13.41, 5.2, 12.3);
        when(openMeteoClient.fetchTemperature(anyDouble(), anyDouble())).thenReturn(response);

        // When
        temperatureService.getTemperature(52.52, 13.41); // Cache miss
        temperatureService.getTemperature(52.52, 13.41); // Cache hit

        // Then
        var cacheHitCounter = meterRegistry.counter("cache.hit", "cache", "temperature");
        assertThat(cacheHitCounter.count()).isEqualTo(1.0);
    }

    @Test
    void shouldPreventDuplicateUpstreamCallsOnConcurrentRequests() throws InterruptedException {
        // Given
        var response = createResponse(52.52, 13.41, 5.2, 12.3);
        AtomicInteger upstreamCallCount = new AtomicInteger(0);
        
        when(openMeteoClient.fetchTemperature(anyDouble(), anyDouble())).thenAnswer(invocation -> {
            upstreamCallCount.incrementAndGet();
            Thread.sleep(100); // Simulate slow upstream
            return response;
        });

        int concurrentRequests = 10;
        ExecutorService executor = Executors.newFixedThreadPool(concurrentRequests);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(concurrentRequests);

        // When: 10 concurrent requests for same coordinates
        for (int i = 0; i < concurrentRequests; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await(); // Wait for all threads to be ready
                    temperatureService.getTemperature(52.52, 13.41);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown(); // Start all threads simultaneously
        doneLatch.await(5, TimeUnit.SECONDS);
        executor.shutdown();

        // Then: upstream should be called only once (race condition prevented)
        assertThat(upstreamCallCount.get()).isEqualTo(1);
    }

    @Test
    void shouldReportCachedStatus() {
        // Given
        var response = createResponse(52.52, 13.41, 5.2, 12.3);
        when(openMeteoClient.fetchTemperature(anyDouble(), anyDouble())).thenReturn(response);

        // When - before any request
        assertThat(temperatureService.isCached(52.52, 13.41)).isFalse();

        // When - after first request
        temperatureService.getTemperature(52.52, 13.41);
        
        // Then
        assertThat(temperatureService.isCached(52.52, 13.41)).isTrue();
        assertThat(temperatureService.isCached(52.53, 13.42)).isFalse(); // Different location
    }

    private TemperatureResponse createResponse(double lat, double lon, double temp, double wind) {
        return new TemperatureResponse(
                new Location(lat, lon),
                new CurrentWeather(temp, wind),
                "open-meteo",
                Instant.now()
        );
    }
}
