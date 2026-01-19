package org.example.tempproxyapi.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.example.tempproxyapi.domain.ErrorResponse;
import org.example.tempproxyapi.domain.TemperatureResponse;
import org.example.tempproxyapi.exception.RateLimitExceededException;
import org.example.tempproxyapi.service.RateLimiterService;
import org.example.tempproxyapi.service.TemperatureService;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Set;

@RestController
@RequestMapping("/api/v1")
@Validated
@Tag(name = "Temperature", description = "Temperature API endpoints")
public class TemperatureController {
    
    /**
     * Trusted proxy CIDR ranges (private networks).
     * Only trust X-Forwarded-For header if request comes from these ranges.
     */
    private static final Set<String> TRUSTED_PROXY_PREFIXES = Set.of(
            "10.",           // 10.0.0.0/8
            "172.16.", "172.17.", "172.18.", "172.19.", 
            "172.20.", "172.21.", "172.22.", "172.23.",
            "172.24.", "172.25.", "172.26.", "172.27.",
            "172.28.", "172.29.", "172.30.", "172.31.",  // 172.16.0.0/12
            "192.168.",      // 192.168.0.0/16
            "127.",          // localhost
            "0:0:0:0:0:0:0:1" // IPv6 localhost
    );
    
    private final TemperatureService temperatureService;
    private final RateLimiterService rateLimiterService;
    
    public TemperatureController(TemperatureService temperatureService, RateLimiterService rateLimiterService) {
        this.temperatureService = temperatureService;
        this.rateLimiterService = rateLimiterService;
    }
    
    @GetMapping(value = "/temperature", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Get current temperature",
            description = """
                    Fetches current temperature and wind speed for the given coordinates.
                    
                    Coordinates are quantized to a grid for caching:
                    - 0.01° ≈ 1.11 km (latitude)
                    - Longitude precision varies with latitude
                    
                    Rate limit: 60 requests per minute per IP.
                    """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "Temperature data retrieved successfully",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = TemperatureResponse.class),
                            examples = @ExampleObject(value = """
                                    {
                                      "location": { "lat": 52.52, "lon": 13.41 },
                                      "current": {
                                        "temperatureC": 1.2,
                                        "windSpeedKmh": 9.7
                                      },
                                      "source": "open-meteo",
                                      "retrievedAt": "2026-01-17T10:12:54Z"
                                    }
                                    """)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid coordinates",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ErrorResponse.class),
                            examples = @ExampleObject(value = """
                                    {
                                      "code": "VALIDATION_ERROR",
                                      "message": "Invalid latitude: must be between -90 and 90",
                                      "details": {},
                                      "requestId": "abc123",
                                      "timestamp": "2026-01-17T10:12:54Z"
                                    }
                                    """)
                    )
            ),
            @ApiResponse(
                    responseCode = "429",
                    description = "Rate limit exceeded",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ErrorResponse.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "502",
                    description = "Upstream error",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ErrorResponse.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "504",
                    description = "Upstream timeout",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ErrorResponse.class)
                    )
            )
    })
    public TemperatureResponse getTemperature(
            @Parameter(description = "Latitude (-90 to 90)", example = "52.52", required = true)
            @RequestParam
            @NotNull(message = "Latitude is required")
            @Min(value = -90, message = "Latitude must be >= -90")
            @Max(value = 90, message = "Latitude must be <= 90")
            Double lat,
            
            @Parameter(description = "Longitude (-180 to 180)", example = "13.41", required = true)
            @RequestParam
            @NotNull(message = "Longitude is required")
            @Min(value = -180, message = "Longitude must be >= -180")
            @Max(value = 180, message = "Longitude must be <= 180")
            Double lon,
            
            HttpServletRequest request
    ) {
        // Rate limiting by IP
        String clientIp = getClientIp(request);
        if (!rateLimiterService.tryConsume(clientIp)) {
            throw new RateLimitExceededException("Rate limit exceeded. Try again later.");
        }
        
        return temperatureService.getTemperature(lat, lon);
    }
    
    /**
     * Extracts client IP address from request.
     * 
     * Security: Only trusts X-Forwarded-For header if the immediate request
     * comes from a trusted proxy (private network). This prevents attackers
     * from bypassing rate limiting by spoofing the header.
     */
    private String getClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        
        // Only trust X-Forwarded-For if request comes from trusted proxy
        if (!isTrustedProxy(remoteAddr)) {
            return remoteAddr;
        }
        
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            // X-Forwarded-For format: client, proxy1, proxy2, ...
            // Take the first (leftmost) IP which is the original client
            String clientIp = xForwardedFor.split(",")[0].trim();
            
            // Validate IP format to prevent log injection
            if (isValidIpFormat(clientIp)) {
                return clientIp;
            }
        }
        
        return remoteAddr;
    }
    
    /**
     * Checks if the remote address is from a trusted proxy network.
     */
    private boolean isTrustedProxy(String remoteAddr) {
        if (remoteAddr == null) {
            return false;
        }
        
        for (String prefix : TRUSTED_PROXY_PREFIXES) {
            if (remoteAddr.startsWith(prefix)) {
                return true;
            }
        }
        
        return false;
    }
    
    /**
     * Validates IP address format to prevent log injection attacks.
     */
    private boolean isValidIpFormat(String ip) {
        if (ip == null || ip.length() > 45) { // Max IPv6 length
            return false;
        }
        
        // Simple validation: only allow alphanumeric, dots, colons (for IPv6)
        return ip.matches("^[a-fA-F0-9.:]+$");
    }
}
