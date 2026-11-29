package com.casms.identity.service;

import com.casms.identity.dto.UserLookupResponse;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.security.principal.CasmsPrincipal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.time.Instant;
import jakarta.persistence.EntityNotFoundException;
import java.util.Arrays;

@Slf4j
@Service
@RequiredArgsConstructor
public class IdentityService {

    private final UserRepository userRepository;
    private final RolePermissionRepository rolePermissions;

    public record AccountAccess(UUID userId, String username, String email, UserStatus status,
            Instant lastLoginAt, Instant createdAt, Instant updatedAt, List<String> roles,
            List<String> permissions) {}

    @Transactional(readOnly = true)
    public AccountAccess accountAccess(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("Account not found"));
        // Use the same authority resolution as authentication, including POS isolation.
        var principal = new CasmsPrincipal(user, rolePermissions);
        var permissions = principal.getAuthorities().stream().map(a -> a.getAuthority())
                .filter(authority -> !authority.startsWith("ROLE_"))
                .filter(authority -> Arrays.stream(Role.values()).noneMatch(r -> r.name().equals(authority)))
                .sorted().toList();
        var roles = principal.hasRole(Role.POS) ? List.of("POS")
                : user.getRoles().stream().map(Enum::name).sorted().toList();
        return new AccountAccess(user.getUserId(), user.getUsername(), user.getEmail(), user.getStatus(),
                user.getLastLoginAt(), user.getCreatedAt(), user.getUpdatedAt(), roles, permissions);
    }

    @Transactional(readOnly = true)
    public List<UserLookupResponse> findUsers(UserStatus status, String assignableFor) {
        UserStatus targetStatus = status != null ? status : UserStatus.ACTIVE;
        List<User> users = userRepository.findByStatus(targetStatus);

        boolean isOpIssue = "OPERATIONAL_ISSUE".equalsIgnoreCase(assignableFor);
        String capabilityLabel = isOpIssue ? "Operational Issue Handler" : null;

        return users.stream()
                .filter(
                        u -> {
                            if ("POS".equalsIgnoreCase(assignableFor)) return u.hasRole(Role.POS);
                            if ("ONBOARD_STAFF".equalsIgnoreCase(assignableFor))
                                return u.isStaff() && u.hasRole(Role.ONBOARD_STAFF);
                            if (isOpIssue) {
                                return isEligibleOperationalHandler(u);
                            }
                            return u.isStaff();
                        })
                .map(
                        u ->
                                UserLookupResponse.builder()
                                        .id(u.getUserId())
                                        .displayName(u.getUsername())
                                        .username(u.getUsername())
                                        .status(u.getStatus())
                                        .roles(u.getRoles().stream().map(Enum::name).sorted().toList())
                                        .capabilityLabel(capabilityLabel)
                                        .build())
                .toList();
    }

    public static boolean isEligibleOperationalHandler(User user) {
        if (user == null || !user.isStaff() || user.getStatus() != UserStatus.ACTIVE) {
            return false;
        }
        return user.hasAnyRole(
                Role.ADMIN,
                Role.OPERATIONS_MANAGER,
                Role.SHIP_MANAGER,
                Role.CRUISE_MANAGER,
                Role.ACTIVITY_SERVICE_MANAGER,
                Role.ONBOARD_STAFF);
    }
}
