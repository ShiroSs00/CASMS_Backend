package com.casms.staffing;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.casms.common.exception.BusinessException;
import com.casms.pos.PosAccessService;
import com.casms.pos.PosService;
import com.casms.ship.service.CruiseInsuranceService;
import com.casms.ship.service.CruiseStaffService;
import com.casms.ship.service.CruiseSupplierWorkforceService;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.DeckServiceAssignmentService;
import com.casms.ship.service.ItineraryProgramPolicy;
import com.casms.staffing.service.StaffingDemandCalculator;
import com.casms.staffing.service.StaffingDemandCalculator.DemandInterval;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

class BeWfFinalIntegrityTest {

    @Test
    void assignedCruiseManagersRequiresActiveEmployeeAndExcludesAdmin() {
        String sql = AssignedCruiseManagers.exists("?", "u.user_id", "OPERATIONS_MANAGER");
        assertTrue(sql.contains("\"Employee\""), "AssignedCruiseManagers must verify Employee profile");
        assertTrue(sql.contains("active_employee.status='ACTIVE'"), "AssignedCruiseManagers must require ACTIVE Employee");
        assertTrue(sql.contains("adm.role='ADMIN'"), "AssignedCruiseManagers must exclude ADMIN accounts");
    }

    @Test
    void operationalWindowDemandSupportsSequentialReuseAndExcludesSupplierZeroDemand() {
        StaffingDemandCalculator calc = new StaffingDemandCalculator();
        // Business scenario from BE-WF-03C:
        // 08:00-09:00 Internal (2), 09:00-10:00 Internal (1), 10:00-12:00 Supplier (0),
        // 10:00-11:00 Internal (2), 11:00-11:30 Internal (1), 12:30-13:00 Internal Coordinator (2),
        // 13:00-16:00 Supplier Tour (0)
        var intervals = List.of(
                new DemandInterval(Instant.parse("2027-06-01T08:00:00Z"), Instant.parse("2027-06-01T09:00:00Z"), 2),
                new DemandInterval(Instant.parse("2027-06-01T09:00:00Z"), Instant.parse("2027-06-01T10:00:00Z"), 1),
                new DemandInterval(Instant.parse("2027-06-01T10:00:00Z"), Instant.parse("2027-06-01T12:00:00Z"), 0),
                new DemandInterval(Instant.parse("2027-06-01T10:00:00Z"), Instant.parse("2027-06-01T11:00:00Z"), 2),
                new DemandInterval(Instant.parse("2027-06-01T11:00:00Z"), Instant.parse("2027-06-01T11:30:00Z"), 1),
                new DemandInterval(Instant.parse("2027-06-01T12:30:00Z"), Instant.parse("2027-06-01T13:00:00Z"), 2),
                new DemandInterval(Instant.parse("2027-06-01T13:00:00Z"), Instant.parse("2027-06-01T16:00:00Z"), 0)
        );
        var result = calc.calculate(intervals);
        assertEquals(2, result.peakStaff(), "Two eligible internal staff can cover all non-overlapping internal duties");
        assertEquals(5, result.segments().size());
    }

    @Test
    void operationalWindowDemandSupplierOnlyProducesZeroDemand() {
        StaffingDemandCalculator calc = new StaffingDemandCalculator();
        var result = calc.calculate(List.of(
                new DemandInterval(Instant.parse("2027-06-01T10:00:00Z"), Instant.parse("2027-06-01T12:00:00Z"), 0),
                new DemandInterval(Instant.parse("2027-06-01T13:00:00Z"), Instant.parse("2027-06-01T16:00:00Z"), 0)
        ));
        assertEquals(0, result.peakStaff());
        assertTrue(result.segments().isEmpty());
    }

    @Test
    void operationalWindowDemandHandlesCrossDayAndRejectsInvalidRange() {
        StaffingDemandCalculator calc = new StaffingDemandCalculator();
        var crossDay = calc.calculate(List.of(
                new DemandInterval(Instant.parse("2027-06-01T22:00:00Z"), Instant.parse("2027-06-02T02:00:00Z"), 2),
                new DemandInterval(Instant.parse("2027-06-01T23:00:00Z"), Instant.parse("2027-06-02T01:00:00Z"), 1)
        ));
        assertEquals(3, crossDay.peakStaff());
        assertEquals(Instant.parse("2027-06-01T23:00:00Z"), crossDay.peakStartsAt());
        assertEquals(Instant.parse("2027-06-02T01:00:00Z"), crossDay.peakEndsAt());

        assertThrows(IllegalArgumentException.class, () -> calc.calculate(List.of(
                new DemandInterval(Instant.parse("2027-06-01T10:00:00Z"), Instant.parse("2027-06-01T10:00:00Z"), 1)
        )));
    }

