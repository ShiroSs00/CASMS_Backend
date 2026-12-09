package com.casms.config;

import com.casms.identity.repository.RolePermissionRepository;
import com.casms.security.authorization.CasmsPermissionEvaluator;
import com.casms.security.jwt.JwtAuthenticationFilter;

import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.Http403ForbiddenEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true, securedEnabled = true, jsr250Enabled = true)
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final RolePermissionRepository rolePermissionRepository;

    @Value("${springdoc.swagger-ui.enabled:false}")
    private boolean swaggerEnabled;

    @Value("${spring.h2.console.enabled:false}")
    private boolean h2ConsoleEnabled;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        RequestMatcher bearerTokenRequest =
                request -> {
                    String authHeader = request.getHeader("Authorization");
                    return authHeader != null && authHeader.startsWith("Bearer ");
                };
        RequestMatcher storedAssetPath = new AntPathRequestMatcher(
                "/ship-model-assets/*/versions/*/assets/**", HttpMethod.GET.name());
        http.cors(Customizer.withDefaults())
                .csrf(
                        csrf ->
                                csrf.ignoringRequestMatchers(
                                        new AntPathRequestMatcher("/auth/**"),
                                        new AntPathRequestMatcher("/edge/**"),
                                        new AntPathRequestMatcher("/booking/**"),
                                        new AntPathRequestMatcher("/payment/sepay/**"),
                                        new AntPathRequestMatcher("/payment/guest/**"),
                                        new AntPathRequestMatcher("/api/v1/payments/webhooks/**"),
                                        new AntPathRequestMatcher("/h2-console/**"),
                                        new AntPathRequestMatcher("/v3/api-docs/**"),
                                        new AntPathRequestMatcher("/swagger-ui/**"),
                                        new AntPathRequestMatcher("/swagger-ui.html"),
                                        bearerTokenRequest))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        errors -> {
                            var forbidden = new Http403ForbiddenEntryPoint();
                            errors.authenticationEntryPoint((request, response, exception) -> {
                                if (bearerTokenRequest.matches(request)) {
                                    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                                    response.setStatus(HttpStatus.UNAUTHORIZED.value());
                                } else {
                                    forbidden.commence(request, response, exception);
                                }
                            });
                        })
                .authorizeHttpRequests(
                        auth -> {
                                auth.requestMatchers(request -> request.getDispatcherType() == DispatcherType.ASYNC
                                                && storedAssetPath.matches(request))
                                        .permitAll();
                                if (swaggerEnabled) {
                                    auth.requestMatchers(
                                                    "/v3/api-docs/**",
                                                    "/v3/api-docs.yaml",
                                                    "/swagger-ui/**",
                                                    "/swagger-ui.html",
                                                    "/swagger-resources/**",
                                                    "/webjars/**")
                                            .permitAll();
                                }
                                if (h2ConsoleEnabled) {
                                    auth.requestMatchers("/h2-console/**").permitAll();
                                }
                                auth.requestMatchers(
                                                HttpMethod.GET,
                                                "/edge/health",
                                                "/edge/bootstrap/**",
                                                "/edge/sync/pull",
                                                "/edge/sync/status")
                                        .permitAll()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/edge/claim",
                                                "/edge/ownership/return",
                                                "/edge/sync/push",
                                                "/edge/sync/ack")
                                        .permitAll()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/auth/login",
                                                "/auth/booking-account/activate",
                                                "/auth/employee-account/activate",
                                                "/auth/refresh",
                                                "/auth/logout")
                                        .permitAll()
                                        .requestMatchers(
                                                "/booking/available-cabins", "/cruise/*/service-packages/available", "/cruise/*/insurance/optional-addons",
                                                "/booking/3d-available-cabins",
                                                "/booking/lookup",
                                                "/booking/lookup/**",
                                                "/booking/recovery",
                                                "/payment/sepay/webhook",
                                                "/payment/guest/promo/validate",
                                                "/api/v1/payments/webhooks/**")
                                        .permitAll()
                                        .requestMatchers(
                                                HttpMethod.GET,
                                                "/payment/sepay/config",
                                                "/payment/sepay/config/surcharge",
                                                "/api/v1/currencies",
                                                "/api/v1/exchange-rates",
                                                "/api/v1/currency-conversion",
                                                "/booking/quotes/**",
                                                "/usd-display-rate",
                                                "/cruise",
                                                "/cruise/**",
                                                "/destinations",
                                                "/destinations/**",
                                                "/ports",
                                                "/ports/**",
                                                "/ships/**",
                                                "/itineraries",
                                                "/itineraries/**",
                                                "/cruise-stops/**",
                                                "/decks/**",
                                                "/cabins/**",
                                                "/servicepackage/packages",
                                                "/servicepackage/packages/**")
                                        .permitAll()
                                        .requestMatchers(
                                                HttpMethod.POST, "/booking", "/booking/quotes", "/booking/cabin-price-preview")
                                        .permitAll()
                                        .anyRequest()
                                        .authenticated();
                        })
                .addFilterBefore(
                        jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config)
            throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public PermissionEvaluator permissionEvaluator() {
        return new CasmsPermissionEvaluator(rolePermissionRepository);
    }
}
