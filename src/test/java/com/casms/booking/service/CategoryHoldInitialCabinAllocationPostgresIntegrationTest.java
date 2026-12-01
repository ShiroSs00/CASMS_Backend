package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.InitialCabinAllocationRequest;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.CabinAllocationOptionsResponse;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.checkin.entity.CruiseCheckin;
import com.casms.checkin.enums.CruiseCheckinStatus;
import com.casms.checkin.repository.CruiseCheckinRepository;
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
import com.casms.pos.PassengerCardService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.CruiseShipFixtures;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;

@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
class CategoryHoldInitialCabinAllocationPostgresIntegrationTest {

    @Autowired private BookingCabinAllocationService allocationService;
    @Autowired private BookingService bookingService;
    @Autowired private CheckinService checkinService;
    @Autowired private PassengerCardService passengerCardService;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private PassengerRepository passengerRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private BookingContractRepository bookingContractRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private CruiseCheckinRepository cruiseCheckinRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    private record Fixture(
            Ship ship,
            Ship otherShip,
            Cruise cruise,
            Cabin balconySmall, // cap 2
            Cabin balconyLarge, // cap 4
            Cabin suiteCabin,   // cap 2, wrong category
            Cabin otherShipCabin,
            User assignedAgent,
            User unassignedAgent,
            CasmsPrincipal assignedPrincipal,
            CasmsPrincipal unassignedPrincipal,
            UUID offerId,
            UUID templateVersionId,
            UUID priceRevisionId) {}

