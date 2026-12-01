package com.casms.identity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.identity.entity.User;
import com.casms.identity.entity.RolePermission;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.controller.IdentityController;
import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

class AccountAccessTest {
    private final UserRepository users = mock(UserRepository.class);
    private final RolePermissionRepository roles = mock(RolePermissionRepository.class);
    private final IdentityService service = new IdentityService(users, roles);

    private User account(Role role) {
        User user = new User();
        user.setUserId(UUID.randomUUID());
        user.setUsername("operations_manager"); // The name must never determine the role.
        user.setStatus(UserStatus.DISABLED);
        user.setRoles(EnumSet.of(role));
        when(users.findById(user.getUserId())).thenReturn(Optional.of(user));
        return user;
    }

    @Test void returnsActualRolesAndAssignedPermissionsForDisabledAccount() {
        User user = account(Role.ONBOARD_STAFF);
        when(roles.findByRole(Role.ONBOARD_STAFF)).thenReturn(Optional.of(
                RolePermission.of(Role.ONBOARD_STAFF, Permission.SERVICE_REQUEST_EXECUTE)));
        var result = service.accountAccess(user.getUserId());
        assertEquals(java.util.List.of("ONBOARD_STAFF"), result.roles());
        assertEquals(java.util.List.of("SERVICE_REQUEST_EXECUTE"), result.permissions());
        assertEquals(UserStatus.DISABLED, result.status());
    }

    @Test void posIsolationUsesSameResolutionAsAuthentication() {
        User user = account(Role.POS);
        user.addRole(Role.ADMIN);
        var result = service.accountAccess(user.getUserId());
        assertEquals(java.util.List.of("POS"), result.roles());
        assertTrue(result.permissions().isEmpty());
        verifyNoInteractions(roles);
    }

    @Test void missingAccountDoesNotProduceEmptySuccess() {
        when(users.findById(any())).thenReturn(Optional.empty());
        assertThrows(jakarta.persistence.EntityNotFoundException.class,
                () -> service.accountAccess(UUID.randomUUID()));
    }

    @Test void detailedAccessRequiresBothAdminRoleAndReadPermission() throws Exception {
        var annotation = IdentityController.class.getMethod("accountAccess", UUID.class)
                .getAnnotation(PreAuthorize.class);
        assertEquals("hasRole('ADMIN') and hasAuthority('USER_READ')", annotation.value());
    }
}
