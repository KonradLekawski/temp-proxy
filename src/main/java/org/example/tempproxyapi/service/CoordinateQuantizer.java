package org.example.tempproxyapi.service;

import org.example.tempproxyapi.config.AppProperties;
import org.springframework.stereotype.Component;

/**
 * Quantizes coordinates to a grid for cache key generation.
 * 
 * Grid precision estimation (for documentation):
 * - 1° latitude ≈ 111.32 km
 * - 1° longitude ≈ 111.32 km * cos(latitude)
 * 
 * Examples at lat=52°:
 * - 0.01° lat ≈ 1.11 km
 * - 0.01° lon ≈ 0.68 km (111.32 * cos(52°) * 0.01)
 * - 0.1° lat ≈ 11.13 km
 * - 0.1° lon ≈ 6.85 km
 */
@Component
public class CoordinateQuantizer {
    
    /**
     * Holds quantized coordinates and cache key.
     * Avoids duplicate quantization calculations.
     */
    public record QuantizedCoordinates(double lat, double lon, String cacheKey) {}
    
    private final double gridPrecision;
    
    public CoordinateQuantizer(AppProperties appProperties) {
        this.gridPrecision = appProperties.cache().gridPrecision();
    }
    
    /**
     * Quantizes coordinates and generates cache key in a single operation.
     * More efficient than calling quantizeLat/quantizeLon/toCacheKey separately.
     * 
     * @param lat latitude
     * @param lon longitude
     * @return quantized coordinates with cache key
     */
    public QuantizedCoordinates quantize(double lat, double lon) {
        double qLat = quantizeValue(lat);
        double qLon = quantizeValue(lon);
        String cacheKey = String.format("%.4f:%.4f", qLat, qLon);
        return new QuantizedCoordinates(qLat, qLon, cacheKey);
    }
    
    /**
     * Quantizes a single coordinate value to the configured grid precision.
     * 
     * @param value the coordinate value (lat or lon)
     * @return quantized value rounded to grid
     */
    private double quantizeValue(double value) {
        return Math.round(value / gridPrecision) * gridPrecision;
    }
    
    /**
     * Generates a cache key from lat/lon coordinates.
     * Coordinates are first quantized to the grid.
     * 
     * @param lat latitude
     * @param lon longitude
     * @return cache key string
     * @deprecated Use {@link #quantize(double, double)} for better performance
     */
    @Deprecated
    public String toCacheKey(double lat, double lon) {
        return quantize(lat, lon).cacheKey();
    }
    
    /**
     * Returns the quantized latitude.
     * @deprecated Use {@link #quantize(double, double)} for better performance
     */
    @Deprecated
    public double quantizeLat(double lat) {
        return quantizeValue(lat);
    }
    
    /**
     * Returns the quantized longitude.
     * @deprecated Use {@link #quantize(double, double)} for better performance
     */
    @Deprecated
    public double quantizeLon(double lon) {
        return quantizeValue(lon);
    }
    
    /**
     * Estimates the grid cell size in km for latitude.
     * 1° lat ≈ 111.32 km
     */
    public double estimateLatGridKm() {
        return gridPrecision * 111.32;
    }
    
    /**
     * Estimates the grid cell size in km for longitude at a given latitude.
     * 1° lon ≈ 111.32 * cos(lat) km
     */
    public double estimateLonGridKm(double lat) {
        return gridPrecision * 111.32 * Math.cos(Math.toRadians(lat));
    }
}