    private Ship buildShip(String code, String name, int capacity) {
        Ship ship = new Ship();
        ship.setShipCode(code);
        ship.setShipName(name);
        ship.setTotalCapacity(capacity);
        ship.setTotalDecks(8);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new com.casms.ship.dto.request.ShipOperationalProfile(
                null, imo, null, null, null, java.time.LocalDate.of(2020, 1, 1), "VN",
                "TEST-" + UUID.randomUUID(), "Registry",
                java.time.LocalDate.of(2020, 2, 1), java.time.LocalDate.of(2100, 1, 1),
                null, null, null));
        return shipRepository.saveAndFlush(ship);
    }

    private Fixture createBaseFixture(String tag) {
        Ship ship = buildShip("SH-" + tag, "Ship " + tag, 200);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(5);
        deck.setDeckName("Deck 5 " + tag);
        deck = deckRepository.saveAndFlush(deck);

        Cabin balconySmall = new Cabin();
        balconySmall.setShip(ship);
        balconySmall.setDeck(deck);
        balconySmall.setCabinNumber("B201");
        balconySmall.setCabinType(CabinType.BALCONY);
        balconySmall.setCapacity(2);
        balconySmall.setStatus(CabinStatus.AVAILABLE);
        balconySmall = cabinRepository.saveAndFlush(balconySmall);

        Cabin balconyLarge = new Cabin();
        balconyLarge.setShip(ship);
        balconyLarge.setDeck(deck);
        balconyLarge.setCabinNumber("B401");
        balconyLarge.setCabinType(CabinType.BALCONY);
        balconyLarge.setCapacity(4);
        balconyLarge.setStatus(CabinStatus.AVAILABLE);
        balconyLarge = cabinRepository.saveAndFlush(balconyLarge);

        Cabin suiteCabin = new Cabin();
        suiteCabin.setShip(ship);
        suiteCabin.setDeck(deck);
        suiteCabin.setCabinNumber("S201");
        suiteCabin.setCabinType(CabinType.SUITE);
        suiteCabin.setCapacity(2);
        suiteCabin.setStatus(CabinStatus.AVAILABLE);
        suiteCabin = cabinRepository.saveAndFlush(suiteCabin);

        Ship otherShip = buildShip("OSH-" + tag, "Other Ship " + tag, 100);

        Deck otherDeck = new Deck();
        otherDeck.setShip(otherShip);
        otherDeck.setDeckNumber(2);
        otherDeck.setDeckName("Other Deck " + tag);
        otherDeck = deckRepository.saveAndFlush(otherDeck);

        Cabin otherShipCabin = new Cabin();
        otherShipCabin.setShip(otherShip);
        otherShipCabin.setDeck(otherDeck);
        otherShipCabin.setCabinNumber("OB201");
        otherShipCabin.setCabinType(CabinType.BALCONY);
        otherShipCabin.setCapacity(4);
        otherShipCabin.setStatus(CabinStatus.AVAILABLE);
        otherShipCabin = cabinRepository.saveAndFlush(otherShipCabin);

        var port = portRepository.findAll().getFirst();
        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-" + tag);
        cruise.setCruiseName("Cruise " + tag);
        cruise.setShip(ship);
        cruise.setDeparturePort(port);
        cruise.setReturnPort(port);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setSaleCurrency("VND");
        cruise.setDepartureDatetime(Instant.now().plus(2, ChronoUnit.HOURS)); // within 3h online check-in window
        cruise.setReturnDatetime(Instant.now().plus(3, ChronoUnit.DAYS));
        cruise.setExpectedPassengerCount(10);
        cruise = cruiseRepository.saveAndFlush(cruise);

        User assignedAgent = createUser("agent_ok_" + tag, Role.BOOKING_AGENT);
        User unassignedAgent = createUser("agent_no_" + tag, Role.BOOKING_AGENT);

        // Assign assignedAgent to this cruise via CruiseStaff (BookingAgentCruiseScope)
        jdbc.update(
                """
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', now())
                """,
                UUID.randomUUID(),
                cruise.getCruiseId(),
                assignedAgent.getUserId());

        CasmsPrincipal assignedPrincipal = new CasmsPrincipal(assignedAgent, rolePermissionRepository);
        CasmsPrincipal unassignedPrincipal = new CasmsPrincipal(unassignedAgent, rolePermissionRepository);

        UUID templateId = UUID.randomUUID();
        UUID templateVersionId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceRevisionId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO "FarePackageTemplate" (template_id, template_code, created_by, created_at, revision)
                VALUES (?, ?, ?, now(), 1)
                """,
                templateId,
                "TPL-" + tag,
                assignedAgent.getUserId());
        jdbc.update(
                """
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony Standard', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
                """,
                templateVersionId,
                templateId,
                assignedAgent.getUserId(),
                ship.getShipId());
        jdbc.update(
                """
                INSERT INTO "DepartureFarePackage"
                (offer_id, cruise_id, template_version_id, ship_id, logical_category, proposed_cabin_type, commercial_revision, sale_enabled, sale_requested, sales_start, sales_end, status, published_at, published_by, revision, created_at, created_by)
                VALUES (?, ?, ?, ?, 'BALCONY', 'BALCONY', 1, true, true, now() - interval '1 day', now() + interval '5 day', 'PUBLISHED', now(), ?, 1, now(), ?)
                """,
                offerId,
                cruise.getCruiseId(),
                templateVersionId,
                ship.getShipId(),
                assignedAgent.getUserId(),
                assignedAgent.getUserId());
        jdbc.update(
                """
                INSERT INTO "DepartureFarePackagePrice"
                (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                """,
                priceRevisionId,
                offerId,
                templateVersionId,
                assignedAgent.getUserId());

        return new Fixture(
                ship,
                otherShip,
                cruise,
                balconySmall,
                balconyLarge,
                suiteCabin,
                otherShipCabin,
                assignedAgent,
                unassignedAgent,
                assignedPrincipal,
                unassignedPrincipal,
                offerId,
                templateVersionId,
                priceRevisionId);
    }

    private User createUser(String username, Role role) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(username + "@test.local");
        u.setPasswordHash("hashed");
        u.setRoles(EnumSet.of(role));
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.saveAndFlush(u);
    }

    private record CreatedBooking(
            Booking booking,
            UUID leadBookingPassengerId,
            UUID leadUserId,
            List<UUID> memberIds) {}

    private CreatedBooking createConfirmedFareBooking(
            Fixture f,
            String refSuffix,
            CabinSelectionMode mode,
            String groupKey,
            int passengerCount,
            List<UUID> allowedCabinIds,
            Cabin preAssignedPhysicalCabin) throws Exception {
        User owner = createUser("pax_" + refSuffix, Role.PASSENGER);

        Booking booking = new Booking();
        booking.setBookingReference("BK-" + refSuffix);
        booking.setCruise(f.cruise());
        booking.setBookedByUser(owner);
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setConfirmedAt(Instant.now());
        booking.setAgreedFareAmount(new BigDecimal("10000000"));
        booking.setRequiredDepositAmount(new BigDecimal("3000000"));
        booking.setCurrency("VND");
        booking = bookingRepository.saveAndFlush(booking);

        BookingContract contract = new BookingContract();
        contract.setBooking(booking);
        contract.setContractReference("CT-" + refSuffix);
        contract.setDocumentReference("DOC-" + refSuffix);
        contract.setStatus(BookingContractStatus.Accepted);
        contract.setAcceptedAt(Instant.now());
        bookingContractRepository.saveAndFlush(contract);

        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setRequestedAmount(new BigDecimal("10000000"));
        payment.setConfirmedAmount(new BigDecimal("10000000"));
        payment.setCurrency("VND");
        payment.setPaymentMethod(PaymentMethod.GatewaySandbox);
        payment.setProcessorReference("GW-BK10-" + refSuffix);
        payment.setOperationType(PaymentOperationType.Collect);
        payment.setStatus(PaymentStatus.Confirmed);
        payment.setRequestedAt(Instant.now());
        payment.setConfirmedAt(Instant.now());
        payment.setIdempotencyKey("idem-pay-" + refSuffix + "-" + UUID.randomUUID());
        paymentRepository.saveAndFlush(payment);

        CruisePackagePurchaseSelection selection =
                new CruisePackagePurchaseSelection(
                        f.offerId(),
                        f.templateVersionId(),
                        f.priceRevisionId(),
                        f.ship().getShipId(),
                        "BALCONY",
                        CabinType.BALCONY,
                        new BigDecimal("5000000"),
                        "Balcony Standard",
                        "Test balcony package",
                        1,
                        1,
                        1L,
                        List.of(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        allowedCabinIds,
                        "VND");
        String payload = objectMapper.writeValueAsString(selection);

        List<UUID> memberIds = new ArrayList<>();
        UUID leadBpId = null;
        for (int i = 0; i < passengerCount; i++) {
            Passenger p = new Passenger();
            p.setFullName("Guest " + refSuffix + " #" + (i + 1));
            p.setEmail("guest_" + refSuffix + "_" + i + "@test.local");
            if (i == 0) p.setUser(owner);
            p = passengerRepository.saveAndFlush(p);

            BookingPassenger bp = new BookingPassenger();
            bp.setBooking(booking);
            bp.setPassenger(p);
            bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
            bp.setFareOfferId(f.offerId());
            bp.setFareTemplateVersionId(f.templateVersionId());
            bp.setFarePriceRevisionId(f.priceRevisionId());
            bp.setFareCabinCategory("BALCONY");
            bp.setCabinSelectionMode(mode);
            bp.setCabinGroupKey(groupKey);
            bp.setFareSelectionPayload(payload);
            bp = bookingPassengerRepository.saveAndFlush(bp);
            memberIds.add(bp.getBookingPassengerId());
            if (i == 0) leadBpId = bp.getBookingPassengerId();

            if (preAssignedPhysicalCabin != null) {
                CabinAssignment ca = new CabinAssignment();
                ca.setBookingPassenger(bp);
                ca.setCabin(preAssignedPhysicalCabin);
                ca.setValidFrom(Instant.now());
                ca.setAssignedByUser(f.assignedAgent());
                ca.setChangeReason("Physical cabin selected at booking");
                cabinAssignmentRepository.saveAndFlush(ca);
            }
        }
        return new CreatedBooking(booking, leadBpId, owner.getUserId(), memberIds);
    }

    @Test
    void bk04AndBk10FullLifecycleAndGuardsOnRealPostgres() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Fixture f = createBaseFixture(tag);
        List<UUID> allowed = List.of(f.balconySmall().getCabinId(), f.balconyLarge().getCabinId());

        // Booking 1: 2-person CATEGORY_HOLD group
        CreatedBooking cb1 = createConfirmedFareBooking(f, "G1-" + tag, CabinSelectionMode.CATEGORY_HOLD, "FAMILY-A", 2, allowed, null);
        Booking bk1 = cb1.booking();
        // Booking 2: 4-person CATEGORY_HOLD group (requires balconyLarge!)
        CreatedBooking cb2 = createConfirmedFareBooking(f, "G2-" + tag, CabinSelectionMode.CATEGORY_HOLD, "FAMILY-B", 4, allowed, null);
        Booking bk2 = cb2.booking();

        UUID leadBpId = cb1.leadBookingPassengerId();
        UUID leadUserId = cb1.leadUserId();

        // 8. Booking Agent scope: unassigned agent denied
        assertThrows(
                AccessDeniedException.class,
                () -> allocationService.getOptions(bk1.getBookingId(), f.unassignedPrincipal()));
        assertThrows(
                AccessDeniedException.class,
                () -> allocationService.allocateInitialCabin(
                        bk1.getBookingId(), "FAMILY-A",
                        new InitialCabinAllocationRequest(f.balconySmall().getCabinId(), "unassigned"),
                        f.unassignedPrincipal()));

        // 5 & 7. Remaining category-hold feasibility & rollback:
        // Allocating 2-person bk1 to balconyLarge (cap 4) would leave 4-person bk2 with only balconySmall (cap 2)!
        // Must fail with FARE_CATEGORY_CAPACITY_UNAVAILABLE and roll back all CabinAssignment rows!
        BusinessException feasibilityEx = assertThrows(
                BusinessException.class,
                () -> allocationService.allocateInitialCabin(
                        bk1.getBookingId(), "FAMILY-A",
                        new InitialCabinAllocationRequest(f.balconyLarge().getCabinId(), "bad fit"),
                        f.assignedPrincipal()));
        assertEquals("FARE_CATEGORY_CAPACITY_UNAVAILABLE", feasibilityEx.getCode());
        for (UUID memberId : cb1.memberIds()) {
            assertTrue(
                    cabinAssignmentRepository
                            .findByBookingPassengerBookingPassengerIdAndValidToIsNull(memberId)
                            .isEmpty(),
                    "Transaction must have rolled back cleanly");
        }

        // Options endpoint must NOT list balconyLarge for bk1 because it breaks bk2 feasibility!
        CabinAllocationOptionsResponse options = allocationService.getOptions(bk1.getBookingId(), f.assignedPrincipal());
        assertTrue(options.canAllocate());
        assertEquals(1, options.groups().size());
        assertEquals(1, options.groups().getFirst().eligibleCabins().size());
        assertEquals(f.balconySmall().getCabinId(), options.groups().getFirst().eligibleCabins().getFirst().getCabinId());

        // 2. Wrong category & wrong ship rejected
        BusinessException wrongCat = assertThrows(
                BusinessException.class,
                () -> allocationService.allocateInitialCabin(
                        bk1.getBookingId(), "FAMILY-A",
                        new InitialCabinAllocationRequest(f.suiteCabin().getCabinId(), "wrong cat"),
                        f.assignedPrincipal()));
        assertEquals("CABIN_CATEGORY_MISMATCH", wrongCat.getCode());

        BusinessException wrongShip = assertThrows(
                BusinessException.class,
                () -> allocationService.allocateInitialCabin(
                        bk1.getBookingId(), "FAMILY-A",
                        new InitialCabinAllocationRequest(f.otherShipCabin().getCabinId(), "wrong ship"),
                        f.assignedPrincipal()));
        assertEquals("CABIN_SHIP_MISMATCH", wrongShip.getCode());

        // 3. Insufficient capacity rejected (4-person bk2 into 2-person balconySmall)
        BusinessException smallCap = assertThrows(
                BusinessException.class,
                () -> allocationService.allocateInitialCabin(
                        bk2.getBookingId(), "FAMILY-B",
                        new InitialCabinAllocationRequest(f.balconySmall().getCabinId(), "too small"),
                        f.assignedPrincipal()));
        assertEquals("CABIN_INSUFFICIENT_CAPACITY", smallCap.getCode());

        // 9. Check-in BEFORE allocation: startCheckin succeeds, completeCheckin blocked (self-service & staff)
        CruiseCheckin started = checkinService.startCheckin(
                leadBpId, "Emergency Person", "+84912345678", leadUserId, false);
        assertEquals(CruiseCheckinStatus.InProgress, started.getCheckinStatus());

        BusinessException selfBlock = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(leadBpId, leadUserId, false));
        assertEquals("CHECKIN_CABIN_ALLOCATION_REQUIRED", selfBlock.getCode());

        BusinessException staffBlock = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(
                        leadBpId, f.assignedAgent().getUserId(), true, f.assignedAgent().getUserId()));
        assertEquals("CHECKIN_CABIN_ALLOCATION_REQUIRED", staffBlock.getCode());

        // 1. Valid group allocation: bk1 -> balconySmall (atomic, preserves CATEGORY_HOLD, does NOT auto-complete check-in)
        BookingDetailResponse allocated = allocationService.allocateInitialCabin(
                bk1.getBookingId(), "FAMILY-A",
                new InitialCabinAllocationRequest(f.balconySmall().getCabinId(), "Initial allocation"),
                f.assignedPrincipal());
        assertEquals(2, allocated.getPassengers().size());
        for (var p : allocated.getPassengers()) {
            assertEquals(f.balconySmall().getCabinId(), p.getCabinId());
            assertEquals(f.balconySmall().getCabinNumber(), p.getCabinNumber());
            assertEquals(CabinSelectionMode.CATEGORY_HOLD, p.getCabinSelectionMode());
        }
        // Check-in must NOT be auto-completed by allocation
        CruiseCheckin afterAlloc = cruiseCheckinRepository
                .findByBookingPassenger_BookingPassengerId(leadBpId).orElseThrow();
        assertEquals(CruiseCheckinStatus.InProgress, afterAlloc.getCheckinStatus());

        // 6. Duplicate request (idempotent retry) & already-allocated guard
        BookingDetailResponse idempotent = allocationService.allocateInitialCabin(
                bk1.getBookingId(), "FAMILY-A",
                new InitialCabinAllocationRequest(f.balconySmall().getCabinId(), "retry"),
                f.assignedPrincipal());
        assertEquals(f.balconySmall().getCabinId(), idempotent.getPassengers().getFirst().getCabinId());
        assertEquals(1, cabinAssignmentRepository.findByBookingPassengerBookingPassengerId(leadBpId).size());

        BusinessException alreadyAlloc = assertThrows(
                BusinessException.class,
                () -> allocationService.allocateInitialCabin(
                        bk1.getBookingId(), "FAMILY-A",
                        new InitialCabinAllocationRequest(f.balconyLarge().getCabinId(), "try change"),
                        f.assignedPrincipal()));
        assertEquals("CABIN_GROUP_ALREADY_ALLOCATED", alreadyAlloc.getCode());

        // Existing change-cabin still rejects fare-managed booking with FARE_CABIN_CHANGE_NOT_SUPPORTED
        var changeReq = new com.casms.booking.dto.request.CabinChangeRequest();
        changeReq.setBookingPassengerId(leadBpId);
        changeReq.setNewCabinId(f.balconyLarge().getCabinId());
        BusinessException changeBlocked = assertThrows(
                BusinessException.class,
                () -> bookingService.changeCabin(changeReq, f.assignedPrincipal()));
        assertEquals("FARE_CABIN_CHANGE_NOT_SUPPORTED", changeBlocked.getCode());

        // 9 & 10. Complete check-in AFTER allocation -> BoardingReady -> Card issuance succeeds!
        CruiseCheckin completed = checkinService.completeCheckin(leadBpId, leadUserId, false);
        assertEquals(CruiseCheckinStatus.BoardingReady, completed.getCheckinStatus());

        PassengerCardService.CardClaim claim = passengerCardService.issue(leadBpId, leadUserId);
        assertNotNull(claim.code());

        // 9 & 10 (Stale BoardingReady with missing cabin): simulate historical BoardingReady without CabinAssignment
        UUID bk2LeadId = cb2.leadBookingPassengerId();
        UUID bk2UserId = cb2.leadUserId();
        BookingPassenger bk2Lead = bookingPassengerRepository.findById(bk2LeadId).orElseThrow();
        CruiseCheckin historicalStale = new CruiseCheckin();
        historicalStale.setBookingPassenger(bk2Lead);
        historicalStale.setCheckinStatus(CruiseCheckinStatus.BoardingReady);
        historicalStale.setEmergencyContactName("Hist Contact");
        historicalStale.setEmergencyContactPhone("+84912345679");
        historicalStale.setLocationTrackingAllowed(true);
        historicalStale.setLocationSharingAllowed(true);
        historicalStale.setCompletedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        historicalStale.setBoardingReadyAt(Instant.now().minus(1, ChronoUnit.HOURS));
        cruiseCheckinRepository.saveAndFlush(historicalStale);

        // Idempotent BoardingReady path must still block missing cabin without rewriting historical row!
        BusinessException staleCheckin = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(bk2LeadId, bk2UserId, false));
        assertEquals("CHECKIN_CABIN_ALLOCATION_REQUIRED", staleCheckin.getCode());

        // Card issuance must also reject stale BoardingReady with missing cabin!
        BusinessException staleCard = assertThrows(
                BusinessException.class,
                () -> passengerCardService.issue(bk2LeadId, bk2UserId));
        assertEquals("PASSENGER_CARD_CABIN_REQUIRED", staleCard.getCode());
    }

    @Test
    void bk04ConcurrentAllocationAndPhysicalCabinRegressionOnRealPostgres() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Fixture f = createBaseFixture(tag);
        List<UUID> allowed = List.of(f.balconySmall().getCabinId(), f.balconyLarge().getCabinId());

        // 4. Concurrent allocation: two CATEGORY_HOLD bookings race for balconySmall
        Booking race1 = createConfirmedFareBooking(f, "R1-" + tag, CabinSelectionMode.CATEGORY_HOLD, "RACE-1", 2, allowed, null).booking();
        Booking race2 = createConfirmedFareBooking(f, "R2-" + tag, CabinSelectionMode.CATEGORY_HOLD, "RACE-2", 2, allowed, null).booking();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        Callable<Void> task1 = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            try {
                allocationService.allocateInitialCabin(
                        race1.getBookingId(), "RACE-1",
                        new InitialCabinAllocationRequest(f.balconySmall().getCabinId(), "race1"),
                        f.assignedPrincipal());
                successes.incrementAndGet();
            } catch (BusinessException ex) {
                conflicts.incrementAndGet();
            }
            return null;
        };
        Callable<Void> task2 = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            try {
                allocationService.allocateInitialCabin(
                        race2.getBookingId(), "RACE-2",
                        new InitialCabinAllocationRequest(f.balconySmall().getCabinId(), "race2"),
                        f.assignedPrincipal());
                successes.incrementAndGet();
            } catch (BusinessException ex) {
                conflicts.incrementAndGet();
            }
            return null;
        };

        Future<Void> f1 = pool.submit(task1);
        Future<Void> f2 = pool.submit(task2);
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();
        f1.get(15, TimeUnit.SECONDS);
        f2.get(15, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertEquals(1, successes.get(), "Exactly one concurrent allocation must succeed");
        assertEquals(1, conflicts.get(), "Exactly one concurrent allocation must fail with conflict");

        // 11. PHYSICAL_CABIN regression: already has physical CabinAssignment, options has 0 CATEGORY_HOLD groups,
        // completes check-in and issues card cleanly.
        CreatedBooking phys = createConfirmedFareBooking(
                f, "PH-" + tag, CabinSelectionMode.PHYSICAL_CABIN, "CABIN:" + f.balconyLarge().getCabinId(),
                1, allowed, f.balconyLarge());
        CabinAllocationOptionsResponse physOpts = allocationService.getOptions(phys.booking().getBookingId(), f.assignedPrincipal());
        assertTrue(physOpts.groups().isEmpty());

        UUID physBpId = phys.leadBookingPassengerId();
        UUID physUserId = phys.leadUserId();
        checkinService.startCheckin(physBpId, "Contact Phys", "+84912345680", physUserId, false);
        CruiseCheckin physDone = checkinService.completeCheckin(physBpId, physUserId, false);
        assertEquals(CruiseCheckinStatus.BoardingReady, physDone.getCheckinStatus());
        assertNotNull(passengerCardService.issue(physBpId, physUserId).code());
    }
}
