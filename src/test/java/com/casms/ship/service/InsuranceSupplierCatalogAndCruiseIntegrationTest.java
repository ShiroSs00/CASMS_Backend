package com.casms.ship.service;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
class InsuranceSupplierCatalogAndCruiseIntegrationTest {

    @DynamicPropertySource
    static void postgresProps(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv("CASMS_TEST_POSTGRES_URL"));
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("CASMS_TEST_POSTGRES_USERNAME", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("CASMS_TEST_POSTGRES_PASSWORD", "12345"));
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        r.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        r.add("spring.flyway.enabled", () -> "true");
        r.add("spring.flyway.locations", () -> "classpath:db/migration");
        r.add("spring.flyway.validate-on-migrate", () -> "false");
        r.add("jwt.secret", () -> "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired UserRepository userRepository;
    @Autowired RolePermissionRepository rolePermissionRepository;
    @Autowired PortRepository portRepository;
    @Autowired ShipRepository shipRepository;
    @Autowired DeckRepository deckRepository;
    @Autowired CabinRepository cabinRepository;
    @Autowired CruiseRepository cruiseRepository;
    @Autowired CruiseWorkHandoffService handoffs;

    private User opsUser;
    private String opsToken;
    private User finUser;
    private String finToken;

    @BeforeEach
    void setup() {
        opsUser = createUser("ins_ops", Role.OPERATIONS_MANAGER);
        opsToken = jwt.generateToken(opsUser.getUsername(), opsUser.getUserId());
        finUser = createUser("ins_fin", Role.FINANCE_OFFICER);
        finToken = jwt.generateToken(finUser.getUsername(), finUser.getUserId());
    }

    @Test
    @DisplayName("Insurance CRUD, OPS/Finance RBAC, pure INSURANCE contract block & 3-group readiness")
    void insuranceCrud_rbac_contractBlock_and_readiness() throws Exception {
        UUID insSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
                  AND NOT EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability<>'INSURANCE')
                ORDER BY s.supplier_name LIMIT 1
                """, UUID.class);
        UUID svcSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='ONBOARD_SERVICE')
                  AND NOT EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
                ORDER BY s.supplier_name LIMIT 1
                """, UUID.class);
        UUID staffSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability IN ('CREW_SUPPLY','HOUSEKEEPING_CREW'))
                ORDER BY s.supplier_name LIMIT 1
                """, UUID.class);

        // 1. V62 seeded 12 plans per pure insurance supplier
        mvc.perform(get("/suppliers/{id}/insurance-plans", insSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()", greaterThanOrEqualTo(12)));

        // 2. Finance CANNOT call OPS insurance-plans CRUD (403)
        mvc.perform(get("/suppliers/{id}/insurance-plans", insSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isForbidden());

        // 3. Non-INSURANCE supplier rejected on insurance-plans (422)
        mvc.perform(get("/suppliers/{id}/insurance-plans", svcSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSURANCE_SUPPLIER_INELIGIBLE"));

        // 4. Pure INSURANCE supplier CANNOT create standard supply contract (422)
        mvc.perform(post("/suppliers/{id}/contracts", insSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "INS-CTR-NO",
                                  "engagementType": "SHORT_TERM",
                                  "validFrom": "2026-12-08",
                                  "validTo": "2028-12-31",
                                  "terms": "Should fail"
                                }
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSURANCE_SUPPLIER_CONTRACT_NOT_APPLICABLE"));

        // 5. OPS CRUD: create -> duplicate 409 -> detail -> update -> stale revision 409 -> deleteUnused 204
        String code = "QA_INS_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String createBody = """
                {
                  "planCode": "%s",
                  "nameVi": "Gói kiểm thử nội địa",
                  "nameEn": "Domestic QA Plan",
                  "scope": "DOMESTIC",
                  "riskLevel": "LOW",
                  "coverageKind": "BASELINE",
                  "premiumPerPersonDayVnd": 35000,
                  "targetSumInsuredVnd": 200000000,
                  "effectiveFrom": "2026-01-01",
                  "effectiveTo": "2029-12-31",
                  "coverageNote": "Bảo hiểm y tế và tai nạn nội địa.",
                  "exclusions": "Không bao gồm hành vi cố ý."
                }
                """.formatted(code);
        mvc.perform(post("/suppliers/{id}/insurance-plans", insSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.planCode").value(code))
                .andExpect(jsonPath("$.data.status").value("ESTIMATE"))
                .andExpect(jsonPath("$.data.revision").value(1));

        // Duplicate code -> 409
        mvc.perform(post("/suppliers/{id}/insurance-plans", insSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSURANCE_PLAN_CODE_EXISTS"));

        // Update with valid expectedRevision=1 -> revision=2
        String updBody = createBody.replace("35000", "42000")
                .replace("\"exclusions\":", "\"expectedRevision\": 1, \"exclusions\":");
        mvc.perform(put("/suppliers/{id}/insurance-plans/{code}", insSup, code)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(2));

        // Stale revision=1 -> 409
        mvc.perform(put("/suppliers/{id}/insurance-plans/{code}", insSup, code)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSURANCE_PLAN_REVISION_STALE"));

        // Delete unused -> 204
        mvc.perform(delete("/suppliers/{id}/insurance-plans/{code}", insSup, code)
                        .param("expectedRevision", "2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isNoContent());

        // 6. Three-group readiness checks
        mvc.perform(get("/suppliers/{id}/readiness", insSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.supplierGroup").value("INSURANCE"))
                .andExpect(jsonPath("$.data.operationalReady").value(true))
                .andExpect(jsonPath("$.data.insurancePlanCount", greaterThanOrEqualTo(12)))
                .andExpect(jsonPath("$.data.applicableActions", hasItem("INSURANCE_PLANS")))
                .andExpect(jsonPath("$.data.applicableActions", not(hasItem("CONTRACTS"))));

        mvc.perform(get("/suppliers/{id}/readiness", staffSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.supplierGroup").value("STAFFING"))
                .andExpect(jsonPath("$.data.applicableActions", hasItem("WORKFORCE_TEAMS")))
                .andExpect(jsonPath("$.data.applicableActions", not(hasItem("INSURANCE_PLANS"))));

        mvc.perform(get("/suppliers/{id}/readiness", svcSup)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.supplierGroup").value("SERVICE_ACTIVITY"))
                .andExpect(jsonPath("$.data.applicableActions", not(hasItem("WORKFORCE_TEAMS"))))
                .andExpect(jsonPath("$.data.applicableActions", not(hasItem("INSURANCE_PLANS"))));
    }

    @Test
    @DisplayName("Cruise Insurance: plan-options, BASELINE confirm, OPTIONAL_ADDON lifecycle, price tamper 409, plan retire preserves snapshot")
    void cruiseInsurance_planOptions_baseline_optionalAddon_and_snapshotProtection() throws Exception {
        UUID insSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
                  AND NOT EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability<>'INSURANCE')
                ORDER BY s.supplier_name LIMIT 1
                """, UUID.class);

        // Setup DRAFT DOMESTIC cruise with completed ASM handoff and assigned Finance Officer
        User crm = createUser("ins_crm", Role.CRUISE_MANAGER);
        User asm = createUser("ins_asm", Role.ACTIVITY_SERVICE_MANAGER);
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        Port port = new Port();
        port.setPortCode("IP-" + tag); port.setPortName("Port " + tag);
        port.setCountryCode("VN"); port.setTimeZoneId("Asia/Ho_Chi_Minh"); port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Ship ship = new Ship();
        ship.setShipCode("IS-" + tag); ship.setShipName("Ship " + tag);
        ship.setStatus(ShipStatus.READY); ship.setTotalCapacity(100); ship.setTotalDecks(1);
        ship.setCreatedByShipManagerId(opsUser.getUserId());
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck(); deck.setShip(ship); deck.setDeckNumber(1); deck.setDeckName("Main");
        deck = deckRepository.saveAndFlush(deck);
        Cabin cabin = new Cabin(); cabin.setShip(ship); cabin.setDeck(deck); cabin.setCabinNumber("IC-" + tag);
        cabin.setCabinType(CabinType.INTERIOR); cabin.setCapacity(2); cabin.setStatus(CabinStatus.AVAILABLE);
        cabinRepository.saveAndFlush(cabin);

        Instant dep = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(3, ChronoUnit.DAYS);
        Cruise cruise = new Cruise();
        cruise.setShip(ship); cruise.setCruiseCode("IC-" + tag); cruise.setCruiseName("Cruise " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS); cruise.setDeparturePort(port); cruise.setReturnPort(port);
        cruise.setDepartureDatetime(dep); cruise.setReturnDatetime(ret); cruise.setStatus(CruiseStatus.DRAFT);
        cruise = cruiseRepository.saveAndFlush(cruise);
        UUID cruiseId = cruise.getCruiseId();

        UUID tripId = jdbc.queryForObject("INSERT INTO \"Trip\" (trip_code, name, duration_days, duration_nights, trip_type) VALUES (?, 'T', 3, 2, 'ROUND_TRIP') RETURNING trip_id", UUID.class, "IT-" + tag);
        UUID verId = jdbc.queryForObject("INSERT INTO \"TripScheduleVersion\" (trip_id, version_number, status) VALUES (?, 1, 'PUBLISHED') RETURNING version_id", UUID.class, tripId);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=?, planned_scope='DOMESTIC', operating_budget_vnd=50000000, source_trip_id=?, source_version_id=?, itinerary_mode='CUSTOM' WHERE cruise_id=?",
                crm.getUserId(), tripId, verId, cruiseId);
        jdbc.update("INSERT INTO \"CruiseStaff\" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at) VALUES (gen_random_uuid(), ?, ?, 'ACTIVITY_SERVICE_MANAGER', 'ACTIVE', now()), (gen_random_uuid(), ?, ?, 'FINANCE_OFFICER', 'ACTIVE', now())",
                cruiseId, asm.getUserId(), cruiseId, finUser.getUserId());

        CasmsPrincipal crmP = new CasmsPrincipal(crm, rolePermissionRepository);
        CasmsPrincipal asmP = new CasmsPrincipal(asm, rolePermissionRepository);
        handoffs.send(cruiseId, CruiseWorkHandoffService.Group.ASM, "Setup", crmP);
        long hRev = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        handoffs.respond(cruiseId, CruiseWorkHandoffService.Group.ASM, CruiseWorkHandoffService.Action.ACCEPT, hRev, null, asmP);
        long hRev2 = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        handoffs.respond(cruiseId, CruiseWorkHandoffService.Group.ASM, CruiseWorkHandoffService.Action.COMPLETE, hRev2, "Done", asmP);

        // 1. Unassigned Finance & OPS cannot call GET /plan-options (403)
        User otherFin = createUser("ins_fin2", Role.FINANCE_OFFICER);
        String otherFinTok = jwt.generateToken(otherFin.getUsername(), otherFin.getUserId());
        mvc.perform(get("/cruise-plans/{c}/insurance/plan-options", cruiseId)
                        .param("supplierId", insSup.toString())
                        .param("coverageKind", "BASELINE")
                        .param("riskLevel", "MEDIUM")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherFinTok))
                .andExpect(status().isForbidden());
        mvc.perform(get("/cruise-plans/{c}/insurance/plan-options", cruiseId)
                        .param("supplierId", insSup.toString())
                        .param("coverageKind", "BASELINE")
                        .param("riskLevel", "MEDIUM")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isForbidden());

        // 2. OPTIONAL_ADDON options blocked before BASELINE confirmed (409 INSURANCE_BASELINE_REQUIRED)
        mvc.perform(get("/cruise-plans/{c}/insurance/plan-options", cruiseId)
                        .param("supplierId", insSup.toString())
                        .param("coverageKind", "OPTIONAL_ADDON")
                        .param("riskLevel", "MEDIUM")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSURANCE_BASELINE_REQUIRED"));

        // 3. Assigned Finance fetches BASELINE plan options (DOMESTIC, MEDIUM)
        MvcResult optRes = mvc.perform(get("/cruise-plans/{c}/insurance/plan-options", cruiseId)
                        .param("supplierId", insSup.toString())
                        .param("coverageKind", "BASELINE")
                        .param("riskLevel", "MEDIUM")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isNotEmpty())
                .andReturn();
        JsonNode basePlan = mapper.readTree(optRes.getResponse().getContentAsString()).path("data").get(0);
        String basePlanCode = basePlan.path("planCode").asText();
        int basePlanRev = basePlan.path("revision").asInt();
        BigDecimal basePlanPremium = basePlan.path("premiumPerPersonDayVnd").decimalValue();

        // Read current fingerprint
        MvcResult curRes = mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk()).andReturn();
        String fp = mapper.readTree(curRes.getResponse().getContentAsString()).path("data").path("programFingerprint").asText();

        OffsetDateTime vf = dep.minus(1, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC);
        OffsetDateTime vt = ret.plus(1, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC);

        // 4. Client tampering with premium -> 409 INSURANCE_PLAN_TERMS_CHANGED
        mvc.perform(put("/cruise-plans/{c}/insurance/baseline", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedFingerprint": "%s",
                                  "expectedRevision": 0,
                                  "supplierId": "%s",
                                  "planCode": "%s",
                                  "expectedPlanRevision": %d,
                                  "riskLevel": "MEDIUM",
                                  "assessmentNote": "Tamper test",
                                  "premiumPerPersonDayVnd": 1,
                                  "validFrom": "%s",
                                  "validTo": "%s",
                                  "policyReference": "POL-TAMPER"
                                }
                                """.formatted(fp, insSup, basePlanCode, basePlanRev, vf, vt)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSURANCE_PLAN_TERMS_CHANGED"));

        // 4b. D04: Without a V3 PENDING_FINANCE StaffingRequest (even though ASM is COMPLETED), confirm MUST be blocked (409 INSURANCE_PROGRAM_NOT_READY)
        mvc.perform(put("/cruise-plans/{c}/insurance/baseline", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedFingerprint": "%s",
                                  "expectedRevision": 0,
                                  "supplierId": "%s",
                                  "planCode": "%s",
                                  "expectedPlanRevision": %d,
                                  "riskLevel": "MEDIUM",
                                  "assessmentNote": "Should be blocked without V3 PENDING_FINANCE",
                                  "validFrom": "%s",
                                  "validTo": "%s",
                                  "policyReference": "POL-NO-WF"
                                }
                                """.formatted(fp, insSup, basePlanCode, basePlanRev, vf, vt)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSURANCE_PROGRAM_NOT_READY"));

        // Create active V3 PENDING_FINANCE StaffingRequest so baseline confirm transitions PENDING_FINANCE -> PENDING_SHIP_REVIEW
        UUID wfReqId = jdbc.queryForObject("""
                INSERT INTO "StaffingRequest"
                    (cruise_id, schedule_revision, requested_by, status, ship_review_workflow, asm_program_workflow, workflow_version, hr_before_ship)
                VALUES (?, 1, ?, 'PENDING_FINANCE', true, true, 'V3', false)
                RETURNING request_id
                """, UUID.class, cruiseId, crm.getUserId());

        // 5. Valid BASELINE confirm (no need to resend price/terms -> server snapshots from catalog & advances workflow!)
        mvc.perform(put("/cruise-plans/{c}/insurance/baseline", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedFingerprint": "%s",
                                  "expectedRevision": 0,
                                  "supplierId": "%s",
                                  "planCode": "%s",
                                  "expectedPlanRevision": %d,
                                  "riskLevel": "MEDIUM",
                                  "assessmentNote": "Confirmed baseline from catalog",
                                  "validFrom": "%s",
                                  "validTo": "%s",
                                  "policyReference": "POL-BASE-001"
                                }
                                """.formatted(fp, insSup, basePlanCode, basePlanRev, vf, vt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current").value(true))
                .andExpect(jsonPath("$.data.planCode").value(basePlanCode))
                .andExpect(jsonPath("$.data.premiumPerPersonDayVnd").value(basePlanPremium.doubleValue()))
                .andExpect(jsonPath("$.data.context.staffingRequestId").value(wfReqId.toString()))
                .andExpect(jsonPath("$.data.context.workflowStatus").value("PENDING_SHIP_REVIEW"))
                .andExpect(jsonPath("$.data.context.workflowRevision").value(1))
                .andExpect(jsonPath("$.data.capabilities.canConfirmBaseline").value(false))
                .andExpect(jsonPath("$.data.capabilities.canCreateOptionalAddon").value(true));

        // 6. Referenced master plan CANNOT be deleted (409 INSURANCE_PLAN_IN_USE) or updated (409 INSURANCE_PLAN_IMMUTABLE), CAN be retired while cruise snapshot stays intact
        mvc.perform(delete("/suppliers/{id}/insurance-plans/{code}", insSup, basePlanCode)
                        .param("expectedRevision", String.valueOf(basePlanRev))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSURANCE_PLAN_IN_USE"));

        mvc.perform(post("/suppliers/{id}/insurance-plans/{code}/retire", insSup, basePlanCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + basePlanRev + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RETIRED"));

        // Confirmed cruise selection snapshot is preserved after master plan retirement!
        mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planCode").value(basePlanCode))
                .andExpect(jsonPath("$.data.current").value(true));

        // 7. OPTIONAL_ADDON: wrong risk -> 422; matching risk -> 200 -> create -> update -> retire
        mvc.perform(get("/cruise-plans/{c}/insurance/plan-options", cruiseId)
                        .param("supplierId", insSup.toString())
                        .param("coverageKind", "OPTIONAL_ADDON")
                        .param("riskLevel", "LOW")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSURANCE_OPTIONAL_RISK_MISMATCH"));

        MvcResult addonOptRes = mvc.perform(get("/cruise-plans/{c}/insurance/plan-options", cruiseId)
                        .param("supplierId", insSup.toString())
                        .param("coverageKind", "OPTIONAL_ADDON")
                        .param("riskLevel", "MEDIUM")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isNotEmpty())
                .andReturn();
        JsonNode addonPlan = mapper.readTree(addonOptRes.getResponse().getContentAsString()).path("data").get(0);
        String addonCode = addonPlan.path("planCode").asText();
        int addonRev = addonPlan.path("revision").asInt();

        MvcResult createdAddon = mvc.perform(post("/cruise-plans/{c}/insurance/optional-addons", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "supplierId": "%s",
                                  "planCode": "%s",
                                  "expectedPlanRevision": %d,
                                  "validFrom": "%s",
                                  "validTo": "%s",
                                  "policyReference": "POL-ADDON-001"
                                }
                                """.formatted(insSup, addonCode, addonRev, vf, vt)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.planCode").value(addonCode))
                .andReturn();
        UUID selId = UUID.fromString(mapper.readTree(createdAddon.getResponse().getContentAsString()).path("data").path("selectionId").asText());
        int selRev = mapper.readTree(createdAddon.getResponse().getContentAsString()).path("data").path("revision").asInt();

        MvcResult updatedAddon = mvc.perform(put("/cruise-plans/{c}/insurance/optional-addons/{sid}", cruiseId, selId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": %d,
                                  "supplierId": "%s",
                                  "planCode": "%s",
                                  "expectedPlanRevision": %d,
                                  "validFrom": "%s",
                                  "validTo": "%s",
                                  "policyReference": "POL-ADDON-002"
                                }
                                """.formatted(selRev, insSup, addonCode, addonRev, vf, vt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.policyReference").value("POL-ADDON-002"))
                .andReturn();
        UUID newSelId = UUID.fromString(mapper.readTree(updatedAddon.getResponse().getContentAsString()).path("data").path("selectionId").asText());
        int newSelRev = mapper.readTree(updatedAddon.getResponse().getContentAsString()).path("data").path("revision").asInt();

        mvc.perform(post("/cruise-plans/{c}/insurance/optional-addons/{sid}/retire", cruiseId, newSelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + newSelRev + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUPERSEDED"));

        // 8. Historical baseline with plan_code = NULL still reads back cleanly
        jdbc.update("UPDATE \"CruiseInsuranceSelection\" SET plan_code=NULL WHERE cruise_id=? AND coverage_kind='BASELINE'", cruiseId);
        mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current").value(true))
                .andExpect(jsonPath("$.data.planCode").isEmpty());

        // Restore retired seeded plan so sibling tests see the full 12-plan baseline regardless of execution order
        jdbc.update("UPDATE \"InsuranceReferencePlan\" SET status='ESTIMATE' WHERE plan_code=?", basePlanCode);
    }

    @Test
    @DisplayName("D04: Finance insurance inbox, cruise context, capabilities, workflow readback, revocation & CRM/OPS read")
    void d04_financeInbox_cruiseContext_capabilities_workflowReadback_and_scopeGuards() throws Exception {
        UUID insSup = jdbc.queryForObject("""
                SELECT s.supplier_id FROM "Supplier" s
                WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
                  AND NOT EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability<>'INSURANCE')
                ORDER BY s.supplier_name LIMIT 1
                """, UUID.class);

        User crm = createUser("d04_crm", Role.CRUISE_MANAGER);
        String crmToken = jwt.generateToken(crm.getUsername(), crm.getUserId());
        User asm = createUser("d04_asm", Role.ACTIVITY_SERVICE_MANAGER);
        User shipMgr = createUser("d04_ship", Role.SHIP_MANAGER);
        User otherFin = createUser("d04_fin_other", Role.FINANCE_OFFICER);
        String otherFinToken = jwt.generateToken(otherFin.getUsername(), otherFin.getUserId());
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        Port port = new Port();
        port.setPortCode("D4P-" + tag); port.setPortName("Port " + tag);
        port.setCountryCode("VN"); port.setTimeZoneId("Asia/Ho_Chi_Minh"); port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Ship ship = new Ship();
        ship.setShipCode("D4S-" + tag); ship.setShipName("Ship " + tag);
        ship.setStatus(ShipStatus.READY); ship.setTotalCapacity(80); ship.setTotalDecks(1);
        ship.setCreatedByShipManagerId(shipMgr.getUserId());
        ship = shipRepository.saveAndFlush(ship);

        Instant dep = Instant.now().plus(45, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(4, ChronoUnit.DAYS);
        Cruise cruise = new Cruise();
        cruise.setShip(ship); cruise.setCruiseCode("D4C-" + tag); cruise.setCruiseName("D04 Cruise " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS); cruise.setDeparturePort(port); cruise.setReturnPort(port);
        cruise.setDepartureDatetime(dep); cruise.setReturnDatetime(ret); cruise.setStatus(CruiseStatus.DRAFT);
        cruise = cruiseRepository.saveAndFlush(cruise);
        UUID cruiseId = cruise.getCruiseId();

        // Second cruise for cross-cruise optional selection check
        Cruise otherCruise = new Cruise();
        otherCruise.setShip(ship); otherCruise.setCruiseCode("D4O-" + tag); otherCruise.setCruiseName("Other Cruise " + tag);
        otherCruise.setCruiseType(CruiseCruiseType.MULTI_DAYS); otherCruise.setDeparturePort(port); otherCruise.setReturnPort(port);
        otherCruise.setDepartureDatetime(dep); otherCruise.setReturnDatetime(ret); otherCruise.setStatus(CruiseStatus.DRAFT);
        otherCruise = cruiseRepository.saveAndFlush(otherCruise);
        UUID otherCruiseId = otherCruise.getCruiseId();

        UUID tripId = jdbc.queryForObject("INSERT INTO \"Trip\" (trip_code, name, duration_days, duration_nights, trip_type) VALUES (?, 'T', 4, 3, 'ROUND_TRIP') RETURNING trip_id", UUID.class, "D4T-" + tag);
        UUID verId = jdbc.queryForObject("INSERT INTO \"TripScheduleVersion\" (trip_id, version_number, status) VALUES (?, 1, 'PUBLISHED') RETURNING version_id", UUID.class, tripId);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=?, planned_scope='DOMESTIC', operating_budget_vnd=60000000, source_trip_id=?, source_version_id=?, itinerary_mode='CUSTOM' WHERE cruise_id=?",
                crm.getUserId(), tripId, verId, cruiseId);
        jdbc.update("""
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at) VALUES
                (gen_random_uuid(), ?, ?, 'ACTIVITY_SERVICE_MANAGER', 'ACTIVE', now()),
                (gen_random_uuid(), ?, ?, 'FINANCE_OFFICER', 'ACTIVE', now()),
                (gen_random_uuid(), ?, ?, 'SHIP_MANAGER', 'ACTIVE', now()),
                (gen_random_uuid(), ?, ?, 'OPERATIONS_MANAGER', 'ACTIVE', now()),
                (gen_random_uuid(), ?, ?, 'FINANCE_OFFICER', 'ACTIVE', now())
                """,
                cruiseId, asm.getUserId(),
                cruiseId, finUser.getUserId(),
                cruiseId, shipMgr.getUserId(),
                cruiseId, opsUser.getUserId(),
                otherCruiseId, finUser.getUserId());

        // Historical RETURNED V3 StaffingRequest -> must NOT allow baseline confirm yet (test #5) and must NOT duplicate inbox
        jdbc.update("""
                INSERT INTO "StaffingRequest"
                    (cruise_id, schedule_revision, requested_by, status, ship_review_workflow, asm_program_workflow, workflow_version, hr_before_ship)
                VALUES (?, 1, ?, 'RETURNED', true, true, 'V3', false)
                """, cruiseId, crm.getUserId());

        // ASM not yet completed -> capabilities must report canConfirmBaseline=false, INSURANCE_PROGRAM_NOT_READY
        mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.context.cruiseId").value(cruiseId.toString()))
                .andExpect(jsonPath("$.data.context.plannedScope").value("DOMESTIC"))
                .andExpect(jsonPath("$.data.context.asmHandoffStatus").isEmpty())
                .andExpect(jsonPath("$.data.context.workflowStatus").value("RETURNED"))
                .andExpect(jsonPath("$.data.capabilities.canConfirmBaseline").value(false))
                .andExpect(jsonPath("$.data.capabilities.baselineBlockers", hasItem("INSURANCE_PROGRAM_NOT_READY")))
                .andExpect(jsonPath("$.data.capabilities.canCreateOptionalAddon").value(false))
                .andExpect(jsonPath("$.data.capabilities.optionalAddonBlockers", hasItem("INSURANCE_BASELINE_REQUIRED")));

        // Complete ASM handoff + create active V3 PENDING_FINANCE StaffingRequest (now 2 StaffingRequests exist: 1 RETURNED + 1 PENDING_FINANCE)
        CasmsPrincipal crmP = new CasmsPrincipal(crm, rolePermissionRepository);
        CasmsPrincipal asmP = new CasmsPrincipal(asm, rolePermissionRepository);
        handoffs.send(cruiseId, CruiseWorkHandoffService.Group.ASM, "Setup D04", crmP);
        long hRev = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        handoffs.respond(cruiseId, CruiseWorkHandoffService.Group.ASM, CruiseWorkHandoffService.Action.ACCEPT, hRev, null, asmP);
        long hRev2 = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        handoffs.respond(cruiseId, CruiseWorkHandoffService.Group.ASM, CruiseWorkHandoffService.Action.COMPLETE, hRev2, "Done D04", asmP);

        UUID activeWfId = jdbc.queryForObject("""
                INSERT INTO "StaffingRequest"
                    (cruise_id, schedule_revision, requested_by, status, ship_review_workflow, asm_program_workflow, workflow_version, hr_before_ship)
                VALUES (?, 1, ?, 'PENDING_FINANCE', true, true, 'V3', false)
                RETURNING request_id
                """, UUID.class, cruiseId, crm.getUserId());

        // 1. Assigned Finance sees cruise ONCE in inbox with PENDING_FINANCE, canConfirmBaseline=true, no CRM/passenger/staff leakage
        MvcResult inboxRes = mvc.perform(get("/cruise-plans/insurance/inbox")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].length()").value(1))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].workflowStatus", contains("PENDING_FINANCE")))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].staffingRequestId", contains(activeWfId.toString())))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].asmHandoffStatus", contains("COMPLETED")))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].canConfirmBaseline", contains(true)))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].canCreateOptionalAddon", contains(false)))
                .andReturn();
        String inboxBody = inboxRes.getResponse().getContentAsString();
        assertFalse(inboxBody.contains("passengers"), "Inbox must not leak passenger data");
        assertFalse(inboxBody.contains("operatingBudgetVnd"), "Inbox must not leak CRM budget/dossier");

        // 2. Other Finance does NOT see cruise in inbox and gets 403 on detail; CRM/OPS cannot access Finance inbox
        mvc.perform(get("/cruise-plans/insurance/inbox")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherFinToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')]").isEmpty());
        mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherFinToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INSURANCE_READ_SCOPE_FORBIDDEN"));
        mvc.perform(get("/cruise-plans/insurance/inbox")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isForbidden());

        // 3. Finance-only still CANNOT read full CRM cruise-plan dossier
        mvc.perform(get("/cruise-plans/{c}", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isForbidden());

        // 4. Insurance detail returns context with offset timestamps, ASM status, workflowStatus & workflowRevision
        MvcResult detailBefore = mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.context.cruiseCode").value("D4C-" + tag))
                .andExpect(jsonPath("$.data.context.plannedScope").value("DOMESTIC"))
                .andExpect(jsonPath("$.data.context.cruiseStatus").value("DRAFT"))
                .andExpect(jsonPath("$.data.context.departureAt").isNotEmpty())
                .andExpect(jsonPath("$.data.context.returnAt").isNotEmpty())
                .andExpect(jsonPath("$.data.context.staffingRequestId").value(activeWfId.toString()))
                .andExpect(jsonPath("$.data.context.workflowStatus").value("PENDING_FINANCE"))
                .andExpect(jsonPath("$.data.context.workflowRevision").value(0))
                .andExpect(jsonPath("$.data.context.asmHandoffStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.data.capabilities.canConfirmBaseline").value(true))
                .andExpect(jsonPath("$.data.capabilities.baselineBlockers").isEmpty())
                .andReturn();
        String fp = mapper.readTree(detailBefore.getResponse().getContentAsString()).path("data").path("programFingerprint").asText();

        // 10. CRM coordinator and OPS assigned can still read insurance detail (with Finance-write blockers)
        mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.context.workflowStatus").value("PENDING_FINANCE"))
                .andExpect(jsonPath("$.data.capabilities.canConfirmBaseline").value(false))
                .andExpect(jsonPath("$.data.capabilities.baselineBlockers", hasItem("INSURANCE_FINANCE_SCOPE_FORBIDDEN")));
        mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.context.workflowStatus").value("PENDING_FINANCE"))
                .andExpect(jsonPath("$.data.capabilities.canConfirmBaseline").value(false));

        // 6. Confirm baseline -> transitions PENDING_FINANCE -> PENDING_SHIP_REVIEW and immediately reads back updated workflow + capabilities
        MvcResult baseOpts = mvc.perform(get("/cruise-plans/{c}/insurance/plan-options", cruiseId)
                        .param("supplierId", insSup.toString())
                        .param("coverageKind", "BASELINE")
                        .param("riskLevel", "LOW")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk()).andReturn();
        JsonNode basePlan = mapper.readTree(baseOpts.getResponse().getContentAsString()).path("data").get(0);
        OffsetDateTime vf = dep.minus(1, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC);
        OffsetDateTime vt = ret.plus(1, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC);

        mvc.perform(put("/cruise-plans/{c}/insurance/baseline", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedFingerprint": "%s",
                                  "expectedRevision": 0,
                                  "supplierId": "%s",
                                  "planCode": "%s",
                                  "expectedPlanRevision": %d,
                                  "riskLevel": "LOW",
                                  "assessmentNote": "D04 baseline confirm",
                                  "validFrom": "%s",
                                  "validTo": "%s",
                                  "policyReference": "POL-D04-BASE"
                                }
                                """.formatted(fp, insSup, basePlan.path("planCode").asText(), basePlan.path("revision").asInt(), vf, vt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current").value(true))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andExpect(jsonPath("$.data.context.workflowStatus").value("PENDING_SHIP_REVIEW"))
                .andExpect(jsonPath("$.data.context.workflowRevision").value(1))
                .andExpect(jsonPath("$.data.capabilities.canConfirmBaseline").value(false))
                .andExpect(jsonPath("$.data.capabilities.baselineBlockers", hasItem("INSURANCE_PROGRAM_NOT_READY")))
                .andExpect(jsonPath("$.data.capabilities.canCreateOptionalAddon").value(true))
                .andExpect(jsonPath("$.data.capabilities.optionalAddonBlockers").isEmpty());

        // 7. After handoff (PENDING_SHIP_REVIEW), Finance still sees cruise in inbox and can manage optional insurance
        mvc.perform(get("/cruise-plans/insurance/inbox")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].workflowStatus", contains("PENDING_SHIP_REVIEW")))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].baselineCurrent", contains(true)))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].canConfirmBaseline", contains(false)))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].canCreateOptionalAddon", contains(true)))
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')].readOnly", contains(false)));

        MvcResult optOpts = mvc.perform(get("/cruise-plans/{c}/insurance/plan-options", cruiseId)
                        .param("supplierId", insSup.toString())
                        .param("coverageKind", "OPTIONAL_ADDON")
                        .param("riskLevel", "LOW")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk()).andReturn();
        JsonNode optPlan = mapper.readTree(optOpts.getResponse().getContentAsString()).path("data").get(0);

        MvcResult createdOpt = mvc.perform(post("/cruise-plans/{c}/insurance/optional-addons", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "supplierId": "%s",
                                  "planCode": "%s",
                                  "expectedPlanRevision": %d,
                                  "validFrom": "%s",
                                  "validTo": "%s",
                                  "policyReference": "POL-D04-OPT-1"
                                }
                                """.formatted(insSup, optPlan.path("planCode").asText(), optPlan.path("revision").asInt(), vf, vt)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.canUpdate").value(true))
                .andExpect(jsonPath("$.data.canRetire").value(true))
                .andExpect(jsonPath("$.data.blockers").isEmpty())
                .andReturn();
        UUID optSelId = UUID.fromString(mapper.readTree(createdOpt.getResponse().getContentAsString()).path("data").path("selectionId").asText());
        int optRev = mapper.readTree(createdOpt.getResponse().getContentAsString()).path("data").path("revision").asInt();

        // 8. Optional update/retire with wrong revision -> 409 STALE_REVISION; wrong cruiseId -> 404
        mvc.perform(put("/cruise-plans/{c}/insurance/optional-addons/{sid}", cruiseId, optSelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": %d,
                                  "supplierId": "%s",
                                  "planCode": "%s",
                                  "expectedPlanRevision": %d,
                                  "validFrom": "%s",
                                  "validTo": "%s",
                                  "policyReference": "POL-D04-OPT-STALE"
                                }
                                """.formatted(optRev + 99, insSup, optPlan.path("planCode").asText(), optPlan.path("revision").asInt(), vf, vt)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_REVISION"));

        mvc.perform(post("/cruise-plans/{c}/insurance/optional-addons/{sid}/retire", otherCruiseId, optSelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + optRev + "}"))
                .andExpect(status().isNotFound());

        // 12. Retire optional addon -> returns canUpdate=false, canRetire=false, blockers=[OPTIONAL_INSURANCE_NOT_ACTIVE]; re-retiring returns 409
        mvc.perform(post("/cruise-plans/{c}/insurance/optional-addons/{sid}/retire", cruiseId, optSelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + optRev + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUPERSEDED"))
                .andExpect(jsonPath("$.data.canUpdate").value(false))
                .andExpect(jsonPath("$.data.canRetire").value(false))
                .andExpect(jsonPath("$.data.blockers", hasItem("OPTIONAL_INSURANCE_NOT_ACTIVE")));

        mvc.perform(post("/cruise-plans/{c}/insurance/optional-addons/{sid}/retire", cruiseId, optSelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + optRev + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPTIONAL_INSURANCE_ALREADY_RETIRED"));

        // 9. Revoking Finance assignment removes cruise from inbox and blocks all old-ID reads/writes (403)
        jdbc.update("UPDATE \"CruiseStaff\" SET status='INACTIVE' WHERE cruise_id=? AND user_id=? AND role_in_cruise='FINANCE_OFFICER'",
                cruiseId, finUser.getUserId());
        mvc.perform(get("/cruise-plans/insurance/inbox")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruiseId + "')]").isEmpty());
        mvc.perform(get("/cruise-plans/{c}/insurance", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + finToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INSURANCE_READ_SCOPE_FORBIDDEN"));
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
}
