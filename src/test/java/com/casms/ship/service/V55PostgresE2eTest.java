package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.security.principal.CasmsPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Real PostgreSQL + Flyway + Hibernate ddl-auto=validate + MockMvc QA test for V55/V205.
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_PORT", matches = "\\d+")
class V55PostgresE2eTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwtService;
    @Autowired UserRepository users;
    @Autowired SupplierWorkforceTeamService teamService;
    @Autowired SupplierMenuService menuService;
    @Autowired ApprovedProgramPriceService approvedProgramPriceService;

    private String bearerFor(Role role) {
        UUID uid = jdbc.queryForList("""
                SELECT u.user_id FROM "User" u
                JOIN "UserRole" ur ON ur.user_id=u.user_id
                WHERE u.status='ACTIVE' AND ur.role=?
                LIMIT 1
                """, UUID.class, role.name()).stream().findFirst().orElse(null);
        User u;
        if (uid != null) {
            u = users.findById(uid).orElseThrow();
        } else {
            u = new User();
            u.setUserId(UUID.randomUUID());
            u.setUsername("qa_" + role.name().toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 6));
            u.setEmail(u.getUsername() + "@casms.test");
            u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyha");
            u.setRoles(Set.of(role));
            u.setStatus(UserStatus.ACTIVE);
            u = users.saveAndFlush(u);
        }
        return "Bearer " + jwtService.generateToken(u.getUsername(), u.getUserId());
    }

    @Test
    void contextBootsWithValidateAndV55ContractsWorkEndToEnd() throws Exception {
        // 1. Verify V55/V205 seed data is present and ESTIMATE items are NOT auto-activated
        Integer activeMenus = jdbc.queryForObject("SELECT count(*) FROM \"SupplierMenu\" WHERE status='ACTIVE'", Integer.class);
        Integer estMenus = jdbc.queryForObject("SELECT count(*) FROM \"SupplierMenu\" WHERE status='ESTIMATE'", Integer.class);
        Integer activeTeams = jdbc.queryForObject("SELECT count(*) FROM \"SupplierWorkforceTeam\" WHERE status='ACTIVE'", Integer.class);
        Integer estTeams = jdbc.queryForObject("SELECT count(*) FROM \"SupplierWorkforceTeam\" WHERE status='ESTIMATE'", Integer.class);
        assertEquals(0, activeMenus);
        assertTrue(estMenus != null && estMenus >= 5);
        assertEquals(0, activeTeams);
        assertTrue(estTeams != null && estTeams >= 18);

        // 2. Verify same product OP-PROD-011 exists across two different supplier menus with distinct prices
        var espressoMenus = jdbc.queryForList("""
                SELECT m.menu_code, i.unit_cost_vnd, i.reference_sale_price_vnd, p.unit_price AS global_price
                FROM "SupplierMenuItem" i
                JOIN "SupplierMenu" m USING(menu_id)
                JOIN "Product" p USING(product_id)
                WHERE p.product_code='OP-PROD-011'
                  AND m.menu_code IN ('PRD26-STAR-CAFE','PRD26-HPT-CAFE')
                ORDER BY m.menu_code
                """);
        assertEquals(2, espressoMenus.size());
        assertEquals(0, new BigDecimal("70000").compareTo((BigDecimal) espressoMenus.get(0).get("reference_sale_price_vnd")));
        assertEquals(0, new BigDecimal("55000").compareTo((BigDecimal) espressoMenus.get(1).get("reference_sale_price_vnd")));

        // 3. Verify legacy POST /servicepackage/products/{id}/sales is blocked (403/410, never writes V3)
        UUID espressoId = jdbc.queryForObject(
                "SELECT product_id FROM \"Product\" WHERE product_code='OP-PROD-011'", UUID.class);
        String opsToken = bearerFor(Role.OPERATIONS_MANAGER);
        String onboardToken = bearerFor(Role.ONBOARD_STAFF);
        int legacyStatus = mvc.perform(post("/servicepackage/products/" + espressoId + "/sales")
                        .header("Authorization", onboardToken))
                .andReturn().getResponse().getStatus();
        assertTrue(legacyStatus == 403 || legacyStatus == 410,
                "Legacy product sales endpoint must reject with 403 or 410, got " + legacyStatus);

        // 4. Verify OPS GET /workforce-requirements returns ESTIMATE items and rejects direct ESTIMATE approval
        mvc.perform(get("/workforce-requirements")
                        .header("Authorization", opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].requirementCode").exists());

        UUID estReqId = jdbc.queryForObject(
                "SELECT requirement_id FROM \"ShipWorkforceRequirement\" WHERE requirement_code='PRD26-REQ-S' LIMIT 1",
                UUID.class);
        mvc.perform(post("/workforce-requirements/" + estReqId + "/approve")
                        .header("Authorization", opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableEntity());

        // 5. Verify ESTIMATE supplier menu cannot be activated directly
        var starMenu = jdbc.queryForMap("""
                SELECT menu_id, supplier_id FROM "SupplierMenu" WHERE menu_code='PRD26-STAR-CAFE' LIMIT 1
                """);
        BusinessException menuEx = assertThrows(BusinessException.class, () ->
                menuService.activateMenu((UUID) starMenu.get("supplier_id"), (UUID) starMenu.get("menu_id"), 1L));
        assertEquals("SUPPLIER_MENU_ESTIMATE_NOT_ACTIVATABLE", menuEx.getCode());

        // 6. Verify CRM has CRUISE_STAFF_READ in RolePermissionMapping without ASSIGN/REMOVE
        Boolean hasRead = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "RolePermissionMapping"
                WHERE role='CRUISE_MANAGER' AND permission='CRUISE_STAFF_READ')
                """, Boolean.class);
        Boolean hasAssign = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "RolePermissionMapping"
                WHERE role='CRUISE_MANAGER' AND permission='CRUISE_STAFF_ASSIGN')
                """, Boolean.class);
        assertEquals(Boolean.TRUE, hasRead);
        assertEquals(Boolean.FALSE, hasAssign);
    }
}
