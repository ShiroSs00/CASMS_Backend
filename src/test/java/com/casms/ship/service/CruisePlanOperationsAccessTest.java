package com.casms.ship.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerMapping;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CruisePlanOperationsAccessTest {
    private final UUID cruiseId = UUID.randomUUID();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final DepartureSaleTermsService terms = mock(DepartureSaleTermsService.class);
    private final CruisePlanOperationsAccess access = new CruisePlanOperationsAccess(jdbc, terms);

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void pendingFeesAllowOnlyFeeFormBeforeSubmission() {
        authenticate("ROLE_OPERATIONS_MANAGER");
        when(terms.pendingSetup(cruiseId)).thenReturn(true);
        var response = new MockHttpServletResponse();
        assertTrue(access.preHandle(request("/cruise-plans/{cruiseId}/commercial-terms/sale"), response, this));
        assertThrows(AccessDeniedException.class,
                () -> access.preHandle(request("/cruise-plans/{cruiseId}"), response, this));
        assertThrows(AccessDeniedException.class,
                () -> access.preHandle(request("/cruise/{cruiseId}"), response, this));
    }

    @Test
    void submittedPlanAndPlannerCanOpenDetail() {
        var request = request("/cruise/{cruiseId}");
        var response = new MockHttpServletResponse();
        authenticate("ROLE_OPERATIONS_MANAGER");
        when(jdbc.queryForObject("SELECT EXISTS(" + CruisePlanOperationsAccess.RECEIVED_PLANS + " AND cruise_id=?)",
                Boolean.class, cruiseId)).thenReturn(true);
        assertTrue(access.preHandle(request, response, this));
        authenticate("ROLE_CRUISE_MANAGER");
        assertTrue(access.preHandle(request, response, this));
    }

    private MockHttpServletRequest request(String pattern) {
        var request = new MockHttpServletRequest();
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern);
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("cruiseId", cruiseId.toString()));
        return request;
    }

    @Test
    void itineraryDayInheritsScopeFromCruise() {
        UUID dayId = UUID.randomUUID();
        var request = request("/itinerary-days/{itineraryDayId}");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("itineraryDayId",dayId.toString()));
        when(jdbc.queryForList(contains("FROM \"ItineraryDay\""), eq(UUID.class), eq(dayId))).thenReturn(List.of(cruiseId));
        authenticate("ROLE_OPERATIONS_MANAGER");
        assertThrows(AccessDeniedException.class, () -> access.preHandle(request, new MockHttpServletResponse(), this));
        when(jdbc.queryForObject(contains("submitted_at IS NOT NULL"), eq(Boolean.class), eq(cruiseId))).thenReturn(true);
        assertTrue(access.preHandle(request, new MockHttpServletResponse(), this));
    }

    @Test
    void opsAndHrCanWorkOnAssignedDraftButCannotUseOpsReviewOnIt() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.OPERATIONS_MANAGER)).thenReturn(true);
        when(actor.hasRole(Role.HR_MANAGER)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_OPERATIONS_MANAGER"),new SimpleGrantedAuthority("ROLE_HR_MANAGER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertFalse(CruisePlanOperationsAccess.operationsOnly(auth));
        var request = request("/cruise/{cruiseId}/staff/candidates");
        request.setMethod("GET");
        when(jdbc.queryForObject(contains("status='SENT_TO_HR'"), eq(Boolean.class), eq(cruiseId))).thenReturn(true);
        assertTrue(access.preHandle(request, new MockHttpServletResponse(), this));
        var review = request("/cruise-plans/{cruiseId}/approve");
        review.setRequestURI("/cruise-plans/"+cruiseId+"/approve");
        review.setMethod("POST");
        assertThrows(AccessDeniedException.class, () -> access.preHandle(review, new MockHttpServletResponse(), this));
    }

    @Test
    void financeOfficerIsBlockedFromDirectCruiseAndChildRoutes() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.FINANCE_OFFICER)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_FINANCE_OFFICER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertTrue(CruisePlanOperationsAccess.financeOnly(auth));
        assertTrue(CruisePlanOperationsAccess.requiresRecordScope(auth));
        for (String pattern : List.of(
                "/cruises/{cruiseId}",
                "/cruises/{cruiseId}/schedule",
                "/cruises/{cruiseId}/packages",
                "/cruises/{cruiseId}/manifest",
                "/cruises/{cruiseId}/inventory-summary")) {
            var req = request(pattern);
            req.setMethod("GET");
            assertThrows(AccessDeniedException.class,
                    () -> access.preHandle(req, new MockHttpServletResponse(), this),
                    "FINANCE_OFFICER must be denied on " + pattern);
        }
    }

    @Test
    void onboardStaffOnlyReadsAssignedOperationalRoutes() {
        UUID userId = UUID.randomUUID();
        var actor = mock(CasmsPrincipal.class);
        when(actor.getUserId()).thenReturn(userId);
        when(actor.hasRole(Role.ONBOARD_STAFF)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_ONBOARD_STAFF")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertTrue(CruisePlanOperationsAccess.onboardOnly(auth));
        assertTrue(CruisePlanOperationsAccess.requiresRecordScope(auth));

        var detailReq = request("/cruises/{cruiseId}");
        detailReq.setMethod("GET");
        when(jdbc.queryForObject(contains("role_in_cruise='ONBOARD_STAFF'"), eq(Boolean.class), eq(cruiseId), eq(userId)))
                .thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> access.preHandle(detailReq, new MockHttpServletResponse(), this));

        when(jdbc.queryForObject(contains("role_in_cruise='ONBOARD_STAFF'"), eq(Boolean.class), eq(cruiseId), eq(userId)))
                .thenReturn(true);
        assertTrue(access.preHandle(detailReq, new MockHttpServletResponse(), this));

        var scheduleReq = request("/cruises/{cruiseId}/schedule");
        scheduleReq.setMethod("GET");
        assertTrue(access.preHandle(scheduleReq, new MockHttpServletResponse(), this));

        for (String restricted : List.of(
                "/cruises/{cruiseId}/packages",
                "/cruises/{cruiseId}/manifest",
                "/cruises/{cruiseId}/inventory-summary",
                "/cruise-plans/{cruiseId}")) {
            var req = request(restricted);
            req.setMethod("GET");
            assertThrows(AccessDeniedException.class,
                    () -> access.preHandle(req, new MockHttpServletResponse(), this),
                    "ONBOARD_STAFF must be denied on " + restricted);
        }
    }

    @Test
    void hrManagerCanLoadOptionsAndAssignShipManagerBeforeSentToHr() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.HR_MANAGER)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_HR_MANAGER")));
        SecurityContextHolder.getContext().setAuthentication(auth);

        when(jdbc.queryForObject(contains("status IN ('PENDING_ASM','PENDING_SHIP_REVIEW')"), eq(Boolean.class), eq(cruiseId)))
                .thenReturn(true);

        var optionsReq = request("/cruise/{cruiseId}/staff/options");
        optionsReq.setMethod("GET");
        optionsReq.setRequestURI("/cruise/" + cruiseId + "/staff/options");
        assertTrue(access.preHandle(optionsReq, new MockHttpServletResponse(), this));

        var assignReq = request("/cruise/{cruiseId}/staff");
        assignReq.setMethod("POST");
        assignReq.setRequestURI("/cruise/" + cruiseId + "/staff");
        assertTrue(access.preHandle(assignReq, new MockHttpServletResponse(), this));

        // After Ship Manager is assigned, HR_MANAGER readback of GET /staff still succeeds during PENDING_SHIP_REVIEW.
        when(jdbc.queryForObject(contains("status IN ('PENDING_ASM','PENDING_SHIP_REVIEW')"), eq(Boolean.class), eq(cruiseId)))
                .thenReturn(false);
        when(jdbc.queryForObject(contains("'PENDING_ASM','PENDING_SHIP_REVIEW','SHIP_REVIEWED'"), eq(Boolean.class), eq(cruiseId)))
                .thenReturn(true);
        var readBackReq = request("/cruise/{cruiseId}/staff");
        readBackReq.setMethod("GET");
        readBackReq.setRequestURI("/cruise/" + cruiseId + "/staff");
        assertTrue(access.preHandle(readBackReq, new MockHttpServletResponse(), this));
    }

    private void authenticate(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "test", null, List.of(new SimpleGrantedAuthority(role))));
    }
}
