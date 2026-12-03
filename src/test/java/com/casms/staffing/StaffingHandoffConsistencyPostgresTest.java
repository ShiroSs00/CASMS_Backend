package com.casms.staffing;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.CruiseShipFixtures;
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
import com.casms.ship.service.CruiseServiceLocationService;
import com.casms.ship.service.CruiseWorkHandoffService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
 * Real PostgreSQL 16 integration & concurrency test suite for R03 (CPA-05):
 * Cruise Planning Role Handoff & Staffing V2 Consistency.
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:casms_ci}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:ci-casms-r03}",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
class StaffingHandoffConsistencyPostgresTest {

    @Autowired private StaffingWorkflowService staffing;
    @Autowired private CruiseWorkHandoffService handoffs;
    @Autowired private CruiseServiceLocationService serviceLocations;
    @Autowired private UserRepository userRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private JdbcTemplate jdbc;

    private Port departurePort;
    private Port arrivalPort;

    private CasmsPrincipal crm;
    private CasmsPrincipal asm1;
    private CasmsPrincipal asm2;
    private CasmsPrincipal shm1;
    private CasmsPrincipal shm2;
    private CasmsPrincipal shmUnassigned;
    private CasmsPrincipal hr;
    private CasmsPrincipal ops;
    private User onboardStaff1;

