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

    private int countNotifications(UUID userId, String type) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM "Notification" WHERE recipient_user_id=? AND notification_type=?
                """, Integer.class, userId, type);
        return count == null ? 0 : count;
    }
}
