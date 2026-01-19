package org.example.tempproxyapi.domain;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Temperature API response")
public record TemperatureResponse(
        @Schema(description = "Request location")
        Location location,
        
        @Schema(description = "Current weather conditions")
        CurrentWeather current,
        
        @Schema(description = "Data source", example = "open-meteo")
        String source,
        
        @Schema(description = "Timestamp when data was retrieved (ISO-8601 UTC)", example = "2026-01-17T10:12:54Z")
        Instant retrievedAt
) {
    public static final String SOURCE_OPEN_METEO = "open-meteo";
    
    public static TemperatureResponse of(Location location, CurrentWeather current) {
        return new TemperatureResponse(location, current, SOURCE_OPEN_METEO, Instant.now());
    }
    
    public static TemperatureResponse of(Location location, CurrentWeather current, Instant retrievedAt) {
        return new TemperatureResponse(location, current, SOURCE_OPEN_METEO, retrievedAt);
    }
}