    @BeforeEach
    void setUpActors() {
        departurePort = createPort("R03D");
        arrivalPort = createPort("R03A");
        crm = createPrincipal("r03_crm", Role.CRUISE_MANAGER, "CRUISE_PREPARATION_SUBMIT", "CRUISE_PREPARATION_READ");
        asm1 = createPrincipal("r03_asm1", Role.ACTIVITY_SERVICE_MANAGER, "CRUISE_PREPARATION_READ");
        asm2 = createPrincipal("r03_asm2", Role.ACTIVITY_SERVICE_MANAGER, "CRUISE_PREPARATION_READ");
        shm1 = createPrincipal("r03_shm1", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ");
        shm2 = createPrincipal("r03_shm2", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ");
        shmUnassigned = createPrincipal("r03_shm_un", Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ");
        hr = createPrincipal("r03_hr", Role.HR_MANAGER, "CRUISE_STAFF_ASSIGN", "CRUISE_PREPARATION_READ");
        ops = createPrincipal("r03_ops", Role.OPERATIONS_MANAGER, "CRUISE_VALIDATE", "CRUISE_PREPARATION_READ");
        onboardStaff1 = createUserWithRole("r03_staff1", Role.ONBOARD_STAFF);
    }

    private Port createPort(String prefix) {
        String code = prefix + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
        Port port = new Port();
        port.setPortCode(code);
        port.setPortName("Port " + code);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        return portRepository.saveAndFlush(port);
    }

    private User createUserWithRole(String prefix, Role... roles) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
        User user = new User();
        user.setUsername(uniq);
        user.setEmail(uniq + "@casms.local");
        user.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        user.setStatus(UserStatus.ACTIVE);
        user.setRoles(Set.of(roles));
        return userRepository.saveAndFlush(user);
    }

    private CasmsPrincipal createPrincipal(String prefix, Role role, String... authorities) {
        User user = createUserWithRole(prefix, role);
        return new CasmsPrincipal(user, rolePermissionRepository);
    }

    private CasmsPrincipal principalFor(User user, Set<Role> roles, String... authorities) {
        user.setRoles(roles);
        user = userRepository.saveAndFlush(user);
        return new CasmsPrincipal(user, rolePermissionRepository);
    }

    private record ReadyFixture(UUID cruiseId, UUID shipId, UUID deckId, UUID areaId, UUID terminalId, long scheduleRev) {}

    private ReadyFixture createReadyCruiseFixture(boolean assignShipManager) {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Ship ship = new Ship();
        ship.setShipCode("SR3-" + tag);
        ship.setShipName("Ship R03 " + tag);
        ship.setTotalCapacity(200);
        ship.setTotalDecks(2);
        ship.setStatus(ShipStatus.READY);
        ship.setCreatedByShipManagerId(shm1.getUserId());
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(1);
        deck.setDeckName("Main Deck");
        deck = deckRepository.saveAndFlush(deck);

        Cabin cabin = new Cabin();
        cabin.setShip(ship);
        cabin.setDeck(deck);
        cabin.setCabinNumber("R03-" + UUID.randomUUID().toString().substring(0, 4));
        cabin.setCabinType(CabinType.INTERIOR);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        cabinRepository.saveAndFlush(cabin);

        UUID modelId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModel" (ship_model_id, ship_id, version, file_uri, file_format, status)
                VALUES (?, ?, '1.0', 's3://r03/model.glb', 'GLB', 'READY')
                """, modelId, ship.getShipId());

        UUID areaId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject"
                    (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, area_usage)
                VALUES (?, ?, ?, 'Main Lounge', 'FACILITY', ?, 'SERVICE')
                """, areaId, modelId, "area_" + areaId.toString().substring(0, 6), deck.getDeckId());

        UUID terminalId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "PosTerminal"
                    (terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled)
                VALUES (?, ?, ?, ?, 'POS Lounge', 'hash', ARRAY['SERVICE_READ'], true)
                """, terminalId, ship.getShipId(), areaId, "POS-" + terminalId.toString().substring(0, 6));
        jdbc.update("""
                INSERT INTO "PosTerminalArea" (terminal_id, area_object_id, enabled)
                VALUES (?, ?, true) ON CONFLICT DO NOTHING
                """, terminalId, areaId);

        Cruise cruise = new Cruise();
        cruise.setShip(ship);
        cruise.setCruiseCode("R03-" + tag);
        cruise.setCruiseName("Ha Long R03 Test");
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(departurePort);
        cruise.setReturnPort(arrivalPort);
        cruise.setDepartureDatetime(Instant.now().plus(30, ChronoUnit.DAYS));
        cruise.setReturnDatetime(Instant.now().plus(33, ChronoUnit.DAYS));
        cruise.setStatus(CruiseStatus.DRAFT);
        cruise = cruiseRepository.saveAndFlush(cruise);

        jdbc.update("""
                UPDATE "Cruise"
                SET preparation_coordinator_id=?, operating_budget_vnd=?
                WHERE cruise_id=?
                """, crm.getUserId(), new BigDecimal("50000000"), cruise.getCruiseId());

        if (assignShipManager) {
            assignCruiseStaff(cruise.getCruiseId(), shm1.getUserId(), "SHIP_MANAGER");
        }
        long rev = jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, cruise.getCruiseId());
        return new ReadyFixture(cruise.getCruiseId(), ship.getShipId(), deck.getDeckId(), areaId, terminalId, rev);
    }

    private void assignCruiseStaff(UUID cruiseId, UUID userId, String roleInCruise) {
        jdbc.update("""
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (gen_random_uuid(), ?, ?, ?, 'ACTIVE', now())
                """, cruiseId, userId, roleInCruise);
    }

    private StaffingWorkflowService.Snapshot advanceToPendingShipReview(ReadyFixture fx) {
        var submitted = staffing.submit(fx.cruiseId(), new StaffingWorkflowService.CreateRequest(fx.scheduleRev(), List.of()), crm);
        assertEquals("PENDING_ASM", submitted.status());
        assertEquals("V2", submitted.workflowVersion());

        var handoffRev = jdbc.queryForObject("""
                SELECT revision FROM "CruiseWorkHandoff" WHERE cruise_id=? AND work_group='ASM'
                """, Long.class, fx.cruiseId());
        var accepted = handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, handoffRev, null, asm1);
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.COMPLETE, accepted.revision(), "ASM done", asm1);
        return staffing.detail(submitted.id(), crm);
    }

    private StaffingWorkflowService.Snapshot advanceToSentToHr(ReadyFixture fx, StaffingWorkflowService.Snapshot pendingShip) {
        var saved = staffing.saveShipPlan(pendingShip.id(),
                new StaffingWorkflowService.ShipPlanInput(
                        pendingShip.revision(),
                        List.of(fx.areaId()),
                        List.of(new StaffingWorkflowService.NeedInput(fx.areaId(), "ONBOARD_STAFF", 1))),
                shm1);
        var posPlaced = staffing.placeAreaPos(pendingShip.id(), fx.areaId(),
                new StaffingWorkflowService.AreaPosInput(fx.terminalId(), saved.request().revision()), shm1);
        return staffing.transition(pendingShip.id(), "SHIP_CHECKED",
                new StaffingWorkflowService.ReviewRequest(posPlaced.request().revision(), null), shm1);
    }

    private StaffingWorkflowService.Snapshot advanceToHrSubmitted(ReadyFixture fx, StaffingWorkflowService.Snapshot sentToHr) {
        UUID needId = sentToHr.needs().getFirst().needId();
        var assigned = staffing.assignNeed(sentToHr.id(), needId, onboardStaff1.getUserId(),
                new StaffingWorkflowService.NeedAssignmentInput(sentToHr.revision(), true), hr);
        return staffing.transition(sentToHr.id(), "HR_SUBMITTED",
                new StaffingWorkflowService.ReviewRequest(assigned.revision(), null), hr);
    }

    private StaffingWorkflowService.Snapshot advanceToOpsApproved(ReadyFixture fx) {
        var pendingShip = advanceToPendingShipReview(fx);
        var sentToHr = advanceToSentToHr(fx, pendingShip);
        var hrSub = advanceToHrSubmitted(fx, sentToHr);
        var shipConf = staffing.transition(hrSub.id(), "SHIP_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(hrSub.revision(), null), shm1);
        var plannerConf = staffing.transition(shipConf.id(), "PLANNER_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(shipConf.revision(), null), crm);
        return staffing.transition(plannerConf.id(), "OPS_APPROVED",
                new StaffingWorkflowService.ReviewRequest(plannerConf.revision(), null), ops);
    }

    private void assertPipelineDetailConsistent(UUID requestId, String expectedStatus,
                                                boolean shmCanRead, boolean hrCanRead, boolean opsCanRead) {
        // CRM coordinator always sees & reads
        assertTrue(staffing.pipeline(crm).stream().anyMatch(s -> s.id().equals(requestId)),
                "CRM pipeline should include request in " + expectedStatus);
        assertEquals(expectedStatus, staffing.detail(requestId, crm).status());
        assertEquals(expectedStatus, staffing.reviewDetails(requestId, crm).request().status());

        // Assigned Ship Manager
        boolean shmInPipeline = staffing.pipeline(shm1).stream().anyMatch(s -> s.id().equals(requestId));
        assertEquals(shmCanRead, shmInPipeline, "SHM pipeline mismatch at " + expectedStatus);
        if (shmCanRead) {
            assertEquals(expectedStatus, staffing.detail(requestId, shm1).status());
            assertEquals(expectedStatus, staffing.reviewDetails(requestId, shm1).request().status());
        } else {
            BusinessException ex = assertThrows(BusinessException.class, () -> staffing.detail(requestId, shm1));
            assertEquals("STAFFING_READ_FORBIDDEN", ex.getCode());
        }

        // Unassigned Ship Manager NEVER sees or reads
        assertFalse(staffing.pipeline(shmUnassigned).stream().anyMatch(s -> s.id().equals(requestId)));
        BusinessException unEx = assertThrows(BusinessException.class, () -> staffing.detail(requestId, shmUnassigned));
        assertEquals("STAFFING_READ_FORBIDDEN", unEx.getCode());

        // HR Manager
        boolean hrInPipeline = staffing.pipeline(hr).stream().anyMatch(s -> s.id().equals(requestId));
        assertEquals(hrCanRead, hrInPipeline, "HR pipeline mismatch at " + expectedStatus);
        if (hrCanRead) {
            assertEquals(expectedStatus, staffing.detail(requestId, hr).status());
            assertEquals(expectedStatus, staffing.reviewDetails(requestId, hr).request().status());
        } else {
            BusinessException ex = assertThrows(BusinessException.class, () -> staffing.detail(requestId, hr));
            assertEquals("STAFFING_READ_FORBIDDEN", ex.getCode());
        }

        // Operations Manager
        boolean opsInPipeline = staffing.pipeline(ops).stream().anyMatch(s -> s.id().equals(requestId));
        assertEquals(opsCanRead, opsInPipeline, "OPS pipeline mismatch at " + expectedStatus);
        if (opsCanRead) {
            assertEquals(expectedStatus, staffing.detail(requestId, ops).status());
            assertEquals(expectedStatus, staffing.reviewDetails(requestId, ops).request().status());
        } else {
            BusinessException ex = assertThrows(BusinessException.class, () -> staffing.detail(requestId, ops));
            assertEquals("STAFFING_READ_FORBIDDEN", ex.getCode());
        }
    }

    @Test
    @DisplayName("R03-T01/T09/T13/T14/T16/T17/T28/T33/T34: Full V2 happy path, pipeline=detail parity & notifications")
    void testFullV2HappyPathPipelineParityAndNotifications() {
        ReadyFixture fx = createReadyCruiseFixture(true);

        // 1. CRM submit -> PENDING_ASM
        var submitted = staffing.submit(fx.cruiseId(), new StaffingWorkflowService.CreateRequest(fx.scheduleRev(), List.of()), crm);
        assertEquals("PENDING_ASM", submitted.status());
        assertPipelineDetailConsistent(submitted.id(), "PENDING_ASM", false, false, false);
        assertTrue(countNotifications(asm1.getUserId(), "STAFFING_WORKFLOW") >= 1);

        // 2. ASM accept & complete -> PENDING_SHIP_REVIEW
        Long handoffRev = jdbc.queryForObject("""
                SELECT revision FROM "CruiseWorkHandoff" WHERE cruise_id=? AND work_group='ASM'
                """, Long.class, fx.cruiseId());
        var accepted = handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, handoffRev, null, asm1);
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.COMPLETE, accepted.revision(), "Completed program", asm1);

        var pendingShip = staffing.detail(submitted.id(), shm1);
        assertEquals("PENDING_SHIP_REVIEW", pendingShip.status());
        assertPipelineDetailConsistent(submitted.id(), "PENDING_SHIP_REVIEW", true, false, false);
        assertTrue(staffing.inbox(shm1).stream().anyMatch(s -> s.id().equals(submitted.id())));
        assertTrue(countNotifications(shm1.getUserId(), "STAFFING_WORKFLOW") >= 1);

        // 3. SHM saves plan, places POS, SHIP_CHECKED -> SENT_TO_HR (auto handoff AC2/RG-12)
        var sentToHr = advanceToSentToHr(fx, pendingShip);
        assertEquals("SENT_TO_HR", sentToHr.status());
        assertPipelineDetailConsistent(submitted.id(), "SENT_TO_HR", true, true, false);
        assertTrue(staffing.inbox(hr).stream().anyMatch(s -> s.id().equals(submitted.id())));
        assertTrue(countNotifications(hr.getUserId(), "STAFFING_WORKFLOW") >= 1);

        // HR cannot submit with missing coverage (R03-T12)
        BusinessException shortage = assertThrows(BusinessException.class, () ->
                staffing.transition(sentToHr.id(), "HR_SUBMITTED",
                        new StaffingWorkflowService.ReviewRequest(sentToHr.revision(), null), hr));
        assertEquals("STAFFING_CREW_SHORTAGE", shortage.getCode());

        // 4. HR assigns staff & submits -> HR_SUBMITTED
        var hrSub = advanceToHrSubmitted(fx, sentToHr);
        assertEquals("HR_SUBMITTED", hrSub.status());
        assertPipelineDetailConsistent(submitted.id(), "HR_SUBMITTED", true, true, false);
        assertTrue(staffing.inbox(shm1).stream().anyMatch(s -> s.id().equals(submitted.id())));

        // 5. SHM 2nd review -> SHIP_CONFIRMED
        var shipConf = staffing.transition(hrSub.id(), "SHIP_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(hrSub.revision(), null), shm1);
        assertEquals("SHIP_CONFIRMED", shipConf.status());
        assertPipelineDetailConsistent(submitted.id(), "SHIP_CONFIRMED", true, true, false);
        assertTrue(staffing.inbox(crm).stream().anyMatch(s -> s.id().equals(submitted.id())));

        // 6. CRM review -> PLANNER_CONFIRMED
        var plannerConf = staffing.transition(shipConf.id(), "PLANNER_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(shipConf.revision(), null), crm);
        assertEquals("PLANNER_CONFIRMED", plannerConf.status());
        assertPipelineDetailConsistent(submitted.id(), "PLANNER_CONFIRMED", true, true, true);
        assertTrue(staffing.inbox(ops).stream().anyMatch(s -> s.id().equals(submitted.id())));
        assertTrue(countNotifications(ops.getUserId(), "STAFFING_WORKFLOW") >= 1);

        // 7. OPS approve -> OPS_APPROVED (Cruise remains DRAFT, NOT auto-Ready/Open Sale)
        var approved = staffing.transition(plannerConf.id(), "OPS_APPROVED",
                new StaffingWorkflowService.ReviewRequest(plannerConf.revision(), null), ops);
        assertEquals("OPS_APPROVED", approved.status());
        assertPipelineDetailConsistent(submitted.id(), "OPS_APPROVED", true, true, true);
        String cruiseStatus = jdbc.queryForObject("SELECT status::text FROM \"Cruise\" WHERE cruise_id=?", String.class, fx.cruiseId());
        assertEquals("DRAFT", cruiseStatus, "OPS_APPROVED must NOT auto-approve Cruise Plan or Open Sale");
    }

    @Test
    @DisplayName("R03-T02: Concurrent CRM submit creates only one open StaffingRequest")
    void testConcurrentCrmSubmitOnlyCreatesOneOpenRequest() throws Exception {
        ReadyFixture fx = createReadyCruiseFixture(true);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<String> task = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            try {
                staffing.submit(fx.cruiseId(), new StaffingWorkflowService.CreateRequest(fx.scheduleRev(), List.of()), crm);
                return "OK";
            } catch (BusinessException ex) {
                return ex.getCode();
            }
        };
        try {
            Future<String> f1 = pool.submit(task);
            Future<String> f2 = pool.submit(task);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<String> results = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter("OK"::equals).count(), "Results: " + results);
            assertEquals(1, results.stream().filter("STAFFING_OPEN_REQUEST_EXISTS"::equals).count(), "Results: " + results);
            int openCount = jdbc.queryForObject("""
                    SELECT count(*) FROM "StaffingRequest" WHERE cruise_id=? AND status NOT IN ('CANCELLED','RETURNED')
                    """, Integer.class, fx.cruiseId());
            assertEquals(1, openCount);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("R03-T03: Concurrent ASM accept only allows one assignee")
    void testConcurrentAsmAcceptOnlyOneWins() throws Exception {
        ReadyFixture fx = createReadyCruiseFixture(true);
        staffing.submit(fx.cruiseId(), new StaffingWorkflowService.CreateRequest(fx.scheduleRev(), List.of()), crm);
        long rev = jdbc.queryForObject("""
                SELECT revision FROM "CruiseWorkHandoff" WHERE cruise_id=? AND work_group='ASM'
                """, Long.class, fx.cruiseId());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<String> run1 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            try {
                handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                        CruiseWorkHandoffService.Action.ACCEPT, rev, null, asm1);
                return "OK";
            } catch (BusinessException ex) {
                return ex.getCode();
            }
        };
        Callable<String> run2 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            try {
                handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                        CruiseWorkHandoffService.Action.ACCEPT, rev, null, asm2);
                return "OK";
            } catch (BusinessException ex) {
                return ex.getCode();
            }
        };
        try {
            Future<String> f1 = pool.submit(run1);
            Future<String> f2 = pool.submit(run2);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<String> results = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter("OK"::equals).count(), "Results: " + results);
            assertEquals(1, results.stream().filter("HANDOFF_CHANGED"::equals).count(), "Results: " + results);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("R03-T05/T06: Missing Ship Manager enters HR queue and notifies HR; unauthorized SHM is rejected")
    void testMissingShipManagerQueueAndNotification() {
        ReadyFixture fx = createReadyCruiseFixture(false);
        var pendingShip = advanceToPendingShipReview(fx);
        assertEquals("PENDING_SHIP_REVIEW", pendingShip.status());

        assertTrue(staffing.cruisesWithoutShipManager(hr).stream().anyMatch(c -> c.cruiseId().equals(fx.cruiseId())));
        assertTrue(countNotifications(hr.getUserId(), "STAFFING_SHIP_MANAGER_NEEDED") >= 1);

        BusinessException readDenied = assertThrows(BusinessException.class, () -> staffing.detail(pendingShip.id(), shm1));
        assertEquals("STAFFING_READ_FORBIDDEN", readDenied.getCode());
    }

    @Test
    @DisplayName("R03-T11/T18..T23: All return actions validate reason, clear/preserve state, and invalidate after OPS_APPROVED")
    void testAllReturnActionsAndInvalidation() {
        ReadyFixture fx = createReadyCruiseFixture(true);
        var pendingShip = advanceToPendingShipReview(fx);

        // Blank reason rejected
        BusinessException blank = assertThrows(BusinessException.class, () ->
                staffing.transition(pendingShip.id(), "SHIP_RETURN_ASM",
                        new StaffingWorkflowService.ReviewRequest(pendingShip.revision(), "   "), shm1));
        assertEquals("STAFFING_RETURN_REASON_REQUIRED", blank.getCode());

        // SHIP_RETURN_ASM -> PENDING_ASM
        var returnedAsm = staffing.transition(pendingShip.id(), "SHIP_RETURN_ASM",
                new StaffingWorkflowService.ReviewRequest(pendingShip.revision(), "Need lounge schedule"), shm1);
        assertEquals("PENDING_ASM", returnedAsm.status());
        assertEquals("Need lounge schedule", returnedAsm.returnReason());

        // ASM completes again -> PENDING_SHIP_REVIEW
        long asmRev = jdbc.queryForObject("""
                SELECT revision FROM "CruiseWorkHandoff" WHERE cruise_id=? AND work_group='ASM'
                """, Long.class, fx.cruiseId());
        var reAccepted = handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, asmRev, null, asm1);
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.COMPLETE, reAccepted.revision(), "Updated schedule", asm1);

        var sentToHr = advanceToSentToHr(fx, staffing.detail(pendingShip.id(), shm1));

        // HR_RETURN_SHIP -> PENDING_SHIP_REVIEW (clears fingerprint & need assignments)
        UUID needId = sentToHr.needs().getFirst().needId();
        var withAssignment = staffing.assignNeed(sentToHr.id(), needId, onboardStaff1.getUserId(),
                new StaffingWorkflowService.NeedAssignmentInput(sentToHr.revision(), true), hr);
        var returnedShip = staffing.transition(withAssignment.id(), "HR_RETURN_SHIP",
                new StaffingWorkflowService.ReviewRequest(withAssignment.revision(), "Recheck headcount"), hr);
        assertEquals("PENDING_SHIP_REVIEW", returnedShip.status());
        assertEquals("Recheck headcount", returnedShip.returnReason());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"StaffingNeedAssignment\" WHERE request_id=?", Integer.class, returnedShip.id()));

        // Re-check ship -> SENT_TO_HR -> HR_SUBMITTED -> RETURNED (SHM 2nd review -> HR)
        var sentAgain = staffing.transition(returnedShip.id(), "SHIP_CHECKED",
                new StaffingWorkflowService.ReviewRequest(returnedShip.revision(), null), shm1);
        var hrSub = advanceToHrSubmitted(fx, sentAgain);
        var returnedHr = staffing.transition(hrSub.id(), "RETURNED",
                new StaffingWorkflowService.ReviewRequest(hrSub.revision(), "Swap shift staff"), shm1);
        assertEquals("SENT_TO_HR", returnedHr.status());
        assertEquals("Swap shift staff", returnedHr.returnReason());

        // HR resubmits -> SHM confirms -> CRM_RETURN_HR -> SENT_TO_HR
        var hrSub2 = staffing.transition(returnedHr.id(), "HR_SUBMITTED",
                new StaffingWorkflowService.ReviewRequest(returnedHr.revision(), null), hr);
        var shipConf = staffing.transition(hrSub2.id(), "SHIP_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(hrSub2.revision(), null), shm1);
        var crmReturnedHr = staffing.transition(shipConf.id(), "CRM_RETURN_HR",
                new StaffingWorkflowService.ReviewRequest(shipConf.revision(), "Need backup staff"), crm);
        assertEquals("SENT_TO_HR", crmReturnedHr.status());
        assertEquals("Need backup staff", crmReturnedHr.returnReason());

        // Advance to PLANNER_CONFIRMED -> OPS_RETURN_CRM -> SHIP_CONFIRMED
        var hrSub3 = staffing.transition(crmReturnedHr.id(), "HR_SUBMITTED",
                new StaffingWorkflowService.ReviewRequest(crmReturnedHr.revision(), null), hr);
        var shipConf2 = staffing.transition(hrSub3.id(), "SHIP_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(hrSub3.revision(), null), shm1);
        var plannerConf = staffing.transition(shipConf2.id(), "PLANNER_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(shipConf2.revision(), null), crm);
        var opsReturnedCrm = staffing.transition(plannerConf.id(), "OPS_RETURN_CRM",
                new StaffingWorkflowService.ReviewRequest(plannerConf.revision(), "Confirm cabin lead"), ops);
        assertEquals("SHIP_CONFIRMED", opsReturnedCrm.status());
        assertEquals("Confirm cabin lead", opsReturnedCrm.returnReason());

        // Re-submit to OPS_APPROVED, then CRM_RETURN_SHIP invalidates OPS approval
        var plannerConf2 = staffing.transition(opsReturnedCrm.id(), "PLANNER_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(opsReturnedCrm.revision(), null), crm);
        var approved = staffing.transition(plannerConf2.id(), "OPS_APPROVED",
                new StaffingWorkflowService.ReviewRequest(plannerConf2.revision(), null), ops);
        assertEquals("OPS_APPROVED", approved.status());

        var invalidated = staffing.transition(approved.id(), "CRM_RETURN_SHIP",
                new StaffingWorkflowService.ReviewRequest(approved.revision(), "Ship deck changed"), crm);
        assertEquals("PENDING_SHIP_REVIEW", invalidated.status());
        assertEquals("Ship deck changed", invalidated.returnReason());
        UUID opsApprover = jdbc.queryForObject("SELECT ops_approved_by FROM \"StaffingRequest\" WHERE request_id=?", UUID.class, approved.id());
        assertNull(opsApprover);
    }

    @Test
    @DisplayName("R03-T15/T29: Stale ship plan blocks OPS_APPROVED and enables CRM_RETURN_SHIP; Ship Manager replacement invalidates plan")
    void testShipManagerReplacementMakesPlanStale() {
        ReadyFixture fx = createReadyCruiseFixture(true);
        var pendingShip = advanceToPendingShipReview(fx);
        var sentToHr = advanceToSentToHr(fx, pendingShip);
        var hrSub = advanceToHrSubmitted(fx, sentToHr);
        var shipConf = staffing.transition(hrSub.id(), "SHIP_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(hrSub.revision(), null), shm1);
        var plannerConf = staffing.transition(shipConf.id(), "PLANNER_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(shipConf.revision(), null), crm);

        // While NOT stale, CRM_RETURN_SHIP from PLANNER_CONFIRMED is forbidden
        BusinessException notStale = assertThrows(BusinessException.class, () ->
                staffing.transition(plannerConf.id(), "CRM_RETURN_SHIP",
                        new StaffingWorkflowService.ReviewRequest(plannerConf.revision(), "Try return"), crm));
        assertEquals("STAFFING_INVALID_TRANSITION", notStale.getCode());

        // Mutate POS terminal permissions -> ship plan fingerprint becomes stale while status stays PLANNER_CONFIRMED
        jdbc.update("""
                UPDATE "PosTerminal" SET permissions = ARRAY['SERVICE_READ', 'SERVICE_SALE']
                WHERE terminal_id=?
                """, fx.terminalId());

        var staleSnapshot = staffing.detail(plannerConf.id(), crm);
        assertEquals("PLANNER_CONFIRMED", staleSnapshot.status());
        assertTrue(staleSnapshot.shipPlanStale(), "Changing POS permissions must mark shipPlanStale=true");

        // OPS_APPROVED is blocked by stale plan
        BusinessException staleEx = assertThrows(BusinessException.class, () ->
                staffing.transition(staleSnapshot.id(), "OPS_APPROVED",
                        new StaffingWorkflowService.ReviewRequest(staleSnapshot.revision(), null), ops));
        assertEquals("STAFFING_SHIP_REVIEW_STALE", staleEx.getCode());

        // CRM_RETURN_SHIP is now allowed from PLANNER_CONFIRMED to let SHM re-verify
        var returnedToShm = staffing.transition(staleSnapshot.id(), "CRM_RETURN_SHIP",
                new StaffingWorkflowService.ReviewRequest(staleSnapshot.revision(), "POS config changed; re-verify"), crm);
        assertEquals("PENDING_SHIP_REVIEW", returnedToShm.status());

        // Replacing active Ship Manager switches pipeline/detail scope cleanly to shm2
        jdbc.update("""
                UPDATE "CruiseStaff" SET status='REMOVED'
                WHERE cruise_id=? AND user_id=? AND role_in_cruise='SHIP_MANAGER'
                """, fx.cruiseId(), shm1.getUserId());
        assignCruiseStaff(fx.cruiseId(), shm2.getUserId(), "SHIP_MANAGER");

        assertTrue(staffing.pipeline(shm2).stream().anyMatch(s -> s.id().equals(returnedToShm.id())));
        assertFalse(staffing.pipeline(shm1).stream().anyMatch(s -> s.id().equals(returnedToShm.id())));
    }

    @Test
    @DisplayName("R03-T24/T25/T26/T27: Stale revision, concurrent OPS approve vs return, and multi-role maker-checker")
    void testStaleRevisionConcurrentOpsAndMakerChecker() throws Exception {
        // Grant crm user both CRUISE_MANAGER & OPERATIONS_MANAGER BEFORE workflow starts
        User crmUser = userRepository.findById(crm.getUserId()).orElseThrow();
        CasmsPrincipal crmAndOps = principalFor(crmUser, Set.of(Role.CRUISE_MANAGER, Role.OPERATIONS_MANAGER));

        ReadyFixture fx = createReadyCruiseFixture(true);
        var pendingShip = advanceToPendingShipReview(fx);
        var sentToHr = advanceToSentToHr(fx, pendingShip);
        var hrSub = advanceToHrSubmitted(fx, sentToHr);
        var shipConf = staffing.transition(hrSub.id(), "SHIP_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(hrSub.revision(), null), shm1);
        var plannerConf = staffing.transition(shipConf.id(), "PLANNER_CONFIRMED",
                new StaffingWorkflowService.ReviewRequest(shipConf.revision(), null), crmAndOps);

        // Stale revision rejected
        BusinessException staleRev = assertThrows(BusinessException.class, () ->
                staffing.transition(plannerConf.id(), "OPS_APPROVED",
                        new StaffingWorkflowService.ReviewRequest(plannerConf.revision() - 1, null), ops));
        assertEquals("STAFFING_REVISION_CONFLICT", staleRev.getCode());

        // Multi-role self-approval rejected (same user submitted as CRM cannot approve as OPS)
        BusinessException selfApprove = assertThrows(BusinessException.class, () ->
                staffing.transition(plannerConf.id(), "OPS_APPROVED",
                        new StaffingWorkflowService.ReviewRequest(plannerConf.revision(), null), crmAndOps));
        assertEquals("STAFFING_SELF_APPROVAL", selfApprove.getCode());

        // Concurrent OPS_APPROVED vs OPS_RETURN_CRM on same revision -> exactly 1 wins
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<String> approveTask = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            try {
                staffing.transition(plannerConf.id(), "OPS_APPROVED",
                        new StaffingWorkflowService.ReviewRequest(plannerConf.revision(), null), ops);
                return "APPROVED";
            } catch (BusinessException ex) {
                return ex.getCode();
            }
        };
        Callable<String> returnTask = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            try {
                staffing.transition(plannerConf.id(), "OPS_RETURN_CRM",
                        new StaffingWorkflowService.ReviewRequest(plannerConf.revision(), "Recheck"), ops);
                return "RETURNED";
            } catch (BusinessException ex) {
                return ex.getCode();
            }
        };
        try {
            Future<String> f1 = pool.submit(approveTask);
            Future<String> f2 = pool.submit(returnTask);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<String> results = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            long wins = results.stream().filter(r -> "APPROVED".equals(r) || "RETURNED".equals(r)).count();
            long conflicts = results.stream().filter("STAFFING_REVISION_CONFLICT"::equals).count();
            assertEquals(1, wins, "Results: " + results);
            assertEquals(1, conflicts, "Results: " + results);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("R03-T30/T31: LEGACY workflow_version pipeline/detail scoping remains compatible")
    void testLegacyPipelineAndDetailCompatibility() {
        ReadyFixture fx = createReadyCruiseFixture(true);
        UUID legacyId = jdbc.queryForObject("""
                INSERT INTO "StaffingRequest"
                    (cruise_id, schedule_revision, requested_by, status, ship_review_workflow, asm_program_workflow, workflow_version)
                VALUES (?, ?, ?, 'SENT_TO_HR', false, false, 'LEGACY') RETURNING request_id
                """, UUID.class, fx.cruiseId(), fx.scheduleRev(), crm.getUserId());

        assertTrue(staffing.pipeline(hr).stream().anyMatch(s -> s.id().equals(legacyId)));
        assertEquals("LEGACY", staffing.detail(legacyId, hr).workflowVersion());

        // OPS should NOT see LEGACY SENT_TO_HR in pipeline or detail
        assertFalse(staffing.pipeline(ops).stream().anyMatch(s -> s.id().equals(legacyId)));
        BusinessException opsEx = assertThrows(BusinessException.class, () -> staffing.detail(legacyId, ops));
        assertEquals("STAFFING_READ_FORBIDDEN", opsEx.getCode());
    }

    private record MultiDeckServiceFixture(
            ReadyFixture base, UUID modelId, UUID deckBId, UUID areaBId, UUID posBId, UUID serviceId) {}

    private MultiDeckServiceFixture addDeckBAndPlannedService(ReadyFixture fx) {
        UUID modelId = jdbc.queryForObject(
                "SELECT ship_model_id FROM \"ShipModel\" WHERE ship_id=? AND status='READY' LIMIT 1",
                UUID.class, fx.shipId());
        Deck deckB = new Deck();
        deckB.setShip(shipRepository.findById(fx.shipId()).orElseThrow());
        deckB.setDeckNumber(2);
        deckB.setDeckName("Sun Deck B");
        deckB = deckRepository.saveAndFlush(deckB);

        UUID areaBId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject"
                    (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, area_usage)
                VALUES (?, ?, ?, 'Sky Bar B', 'FACILITY', ?, 'SERVICE')
                """, areaBId, modelId, "area_b_" + areaBId.toString().substring(0, 6), deckB.getDeckId());

        // POS B on same ship with SERVICE_READ, intentionally NO PosTerminalArea link to areaBId yet
        UUID posBId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "PosTerminal"
                    (terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled)
                VALUES (?, ?, ?, ?, 'POS Sky B', 'hash', ARRAY['SERVICE_READ'], true)
                """, posBId, fx.shipId(), fx.areaId(), "POSB-" + posBId.toString().substring(0, 6));

        // ACTIVE Service + ServiceOperationPolicy + ServiceSchedule on cruise (NO DeckServiceAssignment / AreaServiceAssignment!)
        UUID serviceId = UUID.randomUUID();
        String svcCode = "SVC-" + serviceId.toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO "Service"
                    (service_id, service_code, service_name, service_type, price, currency_code, capacity, status, requires_schedule, created_at, updated_at)
                VALUES (?, ?, 'Cocktail Lounge', 'DINING', 250000, 'VND', 40, 'ACTIVE', true, now(), now())
                """, serviceId, svcCode);
        jdbc.update("""
                INSERT INTO "ServiceOperationPolicy" (service_id, permissions)
                VALUES (?, ARRAY['SERVICE_READ'])
                """, serviceId);
        jdbc.update("""
                INSERT INTO "ServiceSchedule"
                    (service_schedule_id, schedule_code, service_id, cruise_id, cruise_stop_id, starts_at, ends_at, location, capacity, status)
                VALUES (gen_random_uuid(), ?, ?, ?, NULL,
                        (SELECT departure_datetime + interval '2 hour' FROM "Cruise" WHERE cruise_id=?),
                        (SELECT departure_datetime + interval '4 hour' FROM "Cruise" WHERE cruise_id=?),
                        'Onboard', 40, 'OPEN')
                """, "SCH-" + svcCode, serviceId, fx.cruiseId(), fx.cruiseId(), fx.cruiseId());

