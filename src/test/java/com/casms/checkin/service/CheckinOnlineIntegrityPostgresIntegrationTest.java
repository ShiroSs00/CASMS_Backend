package com.casms.checkin.service;

import static org.junit.jupiter.api.Assertions.*;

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
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.PassengerDocumentType;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.InstallmentStatus;
import com.casms.payment.enums.InstallmentType;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * MF3-D01 live PostgreSQL online check-in integrity integration tests (D01-T01 through D01-T15, D01-T20).
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
class CheckinOnlineIntegrityPostgresIntegrationTest {

    @Autowired private CheckinService checkinService;
    @Autowired private CruiseCheckinRepository checkinRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private BookingContractRepository bookingContractRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private InstallmentRepository installmentRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PassengerRepository passengerRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private JdbcTemplate jdbc;

    private record Fixture(
            User booker,
            User companionUser,
            User unrelatedUser,
            Ship ship,
            Cabin validCabin,
            Cabin wrongShipCabin,
            Cruise cruise,
            Booking booking,
            BookingPassenger primaryBp,
            BookingPassenger companionBp,
            BookingContract contract,
            Installment depositInst,
            Installment finalInst) {}

    private Fixture createBaseFixture(Instant departureTime, BigDecimal totalFare, CabinSelectionMode mode) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        User booker = saveUser("d01_booker_" + tag);
        User companionUser = saveUser("d01_comp_" + tag);
        User unrelatedUser = saveUser("d01_other_" + tag);

        Ship ship = saveShip("D01S-" + tag);
        Deck deck = saveDeck(ship, 4, "Deck 4 " + tag);
        Cabin validCabin = saveCabin(ship, deck, "C101", CabinStatus.AVAILABLE);

        Ship otherShip = saveShip("D01O-" + tag);
        Deck otherDeck = saveDeck(otherShip, 4, "Other Deck " + tag);
        Cabin wrongShipCabin = saveCabin(otherShip, otherDeck, "X999", CabinStatus.AVAILABLE);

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
        cruise.setCruiseCode("CR-D01-" + tag);
        cruise.setCruiseName("D01 Cruise " + tag);
        cruise.setShip(ship);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(depPort);
        cruise.setReturnPort(retPort);
        cruise.setDepartureDatetime(departureTime);
        cruise.setReturnDatetime(departureTime != null ? departureTime.plus(3, ChronoUnit.DAYS) : Instant.now().plus(3, ChronoUnit.DAYS));
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setSaleCurrency("VND");
        cruise = cruiseRepository.saveAndFlush(cruise);

        Booking booking = new Booking();
        booking.setCruise(cruise);
        booking.setBookedByUser(booker);
        booking.setBookingReference("BK-D01-" + tag.toUpperCase());
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setCurrency("VND");
        booking.setAgreedFareAmount(totalFare);
        booking.setRequiredDepositAmount(totalFare.multiply(new BigDecimal("0.30")));
        booking = bookingRepository.saveAndFlush(booking);

        BookingContract contract = new BookingContract();
        contract.setBooking(booking);
        contract.setContractReference("CT-" + tag);
        contract.setDocumentReference("DOC-" + tag);
        contract.setStatus(BookingContractStatus.Accepted);
        contract.setAcceptedAt(Instant.now().minus(1, ChronoUnit.DAYS));
        contract = bookingContractRepository.saveAndFlush(contract);

