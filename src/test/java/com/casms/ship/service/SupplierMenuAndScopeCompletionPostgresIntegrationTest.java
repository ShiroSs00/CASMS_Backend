package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private CruiseWorkHandoffService handoffs;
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

    @Test
    @DisplayName("SUP-R01 & SUP-R04: Insurance ESTIMATE readiness, expired contract exclusion & retired workforce offering guard")
    void supR01_and_supR04_readinessAndRetiredWorkforce() throws Exception {
        // 1. Insurance supplier with valid ESTIMATE plan -> insurancePlanCount >= 1, operationalReady = true
        UUID insSup = jdbc.queryForObject("""
                SELECT DISTINCT p.supplier_id
                FROM "InsuranceReferencePlan" p
                JOIN "Supplier" s ON s.supplier_id=p.supplier_id
                WHERE p.status='ESTIMATE' AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
                LIMIT 1
                """, UUID.class);
        assertNotNull(insSup);
        MvcResult insRes = mvc.perform(get("/suppliers/{id}/readiness", insSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationalReady").value(true))
                .andExpect(jsonPath("$.data.blockers").isEmpty())
                .andReturn();
        assertTrue(mapper.readTree(insRes.getResponse().getContentAsString())
                .path("data").path("insurancePlanCount").asInt() >= 1);

        // 2. Expired contract must NOT count toward activeContractCount or activeOfferingCount
        UUID expSup = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id, supplier_name, contact_name, supplier_type, status, verification_status, engagement_type, created_at, updated_at)
                VALUES (?, ?, 'QA', 'TOUR_OPERATOR', 'ACTIVE', 'VERIFIED', 'SHORT_TERM', now(), now())
                """, expSup, "ExpTour-" + expSup.toString().substring(0, 6));
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, 'SHORE_TOUR')", expSup);
        UUID expCtr = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContract" (contract_id, supplier_id, contract_code, engagement_type, status, valid_from, valid_to, terms, signed_on, document_ref, created_by)
                VALUES (?, ?, ?, 'SHORT_TERM', 'ACTIVE', DATE '2020-01-01', DATE '2020-12-31', 'Expired', DATE '2020-01-01', 'DOC-EXP', ?)
                """, expCtr, expSup, "EXP-" + expCtr.toString().substring(0, 6), opsUser.getUserId());
        UUID anyExc = jdbc.queryForObject(
                "SELECT shore_excursion_id FROM \"ShoreExcursion\" WHERE cruise_stop_id IS NULL AND source_excursion_id IS NULL LIMIT 1",
                UUID.class);
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (offering_id, contract_id, offering_code, excursion_id, unit, unit_cost, currency, cost_component)
                VALUES (gen_random_uuid(), ?, ?, ?, 'PERSON_TRIP', 500000, 'VND', 'DIRECT_NON_LABOR')
                """, expCtr, "OFF-EXP-" + expCtr.toString().substring(0, 6), anyExc);

        mvc.perform(get("/suppliers/{id}/readiness", expSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeContractCount").value(0))
                .andExpect(jsonPath("$.data.activeOfferingCount").value(0))
                .andExpect(jsonPath("$.data.operationalReady").value(false));

        // 3. Retired workforce offering cannot be linked to a new workforce team
        UUID crewSup = jdbc.queryForObject("""
                SELECT k.supplier_id FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                JOIN "SupplierCapability" c ON c.supplier_id=k.supplier_id AND c.capability='CREW_SUPPLY'
                WHERE o.workforce_position IS NOT NULL AND o.retired_at IS NULL
                LIMIT 1
                """, UUID.class);
        UUID crewCtr = jdbc.queryForObject(
                "SELECT contract_id FROM \"SupplierContract\" WHERE supplier_id=? LIMIT 1", UUID.class, crewSup);
        UUID retiredWfOff = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (
                    offering_id, contract_id, offering_code, workforce_position, unit, unit_cost, currency,
                    cost_component, retired_at, retired_reason
                ) VALUES (?, ?, ?, 'CAPTAIN', 'TEAM_DAY', 4000000, 'VND', 'ALL_IN', now(), 'Retired WF test')
                """, retiredWfOff, crewCtr, "RET-WF-" + retiredWfOff.toString().substring(0, 6));

        mvc.perform(post("/suppliers/{id}/workforce-teams", crewSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "teamCode": "TM-RET-%s",
                                  "teamName": "Retired Offering Team",
                                  "teamType": "SHIP_CREW",
                                  "offeringId": "%s",
                                  "trafficScope": "DOMESTIC",
                                  "minPassengers": 10,
                                  "maxPassengers": 100,
                                  "minTripDays": 1,
                                  "maxTripDays": 5,
                                  "plannedHeadcount": 1,
                                  "roleCounts": {"CAPTAIN": 1},
                                  "pricingUnit": "TEAM_DAY",
                                  "referenceUnitCostVnd": 4000000,
                                  "evidence": "Retired WF offering guard test"
                                }
                                """.formatted(retiredWfOff.toString().substring(0, 6), retiredWfOff)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("WORKFORCE_OFFERING_RETIRED"));
    }

    @Test
    @DisplayName("SUP-R03 & SUP-R08: Multi-service/product aggregate save, reuse without duplicate, invalid unit rollback, cross-contract rejection & GET supply-catalog")
    void supR03_and_supR08_multiOfferingAggregateAndSupplyCatalog() throws Exception {
        UUID svcSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                JOIN "SupplierCapability" c ON c.supplier_id=s.supplier_id AND c.capability='ONBOARD_SERVICE'
                WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED'
                LIMIT 1
                """, UUID.class);
        var svcs = jdbc.queryForList("SELECT service_id FROM \"Service\" WHERE status='ACTIVE' ORDER BY service_code LIMIT 2", UUID.class);
        var prods = jdbc.queryForList("SELECT product_id FROM \"Product\" WHERE status='ACTIVE' ORDER BY product_code LIMIT 2", UUID.class);
        assertEquals(2, svcs.size());
        assertEquals(2, prods.size());

        // Create 2 DRAFT contracts for svcSup
        UUID ctr1 = createDraftContract(svcSup, "CTR-SC1-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
        UUID ctr2 = createDraftContract(svcSup, "CTR-SC2-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());

        // 1. Invalid unit in aggregate save -> 422 SUPPLIER_OFFERING_UNIT_INVALID & full rollback
        String badCode = "OFF-BADU-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        mvc.perform(post("/suppliers/{id}/menus/aggregate", svcSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "serviceId": "%s",
                                  "menuName": "Bad Unit Menu",
                                  "effectiveFrom": "2026-12-08",
                                  "evidence": "Invalid unit test",
                                  "createDraftOffering": {
                                    "offeringCode": "%s",
                                    "unit": "BOGUS_UNIT_XYZ",
                                    "unitCost": 300000,
                                    "currency": "VND",
                                    "costComponent": "DIRECT_NON_LABOR",
                                    "fulfillmentMode": "HYBRID"
                                  }
                                }
                                """.formatted(ctr1, svcs.get(0), badCode)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_OFFERING_UNIT_INVALID"));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"SupplierContractOffering\" WHERE contract_id=? AND offering_code=?",
                Integer.class, ctr1, badCode));

        // 2. Multi-service + multi-product aggregate save in ONE call (creates 2 DRAFT offerings + menu + 2 programItems + 2 productItems)
        String aggPayload = """
                {
                  "contractId": "%s",
                  "serviceId": "%s",
                  "menuName": "Unified Supply Catalog Test",
                  "effectiveFrom": "2026-12-08",
                  "effectiveTo": "2029-12-31",
                  "evidence": "SUP-R08 multi-offering test",
                  "programItems": [
                    {
                      "serviceId": "%s",
                      "unit": "SESSION",
                      "unitCost": 450000,
                      "currency": "VND",
                      "maxQuantity": 20,
                      "costComponent": "DIRECT_NON_LABOR",
                      "fulfillmentMode": "HYBRID",
                      "sortOrder": 0
                    },
                    {
                      "serviceId": "%s",
                      "unit": "SESSION",
                      "unitCost": 650000,
                      "currency": "VND",
                      "maxQuantity": 15,
                      "costComponent": "DIRECT_NON_LABOR",
                      "fulfillmentMode": "SERVICE_ONLY",
                      "sortOrder": 1
                    }
                  ],
                  "items": [
                    {
                      "productId": "%s",
                      "itemCode": "SC-P1",
                      "displayName": "Product 1",
                      "portionDescription": "1 unit",
                      "unitCode": "ITEM",
                      "unitCostVnd": 40000,
                      "referenceSalePriceVnd": 90000,
                      "taxCode": "VAT_STANDARD",
                      "taxIncluded": false,
                      "evidence": "SUP-R08 test"
                    },
                    {
                      "productId": "%s",
                      "itemCode": "SC-P2",
                      "displayName": "Product 2",
                      "portionDescription": "1 unit",
                      "unitCode": "ITEM",
                      "unitCostVnd": 60000,
                      "referenceSalePriceVnd": 130000,
                      "taxCode": "VAT_STANDARD",
                      "taxIncluded": false,
                      "evidence": "SUP-R08 test"
                    }
                  ]
                }
                """.formatted(ctr1, svcs.get(0), svcs.get(0), svcs.get(1), prods.get(0), prods.get(1));

        UUID aggIdemKey = UUID.randomUUID();
        MvcResult r1 = mvc.perform(post("/suppliers/{id}/menus/aggregate", svcSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .header("Idempotency-Key", aggIdemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(aggPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.programItems.length()").value(2))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andReturn();
        UUID menuId1 = UUID.fromString(mapper.readTree(r1.getResponse().getContentAsString()).path("data").path("menuId").asText());
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"SupplierContractOffering\" WHERE contract_id=? AND retired_at IS NULL",
                Integer.class, ctr1));

        // 3a. Retry aggregate with SAME Idempotency-Key + SAME payload -> replays identical menuId, 0 duplicate menus/offerings/products!
        MvcResult r1Retry = mvc.perform(post("/suppliers/{id}/menus/aggregate", svcSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .header("Idempotency-Key", aggIdemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(aggPayload))
                .andExpect(status().isCreated())
                .andReturn();
        assertEquals(menuId1.toString(),
                mapper.readTree(r1Retry.getResponse().getContentAsString()).path("data").path("menuId").asText());

        // 3b. Same Idempotency-Key + DIFFERENT payload -> 409 IDEMPOTENCY_CONFLICT
        mvc.perform(post("/suppliers/{id}/menus/aggregate", svcSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .header("Idempotency-Key", aggIdemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(aggPayload.replace("Unified Supply Catalog Test", "Different Menu Name")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));

        // 3c. Same scope offering with DIFFERENT unitCost -> 409 SUPPLIER_OFFERING_COMMERCIAL_CONFLICT (never silently reused!)
        mvc.perform(post("/suppliers/{id}/menus/aggregate", svcSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(aggPayload.replace("450000", "999000")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_OFFERING_COMMERCIAL_CONFLICT"));

        // 4. Unified GET /suppliers/{id}/supply-catalog?contractId=ctr1 returns exactly 2 services and 2 products (no duplicates!)
        mvc.perform(get("/suppliers/{id}/supply-catalog", svcSup)
                        .param("contractId", ctr1.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.services.length()").value(2))
                .andExpect(jsonPath("$.data.products.length()").value(2));

        // 5. Linking program offering from a DIFFERENT contract (ctr2) into ctr1 menu -> 422 SUPPLIER_MENU_PROGRAM_CONTRACT_MISMATCH
        UUID offCtr2 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (offering_id, contract_id, offering_code, service_id, unit, unit_cost, currency, cost_component, fulfillment_mode)
                VALUES (?, ?, ?, ?, 'SESSION', 500000, 'VND', 'DIRECT_NON_LABOR', 'SERVICE_ONLY')
                """, offCtr2, ctr2, "OFF-C2-" + offCtr2.toString().substring(0, 6), svcs.get(1));

        UUID primaryOffCtr1 = jdbc.queryForObject(
                "SELECT offering_id FROM \"SupplierMenu\" WHERE menu_id=?", UUID.class, menuId1);
        mvc.perform(post("/suppliers/{id}/menus/aggregate", svcSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "offeringId": "%s",
                                  "menuName": "Cross Contract Invalid",
                                  "effectiveFrom": "2026-12-08",
                                  "evidence": "Cross contract test",
                                  "programItems": [
                                    {"offeringId": "%s", "sortOrder": 0},
                                    {"offeringId": "%s", "sortOrder": 1}
                                  ]
                                }
                                """.formatted(ctr1, primaryOffCtr1, primaryOffCtr1, offCtr2)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_MENU_PROGRAM_CONTRACT_MISMATCH"));
    }

    @Test
    @DisplayName("SUP-R02: Unified activity menu validation (expired menu, stale revision 409, null allowPlanningEstimate, price reason, negative stock)")
    void supR02_unifiedActivityMenuValidation() throws Exception {
        // Pick a V60 ACTIVE activity product menu + its offering/supplier/activity
        var row = jdbc.queryForMap("""
                SELECT m.menu_id, m.version, m.supplier_id, m.offering_id, m.activity_id,
                       i.menu_item_id, i.reference_sale_price_vnd
                FROM "SupplierMenu" m
                JOIN "SupplierMenuItem" i ON i.menu_id=m.menu_id AND i.enabled
                JOIN "SupplierContractOffering" o ON o.offering_id=m.offering_id AND o.retired_at IS NULL
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id AND k.status='ACTIVE'
                WHERE m.activity_id IS NOT NULL AND m.status='ACTIVE'
                LIMIT 1
                """);
        UUID menuId = (UUID) row.get("menu_id");
        long menuVer = ((Number) row.get("version")).longValue();
        UUID offeringId = (UUID) row.get("offering_id");
        UUID catActId = (UUID) row.get("activity_id");
        UUID menuItemId = (UUID) row.get("menu_item_id");
        BigDecimal refPrice = (BigDecimal) row.get("reference_sale_price_vnd");

        // Create a DRAFT cruise with ASM handoff and an activity occurrence for catActId
        User crm = createUser("supr2_crm", Role.CRUISE_MANAGER);
        User asm = createUser("supr2_asm", Role.ACTIVITY_SERVICE_MANAGER);
        String asmTok = jwt.generateToken(asm.getUsername(), asm.getUserId());

        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Port port = new Port();
        port.setPortCode("S2-" + tag); port.setPortName("Port " + tag);
        port.setCountryCode("VN"); port.setTimeZoneId("Asia/Ho_Chi_Minh"); port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Ship ship = new Ship();
        ship.setShipCode("SS2-" + tag); ship.setShipName("Ship S2 " + tag);
        ship.setStatus(ShipStatus.READY); ship.setTotalCapacity(100); ship.setTotalDecks(1);
        ship.setCreatedByShipManagerId(opsUser.getUserId());
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck(); deck.setShip(ship); deck.setDeckNumber(1); deck.setDeckName("Main");
        deck = deckRepository.saveAndFlush(deck);
        Cabin cabin = new Cabin(); cabin.setShip(ship); cabin.setDeck(deck); cabin.setCabinNumber("S2-" + tag);
        cabin.setCabinType(CabinType.INTERIOR); cabin.setCapacity(2); cabin.setStatus(CabinStatus.AVAILABLE);
        cabinRepository.saveAndFlush(cabin);

        UUID modelId = UUID.randomUUID();
        jdbc.update("INSERT INTO \"ShipModel\" (ship_model_id, ship_id, version, file_uri, file_format, status) VALUES (?, ?, '1.0', 's3://s2/m.glb', 'GLB', 'READY')", modelId, ship.getShipId());
        UUID areaId = UUID.randomUUID();
        jdbc.update("INSERT INTO \"ShipModelObject\" (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, area_usage) VALUES (?, ?, ?, 'Workshop Area', 'FACILITY', ?, 'ACTIVITY_SPACE')", areaId, modelId, "wk_" + tag, deck.getDeckId());

        Instant dep = Instant.now().plus(20, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(2, ChronoUnit.DAYS);
        Cruise cruise = new Cruise();
        cruise.setShip(ship); cruise.setCruiseCode("S2-" + tag); cruise.setCruiseName("Cruise S2 " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS); cruise.setDeparturePort(port); cruise.setReturnPort(port);
        cruise.setDepartureDatetime(dep); cruise.setReturnDatetime(ret); cruise.setStatus(CruiseStatus.DRAFT);
        cruise = cruiseRepository.saveAndFlush(cruise);
        UUID cruiseId = cruise.getCruiseId();

        UUID tripId = jdbc.queryForObject("INSERT INTO \"Trip\" (trip_code, name, duration_days, duration_nights, trip_type) VALUES (?, 'T', 2, 1, 'ROUND_TRIP') RETURNING trip_id", UUID.class, "TS2-" + tag);
        UUID verId = jdbc.queryForObject("INSERT INTO \"TripScheduleVersion\" (trip_id, version_number, status) VALUES (?, 1, 'PUBLISHED') RETURNING version_id", UUID.class, tripId);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=?, operating_budget_vnd=50000000, source_trip_id=?, source_version_id=?, itinerary_mode='CUSTOM' WHERE cruise_id=?",
                crm.getUserId(), tripId, verId, cruiseId);
        jdbc.update("INSERT INTO \"CruiseStaff\" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at) VALUES (gen_random_uuid(), ?, ?, 'ACTIVITY_SERVICE_MANAGER', 'ACTIVE', now())",
                cruiseId, asm.getUserId());

        CasmsPrincipal crmP = new CasmsPrincipal(crm, rolePermissionRepository);
        CasmsPrincipal asmP = new CasmsPrincipal(asm, rolePermissionRepository);
        handoffs.send(cruiseId, CruiseWorkHandoffService.Group.ASM, "Setup", crmP);
        long hRev = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        handoffs.respond(cruiseId, CruiseWorkHandoffService.Group.ASM, CruiseWorkHandoffService.Action.ACCEPT, hRev, null, asmP);

        UUID actOccId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "OnboardActivity" (
                    onboard_activity_id, cruise_id, source_activity_id, activity_code, activity_name, category,
                    description, area_object_id, start_time, end_time, price, currency_code,
                    catalog_entry, internal_guidance_allowed, internal_guidance_source, status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'Occ Workshop', 'CULTURAL', 'Desc', ?, ?, ?, 300000, 'VND', false, false, false, 'PLANNED', now(), now())
                """, actOccId, cruiseId, catActId, "AO-" + tag, areaId,
                Timestamp.from(dep.plus(3, ChronoUnit.HOURS)), Timestamp.from(dep.plus(5, ChronoUnit.HOURS)));

        // Select external activity offering
        MvcResult selRes = mvc.perform(post("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", cruiseId, actOccId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"offeringId\":\"" + offeringId + "\",\"quantity\":1}"))
                .andExpect(status().isCreated()).andReturn();
        UUID assignId = UUID.fromString(mapper.readTree(selRes.getResponse().getContentAsString()).path("data").path("assignmentId").asText());

        // GET menu-options returns the active menu
        MvcResult optRes = mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/menu-options", cruiseId, actOccId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.menus").isNotEmpty())
                .andReturn();
        long assignRev = mapper.readTree(optRes.getResponse().getContentAsString()).path("data").path("assignmentRevision").asLong();

        // 1. Stale expectedAssignmentRevision -> 409 MENU_ASSIGNMENT_REVISION_STALE
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/menu", cruiseId, actOccId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "assignmentId": "%s",
                                  "menuId": "%s",
                                  "expectedMenuVersion": %d,
                                  "expectedAssignmentRevision": %d,
                                  "items": [{"menuItemId": "%s", "proposedSaleAmountVnd": %s, "plannedQuantity": 5, "stockLimit": 10}]
                                }
                                """.formatted(assignId, menuId, menuVer, assignRev + 99, menuItemId, refPrice.toPlainString())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MENU_ASSIGNMENT_REVISION_STALE"));

        // 2. Changed sale price without proposedSaleReason -> 422 MENU_ITEM_PRICE_REASON_REQUIRED
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/menu", cruiseId, actOccId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "assignmentId": "%s",
                                  "menuId": "%s",
                                  "expectedMenuVersion": %d,
                                  "expectedAssignmentRevision": %d,
                                  "items": [{"menuItemId": "%s", "proposedSaleAmountVnd": %s, "plannedQuantity": 5, "stockLimit": 10}]
                                }
                                """.formatted(assignId, menuId, menuVer, assignRev, menuItemId, refPrice.add(new BigDecimal("10000")).toPlainString())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MENU_ITEM_PRICE_REASON_REQUIRED"));

        // 3. Negative stockLimit -> 422 MENU_ITEM_STOCK_INVALID
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/menu", cruiseId, actOccId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "assignmentId": "%s",
                                  "menuId": "%s",
                                  "expectedMenuVersion": %d,
                                  "expectedAssignmentRevision": %d,
                                  "items": [{"menuItemId": "%s", "proposedSaleAmountVnd": %s, "plannedQuantity": 5, "stockLimit": -1}]
                                }
                                """.formatted(assignId, menuId, menuVer, assignRev, menuItemId, refPrice.toPlainString())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MENU_ITEM_STOCK_INVALID"));

        // 4. Omitted allowPlanningEstimate (null) -> NO 500 NPE, succeeds cleanly!
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/menu", cruiseId, actOccId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "assignmentId": "%s",
                                  "menuId": "%s",
                                  "expectedMenuVersion": %d,
                                  "expectedAssignmentRevision": %d,
                                  "items": [{"menuItemId": "%s", "proposedSaleAmountVnd": %s, "plannedQuantity": 5, "stockLimit": 10}]
                                }
                                """.formatted(assignId, menuId, menuVer, assignRev, menuItemId, refPrice.toPlainString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));

        // 5. Expired activity menu -> excluded from GET menu-options AND rejected on PUT menu
        java.sql.Date origEffTo = jdbc.queryForObject("SELECT effective_to FROM \"SupplierMenu\" WHERE menu_id=?", java.sql.Date.class, menuId);
        try {
            jdbc.update("UPDATE \"SupplierMenu\" SET effective_to = DATE '2026-12-09' WHERE menu_id=?", menuId);
            mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/menu-options", cruiseId, actOccId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmTok))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.menus").isEmpty());

            mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/menu", cruiseId, actOccId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmTok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "assignmentId": "%s",
                                      "menuId": "%s",
                                      "expectedMenuVersion": %d,
                                      "expectedAssignmentRevision": %d,
                                      "items": [{"menuItemId": "%s", "proposedSaleAmountVnd": %s, "plannedQuantity": 5, "stockLimit": 10}]
                                    }
                                    """.formatted(assignId, menuId, menuVer, assignRev + 1, menuItemId, refPrice.toPlainString())))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("MENU_EFFECTIVE_DATES_INVALID"));
        } finally {
            jdbc.update("UPDATE \"SupplierMenu\" SET effective_to = ? WHERE menu_id=?", origEffTo, menuId);
        }
    }


    @Test
    @DisplayName("TASK 1, 2.4, 3: Supplier CRUD (contact edit, DRAFT contract/offering CRUD, retire, station, deleteUnused 409), header-only menu readiness & Finance scope")
    void task1_crud_headerOnlyReadiness_and_financeScope() throws Exception {
        // 1. Finance scope check on GET /readiness and GET /supply-catalog
        User finUser = createUser("fin_scope", Role.FINANCE_OFFICER);
        String finToken = jwt.generateToken(finUser.getUsername(), finUser.getUserId());

        UUID nonInsSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                JOIN "SupplierCapability" c ON c.supplier_id=s.supplier_id AND c.capability='SHORE_TOUR'
                WHERE NOT EXISTS (SELECT 1 FROM "SupplierCapability" c2 WHERE c2.supplier_id=s.supplier_id AND c2.capability='INSURANCE')
                LIMIT 1
                """, UUID.class);
        UUID insSup = jdbc.queryForObject("""
                SELECT DISTINCT p.supplier_id FROM "InsuranceReferencePlan" p
                JOIN "Supplier" s ON s.supplier_id=p.supplier_id
                WHERE p.status='ESTIMATE' AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
                LIMIT 1
                """, UUID.class);

        // Finance CANNOT access non-insurance supplier readiness or supply-catalog (403)
        mvc.perform(get("/suppliers/{id}/readiness", nonInsSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/suppliers/{id}/supply-catalog", nonInsSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isForbidden());
        // Finance CAN access eligible insurance supplier readiness (200)
        mvc.perform(get("/suppliers/{id}/readiness", insSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationalReady").value(true));

        // 2. Delete supplier with references -> 409 SUPPLIER_IN_USE
        mvc.perform(delete("/suppliers/{id}", nonInsSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_IN_USE"));

        // 3. Contact-only edit preserves ACTIVE/VERIFIED; identity change downgrades to PENDING & clears verificationNotes
        UUID supId = UUID.randomUUID();
        String supName = "CrudSup-" + supId.toString().substring(0, 6);
        jdbc.update("""
                INSERT INTO "Supplier" (
                    supplier_id, supplier_name, contact_name, contact_email, contact_phone,
                    supplier_type, status, verification_status, verification_notes, engagement_type, created_at, updated_at
                ) VALUES (?, ?, 'Old Contact', 'old@internal.example', '0241111111',
                    'CATERING', 'ACTIVE', 'VERIFIED', 'Old verified note', 'SHORT_TERM', now(), now())
                """, supId, supName);
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, 'ONBOARD_SERVICE')", supId);

        // Contact-only update -> stays ACTIVE & VERIFIED
        mvc.perform(put("/suppliers/{id}", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "supplierName": "%s",
                                  "supplierType": "CATERING",
                                  "contactName": "New Contact",
                                  "contactEmail": "new@internal.example",
                                  "contactPhone": "0242222222"
                                }
                                """.formatted(supName)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.verificationStatus").value("VERIFIED"));

        // 4. DRAFT contract CRUD (create -> update -> create DRAFT offering -> update -> retire -> delete offering -> delete contract)
        UUID svcId = jdbc.queryForObject("SELECT service_id FROM \"Service\" WHERE status='ACTIVE' LIMIT 1", UUID.class);
        UUID ctrId = createDraftContract(supId, "CRUD-C1-" + supId.toString().substring(0, 6));

        mvc.perform(put("/suppliers/{id}/contracts/{cid}", supId, ctrId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "CRUD-C1-UPD-%s",
                                  "engagementType": "LONG_TERM",
                                  "validFrom": "2026-12-08",
                                  "validTo": "2029-12-31",
                                  "terms": "Updated draft terms"
                                }
                                """.formatted(supId.toString().substring(0, 6))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.engagementType").value("LONG_TERM"));

        MvcResult offRes = mvc.perform(post("/suppliers/{id}/contracts/{cid}/offerings", supId, ctrId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "CRUD-O1-%s",
                                  "serviceId": "%s",
                                  "unit": "SESSION",
                                  "unitCost": 250000,
                                  "currency": "VND",
                                  "maxQuantity": 10,
                                  "costComponent": "DIRECT_NON_LABOR",
                                  "fulfillmentMode": "HYBRID"
                                }
                                """.formatted(supId.toString().substring(0, 6), svcId)))
                .andExpect(status().isCreated()).andReturn();
        UUID offId = UUID.fromString(mapper.readTree(offRes.getResponse().getContentAsString()).path("data").path("offeringId").asText());

        // Update DRAFT offering
        mvc.perform(put("/suppliers/{id}/contracts/{cid}/offerings/{oid}", supId, ctrId, offId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "CRUD-O1-%s",
                                  "serviceId": "%s",
                                  "unit": "SESSION",
                                  "unitCost": 350000,
                                  "currency": "VND",
                                  "maxQuantity": 15,
                                  "costComponent": "DIRECT_NON_LABOR",
                                  "fulfillmentMode": "HYBRID"
                                }
                                """.formatted(supId.toString().substring(0, 6), svcId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unitCost").value(350000));

        // Station create & remove (DELETE /stations/{shipId})
        java.util.List<java.util.Map<String, Object>> posRow = jdbc.queryForList("""
                SELECT ship_id, area_object_id AS area_id, terminal_id
                FROM "PosTerminal"
                WHERE ship_id IS NOT NULL AND area_object_id IS NOT NULL
                LIMIT 1
                """);
        if (!posRow.isEmpty()) {
            UUID stShipId = (UUID) posRow.get(0).get("ship_id");
            UUID stAreaId = (UUID) posRow.get(0).get("area_id");
            UUID stTermId = (UUID) posRow.get(0).get("terminal_id");
            jdbc.update("""
                    INSERT INTO "SupplierServiceStation" (station_id, offering_id, ship_id, area_id, terminal_id, active, revision, created_at, updated_at)
                    VALUES (gen_random_uuid(), ?, ?, ?, ?, true, 1, now(), now())
                    """, offId, stShipId, stAreaId, stTermId);
            mvc.perform(delete("/suppliers/{id}/contracts/{cid}/offerings/{oid}/stations/{shipId}", supId, ctrId, offId, stShipId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                    .andExpect(status().isNoContent());
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM \"SupplierServiceStation\" WHERE offering_id=? AND ship_id=?",
                    Integer.class, offId, stShipId));
        }

        // Retire offering
        mvc.perform(post("/suppliers/{id}/contracts/{cid}/offerings/{oid}/retire", supId, ctrId, offId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"No longer offered\"}"))
                .andExpect(status().isOk());
        assertNotNull(jdbc.queryForObject(
                "SELECT retired_at FROM \"SupplierContractOffering\" WHERE offering_id=?",
                Object.class, offId));

        // Delete unused DRAFT offering & DRAFT contract
        mvc.perform(delete("/suppliers/{id}/contracts/{cid}/offerings/{oid}", supId, ctrId, offId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/suppliers/{id}/contracts/{cid}", supId, ctrId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isNoContent());

        // 5. Readiness MUST NOT mark supplier ready when active MENU_ONLY offering only has a header-only menu (0 items)
        UUID actCtr = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContract" (contract_id, supplier_id, contract_code, engagement_type, status, valid_from, valid_to, terms, signed_on, document_ref, created_by)
                VALUES (?, ?, ?, 'SHORT_TERM', 'ACTIVE', DATE '2026-12-08', DATE '2029-12-31', 'Active', DATE '2026-12-08', 'DOC-H', ?)
                """, actCtr, supId, "ACT-H-" + supId.toString().substring(0, 6), opsUser.getUserId());
        UUID menuOnlyOff = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (offering_id, contract_id, offering_code, service_id, unit, unit_cost, currency, cost_component, fulfillment_mode)
                VALUES (?, ?, ?, ?, 'ITEM', 50000, 'VND', 'DIRECT_NON_LABOR', 'MENU_ONLY')
                """, menuOnlyOff, actCtr, "OFF-H-" + supId.toString().substring(0, 6), svcId);
        // Insert header-only ACTIVE menu (0 SupplierMenuItem rows!)
        jdbc.update("""
                INSERT INTO "SupplierMenu" (menu_id, supplier_id, offering_id, service_id, menu_code, menu_name, version, status, effective_from, effective_to, evidence)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, 'Header Only Menu', 1, 'ACTIVE', DATE '2026-12-08', DATE '2029-12-31', 'Header only test')
                """, supId, menuOnlyOff, svcId, "HDR-" + supId.toString().substring(0, 6));

        mvc.perform(get("/suppliers/{id}/readiness", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationalReady").value(false))
                .andExpect(jsonPath("$.data.missingMenuOfferingCount").value(1));

        // 6. Identity change downgrades VERIFIED -> PENDING and clears stale verificationNotes
        mvc.perform(put("/suppliers/{id}", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "supplierName": "%s-RENAMED",
                                  "supplierType": "CATERING",
                                  "contactName": "New Contact",
                                  "contactEmail": "new@internal.example",
                                  "contactPhone": "0242222222"
                                }
                                """.formatted(supName)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.verificationStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.verificationNotes").isEmpty());
    }

    @Test
    @DisplayName("Final Regression: Unified offering validation, DRAFT edit impact guards, multi-context isolation & unified aggregate lifecycle")
    void finalRegression_validation_draftImpactGuards_multiContext_and_unifiedLifecycle() throws Exception {
        UUID supId = UUID.randomUUID();
        String tag = supId.toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO "Supplier" (
                    supplier_id, supplier_name, contact_name, contact_email, contact_phone,
                    supplier_type, status, verification_status, engagement_type, created_at, updated_at
                ) VALUES (?, ?, 'Reg Ops', 'reg@internal.example', '0243333333',
                    'CATERING', 'ACTIVE', 'VERIFIED', 'LONG_TERM', now(), now())
                """, supId, "RegSup-" + tag);
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, 'ONBOARD_SERVICE'), (?, 'CREW_SUPPLY')", supId, supId);

        java.util.List<UUID> svcs = jdbc.queryForList("SELECT service_id FROM \"Service\" WHERE status='ACTIVE' ORDER BY service_code LIMIT 2", UUID.class);
        UUID prodId = jdbc.queryForObject("SELECT product_id FROM \"Product\" WHERE status='ACTIVE' LIMIT 1", UUID.class);
        UUID ctrId = createDraftContract(supId, "REG-C1-" + tag);

        // 1. Unified validation: invalid workforcePosition -> 422 SUPPLIER_OFFERING_WORKFORCE_POSITION_INVALID
        mvc.perform(post("/suppliers/{id}/contracts/{cid}/offerings", supId, ctrId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REG-WP-BAD",
                                  "workforcePosition": "BOGUS_POS",
                                  "unit": "DAY",
                                  "unitCost": 500000,
                                  "currency": "VND",
                                  "costComponent": "ALL_IN"
                                }
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_OFFERING_WORKFORCE_POSITION_INVALID"));

        // Create valid HYBRID offering on svc[0]
        MvcResult oRes = mvc.perform(post("/suppliers/{id}/contracts/{cid}/offerings", supId, ctrId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REG-O1-%s",
                                  "serviceId": "%s",
                                  "unit": "SESSION",
                                  "unitCost": 300000,
                                  "currency": "VND",
                                  "maxQuantity": 20,
                                  "costComponent": "DIRECT_NON_LABOR",
                                  "fulfillmentMode": "HYBRID"
                                }
                                """.formatted(tag, svcs.get(0))))
                .andExpect(status().isCreated()).andReturn();
        UUID offId = UUID.fromString(mapper.readTree(oRes.getResponse().getContentAsString()).path("data").path("offeringId").asText());

        // 1b. updateDraftOffering validates catalog definition & areaId without shipId
        mvc.perform(put("/suppliers/{id}/contracts/{cid}/offerings/{oid}", supId, ctrId, offId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REG-O1-%s",
                                  "serviceId": "%s",
                                  "unit": "SESSION",
                                  "unitCost": 300000,
                                  "currency": "VND",
                                  "costComponent": "DIRECT_NON_LABOR",
                                  "fulfillmentMode": "HYBRID"
                                }
                                """.formatted(tag, UUID.randomUUID())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_OFFERING_CATALOG_NOT_FOUND"));

        mvc.perform(put("/suppliers/{id}/contracts/{cid}/offerings/{oid}", supId, ctrId, offId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REG-O1-%s",
                                  "serviceId": "%s",
                                  "areaId": "%s",
                                  "unit": "SESSION",
                                  "unitCost": 300000,
                                  "currency": "VND",
                                  "costComponent": "DIRECT_NON_LABOR",
                                  "fulfillmentMode": "HYBRID"
                                }
                                """.formatted(tag, svcs.get(0), UUID.randomUUID())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_OFFERING_AREA_INVALID"));

        // 1c. Aggregate also enforces same catalog validation
        mvc.perform(post("/suppliers/{id}/menus/aggregate", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "serviceId": "%s",
                                  "menuName": "Bad Catalog Aggregate",
                                  "effectiveFrom": "2026-12-08",
                                  "effectiveTo": "2028-12-31",
                                  "evidence": "Reg test",
                                  "createDraftOffering": {
                                    "offeringCode": "REG-BAD-AGG",
                                    "unit": "SESSION",
                                    "unitCost": 100000,
                                    "currency": "VND",
                                    "costComponent": "DIRECT_NON_LABOR",
                                    "fulfillmentMode": "HYBRID"
                                  }
                                }
                                """.formatted(ctrId, UUID.randomUUID())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_OFFERING_CATALOG_NOT_FOUND"));

        // 2. Unified aggregate CREATE -> READ -> impact guards on DRAFT contract & offering
        MvcResult aggCreate = mvc.perform(post("/suppliers/{id}/menus/aggregate", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "offeringId": "%s",
                                  "menuName": "Unified Reg Menu v1",
                                  "effectiveFrom": "2026-12-08",
                                  "effectiveTo": "2028-12-31",
                                  "evidence": "Unified lifecycle test",
                                  "programItems": [{"offeringId": "%s", "sortOrder": 0}],
                                  "items": [{
                                    "productId": "%s",
                                    "itemCode": "REG-P1",
                                    "displayName": "Reg Product 1",
                                    "portionDescription": "1 unit",
                                    "unitCode": "ITEM",
                                    "unitCostVnd": 30000,
                                    "referenceSalePriceVnd": 70000,
                                    "taxCode": "VAT_STANDARD",
                                    "taxIncluded": false,
                                    "evidence": "Reg test"
                                  }]
                                }
                                """.formatted(ctrId, offId, offId, prodId)))
                .andExpect(status().isCreated()).andReturn();
        UUID menuId = UUID.fromString(mapper.readTree(aggCreate.getResponse().getContentAsString()).path("data").path("menuId").asText());
        long menuVer = mapper.readTree(aggCreate.getResponse().getContentAsString()).path("data").path("version").asLong();

        // 2a. Shrink DRAFT contract dates outside linked menu window -> 409 SUPPLIER_CONTRACT_DATES_CONFLICT_WITH_MENUS
        mvc.perform(put("/suppliers/{id}/contracts/{cid}", supId, ctrId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REG-C1-%s",
                                  "engagementType": "LONG_TERM",
                                  "validFrom": "2027-06-01",
                                  "validTo": "2027-12-31",
                                  "terms": "Shrunk dates"
                                }
                                """.formatted(tag)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_CONTRACT_DATES_CONFLICT_WITH_MENUS"));

        // 2b. Change DRAFT offering target while referenced by menu -> 409 SUPPLIER_OFFERING_TARGET_IMMUTABLE_WHEN_REFERENCED
        mvc.perform(put("/suppliers/{id}/contracts/{cid}/offerings/{oid}", supId, ctrId, offId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REG-O1-%s",
                                  "serviceId": "%s",
                                  "unit": "SESSION",
                                  "unitCost": 300000,
                                  "currency": "VND",
                                  "costComponent": "DIRECT_NON_LABOR",
                                  "fulfillmentMode": "HYBRID"
                                }
                                """.formatted(tag, svcs.get(1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_OFFERING_TARGET_IMMUTABLE_WHEN_REFERENCED"));

        // 2c. Switch DRAFT offering to SERVICE_ONLY while menu has products -> 409 SUPPLIER_OFFERING_MODE_CONFLICT_WITH_MENU_ITEMS
        mvc.perform(put("/suppliers/{id}/contracts/{cid}/offerings/{oid}", supId, ctrId, offId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "REG-O1-%s",
                                  "serviceId": "%s",
                                  "unit": "SESSION",
                                  "unitCost": 300000,
                                  "currency": "VND",
                                  "costComponent": "DIRECT_NON_LABOR",
                                  "fulfillmentMode": "SERVICE_ONLY"
                                }
                                """.formatted(tag, svcs.get(0))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_OFFERING_MODE_CONFLICT_WITH_MENU_ITEMS"));

        // 3. Multi-context isolation: cannot attach HYBRID offering of svc[1] into menu of svc[0] -> 422 SUPPLIER_MENU_PROGRAM_CONTEXT_CONFLICT
        mvc.perform(post("/suppliers/{id}/menus/aggregate", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "menuId": "%s",
                                  "expectedVersion": %d,
                                  "contractId": "%s",
                                  "offeringId": "%s",
                                  "menuName": "Cross Context Hybrid",
                                  "effectiveFrom": "2026-12-08",
                                  "effectiveTo": "2028-12-31",
                                  "evidence": "Invalid context test",
                                  "programItems": [
                                    {"offeringId": "%s", "sortOrder": 0},
                                    {
                                      "serviceId": "%s",
                                      "offeringCode": "REG-HYB-S2-%s",
                                      "unit": "SESSION",
                                      "unitCost": 400000,
                                      "currency": "VND",
                                      "costComponent": "DIRECT_NON_LABOR",
                                      "fulfillmentMode": "HYBRID",
                                      "sortOrder": 1
                                    }
                                  ]
                                }
                                """.formatted(menuId, menuVer, ctrId, offId, offId, svcs.get(1), tag)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_MENU_PROGRAM_CONTEXT_CONFLICT"));

        // 4. Unified aggregate UPDATE & RETIRE + supply-catalog readback
        mvc.perform(post("/suppliers/{id}/menus/aggregate", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "menuId": "%s",
                                  "expectedVersion": %d,
                                  "contractId": "%s",
                                  "offeringId": "%s",
                                  "menuName": "Unified Reg Menu Updated",
                                  "effectiveFrom": "2026-12-08",
                                  "effectiveTo": "2028-12-31",
                                  "evidence": "Updated via aggregate"
                                }
                                """.formatted(menuId, menuVer, ctrId, offId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.menuName").value("Unified Reg Menu Updated"));

        mvc.perform(get("/suppliers/{id}/supply-catalog", supId)
                        .param("contractId", ctrId.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.products.length()").value(1));

        // Retire via aggregate (retire: true) -> menu becomes RETIRED and disappears from supply-catalog products
        mvc.perform(post("/suppliers/{id}/menus/aggregate", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "menuId": "%s",
                                  "expectedVersion": %d,
                                  "retire": true
                                }
                                """.formatted(menuId, menuVer)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("RETIRED"));

        mvc.perform(get("/suppliers/{id}/supply-catalog", supId)
                        .param("contractId", ctrId.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.products.length()").value(0));
    }

    @Test
    @DisplayName("Classification 409 Fix: keep caps, change engagement, add/remove unused, DRAFT/expired/cruise-assignment blockers, exclusivity & rollback")
    void classification409_lifecycle_blockers_exclusivity_and_rollback() throws Exception {
        // 1. Existing SHORE_TOUR supplier (e.g. 365Aplus Travel): keep SHORE_TOUR & change engagementType SHORT_TERM -> LONG_TERM -> 200 OK
        UUID s365 = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                JOIN "SupplierCapability" c ON c.supplier_id=s.supplier_id AND c.capability='SHORE_TOUR'
                WHERE EXISTS (
                    SELECT 1 FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                    WHERE k.supplier_id=s.supplier_id AND k.status='ACTIVE' AND o.excursion_id IS NOT NULL AND o.retired_at IS NULL
                )
                LIMIT 1
                """, UUID.class);
        String origEng = jdbc.queryForObject("SELECT engagement_type FROM \"Supplier\" WHERE supplier_id=?", String.class, s365);
        String flippedEng = "SHORT_TERM".equals(origEng) ? "LONG_TERM" : "SHORT_TERM";

        // 1a. Keep capability, change engagementType -> 200 OK
        mvc.perform(put("/suppliers/{id}/classification", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "engagementType": "%s",
                                  "capabilities": ["SHORE_TOUR"]
                                }
                                """.formatted(flippedEng)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.engagementType").value(flippedEng));

        // 1b. Add capability within same group (SERVICE_ACTIVITY: SHORE_TOUR + ONBOARD_SERVICE) -> 200 OK
        mvc.perform(put("/suppliers/{id}/classification", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "engagementType": "%s",
                                  "capabilities": ["SHORE_TOUR", "ONBOARD_SERVICE"]
                                }
                                """.formatted(origEng)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.capabilities.length()").value(2));

        // 1c. Remove unused capability (ONBOARD_SERVICE) -> 200 OK
        mvc.perform(put("/suppliers/{id}/classification", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "engagementType": "%s",
                                  "capabilities": ["SHORE_TOUR"]
                                }
                                """.formatted(origEng)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.capabilities.length()").value(1));

        // 1d. Removing active SHORE_TOUR returns structured 409 SUPPLIER_CAPABILITY_IN_USE + rollback of engagementType
        mvc.perform(put("/suppliers/{id}/classification", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "engagementType": "%s",
                                  "capabilities": ["ONBOARD_SERVICE"]
                                }
                                """.formatted(flippedEng)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_CAPABILITY_IN_USE"))
                .andExpect(jsonPath("$.details.blockedCapabilities[0]").value("SHORE_TOUR"))
                .andExpect(jsonPath("$.details.blockers[0].entityType").value("CONTRACT_OFFERING"))
                .andExpect(jsonPath("$.details.blockers[0].category").value("ACTIVE_EFFECTIVE"))
                .andExpect(jsonPath("$.details.blockers[0].recommendedAction").isNotEmpty());
        // Verify full rollback: engagement_type & SHORE_TOUR unchanged
        assertEquals(origEng, jdbc.queryForObject("SELECT engagement_type FROM \"Supplier\" WHERE supplier_id=?", String.class, s365));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM \"SupplierCapability\" WHERE supplier_id=? AND capability='SHORE_TOUR'", Integer.class, s365));

        // 2. Exclusivity policy: mixing SERVICE_ACTIVITY + STAFFING -> 422 SUPPLIER_CAPABILITY_GROUP_CONFLICT
        mvc.perform(put("/suppliers/{id}/classification", s365)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "engagementType": "SHORT_TERM",
                                  "capabilities": ["SHORE_TOUR", "CREW_SUPPLY"]
                                }
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_CAPABILITY_GROUP_CONFLICT"));

        // 3. Dedicated supplier for DRAFT offering, EXPIRED contract & ACTIVE CruiseSupplyAssignment tests
        UUID supId = UUID.randomUUID();
        String tag = supId.toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO "Supplier" (
                    supplier_id, supplier_name, contact_name, contact_email, contact_phone,
                    supplier_type, status, verification_status, engagement_type, created_at, updated_at
                ) VALUES (?, ?, 'Cls Ops', 'cls@internal.example', '0244444444',
                    'CATERING', 'ACTIVE', 'VERIFIED', 'SHORT_TERM', now(), now())
                """, supId, "ClsSup-" + tag);
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, 'ONBOARD_SERVICE'), (?, 'ONBOARD_ACTIVITY')", supId, supId);
        UUID svcId = jdbc.queryForObject("SELECT service_id FROM \"Service\" WHERE status='ACTIVE' LIMIT 1", UUID.class);

        // 3a. DRAFT offering blocks removal with category=DRAFT_UNUSED & rollback verified
        UUID draftCtr = createDraftContract(supId, "CLS-D-" + tag);
        UUID draftOff = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (offering_id, contract_id, offering_code, service_id, unit, unit_cost, currency, cost_component, fulfillment_mode)
                VALUES (?, ?, ?, ?, 'SESSION', 200000, 'VND', 'DIRECT_NON_LABOR', 'SERVICE_ONLY')
                """, draftOff, draftCtr, "CLS-OD-" + tag, svcId);

        mvc.perform(put("/suppliers/{id}/classification", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "engagementType": "LONG_TERM",
                                  "capabilities": ["ONBOARD_ACTIVITY"]
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_CAPABILITY_IN_USE"))
                .andExpect(jsonPath("$.details.blockers[0].entityType").value("CONTRACT_OFFERING"))
                .andExpect(jsonPath("$.details.blockers[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.details.blockers[0].category").value("DRAFT_UNUSED"));
        assertEquals("SHORT_TERM", jdbc.queryForObject("SELECT engagement_type FROM \"Supplier\" WHERE supplier_id=?", String.class, supId));

        // 3b. Remove DRAFT offering & add EXPIRED contract offering -> historical expired contract MUST NOT block removal!
        jdbc.update("DELETE FROM \"SupplierContractOffering\" WHERE offering_id=?", draftOff);
        UUID expCtr = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContract" (contract_id, supplier_id, contract_code, engagement_type, status, valid_from, valid_to, terms, signed_on, document_ref, created_by)
                VALUES (?, ?, ?, 'SHORT_TERM', 'EXPIRED', DATE '2020-01-01', DATE '2021-12-31', 'Expired', DATE '2020-01-01', 'EXP-DOC', ?)
                """, expCtr, supId, "CLS-EXP-" + tag, opsUser.getUserId());
        UUID expOff = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (offering_id, contract_id, offering_code, service_id, unit, unit_cost, currency, cost_component, fulfillment_mode)
                VALUES (?, ?, ?, ?, 'SESSION', 200000, 'VND', 'DIRECT_NON_LABOR', 'SERVICE_ONLY')
                """, expOff, expCtr, "CLS-OEXP-" + tag, svcId);

        mvc.perform(put("/suppliers/{id}/classification", supId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "engagementType": "LONG_TERM",
                                  "capabilities": ["ONBOARD_ACTIVITY"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.engagementType").value("LONG_TERM"))
                .andExpect(jsonPath("$.data.capabilities.length()").value(1));

        // 3c. Re-add ONBOARD_SERVICE, attach active CruiseSupplyAssignment on DRAFT cruise -> blocks removal with CRUISE_ASSIGNMENT
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, 'ONBOARD_SERVICE')", supId);
        UUID draftCruise = jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE status='DRAFT' LIMIT 1", UUID.class)
                .stream().findFirst().orElse(null);
        if (draftCruise != null) {
            jdbc.update("""
                    INSERT INTO "CruiseSupplyAssignment" (assignment_id, cruise_id, service_id, source_type, supplier_id, offering_id, quantity, unit_cost_snapshot, currency, unit_snapshot, cost_component_snapshot, status)
                    VALUES (gen_random_uuid(), ?, ?, 'OUTSOURCED', ?, ?, 1, 200000, 'VND', 'SESSION', 'DIRECT_NON_LABOR', 'DRAFT')
                    """, draftCruise, svcId, supId, expOff);
            mvc.perform(put("/suppliers/{id}/classification", supId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "engagementType": "LONG_TERM",
                                      "capabilities": ["ONBOARD_ACTIVITY"]
                                    }
                                    """))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SUPPLIER_CAPABILITY_IN_USE"))
                    .andExpect(jsonPath("$.details.blockers[0].entityType").value("CRUISE_ASSIGNMENT"))
                    .andExpect(jsonPath("$.details.blockers[0].category").value("ACTIVE_ASSIGNMENT"));
        }
    }

    private User createUser(String prefix, Role... roles) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(uniq);
        u.setEmail(uniq + "@casms.local");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(Set.of(roles));
        return userRepository.saveAndFlush(u);
    }

    private UUID createDraftContract(UUID supplierId, String code) throws Exception {
        MvcResult res = mvc.perform(post("/suppliers/{id}/contracts", supplierId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "%s",
                                  "engagementType": "SHORT_TERM",
                                  "validFrom": "2026-12-08",
                                  "validTo": "2029-12-31",
                                  "terms": "Draft contract"
                                }
                                """.formatted(code)))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(mapper.readTree(res.getResponse().getContentAsString()).path("data").path("contractId").asText());
    }
}
