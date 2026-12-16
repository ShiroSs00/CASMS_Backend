package com.casms.coreiam;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOriginPatterns(List.of("*"));
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "If-Match", "Idempotency-Key", "Accept", "X-Requested-With"));
        cfg.setExposedHeaders(List.of("X-Cruise-Revision", "ETag"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cfg);
        return source;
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
            if ("/api/payments/sepay/webhook".equals(request.getServletPath())
                    || "/api/pos/service-usage".equals(request.getServletPath())) {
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

