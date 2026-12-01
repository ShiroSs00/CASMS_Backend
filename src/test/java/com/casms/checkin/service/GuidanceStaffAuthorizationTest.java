package com.casms.checkin.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.checkin.controller.GuidanceSessionController;
import com.casms.checkin.dto.request.GuidanceAttendanceRequest;
import com.casms.checkin.enums.GuidanceSessionStatus;
import java.util.Arrays;
import java.util.UUID;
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

class GuidanceStaffAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean GuidanceSessionService service() { return mock(GuidanceSessionService.class); }
        @Bean GuidanceSessionController controller(GuidanceSessionService service) {
            return new GuidanceSessionController(service);
        }
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    void authenticate(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "qa", "unused", Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    void assertDenied(String... authorities) {
        authenticate(authorities);
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var controller = context.getBean(GuidanceSessionController.class);
            var id = UUID.randomUUID();
            assertThrows(AccessDeniedException.class, () -> controller.updateStatus(id, GuidanceSessionStatus.Completed));
            assertThrows(AccessDeniedException.class, () -> controller.autoPopulate(id));
            assertThrows(AccessDeniedException.class, () -> controller.recordAttendance(id, new GuidanceAttendanceRequest()));
            assertThrows(AccessDeniedException.class, () -> controller.listParticipants(id));
            verifyNoInteractions(context.getBean(GuidanceSessionService.class));
        }
    }

    @Test void passengerCannotSelfAttestDespiteHavingOnlineCheckinPermission() {
        assertDenied("ROLE_PASSENGER", "CHECKIN_UPDATE");
    }
    @Test void staffRoleAloneDoesNotGrantAttendancePermission() {
        assertDenied("ROLE_OPERATIONS_MANAGER");
    }
    @Test void posCannotUseStaffAttendanceEndpointsEvenWithMixedRoles() {
        assertDenied("ROLE_POS", "ROLE_BOOKING_AGENT", "CHECKIN_UPDATE");
    }
    @Test void bookingAgentWithExistingPermissionCanUseAttendanceWorkflow() {
        authenticate("ROLE_BOOKING_AGENT", "CHECKIN_UPDATE");
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var controller = context.getBean(GuidanceSessionController.class);
            var service = context.getBean(GuidanceSessionService.class);
            var id = UUID.randomUUID();
            var request = new GuidanceAttendanceRequest();
            controller.updateStatus(id, GuidanceSessionStatus.Completed);
            controller.autoPopulate(id);
            controller.recordAttendance(id, request);
            controller.listParticipants(id);
            verify(service).updateStatus(id, GuidanceSessionStatus.Completed);
            verify(service).autoPopulateParticipants(id);
            verify(service).recordAttendance(id, request);
            verify(service).listParticipants(id);
        }
    }
}
