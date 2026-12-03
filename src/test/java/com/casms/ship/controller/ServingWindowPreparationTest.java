package com.casms.ship.controller;

import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.ItineraryProgramPolicy;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ServingWindowPreparationTest {
    @Mock CruiseMainflowService plans;
    @Mock CruiseWorkHandoffService handoffs;
    @Mock ServiceScheduleManagementService schedules;
    @Mock JdbcTemplate jdbc;
    @Mock EntityManager em;
    @Mock CasmsPrincipal actor;
    @Mock ItineraryProgramPolicy programPolicy;
    @InjectMocks CruiseScopedProgramsController controller;
    private final UUID cruise = UUID.randomUUID();
    private final UUID service = UUID.randomUUID();
    private final UUID window = UUID.randomUUID();
    private final Instant start = Instant.parse("2026-12-18T01:00:00Z");
    private final Instant end = start.plusSeconds(3600);

    @AfterEach void cleanup() { SecurityContextHolder.clearContext(); }

    private CruiseScopedProgramsController.ServingInput input() {
        return new CruiseScopedProgramsController.ServingInput(service, null, null, start, end, "Nhà hàng", 30, 2);
    }

    private void authenticated(boolean editable) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null));
        when(handoffs.mayConfigurePrograms(cruise, actor)).thenReturn(editable);
    }

    private void editable() {
        authenticated(true);
        when(jdbc.queryForObject(contains("SELECT revision"), eq(Long.class), eq(cruise))).thenReturn(4L);
        when(jdbc.queryForMap(contains("departure_datetime,return_datetime"), eq(cruise))).thenReturn(Map.of(
                "departure_datetime", Timestamp.from(start.minusSeconds(3600)),
                "return_datetime", Timestamp.from(end.plusSeconds(3600))));
    }

    @Test void createIsBlockedForAsmUnderSpec108Ownership() {
        var ex = assertThrows(com.casms.common.exception.BusinessException.class,
                () -> controller.createWindow(cruise, 4L, input()));
        assertEquals("ASM_SERVING_WINDOW_WRITE_REMOVED", ex.getCode());
        verifyNoInteractions(schedules);
    }

    @Test void updateIsBlockedForAsmUnderSpec108Ownership() {
        var ex = assertThrows(com.casms.common.exception.BusinessException.class,
                () -> controller.updateWindow(cruise, window, 4L, input()));
        assertEquals("ASM_SERVING_WINDOW_WRITE_REMOVED", ex.getCode());
        verifyNoInteractions(schedules);
    }

    @Test void removeIsBlockedForAsmUnderSpec108Ownership() {
        var ex = assertThrows(com.casms.common.exception.BusinessException.class,
                () -> controller.removeWindow(cruise, window, 4L));
        assertEquals("ASM_SERVING_WINDOW_WRITE_REMOVED", ex.getCode());
        verifyNoInteractions(schedules);
    }

    @Test void responsibleUserAssignmentIsBlockedForAsm() {
        var input = new CruiseScopedProgramsController.ResponsibleUserInput(UUID.randomUUID());
        var exAct = assertThrows(com.casms.common.exception.BusinessException.class,
                () -> controller.assignActivityResponsible(cruise, window, 4L, input));
        assertEquals("ASM_INDIVIDUAL_ASSIGNMENT_REMOVED", exAct.getCode());
        var exWin = assertThrows(com.casms.common.exception.BusinessException.class,
                () -> controller.assignServiceResponsible(cruise, window, 4L, input));
        assertEquals("ASM_INDIVIDUAL_ASSIGNMENT_REMOVED", exWin.getCode());
    }

    @Test void optionsIncludeScheduledServicesForEditableAsmWithoutStaffingRequest() {
        authenticated(true);
        when(jdbc.queryForMap(contains("ship_model_id"), eq(cruise))).thenReturn(Map.of());
        controller.options(cruise);
        verify(jdbc).queryForList(contains("config.on_ship"), eq(cruise), eq(true));
        verify(handoffs, never()).hasPendingStaffingProgram(any());
    }

    @Test void readOnlyOptionsDoNotExposeUnassignedServicesAsPreparationChoices() {
        authenticated(false);
        when(jdbc.queryForMap(contains("ship_model_id"), eq(cruise))).thenReturn(Map.of());
        controller.options(cruise);
        verify(jdbc).queryForList(contains("config.on_ship"), eq(cruise), eq(false));
    }
}
