package org.example.tempproxyapi.infra.openmeteo;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Response from Open-Meteo API.
 * Example:
 * {
 *   "latitude": 52.52,
 *   "longitude": 13.419998,
 *   "current": {
 *     "temperature_2m": 1.2,
 *     "wind_speed_10m": 9.7
 *   }
 * }
 */
public record OpenMeteoResponse(
        double latitude,
        double longitude,
        Current current
) {
    public record Current(
            @JsonProperty("temperature_2m") Double temperature2m,
            @JsonProperty("wind_speed_10m") Double windSpeed10m
    ) {}
}
