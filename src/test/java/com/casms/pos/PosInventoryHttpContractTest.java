package com.casms.pos;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.common.exception.GlobalExceptionHandler;
import com.casms.config.SecurityConfig;
import com.casms.identity.entity.RolePermission;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtAuthenticationFilter;
import com.casms.security.jwt.JwtService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

class PosInventoryHttpContractTest {
    private static final String BEARER = "Bearer test-token";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, JwtAuthenticationFilter.class, GlobalExceptionHandler.class,
            PosInventoryController.class})
    static class Config {
        @Bean PosInventoryService inventory() { return mock(PosInventoryService.class); }
        @Bean JwtService jwtService() { return mock(JwtService.class); }
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean RolePermissionRepository permissions() { return mock(RolePermissionRepository.class); }
    }

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private PosInventoryService inventory;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context, "jwt.expiration-ms=60000");
        context.register(Config.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        inventory = context.getBean(PosInventoryService.class);
    }

    @AfterEach
    void closeContext() { context.close(); }

    @Test
    void anonymousCannotReadPosInventory() throws Exception {
        mvc.perform(get("/pos/inventory")).andExpect(status().isForbidden());
        verifyNoInteractions(inventory);
    }

    @Test
    void posManagerCanReadInventoryWithoutCredentials() throws Exception {
        authenticate(Role.OPERATIONS_MANAGER, Set.of(Permission.POS_MANAGE));
        when(inventory.list(0, 20)).thenReturn(List.of(new PosInventoryService.InventoryItem(
                UUID.randomUUID(), "OP-POS-DINING-01", "POS DINING 01", "DINING", "HANDHELD",
                "MD-DINING", List.of("SERVICE_READ"), "READY_UNASSIGNED", null,
                "SYNTHETIC_INVENTORY")));

        mvc.perform(get("/pos/inventory")
                        .header(HttpHeaders.AUTHORIZATION, BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].deviceCode").value("OP-POS-DINING-01"))
                .andExpect(jsonPath("$.data[0].status").value("READY_UNASSIGNED"))
                .andExpect(jsonPath("$.data[0].terminalId").doesNotExist());
        verify(inventory).list(0, 20);
    }

    @Test
    void authenticatedUserWithoutPosManageCannotReadInventory() throws Exception {
        authenticate(Role.OPERATIONS_MANAGER, Set.of(Permission.SERVICE_READ));
        mvc.perform(get("/pos/inventory").header(HttpHeaders.AUTHORIZATION, BEARER))
                .andExpect(status().isForbidden());
        verifyNoInteractions(inventory);
    }

    private User authenticate(Role role, Set<Permission> permissions) {
        var repository = context.getBean(RolePermissionRepository.class);
        when(repository.findByRole(role)).thenReturn(Optional.of(new RolePermission(role, permissions)));
        User user = new User();
        user.setUserId(UUID.randomUUID());
        user.setUsername("pos-manager");
        user.setStatus(UserStatus.ACTIVE);
        user.setRoles(Set.of(role));
        var jwt = context.getBean(JwtService.class);
        when(jwt.findValidUserId("test-token")).thenReturn(Optional.of(user.getUserId()));
        when(context.getBean(UserRepository.class).findById(user.getUserId()))
                .thenReturn(Optional.of(user));
        return user;
    }
}
