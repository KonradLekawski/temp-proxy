package org.example.tempproxyapi.service;

import org.example.tempproxyapi.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterServiceTest {

    private RateLimiterService rateLimiterService;

    @BeforeEach
    void setUp() {
        // Configure rate limiter with 5 requests per minute for easier testing
        var appProperties = new AppProperties(
                new AppProperties.OpenMeteo("http://test", 1000, new AppProperties.OpenMeteo.Retry(1, 100)),
                new AppProperties.Cache(60, 0.01),
                new AppProperties.RateLimit(5, 1000, 5),
                2000
        );
        rateLimiterService = new RateLimiterService(appProperties);
    }

    @Test
    void shouldAllowRequestsWithinLimit() {
        String clientIp = "192.168.1.1";

        // Should allow 5 requests (configured limit)
        for (int i = 0; i < 5; i++) {
            assertThat(rateLimiterService.tryConsume(clientIp))
                    .as("Request %d should be allowed", i + 1)
                    .isTrue();
        }
    }

    @Test
    void shouldBlockRequestsExceedingLimit() {
        String clientIp = "192.168.1.2";

        // Consume all 5 tokens
        for (int i = 0; i < 5; i++) {
            rateLimiterService.tryConsume(clientIp);
        }

        // 6th request should be blocked
        assertThat(rateLimiterService.tryConsume(clientIp)).isFalse();
    }

    @Test
    void shouldTrackSeparateBucketsPerIP() {
        String client1 = "192.168.1.10";
        String client2 = "192.168.1.20";

        // Exhaust tokens for client1
        for (int i = 0; i < 5; i++) {
            rateLimiterService.tryConsume(client1);
        }

        // client2 should still have full quota
        assertThat(rateLimiterService.tryConsume(client2)).isTrue();
        assertThat(rateLimiterService.getAvailableTokens(client2)).isEqualTo(4);

        // client1 should be blocked
        assertThat(rateLimiterService.tryConsume(client1)).isFalse();
    }

    @Test
    void shouldReportAvailableTokens() {
        String clientIp = "192.168.1.30";

        // Initially should have full capacity
        assertThat(rateLimiterService.getAvailableTokens(clientIp)).isEqualTo(5);

        // After consuming one
        rateLimiterService.tryConsume(clientIp);
        assertThat(rateLimiterService.getAvailableTokens(clientIp)).isEqualTo(4);

        // After consuming all
        for (int i = 0; i < 4; i++) {
            rateLimiterService.tryConsume(clientIp);
        }
        assertThat(rateLimiterService.getAvailableTokens(clientIp)).isEqualTo(0);
    }

    @Test
    void shouldHandleDifferentIPFormats() {
        // IPv4
        assertThat(rateLimiterService.tryConsume("10.0.0.1")).isTrue();
        
        // IPv6
        assertThat(rateLimiterService.tryConsume("2001:0db8:85a3:0000:0000:8a2e:0370:7334")).isTrue();
        
        // IPv6 localhost
        assertThat(rateLimiterService.tryConsume("0:0:0:0:0:0:0:1")).isTrue();
        
        // All should be independent
        assertThat(rateLimiterService.getAvailableTokens("10.0.0.1")).isEqualTo(4);
        assertThat(rateLimiterService.getAvailableTokens("2001:0db8:85a3:0000:0000:8a2e:0370:7334")).isEqualTo(4);
        assertThat(rateLimiterService.getAvailableTokens("0:0:0:0:0:0:0:1")).isEqualTo(4);
    }

    @Test
    void shouldCreateNewBucketForUnknownIP() {
        String newIp = "203.0.113.50";

        // Should immediately create bucket and allow request
        assertThat(rateLimiterService.tryConsume(newIp)).isTrue();
        assertThat(rateLimiterService.getAvailableTokens(newIp)).isEqualTo(4);
    }

    @Test
    void shouldHandleHighVolume() {
        // Simulate many different IPs (like DDoS scenario)
        int numClients = 1000;
        
        for (int i = 0; i < numClients; i++) {
            String ip = "10.0." + (i / 256) + "." + (i % 256);
            assertThat(rateLimiterService.tryConsume(ip))
                    .as("First request from IP %s should be allowed", ip)
                    .isTrue();
        }
    }

    @Test
    void shouldMaintainStateAcrossMultipleRequests() {
        String clientIp = "172.16.0.1";

        // Make 3 requests
        rateLimiterService.tryConsume(clientIp);
        rateLimiterService.tryConsume(clientIp);
        rateLimiterService.tryConsume(clientIp);

        // Should have 2 tokens left
        assertThat(rateLimiterService.getAvailableTokens(clientIp)).isEqualTo(2);

        // 2 more should succeed
        assertThat(rateLimiterService.tryConsume(clientIp)).isTrue();
        assertThat(rateLimiterService.tryConsume(clientIp)).isTrue();

        // 6th should fail
        assertThat(rateLimiterService.tryConsume(clientIp)).isFalse();
    }
}
