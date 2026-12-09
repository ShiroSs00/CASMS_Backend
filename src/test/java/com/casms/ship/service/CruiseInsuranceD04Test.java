package com.casms.ship.service;

import com.casms.activity.service.InsuranceReferencePlanService;
import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.controller.CruiseInsuranceController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CruiseInsuranceD04Test {

    private JdbcTemplate jdbc;
    private CruiseWorkHandoffService handoffs;
    private InsuranceReferencePlanService insurancePlans;
    private CruiseInsuranceService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        handoffs = mock(CruiseWorkHandoffService.class);
        insurancePlans = mock(InsuranceReferencePlanService.class);
        service = new CruiseInsuranceService(jdbc, handoffs, insurancePlans);
    }

    @Test
    @DisplayName("D04: WorkflowEligibility enforces V3 PENDING_FINANCE, blocks empty/RETURNED/other V3, preserves active legacy")
    void workflowEligibilityMatrix() {
        // 1. Active V3 PENDING_FINANCE -> ready
        assertTrue(new CruiseInsuranceService.WorkflowEligibility(true, false, true, false).readyForBaseline());
        // 2. Active V3 PENDING_FINANCE + conflicting active V3 -> blocked
        assertFalse(new CruiseInsuranceService.WorkflowEligibility(true, true, true, false).readyForBaseline());
        // 3. Active V3 in PENDING_SHIP_REVIEW / PENDING_ASM / OPS_APPROVED -> blocked
        assertFalse(new CruiseInsuranceService.WorkflowEligibility(false, true, true, false).readyForBaseline());
        // 4. Only RETURNED / CANCELLED V3 request -> blocked (no bypass by absence of active invalid request!)
        assertFalse(new CruiseInsuranceService.WorkflowEligibility(false, false, true, false).readyForBaseline());
        // 5. No StaffingRequest at all -> blocked (must not allow Finance confirm outside workflow)
        assertFalse(new CruiseInsuranceService.WorkflowEligibility(false, false, false, false).readyForBaseline());
        // 6. Active legacy non-V3 StaffingRequest (no V3 present) -> ready (legacy compatibility)
        assertTrue(new CruiseInsuranceService.WorkflowEligibility(false, false, false, true).readyForBaseline());
    }

    @Test
    @DisplayName("D04: evaluateCapabilities aligns with mutation guards for Finance, CRM/OPS, pre-ASM, post-handoff & invalid window")
    void evaluateCapabilitiesMatrix() {
        OffsetDateTime dep = OffsetDateTime.of(2026, 12, 20, 8, 0, 0, 0, ZoneOffset.ofHours(7));
        OffsetDateTime ret = OffsetDateTime.of(2026, 12, 23, 17, 0, 0, 0, ZoneOffset.ofHours(7));
        var v3PendingFin = new CruiseInsuranceService.WorkflowEligibility(true, false, true, false);
        var v3ShipReview = new CruiseInsuranceService.WorkflowEligibility(false, true, true, false);
        var noWorkflow = new CruiseInsuranceService.WorkflowEligibility(false, false, false, false);

        // Assigned Finance + ASM completed + DRAFT + V3 PENDING_FINANCE + valid window + no baseline yet
        var readyForBaseline = service.evaluateCapabilities(true, true, true, v3PendingFin, dep, ret, false);
        assertTrue(readyForBaseline.canConfirmBaseline());
        assertTrue(readyForBaseline.baselineBlockers().isEmpty());
        assertFalse(readyForBaseline.canCreateOptionalAddon());
        assertEquals(List.of("INSURANCE_BASELINE_REQUIRED"), readyForBaseline.optionalAddonBlockers());

        // After baseline confirm -> V3 PENDING_SHIP_REVIEW + baselineCurrent=true -> canConfirmBaseline=false, canCreateOptionalAddon=true
        var postHandoff = service.evaluateCapabilities(true, true, true, v3ShipReview, dep, ret, true);
        assertFalse(postHandoff.canConfirmBaseline());
        assertEquals(List.of("INSURANCE_PROGRAM_NOT_READY"), postHandoff.baselineBlockers());
        assertTrue(postHandoff.canCreateOptionalAddon());
        assertTrue(postHandoff.optionalAddonBlockers().isEmpty());

        // No workflow yet even with ASM completed -> blocked
        var missingWf = service.evaluateCapabilities(true, true, true, noWorkflow, dep, ret, false);
        assertFalse(missingWf.canConfirmBaseline());
        assertTrue(missingWf.baselineBlockers().contains("INSURANCE_PROGRAM_NOT_READY"));

        // CRM/OPS read-only view -> INSURANCE_FINANCE_SCOPE_FORBIDDEN on both
        var crmRead = service.evaluateCapabilities(false, true, true, v3PendingFin, dep, ret, true);
        assertFalse(crmRead.canConfirmBaseline());
        assertTrue(crmRead.baselineBlockers().contains("INSURANCE_FINANCE_SCOPE_FORBIDDEN"));
        assertFalse(crmRead.canCreateOptionalAddon());
        assertTrue(crmRead.optionalAddonBlockers().contains("INSURANCE_FINANCE_SCOPE_FORBIDDEN"));

        // Missing departure/return -> INSURANCE_COVERAGE_INVALID
        var invalidWindow = service.evaluateCapabilities(true, true, true, v3PendingFin, null, null, true);
        assertFalse(invalidWindow.canConfirmBaseline());
        assertTrue(invalidWindow.baselineBlockers().contains("INSURANCE_COVERAGE_INVALID"));
        assertFalse(invalidWindow.canCreateOptionalAddon());
        assertTrue(invalidWindow.optionalAddonBlockers().contains("INSURANCE_COVERAGE_INVALID"));
    }

    @Test
    @DisplayName("D04: withOptionalCapabilities computes canUpdate, canRetire and blockers accurately")
    void optionalAddonCapabilitiesMatrix() {
        UUID selId = UUID.randomUUID();
        UUID cruiseId = UUID.randomUUID();
        UUID supId = UUID.randomUUID();
        OffsetDateTime vf = OffsetDateTime.of(2026, 12, 19, 0, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime vt = OffsetDateTime.of(2026, 12, 24, 0, 0, 0, 0, ZoneOffset.UTC);

        var activeRaw = new CruiseInsuranceService.OptionalAddonView(
                selId, cruiseId, supId, "OPT-1", BigDecimal.valueOf(25000), BigDecimal.valueOf(150000000),
                vf, vt, "POL-1", "Terms", "Excl", "CONFIRMED", 2);

        // Assigned Finance + CONFIRMED + current baseline + valid window
        var editable = service.withOptionalCapabilities(activeRaw, true, true, true);
        assertTrue(editable.canUpdate());
        assertTrue(editable.canRetire());
        assertTrue(editable.blockers().isEmpty());

        // Assigned Finance + CONFIRMED + stale baseline -> cannot update, CAN still retire
        var staleBase = service.withOptionalCapabilities(activeRaw, true, false, true);
        assertFalse(staleBase.canUpdate());
        assertTrue(staleBase.canRetire());
        assertTrue(staleBase.blockers().contains("INSURANCE_BASELINE_REQUIRED"));

        // SUPERSEDED selection -> cannot update, cannot retire
        var retiredRaw = new CruiseInsuranceService.OptionalAddonView(
                selId, cruiseId, supId, "OPT-1", BigDecimal.valueOf(25000), BigDecimal.valueOf(150000000),
                vf, vt, "POL-1", "Terms", "Excl", "SUPERSEDED", 2);
        var retired = service.withOptionalCapabilities(retiredRaw, true, true, true);
        assertFalse(retired.canUpdate());
        assertFalse(retired.canRetire());
        assertTrue(retired.blockers().contains("OPTIONAL_INSURANCE_NOT_ACTIVE"));

        // Non-Finance reader (CRM/OPS) -> cannot update, cannot retire
        var nonFin = service.withOptionalCapabilities(activeRaw, false, true, true);
        assertFalse(nonFin.canUpdate());
        assertFalse(nonFin.canRetire());
        assertTrue(nonFin.blockers().contains("INSURANCE_FINANCE_SCOPE_FORBIDDEN"));
    }

    @Test
    @DisplayName("D04: financeInbox rejects non-FINANCE_OFFICER with 403 INSURANCE_FINANCE_SCOPE_FORBIDDEN and controller enforces @PreAuthorize")
    void financeInboxRoleGuard() throws Exception {
        CasmsPrincipal crmActor = mock(CasmsPrincipal.class);
        when(crmActor.hasRole(Role.FINANCE_OFFICER)).thenReturn(false);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.financeInbox(crmActor));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("INSURANCE_FINANCE_SCOPE_FORBIDDEN", ex.getCode());

        Method m = CruiseInsuranceController.class.getMethod("financeInbox", CasmsPrincipal.class);
        PreAuthorize pa = m.getAnnotation(PreAuthorize.class);
        assertNotNull(pa);
        assertEquals("hasRole('FINANCE_OFFICER')", pa.value());
    }

    @Test
    @DisplayName("D04: confirm() rejects when no V3 PENDING_FINANCE StaffingRequest exists (409 INSURANCE_PROGRAM_NOT_READY)")
    void confirmRejectsWithoutV3PendingFinance() {
        UUID cruiseId = UUID.randomUUID();
        UUID finId = UUID.randomUUID();
        CasmsPrincipal finActor = mock(CasmsPrincipal.class);
        when(finActor.getUserId()).thenReturn(finId);
        when(finActor.hasRole(Role.FINANCE_OFFICER)).thenReturn(true);

        OffsetDateTime dep = OffsetDateTime.of(2026, 12, 20, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime ret = OffsetDateTime.of(2026, 12, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        String fp = CruiseMainflowService.hash("dummy-evidence");

        // 1. Cruise window query
        when(jdbc.query(contains("SELECT departure_datetime,return_datetime"), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of(new Object[]{dep, ret}))
                .thenAnswer(inv -> {
                    // unreachable
                    return List.of();
                });
        // Simpler: verify via real service with stubbed jdbc for lockCruiseWindow -> requireAssigned -> handoffs -> fingerprint -> view -> workflowEligibility
        JdbcTemplate jdbc2 = mock(JdbcTemplate.class);
        CruiseInsuranceService svc2 = new CruiseInsuranceService(jdbc2, handoffs, insurancePlans);
        when(handoffs.asmHandoffCompleted(cruiseId)).thenReturn(true);
        when(handoffs.canChange(cruiseId)).thenReturn(true);

        // Return Window via reflection-safe Answer using RowMapper on ResultSet mock
        when(jdbc2.query(contains("SELECT departure_datetime,return_datetime"), any(RowMapper.class), eq(cruiseId)))
                .thenAnswer(inv -> {
                    RowMapper<?> rm = inv.getArgument(1);
                    var rs = mock(java.sql.ResultSet.class);
                    when(rs.getObject(1, OffsetDateTime.class)).thenReturn(dep);
                    when(rs.getObject(2, OffsetDateTime.class)).thenReturn(ret);
                    return List.of(rm.mapRow(rs, 0));
                });
        when(jdbc2.queryForObject(contains("AssignedCruiseManagers"), eq(Boolean.class), any(), any())).thenReturn(true);
        when(jdbc2.queryForObject(contains("CruiseStaff"), eq(Boolean.class), eq(cruiseId), eq(finId))).thenReturn(true);
        when(jdbc2.queryForObject(contains("jsonb_build_array"), eq(String.class), eq(cruiseId))).thenReturn("dummy-evidence");
        when(jdbc2.query(contains("LEFT JOIN LATERAL"), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of(new CruiseInsuranceService.CruiseContext(
                        cruiseId, "CR-1", "Cruise 1", "DOMESTIC", "DRAFT", dep, ret, null, null, null, null, "COMPLETED")));
        when(jdbc2.query(contains("CruiseInsuranceSelection"), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of());
        when(jdbc2.queryForObject(contains("has_v3_pending_finance"), any(RowMapper.class),
                eq(cruiseId), eq(cruiseId), eq(cruiseId), eq(cruiseId)))
                .thenReturn(new CruiseInsuranceService.WorkflowEligibility(false, false, false, false));

        var input = new CruiseInsuranceService.Confirmation(
                fp, 0, UUID.randomUUID(), "PLAN-1", 1,
                CruiseInsuranceService.Risk.LOW, "Note",
                null, null, dep.minusDays(1), ret.plusDays(1), "POL-1", null, null);

        BusinessException ex = assertThrows(BusinessException.class, () -> svc2.confirm(cruiseId, input, finActor));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals("INSURANCE_PROGRAM_NOT_READY", ex.getCode());
    }
}
