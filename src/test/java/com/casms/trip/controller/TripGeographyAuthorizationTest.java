package com.casms.trip.controller;

import com.casms.trip.service.TripGeographyCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class TripGeographyAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class SecurityConfig {
        @Bean TripCatalogController controller() { return mock(TripCatalogController.class); }
        @Bean TripGeographyCatalog geographyCatalog() { return mock(TripGeographyCatalog.class); }
    }

    @AfterEach
    void clearAuthentication() { SecurityContextHolder.clearContext(); }

    @Test
    void onlyCruiseManagerCanReadAndManageGeography() {
        try (var context = new AnnotationConfigApplicationContext(SecurityConfig.class)) {
            var controller = context.getBean(TripCatalogController.class);
            List<Runnable> actions = List.of(
                    () -> controller.listGeography(),
                    () -> controller.geographyCountryOptions(),
                    () -> controller.createCountry(new TripCatalogController.CreateCountryRequest("KR", "Hàn Quốc")),
                    () -> controller.changeGeographyStatus(TripGeographyCatalog.Kind.COUNTRY, "KR",
                            new TripCatalogController.GeographyStatusRequest(TripGeographyCatalog.Status.INACTIVE)));
            for (String role : List.of("ADMIN", "OPERATIONS_MANAGER", "SHIP_MANAGER", "ACTIVITY_SERVICE_MANAGER")) {
                authenticate(role);
                for (Runnable action : actions) assertThrows(AccessDeniedException.class, action::run, role);
            }
            authenticate("CRUISE_MANAGER");
            for (Runnable action : actions) assertDoesNotThrow(action::run);
        }
    }

    private static void authenticate(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "geography-test", "unused", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
