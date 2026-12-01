package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.InitialCabinAllocationRequest;
import com.casms.booking.dto.response.CabinAllocationOptionsResponse;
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
import com.casms.checkin.entity.CruiseCheckin;
import com.casms.checkin.enums.CruiseCheckinStatus;
import com.casms.checkin.service.CheckinService;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackagePurchaseSelection;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.repository.PaymentRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.ShipOperationalProfile;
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
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * MF3-D02 live PostgreSQL integration tests for initial cabin allocation lifecycle,
 * read/write options integrity, and staff Check-in Desk guards (D02-T01 through D02-T14).
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
class BookingCabinAllocationD02PostgresIntegrationTest {

    @Autowired private BookingCabinAllocationService allocationService;
    @Autowired private CheckinService checkinService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private BookingContractRepository bookingContractRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PassengerRepository passengerRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    private record Env(
            Ship ship,
            Cruise cruise,
            Cabin cabin1,
            Cabin cabin2,
            User assignedAgent,
            User unassignedAgent,
            UUID offerId,
            UUID templateVersionId,
            UUID priceRevisionId) {
        CasmsPrincipal assignedPrincipal(RolePermissionRepository repo) {
            return new CasmsPrincipal(assignedAgent, repo);
        }

        CasmsPrincipal unassignedPrincipal(RolePermissionRepository repo) {
            return new CasmsPrincipal(unassignedAgent, repo);
        }
    }

    private Env createEnv(String tag) {
        Ship ship = new Ship();
        ship.setShipCode("D02-" + tag);
        ship.setShipName("D02 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new ShipOperationalProfile(
                null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                "MF3D02-" + UUID.randomUUID(), "Registry",
                LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(4);
        deck.setDeckName("Deck 4");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin cabin1 = saveCabin(ship, deck, "D401", 4);
        Cabin cabin2 = saveCabin(ship, deck, "D402", 4);

        var ports = portRepository.findAll().stream()
                .filter(p -> "VN".equalsIgnoreCase(p.getCountryCode()) && p.getTimeZoneId() != null)
                .toList();
        Port depPort = ports.getFirst();
        if (depPort.getStatus() != PortStatus.ACTIVE) {
            depPort.setStatus(PortStatus.ACTIVE);
            depPort = portRepository.saveAndFlush(depPort);
        }
        Port retPort = ports.size() > 1 ? ports.get(1) : depPort;

        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-D02-" + tag);
        cruise.setCruiseName("D02 Cruise " + tag);
        cruise.setShip(ship);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(depPort);
        cruise.setReturnPort(retPort);
        cruise.setDepartureDatetime(Instant.now().plus(90, ChronoUnit.MINUTES));
        cruise.setReturnDatetime(Instant.now().plus(3, ChronoUnit.DAYS));
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setSaleCurrency("VND");
        cruise = cruiseRepository.saveAndFlush(cruise);

        User assignedAgent = createUser("d02_agt_" + tag, Role.BOOKING_AGENT);
        User unassignedAgent = createUser("d02_other_agt_" + tag, Role.BOOKING_AGENT);
        jdbc.update("""
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', now())
                """, UUID.randomUUID(), cruise.getCruiseId(), assignedAgent.getUserId());

        UUID tplId = UUID.randomUUID();
        UUID tplVerId = UUID.randomUUID();
        UUID logicalCatId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceRevId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "FarePackageTemplate" (template_id, template_code, created_by, created_at, revision)
                VALUES (?, ?, ?, now(), 1)
                """, tplId, "TPL-D02-" + tag, assignedAgent.getUserId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony D02', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
                """, tplVerId, tplId, assignedAgent.getUserId(), ship.getShipId());
        jdbc.update("""
                INSERT INTO "CruisePackageLogicalCategory"
                (logical_category_id, origin_template_id, display_name, source_ship_id, source_cabin_type)
                VALUES (?, ?, 'Balcony', ?, 'BALCONY')
                """, logicalCatId, tplId, ship.getShipId());
        jdbc.update("""
                INSERT INTO "CruisePackageVersionCategory" (logical_category_id, template_version_id)
                VALUES (?, ?)
                """, logicalCatId, tplVerId);
        jdbc.update("""
                INSERT INTO "DepartureFarePackage"
                (offer_id, cruise_id, template_version_id, ship_id, logical_category, logical_category_id, proposed_cabin_type, commercial_revision, sale_enabled, sale_requested, sales_start, sales_end, status, published_at, published_by, revision, created_at, created_by)
                VALUES (?, ?, ?, ?, 'BALCONY', ?, 'BALCONY', 1, true, true, now() - interval '1 day', now() + interval '5 day', 'PUBLISHED', now(), ?, 1, now(), ?)
                """, offerId, cruise.getCruiseId(), tplVerId, ship.getShipId(), logicalCatId, assignedAgent.getUserId(), assignedAgent.getUserId());
        jdbc.update("""
                INSERT INTO "DepartureFarePackagePrice"
                (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                """, priceRevId, offerId, tplVerId, assignedAgent.getUserId());

        return new Env(ship, cruise, cabin1, cabin2, assignedAgent, unassignedAgent, offerId, tplVerId, priceRevId);
    }

