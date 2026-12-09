package com.casms.staffing;

import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.pos.PosAccessService;
import com.casms.pos.PosService;
import com.casms.ship.service.CruiseStaffService;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.DeckServiceAssignmentService;
import com.casms.security.principal.CasmsPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class StaffingWorkflowServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PosAccessService posAccess = mock(PosAccessService.class);
    private final PosService pos = mock(PosService.class);
    private final CruiseWorkHandoffService handoffs = mock(CruiseWorkHandoffService.class);
    private final DeckServiceAssignmentService decks = mock(DeckServiceAssignmentService.class);
    private final CruiseStaffService cruiseStaff = mock(CruiseStaffService.class);
    private final StaffingWorkflowService subject =
            new StaffingWorkflowService(jdbc, handoffs, posAccess, pos, decks, cruiseStaff);

    @Test
    void rejectNonPlannerWithoutTouchingDatabase() {
        CasmsPrincipal hr = mock(CasmsPrincipal.class);
        when(hr.isEnabled()).thenReturn(true);
        when(hr.hasRole(Role.CRUISE_MANAGER)).thenReturn(false);
        assertThrows(BusinessException.class, () -> subject.submit(UUID.randomUUID(),
                new StaffingWorkflowService.CreateRequest(1L, List.of()), hr));
        verifyNoInteractions(jdbc);
    }

    @Test
    void rejectMissingScheduleRevisionWithoutTouchingDatabase() {
        CasmsPrincipal planner = mock(CasmsPrincipal.class);
        when(planner.isEnabled()).thenReturn(true);
        when(planner.hasRole(Role.CRUISE_MANAGER)).thenReturn(true);
        when(planner.isAccountNonLocked()).thenReturn(true);
        when(planner.hasAuthority("CRUISE_PREPARATION_SUBMIT")).thenReturn(true);
        var error = assertThrows(BusinessException.class, () -> subject.submit(UUID.randomUUID(),
                new StaffingWorkflowService.CreateRequest(null, List.of()), planner));
        assertEquals("STAFFING_SCHEDULE_REVISION_REQUIRED", error.getCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    void rejectUnrecognizedAndRetiredV2ActionsWithoutTouchingDatabase() {
        CasmsPrincipal actor = mock(CasmsPrincipal.class);
        for (String action : List.of("DELETE_ALL", "OPS_APPROVED", "HR_SUBMITTED", "HR_APPROVED", "HR_RETURN_SHIP")) {
            var error = assertThrows(BusinessException.class, () -> subject.transition(UUID.randomUUID(),
                    action, new StaffingWorkflowService.ReviewRequest(0L, ""), actor));
            assertEquals("STAFFING_INVALID_ACTION", error.getCode(), "Action should be rejected: " + action);
        }
        verifyNoInteractions(jdbc);
    }

    @Test
    void lockedShipManagerCannotTransition() {
        CasmsPrincipal actor = mock(CasmsPrincipal.class);
        when(actor.isEnabled()).thenReturn(true);
        when(actor.isAccountNonLocked()).thenReturn(false);
        when(actor.hasRole(Role.SHIP_MANAGER)).thenReturn(true);

        var error = assertThrows(BusinessException.class, () -> subject.transition(UUID.randomUUID(),
                "SHIP_CHECKED", new StaffingWorkflowService.ReviewRequest(3L, ""), actor));

        assertEquals("STAFFING_ROLE_REQUIRED", error.getCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    void unifiedPlanCannotBeSubmittedWithoutAStaffingRequest() {
        UUID cruise = UUID.randomUUID();
        UUID coordinator = UUID.randomUUID();
        var error = assertThrows(BusinessException.class,
                () -> subject.confirmForPlanSubmission(cruise, coordinator, true));
        assertEquals("STAFFING_ASSIGNMENT_REQUIRED", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void v2CreationSubmitIsRetiredWithHttp410() throws Exception {
        UUID cruise = UUID.randomUUID();
        UUID plannerId = UUID.randomUUID();
        CasmsPrincipal planner = mock(CasmsPrincipal.class);
        when(planner.getUserId()).thenReturn(plannerId);
        when(planner.isEnabled()).thenReturn(true);
        when(planner.isAccountNonLocked()).thenReturn(true);
        when(planner.hasRole(Role.CRUISE_MANAGER)).thenReturn(true);
        when(planner.hasAuthority("CRUISE_PREPARATION_SUBMIT")).thenReturn(true);
        ResultSet cruiseRow = mock(ResultSet.class);
        when(cruiseRow.getString(1)).thenReturn("DRAFT");
        when(cruiseRow.getLong(2)).thenReturn(2L);
        when(cruiseRow.getObject(3, UUID.class)).thenReturn(plannerId);
        when(cruiseRow.getBoolean(4)).thenReturn(true);
        when(jdbc.query(contains("FROM \"Cruise\""), any(RowMapper.class), eq(cruise)))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(cruiseRow, 0)));

        var error = assertThrows(BusinessException.class, () -> subject.submit(cruise,
                new StaffingWorkflowService.CreateRequest(2L, List.of(), "V2", null), planner));

        assertEquals("STAFFING_V2_CREATION_RETIRED", error.getCode());
        assertEquals(HttpStatus.GONE, error.getStatus());
    }

    @Test
    void legacyWorkflowVersionRejectedOnV3Transition() throws Exception {
        var review = newReview("PENDING_SHIP_REVIEW", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ", true, "LEGACY");

        var error = assertThrows(BusinessException.class, () -> subject.transition(review.request(),
                "SHIP_CHECKED", new StaffingWorkflowService.ReviewRequest(4L, null), review.actor()));

        assertEquals("STAFFING_WORKFLOW_VERSION_UNSUPPORTED", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void staleRequestRevisionPreventsV3Review() throws Exception {
        var review = newReview("PENDING_SHIP_REVIEW", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ", true, "V3");

        var error = assertThrows(BusinessException.class, () -> subject.transition(review.request(),
                "SHIP_CHECKED", new StaffingWorkflowService.ReviewRequest(3L, ""), review.actor()));

        assertEquals("STAFFING_REVISION_CONFLICT", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void shipCannotCheckWhileAsmIsPending() throws Exception {
        var review = newReview("PENDING_ASM", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ", true, "V3");

        var error = assertThrows(BusinessException.class, () -> subject.transition(review.request(),
                "SHIP_CHECKED", new StaffingWorkflowService.ReviewRequest(4L, null), review.actor()));

        assertEquals("STAFFING_INVALID_TRANSITION", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void unassignedShipManagerBlockedByScopeGuard() throws Exception {
        var review = newReview("PENDING_SHIP_REVIEW", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ", true, "V3");
        UUID shipActorId = review.actor().getUserId();
        when(jdbc.queryForObject(contains("role_in_cruise='SHIP_MANAGER'"), eq(Boolean.class),
                eq(review.cruise()), eq(shipActorId))).thenReturn(false);

        var error = assertThrows(BusinessException.class, () -> subject.transition(review.request(),
                "SHIP_CHECKED", new StaffingWorkflowService.ReviewRequest(4L, null), review.actor()));

        assertEquals("STAFFING_SHIP_SCOPE_FORBIDDEN", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void crmReturnShipRequiresReason() throws Exception {
        var review = newReview("SHIP_REVIEWED", Role.CRUISE_MANAGER, "CRUISE_PREPARATION_SUBMIT", true, "V3");

        var error = assertThrows(BusinessException.class, () -> subject.transition(review.request(),
                "CRM_RETURN_SHIP", new StaffingWorkflowService.ReviewRequest(4L, "   "), review.actor()));

        assertEquals("STAFFING_RETURN_REASON_REQUIRED", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void crmReturnShipReopensPendingShipReview() throws Exception {
        var review = newReview("SHIP_REVIEWED", Role.CRUISE_MANAGER, "CRUISE_PREPARATION_SUBMIT", true, "V3");
        stubSnapshot(review, "PENDING_SHIP_REVIEW");

        var result = subject.transition(review.request(),
                "CRM_RETURN_SHIP", new StaffingWorkflowService.ReviewRequest(4L, "Bổ sung vị trí POS tầng 5"), review.actor());

        assertEquals("PENDING_SHIP_REVIEW", result.status());
        verify(jdbc).update(contains("SET status='PENDING_SHIP_REVIEW'"), eq(review.request()));
    }

    @Test
    void shipReturnAsmRequiresReason() throws Exception {
        var review = newReview("PENDING_SHIP_REVIEW", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ", true, "V3");

        var error = assertThrows(BusinessException.class, () -> subject.transition(review.request(),
                "SHIP_RETURN_ASM", new StaffingWorkflowService.ReviewRequest(4L, ""), review.actor()));

        assertEquals("STAFFING_RETURN_REASON_REQUIRED", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void shipReturnFinanceRequiresReason() throws Exception {
        var review = newReview("PENDING_SHIP_REVIEW", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ", true, "V3");

        var error = assertThrows(BusinessException.class, () -> subject.transition(review.request(),
                "SHIP_RETURN_FINANCE", new StaffingWorkflowService.ReviewRequest(4L, ""), review.actor()));

        assertEquals("STAFFING_RETURN_REASON_REQUIRED", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    private record ReviewFixture(UUID request, UUID cruise, UUID coordinator, CasmsPrincipal actor) {}

    @SuppressWarnings("unchecked")
    private ReviewFixture newReview(String status, Role role, String authority, boolean asmProgram, String workflowVersion) throws Exception {
        UUID request = UUID.randomUUID();
        UUID cruise = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID coordinator = role == Role.CRUISE_MANAGER ? actorId : UUID.randomUUID();
        CasmsPrincipal actor = mock(CasmsPrincipal.class);
        when(actor.getUserId()).thenReturn(actorId);
        when(actor.isEnabled()).thenReturn(true);
        when(actor.isAccountNonLocked()).thenReturn(true);
        when(actor.hasRole(role)).thenReturn(true);
        when(actor.hasAuthority(authority)).thenReturn(true);
        when(jdbc.queryForList(contains("SELECT cruise_id"), eq(UUID.class), eq(request)))
                .thenReturn(List.of(cruise));
        ResultSet cruiseRow = mock(ResultSet.class);
        when(cruiseRow.getString(1)).thenReturn("DRAFT");
        when(cruiseRow.getObject(3, UUID.class)).thenReturn(coordinator);
        when(jdbc.query(contains("FROM \"Cruise\""), any(RowMapper.class), eq(cruise)))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(cruiseRow, 0)));
        ResultSet requestRow = mock(ResultSet.class);
        when(requestRow.getString(1)).thenReturn(status);
        when(requestRow.getLong(2)).thenReturn(4L);
        when(requestRow.getBoolean(7)).thenReturn(true);
        when(requestRow.getString(9)).thenReturn("checked");
        when(requestRow.getBoolean(10)).thenReturn(asmProgram);
        when(requestRow.getString(12)).thenReturn(workflowVersion);
        when(jdbc.query(contains("FOR UPDATE"), any(RowMapper.class), eq(request)))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(requestRow, 0)));
        if (role == Role.SHIP_MANAGER) {
            when(jdbc.queryForObject(contains("role_in_cruise='SHIP_MANAGER'"), eq(Boolean.class),
                    eq(cruise), eq(actorId))).thenReturn(true);
        }
        return new ReviewFixture(request, cruise, coordinator, actor);
    }

    @SuppressWarnings("unchecked")
    private void stubSnapshot(ReviewFixture review, String status) throws Exception {
        ResultSet request = mock(ResultSet.class);
        when(request.getObject("request_id", UUID.class)).thenReturn(review.request());
        when(request.getObject("cruise_id", UUID.class)).thenReturn(review.cruise());
        when(request.getString("status")).thenReturn(status);
        when(request.getLong("revision")).thenReturn(5L);
        when(jdbc.query(contains("SELECT request_id,cruise_id"), any(RowMapper.class), eq(review.request())))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(request, 0)));
        ResultSet cruise = mock(ResultSet.class);
        when(jdbc.queryForObject(contains("SELECT cruise_name"), any(RowMapper.class), eq(review.cruise())))
                .thenAnswer(call -> call.<RowMapper<?>>getArgument(1).mapRow(cruise, 0));
    }
}
