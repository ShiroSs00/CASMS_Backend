package com.casms.security.principal;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.io.Serial;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import com.casms.identity.entity.RolePermission;
import java.util.Arrays;

@Getter
@RequiredArgsConstructor
public class CasmsPrincipal implements UserDetails {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient User user;
    private final transient RolePermissionRepository rolePermissionRepository;
    private transient Set<Permission> cachedPermissions;
    private transient Collection<GrantedAuthority> cachedAuthorities;

    public UUID getUserId() {
        return user.getUserId();
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        if (cachedAuthorities != null) {
            return cachedAuthorities;
        }
        if (user.hasRole(Role.POS)) {
            cachedAuthorities = Set.of(
                    new SimpleGrantedAuthority("ROLE_POS"), new SimpleGrantedAuthority("POS"));
            return cachedAuthorities;
        }
        Set<GrantedAuthority> authorities = new HashSet<>();
        addRoleAuthorities(authorities);
        for (Permission p : resolvePermissions()) {
            authorities.add(new SimpleGrantedAuthority(p.name()));
        }
        cachedAuthorities = Set.copyOf(authorities);
        return cachedAuthorities;
    }

    private void addRoleAuthorities(Set<GrantedAuthority> authorities) {
        if (user.getRoles() == null) {
            return;
        }
        for (Role role : user.getRoles()) {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + role.name()));
            authorities.add(new SimpleGrantedAuthority(role.name()));
        }
    }

    /**
     * A12: Resolve role permissions ONCE per principal instance using batched findAllById
     * (with safe fallback to findByRole for single-role/unit-test mocks), eliminating repeated
     * per-check DB queries on 4-connection Hikari pools.
     */
    private Set<Permission> resolvePermissions() {
        if (cachedPermissions != null) {
            return cachedPermissions;
        }
        if (user.hasRole(Role.POS) || user.getRoles() == null || user.getRoles().isEmpty() || rolePermissionRepository == null) {
            cachedPermissions = Set.of();
            return cachedPermissions;
        }
        Set<Permission> perms = new HashSet<>();
        var roles = user.getRoles();
        if (roles.size() > 1) {
            var batch = rolePermissionRepository.findAllById(roles);
            if (batch != null && !batch.isEmpty()) {
                for (RolePermission rp : batch) {
                    if (rp.getPermissions() != null) {
                        perms.addAll(rp.getPermissions());
                    }
                }
                cachedPermissions = Set.copyOf(perms);
                return cachedPermissions;
            }
        }
        for (Role role : roles) {
            rolePermissionRepository
                    .findByRole(role)
                    .map(RolePermission::getPermissions)
                    .ifPresent(perms::addAll);
        }
        cachedPermissions = Set.copyOf(perms);
        return cachedPermissions;
    }

    @Override
    public String getPassword() {
        return user.getPasswordHash();
    }

    @Override
    public String getUsername() {
        return user.getUsername();
    }

    @Override
    public boolean isAccountNonLocked() {
        return user.getStatus() != UserStatus.LOCKED;
    }

    @Override
    public boolean isEnabled() {
        return user.getStatus() == UserStatus.ACTIVE;
    }

    public boolean hasRole(Role role) {
        if (user.hasRole(Role.POS)) return role == Role.POS;
        return user.hasRole(role);
    }

    public boolean hasAnyRole(Role... roles) {
        return Arrays.stream(roles).anyMatch(this::hasRole);
    }

    public boolean hasAllRoles(Role... roles) {
        return Arrays.stream(roles).allMatch(this::hasRole);
    }

    public boolean hasPermission(Permission permission) {
        if (permission == null || user.hasRole(Role.POS)) return false;
        return resolvePermissions().contains(permission);
    }

    public boolean hasAnyPermission(Permission... permissions) {
        for (Permission perm : permissions) {
            if (hasPermission(perm)) {
                return true;
            }
        }
        return false;
    }

    public boolean hasAllPermissions(Permission... permissions) {
        for (Permission perm : permissions) {
            if (!hasPermission(perm)) {
                return false;
            }
        }
        return true;
    }

    public boolean isAdmin() {
        return user.isAdmin();
    }

    public boolean isStaff() {
        return user.isStaff();
    }

    public boolean hasAuthority(String authority) {
        if (authority == null) {
            return false;
        }
        return getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equalsIgnoreCase(authority));
    }
}
