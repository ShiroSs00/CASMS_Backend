package com.casms.coreiam;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
class CoreSecurity {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    static final List<String> DEFAULT_DEV_ALLOWED_ORIGINS = List.of(
            "https://adminocevie.vercel.app",
            "https://ocevie.vercel.app",
            "http://localhost:3000",
            "http://localhost:5173",
            "http://localhost:5174",
            "http://127.0.0.1:3000",
            "http://127.0.0.1:5173",
            "http://127.0.0.1:5174");

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            Environment env,
            @Value("${coreiam.cors.allowed-origins:}") String allowedOriginsRaw) {
        boolean isProd = Arrays.stream(env.getActiveProfiles())
                .map(p -> p.toLowerCase(Locale.ROOT))
                .anyMatch(p -> p.equals("prod") || p.equals("production"));
        List<String> origins = resolveAllowedOrigins(allowedOriginsRaw, isProd);
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(origins);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of(
                "Authorization", "Content-Type", "If-Match", "Idempotency-Key",
                "Accept", "X-Requested-With", "X-Pos-Device-Token", "X-Offline-Session-Token"));
        cfg.setExposedHeaders(List.of("X-Cruise-Revision", "ETag", "Content-Disposition", "X-Asset-Sha256", "Date"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cfg);
        return source;
    }

    static List<String> resolveAllowedOrigins(String raw, boolean isProd) {
        List<String> parsed = raw == null || raw.isBlank()
                ? List.of()
                : Arrays.stream(raw.split("[,;]"))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .distinct()
                        .toList();
        if (parsed.isEmpty()) {
            if (isProd) {
                throw new IllegalStateException(
                        "Fail-closed: coreiam.cors.allowed-origins must be explicitly configured in production");
            }
            return DEFAULT_DEV_ALLOWED_ORIGINS;
        }
        for (String origin : parsed) {
            if (origin.contains("*")) {
                throw new IllegalStateException(
                        "Fail-closed: wildcard CORS origins are prohibited (found: " + origin + ")");
            }
            if (!origin.startsWith("https://") && !origin.startsWith("http://")) {
                throw new IllegalStateException(
                        "Invalid CORS origin format (must start with http:// or https://): " + origin);
            }
            if (isProd && origin.startsWith("http://")) {
                throw new IllegalStateException(
                        "Fail-closed: non-HTTPS CORS origin prohibited in production: " + origin);
            }
        }
        return parsed;
    }

    @Bean
    SecurityFilterChain coreSecurityFilterChain(HttpSecurity http, CoreTokens tokens) throws Exception {
        return http
                .cors(Customizer.withDefaults())
                .csrf(config -> config.disable())
                .sessionManagement(config -> config.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(config -> config
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/register-phone",
                                "/api/auth/login", "/api/auth/activate", "/api/auth/activate-passenger",
                                "/api/auth/activate-passenger/resend",
                                "/api/auth/forgot-password", "/api/auth/reset-password").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/public/cruises", "/api/public/cruises/*",
                                "/api/public/cruises/*/available-cabins", "/api/offline/snapshots/current",
                                "/api/offline/snapshots/public-key").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/public/cruises/*/quote", "/api/payments/sepay/webhook",
                                "/api/pos/service-usage", "/api/pos/service-usage/*/reverse",
                                "/api/offline/sessions", "/api/offline/sync-batch",
                                "/api/offline/sources/acknowledge").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(config -> config.authenticationEntryPoint(
                        (request, response, ex) -> jsonError(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized")))
                .addFilterBefore(new BearerFilter(tokens), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    private static void jsonError(HttpServletResponse response, int status, String error) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().printf("{\"status\":%d,\"error\":\"%s\"}", status, error);
    }

    private static final class BearerFilter extends OncePerRequestFilter {
        private final CoreTokens tokens;

        private BearerFilter(CoreTokens tokens) {
            this.tokens = tokens;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String path = request.getServletPath();
            if ("/api/payments/sepay/webhook".equals(path)
                    || "/api/pos/service-usage".equals(path)
                    || (path.startsWith("/api/pos/service-usage/") && path.endsWith("/reverse")
                        && request.getHeader("X-Pos-Device-Token") != null)
                    || (path.startsWith("/api/offline/") && request.getHeader("X-Pos-Device-Token") != null
                        && request.getHeader(HttpHeaders.AUTHORIZATION) == null)) {
                chain.doFilter(request, response);
                return;
            }
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null) {
                CorePrincipal principal = header.regionMatches(true, 0, "Bearer ", 0, 7)
                        ? tokens.authenticate(header.substring(7)) : null;
                if (principal == null) {
                    jsonError(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized");
                    return;
                }
                if (request.getServletPath().startsWith("/api/supplier/me/")
                        && (request.getHeader("X-Supplier-Id") != null || request.getHeader("Supplier-Id") != null
                            || Collections.list(request.getParameterNames()).stream()
                                .anyMatch(k -> "supplierId".equalsIgnoreCase(k) || "supplier_id".equalsIgnoreCase(k)))) {
                    jsonError(response, HttpServletResponse.SC_BAD_REQUEST, "Bad Request");
                    return;
                }
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
                SecurityContextHolder.setContext(context);
            }
            chain.doFilter(request, response);
        }
    }
}

