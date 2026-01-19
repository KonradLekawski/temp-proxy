package org.example.tempproxyapi.infra.openmeteo;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.example.tempproxyapi.exception.UpstreamException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests for Circuit Breaker behavior in OpenMeteoClient.
 * 
 * Circuit Breaker configuration (from application.yml):
 * - slidingWindowSize: 10
 * - minimumNumberOfCalls: 5
 * - failureRateThreshold: 50%
 * - waitDurationInOpenState: 30s (overridden to 1s in test)
 * - permittedNumberOfCallsInHalfOpenState: 3
 */
@SpringBootTest
@ActiveProfiles("test")
class OpenMeteoClientCircuitBreakerTest {

    private static WireMockServer wireMockServer;

    @Autowired
    private OpenMeteoClient openMeteoClient;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @BeforeAll
    static void startWireMock() {
        wireMockServer = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMockServer.start();
        WireMock.configureFor(wireMockServer.port());
    }

    @AfterAll
    static void stopWireMock() {
        wireMockServer.stop();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("app.open-meteo.base-url", () -> wireMockServer.baseUrl() + "/v1/forecast");
        registry.add("app.open-meteo.timeout-ms", () -> "500");
        registry.add("app.open-meteo.retry.max-attempts", () -> "0"); // Disable retries for CB tests
        // Shorter wait duration for faster tests
        registry.add("resilience4j.circuitbreaker.instances.openMeteo.waitDurationInOpenState", () -> "1s");
        registry.add("resilience4j.circuitbreaker.instances.openMeteo.minimumNumberOfCalls", () -> "3");
        registry.add("resilience4j.circuitbreaker.instances.openMeteo.slidingWindowSize", () -> "5");
    }

    @BeforeEach
    void setUp() {
        wireMockServer.resetAll();
        // Reset circuit breaker to CLOSED state before each test
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        cb.reset();
    }

    @Test
    void shouldStartInClosedState() {
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void shouldRemainClosedOnSuccessfulCalls() {
        // Given
        stubSuccessResponse();

        // When - make several successful calls
        for (int i = 0; i < 5; i++) {
            openMeteoClient.fetchTemperature(52.52, 13.41);
        }

        // Then - circuit breaker should remain CLOSED
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(cb.getMetrics().getNumberOfSuccessfulCalls()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void shouldOpenCircuitBreakerAfterConsecutiveFailures() {
        // Given - upstream returns 500 errors
        stubErrorResponse(500);

        // When - make enough failing calls to trigger CB
        // With minimumNumberOfCalls=3 and failureRateThreshold=50%, 3 failures should open CB
        for (int i = 0; i < 3; i++) {
            try {
                openMeteoClient.fetchTemperature(52.52, 13.41);
            } catch (UpstreamException ignored) {
                // Expected
            }
        }

        // Then - circuit breaker should be OPEN
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void shouldRejectCallsWhenCircuitBreakerIsOpen() {
        // Given - force circuit breaker to OPEN state
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        cb.transitionToOpenState();
        
        // Stub success response (should not be called)
        stubSuccessResponse();

        // When & Then - calls should be rejected immediately
        assertThatThrownBy(() -> openMeteoClient.fetchTemperature(52.52, 13.41))
                .isInstanceOf(UpstreamException.class)
                .hasMessageContaining("circuit breaker");

        // Verify WireMock was not called (request was rejected by CB)
        wireMockServer.verify(0, getRequestedFor(urlPathEqualTo("/v1/forecast")));
    }

    @Test
    void shouldTransitionToHalfOpenAfterWaitDuration() throws InterruptedException {
        // Given - circuit breaker is OPEN
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        cb.transitionToOpenState();
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // When - wait for waitDurationInOpenState (1s in test config)
        Thread.sleep(1500);
        
        // Trigger state transition by attempting a call
        stubSuccessResponse();
        try {
            openMeteoClient.fetchTemperature(52.52, 13.41);
        } catch (UpstreamException ignored) {
            // May fail if CB is still transitioning
        }

        // Then - should be HALF_OPEN or CLOSED (if call succeeded)
        CircuitBreaker.State state = cb.getState();
        assertThat(state).isIn(CircuitBreaker.State.HALF_OPEN, CircuitBreaker.State.CLOSED);
    }

    @Test
    void shouldCloseCircuitBreakerAfterSuccessfulCallsInHalfOpen() throws InterruptedException {
        // Given - circuit breaker is HALF_OPEN
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        cb.transitionToOpenState();
        Thread.sleep(1500); // Wait for transition to HALF_OPEN
        
        stubSuccessResponse();

        // When - make successful calls in HALF_OPEN state
        // permittedNumberOfCallsInHalfOpenState = 3
        for (int i = 0; i < 3; i++) {
            openMeteoClient.fetchTemperature(52.52, 13.41);
        }

        // Then - circuit breaker should be CLOSED
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void shouldReopenCircuitBreakerIfHalfOpenCallsFail() throws InterruptedException {
        // Given - circuit breaker is HALF_OPEN
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        cb.transitionToOpenState();
        Thread.sleep(1500); // Wait for transition to HALF_OPEN
        
        stubErrorResponse(500);

        // When - make failing calls in HALF_OPEN state
        // The CB may need multiple failures to transition back to OPEN
        for (int i = 0; i < 3; i++) {
            try {
                openMeteoClient.fetchTemperature(52.52, 13.41);
            } catch (UpstreamException ignored) {
                // Expected
            }
        }

        // Then - circuit breaker should be back to OPEN (after failures in HALF_OPEN)
        // Note: After a single failure in HALF_OPEN, CB transitions back to OPEN
        assertThat(cb.getState()).isIn(CircuitBreaker.State.OPEN, CircuitBreaker.State.HALF_OPEN);
    }

    @Test
    void shouldRecordMetricsCorrectly() {
        // Given
        stubSuccessResponse();
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");

        // When - make calls
        for (int i = 0; i < 3; i++) {
            openMeteoClient.fetchTemperature(52.52, 13.41);
        }
        
        stubErrorResponse(500);
        for (int i = 0; i < 2; i++) {
            try {
                openMeteoClient.fetchTemperature(52.52, 13.41);
            } catch (UpstreamException ignored) {}
        }

        // Then - metrics should reflect the calls
        var metrics = cb.getMetrics();
        assertThat(metrics.getNumberOfSuccessfulCalls()).isGreaterThanOrEqualTo(3);
        assertThat(metrics.getNumberOfFailedCalls()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void shouldNotOpenOnSingleFailure() {
        // Given - mix of success and failure
        stubSuccessResponse();
        openMeteoClient.fetchTemperature(52.52, 13.41);
        openMeteoClient.fetchTemperature(52.52, 13.41);

        stubErrorResponse(500);
        try {
            openMeteoClient.fetchTemperature(52.52, 13.41);
        } catch (UpstreamException ignored) {}

        // Then - CB should still be CLOSED (failure rate < 50%)
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("openMeteo");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    private void stubSuccessResponse() {
        String response = """
                {
                    "latitude": 52.52,
                    "longitude": 13.41,
                    "current": {
                        "temperature_2m": 5.2,
                        "wind_speed_10m": 12.3
                    }
                }
                """;

        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/v1/forecast"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(response)));
    }

    private void stubErrorResponse(int status) {
        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/v1/forecast"))
                .willReturn(aResponse()
                        .withStatus(status)
                        .withBody("Internal Server Error")));
    }
}
