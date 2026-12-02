package com.casms.ship.service;

import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.servlet.HandlerMapping;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Flow02OperationsScopeTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private CruisePlanOperationsAccess access(JdbcTemplate jdbc) {
        var actor=mock(CasmsPrincipal.class);when(actor.hasRole(Role.ADMIN)).thenReturn(false);
        var authorities=List.of(new SimpleGrantedAuthority("ROLE_OPERATIONS_MANAGER"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor,null,authorities));
        return new CruisePlanOperationsAccess(jdbc,mock(DepartureSaleTermsService.class),mock(CruiseWorkHandoffService.class));
    }
    private MockHttpServletRequest request(String path,UUID id) {
        var request=new MockHttpServletRequest("POST",path.replace("{cruiseId}",id.toString()));
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,path);
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,Map.of("cruiseId",id.toString()));return request;
    }
    @Test void permitsOnlyExplicitPreparationRoutesOnDraftWithCoordinator() {
        for(String path:List.of("/cruise/{cruiseId}/regulations/private","/cruises/{cruiseId}/regulations/private/{regulationId}/activate","/cruise/{cruiseId}/disembarkation")) {
            var jdbc=mock(JdbcTemplate.class);var id=UUID.randomUUID();var subject=access(jdbc);
            when(jdbc.queryForObject(contains("preparation_coordinator_id IS NOT NULL"),eq(Boolean.class),eq(id))).thenReturn(true);
            assertTrue(subject.preHandle(request(path,id),new MockHttpServletResponse(),new Object()));
        }
    }
    @Test void preparationScopeDoesNotBypassPlanApprovalOrOpenSale() {
        for(String path:List.of("/cruise-plans/{cruiseId}/approve","/cruise-plans/{cruiseId}/open-sale","/cruise/{cruiseId}/regulations")) {
            var jdbc=mock(JdbcTemplate.class);var id=UUID.randomUUID();var subject=access(jdbc);
            assertThrows(AccessDeniedException.class,()->subject.preHandle(request(path,id),new MockHttpServletResponse(),new Object()));
            verify(jdbc,never()).queryForObject(contains("preparation_coordinator_id IS NOT NULL"),eq(Boolean.class),eq(id));
        }
    }
    @Test void nonDraftOrUnassignedCruiseStillNeedsReceivedDossier() {
        var jdbc=mock(JdbcTemplate.class);var id=UUID.randomUUID();var subject=access(jdbc);
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(id))).thenReturn(false);
        assertThrows(AccessDeniedException.class,()->subject.preHandle(request("/cruise/{cruiseId}/regulations/private",id),new MockHttpServletResponse(),new Object()));
    }
}
