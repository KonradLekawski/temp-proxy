package org.example.tempproxyapi.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Exception thrown when upstream API (Open-Meteo) fails.
 * Returns HTTP 502 Bad Gateway by default.
 * Use isTimeout() to check if it's a timeout (504 Gateway Timeout).
 */
@ResponseStatus(HttpStatus.BAD_GATEWAY)
public class UpstreamException extends RuntimeException {
    
    private final boolean timeout;
    
    public UpstreamException(String message) {
        super(message);
        this.timeout = false;
    }
    
    public UpstreamException(String message, Throwable cause) {
        super(message, cause);
        this.timeout = false;
    }
    
    public UpstreamException(String message, Throwable cause, boolean timeout) {
        super(message, cause);
        this.timeout = timeout;
    }
    
    public boolean isTimeout() {
        return timeout;
    }
}
