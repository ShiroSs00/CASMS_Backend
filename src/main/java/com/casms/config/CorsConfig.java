package com.casms.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

@Configuration
public class CorsConfig {

    @Value("${casms.cors.required-origins:}")
    private String requiredOrigins;

    @Value("${casms.cors.allowed-origins:http://localhost:5173,http://localhost:5174,http://127.0.0.1:5173,http://127.0.0.1:5174,https://adminocevie.vercel.app,https://fcraft.io.vn}")
    private String allowedOrigins;

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        List<String> origins =
                Stream.of(requiredOrigins, allowedOrigins)
                        .filter(Objects::nonNull)
                        .flatMap(raw -> Arrays.stream(raw.split(",")))
                        .map(String::trim)
                        .filter(origin -> !origin.isEmpty() && !origin.contains("*"))
                        .distinct()
                        .toList();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
    "Authorization",
    "Content-Type",
    "X-Requested-With",
    "X-Correlation-Id",
    "Accept",
    "Idempotency-Key",
    "If-Match",
    "X-Guest-Token"
));
        config.setExposedHeaders(List.of("X-Correlation-Id", "Content-Disposition"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
