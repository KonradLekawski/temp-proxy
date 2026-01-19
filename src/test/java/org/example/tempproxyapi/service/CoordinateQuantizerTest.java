package org.example.tempproxyapi.service;

import org.example.tempproxyapi.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class CoordinateQuantizerTest {
    
    private CoordinateQuantizer quantizer;
    
    @BeforeEach
    void setUp() {
        // Grid precision 0.01° ≈ 1.11 km
        var appProperties = new AppProperties(
                new AppProperties.OpenMeteo("http://test", 1000, new AppProperties.OpenMeteo.Retry(1, 100)),
                new AppProperties.Cache(60, 0.01),
                new AppProperties.RateLimit(60, 10000, 5),
                2000
        );
        quantizer = new CoordinateQuantizer(appProperties);
    }
    
    @ParameterizedTest
    @CsvSource({
            "52.5200, 52.52",
            "52.5249, 52.52",
            "52.5251, 52.53",
            "52.5150, 52.52",  // rounds to nearest
            "-52.5200, -52.52",
            "0.0, 0.0",
            "90.0, 90.0",
            "-90.0, -90.0"
    })
    void shouldQuantizeLatitude(double input, double expected) {
        assertThat(quantizer.quantizeLat(input)).isCloseTo(expected, within(0.001));
    }
    
    @ParameterizedTest
    @CsvSource({
            "13.4100, 13.41",
            "13.4149, 13.41",
            "13.4151, 13.42",
            "180.0, 180.0",
            "-180.0, -180.0"
    })
    void shouldQuantizeLongitude(double input, double expected) {
        assertThat(quantizer.quantizeLon(input)).isCloseTo(expected, within(0.001));
    }
    
    @Test
    void shouldGenerateCacheKey() {
        String key = quantizer.toCacheKey(52.5234, 13.4156);
        assertThat(key).isEqualTo("52.5200:13.4200");
    }
    
    @Test
    void shouldGenerateSameKeyForNearbyCoordinates() {
        String key1 = quantizer.toCacheKey(52.5201, 13.4101);
        String key2 = quantizer.toCacheKey(52.5249, 13.4149);
        assertThat(key1).isEqualTo(key2);
    }
    
    @Test
    void shouldGenerateDifferentKeyForDistantCoordinates() {
        String key1 = quantizer.toCacheKey(52.52, 13.41);
        String key2 = quantizer.toCacheKey(52.53, 13.42);
        assertThat(key1).isNotEqualTo(key2);
    }
    
    @Test
    void shouldEstimateLatGridKm() {
        // 0.01° * 111.32 ≈ 1.11 km
        assertThat(quantizer.estimateLatGridKm()).isCloseTo(1.1132, within(0.01));
    }
    
    @Test
    void shouldEstimateLonGridKmAtEquator() {
        // At equator (lat=0), 0.01° * 111.32 * cos(0) = 1.11 km
        assertThat(quantizer.estimateLonGridKm(0)).isCloseTo(1.1132, within(0.01));
    }
    
    @Test
    void shouldEstimateLonGridKmAtHighLatitude() {
        // At lat=52°, 0.01° * 111.32 * cos(52°) ≈ 0.68 km
        assertThat(quantizer.estimateLonGridKm(52)).isCloseTo(0.685, within(0.01));
    }
    
    // Tests for new unified API
    
    @Test
    void shouldQuantizeCoordinatesWithSingleCall() {
        var coords = quantizer.quantize(52.5234, 13.4156);
        
        assertThat(coords.lat()).isCloseTo(52.52, within(0.001));
        assertThat(coords.lon()).isCloseTo(13.42, within(0.001));
        assertThat(coords.cacheKey()).isEqualTo("52.5200:13.4200");
    }
    
    @Test
    void shouldReturnConsistentCacheKeyFromRecord() {
        var coords1 = quantizer.quantize(52.5201, 13.4101);
        var coords2 = quantizer.quantize(52.5249, 13.4149);
        
        assertThat(coords1.cacheKey()).isEqualTo(coords2.cacheKey());
    }
    
    @Test
    void shouldQuantizeNegativeCoordinates() {
        var coords = quantizer.quantize(-33.87, -70.68);
        
        assertThat(coords.lat()).isCloseTo(-33.87, within(0.001));
        assertThat(coords.lon()).isCloseTo(-70.68, within(0.001));
        assertThat(coords.cacheKey()).isEqualTo("-33.8700:-70.6800");
    }
}