    @Test
    @SuppressWarnings("unchecked")
    void opsApprovalRejectsWhenSupplierWorkforceOrProgramSupplyNotReady() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CruiseWorkHandoffService handoffs = mock(CruiseWorkHandoffService.class);
        PosAccessService posAccess = mock(PosAccessService.class);
        PosService pos = mock(PosService.class);
        DeckServiceAssignmentService decks = mock(DeckServiceAssignmentService.class);
        CruiseStaffService cruiseStaff = mock(CruiseStaffService.class);
        CruiseInsuranceService insurance = mock(CruiseInsuranceService.class);
        CruiseSupplierWorkforceService workforce = mock(CruiseSupplierWorkforceService.class);
        ItineraryProgramPolicy programPolicy = mock(ItineraryProgramPolicy.class);

        StaffingWorkflowService service = new StaffingWorkflowService(jdbc, handoffs, posAccess, pos, decks, cruiseStaff);
        ReflectionTestUtils.setField(service, "insurance", insurance);
        ReflectionTestUtils.setField(service, "workforceService", workforce);
        ReflectionTestUtils.setField(service, "programPolicy", programPolicy);

        UUID cruiseId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID opsUserId = UUID.randomUUID();

        when(jdbc.queryForList(contains("SELECT request_id FROM \"StaffingRequest\""), eq(UUID.class), eq(cruiseId)))
                .thenReturn(List.of(requestId));
        ResultSet reqRow = mock(ResultSet.class);
        when(reqRow.getString(1)).thenReturn("PLANNER_CONFIRMED");
        when(reqRow.getLong(2)).thenReturn(5L);
        when(reqRow.getObject(3, UUID.class)).thenReturn(UUID.randomUUID());
        when(reqRow.getObject(5, UUID.class)).thenReturn(UUID.randomUUID());
        when(reqRow.getObject(6, UUID.class)).thenReturn(UUID.randomUUID());
        when(reqRow.getString(9)).thenReturn("fp-valid");
        when(reqRow.getObject(11, UUID.class)).thenReturn(UUID.randomUUID());
        when(reqRow.getString(12)).thenReturn("V3");
        when(jdbc.query(contains("FOR UPDATE"), any(RowMapper.class), eq(requestId)))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(reqRow, 0)));
        when(jdbc.queryForObject(contains("workflow_version='V3'"), eq(Boolean.class), eq(cruiseId))).thenReturn(true);
        when(jdbc.queryForObject(contains("role_in_cruise='OPERATIONS_MANAGER'"), eq(Boolean.class), eq(cruiseId), eq(opsUserId))).thenReturn(true);
        when(jdbc.queryForObject(contains("role_in_cruise='SHIP_MANAGER'"), eq(Boolean.class), eq(requestId))).thenReturn(true);
        when(jdbc.queryForList(contains("SELECT md5(jsonb_build_array"), eq(String.class), eq(requestId)))
                .thenReturn(List.of("fp-valid"));

        // Case 1: Supplier workforce / Captain / Manager not ready -> reject atomically before UPDATE
        when(workforce.readinessBlockers(cruiseId)).thenReturn(List.of("V3_CAPTAIN_REQUIRED"));
        var wfErr = assertThrows(BusinessException.class,
                () -> service.approveForPlanReview(cruiseId, opsUserId, "Approve"));
        assertEquals("CRUISE_WORKFORCE_INCOMPLETE", wfErr.getCode());
        verify(jdbc, never()).update(contains("SET status='OPS_APPROVED'"), any(), any());

        // Case 2: Supplier workforce ready, but internal guidance / program supply invalid -> reject atomically
        when(workforce.readinessBlockers(cruiseId)).thenReturn(List.of());
        when(programPolicy.v3CommercialSupplyIssues(cruiseId)).thenReturn(List.of(
                new ItineraryProgramPolicy.Issue("V3_INTERNAL_GUIDANCE_INVALID", "ACTIVITY", UUID.randomUUID(), "Invalid staff")));
        var supplyErr = assertThrows(BusinessException.class,
                () -> service.approveForPlanReview(cruiseId, opsUserId, "Approve"));
        assertEquals("V3_PROGRAM_SUPPLY_INCOMPLETE", supplyErr.getCode());
        verify(jdbc, never()).update(contains("SET status='OPS_APPROVED'"), any(), any());

        // Case 3: Fail-closed when required readiness validators are unavailable
        ReflectionTestUtils.setField(service, "programPolicy", null);
        assertThrows(IllegalStateException.class,
                () -> service.approveForPlanReview(cruiseId, opsUserId, "Approve"));
        verify(jdbc, never()).update(contains("SET status='OPS_APPROVED'"), any(), any());
    }
}
