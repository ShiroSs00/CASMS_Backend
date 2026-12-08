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
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;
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

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Real PostgreSQL 16 + MockMvc integration test suite for BE-R11, BE-R12, BE-R13, BE-R14:
 * - BE-R11: Unified catalog-based internal_guidance_allowed eligibility
 * - BE-R13: Full external assignment eligibility readback (planningReady / operationalReady / operationalBlockers)
 *           and safe switching (reject auto-cancelling CONFIRMED assignment)
 * - BE-R14: Controller + Service + CruisePlanOperationsAccess read scope sync for 5 roles
 * - BE-R12: Atomic single-TX Idempotency-Key, expectedStateVersion stale guard, real concurrency,
 *           rollback on idempotency save failure, and GET .../operations/{operationId} timeout recovery.
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:postgres}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:12345}",
            "jwt.secret=be-r11-r14-test-jwt-secret-key-2026-32bytes-minimum",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class ActivitySupplyConsistencyAndIdempotencyPostgresIntegrationTest {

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
    @Autowired private CruiseServiceSupply supplyService;
    @Autowired private CruiseWorkHandoffService handoffs;
    @Autowired private JdbcTemplate jdbc;

    private User crmUser;
    private User crmOtherUser;
    private User asmUser;
    private User asmOtherUser;
    private User opsUser;
    private User shmUser;
    private User financeUser;
    private User financeOtherUser;
    private User hrUser;
    private User guide1;
    private User guide2;
    private User inactiveGuide;
    private User unassignedGuide;
    private User adminGuide;

    private String crmToken;
    private String crmOtherToken;
    private String asmToken;
    private String asmOtherToken;
    private String opsToken;
    private String shmToken;
    private String financeToken;
    private String financeOtherToken;
    private String hrToken;

    @BeforeEach
    void setUpActors() {
        crmUser = createUser("r11_crm", UserStatus.ACTIVE, Role.CRUISE_MANAGER);
        crmOtherUser = createUser("r11_crm2", UserStatus.ACTIVE, Role.CRUISE_MANAGER);
        asmUser = createUser("r11_asm", UserStatus.ACTIVE, Role.ACTIVITY_SERVICE_MANAGER);
        asmOtherUser = createUser("r11_asm2", UserStatus.ACTIVE, Role.ACTIVITY_SERVICE_MANAGER);
        opsUser = createUser("r11_ops", UserStatus.ACTIVE, Role.OPERATIONS_MANAGER);
        shmUser = createUser("r11_shm", UserStatus.ACTIVE, Role.SHIP_MANAGER);
        financeUser = createUser("r11_fin", UserStatus.ACTIVE, Role.FINANCE_OFFICER);
        financeOtherUser = createUser("r11_fin2", UserStatus.ACTIVE, Role.FINANCE_OFFICER);
        hrUser = createUser("r11_hr", UserStatus.ACTIVE, Role.HR_MANAGER);
        guide1 = createUser("r11_g1", UserStatus.ACTIVE, Role.ONBOARD_STAFF);
        guide2 = createUser("r11_g2", UserStatus.ACTIVE, Role.ONBOARD_STAFF);
        inactiveGuide = createUser("r11_g_inact", UserStatus.DISABLED, Role.ONBOARD_STAFF);
        unassignedGuide = createUser("r11_g_unass", UserStatus.ACTIVE, Role.ONBOARD_STAFF);
        adminGuide = createUser("r11_g_admin", UserStatus.ACTIVE, Role.ADMIN, Role.ONBOARD_STAFF);

        crmToken = tokenFor(crmUser);
        crmOtherToken = tokenFor(crmOtherUser);
        asmToken = tokenFor(asmUser);
        asmOtherToken = tokenFor(asmOtherUser);
        opsToken = tokenFor(opsUser);
        shmToken = tokenFor(shmUser);
        financeToken = tokenFor(financeUser);
        financeOtherToken = tokenFor(financeOtherUser);
        hrToken = tokenFor(hrUser);
    }

    private User createUser(String prefix, UserStatus status, Role... roles) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(uniq);
        u.setEmail(uniq + "@casms.local");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        u.setStatus(status);
        u.setRoles(Set.of(roles));
        return userRepository.saveAndFlush(u);
    }

    private String tokenFor(User user) {
        return jwt.generateToken(user.getUsername(), user.getUserId());
    }

    private record CruiseFixture(
            UUID cruiseId, UUID shipId, UUID deckId, UUID activityAreaId,
            Instant departure, Instant returning) {}

    private CruiseFixture createAssignedDraftCruise() { return createAssignedDraftCruise(0); }

    private CruiseFixture createAssignedDraftCruise(int dayOffset) {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Port port = new Port();
        port.setPortCode("R11-" + tag);
        port.setPortName("Port " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Ship ship = new Ship();
        ship.setShipCode("SR11-" + tag);
        ship.setShipName("Ship R11 " + tag);
        ship.setStatus(ShipStatus.READY);
        ship.setTotalCapacity(200);
        ship.setTotalDecks(2);
        ship.setCreatedByShipManagerId(shmUser.getUserId());
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(1);
        deck.setDeckName("Main Deck");
        deck = deckRepository.saveAndFlush(deck);

        Cabin cabin = new Cabin();
        cabin.setShip(ship);
        cabin.setDeck(deck);
        cabin.setCabinNumber("R11-" + tag);
        cabin.setCabinType(CabinType.INTERIOR);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        cabinRepository.saveAndFlush(cabin);

        UUID modelId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModel" (ship_model_id, ship_id, version, file_uri, file_format, status)
                VALUES (?, ?, '1.0', 's3://r11/model.glb', 'GLB', 'READY')
                """, modelId, ship.getShipId());

        UUID activityAreaId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject"
                    (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, area_usage)
                VALUES (?, ?, ?, 'Main Theater', 'FACILITY', ?, 'ACTIVITY_SPACE')
                """, activityAreaId, modelId, "act_" + tag, deck.getDeckId());

        Instant dep = Instant.now().plus(30L + dayOffset, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(3, ChronoUnit.DAYS);

        Cruise cruise = new Cruise();
        cruise.setShip(ship);
        cruise.setCruiseCode("R11-" + tag);
        cruise.setCruiseName("Ha Long R11 " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(port);
        cruise.setReturnPort(port);
        cruise.setDepartureDatetime(dep);
        cruise.setReturnDatetime(ret);
        cruise.setStatus(CruiseStatus.DRAFT);
        cruise = cruiseRepository.saveAndFlush(cruise);

        UUID sourceTrip = jdbc.queryForObject("""
                INSERT INTO "Trip" (trip_code, name, duration_days, duration_nights, trip_type)
                VALUES (?, 'R11 Trip', 3, 2, 'ROUND_TRIP') RETURNING trip_id
                """, UUID.class, "TR11-" + tag);
        UUID sourceVersion = jdbc.queryForObject("""
                INSERT INTO "TripScheduleVersion" (trip_id, version_number, status)
                VALUES (?, 1, 'PUBLISHED') RETURNING version_id
                """, UUID.class, sourceTrip);

        jdbc.update("""
                UPDATE "Cruise"
                SET preparation_coordinator_id=?, operating_budget_vnd=?,
                    source_trip_id=?, source_version_id=?, itinerary_mode='CUSTOM'
                WHERE cruise_id=?
                """, crmUser.getUserId(), new BigDecimal("60000000"), sourceTrip, sourceVersion, cruise.getCruiseId());

        // Assign ASM, OPS, SHM, FINANCE, and guides to CruiseStaff
        assignStaff(cruise.getCruiseId(), asmUser.getUserId(), "ACTIVITY_SERVICE_MANAGER", "ACTIVE");
        assignStaff(cruise.getCruiseId(), opsUser.getUserId(), "OPERATIONS_MANAGER", "ACTIVE");
        CasmsPrincipal crmPrincipal = new CasmsPrincipal(crmUser, rolePermissionRepository);
        CasmsPrincipal asmPrincipal = new CasmsPrincipal(asmUser, rolePermissionRepository);
        handoffs.send(cruise.getCruiseId(), CruiseWorkHandoffService.Group.ASM, "Prepare onboard program", crmPrincipal);
        long hRev = jdbc.queryForObject(
                "SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'",
                Long.class, cruise.getCruiseId());
        handoffs.respond(cruise.getCruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, hRev, null, asmPrincipal);
        assignStaff(cruise.getCruiseId(), shmUser.getUserId(), "SHIP_MANAGER", "ACTIVE");
        assignStaff(cruise.getCruiseId(), financeUser.getUserId(), "FINANCE_OFFICER", "ACTIVE");
        assignStaff(cruise.getCruiseId(), guide1.getUserId(), "TOUR_GUIDE", "ACTIVE");
        assignStaff(cruise.getCruiseId(), guide2.getUserId(), "ONBOARD_STAFF", "ACTIVE");
        assignStaff(cruise.getCruiseId(), inactiveGuide.getUserId(), "TOUR_GUIDE", "ACTIVE");
        assignStaff(cruise.getCruiseId(), adminGuide.getUserId(), "TOUR_GUIDE", "ACTIVE");

        return new CruiseFixture(cruise.getCruiseId(), ship.getShipId(), deck.getDeckId(), activityAreaId, dep, ret);
    }

    private void assignStaff(UUID cruiseId, UUID userId, String roleInCruise, String status) {
        jdbc.update("""
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, now())
                """, cruiseId, userId, roleInCruise, status);
    }

    private UUID createCatalogActivity(boolean internalGuidanceAllowed, BigDecimal price) {
        UUID id = UUID.randomUUID();
        String code = "CAT-" + id.toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO "OnboardActivity" (
                    onboard_activity_id, activity_code, activity_name, category, description,
                    price, currency_code, catalog_entry, internal_guidance_allowed, status, created_at, updated_at
                ) VALUES (?, ?, ?, 'CULTURAL', 'Catalog desc', ?, 'VND', true, ?, 'PLANNED', now(), now())
                """, id, code, "CatAct-" + code, price, internalGuidanceAllowed);
        return id;
    }

    private UUID createActivityOccurrence(CruiseFixture fx, UUID sourceCatalogId,
                                          boolean occurrenceInternalAllowed, BigDecimal price) {
        UUID id = UUID.randomUUID();
        Instant start = fx.departure().plus(4, ChronoUnit.HOURS);
        Instant end = start.plus(2, ChronoUnit.HOURS);
        String code = "OCC-" + id.toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO "OnboardActivity" (
                    onboard_activity_id, cruise_id, source_activity_id, activity_code, activity_name, category,
                    description, area_object_id, start_time, end_time, price, currency_code,
                    catalog_entry, internal_guidance_allowed, internal_guidance_source, status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, 'CULTURAL', 'Occ desc', ?, ?, ?, ?, 'VND', false, ?, false, 'PLANNED', now(), now())
                """, id, fx.cruiseId(), sourceCatalogId, code, "OccAct-" + code,
                fx.activityAreaId(), Timestamp.from(start), Timestamp.from(end), price, occurrenceInternalAllowed);
        return id;
    }

    private record OfferingFixture(UUID supplierId, UUID contractId, UUID offeringId) {}

    private OfferingFixture createActivityOffering(CruiseFixture fx, UUID catalogActivityId,
                                                   boolean activeVerified, boolean planningEstimate) {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID supplierId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id, supplier_name, contact_name, supplier_type, status, verification_status, created_at, updated_at)
                VALUES (?, ?, 'Contact Test', 'EXTERNAL_VENDOR', ?, ?, now(), now())
                """, supplierId, "Sup " + tag,
                "ACTIVE",
                activeVerified ? "VERIFIED" : "PENDING");
        jdbc.update("""
                INSERT INTO "SupplierCapability" (supplier_id, capability) VALUES (?, 'ONBOARD_ACTIVITY')
                """, supplierId);

        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
        LocalDate from = fx.departure().atZone(vn).toLocalDate().minusDays(5);
        LocalDate to = fx.returning().atZone(vn).toLocalDate().plusDays(5);
        UUID contractId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContract" (
                    contract_id, supplier_id, contract_code, engagement_type, status, valid_from, valid_to,
                    terms, signed_on, document_ref, created_by
                ) VALUES (?, ?, ?, 'SHORT_TERM', ?, ?, ?, 'Standard test terms', ?, ?, ?)
                """, contractId, supplierId, "CTR-" + tag,
                activeVerified ? "ACTIVE" : "DRAFT",
                from, to,
                activeVerified ? LocalDate.now() : null,
                activeVerified ? "DOC-" + tag : null,
                asmUser.getUserId());

        UUID offeringId;
        if (planningEstimate) {
            String entityCode = "EST-" + tag;
            offeringId = jdbc.queryForObject(
                    "SELECT md5('CASMS-V58-PLAN-OFFER:' || ?)::uuid", UUID.class, entityCode);
            jdbc.update("""
                    INSERT INTO "MasterDataSourceEvidence" (entity_kind, entity_code, source_kind, source_ref, assumption)
                    VALUES ('PLAN_OFFER', ?, 'ESTIMATE', 'TEST_REF', 'Test planning estimate')
                    """, entityCode);
        } else {
            offeringId = UUID.randomUUID();
        }
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (
                    offering_id, contract_id, offering_code, activity_id, unit_cost, currency, unit,
                    cost_component, max_quantity
                ) VALUES (?, ?, ?, ?, 1500000, 'VND', 'SESSION', 'DIRECT_NON_LABOR', 10)
                """, offeringId, contractId, "OFF-" + tag, catalogActivityId);
        return new OfferingFixture(supplierId, contractId, offeringId);
    }

    @Test
    @DisplayName("BE-R11: Unified catalog-only internal_guidance_allowed & staff eligibility")
    void beR11_catalogEligibilityAndStaffValidation() throws Exception {
        CruiseFixture fx = createAssignedDraftCruise();

        UUID catAllowed = createCatalogActivity(true, new BigDecimal("500000"));
        UUID catDisallowed = createCatalogActivity(false, new BigDecimal("500000"));

        UUID actAllowed = createActivityOccurrence(fx, catAllowed, false, new BigDecimal("500000"));
        UUID actDisallowedWithOccTrue = createActivityOccurrence(fx, catDisallowed, true, new BigDecimal("500000"));
        UUID actNoCatalog = createActivityOccurrence(fx, null, true, new BigDecimal("500000"));

        // 1. Catalog allowed (even if occurrence flag=false) -> GET readback allowed=true, PUT succeeds
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), actAllowed)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.internalGuidanceAllowed").value(true))
                .andExpect(jsonPath("$.data.eligible").value(false))
                .andExpect(jsonPath("$.data.eligibilityBlocker").value("V3_PROGRAM_SUPPLY_REQUIRED"));

        // 2. Occurrence allowed=true BUT catalog allowed=false -> MUST NOT fallback to occurrence
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), actDisallowedWithOccTrue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.internalGuidanceAllowed").value(false));

        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), actDisallowedWithOccTrue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + guide1.getUserId() + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("V3_INTERNAL_GUIDANCE_NOT_ALLOWED"));

        // 3. No source catalog -> allowed=false & PUT rejected
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), actNoCatalog)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.internalGuidanceAllowed").value(false));

        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), actNoCatalog)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + guide1.getUserId() + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("V3_INTERNAL_GUIDANCE_NOT_ALLOWED"));

        // 4. Invalid staff cases on allowed activity: inactive, unassigned, wrong role (FINANCE), ADMIN
        for (UUID badStaff : List.of(inactiveGuide.getUserId(), unassignedGuide.getUserId(),
                financeUser.getUserId(), adminGuide.getUserId())) {
            mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), actAllowed)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"responsibleUserId\":\"" + badStaff + "\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("V3_INTERNAL_GUIDANCE_STAFF_REQUIRED"));
        }

        // 5. Valid staff succeeds & GET readback confirms eligible=true, planningReady=true, operationalReady=true
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), actAllowed)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + guide1.getUserId() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.internalGuidanceSource").value(true))
                .andExpect(jsonPath("$.data.price").value(0))
                .andExpect(jsonPath("$.data.stateVersion").isNotEmpty());

        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), actAllowed)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(true))
                .andExpect(jsonPath("$.data.planningReady").value(true))
                .andExpect(jsonPath("$.data.operationalReady").value(true))
                .andExpect(jsonPath("$.data.operationalBlockers").isEmpty());
    }

    @Test
    @DisplayName("BE-R13: External eligibility policy, planning estimate distinction, expired contract & CONFIRMED protection")
    void beR13_externalEligibilityAndSafeSwitching() throws Exception {
        CruiseFixture fx = createAssignedDraftCruise();
        UUID catAllowed = createCatalogActivity(true, new BigDecimal("750000"));
        UUID act = createActivityOccurrence(fx, catAllowed, false, new BigDecimal("750000"));
        OfferingFixture activeOff = createActivityOffering(fx, catAllowed, true, false);
        OfferingFixture planOff = createActivityOffering(fx, catAllowed, false, true);

        // 1. Internal -> External -> Internal (DRAFT)
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + guide1.getUserId() + "\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"offeringId\":\"" + activeOff.offeringId() + "\",\"quantity\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.offeringId").value(activeOff.offeringId().toString()))
                .andExpect(jsonPath("$.data.stateVersion").isNotEmpty());

        // Price restored to catalog price (750000), internal_guidance_source cleared, readback operationalReady=true
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.internalGuidanceSource").value(false))
                .andExpect(jsonPath("$.data.salePrice").value(750000))
                .andExpect(jsonPath("$.data.eligible").value(true))
                .andExpect(jsonPath("$.data.planningReady").value(true))
                .andExpect(jsonPath("$.data.operationalReady").value(true))
                .andExpect(jsonPath("$.data.operationalBlockers").isEmpty());

        // 2. Expire the contract -> readback MUST report eligible=false, planningReady=false, operationalReady=false, blocker
        jdbc.update("UPDATE \"SupplierContract\" SET valid_to = valid_from WHERE contract_id=?", activeOff.contractId());
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(false))
                .andExpect(jsonPath("$.data.planningReady").value(false))
                .andExpect(jsonPath("$.data.operationalReady").value(false))
                .andExpect(jsonPath("$.data.eligibilityBlocker").value("V3_PROGRAM_SUPPLY_CONTRACT_EXPIRED"));

        // 3. Mark assignment CONFIRMED -> switching to internal guidance MUST return 409 and NOT cancel CONFIRMED
        jdbc.update("UPDATE \"CruiseSupplyAssignment\" SET status='CONFIRMED' WHERE cruise_id=? AND activity_id=? AND status<>'CANCELLED'",
                fx.cruiseId(), act);
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + guide1.getUserId() + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("V3_INTERNAL_GUIDANCE_CONFIRMED_ASSIGNMENT_CONFLICT"));

        String statusAfter = jdbc.queryForObject(
                "SELECT status FROM \"CruiseSupplyAssignment\" WHERE cruise_id=? AND activity_id=? AND status<>'CANCELLED'",
                String.class, fx.cruiseId(), act);
        assertEquals("CONFIRMED", statusAfter);

        // 4. V58/V59 planning estimate on DRAFT cruise: planningReady=true, eligible=true, operationalReady=false
        UUID actEst = createActivityOccurrence(fx, catAllowed, false, new BigDecimal("750000"));
        mvc.perform(post("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), actEst)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"offeringId\":\"" + planOff.offeringId() + "\",\"quantity\":1,\"allowPlanningEstimate\":true}"))
                .andExpect(status().isCreated());

        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), actEst)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eligible").value(true))
                .andExpect(jsonPath("$.data.planningReady").value(true))
                .andExpect(jsonPath("$.data.operationalReady").value(false))
                .andExpect(jsonPath("$.data.operationalBlockers[0]").value("SUPPLIER_NOT_VERIFIED"));
    }

    @Test
    @DisplayName("BE-R14: Read scope sync for 5 roles (including FINANCE_OFFICER) & edit/cross-cruise forbidden")
    void beR14_roleAuthorizationAndScopeSync() throws Exception {
        CruiseFixture fx = createAssignedDraftCruise();
        UUID catAllowed = createCatalogActivity(true, new BigDecimal("500000"));
        UUID act = createActivityOccurrence(fx, catAllowed, false, new BigDecimal("500000"));

        // Assigned ASM -> 200, canEdit=true
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEdit").value(true));

        // Coordinator CRM, assigned OPS, assigned SHM, assigned FINANCE -> 200, canEdit=false
        for (String tok : List.of(crmToken, opsToken, shmToken, financeToken)) {
            mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.canEdit").value(false));
        }

        // Unassigned / cross-cruise actors & HR -> 403
        for (String tok : List.of(asmOtherToken, crmOtherToken, financeOtherToken, hrToken)) {
            mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok))
                    .andExpect(status().isForbidden());
        }

        // Non-ASM roles cannot mutate
        for (String tok : List.of(crmToken, opsToken, shmToken, financeToken)) {
            mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), act)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"responsibleUserId\":\"" + guide1.getUserId() + "\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("BE-R12: Idempotency replay (PUT/POST/DELETE), conflict 409, stale guard, old retry & recovery scope")
    void beR12_idempotencyReplayConflictStaleAndRecovery() throws Exception {
        CruiseFixture fx = createAssignedDraftCruise();
        CruiseFixture fxOther = createAssignedDraftCruise(10);
        UUID catAllowed = createCatalogActivity(true, new BigDecimal("600000"));
        UUID act = createActivityOccurrence(fx, catAllowed, false, new BigDecimal("600000"));
        UUID actOther = createActivityOccurrence(fxOther, catAllowed, false, new BigDecimal("600000"));
        OfferingFixture off = createActivityOffering(fx, catAllowed, true, false);

        // Initial readback
        MvcResult rb0 = mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk()).andReturn();
        String v0 = mapper.readTree(rb0.getResponse().getContentAsString()).path("data").path("stateVersion").asText();
        assertFalse(v0.isBlank());

        // 1. Unknown operationId before commit -> UNKNOWN (never FAILED)
        UUID unknownOp = UUID.randomUUID();
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/operations/{op}",
                        fx.cruiseId(), act, unknownOp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.data.currentReadback.stateVersion").value(v0));

        // 2. PUT internal guidance with Idempotency-Key + expectedStateVersion=v0 -> succeeds -> v1
        UUID putKey1 = UUID.randomUUID();
        String putBody1 = "{\"responsibleUserId\":\"" + guide1.getUserId() + "\",\"expectedStateVersion\":\"" + v0 + "\"}";
        MvcResult put1 = mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance",
                        fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", putKey1.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(putBody1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responsibleUserId").value(guide1.getUserId().toString()))
                .andReturn();
        String v1 = mapper.readTree(put1.getResponse().getContentAsString()).path("data").path("stateVersion").asText();
        assertNotEquals(v0, v1);

        // Retry same PUT key + same payload (even though state is now v1, NOT v0!) -> replays v1 cleanly!
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", putKey1.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(putBody1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responsibleUserId").value(guide1.getUserId().toString()))
                .andExpect(jsonPath("$.data.stateVersion").value(v1));

        // Same key + different payload -> 409 IDEMPOTENCY_CONFLICT
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", putKey1.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + guide2.getUserId() + "\",\"expectedStateVersion\":\"" + v0 + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));

        // Different key + stale expectedStateVersion (v0) -> 409 ACTIVITY_SUPPLY_REVISION_STALE
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + guide2.getUserId() + "\",\"expectedStateVersion\":\"" + v0 + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACTIVITY_SUPPLY_REVISION_STALE"));

        // 3. Move state forward to v2 (guide2) with fresh key + expectedStateVersion=v1
        UUID putKey2 = UUID.randomUUID();
        MvcResult put2 = mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance",
                        fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", putKey2.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + guide2.getUserId() + "\",\"expectedStateVersion\":\"" + v1 + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String v2 = mapper.readTree(put2.getResponse().getContentAsString()).path("data").path("stateVersion").asText();
        assertNotEquals(v1, v2);

        // Retry OLD op (putKey1) after newer op (putKey2) -> replays putKey1's result AND does NOT overwrite guide2!
        mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", putKey1.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(putBody1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responsibleUserId").value(guide1.getUserId().toString()))
                .andExpect(jsonPath("$.data.stateVersion").value(v1));

        // Verify DB still has guide2 (v2)
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responsibleUserId").value(guide2.getUserId().toString()))
                .andExpect(jsonPath("$.data.stateVersion").value(v2));

        // 4. GET .../operations/{putKey1} recovery check
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/operations/{op}",
                        fx.cruiseId(), act, putKey1)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.operation").value("ACTIVITY_SUPPLY_INTERNAL_GUIDANCE"))
                .andExpect(jsonPath("$.data.httpStatus").value(200))
                .andExpect(jsonPath("$.data.result.responsibleUserId").value(guide1.getUserId().toString()))
                .andExpect(jsonPath("$.data.currentReadback.responsibleUserId").value(guide2.getUserId().toString()));

        // Recovery scope enforcement: wrong actor (CRM on same cruise) -> 403
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/operations/{op}",
                        fx.cruiseId(), act, putKey1)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isForbidden());

        // Recovery scope enforcement: same actor on wrong cruise/activity -> 403
        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/operations/{op}",
                        fxOther.cruiseId(), actOther, putKey1)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isForbidden());

        // 5. POST select external retry -> identical assignmentId, 1 DB row
        UUID postKey = UUID.randomUUID();
        String postBody = "{\"offeringId\":\"" + off.offeringId() + "\",\"quantity\":1,\"expectedStateVersion\":\"" + v2 + "\"}";
        MvcResult post1 = mvc.perform(post("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", postKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(postBody))
                .andExpect(status().isCreated()).andReturn();
        JsonNode post1Data = mapper.readTree(post1.getResponse().getContentAsString()).path("data");
        String assignId1 = post1Data.path("assignmentId").asText();
        String v3 = post1Data.path("stateVersion").asText();

        mvc.perform(post("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", postKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(postBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.assignmentId").value(assignId1))
                .andExpect(jsonPath("$.data.stateVersion").value(v3));

        Integer activeAssignments = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE cruise_id=? AND activity_id=? AND status<>'CANCELLED'",
                Integer.class, fx.cruiseId(), act);
        assertEquals(1, activeAssignments);

        // 6. DELETE cancel external retry -> 204 both times (no false 404) + recovery returns SUCCEEDED (204)
        UUID delKey = UUID.randomUUID();
        mvc.perform(delete("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", delKey.toString())
                        .param("expectedStateVersion", v3))
                .andExpect(status().isNoContent());

        mvc.perform(delete("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), act)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                        .header("Idempotency-Key", delKey.toString())
                        .param("expectedStateVersion", v3))
                .andExpect(status().isNoContent());

        mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/operations/{op}",
                        fx.cruiseId(), act, delKey)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.operation").value("ACTIVITY_SUPPLY_CANCEL_EXTERNAL"))
                .andExpect(jsonPath("$.data.httpStatus").value(204));
    }

    @Test
    @DisplayName("BE-R12: Real PostgreSQL concurrency (same key & different key same revision) + rollback on save failure")
    void beR12_realConcurrencyAndRollback() throws Exception {
        CruiseFixture fx = createAssignedDraftCruise();
        UUID catAllowed = createCatalogActivity(true, new BigDecimal("500000"));
        UUID actSameKey = createActivityOccurrence(fx, catAllowed, false, new BigDecimal("500000"));
        UUID actDiffKey = createActivityOccurrence(fx, catAllowed, false, new BigDecimal("500000"));
        UUID actRollback = createActivityOccurrence(fx, catAllowed, false, new BigDecimal("500000"));
        OfferingFixture off = createActivityOffering(fx, catAllowed, true, false);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 1. Two concurrent POST requests with the SAME Idempotency-Key -> both 201 with identical assignmentId
            UUID sharedKey = UUID.randomUUID();
            String body = "{\"offeringId\":\"" + off.offeringId() + "\",\"quantity\":1}";
            CountDownLatch ready1 = new CountDownLatch(2);
            CountDownLatch go1 = new CountDownLatch(1);
            Callable<MvcResult> sameKeyTask = () -> {
                ready1.countDown();
                go1.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), actSameKey)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                                .header("Idempotency-Key", sharedKey.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn();
            };
            Future<MvcResult> f1 = pool.submit(sameKeyTask);
            Future<MvcResult> f2 = pool.submit(sameKeyTask);
            assertTrue(ready1.await(5, TimeUnit.SECONDS));
            go1.countDown();

            MvcResult r1 = f1.get(15, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(15, TimeUnit.SECONDS);
            assertEquals(201, r1.getResponse().getStatus());
            assertEquals(201, r2.getResponse().getStatus());
            String a1 = mapper.readTree(r1.getResponse().getContentAsString()).path("data").path("assignmentId").asText();
            String a2 = mapper.readTree(r2.getResponse().getContentAsString()).path("data").path("assignmentId").asText();
            assertEquals(a1, a2);

            // 2. Two concurrent PUT requests with DIFFERENT Idempotency-Keys and SAME expectedStateVersion -> 1x 200, 1x 409 stale
            MvcResult initRb = mvc.perform(get("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}", fx.cruiseId(), actDiffKey)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken))
                    .andExpect(status().isOk()).andReturn();
            String initialVer = mapper.readTree(initRb.getResponse().getContentAsString()).path("data").path("stateVersion").asText();

            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch go2 = new CountDownLatch(1);
            Callable<MvcResult> diffTaskA = () -> {
                ready2.countDown();
                go2.await(5, TimeUnit.SECONDS);
                return mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), actDiffKey)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"responsibleUserId\":\"" + guide1.getUserId() + "\",\"expectedStateVersion\":\"" + initialVer + "\"}"))
                        .andReturn();
            };
            Callable<MvcResult> diffTaskB = () -> {
                ready2.countDown();
                go2.await(5, TimeUnit.SECONDS);
                return mvc.perform(put("/cruise-plans/{c}/service-supply/programs/ACTIVITY/{a}/internal-guidance", fx.cruiseId(), actDiffKey)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmToken)
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"responsibleUserId\":\"" + guide2.getUserId() + "\",\"expectedStateVersion\":\"" + initialVer + "\"}"))
                        .andReturn();
            };
            Future<MvcResult> d1 = pool.submit(diffTaskA);
            Future<MvcResult> d2 = pool.submit(diffTaskB);
            assertTrue(ready2.await(5, TimeUnit.SECONDS));
            go2.countDown();

            int s1 = d1.get(15, TimeUnit.SECONDS).getResponse().getStatus();
            int s2 = d2.get(15, TimeUnit.SECONDS).getResponse().getStatus();
            assertTrue((s1 == 200 && s2 == 409) || (s1 == 409 && s2 == 200),
                    "Expected one 200 and one 409 stale, got " + s1 + " and " + s2);
        } finally {
            pool.shutdownNow();
        }

        // 3. Rollback when saving idempotency result fails: install temporary BEFORE UPDATE trigger on IdempotencyRecord
        UUID failKey = UUID.randomUUID();
        String fnName = "fail_idem_" + failKey.toString().replace("-", "").substring(0, 12);
        String trgName = "trg_" + fnName;
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION %s() RETURNS trigger AS $$
                BEGIN
                    IF NEW.idempotency_key = '%s' THEN
                        RAISE EXCEPTION 'SIMULATED_IDEMPOTENCY_SAVE_FAILURE';
                    END IF;
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql;
                """.formatted(fnName, failKey));
        jdbc.execute("""
                CREATE TRIGGER %s BEFORE UPDATE ON "IdempotencyRecord"
                FOR EACH ROW EXECUTE FUNCTION %s();
                """.formatted(trgName, fnName));
        try {
            CasmsPrincipal asmPrincipal = new CasmsPrincipal(asmUser, rolePermissionRepository);
            assertThrows(Exception.class, () ->
                    supplyService.configureInternalGuidance(
                            fx.cruiseId(), actRollback, guide1.getUserId(), failKey.toString(), null, asmPrincipal));

            // Business mutation MUST be rolled back!
            Boolean igSource = jdbc.queryForObject(
                    "SELECT internal_guidance_source FROM \"OnboardActivity\" WHERE onboard_activity_id=?",
                    Boolean.class, actRollback);
            assertEquals(Boolean.FALSE, igSource);
            Integer idemRows = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM \"IdempotencyRecord\" WHERE idempotency_key=?",
                    Integer.class, failKey.toString());
            assertEquals(0, idemRows);
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS " + trgName + " ON \"IdempotencyRecord\"");
            jdbc.execute("DROP FUNCTION IF EXISTS " + fnName + "()");
        }
    }
}