        return new MultiDeckServiceFixture(fx, modelId, deckB.getDeckId(), areaBId, posBId, serviceId);
    }

    @Test
    @DisplayName("Prompt 04 (04-AC01/02/08): Ship Manager assigns Deck B/Area B/POS B when ASM proposed Deck A")
    void prompt04_shipManagerAssignsServiceOnDifferentDeckAndViewReflectsActualPlacement() {
        ReadyFixture fx = createReadyCruiseFixture(true);
        MultiDeckServiceFixture mfx = addDeckBAndPlannedService(fx);

        var submitted = staffing.submit(fx.cruiseId(), new StaffingWorkflowService.CreateRequest(fx.scheduleRev(), List.of()), crm);
        assertEquals("PENDING_ASM", submitted.status());

        var handoffRev = jdbc.queryForObject(
                "SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'",
                Long.class, fx.cruiseId());
        var accepted = handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, handoffRev, null, asm1);

        // ASM proposes Deck A (fx.deckId())
        serviceLocations.propose(fx.cruiseId(), mfx.serviceId(), fx.deckId(), "Gợi ý Boong A", asm1);

        // Verify additive InboxItem fields (shipId, shipName, departureAt, returnAt)
        var inbox = serviceLocations.inbox(shm1.getUserId());
        var inboxItem = inbox.stream().filter(i -> i.cruiseId().equals(fx.cruiseId())).findFirst().orElseThrow();
        assertEquals(fx.shipId(), inboxItem.shipId());
        assertNotNull(inboxItem.shipName());
        assertNotNull(inboxItem.departureAt());
        assertNotNull(inboxItem.returnAt());

        // While PENDING_ASM, view reports ASM_COMPLETION_REQUIRED
        var pendingAsmView = serviceLocations.view(fx.cruiseId(), shm1);
        assertEquals(submitted.id(), pendingAsmView.assignmentRequestId());
        assertFalse(pendingAsmView.canAssign());
        assertEquals("ASM_COMPLETION_REQUIRED", pendingAsmView.assignmentBlocker());

        // ASM completes handoff -> PENDING_SHIP_REVIEW
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.COMPLETE, accepted.revision(), "ASM xong", asm1);
        var pendingShip = staffing.detail(submitted.id(), shm1);
        assertEquals("PENDING_SHIP_REVIEW", pendingShip.status());

        // View now allows assignment and has null actualPlacement before placement
        var preAssignView = serviceLocations.view(fx.cruiseId(), shm1);
        assertEquals(submitted.id(), preAssignView.assignmentRequestId());
        assertTrue(preAssignView.canAssign());
        assertNull(preAssignView.assignmentBlocker());
        assertEquals(1, preAssignView.requests().size());
        assertNull(preAssignView.requests().getFirst().actualPlacement());

        // ReviewDetails exposes assignmentOptions for Deck B / Area B / POS B before opening Area B
        var detailsBefore = staffing.reviewDetails(submitted.id(), shm1);
        var svcBefore = detailsBefore.plannedServices().stream()
                .filter(s -> s.serviceId().equals(mfx.serviceId())).findFirst().orElseThrow();
        var optBefore = svcBefore.assignmentOptions().stream()
                .filter(o -> o.areaId().equals(mfx.areaBId()) && o.terminalId().equals(mfx.posBId()))
                .findFirst().orElseThrow();
        assertEquals(mfx.deckBId(), optBefore.deckId());
        assertFalse(optBefore.assignable());
        assertTrue(optBefore.blockers().contains("AREA_NOT_ACTIVE"));
        assertTrue(optBefore.availableActions().contains("OPEN_AREA"));

        // Ship Manager opens Area B on Deck B and binds POS B (no prior PosTerminalArea/DeckServiceAssignment/AreaServiceAssignment)
        var planSaved = staffing.saveShipPlan(submitted.id(),
                new StaffingWorkflowService.ShipPlanInput(
                        pendingShip.revision(),
                        List.of(mfx.areaBId()),
                        List.of(new StaffingWorkflowService.NeedInput(mfx.areaBId(), "ONBOARD_STAFF", 1))),
                shm1);
        var posAssigned = staffing.placeAreaPos(submitted.id(), mfx.areaBId(),
                new StaffingWorkflowService.AreaPosInput(mfx.posBId(), planSaved.request().revision()), shm1);

        // assignmentOptions now marks Deck B / Area B / POS B as immediately assignable
        var svcReady = posAssigned.plannedServices().stream()
                .filter(s -> s.serviceId().equals(mfx.serviceId())).findFirst().orElseThrow();
        var optReady = svcReady.assignmentOptions().stream()
                .filter(o -> o.areaId().equals(mfx.areaBId()) && o.terminalId().equals(mfx.posBId()))
                .findFirst().orElseThrow();
        assertTrue(optReady.assignable());
        assertTrue(optReady.blockers().isEmpty());
        assertEquals(List.of("ASSIGN_SERVICE"), optReady.availableActions());
        assertNull(svcReady.placementBlocker());

        // Ship Manager places service on Deck B / Area B / POS B
        staffing.placeService(submitted.id(), mfx.serviceId(),
                new StaffingWorkflowService.ServicePlacementInput(mfx.areaBId(), mfx.posBId(), posAssigned.request().revision()),
                shm1);

        // Verify Deck B was bound and proposed Deck A was NOT auto-bound
        Integer deckBCount = jdbc.queryForObject(
                "SELECT count(*) FROM \"DeckServiceAssignment\" WHERE deck_id=? AND service_id=?",
                Integer.class, mfx.deckBId(), mfx.serviceId());
        Integer deckACount = jdbc.queryForObject(
                "SELECT count(*) FROM \"DeckServiceAssignment\" WHERE deck_id=? AND service_id=?",
                Integer.class, fx.deckId(), mfx.serviceId());
        assertEquals(1, deckBCount);
        assertEquals(0, deckACount);

        // Verify CruiseServiceLocationService.view reflects Deck A proposal + Deck B/Area B/POS B actualPlacement
        var postAssignView = serviceLocations.view(fx.cruiseId(), shm1);
        var reqRow = postAssignView.requests().getFirst();
        assertEquals("Main Deck", reqRow.deckName());
        assertNotNull(reqRow.actualPlacement());
        assertEquals(mfx.deckBId(), reqRow.actualPlacement().deckId());
        assertEquals("Sun Deck B", reqRow.actualPlacement().deckName());
        assertEquals(mfx.areaBId(), reqRow.actualPlacement().areaId());
        assertEquals(mfx.posBId(), reqRow.actualPlacement().terminalId());
        assertEquals("POS Sky B", reqRow.actualPlacement().terminalName());
        assertTrue(reqRow.actualPlacement().valid());
    }

    @Test
    @DisplayName("Prompt 04 (04-AC03): Failed placement rolls back DeckServiceAssignment, AreaServiceAssignment, and StaffingServicePlacement")
    void prompt04_failedPlacementRollsBackAllMappingWrites() {
        ReadyFixture fx = createReadyCruiseFixture(true);
        MultiDeckServiceFixture mfx = addDeckBAndPlannedService(fx);
        var pendingShip = advanceToPendingShipReview(fx);

        var planSaved = staffing.saveShipPlan(pendingShip.id(),
                new StaffingWorkflowService.ShipPlanInput(
                        pendingShip.revision(),
                        List.of(mfx.areaBId()),
                        List.of(new StaffingWorkflowService.NeedInput(mfx.areaBId(), "ONBOARD_STAFF", 1))),
                shm1);
        var posAssigned = staffing.placeAreaPos(pendingShip.id(), mfx.areaBId(),
                new StaffingWorkflowService.AreaPosInput(mfx.posBId(), planSaved.request().revision()), shm1);

        // Remove SERVICE_READ from ServiceOperationPolicy so placeV2 runs ensureAreaLinkForPlacement +
        // deckServices.assign + enableAreaServiceForPlacement and THEN fails StaffingPlannedServicePlacement
        jdbc.update("""
                UPDATE "ServiceOperationPolicy" SET permissions='{}' WHERE service_id=?
                """, mfx.serviceId());

        BusinessException permEx = assertThrows(BusinessException.class, () -> staffing.placeService(
                pendingShip.id(), mfx.serviceId(),
                new StaffingWorkflowService.ServicePlacementInput(mfx.areaBId(), mfx.posBId(), posAssigned.request().revision()),
                shm1));
        assertEquals("POS_PERMISSION_OUTSIDE_PARENT_SCOPE", permEx.getCode());

        // Real DB readback confirms full transaction rollback: ZERO half-written rows!
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"DeckServiceAssignment\" WHERE deck_id=? AND service_id=?",
                Integer.class, mfx.deckBId(), mfx.serviceId()));
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"AreaServiceAssignment\" WHERE area_object_id=? AND service_id=?",
                Integer.class, mfx.areaBId(), mfx.serviceId()));
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"StaffingServicePlacement\" WHERE request_id=? AND service_id=?",
                Integer.class, pendingShip.id(), mfx.serviceId()));

        // Case B: Explicitly disabled AreaServiceAssignment must never be re-enabled and must roll back DeckServiceAssignment
        jdbc.update("""
                UPDATE "ServiceOperationPolicy" SET permissions=ARRAY['SERVICE_READ'] WHERE service_id=?
                """, mfx.serviceId());
        jdbc.update("""
                INSERT INTO "AreaServiceAssignment" (assignment_id, area_object_id, service_id, enabled, inherit_permissions, permissions)
                VALUES (gen_random_uuid(), ?, ?, false, true, '{}')
                """, mfx.areaBId(), mfx.serviceId());

        BusinessException disabledEx = assertThrows(BusinessException.class, () -> staffing.placeService(
                pendingShip.id(), mfx.serviceId(),
                new StaffingWorkflowService.ServicePlacementInput(mfx.areaBId(), mfx.posBId(), posAssigned.request().revision()),
                shm1));
        assertEquals("POS_AREA_SERVICE_DISABLED", disabledEx.getCode());
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"DeckServiceAssignment\" WHERE deck_id=? AND service_id=?",
                Integer.class, mfx.deckBId(), mfx.serviceId()));
        assertEquals(Boolean.FALSE, jdbc.queryForObject(
                "SELECT enabled FROM \"AreaServiceAssignment\" WHERE area_object_id=? AND service_id=?",
                Boolean.class, mfx.areaBId(), mfx.serviceId()));
    }

    @Test
    @DisplayName("Prompt 04 (04-AC04): Unassigned Ship Manager gets 403 and stale expectedRevision gets 409 without DB mutation")
    void prompt04_unauthorizedShipManagerAndStaleRevisionRejectedWithoutMutation() {
        ReadyFixture fx = createReadyCruiseFixture(true);
        MultiDeckServiceFixture mfx = addDeckBAndPlannedService(fx);
        var pendingShip = advanceToPendingShipReview(fx);

        var planSaved = staffing.saveShipPlan(pendingShip.id(),
                new StaffingWorkflowService.ShipPlanInput(
                        pendingShip.revision(),
                        List.of(mfx.areaBId()),
                        List.of(new StaffingWorkflowService.NeedInput(mfx.areaBId(), "ONBOARD_STAFF", 1))),
                shm1);
        var posAssigned = staffing.placeAreaPos(pendingShip.id(), mfx.areaBId(),
                new StaffingWorkflowService.AreaPosInput(mfx.posBId(), planSaved.request().revision()), shm1);
        long revBefore = posAssigned.request().revision();

        BusinessException unauthEx = assertThrows(BusinessException.class, () -> staffing.placeService(
                pendingShip.id(), mfx.serviceId(),
                new StaffingWorkflowService.ServicePlacementInput(mfx.areaBId(), mfx.posBId(), revBefore),
                shmUnassigned));
        assertEquals(403, unauthEx.getStatus().value());
        assertEquals("STAFFING_SHIP_SCOPE_FORBIDDEN", unauthEx.getCode());

        BusinessException staleEx = assertThrows(BusinessException.class, () -> staffing.placeService(
                pendingShip.id(), mfx.serviceId(),
                new StaffingWorkflowService.ServicePlacementInput(mfx.areaBId(), mfx.posBId(), revBefore - 1),
                shm1));
        assertEquals(409, staleEx.getStatus().value());
        assertEquals("STAFFING_REVISION_CONFLICT", staleEx.getCode());

        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"StaffingServicePlacement\" WHERE request_id=? AND service_id=?",
                Integer.class, pendingShip.id(), mfx.serviceId()));
        assertEquals(revBefore, jdbc.queryForObject(
                "SELECT revision FROM \"StaffingRequest\" WHERE request_id=?",
                Long.class, pendingShip.id()));
    }

    @Test
    @DisplayName("Prompt 04 (04-AC05/07/08): Proposal-only cruise never creates StaffingRequest, blocks review(confirm=true), and keeps historical CONFIRMED actualPlacement=null")
    void prompt04_proposalOnlyCruiseAndHistoricalConfirmedWithoutPlacement() {
        ReadyFixture fx = createReadyCruiseFixture(true);
        MultiDeckServiceFixture mfx = addDeckBAndPlannedService(fx);

        // Give ASM handoff without creating any StaffingRequest
        handoffs.ensureAsmForStaffing(fx.cruiseId(), crm);
        var hRev = jdbc.queryForObject(
                "SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'",
                Long.class, fx.cruiseId());
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, hRev, null, asm1);

        serviceLocations.propose(fx.cruiseId(), mfx.serviceId(), fx.deckId(), "Gợi ý Boong A", asm1);

        // GET service-locations must NOT create a StaffingRequest
        var view = serviceLocations.view(fx.cruiseId(), shm1);
        assertNull(view.assignmentRequestId());
        assertFalse(view.canAssign());
        assertEquals("STAFFING_REQUEST_REQUIRED", view.assignmentBlocker());
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"StaffingRequest\" WHERE cruise_id=?", Integer.class, fx.cruiseId()));

        // review(confirm=true) must reject with 409 SERVICE_LOCATION_ASSIGNMENT_REQUIRED and NOT bind Deck A
        long proposalRev = view.requests().getFirst().revision();
        BusinessException confirmEx = assertThrows(BusinessException.class, () -> serviceLocations.review(
                fx.cruiseId(), mfx.serviceId(), proposalRev, true, null, shm1));
        assertEquals(409, confirmEx.getStatus().value());
        assertEquals("SERVICE_LOCATION_ASSIGNMENT_REQUIRED", confirmEx.getCode());
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"DeckServiceAssignment\" WHERE deck_id=? AND service_id=?",
                Integer.class, fx.deckId(), mfx.serviceId()));

        // Historical CONFIRMED proposal without real placement must still report actualPlacement == null
        jdbc.update("UPDATE \"CruiseServiceLocationRequest\" SET status='CONFIRMED' WHERE cruise_id=? AND service_id=?",
                fx.cruiseId(), mfx.serviceId());
        var historicalView = serviceLocations.view(fx.cruiseId(), shm1);
        assertEquals("CONFIRMED", historicalView.requests().getFirst().status());
        assertNull(historicalView.requests().getFirst().actualPlacement());
    }

    @Test
    @DisplayName("Prompt 04 (04-AC06): SHIP_RETURN_ASM reopens PENDING_ASM and restores ASM edit permission; proposal-only return is blocked")
    void prompt04_shipReturnAsmReopensWorkflowAndRestoresAsmEditPermission() {
        ReadyFixture fx = createReadyCruiseFixture(true);
        MultiDeckServiceFixture mfx = addDeckBAndPlannedService(fx);

        var submitted = staffing.submit(fx.cruiseId(), new StaffingWorkflowService.CreateRequest(fx.scheduleRev(), List.of()), crm);
        var hRev = jdbc.queryForObject(
                "SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'",
                Long.class, fx.cruiseId());
        var accepted = handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, hRev, null, asm1);
        serviceLocations.propose(fx.cruiseId(), mfx.serviceId(), fx.deckId(), "Gợi ý Boong A", asm1);
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.COMPLETE, accepted.revision(), "ASM xong", asm1);

        var pendingShip = staffing.detail(submitted.id(), shm1);
        assertEquals("PENDING_SHIP_REVIEW", pendingShip.status());
        assertFalse(handoffs.mayConfigurePrograms(fx.cruiseId(), asm1));

        // Direct proposal return is blocked once staffing has moved past PENDING_ASM
        var locView = serviceLocations.view(fx.cruiseId(), shm1);
        BusinessException returnBlock = assertThrows(BusinessException.class, () -> serviceLocations.review(
                fx.cruiseId(), mfx.serviceId(), locView.requests().getFirst().revision(), false, "Thiếu ca", shm1));
        assertEquals(409, returnBlock.getStatus().value());
        assertEquals("HANDOFF_MANAGED_BY_STAFFING", returnBlock.getCode());

        // Ship Manager uses SHIP_RETURN_ASM -> staffing returns to PENDING_ASM and ASM handoff reopens
        var returned = staffing.transition(pendingShip.id(), "SHIP_RETURN_ASM",
                new StaffingWorkflowService.ReviewRequest(pendingShip.revision(), "Cần bổ sung lịch dịch vụ"), shm1);
        assertEquals("PENDING_ASM", returned.status());

        var reopenedRev = jdbc.queryForObject(
                "SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'",
                Long.class, fx.cruiseId());
        handoffs.respond(fx.cruiseId(), CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, reopenedRev, null, asm1);
        assertTrue(handoffs.mayConfigurePrograms(fx.cruiseId(), asm1));
    }

    private int countNotifications(UUID userId, String type) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM "Notification" WHERE recipient_user_id=? AND notification_type=?
                """, Integer.class, userId, type);
        return count == null ? 0 : count;
    }
}
