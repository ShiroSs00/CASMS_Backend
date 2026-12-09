package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.service.RolePermissionInitializer;
import com.casms.pos.PosDtos;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class V55WorkforceMenuPosUnitTest {

    @Test
    void workforceBillingUnitsMatchContractualFormula() {
        OffsetDateTime dep = OffsetDateTime.parse("2026-12-10T08:00:00+07:00");
        OffsetDateTime ret = OffsetDateTime.parse("2026-12-14T18:00:00+07:00");
        int days = CruiseSupplierWorkforceService.computeChargeableDays(dep, ret);
        assertEquals(5, days);

        // TEAM_TRIP: 60M / 12 people -> billableQuantity = 1 -> 60M (never multiplied by headcount)
        int teamTripQty = CruiseSupplierWorkforceService.computeBillableQuantity("TEAM_TRIP", 12, days);
        assertEquals(1, teamTripQty);
        assertEquals(new BigDecimal("60000000"), new BigDecimal("60000000").multiply(BigDecimal.valueOf(teamTripQty)));

        // TEAM_DAY: 5 chargeable days
        assertEquals(5, CruiseSupplierWorkforceService.computeBillableQuantity("TEAM_DAY", 24, days));

        // PERSON_TRIP: headcount
        assertEquals(12, CruiseSupplierWorkforceService.computeBillableQuantity("PERSON_TRIP", 12, days));

        // PERSON_DAY: headcount * chargeableDays
        assertEquals(60, CruiseSupplierWorkforceService.computeBillableQuantity("PERSON_DAY", 12, days));
    }

    @Test
    void workforceTeamRejectsMissingCaptainOrHeadcountMismatch() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID supplierId = UUID.randomUUID();
        when(jdbc.queryForList(contains("FROM \"Supplier\""), eq(UUID.class), eq(supplierId)))
                .thenReturn(List.of(supplierId));

        SupplierWorkforceTeamService svc = new SupplierWorkforceTeamService(jdbc, new ObjectMapper());

        // Missing CAPTAIN on SHIP_CREW
        var noCaptain = new SupplierWorkforceTeamService.TeamInput(
                "T1", "Crew 1", "SHIP_CREW", null, null, null, "DOMESTIC",
                0, 100, 50, 1, 7, 12,
                Map.of("DECK_OFFICER", 6, "DECK_RATING", 6),
                "TEAM_TRIP", new BigDecimal("60000000"), "ALL_IN",
                "Test evidence", null, null);
        BusinessException ex1 = assertThrows(BusinessException.class, () -> svc.createTeam(supplierId, noCaptain));
        assertEquals("WORKFORCE_TEAM_CAPTAIN_REQUIRED", ex1.getCode());

        // Role sum != plannedHeadcount
        var badSum = new SupplierWorkforceTeamService.TeamInput(
                "T2", "Crew 2", "SHIP_CREW", null, null, null, "DOMESTIC",
                0, 100, 50, 1, 7, 12,
                Map.of("CAPTAIN", 1, "DECK_RATING", 5),
                "TEAM_TRIP", new BigDecimal("60000000"), "ALL_IN",
                "Test evidence", null, null);
        BusinessException ex2 = assertThrows(BusinessException.class, () -> svc.createTeam(supplierId, badSum));
        assertEquals("WORKFORCE_ROLE_COUNT_MISMATCH", ex2.getCode());
    }

    @Test
    void shipWorkforceRequirementRejectsIncompleteEstimateApproval() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID reqId = UUID.randomUUID();
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("requirement_id", reqId);
        row.put("status", "ESTIMATE");
        row.put("revision", 1L);
        row.put("ship_id", null);
        row.put("ship_type_id", null);
        row.put("traffic_scope", "DOMESTIC");
        row.put("max_service_passengers", 250);
        row.put("min_crew", 24);
        row.put("min_housekeeping", 12);
        row.put("minimum_role_counts_json", "{\"CAPTAIN\":1}");
        row.put("evidence", null);
        row.put("effective_from", null);
        row.put("effective_to", null);
        when(jdbc.queryForList(contains("FROM \"ShipWorkforceRequirement\""), eq(reqId)))
                .thenReturn(List.of(row));

        SupplierWorkforceTeamService svc = new SupplierWorkforceTeamService(jdbc, new ObjectMapper());
        BusinessException ex = assertThrows(BusinessException.class, () -> svc.approveRequirement(reqId, 1L, null));
        assertEquals("WORKFORCE_REQUIREMENT_TARGET_REQUIRED", ex.getCode());
    }

    @Test
    void supplierMenuRejectsEstimateActivationAndActiveMutation() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID supplierId = UUID.randomUUID();
        UUID menuId = UUID.randomUUID();
        when(jdbc.queryForList(contains("FROM \"Supplier\""), eq(UUID.class), eq(supplierId)))
                .thenReturn(List.of(supplierId));
        when(jdbc.queryForList(contains("FROM \"SupplierMenu\""), eq(supplierId), eq(menuId)))
                .thenReturn(List.of(Map.of(
                        "menu_id", menuId,
                        "menu_code", "PRD26-STAR-CAFE",
                        "service_id", UUID.randomUUID(),
                        "version", 1L,
                        "status", "ESTIMATE")));

        SupplierMenuService svc = new SupplierMenuService(jdbc);
        BusinessException ex = assertThrows(BusinessException.class, () -> svc.activateMenu(supplierId, menuId, 1L));
        assertEquals("SUPPLIER_MENU_ESTIMATE_NOT_ACTIVATABLE", ex.getCode());

        // Active menu cannot replace items directly
        when(jdbc.queryForList(contains("FROM \"SupplierMenu\""), eq(supplierId), eq(menuId)))
                .thenReturn(List.of(Map.of(
                        "menu_id", menuId,
                        "menu_code", "PRD26-STAR-CAFE",
                        "service_id", UUID.randomUUID(),
                        "version", 1L,
                        "status", "ACTIVE")));
        BusinessException ex2 = assertThrows(BusinessException.class,
                () -> svc.replaceItems(supplierId, menuId, 1L, List.of()));
        assertEquals("SUPPLIER_MENU_IMMUTABLE", ex2.getCode());
    }

    @Test
    void crmRoleHasCruiseStaffReadWithoutAssignOrRemove() {
        RolePermissionRepository repo = mock(RolePermissionRepository.class);
        when(repo.findByRole(any())).thenReturn(java.util.Optional.empty());
        RolePermissionInitializer init = new RolePermissionInitializer(repo);
        init.initializeRolePermissions();

        ArgumentCaptor<com.casms.identity.entity.RolePermission> captor = ArgumentCaptor.forClass(com.casms.identity.entity.RolePermission.class);
        verify(repo, atLeastOnce()).save(captor.capture());
        Set<Permission> crmPerms = captor.getAllValues().stream()
                .filter(rp -> rp.getRole() == Role.CRUISE_MANAGER)
                .flatMap(rp -> rp.getPermissions().stream())
                .collect(java.util.stream.Collectors.toSet());

        assertTrue(crmPerms.contains(Permission.CRUISE_STAFF_READ));
        assertFalse(crmPerms.contains(Permission.CRUISE_STAFF_ASSIGN));
        assertFalse(crmPerms.contains(Permission.CRUISE_STAFF_REMOVE));
    }

    @Test
    void posSaleInputSupportsMultiQuantityProductAndBackwardsCompatibleService() {
        UUID bpId = UUID.randomUUID();
        UUID accId = UUID.randomUUID();
        UUID selId = UUID.randomUUID();

        var productSale = new PosDtos.SaleInput(
                null, bpId, accId, null, 3, "idem-prod-1",
                null, "VND", PosDtos.SaleKind.PRODUCT, selId,
                new BigDecimal("55000"), 2L);
        assertEquals(PosDtos.SaleKind.PRODUCT, productSale.saleKind());
        assertEquals(3, productSale.quantity());
        assertNull(productSale.serviceId());
        assertEquals(selId, productSale.menuItemSelectionId());

        UUID svcId = UUID.randomUUID();
        var legacyServiceSale = new PosDtos.SaleInput(svcId, bpId, accId, null, 1, "idem-svc-1");
        assertEquals(PosDtos.SaleKind.SERVICE, legacyServiceSale.saleKind());
        assertEquals(svcId, legacyServiceSale.serviceId());
    }
}
