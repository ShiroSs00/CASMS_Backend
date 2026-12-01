package com.casms.activity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.security.principal.CasmsPrincipal;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class AssignedOnboardWorkScopeTest {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    AssignedOnboardWorkScope scope = new AssignedOnboardWorkScope(jdbc);
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private UUID login(Role role) {
        User user = new User(); user.setUserId(UUID.randomUUID());
        user.setStatus(UserStatus.ACTIVE); user.setRoles(EnumSet.of(role));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(new CasmsPrincipal(user, null), null));
        return user.getUserId();
    }

    @Test void onlyActualAssignedDutyIsVisibleToOnboardStaff() {
        UUID actor = login(Role.ONBOARD_STAFF), activity = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(activity), eq(actor))).thenReturn(false);
        assertFalse(scope.activity(activity));
        assertThrows(AccessDeniedException.class, () -> scope.requireActivity(activity));
    }

    @Test void assignedTourCanBeReadAndNullResourceCannot() {
        UUID actor = login(Role.ONBOARD_STAFF), tour = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(tour), eq(actor))).thenReturn(true);
        assertDoesNotThrow(() -> scope.requireExcursion(tour));
        assertFalse(scope.excursion(null));
    }

    @Test void managerFlowRetainsItsExistingAuthorizationBoundary() {
        login(Role.ACTIVITY_SERVICE_MANAGER);
        assertTrue(scope.activity(UUID.randomUUID()));
        assertFalse(AssignedOnboardWorkScope.restricted());
        verifyNoInteractions(jdbc);
    }
}
