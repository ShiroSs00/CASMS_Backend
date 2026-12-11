package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.security.principal.CasmsPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkforceSimplifyTest {
    @Test void legacySnapshotShapeStaysStableWithoutMaskingActualRequirementChanges() throws Exception {
        var mapper = new ObjectMapper();
        var current = mapper.readTree("{\"requirementId\":\"new\",\"revision\":3,\"businessVersion\":2,\"predecessorId\":\"old\"}");
        var historical = mapper.readTree("{\"requirementId\":\"old\",\"revision\":2}");
        var compatible = CruiseMainflowService.preserveRequirementSnapshotShape(current,historical);
        assertFalse(compatible.has("businessVersion"));
        assertFalse(compatible.has("predecessorId"));
        assertEquals("new",compatible.path("requirementId").asText());
        assertEquals(3,compatible.path("revision").asInt());
        assertTrue(current.has("businessVersion"));
        assertEquals(current,CruiseMainflowService.preserveRequirementSnapshotShape(current,current));
    }

    @Test void lifecycleUsesExclusiveEndAndDoesNotPromoteEstimates() {
        LocalDate today = LocalDate.of(2026,12,11);
        assertEquals("ESTIMATE", SupplierWorkforceTeamService.effectiveStatus("ESTIMATE", today, null, today));
        assertEquals("DRAFT", SupplierWorkforceTeamService.effectiveStatus("DRAFT", today, null, today));
        assertEquals("SCHEDULED", SupplierWorkforceTeamService.effectiveStatus("APPROVED", today.plusDays(1), null, today));
        assertEquals("EFFECTIVE", SupplierWorkforceTeamService.effectiveStatus("APPROVED", today, null, today));
        assertEquals("EXPIRED", SupplierWorkforceTeamService.effectiveStatus("APPROVED", today.minusDays(2), today, today));
        assertEquals("RETIRED", SupplierWorkforceTeamService.effectiveStatus("RETIRED", today, null, today));
        assertEquals("UNKNOWN", SupplierWorkforceTeamService.effectiveStatus("FUTURE_STATUS", today, null, today));
    }

    @Test void saveAndApplyUpdateRequiresRevisionBeforeAnyWrite() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var service = new SupplierWorkforceTeamService(jdbc, new ObjectMapper());
        var input = new SupplierWorkforceTeamService.RequirementInput("WF", null,null,"DOMESTIC",100,5,3,
                Map.of("CAPTAIN",1),Map.of(),"Evidence",LocalDate.now(),null,null);
        var ex = assertThrows(BusinessException.class, () -> service.saveRequirement(UUID.randomUUID(),input,
                SupplierWorkforceTeamService.SaveIntent.SAVE_AND_APPLY,mock(CasmsPrincipal.class)));
        assertEquals("WORKFORCE_REQUIREMENT_REVISION_STALE",ex.getCode());
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }

    @Test void staleSuccessorCannotCreateOrModifyEitherVersion() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID id=UUID.randomUUID();
        when(jdbc.queryForList(contains("FOR UPDATE"),eq(id))).thenReturn(List.of(Map.of("status","APPROVED","revision",4L)));
        var service=new SupplierWorkforceTeamService(jdbc,new ObjectMapper());
        var input=new SupplierWorkforceTeamService.RequirementInput("WF2",null,null,"DOMESTIC",100,5,3,
                Map.of("CAPTAIN",1),Map.of(),"Evidence",LocalDate.now(),null,3L);
        var ex=assertThrows(BusinessException.class,()->service.createSuccessor(id,input,
                SupplierWorkforceTeamService.SaveIntent.SAVE_DRAFT,null));
        assertEquals("WORKFORCE_REQUIREMENT_REVISION_STALE",ex.getCode());
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }

    @Test void v3AssignmentOptionsAndMutationShareClosedStageGate() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        UUID cruise=UUID.randomUUID();
        when(jdbc.queryForObject(contains("status NOT IN ('CANCELLED','RETURNED')"),eq(Boolean.class),eq(cruise))).thenReturn(true);
        when(jdbc.queryForObject(contains("r.status='SHIP_REVIEWED'"),eq(Boolean.class),eq(cruise))).thenReturn(false);
        var ex=assertThrows(BusinessException.class,()->InternalStaffingStage.requireEditable(jdbc,cruise));
        assertEquals("CRUISE_STAFFING_NOT_WITH_HR",ex.getCode());
        var service=new CruiseStaffWorkService(jdbc,mock(com.casms.servicepackage.service.ShipServiceAvailability.class));
        assertThrows(BusinessException.class,()->service.candidates(cruise,CruiseStaffWorkService.AssignmentKind.SERVICE,UUID.randomUUID()));
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
}
