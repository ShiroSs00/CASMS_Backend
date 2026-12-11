package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.security.principal.CasmsPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkforceReconciliationTest {
    private static SupplierWorkforceTeamService.RequirementInput input(Long revision) {
        return new SupplierWorkforceTeamService.RequirementInput("R01",null,null,"DOMESTIC",300,20,10,
                Map.of("CAPTAIN",1),Map.of(),"Vessel evidence",LocalDate.of(2036,1,1),null,revision);
    }

    @Test void explicitDraftNeverAutoActivatesACompleteConfiguration() {
        var jdbc=mock(JdbcTemplate.class);
        var service=spy(new SupplierWorkforceTeamService(jdbc,new ObjectMapper()));
        var saved=mock(SupplierWorkforceTeamService.RequirementView.class);
        doReturn(saved).when(service).createRequirement(any());
        assertSame(saved,service.saveRequirement(null,input(null),SupplierWorkforceTeamService.SaveIntent.SAVE_DRAFT,null));
        verify(service,never()).approveRequirement(any(),any(),any());
    }

    @Test void omittedIntentPreservesMainCompatibilityThroughTheSameActivationMethod() {
        var service=spy(new SupplierWorkforceTeamService(mock(JdbcTemplate.class),new ObjectMapper()));
        var saved=mock(SupplierWorkforceTeamService.RequirementView.class);
        var active=mock(SupplierWorkforceTeamService.RequirementView.class);
        var actor=mock(CasmsPrincipal.class); UUID id=UUID.randomUUID();
        when(saved.canApprove()).thenReturn(true);when(saved.requirementId()).thenReturn(id);when(saved.revision()).thenReturn(1L);
        doReturn(saved).when(service).createRequirement(any());doReturn(active).when(service).approveRequirement(id,1L,actor);
        assertSame(active,service.saveRequirement(null,input(null),null,actor));
        verify(service).approveRequirement(id,1L,actor);
    }

    @Test void activeConfigurationUsesSuccessorInsteadOfInPlaceMutation() {
        var jdbc=mock(JdbcTemplate.class); UUID id=UUID.randomUUID();
        when(jdbc.queryForList(contains("FOR UPDATE"),eq(id))).thenReturn(List.of(Map.of("status","ACTIVE","revision",2L)));
        var service=new SupplierWorkforceTeamService(jdbc,new ObjectMapper());
        var error=assertThrows(BusinessException.class,()->service.updateRequirement(id,input(2L)));
        assertEquals("WORKFORCE_REQUIREMENT_IMMUTABLE",error.getCode());
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }

    @Test void activationRecordsRealProvenanceAndAuditWithoutFabricatingApproval() {
        var jdbc=mock(JdbcTemplate.class); UUID id=UUID.randomUUID(),ship=UUID.randomUUID(),user=UUID.randomUUID();
        var row=new HashMap<String,Object>();
        row.put("status","DRAFT");row.put("revision",1L);row.put("ship_id",ship);row.put("traffic_scope","DOMESTIC");
        row.put("max_service_passengers",300);row.put("min_crew",20);row.put("min_housekeeping",10);
        row.put("minimum_role_counts_json","{\"CAPTAIN\":1}");row.put("evidence","Vessel evidence");row.put("effective_from",LocalDate.of(2036,1,1));
        when(jdbc.queryForList(contains("FOR UPDATE"),eq(id))).thenReturn(List.of(row));
        when(jdbc.queryForList(contains("SELECT ship_id"),eq(UUID.class),eq(ship))).thenReturn(List.of(ship));
        var actor=mock(CasmsPrincipal.class);when(actor.getUserId()).thenReturn(user);
        var service=spy(new SupplierWorkforceTeamService(jdbc,new ObjectMapper()));
        // The final canonical read is independent from activation side effects under test.
        when(jdbc.query(anyString(),any(RowMapper.class),eq(id))).thenReturn(List.of(mock(SupplierWorkforceTeamService.RequirementView.class)));
        service.approveRequirement(id,1L,actor);
        verify(jdbc).update(contains("SET status='ACTIVE', activated_by=?, activated_at=now()"),eq(user),eq(id));
        verify(jdbc).update(contains("INSERT INTO audit_log"),any(UUID.class),eq(user),eq(id),eq("revision=2"));
        verify(jdbc,never()).update(contains("approved_by=?"),any(),any());
    }

    private static JdbcTemplate voyage(UUID cruise,UUID ship) throws Exception {
        var jdbc=mock(JdbcTemplate.class);var rs=mock(ResultSet.class);
        when(rs.getObject(1,UUID.class)).thenReturn(cruise);when(rs.getObject(2,UUID.class)).thenReturn(ship);
        when(rs.getObject(3,UUID.class)).thenReturn(UUID.randomUUID());when(rs.getString(4)).thenReturn("DOMESTIC");
        when(rs.getObject(5,OffsetDateTime.class)).thenReturn(OffsetDateTime.parse("2036-01-10T08:00:00+07:00"));
        when(rs.getObject(6,OffsetDateTime.class)).thenReturn(OffsetDateTime.parse("2036-01-12T08:00:00+07:00"));
        when(rs.getInt(7)).thenReturn(300);when(rs.getInt(8)).thenReturn(100);
        when(jdbc.query(contains("AS max_pax"),any(RowMapper.class),eq(cruise)))
                .thenAnswer(call->List.of(call.<RowMapper<?>>getArgument(1).mapRow(rs,0)));
        when(jdbc.queryForObject(contains("count(*) FROM \"CruiseSupplyAssignment\""),eq(Long.class),eq(cruise))).thenReturn(0L);
        return jdbc;
    }

    @Test void preparationDoesNotRequireRequirementCoverageOrSafetyHandover() throws Exception {
        UUID cruise=UUID.randomUUID();var jdbc=voyage(cruise,UUID.randomUUID());
        assertEquals(List.of(),CruiseSupplierWorkforceService.preparationBlockers(jdbc,cruise,false));
        verify(jdbc,never()).queryForObject(contains("CruiseWorkforceSafetyEvidence"),eq(Boolean.class),eq(cruise));
    }

    @Test void finalReadinessCannotUseOneLegacyCredentialAsMissingRequirementFallback() throws Exception {
        UUID cruise=UUID.randomUUID();var jdbc=voyage(cruise,UUID.randomUUID());
        when(jdbc.queryForObject(contains("workflow_version='V3'"),eq(Boolean.class),eq(cruise))).thenReturn(true);
        when(jdbc.queryForObject(contains("COUNT(DISTINCT m.member_id)"),eq(Long.class),eq(cruise))).thenReturn(1000L);
        var blockers=CruiseSupplierWorkforceService.readinessBlockers(jdbc,cruise,false);
        assertTrue(blockers.contains("WORKFORCE_REQUIREMENT_MISSING"));
        assertTrue(blockers.contains("WORKFORCE_OPERATIONAL_SAFETY_EVIDENCE_REQUIRED"));
        assertTrue(blockers.contains("V3_CAPTAIN_REQUIRED"));
    }

    @Test void preparationStillRejectsSelectedIneligibleSupplierPackage() throws Exception {
        UUID cruise=UUID.randomUUID();var jdbc=voyage(cruise,UUID.randomUUID());
        when(jdbc.queryForList(contains("ORDER BY a.assignment_id"),eq(cruise)))
                .thenReturn(List.of(Map.of("pkg_code","BAD","wf_group","SHIP_CREW","supplier_status","INACTIVE")));
        assertTrue(CruiseSupplierWorkforceService.preparationBlockers(jdbc,cruise,false).contains("WORKFORCE_SUPPLIER_NOT_ELIGIBLE:BAD"));
    }

    private static Map<String,Object> requirement(UUID ship,int capacity) {
        var row=new HashMap<String,Object>();row.put("requirement_id",UUID.randomUUID());row.put("requirement_code","R01");
        row.put("revision",2L);row.put("ship_id",ship);row.put("traffic_scope","DOMESTIC");
        row.put("max_service_passengers",capacity);row.put("min_crew",20);row.put("min_housekeeping",10);
        row.put("min_roles_json","{\"CAPTAIN\":1}");row.put("cred_req_json","{}");row.put("evidence","Vessel evidence");row.put("business_version",1);
        return row;
    }

    @Test void canonicalEffectiveResolverRetainsShipPriorityAndCapacitySafety() throws Exception {
        UUID cruise=UUID.randomUUID(),ship=UUID.randomUUID();var jdbc=voyage(cruise,ship);
        when(jdbc.queryForList(contains("WHERE status IN ('ACTIVE', 'APPROVED')"),any(Object[].class)))
                .thenReturn(List.of(requirement(ship,200),requirement(null,1000)));
        assertNull(CruiseSupplierWorkforceService.resolveEffectiveRequirementForCruise(jdbc,cruise));
        var blockers=CruiseSupplierWorkforceService.readinessBlockers(jdbc,cruise,false);
        assertTrue(blockers.contains("WORKFORCE_REQUIREMENT_CAPACITY_INSUFFICIENT"),blockers.toString());
        assertEquals(List.of(),CruiseSupplierWorkforceService.preparationBlockers(jdbc,cruise,false));
    }

    @Test void ambiguousEffectiveRequirementsBlockPreparationToo() throws Exception {
        UUID cruise=UUID.randomUUID(),ship=UUID.randomUUID();var jdbc=voyage(cruise,ship);
        when(jdbc.queryForList(contains("WHERE status IN ('ACTIVE', 'APPROVED')"),any(Object[].class)))
                .thenReturn(List.of(requirement(ship,300),requirement(ship,300)));
        assertTrue(CruiseSupplierWorkforceService.preparationBlockers(jdbc,cruise,false).contains("WORKFORCE_REQUIREMENT_AMBIGUOUS"));
    }

    @Test void activeLifecycleIsNotAnEstimateAndEndRemainsExclusive() {
        var day=LocalDate.of(2036,1,1);
        assertEquals("EFFECTIVE",SupplierWorkforceTeamService.effectiveStatus("ACTIVE",day,null,day));
        assertEquals("SCHEDULED",SupplierWorkforceTeamService.effectiveStatus("ACTIVE",day.plusDays(1),null,day));
        assertEquals("EXPIRED",SupplierWorkforceTeamService.effectiveStatus("ACTIVE",day.minusDays(1),day,day));
    }

    @Test void separatedDemandRetainsIndependentPeaksAndAdjacentWindowReuse() {
        var calculator=new com.casms.staffing.service.StaffingDemandCalculator();
        var start=java.time.Instant.parse("2036-01-01T08:00:00Z");
        var result=calculator.calculateSeparated(List.of(
                new com.casms.staffing.service.StaffingDemandCalculator.CategorizedDemandInterval(com.casms.staffing.service.StaffingDemandCalculator.WorkforceDemandCategory.INTERNAL_STAFF,start,start.plusSeconds(3600),2),
                new com.casms.staffing.service.StaffingDemandCalculator.CategorizedDemandInterval(com.casms.staffing.service.StaffingDemandCalculator.WorkforceDemandCategory.INTERNAL_STAFF,start.plusSeconds(3600),start.plusSeconds(7200),1),
                new com.casms.staffing.service.StaffingDemandCalculator.CategorizedDemandInterval(com.casms.staffing.service.StaffingDemandCalculator.WorkforceDemandCategory.OUTSOURCED_SERVICE_PACKAGE,start,start.plusSeconds(7200),20)));
        assertEquals(2,result.internalStaffDemand().peakStaff());
        assertEquals(20,result.outsourcedServicePackageDemand().peakStaff());
    }
}