    private record CreatedGroup(Booking booking, List<BookingPassenger> members) {}

    private CreatedGroup createGroupBooking(
            Env env, String tag, BookingStatus status, String groupKey, int count, boolean includeValidPayload) throws Exception {
        User owner = createUser("d02_pax_" + tag, Role.PASSENGER);
        Booking booking = new Booking();
        booking.setBookingReference("BK-D02-" + tag.toUpperCase());
        booking.setCruise(env.cruise());
        booking.setBookedByUser(owner);
        booking.setBookingStatus(status);
        if (status == BookingStatus.Confirmed) booking.setConfirmedAt(Instant.now());
        booking.setAgreedFareAmount(new BigDecimal("10000000"));
        booking.setRequiredDepositAmount(new BigDecimal("3000000"));
        booking.setCurrency("VND");
        booking = bookingRepository.saveAndFlush(booking);

        BookingContract contract = new BookingContract();
        contract.setBooking(booking);
        contract.setContractReference("CT-D02-" + tag);
        contract.setDocumentReference("DOC-D02-" + tag);
        contract.setStatus(BookingContractStatus.Accepted);
        contract.setAcceptedAt(Instant.now());
        bookingContractRepository.saveAndFlush(contract);

        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setRequestedAmount(new BigDecimal("10000000"));
        payment.setConfirmedAmount(new BigDecimal("10000000"));
        payment.setCurrency("VND");
        payment.setPaymentMethod(PaymentMethod.Cash);
        payment.setInternalReceiptReference("RCPT-D02-" + tag);
        payment.setOperationType(PaymentOperationType.Collect);
        payment.setStatus(PaymentStatus.Confirmed);
        payment.setRequestedAt(Instant.now());
        payment.setConfirmedAt(Instant.now());
        payment.setIdempotencyKey("d02-pay-" + tag + "-" + UUID.randomUUID());
        paymentRepository.saveAndFlush(payment);

        CruisePackagePurchaseSelection selection = new CruisePackagePurchaseSelection(
                env.offerId(), env.templateVersionId(), env.priceRevisionId(), env.ship().getShipId(),
                "BALCONY", CabinType.BALCONY, new BigDecimal("5000000"),
                "Balcony D02", "Test", 1, 1, 1L, List.of(),
                UUID.randomUUID(), UUID.randomUUID(),
                List.of(env.cabin1().getCabinId(), env.cabin2().getCabinId()), "VND");
        String validPayload = objectMapper.writeValueAsString(selection);

        List<BookingPassenger> members = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Passenger p = new Passenger();
            p.setFullName("Guest " + tag + " #" + (i + 1));
            p.setEmail("g_" + tag + "_" + i + "@casms.test");
            if (i == 0) p.setUser(owner);
            p = passengerRepository.saveAndFlush(p);

            BookingPassenger bp = new BookingPassenger();
            bp.setBooking(booking);
            bp.setPassenger(p);
            bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
            bp.setFareOfferId(env.offerId());
            bp.setFareTemplateVersionId(env.templateVersionId());
            bp.setFarePriceRevisionId(env.priceRevisionId());
            bp.setFareCabinCategory("BALCONY");
            bp.setCabinSelectionMode(CabinSelectionMode.CATEGORY_HOLD);
            bp.setCabinGroupKey(groupKey);
            bp.setFareSelectionPayload((includeValidPayload || i == 0) ? validPayload : "{}");
            bp = bookingPassengerRepository.saveAndFlush(bp);
            members.add(bp);
        }
        return new CreatedGroup(booking, members);
    }

    private void assignCabin(BookingPassenger bp, Cabin cabin, User actor) {
        CabinAssignment ca = new CabinAssignment();
        ca.setBookingPassenger(bp);
        ca.setCabin(cabin);
        ca.setValidFrom(Instant.now());
        ca.setAssignedByUser(actor);
        ca.setChangeReason("Test assignment");
        cabinAssignmentRepository.saveAndFlush(ca);
    }

    @Test
    void d02_T01_to_T05_and_T09_T10_lifecycleAgreementAndAuthorization() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        CasmsPrincipal assigned = env.assignedPrincipal(rolePermissionRepository);
        CasmsPrincipal unassigned = env.unassignedPrincipal(rolePermissionRepository);

        CreatedGroup confirmed = createGroupBooking(env, tag + "c", BookingStatus.Confirmed, "GRP-1", 2, true);
        CreatedGroup draft = createGroupBooking(env, tag + "d", BookingStatus.Draft, "GRP-D", 1, true);

        // D02-T10: Unassigned Booking Agent cannot read options or allocate
        assertThrows(AccessDeniedException.class, () -> allocationService.getOptions(confirmed.booking().getBookingId(), unassigned));
        assertThrows(AccessDeniedException.class, () -> allocationService.allocateInitialCabin(
                confirmed.booking().getBookingId(), "GRP-1", new InitialCabinAllocationRequest(env.cabin1().getCabinId(), "unauth"), unassigned));

        // D02-T02: Draft booking cannot allocate
        CabinAllocationOptionsResponse draftOpts = allocationService.getOptions(draft.booking().getBookingId(), assigned);
        assertFalse(draftOpts.canAllocate());
        assertEquals("BOOKING_NOT_CONFIRMED_FOR_ALLOCATION",
                assertThrows(BusinessException.class, () -> allocationService.allocateInitialCabin(
                        draft.booking().getBookingId(), "GRP-D", new InitialCabinAllocationRequest(env.cabin1().getCabinId(), "draft"), assigned)).getCode());

        // D02-T01: Confirmed booking + PUBLISHED cruise permits allocation
        CabinAllocationOptionsResponse okOpts = allocationService.getOptions(confirmed.booking().getBookingId(), assigned);
        assertTrue(okOpts.canAllocate());
        assertEquals(2, okOpts.groups().getFirst().eligibleCabins().size());
        allocationService.allocateInitialCabin(
                confirmed.booking().getBookingId(), "GRP-1", new InitialCabinAllocationRequest(env.cabin1().getCabinId(), "init"), assigned);

        // D02-T09: Same-cabin replay preserves existing assignment without duplicating rows
        allocationService.allocateInitialCabin(
                confirmed.booking().getBookingId(), "GRP-1", new InitialCabinAllocationRequest(env.cabin1().getCabinId(), "replay"), assigned);
        for (BookingPassenger m : confirmed.members()) {
            assertTrue(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(m.getBookingPassengerId()).isPresent());
        }

        // D02-T04 & D02-T05: IN_PROGRESS cruise blocks NEW initial allocation in BOTH getOptions and allocateInitialCabin,
        // while preserving historical read access and idempotent readback for already allocated group!
        CreatedGroup unallocBeforeStart = createGroupBooking(env, tag + "u", BookingStatus.Confirmed, "GRP-U", 1, true);
        Cruise freshCruise = cruiseRepository.findById(env.cruise().getCruiseId()).orElseThrow();
        freshCruise.setStatus(CruiseStatus.IN_PROGRESS);
        freshCruise = cruiseRepository.saveAndFlush(freshCruise);

        CabinAllocationOptionsResponse inProgOpts = allocationService.getOptions(unallocBeforeStart.booking().getBookingId(), assigned);
        assertFalse(inProgOpts.canAllocate(), "D02-T04: IN_PROGRESS cruise must report canAllocate=false");
        assertEquals("CRUISE_CLOSED_FOR_ALLOCATION", inProgOpts.blockerCode());
        assertTrue(inProgOpts.groups().getFirst().eligibleCabins().isEmpty(), "D02-T05: IN_PROGRESS cruise must offer 0 eligible cabins");
        BusinessException inProgMut = assertThrows(BusinessException.class, () -> allocationService.allocateInitialCabin(
                unallocBeforeStart.booking().getBookingId(), "GRP-U", new InitialCabinAllocationRequest(env.cabin2().getCabinId(), "late"), assigned));
        assertEquals("CRUISE_CLOSED_FOR_ALLOCATION", inProgMut.getCode());

        // Historical read + idempotent readback for already-allocated group still works during IN_PROGRESS
        CabinAllocationOptionsResponse histOpts = allocationService.getOptions(confirmed.booking().getBookingId(), assigned);
        assertTrue(histOpts.groups().getFirst().allocated());
        assertEquals(env.cabin1().getCabinId(), histOpts.groups().getFirst().assignedCabinId());
        assertDoesNotThrow(() -> allocationService.allocateInitialCabin(
                confirmed.booking().getBookingId(), "GRP-1", new InitialCabinAllocationRequest(env.cabin1().getCabinId(), "idempotent"), assigned));

        // D02-T03: COMPLETED cruise also rejects new allocation (use CRUISE_MANAGER principal since DB trigger deactivates CruiseStaff on COMPLETED)
        User manager = createUser("d02_mgr_" + tag, Role.CRUISE_MANAGER);
        CasmsPrincipal managerPrincipal = new CasmsPrincipal(manager, rolePermissionRepository);
        freshCruise = cruiseRepository.findById(env.cruise().getCruiseId()).orElseThrow();
        freshCruise.setStatus(CruiseStatus.COMPLETED);
        cruiseRepository.saveAndFlush(freshCruise);
        CabinAllocationOptionsResponse compOpts = allocationService.getOptions(unallocBeforeStart.booking().getBookingId(), managerPrincipal);
        assertFalse(compOpts.canAllocate());
        assertEquals("CRUISE_CLOSED_FOR_ALLOCATION", compOpts.blockerCode());
        assertEquals("CRUISE_CLOSED_FOR_ALLOCATION",
                assertThrows(BusinessException.class, () -> allocationService.allocateInitialCabin(
                        unallocBeforeStart.booking().getBookingId(), "GRP-U", new InitialCabinAllocationRequest(env.cabin2().getCabinId(), "done"), managerPrincipal)).getCode());
    }

    @Test
    void d02_T06_to_T08_readWriteOptionsIntegrityForMissingSelectionPartialAndSplitGroups() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        CasmsPrincipal assigned = env.assignedPrincipal(rolePermissionRepository);

        // D02-T06: Missing purchased selection evidence on 2nd member -> MUST NOT return misleading eligible cabins
        CreatedGroup badSel = createGroupBooking(env, tag + "ms", BookingStatus.Confirmed, "GRP-MS", 2, false);
        CabinAllocationOptionsResponse badSelOpts = allocationService.getOptions(badSel.booking().getBookingId(), assigned);
        assertEquals(1, badSelOpts.groups().size());
        assertEquals("FARE_PURCHASE_INTENT_INVALID", badSelOpts.groups().getFirst().blockerCode());
        assertTrue(badSelOpts.groups().getFirst().eligibleCabins().isEmpty(),
                "D02-T06: Missing purchase selection on any member must return empty eligibleCabins");

        // D02-T07: Partially allocated group (1 of 2 members assigned) -> NOT allocated AND NOT normally allocatable
        CreatedGroup partial = createGroupBooking(env, tag + "pa", BookingStatus.Confirmed, "GRP-PA", 2, true);
        assignCabin(partial.members().get(0), env.cabin1(), env.assignedAgent());
        CabinAllocationOptionsResponse partialOpts = allocationService.getOptions(partial.booking().getBookingId(), assigned);
        assertFalse(partialOpts.groups().getFirst().allocated(), "D02-T07: Partially allocated group must not report allocated=true");
        assertEquals("CABIN_GROUP_PARTIALLY_ALLOCATED", partialOpts.groups().getFirst().blockerCode());
        assertTrue(partialOpts.groups().getFirst().eligibleCabins().isEmpty(),
                "D02-T07: Partially allocated group must not present normal eligibleCabins");

        // D02-T08: Split/inconsistent group (member 0 in cabin1, member 1 in cabin2) -> NOT allocated=true, NO eligibleCabins, history untouched!
        CreatedGroup split = createGroupBooking(env, tag + "sp", BookingStatus.Confirmed, "GRP-SP", 2, true);
        assignCabin(split.members().get(0), env.cabin1(), env.assignedAgent());
        assignCabin(split.members().get(1), env.cabin2(), env.assignedAgent());
        CabinAllocationOptionsResponse splitOpts = allocationService.getOptions(split.booking().getBookingId(), assigned);
        assertFalse(splitOpts.groups().getFirst().allocated(),
                "D02-T08: Split group assigned to 2 different cabins must NOT report allocated=true");
        assertEquals("CABIN_GROUP_ASSIGNMENT_INCONSISTENT", splitOpts.groups().getFirst().blockerCode());
        assertTrue(splitOpts.groups().getFirst().eligibleCabins().isEmpty(),
                "D02-T08: Split group must NOT offer normal eligibleCabins");
        // Verify history untouched
        assertEquals(env.cabin1().getCabinId(),
                cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(split.members().get(0).getBookingPassengerId())
                        .orElseThrow().getCabin().getCabinId());
        assertEquals(env.cabin2().getCabinId(),
                cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(split.members().get(1).getBookingPassengerId())
                        .orElseThrow().getCabin().getCabinId());
    }

    @Test
    void d02_T11_to_T14_staffCheckinDeskGuardsWithPhysicalCabinAndParticipation() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        CasmsPrincipal assigned = env.assignedPrincipal(rolePermissionRepository);
        CreatedGroup grp = createGroupBooking(env, tag + "ck", BookingStatus.Confirmed, "GRP-CK", 2, true);
        UUID bp1 = grp.members().get(0).getBookingPassengerId();
        UUID bp2 = grp.members().get(1).getBookingPassengerId();

        // D02-T11: Assigned staff can prepare (start) check-in before physical cabin allocation
        CruiseCheckin started = checkinService.startCheckin(bp1, "Staff Prep Contact", "+84912345678",
                env.assignedAgent().getUserId(), true, env.assignedAgent().getUserId());
        assertEquals(CruiseCheckinStatus.InProgress, started.getCheckinStatus());

        // D02-T12: Missing physical cabin blocks BoardingReady
        assertEquals("CHECKIN_CABIN_ALLOCATION_REQUIRED",
                assertThrows(BusinessException.class, () -> checkinService.completeCheckin(
                        bp1, env.assignedAgent().getUserId(), true, env.assignedAgent().getUserId())).getCode());

        // D02-T13: Allocate valid physical cabin -> BoardingReady succeeds
        allocationService.allocateInitialCabin(
                grp.booking().getBookingId(), "GRP-CK", new InitialCabinAllocationRequest(env.cabin1().getCabinId(), "desk"), assigned);
        CruiseCheckin ready = checkinService.completeCheckin(
                bp1, env.assignedAgent().getUserId(), true, env.assignedAgent().getUserId());
        assertEquals(CruiseCheckinStatus.BoardingReady, ready.getCheckinStatus());

        // D02-T14: Inactive passenger cannot perform new check-in mutation
        BookingPassenger second = bookingPassengerRepository.findById(bp2).orElseThrow();
        second.setParticipationStatus(BookingPassengerParticipationStatus.Cancelled);
        bookingPassengerRepository.saveAndFlush(second);
        assertEquals("CHECKIN_PASSENGER_INELIGIBLE",
                assertThrows(BusinessException.class, () -> checkinService.startCheckin(
                        bp2, "Inactive", "+84912345679", env.assignedAgent().getUserId(), true, env.assignedAgent().getUserId())).getCode());
    }

    private User createUser(String username, Role role) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(username + "@casms.test");
        u.setPasswordHash("x");
        u.setRoles(EnumSet.of(role));
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.saveAndFlush(u);
    }

    private Cabin saveCabin(Ship ship, Deck deck, String number, int capacity) {
        Cabin c = new Cabin();
        c.setShip(ship);
        c.setDeck(deck);
        c.setCabinNumber(number);
        c.setCabinType(CabinType.BALCONY);
        c.setCapacity(capacity);
        c.setStatus(CabinStatus.AVAILABLE);
        return cabinRepository.saveAndFlush(c);
    }
}
