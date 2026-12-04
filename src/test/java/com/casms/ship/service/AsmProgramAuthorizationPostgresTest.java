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
import java.time.Instant;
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
 * Real PostgreSQL 16 + MockMvc HTTP interceptor, authorization, area promotion & concurrency
 * test suite for R04 (CPA-03): ASM Authorization & Program Workspace Consistency.
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:casms_ci}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:ci-casms-r04}",
            "jwt.secret=r04-test-jwt-secret-key-2026-32bytes-minimum-padding",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class AsmProgramAuthorizationPostgresTest {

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

    private User crmUser;
    private User crmOtherUser;
    private User asmAUser;
    private User asmBUser;
    private User opsUser;
    private User shmUser;
    private User hrUser;
    private User financeUser;
    private User agentUser;
    private User passengerUser;
    private User multiOpsAsmUser;

    private String crmToken;
    private String crmOtherToken;
    private String asmAToken;
    private String asmBToken;
    private String opsToken;
    private String shmToken;
    private String hrToken;
    private String financeToken;
    private String agentToken;
    private String passengerToken;
    private String multiOpsAsmToken;

    @BeforeEach
    void setUpActors() {
        crmUser = createUser("r04_crm", Role.CRUISE_MANAGER);
        crmOtherUser = createUser("r04_crm2", Role.CRUISE_MANAGER);
        asmAUser = createUser("r04_asmA", Role.ACTIVITY_SERVICE_MANAGER);
        asmBUser = createUser("r04_asmB", Role.ACTIVITY_SERVICE_MANAGER);
        opsUser = createUser("r04_ops", Role.OPERATIONS_MANAGER);
        shmUser = createUser("r04_shm", Role.SHIP_MANAGER);
        hrUser = createUser("r04_hr", Role.HR_MANAGER);
        financeUser = createUser("r04_fin", Role.FINANCE_OFFICER);
        agentUser = createUser("r04_agt", Role.BOOKING_AGENT);
        passengerUser = createUser("r04_pax", Role.PASSENGER);
        multiOpsAsmUser = createUser("r04_multi", Role.OPERATIONS_MANAGER, Role.ACTIVITY_SERVICE_MANAGER);

        crmToken = tokenFor(crmUser);
        crmOtherToken = tokenFor(crmOtherUser);
        asmAToken = tokenFor(asmAUser);
        asmBToken = tokenFor(asmBUser);
        opsToken = tokenFor(opsUser);
        shmToken = tokenFor(shmUser);
        hrToken = tokenFor(hrUser);
        financeToken = tokenFor(financeUser);
        agentToken = tokenFor(agentUser);
        passengerToken = tokenFor(passengerUser);
        multiOpsAsmToken = tokenFor(multiOpsAsmUser);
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

    private String tokenFor(User user) {
        return jwt.generateToken(user.getUsername(), user.getUserId());
    }

    private record CruiseFixture(
            UUID cruiseId, UUID shipId, UUID deckId, UUID modelId,
            UUID otherAreaId, UUID activityAreaId, UUID serviceAreaId,
            Instant departure, Instant returning) {}

    private CruiseFixture createDraftCruise() {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Port port = new Port();
        port.setPortCode("R4-" + tag);
        port.setPortName("Port " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Ship ship = new Ship();
        ship.setShipCode("SR4-" + tag);
        ship.setShipName("Ship R04 " + tag);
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
        cabin.setCabinNumber("R4-" + tag);
        cabin.setCabinType(CabinType.INTERIOR);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        cabinRepository.saveAndFlush(cabin);

        UUID modelId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModel" (ship_model_id, ship_id, version, file_uri, file_format, status)
                VALUES (?, ?, '1.0', 's3://r04/model.glb', 'GLB', 'READY')
                """, modelId, ship.getShipId());

        UUID otherAreaId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject"
                    (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, area_usage)
                VALUES (?, ?, ?, 'Sun Deck Other', 'FACILITY', ?, 'OTHER')
                """, otherAreaId, modelId, "other_" + tag, deck.getDeckId());

        UUID activityAreaId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject"
                    (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, area_usage)
                VALUES (?, ?, ?, 'Main Theater', 'FACILITY', ?, 'ACTIVITY_SPACE')
                """, activityAreaId, modelId, "act_" + tag, deck.getDeckId());

        UUID serviceAreaId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject"
                    (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, area_usage)
                VALUES (?, ?, ?, 'Bar Service Area', 'FACILITY', ?, 'SERVICE')
                """, serviceAreaId, modelId, "svc_" + tag, deck.getDeckId());

        Instant dep = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(3, ChronoUnit.DAYS);

        Cruise cruise = new Cruise();
        cruise.setShip(ship);
        cruise.setCruiseCode("R04-" + tag);
        cruise.setCruiseName("Ha Long R04 " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(port);
        cruise.setReturnPort(port);
        cruise.setDepartureDatetime(dep);
        cruise.setReturnDatetime(ret);
        cruise.setStatus(CruiseStatus.DRAFT);
        cruise = cruiseRepository.saveAndFlush(cruise);

        UUID sourceTrip = jdbc.queryForObject("""
                INSERT INTO "Trip" (trip_code, name, duration_days, duration_nights, trip_type)
                VALUES (?, 'R04 Trip', 3, 2, 'ROUND_TRIP') RETURNING trip_id
                """, UUID.class, "TR4-" + tag);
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

        return new CruiseFixture(cruise.getCruiseId(), ship.getShipId(), deck.getDeckId(), modelId,
                otherAreaId, activityAreaId, serviceAreaId, dep, ret);
    }

    private long cruiseRevision(UUID cruiseId) {
        return jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, cruiseId);
    }

    private String activityPayload(CruiseFixture fx, String name) {
        return """
                {
                  "cruiseId": "%s",
                  "activityName": "%s",
                  "description": "R04 test activity",
                  "deckId": "%s",
                  "location": "Main Theater",
                  "startTime": "%s",
                  "endTime": "%s",
                  "capacity": 30,
                  "requiredStaffCount": 1
                }
                """.formatted(
                fx.cruiseId(), name, fx.deckId(),
                fx.departure().plus(2, ChronoUnit.HOURS),
                fx.departure().plus(4, ChronoUnit.HOURS));
    }

    @Test
    @DisplayName("R04-T01/T02/T03/T04: RG-10 pre-handoff ASM access via HTTP interceptor + exclusive handoff lock")
    void testPreHandoffAsmAccessAndExclusiveOwnership() throws Exception {
        CruiseFixture fx = createDraftCruise();

        // T01: Editable DRAFT cruise, NO handoff yet -> ASM A can read program-context, program-options, activities, and create activity!
        MvcResult ctx = mvc.perform(get("/cruise-work/{id}/program-context", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(mapper.readTree(ctx.getResponse().getContentAsString()).at("/data/mayConfigure").asBoolean());

        mvc.perform(get("/cruise-plans/{id}/program-options", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken))
                .andExpect(status().isOk());
        mvc.perform(get("/cruise-plans/{id}/activities", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken))
                .andExpect(status().isOk());
        mvc.perform(get("/cruise-plans/{id}/excursions", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken))
                .andExpect(status().isOk());
        mvc.perform(get("/cruise-plans/{id}/serving-windows", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken))
                .andExpect(status().isOk());

        long rev0 = cruiseRevision(fx.cruiseId());
        mvc.perform(post("/cruise-plans/{id}/activities", fx.cruiseId())
                        .param("areaId", fx.activityAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", rev0)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activityPayload(fx, "Sunrise Yoga")))
                .andExpect(status().isOk());
        assertEquals(rev0 + 1, cruiseRevision(fx.cruiseId()));

        // T02: CRM dispatches PENDING handoff -> still editable per RG-10 without implicit ownership
        handoffs.send(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM, "Prepare onboard program",
                new CasmsPrincipal(crmUser, rolePermissionRepository));
        long rev1 = cruiseRevision(fx.cruiseId());
        mvc.perform(post("/cruise-plans/{id}/activities", fx.cruiseId())
                        .param("areaId", fx.activityAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", rev1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activityPayload(fx, "Sunset Tai Chi")))
                .andExpect(status().isOk());

        // T03/T04: ASM A accepts handoff (IN_PROGRESS) -> ASM A can mutate, ASM B is DENIED (403)!
        long hRev = jdbc.queryForObject("""
                SELECT revision FROM "CruiseWorkHandoff" WHERE cruise_id=? AND work_group='ASM'
                """, Long.class, fx.cruiseId());
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, hRev, null,
                new CasmsPrincipal(asmAUser, rolePermissionRepository));

        mvc.perform(get("/cruise-work/{id}/program-context", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmBToken))
                .andExpect(status().isForbidden());

        long rev2 = cruiseRevision(fx.cruiseId());
        mvc.perform(post("/cruise-plans/{id}/activities", fx.cruiseId())
                        .param("areaId", fx.activityAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmBToken)
                        .header("If-Match", rev2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activityPayload(fx, "Unauthorized Activity")))
                .andExpect(status().isForbidden());
        assertEquals(rev2, cruiseRevision(fx.cruiseId()), "Denied ASM B mutation must not bump revision");
    }

    @Test
    @DisplayName("R04-T06/T07/T08/T09: Completed handoff blocks edits until reopen; frozen/non-DRAFT blocks stale IN_PROGRESS")
    void testCompletedHandoffAndFrozenLifecycleGuards() throws Exception {
        CruiseFixture fx = createDraftCruise();
        handoffs.send(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM, "Prepare program",
                new CasmsPrincipal(crmUser, rolePermissionRepository));
        long hRev = jdbc.queryForObject("""
                SELECT revision FROM "CruiseWorkHandoff" WHERE cruise_id=? AND work_group='ASM'
                """, Long.class, fx.cruiseId());
        var accepted = handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, hRev, null,
                new CasmsPrincipal(asmAUser, rolePermissionRepository));
        var completed = handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.COMPLETE, accepted.revision(), "Done",
                new CasmsPrincipal(asmAUser, rolePermissionRepository));

        // T06: COMPLETED handoff -> mayConfigure=false for BOTH ASM A & ASM B; ASM A keeps read-only!
        MvcResult ctxA = mvc.perform(get("/cruise-work/{id}/program-context", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken))
                .andExpect(status().isOk())
                .andReturn();
        assertFalse(mapper.readTree(ctxA.getResponse().getContentAsString()).at("/data/mayConfigure").asBoolean());

        mvc.perform(get("/cruise-plans/{id}/program-options", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken))
                .andExpect(status().isOk());

        mvc.perform(post("/cruise-plans/{id}/activities", fx.cruiseId())
                        .param("areaId", fx.activityAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activityPayload(fx, "Post-Complete Bypass")))
                .andExpect(status().isForbidden());

        // T07: CRM reopens ASM handoff -> ASM can configure again
        handoffs.reopenAsm(fx.cruiseId(), completed.revision(), "Add evening concert",
                new CasmsPrincipal(crmUser, rolePermissionRepository));
        mvc.perform(post("/cruise-plans/{id}/activities", fx.cruiseId())
                        .param("areaId", fx.activityAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activityPayload(fx, "Evening Concert")))
                .andExpect(status().isOk());

        // T08/T09: Stale IN_PROGRESS handoff on SUBMITTED plan OR non-DRAFT cruise -> MUST deny mutation!
        long hRev2 = jdbc.queryForObject("""
                SELECT revision FROM "CruiseWorkHandoff" WHERE cruise_id=? AND work_group='ASM'
                """, Long.class, fx.cruiseId());
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, hRev2, null,
                new CasmsPrincipal(asmAUser, rolePermissionRepository));

        // Simulate cruise moved to PUBLISHED while handoff remained IN_PROGRESS
        jdbc.update("UPDATE \"Cruise\" SET status='PUBLISHED' WHERE cruise_id=?", fx.cruiseId());
        MvcResult ctxPublished = mvc.perform(get("/cruise-work/{id}/program-context", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken))
                .andExpect(status().isOk())
                .andReturn();
        assertFalse(mapper.readTree(ctxPublished.getResponse().getContentAsString()).at("/data/mayConfigure").asBoolean(),
                "Stale IN_PROGRESS handoff on PUBLISHED cruise must NOT return mayConfigure=true");
        mvc.perform(post("/cruise-plans/{id}/activities", fx.cruiseId())
                        .param("areaId", fx.activityAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activityPayload(fx, "Stale Published Bypass")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("R04-T10..T14: Role matrix (CRM/OPS read-only, ASM blocked from pricing/approval, unrelated roles 403, multi-role)")
    void testRolePermissionBoundariesAndNonProgramIsolation() throws Exception {
        CruiseFixture fx = createDraftCruise();

        // T10: CRM coordinator can read program-options, cannot mutate ASM program
        mvc.perform(get("/cruise-plans/{id}/program-options", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk());
        mvc.perform(post("/cruise-plans/{id}/activities", fx.cruiseId())
                        .param("areaId", fx.activityAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken)
                        .header("If-Match", cruiseRevision(fx.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activityPayload(fx, "CRM Mutate")))
                .andExpect(status().isForbidden());

        // Other CRM outside scope -> 403
        mvc.perform(get("/cruise-plans/{id}/program-options", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmOtherToken))
                .andExpect(status().isForbidden());

        // T11: OPS outside received plan -> 403; once submitted -> 200 read-only, 403 write
        mvc.perform(get("/cruise-plans/{id}/program-options", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                .andExpect(status().isForbidden());

        // T12: ASM cannot call pricing-policy, approve, or open-sale
        mvc.perform(put("/cruise-plans/{id}/pricing-policy", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/cruise-plans/{id}/ready", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/cruise-plans/{id}/submit", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/cruise-plans/{id}/approve", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // T13: Unrelated roles (SHM, HR, Finance, Agent, Passenger) -> ALL 403 on program-options & activities
        for (String token : List.of(shmToken, hrToken, financeToken, agentToken, passengerToken)) {
            mvc.perform(get("/cruise-plans/{id}/program-options", fx.cruiseId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());
        }

        // T14: Multi-role OPS + ASM can configure program on DRAFT, but CANNOT approve/ready unsubmitted plan!
        mvc.perform(get("/cruise-plans/{id}/program-options", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + multiOpsAsmToken))
                .andExpect(status().isOk());
        mvc.perform(post("/cruise-plans/{id}/ready", fx.cruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + multiOpsAsmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("R04-T15/T18/T20/T21/T28: Cross-cruise isolation, explicit classification, no promotion, SERVICE reject, concurrency")
    void testCrossCruiseAreaPromotionAndConcurrency() throws Exception {
        CruiseFixture fx1 = createDraftCruise();
        CruiseFixture fx2 = createDraftCruise();
        jdbc.update("UPDATE \"ShipModelObject\" SET display_name='Crew Washrooms' WHERE ship_model_object_id IN (?,?)",
                fx1.otherAreaId(), fx1.activityAreaId());

        // ASM-02: OTHER is not eligible; scheduling must not reclassify a shared model.
        mvc.perform(post("/cruise-plans/{id}/activities", fx1.cruiseId())
                        .param("areaId", fx1.otherAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx1.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON).content(activityPayload(fx1, "Bingo trên tàu")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ACTIVITY_AREA_INCOMPATIBLE"));
        assertEquals("OTHER", jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?", String.class, fx1.otherAreaId()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id=? AND action='SHIP_AREA_USAGE_PROMOTED'", Integer.class, fx1.otherAreaId()));
        MvcResult created = mvc.perform(post("/cruise-plans/{id}/activities", fx1.cruiseId())
                        .param("areaId", fx1.activityAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx1.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON).content(activityPayload(fx1, "Compatible activity")))
                .andExpect(status().isOk()).andReturn();
        String activityId = mapper.readTree(created.getResponse().getContentAsString()).at("/data/id").asText();
        var originalPlacement = jdbc.queryForMap("SELECT area_object_id,deck_id,start_time,end_time FROM \"OnboardActivity\" WHERE onboard_activity_id=?", UUID.fromString(activityId));

        // T21: SERVICE area must be rejected and remain SERVICE
        mvc.perform(post("/cruise-plans/{id}/activities", fx1.cruiseId())
                        .param("areaId", fx1.serviceAreaId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx1.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activityPayload(fx1, "Invalid Service Area")))
                .andExpect(status().is4xxClientError());
        assertEquals("SERVICE", jdbc.queryForObject(
                "SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?", String.class, fx1.serviceAreaId()));

        // T15: Cross-cruise activity ID rejected
        mvc.perform(put("/cruise-plans/{id}/activities/{actId}/area", fx2.cruiseId(), activityId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx2.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"areaId\":\"" + fx2.activityAreaId() + "\"}"))
                .andExpect(status().is4xxClientError());

        // T18 (updated for SPEC_108 R001): ASM individual responsible-user assignment is removed -> 403 ASM_INDIVIDUAL_ASSIGNMENT_REMOVED
        mvc.perform(put("/cruise-plans/{id}/activities/{actId}/responsible-user", fx1.cruiseId(), activityId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                        .header("If-Match", cruiseRevision(fx1.cruiseId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + passengerUser.getUserId() + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ASM_INDIVIDUAL_ASSIGNMENT_REMOVED"));

        // T28: Two concurrent program mutations with same If-Match revision -> 1 succeeds (200), 1 gets 409 STALE_REVISION
        long sharedRev = cruiseRevision(fx2.cruiseId());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> mutate = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return mvc.perform(post("/cruise-plans/{id}/activities", fx2.cruiseId())
                            .param("areaId", fx2.activityAreaId().toString())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + asmAToken)
                            .header("If-Match", sharedRev)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(activityPayload(fx2, "Race-" + UUID.randomUUID().toString().substring(0, 4))))
                    .andReturn().getResponse().getStatus();
        };
        try {
            Future<Integer> f1 = pool.submit(mutate);
            Future<Integer> f2 = pool.submit(mutate);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<Integer> statuses = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertEquals(1, statuses.stream().filter(s -> s == 200).count(), "Statuses: " + statuses);
            assertEquals(1, statuses.stream().filter(s -> s == 409).count(), "Statuses: " + statuses);
            assertEquals(sharedRev + 1, cruiseRevision(fx2.cruiseId()));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(originalPlacement, jdbc.queryForMap("SELECT area_object_id,deck_id,start_time,end_time FROM \"OnboardActivity\" WHERE onboard_activity_id=?", UUID.fromString(activityId)));
    }
}
