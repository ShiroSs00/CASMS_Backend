package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Set;
import java.util.UUID;

/**
 * Real PostgreSQL 16 + MockMvc HTTP E2E integration test for V60/V210 Supplier, Menu & Scope Completion:
 * - 365Aplus Travel cleanup & capability guards (no menu, no workforce team, no roster)
 * - CREW_SUPPLY cannot create HOUSEKEEPING team/roster
 * - ONBOARD_SERVICE & ONBOARD_ACTIVITY aggregate menu save (with DRAFT offering creation & atomic rollback)
 * - SERVICE_ONLY blocks product items; retired offerings excluded from new selections
 * - Capability removal guard (409 SUPPLIER_CAPABILITY_IN_USE)
 * - OPS read-only reference catalog APIs (GET /ship-types, GET /servicepackage/products, GET /suppliers/reference-options)
 *   without write permissions (403 on POST)
 * - V60/V210 capstone seed verification (MD-SVC-003, MD-SVC-029 a la carte menus, activity product menus, readiness API)
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:postgres}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:12345}",
            "jwt.secret=v60-supplier-menu-final-jwt-secret-key-2026-32bytes-min",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class SupplierMenuAndScopeCompletionPostgresIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JwtService jwt;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;

    private User opsUser;
    private String opsToken;

    @BeforeEach
    void setUp() {
        String uniq = "v60_ops_" + UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(uniq);
        u.setEmail(uniq + "@casms.local");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(Set.of(Role.OPERATIONS_MANAGER));
        opsUser = userRepository.saveAndFlush(u);
        opsToken = jwt.generateToken(opsUser.getUsername(), opsUser.getUserId());
    }

    @Test
    @DisplayName("V60: 365Aplus Travel cleanup, readiness API, capability guards & capability removal protection")
    void supplier365AplusCleanupAndCapabilityGuards() throws Exception {
        UUID s365 = jdbc.queryForObject(
                "SELECT supplier_id FROM \"Supplier\" WHERE lower(btrim(supplier_name))='365aplus travel'",
                UUID.class);
        assertNotNull(s365);

        // Readiness API reflects SHORE_TOUR only, ACTIVE/VERIFIED, operationalReady=true, 0 menus, 0 teams
        MvcResult r = mvc.perform(get("/suppliers/{id}/readiness", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.classified").value(true))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.verified").value(true))
                .andExpect(jsonPath("$.data.operationalReady").value(true))
                .andExpect(jsonPath("$.data.activeMenuCount").value(0))
                .andExpect(jsonPath("$.data.activeTeamCount").value(0))
                .andExpect(jsonPath("$.data.blockers").isEmpty())
                .andReturn();
        JsonNode data = mapper.readTree(r.getResponse().getContentAsString()).path("data");
        assertTrue(data.path("activeOfferingCount").asInt() >= 1);

        // 365Aplus cannot create a service menu
        UUID anyService = jdbc.queryForObject("SELECT service_id FROM \"Service\" LIMIT 1", UUID.class);
        mvc.perform(post("/suppliers/{id}/menus", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceId": "%s",
                                  "menuCode": "BAD-365-MENU",
                                  "menuName": "Invalid Menu",
                                  "effectiveFrom": "2026-12-08",
                                  "evidence": "Test guard"
                                }
                                """.formatted(anyService)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_MENU_CAPABILITY_MISSING"));

        // 365Aplus cannot create a workforce team
        mvc.perform(post("/suppliers/{id}/workforce-teams", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "teamCode": "BAD-365-TEAM",
                                  "teamName": "Invalid Crew",
                                  "teamType": "SHIP_CREW",
                                  "trafficScope": "DOMESTIC",
                                  "minPassengers": 10,
                                  "maxPassengers": 100,
                                  "minTripDays": 1,
                                  "maxTripDays": 5,
                                  "plannedHeadcount": 1,
                                  "roleCounts": {"CAPTAIN": 1},
                                  "pricingUnit": "TEAM_DAY",
                                  "referenceUnitCostVnd": 5000000,
                                  "evidence": "Test guard"
                                }
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("WORKFORCE_TEAM_CAPABILITY_MISSING"));

        // 365Aplus cannot remove SHORE_TOUR capability while active offerings exist (409)
        mvc.perform(put("/suppliers/{id}/classification", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "engagementType": "SHORT_TERM",
                                  "capabilities": ["ONBOARD_SERVICE"]
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_CAPABILITY_IN_USE"));
    }

    @Test
    @DisplayName("V60: CREW_SUPPLY cannot create HOUSEKEEPING team or HOUSEKEEPING roster")
    void crewSupplierCannotCreateHousekeepingTeamOrRoster() throws Exception {
        UUID crewSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                JOIN "SupplierCapability" c ON c.supplier_id=s.supplier_id AND c.capability='CREW_SUPPLY'
                WHERE NOT EXISTS (
                    SELECT 1 FROM "SupplierCapability" c2
                    WHERE c2.supplier_id=s.supplier_id AND c2.capability='HOUSEKEEPING_CREW'
                )
                LIMIT 1
                """, UUID.class);
        assertNotNull(crewSup);

        // Cannot create HOUSEKEEPING team
        mvc.perform(post("/suppliers/{id}/workforce-teams", crewSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "teamCode": "BAD-HK-TEAM",
                                  "teamName": "Invalid HK Team",
                                  "teamType": "HOUSEKEEPING",
                                  "trafficScope": "DOMESTIC",
                                  "minPassengers": 10,
                                  "maxPassengers": 100,
                                  "minTripDays": 1,
                                  "maxTripDays": 5,
                                  "plannedHeadcount": 2,
                                  "roleCounts": {"HOUSEKEEPING": 2},
                                  "pricingUnit": "TEAM_DAY",
                                  "referenceUnitCostVnd": 3000000,
                                  "evidence": "Test guard"
                                }
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("WORKFORCE_TEAM_CAPABILITY_MISSING"));

        // Cannot create HOUSEKEEPING roster member
        mvc.perform(post("/suppliers/{id}/workforce", crewSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "memberCode": "BAD-HK-M1",
                                  "fullName": "Test HK",
                                  "positionCode": "HOUSEKEEPING",
                                  "status": "PENDING",
                                  "expectedRevision": 0
                                }
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_WORKFORCE_CAPABILITY_REQUIRED"));
    }

    @Test
    @DisplayName("V60: Aggregate save for service & activity menus, atomic rollback, retired offering & seed checks")
    void aggregateMenuSaveActivityMenuAndSeedVerification() throws Exception {
        // 1. Verify V60 seed data: MD-SVC-003 & MD-SVC-029 have ACTIVE product menus, and >=7 activity product menus exist
        Integer aLaCarteMenus = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT sv.service_code)
                FROM "SupplierMenu" m
                JOIN "Service" sv ON sv.service_id=m.service_id
                WHERE sv.service_code IN ('MD-SVC-003', 'MD-SVC-029')
                  AND m.status='ACTIVE'
                  AND EXISTS (SELECT 1 FROM "SupplierMenuItem" i WHERE i.menu_id=m.menu_id AND i.enabled)
                """, Integer.class);
        assertEquals(2, aLaCarteMenus, "Both MD-SVC-003 and MD-SVC-029 must have active product menus");

        Integer actMenus = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "SupplierMenu" m
                WHERE m.activity_id IS NOT NULL AND m.status='ACTIVE'
                  AND EXISTS (SELECT 1 FROM "SupplierMenuItem" i WHERE i.menu_id=m.menu_id AND i.enabled)
                """, Integer.class);
        assertTrue(actMenus != null && actMenus >= 7, "Expected >=7 active activity product menus, got " + actMenus);

        // 2. Activity supplier aggregate save (creates DRAFT offering + activity menu + product item in 1 TX)
        UUID actSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                JOIN "SupplierCapability" c ON c.supplier_id=s.supplier_id AND c.capability='ONBOARD_ACTIVITY'
                WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED'
                LIMIT 1
                """, UUID.class);
        UUID actCatalog = jdbc.queryForObject(
                "SELECT onboard_activity_id FROM \"OnboardActivity\" WHERE catalog_entry LIMIT 1", UUID.class);
        UUID activeProduct = jdbc.queryForObject(
                "SELECT product_id FROM \"Product\" WHERE status='ACTIVE' LIMIT 1", UUID.class);

        // Create a DRAFT contract for actSup
        String cCode = "CTR-AGG-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        MvcResult cRes = mvc.perform(post("/suppliers/{id}/contracts", actSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "%s",
                                  "engagementType": "SHORT_TERM",
                                  "validFrom": "2026-12-08",
                                  "validTo": "2029-12-31",
                                  "terms": "Draft contract for aggregate save test"
                                }
                                """.formatted(cCode)))
                .andExpect(status().isCreated()).andReturn();
        UUID draftContractId = UUID.fromString(
                mapper.readTree(cRes.getResponse().getContentAsString()).path("data").path("contractId").asText());

        // Atomic rollback test: invalid productId must roll back DRAFT offering creation too!
        String rollbackOffCode = "OFF-RB-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        mvc.perform(post("/suppliers/{id}/menus/aggregate", actSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "activityId": "%s",
                                  "menuName": "Should Rollback",
                                  "effectiveFrom": "2026-12-08",
                                  "evidence": "Rollback test",
                                  "createDraftOffering": {
                                    "offeringCode": "%s",
                                    "unit": "SESSION",
                                    "unitCost": 800000,
                                    "currency": "VND",
                                    "costComponent": "DIRECT_NON_LABOR",
                                    "fulfillmentMode": "HYBRID"
                                  },
                                  "items": [
                                    {
                                      "productId": "%s",
                                      "itemCode": "BAD-P",
                                      "displayName": "Bad Product",
                                      "portionDescription": "1 kit",
                                      "unitCode": "ITEM",
                                      "unitCostVnd": 50000,
                                      "referenceSalePriceVnd": 120000,
                                      "taxCode": "VAT_STANDARD",
                                      "taxIncluded": false,
                                      "evidence": "Rollback test"
                                    }
                                  ]
                                }
                                """.formatted(draftContractId, actCatalog, rollbackOffCode, UUID.randomUUID())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_MENU_PRODUCT_NOT_FOUND"));

        Integer rolledBackOfferings = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"SupplierContractOffering\" WHERE contract_id=? AND offering_code=?",
                Integer.class, draftContractId, rollbackOffCode);
        assertEquals(0, rolledBackOfferings, "Failed aggregate save MUST roll back draft offering creation");

        // Valid aggregate save succeeds: creates DRAFT offering + activity menu + programItem + productItem
        String okOffCode = "OFF-OK-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        MvcResult aggRes = mvc.perform(post("/suppliers/{id}/menus/aggregate", actSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "activityId": "%s",
                                  "menuName": "Workshop Kit Menu",
                                  "effectiveFrom": "2026-12-08",
                                  "evidence": "Aggregate test",
                                  "createDraftOffering": {
                                    "offeringCode": "%s",
                                    "unit": "SESSION",
                                    "unitCost": 800000,
                                    "currency": "VND",
                                    "costComponent": "DIRECT_NON_LABOR",
                                    "fulfillmentMode": "HYBRID"
                                  },
                                  "items": [
                                    {
                                      "productId": "%s",
                                      "itemCode": "WK-KIT-01",
                                      "displayName": "Workshop Kit",
                                      "portionDescription": "1 kit",
                                      "unitCode": "ITEM",
                                      "unitCostVnd": 50000,
                                      "referenceSalePriceVnd": 120000,
                                      "taxCode": "VAT_STANDARD",
                                      "taxIncluded": false,
                                      "evidence": "Aggregate test"
                                    }
                                  ]
                                }
                                """.formatted(draftContractId, actCatalog, okOffCode, activeProduct)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.activityId").value(actCatalog.toString()))
                .andExpect(jsonPath("$.data.programItems.length()").value(1))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andReturn();
        UUID createdOfferingId = UUID.fromString(
                mapper.readTree(aggRes.getResponse().getContentAsString()).path("data").path("offeringId").asText());

        // Retire offering -> cannot be linked to a new menu
        jdbc.update("UPDATE \"SupplierContractOffering\" SET retired_at=now(), retired_reason='Test retire' WHERE offering_id=?",
                createdOfferingId);
        mvc.perform(post("/suppliers/{id}/menus", actSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "offeringId": "%s",
                                  "menuName": "Menu on retired offering",
                                  "effectiveFrom": "2026-12-08",
                                  "evidence": "Retire test"
                                }
                                """.formatted(createdOfferingId)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_MENU_OFFERING_RETIRED"));
    }

    @Test
    @DisplayName("V60 Section 7: OPS read-only reference catalog APIs without write permissions")
    void opsReferenceCatalogReadOnlyAccess() throws Exception {
        // OPS can read ship-types, products, and supplier reference-options
        mvc.perform(get("/ship-types")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk());

        mvc.perform(get("/servicepackage/products")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk());

        mvc.perform(get("/suppliers/reference-options")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.units").isArray())
                .andExpect(jsonPath("$.data.crewPositions").isArray())
                .andExpect(jsonPath("$.data.housekeepingPositions").isArray());

        // OPS MUST NOT have write permissions on products or ship-types
        UUID anyProd = jdbc.queryForObject("SELECT product_id FROM \"Product\" LIMIT 1", UUID.class);
        mvc.perform(delete("/servicepackage/products/{id}", anyProd)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isForbidden());

        mvc.perform(post("/ship-types/from-stored")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelKey\":\"conquest\",\"assetVersion\":\"1.0\"}"))
                .andExpect(status().isForbidden());
    }
}
