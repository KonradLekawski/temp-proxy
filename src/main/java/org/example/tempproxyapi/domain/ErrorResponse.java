package org.example.tempproxyapi.domain;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.Map;

@Schema(description = "Error response schema")
public record ErrorResponse(
        @Schema(description = "Error code", example = "VALIDATION_ERROR")
        String code,
        
        @Schema(description = "Human-readable error message", example = "Invalid latitude value")
        String message,
        
        @Schema(description = "Additional error details")
        Map<String, Object> details,
        
        @Schema(description = "Request ID for tracing", example = "abc123")
        String requestId,
        
        @Schema(description = "Timestamp of the error", example = "2026-01-17T10:12:54Z")
        Instant timestamp
) {
    public static ErrorResponse of(String code, String message, String requestId) {
        return new ErrorResponse(code, message, Map.of(), requestId, Instant.now());
    }
    
    public static ErrorResponse of(String code, String message, Map<String, Object> details, String requestId) {
        return new ErrorResponse(code, message, details, requestId, Instant.now());
    }
}