        UUID fareOfferId = null;
        UUID farePriceRevId = null;
        UUID fareTplVerId = null;
        if (mode == CabinSelectionMode.CATEGORY_HOLD) {
            UUID tplId = UUID.randomUUID();
            fareTplVerId = UUID.randomUUID();
            UUID logicalCatId = UUID.randomUUID();
            fareOfferId = UUID.randomUUID();
            farePriceRevId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "FarePackageTemplate" (template_id, template_code, created_by, created_at, revision)
                    VALUES (?, ?, ?, now(), 1)
                    """, tplId, "TPL-D01-" + tag, booker.getUserId());
            jdbc.update("""
                    INSERT INTO "FarePackageTemplateVersion"
                    (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                    VALUES (?, ?, 1, 'Balcony D01', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
                    """, fareTplVerId, tplId, booker.getUserId(), ship.getShipId());
            jdbc.update("""
                    INSERT INTO "CruisePackageLogicalCategory"
                    (logical_category_id, origin_template_id, display_name, source_ship_id, source_cabin_type)
                    VALUES (?, ?, 'Balcony', ?, 'BALCONY')
                    """, logicalCatId, tplId, ship.getShipId());
            jdbc.update("""
                    INSERT INTO "CruisePackageVersionCategory" (logical_category_id, template_version_id)
                    VALUES (?, ?)
                    """, logicalCatId, fareTplVerId);
            jdbc.update("""
                    INSERT INTO "DepartureFarePackage"
                    (offer_id, cruise_id, template_version_id, ship_id, logical_category, logical_category_id, proposed_cabin_type, commercial_revision, sale_enabled, sale_requested, sales_start, sales_end, status, published_at, published_by, revision, created_at, created_by)
                    VALUES (?, ?, ?, ?, 'BALCONY', ?, 'BALCONY', 1, true, true, now() - interval '1 day', now() + interval '5 day', 'PUBLISHED', now(), ?, 1, now(), ?)
                    """, fareOfferId, cruise.getCruiseId(), fareTplVerId, ship.getShipId(), logicalCatId, booker.getUserId(), booker.getUserId());
            jdbc.update("""
                    INSERT INTO "DepartureFarePackagePrice"
                    (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                    VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                    """, farePriceRevId, fareOfferId, fareTplVerId, booker.getUserId());
        }

        Passenger p1 = savePassenger(booker, "Primary Guest " + tag, "0101" + tag);
        BookingPassenger primaryBp = new BookingPassenger();
        primaryBp.setBooking(booking);
        primaryBp.setPassenger(p1);
        primaryBp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        primaryBp.setCabinSelectionMode(mode);
        if (mode == CabinSelectionMode.CATEGORY_HOLD) {
            primaryBp.setCabinGroupKey("G1-" + tag);
            primaryBp.setFareOfferId(fareOfferId);
            primaryBp.setFarePriceRevisionId(farePriceRevId);
            primaryBp.setFareTemplateVersionId(fareTplVerId);
            primaryBp.setFareCabinCategory("BALCONY");
            primaryBp.setFareSelectionPayload("{}");
        }
        primaryBp = bookingPassengerRepository.saveAndFlush(primaryBp);

        Passenger p2 = savePassenger(companionUser, "Companion Guest " + tag, "0202" + tag);
        BookingPassenger companionBp = new BookingPassenger();
        companionBp.setBooking(booking);
        companionBp.setPassenger(p2);
        companionBp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        companionBp.setCabinSelectionMode(mode);
        if (mode == CabinSelectionMode.CATEGORY_HOLD) {
            companionBp.setCabinGroupKey("G1-" + tag);
            companionBp.setFareOfferId(fareOfferId);
            companionBp.setFarePriceRevisionId(farePriceRevId);
            companionBp.setFareTemplateVersionId(fareTplVerId);
            companionBp.setFareCabinCategory("BALCONY");
            companionBp.setFareSelectionPayload("{}");
        }
        companionBp = bookingPassengerRepository.saveAndFlush(companionBp);

        BigDecimal depositAmt = new BigDecimal("3000000");
        BigDecimal finalAmt = totalFare.subtract(depositAmt);
        Installment dep = new Installment();
        dep.setBooking(booking);
        dep.setSequenceNo(1);
        dep.setInstallmentType(InstallmentType.Deposit);
        dep.setRequiredAmount(depositAmt);
        dep.setCurrency("VND");
        dep.setStatus(InstallmentStatus.Scheduled);
        dep.setDueAt(Instant.now().minus(2, ChronoUnit.DAYS));
        dep = installmentRepository.saveAndFlush(dep);

        Installment fin = new Installment();
        fin.setBooking(booking);
        fin.setSequenceNo(2);
        fin.setInstallmentType(InstallmentType.FinalFare);
        fin.setRequiredAmount(finalAmt);
        fin.setCurrency("VND");
        fin.setStatus(InstallmentStatus.Scheduled);
        fin.setDueAt(Instant.now().minus(1, ChronoUnit.DAYS));
        fin = installmentRepository.saveAndFlush(fin);

        return new Fixture(
                booker, companionUser, unrelatedUser, ship, validCabin, wrongShipCabin,
                cruise, booking, primaryBp, companionBp, contract, dep, fin);
    }

    private Payment savePayment(
            Booking booking,
            BigDecimal requested,
            BigDecimal confirmed,
            String currency,
            PaymentMethod method,
            PaymentStatus status,
            PaymentOperationType opType,
            String receiptRef,
            String processorRef,
            Instant confirmedAt) {
        Payment p = new Payment();
        p.setBooking(booking);
        p.setRequestedAmount(requested);
        p.setConfirmedAmount(confirmed);
        p.setCurrency(currency);
        p.setPaymentMethod(method);
        p.setOperationType(opType);
        p.setStatus(status);
        p.setInternalReceiptReference(receiptRef);
        p.setProcessorReference(processorRef);
        p.setRequestedAt(Instant.now().minus(2, ChronoUnit.HOURS));
        p.setConfirmedAt(confirmedAt);
        p.setIdempotencyKey("d01-pay-" + UUID.randomUUID());
        return paymentRepository.saveAndFlush(p);
    }

    private CabinAssignment assignCabin(BookingPassenger bp, Cabin cabin) {
        CabinAssignment ca = new CabinAssignment();
        ca.setBookingPassenger(bp);
        ca.setCabin(cabin);
        ca.setAssignedByUser(bp.getBooking().getBookedByUser());
        ca.setValidFrom(Instant.now().minus(1, ChronoUnit.HOURS));
        ca.setValidTo(null);
        return cabinAssignmentRepository.saveAndFlush(ca);
    }

    @Test
    void d01_T01_to_T05_authorizationOwnershipAndPhoneValidation() {
        Fixture f = createBaseFixture(Instant.now().plus(90, ChronoUnit.MINUTES), new BigDecimal("10000000"), CabinSelectionMode.CATEGORY_HOLD);

        // D01-T04: Unauthorized status access BEFORE any check-in record exists MUST throw AccessDeniedException (not 404!)
        assertThrows(
                AccessDeniedException.class,
                () -> checkinService.getStatus(f.primaryBp.getBookingPassengerId(), f.unrelatedUser.getUserId(), false),
                "D01-T04: Unrelated passenger must get AccessDeniedException even when no check-in record exists");

        // Authorized owner status read when no record exists -> 404 CHECKIN_RECORD_NOT_FOUND
        BusinessException absent = assertThrows(
                BusinessException.class,
                () -> checkinService.getStatus(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false));
        assertEquals(HttpStatus.NOT_FOUND, absent.getStatus());
        assertEquals("CHECKIN_RECORD_NOT_FOUND", absent.getCode());

        // D01-T03: Unrelated passenger start is rejected
        assertThrows(
                AccessDeniedException.class,
                () -> checkinService.startCheckin(
                        f.primaryBp.getBookingPassengerId(), "Other Contact", "+84912345678", f.unrelatedUser.getUserId(), false));

        // D01-T05: Invalid phone is rejected
        BusinessException badPhone = assertThrows(
                BusinessException.class,
                () -> checkinService.startCheckin(
                        f.primaryBp.getBookingPassengerId(), "Nguyen Van A", "123", f.booker.getUserId(), false));
        assertEquals("INVALID_PHONE_NUMBER", badPhone.getCode());

        // D01-T01: Authorized passenger starts own check-in
        CruiseCheckin own = checkinService.startCheckin(
                f.primaryBp.getBookingPassengerId(), "Nguyen Van A", "0912345678", f.booker.getUserId(), false);
        assertEquals(CruiseCheckinStatus.InProgress, own.getCheckinStatus());
        assertEquals("+84912345678", own.getEmergencyContactPhone());

        // D01-T02: Primary booker starts companion check-in
        CruiseCheckin comp = checkinService.startCheckin(
                f.companionBp.getBookingPassengerId(), "Tran Thi B", "+84987654321", f.booker.getUserId(), false);
        assertEquals(CruiseCheckinStatus.InProgress, comp.getCheckinStatus());
        assertEquals(f.companionBp.getBookingPassengerId(), comp.getBookingPassenger().getBookingPassengerId());
    }

    @Test
    void d01_T06_to_T09_and_T20_categoryHoldCabinLifecycleAndIdempotency() {
        Fixture f = createBaseFixture(Instant.now().plus(90, ChronoUnit.MINUTES), new BigDecimal("10000000"), CabinSelectionMode.CATEGORY_HOLD);
        savePayment(f.booking, new BigDecimal("10000000"), new BigDecimal("10000000"), "VND",
                PaymentMethod.Cash, PaymentStatus.Confirmed, PaymentOperationType.Collect,
                "RCPT-D01-" + UUID.randomUUID(), null, Instant.now().minus(1, ChronoUnit.HOURS));

        // D01-T06: CATEGORY_HOLD passenger without cabin can start check-in
        CruiseCheckin started = checkinService.startCheckin(
                f.primaryBp.getBookingPassengerId(), "Le Van C", "+84911223344", f.booker.getUserId(), false);
        assertEquals(CruiseCheckinStatus.InProgress, started.getCheckinStatus());

        // D01-T07: Same passenger cannot complete without a physical cabin
        BusinessException noCabin = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false));
        assertEquals("CHECKIN_CABIN_ALLOCATION_REQUIRED", noCabin.getCode());

        // D01-T08: Wrong-ship cabin assignment blocks completion
        CabinAssignment badCa = assignCabin(f.primaryBp, f.wrongShipCabin);
        BusinessException wrongShip = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false));
        assertEquals("CHECKIN_CABIN_ALLOCATION_INVALID", wrongShip.getCode());

        // Replace with valid cabin on the current cruise ship
        badCa.setValidTo(Instant.now());
        cabinAssignmentRepository.saveAndFlush(badCa);
        assignCabin(f.primaryBp, f.validCabin);

        // D01-T09: Valid allocated cabin + all prerequisites permit BoardingReady without changing CATEGORY_HOLD mode
        CruiseCheckin ready = checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false);
        assertEquals(CruiseCheckinStatus.BoardingReady, ready.getCheckinStatus());
        assertNotNull(ready.getCompletedAt());
        assertNotNull(ready.getBoardingReadyAt());
        BookingPassenger reloadedBp = bookingPassengerRepository.findById(f.primaryBp.getBookingPassengerId()).orElseThrow();
        assertEquals(CabinSelectionMode.CATEGORY_HOLD, reloadedBp.getCabinSelectionMode());

        // D01-T20: Repeated completion preserves idempotency and historical timestamps
        CruiseCheckin persistedBeforeReplay = checkinRepository
                .findByBookingPassenger_BookingPassengerId(f.primaryBp.getBookingPassengerId())
                .orElseThrow();
        Instant origCompletedAt = persistedBeforeReplay.getCompletedAt();
        Instant origBoardingReadyAt = persistedBeforeReplay.getBoardingReadyAt();
        CruiseCheckin replay = checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false);
        assertEquals(CruiseCheckinStatus.BoardingReady, replay.getCheckinStatus());
        assertEquals(origCompletedAt, replay.getCompletedAt());
        assertEquals(origBoardingReadyAt, replay.getBoardingReadyAt());

        // Repeated start on NeedsReview must NOT regress to InProgress
        CruiseCheckin compCheckin = checkinService.startCheckin(
                f.companionBp.getBookingPassengerId(), "Comp Contact", "+84912345670", f.booker.getUserId(), false);
        compCheckin.setCheckinStatus(CruiseCheckinStatus.NeedsReview);
        checkinRepository.saveAndFlush(compCheckin);
        BusinessException regress = assertThrows(
                BusinessException.class,
                () -> checkinService.startCheckin(
                        f.companionBp.getBookingPassengerId(), "Comp Contact", "+84912345670", f.booker.getUserId(), false));
        assertEquals(HttpStatus.CONFLICT, regress.getStatus());
        assertEquals(CruiseCheckinStatus.NeedsReview,
                checkinRepository.findByBookingPassenger_BookingPassengerId(f.companionBp.getBookingPassengerId())
                        .orElseThrow().getCheckinStatus());
    }

    @Test
    void d01_T10_to_T12_preDepartureFinancialEligibilityAlignedWithC03() {
        Fixture f = createBaseFixture(Instant.now().plus(90, ChronoUnit.MINUTES), new BigDecimal("10000000"), CabinSelectionMode.PHYSICAL_CABIN);
        assignCabin(f.primaryBp, f.validCabin);
        checkinService.startCheckin(f.primaryBp.getBookingPassengerId(), "Finance Guest", "+84912345678", f.booker.getUserId(), false);

        // D01-T10: Deposit-only (3M of 10M) cannot complete
        Payment depositPay = savePayment(f.booking, new BigDecimal("3000000"), new BigDecimal("3000000"), "VND",
                PaymentMethod.Cash, PaymentStatus.Confirmed, PaymentOperationType.Collect,
                "RCPT-DEP-" + UUID.randomUUID(), null, Instant.now().minus(1, ChronoUnit.HOURS));
        BusinessException depOnly = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false));
        assertEquals("PRE_DEPARTURE_PAYMENT_INCOMPLETE", depOnly.getCode());

        // D01-T11: Confirmed payment with NULL confirmedAmount MUST NOT fall back to requestedAmount
        Payment nullConfirmed = savePayment(f.booking, new BigDecimal("7000000"), null, "VND",
                PaymentMethod.Cash, PaymentStatus.Confirmed, PaymentOperationType.Collect,
                "RCPT-NULL-" + UUID.randomUUID(), null, Instant.now().minus(1, ChronoUnit.HOURS));
        BusinessException missingConf = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false));
        assertEquals("PRE_DEPARTURE_PAYMENT_INCOMPLETE", missingConf.getCode());
        paymentRepository.delete(nullConfirmed);
        paymentRepository.flush();

        // D01-T12a: Wrong-currency, unverified (no receipt/processor ref), and Pending payments do NOT count
        savePayment(f.booking, new BigDecimal("7000000"), new BigDecimal("7000000"), "USD",
                PaymentMethod.Cash, PaymentStatus.Confirmed, PaymentOperationType.Collect,
                "RCPT-USD-" + UUID.randomUUID(), null, Instant.now().minus(1, ChronoUnit.HOURS));
        savePayment(f.booking, new BigDecimal("7000000"), new BigDecimal("7000000"), "VND",
                PaymentMethod.Sepay, PaymentStatus.Confirmed, PaymentOperationType.Collect,
                null, null, Instant.now().minus(1, ChronoUnit.HOURS));
        savePayment(f.booking, new BigDecimal("7000000"), null, "VND",
                PaymentMethod.Cash, PaymentStatus.Pending, PaymentOperationType.Collect,
                null, null, null);
        BusinessException invalidSources = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false));
        assertEquals("PRE_DEPARTURE_PAYMENT_INCOMPLETE", invalidSources.getCode());

        // Add legitimate remaining 7M VND -> net paid = 10M, then add completed evidenced refund of 2M -> net paid = 8M < 10M
        savePayment(f.booking, new BigDecimal("7000000"), new BigDecimal("7000000"), "VND",
                PaymentMethod.Sepay, PaymentStatus.Confirmed, PaymentOperationType.Collect,
                null, "SEPAY-FINAL-" + UUID.randomUUID(), Instant.now().minus(30, ChronoUnit.MINUTES));

        Refund completedRefund = new Refund();
        completedRefund.setOriginalPayment(depositPay);
        completedRefund.setRefundReason("D01 partial refund test");
        completedRefund.setRequestedAmount(new BigDecimal("2000000"));
        completedRefund.setApprovedAmount(new BigDecimal("2000000"));
        completedRefund.setCurrency("VND");
        completedRefund.setStatus(RefundStatus.Completed);
        completedRefund.setRequestedAt(Instant.now().minus(20, ChronoUnit.MINUTES));
        completedRefund.setCompletedAt(Instant.now().minus(10, ChronoUnit.MINUTES));
        completedRefund.setProcessorOrReceiptReference("RF-RCPT-" + UUID.randomUUID());
        completedRefund.setIdempotencyKey("d01-rf-" + UUID.randomUUID());
        refundRepository.saveAndFlush(completedRefund);

        BusinessException afterRefund = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false));
        assertEquals("PRE_DEPARTURE_PAYMENT_INCOMPLETE", afterRefund.getCode());

        // Top up 2M verified payment -> net paid = 10M -> BoardingReady succeeds
        savePayment(f.booking, new BigDecimal("2000000"), new BigDecimal("2000000"), "VND",
                PaymentMethod.Cash, PaymentStatus.Confirmed, PaymentOperationType.Collect,
                "RCPT-TOPUP-" + UUID.randomUUID(), null, Instant.now().minus(5, ChronoUnit.MINUTES));
        CruiseCheckin ready = checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false);
        assertEquals(CruiseCheckinStatus.BoardingReady, ready.getCheckinStatus());
    }

    @Test
    void d01_T13_to_T15_contractLifecycleAndWindowBoundaries() {
        // D01-T13: Contract not Accepted blocks completion
        Fixture f = createBaseFixture(Instant.now().plus(90, ChronoUnit.MINUTES), new BigDecimal("10000000"), CabinSelectionMode.PHYSICAL_CABIN);
        f.contract.setStatus(BookingContractStatus.Draft);
        bookingContractRepository.saveAndFlush(f.contract);
        assignCabin(f.primaryBp, f.validCabin);
        savePayment(f.booking, new BigDecimal("10000000"), new BigDecimal("10000000"), "VND",
                PaymentMethod.Cash, PaymentStatus.Confirmed, PaymentOperationType.Collect,
                "RCPT-T13-" + UUID.randomUUID(), null, Instant.now().minus(1, ChronoUnit.HOURS));
        checkinService.startCheckin(f.primaryBp.getBookingPassengerId(), "Contract Guest", "+84912345678", f.booker.getUserId(), false);
        BusinessException noContract = assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false));
        assertEquals("CHECKIN_CONTRACT_REQUIRED", noContract.getCode());

        // D01-T14: Cancelled booking cannot start or complete
        f.booking.setBookingStatus(BookingStatus.Cancelled);
        bookingRepository.saveAndFlush(f.booking);
        assertEquals("CHECKIN_PASSENGER_INELIGIBLE", assertThrows(
                BusinessException.class,
                () -> checkinService.startCheckin(f.primaryBp.getBookingPassengerId(), "X", "+84912345678", f.booker.getUserId(), false)).getCode());
        assertEquals("CHECKIN_PASSENGER_INELIGIBLE", assertThrows(
                BusinessException.class,
                () -> checkinService.completeCheckin(f.primaryBp.getBookingPassengerId(), f.booker.getUserId(), false)).getCode());

        // D01-T15: Window before T-3h and after T
        Fixture early = createBaseFixture(Instant.now().plus(4, ChronoUnit.HOURS), new BigDecimal("10000000"), CabinSelectionMode.PHYSICAL_CABIN);
        assertEquals("CHECKIN_WINDOW_CLOSED", assertThrows(
                BusinessException.class,
                () -> checkinService.startCheckin(early.primaryBp.getBookingPassengerId(), "Early", "+84912345678", early.booker.getUserId(), false)).getCode());

        Fixture departed = createBaseFixture(Instant.now().minus(5, ChronoUnit.MINUTES), new BigDecimal("10000000"), CabinSelectionMode.PHYSICAL_CABIN);
        assertEquals("CHECKIN_WINDOW_CLOSED", assertThrows(
                BusinessException.class,
                () -> checkinService.startCheckin(departed.primaryBp.getBookingPassengerId(), "Late", "+84912345678", departed.booker.getUserId(), false)).getCode());
    }

    private User saveUser(String username) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(username + "@casms.test");
        u.setPasswordHash("x");
        u.setRoles(EnumSet.of(Role.PASSENGER));
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.saveAndFlush(u);
    }

    private Passenger savePassenger(User user, String fullName, String docNo) {
        Passenger p = new Passenger();
        p.setUser(user);
        p.setFullName(fullName);
        p.setDateOfBirth(LocalDate.of(1992, 5, 10));
        p.setNationality("VN");
        p.setDocumentType(PassengerDocumentType.NationalID);
        p.setDocumentNumberProtected(docNo);
        return passengerRepository.saveAndFlush(p);
    }

    private Ship saveShip(String code) {
        Ship s = new Ship();
        s.setShipCode(code);
        s.setShipName("Ship " + code);
        s.setTotalCapacity(40);
        s.setTotalDecks(5);
        s.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        s.setOperationalProfile(new ShipOperationalProfile(
                null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                "MF3D01-" + UUID.randomUUID(), "Registry",
                LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                null, null, null));
        return shipRepository.saveAndFlush(s);
    }

    private Deck saveDeck(Ship ship, int num, String name) {
        Deck d = new Deck();
        d.setShip(ship);
        d.setDeckNumber(num);
        d.setDeckName(name);
        d.setServiceLevel(false);
        return deckRepository.saveAndFlush(d);
    }

    private Cabin saveCabin(Ship ship, Deck deck, String number, CabinStatus status) {
        Cabin c = new Cabin();
        c.setShip(ship);
        c.setDeck(deck);
        c.setCabinNumber(number);
        c.setCabinType(CabinType.BALCONY);
        c.setCapacity(2);
        c.setStatus(status);
        return cabinRepository.saveAndFlush(c);
    }
}
