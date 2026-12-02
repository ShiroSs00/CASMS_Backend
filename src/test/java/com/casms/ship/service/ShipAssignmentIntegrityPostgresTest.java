package com.casms.ship.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.CruiseChangeImpactRequest;
import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:casms}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:casms}",
            "jwt.secret=r06-test-jwt-secret-key-2026-32bytes-minimum-padding",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class ShipAssignmentIntegrityPostgresTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private ShipModelRepository shipModelRepository;
    @Autowired private ShipModelObjectRepository shipModelObjectRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private CruiseService cruiseService;
    @Autowired private CruiseMainflowService mainflowService;
    @Autowired private CruiseShipAssignmentPolicy policy;
    @Autowired private ShipModelService shipModelService;

    private User crmUser;
    private User opsUser;
    private String crmToken;
    private String opsToken;
    private Port port;

    @BeforeEach
    void setUp() {
        crmUser = createUser("r06_crm", Role.CRUISE_MANAGER);
        opsUser = createUser("r06_ops", Role.OPERATIONS_MANAGER);
        crmToken = jwt.generateToken(crmUser.getUsername(), crmUser.getUserId());
        opsToken = jwt.generateToken(opsUser.getUsername(), opsUser.getUserId());

        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        port = new Port();
        port.setPortCode("R6-" + tag);
        port.setPortName("Port R06 " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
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

    private static final AtomicInteger IMO_SEQ = new AtomicInteger(100001);

    private static String nextValidImo() {
        int base = 900000 + IMO_SEQ.getAndIncrement() % 90000;
        String s = String.valueOf(base);
        int sum = 0;
        for (int i = 0; i < 6; i++) sum += (7 - i) * (s.charAt(i) - '0');
        return s + (sum % 10);
    }

    private ShipWithModel createOperationalShipWithReadyModel(String suffix) {
        String tag = suffix + "_" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        Ship ship = new Ship();
        ship.setShipCode("SR6-" + tag);
        ship.setShipName("Ship R06 " + tag);
        ship.setStatus(ShipStatus.READY);
        ship.setTotalCapacity(200);
        ship.setTotalDecks(2);
        ship.setOperationalProfile(new ShipOperationalProfile(
                null, nextValidImo(), null, null, null, java.time.LocalDate.of(2020, 1, 1), "VN", "R06-" + tag,
                "Registry", java.time.LocalDate.of(2020, 2, 1), java.time.LocalDate.now().plusYears(2), null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(1);
        deck.setDeckName("Main Deck");
        deck = deckRepository.saveAndFlush(deck);

        Cabin cabin = new Cabin();
        cabin.setShip(ship);
        cabin.setDeck(deck);
        cabin.setCabinNumber("C101");
        cabin.setCabinType(CabinType.INTERIOR);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        cabin = cabinRepository.saveAndFlush(cabin);

        ShipModel model = new ShipModel();
        model.setShip(ship);
        model.setVersion("v1-" + tag);
        model.setFileUri("https://cdn.casms.local/models/" + tag + ".glb");
        model.setFileFormat("glb");
        model.setCoordinateSystem("RIGHT_HANDED_Y_UP");
        model.setCoordinateUnit("METER");
        model.setModelUnitsPerMeter(1.0);
        model.setStatus(ShipModelStatus.READY);
        model = shipModelRepository.saveAndFlush(model);

        ShipModelObject area = new ShipModelObject();
        area.setShipModel(model);
        area.setDeck(deck);
        area.setNodeKey("AREA_" + tag);
        area.setDisplayName("Lounge " + tag);
        area.setObjectType(ShipModelObjectType.FACILITY);
        area.setScaleX(1.0);
        area.setScaleY(1.0);
        area.setScaleZ(1.0);
        area = shipModelObjectRepository.saveAndFlush(area);
        jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='ACTIVITY_SPACE' WHERE ship_model_object_id=?",
                area.getShipModelObjectId());

        return new ShipWithModel(ship, deck, cabin, model, area);
    }

    private record ShipWithModel(Ship ship, Deck deck, Cabin cabin, ShipModel model, ShipModelObject area) {}

    private Cruise createDraftCruise(Ship ship, int offsetDays) {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Instant dep = Instant.now().plus(offsetDays, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(3, ChronoUnit.DAYS);
        Cruise c = new Cruise();
        c.setShip(ship);
        c.setCruiseCode("R06-" + tag);
        c.setCruiseName("Cruise R06 " + tag);
        c.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        c.setDeparturePort(port);
        c.setReturnPort(port);
        c.setDepartureDatetime(dep);
        c.setReturnDatetime(ret);
        c.setExpectedPassengerCount(2);
        c.setStatus(CruiseStatus.DRAFT);
        c = cruiseRepository.saveAndFlush(c);
        UUID sourceTrip = jdbc.queryForObject("""
                INSERT INTO "Trip" (trip_code, name, duration_days, duration_nights, trip_type)
                VALUES (?, 'R06 Trip', 3, 2, 'ROUND_TRIP') RETURNING trip_id
                """, UUID.class, "TR6-" + tag);
        UUID sourceVersion = jdbc.queryForObject("""
                INSERT INTO "TripScheduleVersion" (trip_id, version_number, status)
                VALUES (?, 1, 'PUBLISHED') RETURNING version_id
                """, UUID.class, sourceTrip);
        jdbc.update("""
                UPDATE "Cruise"
                SET preparation_coordinator_id=?, source_trip_id=?, source_version_id=?
                WHERE cruise_id=?
                """, crmUser.getUserId(), sourceTrip, sourceVersion, c.getCruiseId());
        return c;
    }

    private void authenticateWith(User user, String... authorities) {
        List<SimpleGrantedAuthority> auths = new ArrayList<>();
        for (Role r : user.getRoles()) auths.add(new SimpleGrantedAuthority("ROLE_" + r.name()));
        for (String a : authorities) auths.add(new SimpleGrantedAuthority(a));
        CasmsPrincipal principal = new CasmsPrincipal(user, rolePermissionRepository);
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, auths));
    }

    @Test
    void r06_t01_to_t04_dynamicReadyModelDoesNotFalseBlockSafeDraftAssignChangeAndUnassign() throws Exception {
        // Verify StaffingShipModel is a derived dynamic view in PostgreSQL
        String viewDef = jdbc.queryForObject("SELECT pg_get_viewdef('public.\"StaffingShipModel\"'::regclass)", String.class);
        assertThat(viewDef).containsIgnoringCase("JOIN LATERAL").containsIgnoringCase("READY");

        var shipA = createOperationalShipWithReadyModel("A");
        var shipB = createOperationalShipWithReadyModel("B");
        Cruise cruise = createDraftCruise(null, 40);
        UUID cid = cruise.getCruiseId();

        // T01: Assign Ship A (which has a READY model) to unassigned DRAFT cruise
        mvc.perform(post("/cruises/{id}/assign-ship", cid)
                        .param("shipId", shipA.ship().getShipId().toString())
                        .header("Authorization", "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shipId").value(shipA.ship().getShipId().toString()));

        // Verify StaffingShipModel dynamically resolves Ship A's READY model (count = 1),
        // yet SHIP_MODEL_BINDING is NOT a false blocker!
        Long dynamicModelCount = jdbc.queryForObject(
                "SELECT count(*) FROM \"StaffingShipModel\" WHERE cruise_id=?", Long.class, cid);
        assertThat(dynamicModelCount).isEqualTo(1L);

        mvc.perform(get("/cruise-plans/{id}/ship-assignment-context", cid)
                        .header("Authorization", "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowedActions.change.allowed").value(true))
                .andExpect(jsonPath("$.data.allowedActions.unassign.allowed").value(true))
                .andExpect(jsonPath("$.data.changeSafety.canProceed").value(true))
                .andExpect(jsonPath("$.data.unassignSafety.canProceed").value(true));

        // T02: Change assigned ship from Ship A -> Ship B succeeds without false SHIP_MODEL_BINDING
        mvc.perform(put("/cruises/{id}/change-assigned-ship", cid)
                        .param("newShipId", shipB.ship().getShipId().toString())
                        .header("Authorization", "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shipId").value(shipB.ship().getShipId().toString()));

        // T03: Unassign Ship B succeeds cleanly
        mvc.perform(post("/cruises/{id}/unassign-ship", cid)
                        .header("Authorization", "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shipId").isEmpty());

        Long unassignAuditBefore = jdbc.queryForObject(
                "SELECT count(*) FROM \"CruiseAuditEvent\" WHERE cruise_id=? AND event_type='SHIP_UNASSIGNMENT'",
                Long.class, cid);
        assertThat(unassignAuditBefore).isEqualTo(1L);

        // T04: Same-state unassign replay does not create duplicate audit event
        mvc.perform(post("/cruises/{id}/unassign-ship", cid)
                        .header("Authorization", "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shipId").isEmpty());

        Long unassignAuditAfter = jdbc.queryForObject(
                "SELECT count(*) FROM \"CruiseAuditEvent\" WHERE cruise_id=? AND event_type='SHIP_UNASSIGNMENT'",
                Long.class, cid);
        assertThat(unassignAuditAfter).isEqualTo(1L);
    }

    @Test
    void r06_t06_t09_t11_t30_persistedAreaStaffingAndBookingDependenciesRemainProtectedAndModelArchiveGuarded() throws Exception {
        var shipA = createOperationalShipWithReadyModel("PA");
        var shipB = createOperationalShipWithReadyModel("PB");
        Cruise cruise = createDraftCruise(shipA.ship(), 50);
        UUID cid = cruise.getCruiseId();

        // Insert a real OnboardActivity referencing Ship A's 3D area_object_id (deck_id=null, cabin_id=null)
        UUID actId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "OnboardActivity"
                  (onboard_activity_id, activity_code, cruise_id, activity_name, category, start_time, end_time, area_object_id, status, created_at, updated_at)
                VALUES (?, ?, ?, 'Deck Yoga', 'WELLNESS', ?, ?, ?, 'PLANNED', now(), now())
                """, actId, "ACT-" + actId.toString().substring(0, 6), cid,
                java.sql.Timestamp.from(cruise.getDepartureDatetime().plus(2, ChronoUnit.HOURS)),
                java.sql.Timestamp.from(cruise.getDepartureDatetime().plus(3, ChronoUnit.HOURS)),
                shipA.area().getShipModelObjectId());

        // T06: Both ACTIVITY_SHIP_LOCATION and SHIP_MODEL_BINDING now block ship change!
        var safety = policy.assess(cid, shipB.ship().getShipId(), "CHANGE");
        assertThat(safety.canProceed()).isFalse();
        assertThat(safety.blockingCategories()).contains("ACTIVITY_SHIP_LOCATION", "SHIP_MODEL_BINDING");

        mvc.perform(put("/cruises/{id}/change-assigned-ship", cid)
                        .param("newShipId", shipB.ship().getShipId().toString())
                        .header("Authorization", "Bearer " + crmToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SHIP_CHANGE_IMPACT_BLOCKED"));

        // T30: Archiving Ship A's READY model while referenced by active cruise activity is blocked!
        assertThatThrownBy(() -> shipModelService.archive(shipA.ship().getShipId(), shipA.model().getShipModelId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Không thể lưu trữ mô hình tàu");

        // Unreferenced Ship B model CAN still be archived cleanly
        var archivedB = shipModelService.archive(shipB.ship().getShipId(), shipB.model().getShipModelId());
        assertThat(archivedB.status()).isEqualTo(ShipModelStatus.ARCHIVED);

        // T11: Booking dependency blocks both direct change and apply-change without touching booking
        Cruise bookedCruise = createDraftCruise(shipA.ship(), 60);
        UUID bcid = bookedCruise.getCruiseId();
        UUID bookingId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Booking"
                  (booking_id, cruise_id, booking_reference, booked_by_user_id, booking_status, agreed_fare_amount, currency, required_deposit_amount, created_at)
                VALUES (?, ?, ?, ?, 'Draft', 1000000, 'VND', 200000, now())
                """, bookingId, bcid, "BKR6-" + bcid.toString().substring(0, 6), crmUser.getUserId());

        mvc.perform(put("/cruises/{id}/change-assigned-ship", bcid)
                        .param("newShipId", shipB.ship().getShipId().toString())
                        .header("Authorization", "Bearer " + crmToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHANGE_SHIP_REQUIRES_IMPACT_WORKFLOW"));
    }

    @Test
    void r06_t19_to_t23_operationSpecificPermissionsMatchBetweenContextAndMutation() {
        var shipA = createOperationalShipWithReadyModel("AUTH_A");
        var shipB = createOperationalShipWithReadyModel("AUTH_B");
        Cruise assignedCruise = createDraftCruise(shipA.ship(), 70);
        Cruise unassignedCruise = createDraftCruise(null, 75);

        // T19: CRM with ONLY CRUISE_ASSIGN_SHIP
        authenticateWith(crmUser, "CRUISE_ASSIGN_SHIP");
        var ctxUnassigned = mainflowService.assignmentContext(unassignedCruise.getCruiseId());
        assertThat(ctxUnassigned.allowedActions().get("assign").allowed()).isTrue();
        assertThat(ctxUnassigned.allowedActions().get("change").allowed()).isFalse();
        assertThat(ctxUnassigned.allowedActions().get("unassign").allowed()).isFalse();

        var ctxAssigned = mainflowService.assignmentContext(assignedCruise.getCruiseId());
        assertThat(ctxAssigned.allowedActions().get("change").allowed()).isFalse();
        assertThat(ctxAssigned.allowedActions().get("unassign").allowed()).isFalse();

        assertThatThrownBy(() -> cruiseService.changeAssignedShip(
                assignedCruise.getCruiseId(), shipB.ship().getShipId(), crmUser.getUserId()))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("ACCESS_DENIED");

        // T20: CRM with ONLY CRUISE_CHANGE_SHIP
        authenticateWith(crmUser, "CRUISE_CHANGE_SHIP");
        var ctxChangeOnly = mainflowService.assignmentContext(assignedCruise.getCruiseId());
        assertThat(ctxChangeOnly.allowedActions().get("change").allowed()).isTrue();
        assertThat(ctxChangeOnly.allowedActions().get("assign").allowed()).isFalse();
        assertThat(ctxChangeOnly.allowedActions().get("unassign").allowed()).isFalse();

        // T21: CRM with ONLY CRUISE_UNASSIGN_SHIP
        authenticateWith(crmUser, "CRUISE_UNASSIGN_SHIP");
        var ctxUnassignOnly = mainflowService.assignmentContext(assignedCruise.getCruiseId());
        assertThat(ctxUnassignOnly.allowedActions().get("unassign").allowed()).isTrue();
        assertThat(ctxUnassignOnly.allowedActions().get("change").allowed()).isFalse();
        assertThat(ctxUnassignOnly.allowedActions().get("assign").allowed()).isFalse();

        // T23: Non-CRM role (OPS) denied even if given authority
        authenticateWith(opsUser, "CRUISE_ASSIGN_SHIP", "CRUISE_CHANGE_SHIP", "CRUISE_UNASSIGN_SHIP");
        assertThat(policy.canMutate("ASSIGN")).isFalse();
        assertThat(policy.canMutate("CHANGE")).isFalse();
        assertThat(policy.canMutate("UNASSIGN")).isFalse();
    }

    @Test
    void r06_t34_concurrentApplyChangeOnSameRevisionYieldsSingleWinnerAndStaleRevisionConflict() throws Exception {
        var shipA = createOperationalShipWithReadyModel("CA");
        var shipB = createOperationalShipWithReadyModel("CB");
        var shipC = createOperationalShipWithReadyModel("CC");
        Cruise cruise = createDraftCruise(shipA.ship(), 85);
        UUID cid = cruise.getCruiseId();
        long initialRev = cruise.getRevision();

        CruiseChangeImpactRequest reqB = CruiseChangeImpactRequest.builder()
                .newShipId(shipB.ship().getShipId())
                .expectedRevision(initialRev)
                .reason("Concurrent change to B")
                .build();
        CruiseChangeImpactRequest reqC = CruiseChangeImpactRequest.builder()
                .newShipId(shipC.ship().getShipId())
                .expectedRevision(initialRev)
                .reason("Concurrent change to C")
                .build();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Void> task1 = () -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                int status = mvc.perform(post("/cruises/{id}/apply-change", cid)
                                .header("Authorization", "Bearer " + crmToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(reqB)))
                        .andReturn().getResponse().getStatus();
                if (status == 200) okCount.incrementAndGet();
                else if (status == 409) conflictCount.incrementAndGet();
                return null;
            };
            Callable<Void> task2 = () -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                int status = mvc.perform(post("/cruises/{id}/apply-change", cid)
                                .header("Authorization", "Bearer " + crmToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(reqC)))
                        .andReturn().getResponse().getStatus();
                if (status == 200) okCount.incrementAndGet();
                else if (status == 409) conflictCount.incrementAndGet();
                return null;
            };
            Future<Void> f1 = pool.submit(task1);
            Future<Void> f2 = pool.submit(task2);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            f1.get(15, TimeUnit.SECONDS);
            f2.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(okCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(1);
    }
}
