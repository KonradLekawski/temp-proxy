package org.example.tempproxyapi.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Temperature Proxy API")
                        .description("""
                                REST API that fetches current temperature from Open-Meteo and returns a normalized response.
                                
                                ## Features
                                - Real-time temperature data from Open-Meteo
                                - Grid-based caching for efficient upstream calls
                                - Rate limiting per IP
                                - Prometheus metrics
                                
                                ## Grid Precision
                                Coordinates are quantized to a configurable grid:
                                - 0.01° ≈ 1.11 km (latitude)
                                - 0.1° ≈ 11.13 km (latitude)
                                - Longitude precision varies with latitude (e.g., at 52°: 0.01° ≈ 0.68 km)
                                """)
                        .version("1.0.0")
                        .contact(new Contact()
                                .name("API Support")
                                .email("support@example.org"))
                        .license(new License()
                                .name("MIT")
                                .url("https://opensource.org/licenses/MIT")))
                .servers(List.of(
                        new Server().url("/").description("Current server")
                ));
    }
}
