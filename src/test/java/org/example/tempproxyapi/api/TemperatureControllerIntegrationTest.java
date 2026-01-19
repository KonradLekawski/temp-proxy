package org.example.tempproxyapi.api;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TemperatureControllerIntegrationTest {
    
    private static WireMockServer wireMockServer;
    
    @Autowired
    private MockMvc mockMvc;
    
    @Autowired
    private CacheManager cacheManager;
    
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
    }
    
    @BeforeEach
    void setUp() {
        wireMockServer.resetAll();
        cacheManager.getCacheNames().forEach(name -> 
                cacheManager.getCache(name).clear());
    }
    
    @Test
    void shouldReturnTemperatureForValidCoordinates() throws Exception {
        stubOpenMeteoSuccess(52.52, 13.41, 5.2, 12.3);
        
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.location.lat").value(52.52))
                .andExpect(jsonPath("$.location.lon").value(13.41))
                .andExpect(jsonPath("$.current.temperatureC").value(5.2))
                .andExpect(jsonPath("$.current.windSpeedKmh").value(12.3))
                .andExpect(jsonPath("$.source").value("open-meteo"))
                .andExpect(jsonPath("$.retrievedAt").isNotEmpty());
    }
    
    @Test
    void shouldUseCacheForSameCoordinates() throws Exception {
        stubOpenMeteoSuccess(52.52, 13.41, 5.2, 12.3);
        
        // First request - cache miss, calls upstream
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41"))
                .andExpect(status().isOk());
        
        // Second request - should use cache, no upstream call
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41"))
                .andExpect(status().isOk());
        
        // Verify upstream was called only once
        wireMockServer.verify(1, getRequestedFor(urlPathEqualTo("/v1/forecast")));
    }
    
    @Test
    void shouldUseCacheForNearbyCoordinates() throws Exception {
        stubOpenMeteoSuccess(52.52, 13.41, 5.2, 12.3);
        
        // First request with exact coordinates
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41"))
                .andExpect(status().isOk());
        
        // Second request with slightly different coordinates (within grid precision)
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.524")
                        .param("lon", "13.414"))
                .andExpect(status().isOk());
        
        // Verify upstream was called only once (grid quantization)
        wireMockServer.verify(1, getRequestedFor(urlPathEqualTo("/v1/forecast")));
    }
    
    @Test
    void shouldUseCacheForMultipleCoordinatesWithinSameGridCell() throws Exception {
        // Grid precision is 0.01° (configured in application-test.yml)
        // All these coordinates should quantize to the same grid cell (52.52, 13.41)
        stubOpenMeteoSuccess(52.52, 13.41, 7.5, 15.0);
        
        // Request 1: 52.5200, 13.4100 -> quantizes to 52.52, 13.41
        var result1 = mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.5200")
                        .param("lon", "13.4100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.temperatureC").value(7.5))
                .andReturn();
        
        // Request 2: 52.5201, 13.4101 -> quantizes to 52.52, 13.41 (within 0.01° grid)
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.5201")
                        .param("lon", "13.4101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.temperatureC").value(7.5));
        
        // Request 3: 52.5249, 13.4149 -> quantizes to 52.52, 13.41 (edge of grid cell)
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.5249")
                        .param("lon", "13.4149"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.temperatureC").value(7.5));
        
        // Request 4: 52.5150, 13.4050 -> quantizes to 52.52, 13.41 (rounds up)
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.5150")
                        .param("lon", "13.4050"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.temperatureC").value(7.5));
        
        // Verify upstream was called only ONCE for all 4 requests
        wireMockServer.verify(1, getRequestedFor(urlPathEqualTo("/v1/forecast")));
    }
    
    @Test
    void shouldCallUpstreamForCoordinatesInDifferentGridCells() throws Exception {
        // These coordinates should be in different grid cells
        stubOpenMeteoSuccess(52.52, 13.41, 5.0, 10.0);
        
        // Request 1: 52.52, 13.41 -> grid cell (52.52, 13.41)
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41"))
                .andExpect(status().isOk());
        
        // Request 2: 52.53, 13.41 -> different grid cell (52.53, 13.41)
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.53")
                        .param("lon", "13.41"))
                .andExpect(status().isOk());
        
        // Request 3: 52.52, 13.42 -> different grid cell (52.52, 13.42)
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.42"))
                .andExpect(status().isOk());
        
        // Verify upstream was called 3 times (once per grid cell)
        wireMockServer.verify(3, getRequestedFor(urlPathEqualTo("/v1/forecast")));
    }
    
    @Test
    void shouldReturn400ForMissingLatitude() throws Exception {
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lon", "13.41"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("lat")));
    }
    
    @Test
    void shouldReturn400ForMissingLongitude() throws Exception {
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("lon")));
    }
    
    @Test
    void shouldReturn400ForInvalidLatitude() throws Exception {
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "91")
                        .param("lon", "13.41"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("90")));
    }
    
    @Test
    void shouldReturn400ForInvalidLongitude() throws Exception {
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "181"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("180")));
    }
    
    @Test
    void shouldReturn400ForNonNumericLatitude() throws Exception {
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "abc")
                        .param("lon", "13.41"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
    
    @Test
    void shouldReturn502ForUpstreamError() throws Exception {
        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/v1/forecast"))
                .willReturn(aResponse()
                        .withStatus(500)
                        .withBody("Internal Server Error")));
        
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("UPSTREAM_ERROR"));
    }
    
    @Test
    void shouldReturn504ForUpstreamTimeout() throws Exception {
        // Use 10x the timeout (500ms) to ensure test is not flaky on slow CI
        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/v1/forecast"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{}")
                        .withFixedDelay(5000))); // delay >> timeout (500ms)
        
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("UPSTREAM_TIMEOUT"));
    }
    
    @Test
    void shouldReturnRequestIdHeader() throws Exception {
        stubOpenMeteoSuccess(52.52, 13.41, 5.2, 12.3);
        
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Request-ID"));
    }
    
    @Test
    void shouldUseProvidedRequestId() throws Exception {
        stubOpenMeteoSuccess(52.52, 13.41, 5.2, 12.3);
        
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "52.52")
                        .param("lon", "13.41")
                        .header("X-Request-ID", "test-123"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-ID", "test-123"));
    }
    
    @Test
    void shouldIncludeRequestIdInErrorResponse() throws Exception {
        mockMvc.perform(get("/api/v1/temperature")
                        .param("lat", "91")
                        .param("lon", "13.41")
                        .header("X-Request-ID", "error-test"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.requestId").value("error-test"));
    }
    
    private void stubOpenMeteoSuccess(double lat, double lon, double temp, double wind) {
        String response = String.format("""
                {
                    "latitude": %f,
                    "longitude": %f,
                    "current": {
                        "temperature_2m": %f,
                        "wind_speed_10m": %f
                    }
                }
                """, lat, lon, temp, wind);
        
        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/v1/forecast"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(response)));
    }
}
