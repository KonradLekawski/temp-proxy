package org.example.tempproxyapi.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Filter that adds security headers to all HTTP responses.
 * 
 * Headers added:
 * - X-Content-Type-Options: nosniff (prevents MIME type sniffing)
 * - X-Frame-Options: DENY (prevents clickjacking)
 * - X-XSS-Protection: 0 (disabled, modern browsers use CSP instead)
 * - Referrer-Policy: strict-origin-when-cross-origin (controls referrer information)
 * - Permissions-Policy: (restricts browser features)
 * 
 * Note: Content-Security-Policy is not set here as Swagger UI requires 
 * inline scripts. For production, consider disabling Swagger UI entirely.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class SecurityHeadersFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        
        // Prevent MIME type sniffing
        response.setHeader("X-Content-Type-Options", "nosniff");
        
        // Prevent clickjacking - page cannot be embedded in iframe
        response.setHeader("X-Frame-Options", "DENY");
        
        // XSS Protection - disabled as modern browsers use CSP
        // Setting to 0 is recommended by OWASP to avoid introducing vulnerabilities
        response.setHeader("X-XSS-Protection", "0");
        
        // Control referrer information sent with requests
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        
        // Restrict browser features (geolocation, camera, etc.)
        response.setHeader("Permissions-Policy", 
                "geolocation=(), camera=(), microphone=(), payment=()");
        
        // Cache control for API responses (no caching of sensitive data)
        if (request.getRequestURI().startsWith("/api/")) {
            response.setHeader("Cache-Control", "no-store, max-age=0");
        }
        
        filterChain.doFilter(request, response);
    }
}
