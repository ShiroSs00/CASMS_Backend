package com.casms.security.jwt;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerExceptionResolver;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtAsyncDispatchTest {
    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void asyncDispatchReauthenticatesTheBearerWithoutAddingPermissions() throws Exception {
        var id = UUID.randomUUID();
        var jwt = mock(JwtService.class);
        var users = mock(UserRepository.class);
        var permissions = mock(RolePermissionRepository.class);
        var user = new User();
        user.setUserId(id);
        user.setUsername("async-fixture");
        user.setStatus(UserStatus.ACTIVE);
        user.addRole(Role.HR_MANAGER);
        when(jwt.findValidUserId("async-test-token")).thenReturn(Optional.of(id));
        when(users.findById(id)).thenReturn(Optional.of(user));
        when(permissions.findByRole(Role.HR_MANAGER)).thenReturn(Optional.empty());
        var filter = new JwtAuthenticationFilter(jwt, users, permissions, mock(HandlerExceptionResolver.class));
        var request = asyncRequest();
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            assertNotNull(auth);
            assertTrue(auth.isAuthenticated());
            assertEquals(java.util.Set.of("ROLE_HR_MANAGER", "HR_MANAGER"), auth.getAuthorities().stream()
                    .map(Object::toString).collect(java.util.stream.Collectors.toSet()));
        });
        verify(jwt).findValidUserId("async-test-token");
    }

    @Test
    void asyncDispatchDoesNotAuthenticateAnInvalidToken() throws Exception {
        var jwt = mock(JwtService.class);
        when(jwt.findValidUserId("async-test-token")).thenReturn(Optional.empty());
        var users = mock(UserRepository.class);
        var filter = new JwtAuthenticationFilter(jwt, users, mock(RolePermissionRepository.class), mock(HandlerExceptionResolver.class));
        filter.doFilter(asyncRequest(), new MockHttpServletResponse(), (req, res) ->
                assertNull(SecurityContextHolder.getContext().getAuthentication()));
        verifyNoInteractions(users);
    }

    private MockHttpServletRequest asyncRequest() {
        var request = new MockHttpServletRequest("GET", "/notifications/stream");
        request.setDispatcherType(DispatcherType.ASYNC);
        request.setAsyncStarted(true);
        request.addHeader("Authorization", "Bearer async-test-token");
        return request;
    }
}
