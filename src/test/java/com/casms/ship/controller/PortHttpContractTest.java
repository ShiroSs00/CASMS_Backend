package com.casms.ship.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.audit.AuditRepository;
import com.casms.audit.AuditService;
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
import com.casms.ship.dto.response.PortResponse;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.service.PortService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

class PortHttpContractTest {
    private static final String BEARER = "Bearer test-token";

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        GlobalExceptionHandler.class,
        PortController.class
    })
    static class Config implements WebMvcConfigurer {
        @Bean
        PortService portService() {
            return mock(PortService.class);
        }

        @Bean
        AuditRepository auditRepository() {
            return mock(AuditRepository.class);
        }

        @Bean
        AuditService auditService() {
            return mock(AuditService.class);
        }

        @Bean
        JwtService jwtService() {
            return mock(JwtService.class);
        }

        @Bean
        UserRepository users() {
            return mock(UserRepository.class);
        }

        @Bean
        RolePermissionRepository permissions() {
            return mock(RolePermissionRepository.class);
        }

        @Override
        public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
            resolvers.add(new PageableHandlerMethodArgumentResolver());
        }
    }

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private PortService portService;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context, "jwt.expiration-ms=60000");
        context.register(Config.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        portService = context.getBean(PortService.class);
    }

    @AfterEach
    void closeContext() {
        context.close();
    }

    @Test
    void anonymousCanReadActivePorts() throws Exception {
        PortResponse activePort = samplePort("VN-HPH", PortStatus.ACTIVE);
        when(portService.listAllActive(isNull(), isNull())).thenReturn(List.of(activePort));

        mvc.perform(get("/ports/active"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].portCode").value("VN-HPH"))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"));
        verify(portService).listAllActive(isNull(), isNull());
    }

    @Test
    void anonymousCannotReadAdminPortCatalogue() throws Exception {
        mvc.perform(get("/ports")).andExpect(status().isForbidden());
        verifyNoInteractions(portService);
    }

    @Test
    void authenticatedUserWithoutPortReadIsRejected() throws Exception {
        authenticate(Role.OPERATIONS_MANAGER, Set.of(Permission.SERVICE_READ));

        mvc.perform(get("/ports").header(HttpHeaders.AUTHORIZATION, BEARER))
                .andExpect(status().isForbidden());
        verifyNoInteractions(portService);
    }

    @Test
    void authenticatedUserWithPortReadCanReadAdminPortCatalogue() throws Exception {
        authenticate(Role.OPERATIONS_MANAGER, Set.of(Permission.PORT_READ));
        PortResponse port = samplePort("VN-DAD", PortStatus.ACTIVE);
        when(portService.list(isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(port), PageRequest.of(0, 20), 1));

        mvc.perform(get("/ports").header(HttpHeaders.AUTHORIZATION, BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content[0].portCode").value("VN-DAD"));
        verify(portService).list(isNull(), isNull(), isNull(), any(Pageable.class));
    }

    private PortResponse samplePort(String code, PortStatus status) {
        PortResponse response = new PortResponse();
        response.setPortId(UUID.randomUUID());
        response.setPortCode(code);
        response.setPortName("Port " + code);
        response.setCountryCode("VN");
        response.setStatus(status);
        return response;
    }

    private User authenticate(Role role, Set<Permission> permissions) {
        var repository = context.getBean(RolePermissionRepository.class);
        when(repository.findByRole(role))
                .thenReturn(Optional.of(new RolePermission(role, permissions)));
        User user = new User();
        user.setUserId(UUID.randomUUID());
        user.setUsername("port-test-user");
        user.setStatus(UserStatus.ACTIVE);
        user.setRoles(Set.of(role));
        var jwt = context.getBean(JwtService.class);
        when(jwt.findValidUserId("test-token")).thenReturn(Optional.of(user.getUserId()));
        when(context.getBean(UserRepository.class).findById(user.getUserId()))
                .thenReturn(Optional.of(user));
        return user;
    }
}
