package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.servicepackage.service.ShipServiceAvailability;
import com.casms.ship.service.CruiseStaffWorkService.ActivityKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class CruiseStaffWorkServiceTest {
    @Mock private JdbcTemplate jdbc;
    @Mock private ShipServiceAvailability shipServices;
    @InjectMocks private CruiseStaffWorkService work;

    private final UUID cruise = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final UUID staff = UUID.randomUUID();
    private final UUID occurrence = UUID.randomUUID();
    private final UUID definition = UUID.randomUUID();
    private final UUID actor = UUID.randomUUID();

    @BeforeEach
    void activeEmployeeOnCruise() {
        lenient().when(jdbc.queryForObject(contains("workflow_version='V3'"), eq(Boolean.class), eq(cruise)))
                .thenReturn(false);
        lenient().when(jdbc.queryForList(contains("FROM \"Cruise\""), eq(String.class), eq(cruise)))
                .thenReturn(List.of("PUBLISHED"));
        lenient().when(jdbc.queryForList(contains("FROM \"User\""), eq(String.class), eq(user)))
                .thenReturn(List.of("ACTIVE"));
        lenient().when(jdbc.queryForObject(contains("FROM \"UserRole\""), eq(Boolean.class), eq(user)))
                .thenReturn(true);
        lenient().when(jdbc.queryForObject(contains("FROM \"Employee\""), eq(Boolean.class), eq(user)))
                .thenReturn(true);
        lenient().when(jdbc.queryForObject(contains("csa.source_type = 'OUTSOURCED'"), eq(Boolean.class), any(), any(), any()))
                .thenReturn(false);
        lenient().when(jdbc.queryForList(contains("FROM \"CruiseStaff\""), eq(UUID.class), eq(cruise), eq(user)))
                .thenReturn(List.of(staff));
    }

    @Test
    void v3OperationalWindowUsesActualOverlapInsteadOfVoyageServiceExclusivity() {
        UUID window = UUID.randomUUID();
        when(jdbc.queryForObject(contains("workflow_version='V3'"), eq(Boolean.class), eq(cruise))).thenReturn(true);
        when(jdbc.queryForObject(contains("r.status='SHIP_REVIEWED'"), eq(Boolean.class), eq(cruise))).thenReturn(true);
        when(jdbc.queryForObject(contains("FROM \"CruiseInternalStaffWorkWindow\""), eq(Boolean.class), eq(cruise), eq("SERVICE"), eq(occurrence), eq(window), eq(window))).thenReturn(true);
        when(jdbc.queryForList(contains("FROM \"CruiseServiceOperationalWindow\""), eq(UUID.class), eq(window), eq(cruise))).thenReturn(List.of(occurrence));

        work.assignOperationalWindow(cruise, user, window, actor);

        verify(jdbc).update(contains("(cruise_staff_id, service_id, operational_window_id, assigned_by)"), eq(staff), eq(occurrence), eq(window), eq(actor));
        verify(jdbc, never()).queryForObject(contains("service_id<>?"), eq(Boolean.class), eq(staff), eq(occurrence));
        verify(jdbc).queryForObject(contains("target.starts_at < existing.ends_at"), eq(Boolean.class), eq(user), eq(window), eq(cruise));
    }

    @Test
    void v3CannotAssignAWindowOutsideCanonicalInternalDemand() {
        UUID window = UUID.randomUUID();
        when(jdbc.queryForObject(contains("workflow_version='V3'"), eq(Boolean.class), eq(cruise))).thenReturn(true);
        when(jdbc.queryForObject(contains("r.status='SHIP_REVIEWED'"), eq(Boolean.class), eq(cruise))).thenReturn(true);
        when(jdbc.queryForList(contains("FROM \"CruiseServiceOperationalWindow\""), eq(UUID.class), eq(window), eq(cruise))).thenReturn(List.of(occurrence));

        var error = assertThrows(BusinessException.class, () -> work.assignOperationalWindow(cruise,user,window,actor));
        assertEquals("STAFF_INTERNAL_TASK_REQUIRED", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void assignsServiceWhenEmployeeHasNoDifferentVoyageService() {
        work.assignService(cruise, user, occurrence, actor);

        var order = inOrder(shipServices, jdbc);
        order.verify(shipServices).requireServiceForRequest(cruise, occurrence);
        order.verify(jdbc).queryForObject(contains("target.starts_at < existing.ends_at"),
                eq(Boolean.class), eq(user), eq(cruise), eq("SERVICE"), eq(occurrence), eq(false));
        order.verify(jdbc).update(contains("(cruise_staff_id, service_id, assigned_by)"),
                eq(staff), eq(occurrence), eq(actor));
    }

    @Test
    void differentServiceIsRejectedBeforeLookingForTimeOverlap() {
        when(jdbc.queryForObject(contains("service_id = ?"), eq(Boolean.class), eq(staff), eq(occurrence)))
                .thenReturn(false);
        when(jdbc.queryForObject(contains("service_id<>?"), eq(Boolean.class), eq(staff), eq(occurrence)))
                .thenReturn(true);

        var error = assertThrows(BusinessException.class, () -> work.assignService(cruise, user, occurrence, actor));

        assertEquals("STAFF_VOYAGE_SERVICE_CONFLICT", error.getCode());
        verify(jdbc, never()).update(contains("INSERT"), eq(staff), eq(occurrence), eq(actor));
    }

    @Test
    void shoreShiftCannotUseOccurrenceOutsideCruise() {
        when(jdbc.queryForList(contains("SELECT definition_id"), eq(UUID.class),
                eq(cruise), eq("SHORE"), eq(occurrence))).thenReturn(List.of());

        assertThrows(ResourceNotFoundException.class,
                () -> work.assignActivity(cruise, user, ActivityKind.SHORE, occurrence, actor));

        verify(jdbc, never()).update(contains("INSERT"), eq(staff), eq(occurrence), eq(actor));
    }

    @Test
    void activityRequiresQualificationForSourceDefinition() {
        when(jdbc.queryForList(contains("SELECT definition_id"), eq(UUID.class),
                eq(cruise), eq("ONBOARD"), eq(occurrence))).thenReturn(List.of(definition));

        var error = assertThrows(BusinessException.class,
                () -> work.assignActivity(cruise, user, ActivityKind.ONBOARD, occurrence, actor));

        assertEquals("STAFF_QUALIFICATION_REQUIRED", error.getCode());
        verify(jdbc).queryForObject(contains("FROM \"StaffActivityQualification\""),
                eq(Boolean.class), eq(user), eq(definition));
        verify(jdbc, never()).update(contains("INSERT"), eq(staff), eq(occurrence), eq(actor));
    }

    @Test
    void activityOverlappingAnExistingDutyIsRejectedBeforeInsert() {
        when(jdbc.queryForList(contains("SELECT definition_id"), eq(UUID.class),
                eq(cruise), eq("SHORE"), eq(occurrence))).thenReturn(List.of(definition));
        when(jdbc.queryForObject(contains("shore_excursion_id = ?"), eq(Boolean.class),
                eq(staff), eq(occurrence))).thenReturn(false);
        when(jdbc.queryForObject(contains("FROM \"StaffActivityQualification\""),
                eq(Boolean.class), eq(user), eq(definition))).thenReturn(true);
        when(jdbc.queryForObject(contains("existing.starts_at < target.ends_at"),
                eq(Boolean.class), eq(user), eq(cruise), eq("SHORE"), eq(occurrence), eq(false)))
                .thenReturn(true);

        var error = assertThrows(BusinessException.class,
                () -> work.assignActivity(cruise, user, ActivityKind.SHORE, occurrence, actor));

        assertEquals("STAFF_WORK_TIME_CONFLICT", error.getCode());
        verify(jdbc, never()).update(contains("INSERT"), eq(staff), eq(occurrence), eq(actor));
    }

    @Test
    void serviceOverlappingAnActivityDoesNotEndOldDutyOrInsertNewDuty() {
        when(jdbc.queryForObject(contains("service_id = ?"), eq(Boolean.class),
                eq(staff), eq(occurrence))).thenReturn(false);
        when(jdbc.queryForObject(contains("service_id<>?"), eq(Boolean.class), eq(staff), eq(occurrence)))
                .thenReturn(false);
        when(jdbc.queryForObject(contains("existing.starts_at < target.ends_at"),
                eq(Boolean.class), eq(user), eq(cruise), eq("SERVICE"), eq(occurrence), eq(false)))
                .thenReturn(true);

        var error = assertThrows(BusinessException.class,
                () -> work.assignService(cruise, user, occurrence, actor));

        assertEquals("STAFF_WORK_TIME_CONFLICT", error.getCode());
        verify(jdbc, never()).update(contains("SET ended_at = now()"), eq(actor), eq(staff));
        verify(jdbc, never()).update(contains("INSERT"), eq(staff), eq(occurrence), eq(actor));
    }

    @Test
    void inactiveEmployeeCannotBeAssignedToServiceOrOperationalWindow() {
        when(jdbc.queryForObject(contains("FROM \"Employee\""), eq(Boolean.class), eq(user)))
                .thenReturn(false);

        var err1 = assertThrows(BusinessException.class,
                () -> work.assignService(cruise, user, occurrence, actor));
        assertEquals("EMPLOYEE_PROFILE_REQUIRED", err1.getCode());

        var err2 = assertThrows(BusinessException.class,
                () -> work.assignOperationalWindow(cruise, user, occurrence, actor));
        assertEquals("EMPLOYEE_PROFILE_REQUIRED", err2.getCode());

        verify(jdbc, never()).update(contains("INSERT"), any(), any(), any());
    }

    @Test
    void supplierExecutedServiceRejectsInternalOperationalWindowAssignment() {
        UUID windowId = UUID.randomUUID();
        when(jdbc.queryForList(contains("FROM \"CruiseServiceOperationalWindow\""), eq(UUID.class),
                eq(windowId), eq(cruise))).thenReturn(List.of(occurrence));
        when(jdbc.queryForObject(contains("csa.source_type = 'OUTSOURCED'"), eq(Boolean.class),
                eq(cruise), eq(occurrence), eq(occurrence))).thenReturn(true);

        var error = assertThrows(BusinessException.class,
                () -> work.assignOperationalWindow(cruise, user, windowId, actor));

        assertEquals("SERVICE_SUPPLIER_EXECUTED", error.getCode());
        verify(jdbc, never()).update(contains("INSERT"), any(), any(), any(), any());
    }

    @Test
    void supplierExecutedOnboardActivityRejectsInternalDutyAssignment() {
        when(jdbc.queryForList(contains("SELECT definition_id"), eq(UUID.class),
                eq(cruise), eq("ONBOARD"), eq(occurrence))).thenReturn(List.of(definition));
        when(jdbc.queryForObject(contains("csa.source_type = 'OUTSOURCED'"), eq(Boolean.class),
                eq(cruise), eq(occurrence))).thenReturn(true);

        var error = assertThrows(BusinessException.class,
                () -> work.assignActivity(cruise, user, ActivityKind.ONBOARD, occurrence, actor));

        assertEquals("ACTIVITY_SUPPLIER_EXECUTED", error.getCode());
        verify(jdbc, never()).update(contains("INSERT"), any(), any(), any());
    }

    @Test
    void candidatesReturnEmptyForSupplierExecutedService() {
        when(jdbc.queryForObject(contains("FROM \"StaffingRequest\""), eq(Boolean.class),
                eq(cruise), eq(occurrence))).thenReturn(false);
        when(jdbc.queryForObject(contains("csa.source_type = 'OUTSOURCED'"), eq(Boolean.class),
                eq(cruise), eq(occurrence), eq(occurrence))).thenReturn(true);

        var result = work.candidates(cruise, CruiseStaffWorkService.AssignmentKind.SERVICE, occurrence);
        assertEquals(List.of(), result);
    }
}
