package com.casms.booking.cancellation;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.cancellation.entity.CancellationCase;
import com.casms.booking.cancellation.entity.CancellationCase.Scenario;
import com.casms.booking.cancellation.entity.CancellationCase.Status;
import com.casms.booking.cancellation.repository.CancellationCaseRepository;
import com.casms.booking.cancellation.service.CancellationWorkflowService;
import com.casms.booking.controller.BookingController;
import com.casms.booking.dto.request.BookingCancelRequest;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.booking.service.BookingService;
import com.casms.checkin.entity.CruiseCheckin;
import com.casms.checkin.enums.CruiseCheckinStatus;
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.request.PaymentCreateRequest;
import com.casms.payment.dto.request.RefundCreateRequest;
import com.casms.payment.entity.OnboardAccount;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.OnboardAccountStatus;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.OnboardAccountRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.payment.service.PaymentService;
import com.casms.payment.service.RefundService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.OperationalIssue;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.OperationalIssueSeverity;
import com.casms.ship.enums.OperationalIssueStatus;
import com.casms.ship.enums.OperationalIssueType;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.OperationalIssueRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

/**
 * MF3-E01 live PostgreSQL integration tests covering E01-T01 through E01-T21.
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest(properties = "casms.booking.cancellation-workflow.enabled=true")
@ActiveProfiles("test")
class CancellationWorkflowE01PostgresIntegrationTest {

    @Autowired private CancellationWorkflowService workflowService;
    @Autowired private CancellationCaseRepository caseRepository;
    @Autowired private BookingController bookingController;
    @Autowired private BookingService bookingService;
    @Autowired private PaymentService paymentService;
    @Autowired private RefundService refundService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private BookingContractRepository bookingContractRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private CruiseCheckinRepository cruiseCheckinRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private OnboardAccountRepository onboardAccountRepository;
    @Autowired private OperationalIssueRepository operationalIssueRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PassengerRepository passengerRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private JdbcTemplate jdbc;

    private record Env(
            Ship ship,
            Cruise cruise,
            Cabin cabin1,
            Cabin cabin2,
            User owner,
            User otherPassenger,
            User assignedAgent,
            User unassignedAgent,
            User opsManager,
            User finance1,
            User finance2,
            User posUser) {}

    private CasmsPrincipal principal(User user) {
        return new CasmsPrincipal(user, rolePermissionRepository);
    }

    private User createUser(String prefix, Role role) {
        String uid = UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(prefix + "_" + uid);
        u.setEmail(prefix + "_" + uid + "@casms.test");
        u.setPasswordHash("x");
        u.setRoles(EnumSet.of(role));
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.saveAndFlush(u);
    }

    private Cabin saveCabin(Ship ship, Deck deck, String number) {
        Cabin c = new Cabin();
        c.setShip(ship);
        c.setDeck(deck);
        c.setCabinNumber(number);
        c.setCabinType(CabinType.BALCONY);
        c.setCapacity(2);
        c.setStatus(CabinStatus.AVAILABLE);
        return cabinRepository.saveAndFlush(c);
    }

    private Env createEnv(String tag) {
        String uid = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Ship ship = new Ship();
        ship.setShipCode("E01-" + tag + "-" + uid);
        ship.setShipName("E01 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new ShipOperationalProfile(
                null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                "MF3E01-" + UUID.randomUUID(), "Registry",
                LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(4);
        deck.setDeckName("Deck 4");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin c1 = saveCabin(ship, deck, "E401");
        Cabin c2 = saveCabin(ship, deck, "E402");

        var ports = portRepository.findAll().stream()
                .filter(p -> "VN".equalsIgnoreCase(p.getCountryCode()) && p.getTimeZoneId() != null)
                .toList();
        Port dep = ports.getFirst();
        if (dep.getStatus() != PortStatus.ACTIVE) {
            dep.setStatus(PortStatus.ACTIVE);
            dep = portRepository.saveAndFlush(dep);
        }
        Port ret = ports.size() > 1 ? ports.get(1) : dep;

        Cruise cruise = new Cruise();
        cruise.setShip(ship);
        cruise.setCruiseCode("E01C-" + uid);
        cruise.setCruiseName("E01 Cruise " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(dep);
        cruise.setReturnPort(ret);
        cruise.setDepartureDatetime(Instant.now().plus(7, ChronoUnit.DAYS));
        cruise.setReturnDatetime(Instant.now().plus(10, ChronoUnit.DAYS));
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setSaleCurrency("VND");
        cruise = cruiseRepository.saveAndFlush(cruise);

        User owner = createUser("e01_owner", Role.PASSENGER);
        User otherPassenger = createUser("e01_other", Role.PASSENGER);
        User assignedAgent = createUser("e01_agent_ok", Role.BOOKING_AGENT);
        User unassignedAgent = createUser("e01_agent_no", Role.BOOKING_AGENT);
        User opsManager = createUser("e01_ops", Role.OPERATIONS_MANAGER);
        User finance1 = createUser("e01_fin1", Role.FINANCE_OFFICER);
        User finance2 = createUser("e01_fin2", Role.FINANCE_OFFICER);
        User posUser = createUser("e01_pos", Role.POS);

        jdbc.update("""
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', now())
                """, UUID.randomUUID(), cruise.getCruiseId(), assignedAgent.getUserId());

        return new Env(
                ship, cruise, c1, c2,
                owner, otherPassenger, assignedAgent, unassignedAgent,
                opsManager, finance1, finance2, posUser);
    }

    private record BookingFixture(Booking booking, BookingPassenger bp, CabinAssignment assignment) {}

    private BookingFixture createBooking(Env env, BookingStatus status, Cabin cabin) {
        String uid = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Booking b = new Booking();
        b.setCruise(env.cruise());
        b.setBookedByUser(env.owner());
        b.setBookingReference("BK-E01-" + uid);
        b.setBookingStatus(status);
        if (status == BookingStatus.Confirmed) b.setConfirmedAt(Instant.now());
        b.setCurrency("VND");
        b.setAgreedFareAmount(BigDecimal.valueOf(5_000_000));
        b.setRequiredDepositAmount(BigDecimal.valueOf(2_000_000));
        b.setHoldExpiresAt(Instant.now().plus(24, ChronoUnit.HOURS));
        b = bookingRepository.saveAndFlush(b);

        BookingContract contract = new BookingContract();
        contract.setBooking(b);
        contract.setContractReference("CTR-E01-" + uid);
        contract.setDocumentReference("DOC-E01-" + uid);
        contract.setStatus(BookingContractStatus.Accepted);
        contract.setAcceptedAt(Instant.now());
        bookingContractRepository.saveAndFlush(contract);

        Passenger p = new Passenger();
        p.setFullName("E01 Passenger " + uid);
        p.setEmail("p_" + uid.toLowerCase() + "@casms.test");
        p.setPhoneNumber("+8490" + ThreadLocalRandom.current().nextInt(1000000, 9999999));
        p.setDateOfBirth(LocalDate.of(1992, 5, 10));
        p.setNationality("VN");
        p = passengerRepository.saveAndFlush(p);

        BookingPassenger bp = new BookingPassenger();
        bp.setBooking(b);
        bp.setPassenger(p);
        bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        bp.setCabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN);
        bp = bookingPassengerRepository.saveAndFlush(bp);

        CabinAssignment ca = null;
        if (cabin != null) {
            ca = new CabinAssignment();
            ca.setBookingPassenger(bp);
            ca.setCabin(cabin);
            ca.setValidFrom(Instant.now());
            ca.setAssignedByUser(env.assignedAgent());
            ca.setChangeReason("E01 fixture");
            ca = cabinAssignmentRepository.saveAndFlush(ca);
        }
        return new BookingFixture(b, bp, ca);
    }

    private Payment createConfirmedBookingPayment(Booking b, long amount, String receiptRef) {
        Payment p = new Payment();
        p.setBooking(b);
        p.setPaymentMethod(PaymentMethod.Cash);
        p.setOperationType(PaymentOperationType.Collect);
        p.setStatus(PaymentStatus.Confirmed);
        p.setRequestedAmount(BigDecimal.valueOf(amount));
        p.setConfirmedAmount(BigDecimal.valueOf(amount));
        p.setCurrency("VND");
        p.setRequestedAt(Instant.now());
        p.setConfirmedAt(Instant.now());
        p.setInternalReceiptReference(receiptRef);
        p.setIdempotencyKey("E01-PAY-" + UUID.randomUUID());
        return paymentRepository.saveAndFlush(p);
    }

    private OperationalIssue createIssue(Env env, Cruise cruise, User assignedOps, boolean verified) {
        String uid = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        OperationalIssue issue = new OperationalIssue();
        issue.setIssueCode("ISS-E01-" + uid);
        issue.setShip(env.ship());
        issue.setCruise(cruise);
        issue.setIssueType(OperationalIssueType.TECHNICAL);
        issue.setSeverity(OperationalIssueSeverity.HIGH);
        issue.setDescription("Weather/technical disruption " + uid);
        issue.setStatus(OperationalIssueStatus.OPEN);
        issue.setReportedBy(env.assignedAgent());
        issue.setAssignedTo(assignedOps);
        if (verified) {
            issue.setVerifiedBy(assignedOps);
            issue.setVerifiedAt(Instant.now());
        }
        return operationalIssueRepository.saveAndFlush(issue);
    }

    @Test
    void e01T01_to_T04_T09_T10_intakeAuthorizationIdempotencyAndScope() {
        Env env = createEnv("AUTH");
        BookingFixture fx = createBooking(env, BookingStatus.Confirmed, env.cabin1());
        UUID bookingId = fx.booking().getBookingId();

        // E01-T03: Out-of-scope Booking Agent and unrelated Passenger rejected
        assertThrows(AccessDeniedException.class, () ->
                workflowService.request(bookingId, Scenario.COMPANY, "Agent out of scope", null, "k-unassigned", principal(env.unassignedAgent())));

        assertThrows(AccessDeniedException.class, () ->
                workflowService.request(bookingId, Scenario.CUSTOMER, "Not my booking", null, "k-other", principal(env.otherPassenger())));

        // E01-T04: POS cannot access or request cancellation
        assertThrows(AccessDeniedException.class, () ->
                workflowService.request(bookingId, Scenario.CUSTOMER, "POS attempt", null, "k-pos", principal(env.posUser())));
        assertThrows(AccessDeniedException.class, () ->
                workflowService.history(bookingId, principal(env.posUser())));

        // E01-T01: Passenger creates CUSTOMER request for own booking -> PENDING_FINANCE, booking still Confirmed
        String idemKey = "e01-t01-" + UUID.randomUUID();
        var created = workflowService.request(bookingId, Scenario.CUSTOMER, "  Change of plan  ", null, idemKey, principal(env.owner()));
        assertEquals(Status.PENDING_FINANCE, created.status());
        assertEquals(Scenario.CUSTOMER, created.scenario());
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(bookingId).orElseThrow().getBookingStatus());
        assertTrue(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(fx.bp().getBookingPassengerId()).isPresent());

        // E01-T09: Same intake key and normalized intent returns same case
        var replayed = workflowService.request(bookingId, Scenario.CUSTOMER, "Change of plan", null, idemKey, principal(env.owner()));
        assertEquals(created.caseId(), replayed.caseId());

        // E01-T10: Same key with changed reason/scenario conflicts (409)
        BusinessException conflictEx = assertThrows(BusinessException.class, () ->
                workflowService.request(bookingId, Scenario.CUSTOMER, "Different reason", null, idemKey, principal(env.owner())));
        assertEquals("CANCELLATION_IDEMPOTENCY_CONFLICT", conflictEx.getCode());

        // E01-T02: Assigned Booking Agent creates COMPANY request on another booking
        BookingFixture fx2 = createBooking(env, BookingStatus.Confirmed, env.cabin2());
        var agentCase = workflowService.request(
                fx2.booking().getBookingId(), Scenario.COMPANY, "Company schedule adjustment", null,
                "e01-t02-" + UUID.randomUUID(), principal(env.assignedAgent()));
        assertEquals(Status.PENDING_FINANCE, agentCase.status());
        assertEquals(Scenario.COMPANY, agentCase.scenario());
    }

    @Test
    void e01T05_to_T08_operationalDisruptionVerifyAndMakerChecker() {
        Env env = createEnv("OPS");
        BookingFixture fx = createBooking(env, BookingStatus.Confirmed, env.cabin1());
        UUID bookingId = fx.booking().getBookingId();

        // Issue belonging to a DIFFERENT cruise
        Cruise otherCruise = new Cruise();
        otherCruise.setShip(env.ship());
        otherCruise.setCruiseCode("E01-OTR-" + UUID.randomUUID().toString().substring(0, 6));
        otherCruise.setCruiseName("Other Cruise");
        otherCruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        otherCruise.setDeparturePort(env.cruise().getDeparturePort());
        otherCruise.setReturnPort(env.cruise().getReturnPort());
        otherCruise.setDepartureDatetime(Instant.now().plus(12, ChronoUnit.DAYS));
        otherCruise.setReturnDatetime(Instant.now().plus(15, ChronoUnit.DAYS));
        otherCruise.setStatus(CruiseStatus.PUBLISHED);
        otherCruise.setSaleCurrency("VND");
        otherCruise = cruiseRepository.saveAndFlush(otherCruise);
        OperationalIssue wrongIssue = createIssue(env, otherCruise, env.opsManager(), true);

        // E01-T05: Operational disruption with issue on wrong cruise is rejected
        BusinessException wrongIssueEx = assertThrows(BusinessException.class, () ->
                workflowService.request(bookingId, Scenario.OPERATIONAL_DISRUPTION, "Disruption",
                        wrongIssue.getIssueId(), "k-wrong-issue", principal(env.assignedAgent())));
        assertEquals("CANCELLATION_ISSUE_MISMATCH", wrongIssueEx.getCode());

        // Valid issue on same cruise, unverified -> enters PENDING_OPS
        OperationalIssue validIssue = createIssue(env, env.cruise(), env.opsManager(), false);
        var opsCase = workflowService.request(bookingId, Scenario.OPERATIONAL_DISRUPTION, "Storm disruption",
                validIssue.getIssueId(), "k-ops-" + UUID.randomUUID(), principal(env.assignedAgent()));
        assertEquals(Status.PENDING_OPS, opsCase.status());

        // E01-T07: Finance cannot approve before Ops verification
        BusinessException beforeVerifyEx = assertThrows(BusinessException.class, () ->
                workflowService.transition(opsCase.caseId(), "approve", opsCase.revision(), "Premature", principal(env.finance1())));
        assertEquals("CANCELLATION_INVALID_STATE", beforeVerifyEx.getCode());

        // Verify issue and advance case (E01-T06)
        validIssue.setVerifiedBy(env.opsManager());
        validIssue.setVerifiedAt(Instant.now());
        operationalIssueRepository.saveAndFlush(validIssue);

        var verifiedCase = workflowService.transition(opsCase.caseId(), "verify", opsCase.revision(), "Ops confirmed", principal(env.opsManager()));
        assertEquals(Status.PENDING_FINANCE, verifiedCase.status());
        assertNotNull(verifiedCase.verifiedAt());

        // Re-verifying an already PENDING_FINANCE case must be rejected (E01-03 parity)
        BusinessException reVerifyEx = assertThrows(BusinessException.class, () ->
                workflowService.transition(verifiedCase.caseId(), "verify", verifiedCase.revision(), "Re-verify", principal(env.opsManager())));
        assertEquals(409, reVerifyEx.getStatus().value());

        // E01-T08: Maker-checker prohibits requester/verifier from approving own case
        CancellationCase entity = caseRepository.findById(verifiedCase.caseId()).orElseThrow();
        entity.setRequestedBy(env.finance1().getUserId());
        caseRepository.saveAndFlush(entity);
        var reloaded = workflowService.detail(verifiedCase.caseId(), principal(env.finance1()));
        assertFalse(reloaded.allowedActions().contains("approve"));
        assertThrows(AccessDeniedException.class, () ->
                workflowService.transition(reloaded.caseId(), "approve", reloaded.revision(), "Self approve", principal(env.finance1())));
    }

    @Test
    void e01T11_concurrentRequestsProduceAtMostOneActiveCase() throws Exception {
        Env env = createEnv("CONC");
        BookingFixture fx = createBooking(env, BookingStatus.Confirmed, env.cabin1());
        UUID bookingId = fx.booking().getBookingId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<String> task1 = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            try {
                workflowService.request(bookingId, Scenario.CUSTOMER, "Guest request", null, "conc-1-" + UUID.randomUUID(), principal(env.owner()));
                return "OK";
            } catch (Exception ex) {
                return "ERR:" + ex.getClass().getSimpleName();
            }
        };
        Callable<String> task2 = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            try {
                workflowService.request(bookingId, Scenario.COMPANY, "Agent request", null, "conc-2-" + UUID.randomUUID(), principal(env.assignedAgent()));
                return "OK";
            } catch (Exception ex) {
                return "ERR:" + ex.getClass().getSimpleName();
            }
        };
        Future<String> f1 = pool.submit(task1);
        Future<String> f2 = pool.submit(task2);
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();
        String r1 = f1.get(15, TimeUnit.SECONDS);
        String r2 = f2.get(15, TimeUnit.SECONDS);
        pool.shutdownNow();

        long okCount = List.of(r1, r2).stream().filter("OK"::equals).count();
        assertEquals(1, okCount, "Exactly one concurrent request must succeed; got " + r1 + " / " + r2);
        long activeCount = caseRepository.findByBookingIdOrderByRequestedAtDescCaseIdDesc(bookingId).stream()
                .filter(c -> c.getStatus() == Status.PENDING_OPS || c.getStatus() == Status.PENDING_FINANCE)
                .count();
        assertEquals(1, activeCount);
    }

    @Test
    void e01T12_T13_T14_withdrawRejectApproveInventoryAndStaleRevision() {
        Env env = createEnv("LIFE");

        // E01-T12a: Withdraw preserves booking & cabin assignment, creates no refund
        BookingFixture fxW = createBooking(env, BookingStatus.Confirmed, env.cabin1());
        createConfirmedBookingPayment(fxW.booking(), 2_000_000, "RCPT-W1");
        var caseW = workflowService.request(fxW.booking().getBookingId(), Scenario.CUSTOMER, "Changed mind", null, "k-w-" + UUID.randomUUID(), principal(env.owner()));
        var withdrawn = workflowService.transition(caseW.caseId(), "withdraw", caseW.revision(), "Keep booking", principal(env.owner()));
        assertEquals(Status.WITHDRAWN, withdrawn.status());
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(fxW.booking().getBookingId()).orElseThrow().getBookingStatus());
        assertTrue(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(fxW.bp().getBookingPassengerId()).isPresent());
        assertTrue(refundRepository.findForBooking(fxW.booking().getBookingId()).isEmpty());

        // E01-T12b: Reject preserves booking & cabin assignment, creates no refund
        var caseR = workflowService.request(fxW.booking().getBookingId(), Scenario.CUSTOMER, "Second try", null, "k-r-" + UUID.randomUUID(), principal(env.owner()));
        var rejected = workflowService.transition(caseR.caseId(), "reject", caseR.revision(), "Outside policy", principal(env.finance1()));
        assertEquals(Status.REJECTED, rejected.status());
        assertEquals("Outside policy", rejected.decisionReason());
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(fxW.booking().getBookingId()).orElseThrow().getBookingStatus());
        assertTrue(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(fxW.bp().getBookingPassengerId()).isPresent());
        assertTrue(refundRepository.findForBooking(fxW.booking().getBookingId()).isEmpty());

        // E01-T13: Approve updates case, booking, passenger, cabin assignment, contract, and creates Requested refund
        var caseA = workflowService.request(fxW.booking().getBookingId(), Scenario.CUSTOMER, "Approved cancel", null, "k-a-" + UUID.randomUUID(), principal(env.owner()));
        var approved = workflowService.transition(caseA.caseId(), "approve", caseA.revision(), "Approved", principal(env.finance1()));
        assertEquals(Status.COMPLETED, approved.status());
        assertEquals(BookingStatus.Cancelled, bookingRepository.findById(fxW.booking().getBookingId()).orElseThrow().getBookingStatus());
        assertEquals(BookingPassengerParticipationStatus.Cancelled,
                bookingPassengerRepository.findById(fxW.bp().getBookingPassengerId()).orElseThrow().getParticipationStatus());
        assertTrue(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(fxW.bp().getBookingPassengerId()).isEmpty());
        assertEquals(BookingContractStatus.Cancelled,
                bookingContractRepository.findByBookingBookingId(fxW.booking().getBookingId()).orElseThrow().getStatus());
        List<Refund> refunds = refundRepository.findForBooking(fxW.booking().getBookingId());
        assertEquals(1, refunds.size());
        assertEquals(RefundStatus.Requested, refunds.get(0).getStatus());
        assertEquals(0, BigDecimal.valueOf(2_000_000).compareTo(refunds.get(0).getRequestedAmount()));

        // E01-T14: Stale revision & duplicate approval cannot repeat side effects
        BusinessException staleEx = assertThrows(BusinessException.class, () ->
                workflowService.transition(caseA.caseId(), "approve", caseA.revision(), "Stale", principal(env.finance2())));
        assertEquals(409, staleEx.getStatus().value());
        assertEquals(1, refundRepository.findForBooking(fxW.booking().getBookingId()).size());
    }

    @Test
    void e01T15_lifecycleRevalidationAlreadyCancelledAndBoarded() {
        Env env = createEnv("REVAL");

        // 1. Booking already cancelled before Finance approves -> must NOT mark COMPLETED or create duplicate refund
        BookingFixture fxAlready = createBooking(env, BookingStatus.Confirmed, env.cabin1());
        createConfirmedBookingPayment(fxAlready.booking(), 3_000_000, "RCPT-ALREADY");
        var pendingCase = workflowService.request(fxAlready.booking().getBookingId(), Scenario.CUSTOMER, "Pending", null, "k-already-" + UUID.randomUUID(), principal(env.owner()));
        BookingCancelRequest directCancel = new BookingCancelRequest();
        directCancel.setReason("System cancelled");
        bookingService.cancel(fxAlready.booking().getBookingId(), directCancel, principal(env.finance2()));

        BusinessException alreadyEx = assertThrows(BusinessException.class, () ->
                workflowService.transition(pendingCase.caseId(), "approve", pendingCase.revision(), "Late approve", principal(env.finance1())));
        assertEquals("BOOKING_ALREADY_CANCELLED", alreadyEx.getCode());
        assertEquals(Status.PENDING_FINANCE, caseRepository.findById(pendingCase.caseId()).orElseThrow().getStatus());
        assertTrue(refundRepository.findForBooking(fxAlready.booking().getBookingId()).isEmpty());

        // 3. Passenger becomes BoardingReady while case is pending -> approve rolls back and stays PENDING_FINANCE
        BookingFixture fxBoarded = createBooking(env, BookingStatus.Confirmed, env.cabin2());
        createConfirmedBookingPayment(fxBoarded.booking(), 2_000_000, "RCPT-BOARDED");
        var boardedCase = workflowService.request(fxBoarded.booking().getBookingId(), Scenario.CUSTOMER, "Before boarding", null, "k-boarded-" + UUID.randomUUID(), principal(env.owner()));
        CruiseCheckin checkin = new CruiseCheckin();
        checkin.setBookingPassenger(fxBoarded.bp());
        checkin.setCheckinStatus(CruiseCheckinStatus.BoardingReady);
        checkin.setLocationTrackingAllowed(false);
        checkin.setLocationSharingAllowed(false);
        cruiseCheckinRepository.saveAndFlush(checkin);

        BusinessException boardedEx = assertThrows(BusinessException.class, () ->
                workflowService.transition(boardedCase.caseId(), "approve", boardedCase.revision(), "After boarding", principal(env.finance1())));
        assertEquals("BOOKING_CANCEL_PASSENGER_BOARDED", boardedEx.getCode());
        assertEquals(Status.PENDING_FINANCE, caseRepository.findById(boardedCase.caseId()).orElseThrow().getStatus());
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(fxBoarded.booking().getBookingId()).orElseThrow().getBookingStatus());
        assertTrue(refundRepository.findForBooking(fxBoarded.booking().getBookingId()).isEmpty());
    }

    @Test
    void e01T16_paymentVersusCancellationPreventsResurrection() {
        Env env = createEnv("PVC");
        BookingFixture fx = createBooking(env, BookingStatus.Draft, env.cabin1());
        UUID bookingId = fx.booking().getBookingId();

        var c = workflowService.request(bookingId, Scenario.CUSTOMER, "Cancel draft", null, "k-pvc-" + UUID.randomUUID(), principal(env.owner()));
        workflowService.transition(c.caseId(), "approve", c.revision(), "Approve draft cancel", principal(env.finance1()));
        assertEquals(BookingStatus.Cancelled, bookingRepository.findById(bookingId).orElseThrow().getBookingStatus());

        // Attempting to create a new payment on cancelled booking must fail (no resurrection)
        PaymentCreateRequest payReq = new PaymentCreateRequest();
        payReq.setBookingId(bookingId);
        payReq.setPaymentMethod(PaymentMethod.Cash);
        payReq.setRequestedAmount(BigDecimal.valueOf(2_000_000));
        payReq.setCurrency("VND");
        payReq.setIdempotencyKey("pay-after-cancel-" + UUID.randomUUID());
        assertThrows(BusinessException.class, () -> paymentService.createPayment(payReq));
        assertEquals(BookingStatus.Cancelled, bookingRepository.findById(bookingId).orElseThrow().getBookingStatus());
    }

    @Test
    void e01T18_T19_refundHandoffRespectsPriorRefundsAndExcludesOnboard() {
        Env env = createEnv("REFUND");
        BookingFixture fx = createBooking(env, BookingStatus.Confirmed, env.cabin1());
        UUID bookingId = fx.booking().getBookingId();

        // Confirmed booking payment of 5,000,000 VND
        Payment bookingPay = createConfirmedBookingPayment(fx.booking(), 5_000_000, "RCPT-BOOKING-5M");

        // Prior partial refund of 1,500,000 VND already Requested on bookingPay
        RefundCreateRequest priorReq = new RefundCreateRequest();
        priorReq.setOriginalPaymentId(bookingPay.getPaymentId());
        priorReq.setRequestedAmount(BigDecimal.valueOf(1_500_000));
        priorReq.setCurrency("VND");
        priorReq.setRefundReason("Prior partial goodwill refund");
        priorReq.setIdempotencyKey("PRIOR-REFUND-" + UUID.randomUUID());
        refundService.createRefund(priorReq);

        // Unrelated onboard payment of 1,000,000 VND linked to onboardAccount (must NOT be refunded by booking cancellation)
        OnboardAccount oa = new OnboardAccount();
        oa.setCruise(env.cruise());
        oa.setPrimaryPassenger(fx.bp().getPassenger());
        oa.setBaseCurrency("VND");
        oa.setStatus(OnboardAccountStatus.ACTIVE);
        oa.setActivatedAt(Instant.now());
        oa = onboardAccountRepository.saveAndFlush(oa);

        Payment onboardPay = new Payment();
        onboardPay.setBooking(null);
        onboardPay.setOnboardAccount(oa);
        onboardPay.setPaymentMethod(PaymentMethod.Cash);
        onboardPay.setOperationType(PaymentOperationType.Collect);
        onboardPay.setStatus(PaymentStatus.Confirmed);
        onboardPay.setRequestedAmount(BigDecimal.valueOf(1_000_000));
        onboardPay.setConfirmedAmount(BigDecimal.valueOf(1_000_000));
        onboardPay.setCurrency("VND");
        onboardPay.setRequestedAt(Instant.now());
        onboardPay.setConfirmedAt(Instant.now());
        onboardPay.setInternalReceiptReference("RCPT-ONBOARD-1M");
        onboardPay.setIdempotencyKey("E01-ONB-" + UUID.randomUUID());
        onboardPay = paymentRepository.saveAndFlush(onboardPay);

        // Approve cancellation -> must create refund ONLY for remaining 3,500,000 VND on bookingPay, NOT onboardPay!
        var c = workflowService.request(bookingId, Scenario.CUSTOMER, "Cancel with prior refund", null, "k-ref-" + UUID.randomUUID(), principal(env.owner()));
        var approved = workflowService.transition(c.caseId(), "approve", c.revision(), "Approve", principal(env.finance1()));
        assertEquals(Status.COMPLETED, approved.status());

        List<Refund> bookingPayRefunds = refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(bookingPay.getPaymentId());
        assertEquals(2, bookingPayRefunds.size(), "Expected prior 1.5M refund + new 3.5M cancellation refund");
        Refund cancelRefund = bookingPayRefunds.stream()
                .filter(r -> ("CANCEL_CASE:" + c.caseId() + ":" + bookingPay.getPaymentId()).equals(r.getIdempotencyKey()))
                .findFirst()
                .orElseThrow();
        assertEquals(RefundStatus.Requested, cancelRefund.getStatus());
        assertEquals(0, BigDecimal.valueOf(3_500_000).compareTo(cancelRefund.getRequestedAmount()));

        List<Refund> onboardRefunds = refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(onboardPay.getPaymentId());
        assertTrue(onboardRefunds.isEmpty(), "Onboard payment must not be included in booking cancellation refund handoff");
    }

    @Test
    void e01T21_workflowEnabledRejectsLegacyCancelEndpoint() {
        Env env = createEnv("LEGACY");
        BookingFixture fx = createBooking(env, BookingStatus.Confirmed, env.cabin1());
        BookingCancelRequest req = new BookingCancelRequest();
        req.setReason("Try bypass");
        CasmsPrincipal agentPrincipal = principal(env.assignedAgent());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(agentPrincipal, null, agentPrincipal.getAuthorities()));
        try {
            BusinessException ex = assertThrows(BusinessException.class, () ->
                    bookingController.cancel(fx.booking().getBookingId(), req, agentPrincipal));
            assertEquals("CANCELLATION_CASE_REQUIRED", ex.getCode());
            assertEquals(BookingStatus.Confirmed, bookingRepository.findById(fx.booking().getBookingId()).orElseThrow().getBookingStatus());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
