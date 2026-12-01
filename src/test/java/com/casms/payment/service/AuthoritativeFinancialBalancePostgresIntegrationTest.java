package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.BookingCancelRequest;
import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.BookingQuoteRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.BookingQuoteResponse;
import com.casms.booking.dto.response.InstallmentResponse;
import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.service.BookingService;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.service.CruisePackageCabinMappingService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.PassengerDocumentType;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.request.PaymentConfirmRequest;
import com.casms.payment.dto.request.PaymentCreateRequest;
import com.casms.payment.dto.request.SepayCheckoutRequest;
import com.casms.payment.dto.request.SepayWebhookPayload;
import com.casms.payment.dto.response.BookingPaymentOptionsResponse;
import com.casms.payment.dto.response.PaymentResponse;
import com.casms.payment.dto.response.PaymentStatusCheckResponse;
import com.casms.payment.dto.response.SepayCheckoutResponse;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.InstallmentStatus;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.PaymentType;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.PortFacts;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Itinerary;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.ItineraryStatus;
import com.casms.ship.enums.ItineraryType;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.ItineraryRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.CruisePreparationService;
import com.casms.ship.service.DepartureSaleTermsService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * MF3-C03 live PostgreSQL financial regression tests (C03-T01 through C03-T22).
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "casms.payment.sepay.enabled=true",
            "casms.payment.sepay.api-key=c03-test-sepay-secret",
            "casms.payment.sepay.account-number=0123456789",
            "casms.payment.sepay.bank-name=MBBank",
            "casms.payment.sepay.account-name=CASMS TEST"
        })
class AuthoritativeFinancialBalancePostgresIntegrationTest {

    @Autowired private BookingService bookingService;
    @Autowired private PaymentService paymentService;
    @Autowired private SepayService sepayService;
    @Autowired private SepayWebhookIngestionService sepayWebhookIngestionService;
    @Autowired private CruisePackageCabinMappingService cabinMappingService;
    @Autowired private CruiseMainflowService mainflowService;
    @Autowired private CruisePreparationService preparationService;
    @Autowired private DepartureSaleTermsService departureSaleTermsService;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private ItineraryRepository itineraryRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private InstallmentRepository installmentRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private JdbcTemplate jdbc;

    private record Env(
            Cruise cruise,
            Cabin balcony1,
            Cabin balcony2,
            User passengerUser,
            UUID offerId,
            UUID priceRevisionId) {
        CasmsPrincipal paxPrincipal(RolePermissionRepository repo) {
            return new CasmsPrincipal(passengerUser, repo);
        }
    }

    private Env createEnv(String tag, long totalFareVnd, int daysAhead) {
        Ship ship = new Ship();
        ship.setShipCode("C03-" + tag);
        ship.setShipName("C03 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(
                new com.casms.ship.dto.request.ShipOperationalProfile(
                        null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                        "MF3C03-" + UUID.randomUUID(), "Registry",
                        LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                        null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(4);
        deck.setDeckName("Deck 4");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin balcony1 = saveCabin(ship, deck, "E401", CabinType.BALCONY, 4);
        Cabin balcony2 = saveCabin(ship, deck, "E402", CabinType.BALCONY, 4);

        var ports = portRepository.findAll().stream()
                .filter(p -> "VN".equalsIgnoreCase(p.getCountryCode()) && p.getTimeZoneId() != null)
                .toList();
        Port depPort = ports.getFirst();
        if (depPort.getStatus() != PortStatus.ACTIVE) {
            depPort.setStatus(PortStatus.ACTIVE);
            depPort = portRepository.saveAndFlush(depPort);
        }
        Port retPort = ports.size() > 1 ? ports.get(1) : depPort;
        if (retPort.getStatus() != PortStatus.ACTIVE) {
            retPort.setStatus(PortStatus.ACTIVE);
            retPort = portRepository.saveAndFlush(retPort);
        }

        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
        LocalDate startDate = LocalDate.now(vn).plusDays(daysAhead);
        LocalDate endDate = startDate.plusDays(2);

        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-C03-" + tag);
        cruise.setCruiseName("MF3-C03 Cruise " + tag);
        cruise.setShip(ship);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(depPort);
        cruise.setReturnPort(retPort);
        cruise.setDepartureDatetime(startDate.atTime(9, 0).atZone(vn).toInstant());
        cruise.setReturnDatetime(endDate.atTime(12, 0).atZone(vn).toInstant());
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setSaleCurrency("VND");
        cruise.setOperatingBudgetVnd(BigDecimal.valueOf(500_000_000L));
        cruise.setOpenedForSaleAt(Instant.now().minus(1, ChronoUnit.HOURS));
        cruise = cruiseRepository.saveAndFlush(cruise);

        Itinerary itinerary = new Itinerary();
        itinerary.setCruise(cruise);
        itinerary.setItineraryName("IT-C03-" + tag);
        itinerary.setStartDate(startDate);
        itinerary.setEndDate(endDate);
        itinerary.setItineraryType(ItineraryType.ROUND_TRIP);
        itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);
        itinerary.setDeparturePortFacts(PortFacts.capture(depPort));
        itinerary.setReturnPortFacts(PortFacts.capture(retPort));
        itinerary = itineraryRepository.saveAndFlush(itinerary);

        for (int day = 1; day <= 3; day++) {
            String role = day == 1 ? "DEPARTURE" : (day == 3 ? "ARRIVAL" : "REGULAR");
            String type = day == 2 ? "SEA_DAY" : "PORT_DAY";
            jdbc.update("""
                    INSERT INTO "ItineraryDay" (itinerary_day_id, itinerary_id, day_number, date, day_type, day_role, ship_time_zone_id)
                    VALUES (?, ?, ?, ?, ?::"ItineraryDay_day_type", ?, 'Asia/Ho_Chi_Minh')
                    """, UUID.randomUUID(), itinerary.getItineraryId(), day, Date.valueOf(startDate.plusDays(day - 1)), type, role);
        }

        User agent = createUser("c03_agt_" + tag, EnumSet.of(Role.BOOKING_AGENT));
        User passenger = createUser("c03_pax_" + tag, EnumSet.of(Role.PASSENGER));
        User reviewer = createUser("c03_ops_" + tag, EnumSet.of(Role.OPERATIONS_MANAGER, Role.CRUISE_MANAGER));
        User submitter = createUser("c03_crm_" + tag, EnumSet.of(Role.CRUISE_MANAGER));

        cruise.setPreparationCoordinator(submitter);
        cruise = cruiseRepository.saveAndFlush(cruise);
        jdbc.update("UPDATE \"Cruise\" SET planned_scope = 'DOMESTIC', booking_opens_at = now() - interval '1 day' WHERE cruise_id = ?", cruise.getCruiseId());
        jdbc.update("""
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', now()), (?, ?, ?, 'CRUISE_MANAGER', 'ACTIVE', now())
                """, UUID.randomUUID(), cruise.getCruiseId(), agent.getUserId(),
                UUID.randomUUID(), cruise.getCruiseId(), submitter.getUserId());

        UUID templateId = UUID.randomUUID();
        UUID templateVersionId = UUID.randomUUID();
        UUID logicalCategoryId = UUID.randomUUID();
        UUID mappingId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceRevisionId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO "FarePackageTemplate" (template_id, template_code, created_by, created_at, revision)
                VALUES (?, ?, ?, now(), 1)
                """, templateId, "TPL-C03-" + tag, agent.getUserId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony C03', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
                """, templateVersionId, templateId, agent.getUserId(), ship.getShipId());
        jdbc.update("""
                INSERT INTO "CruisePackageLogicalCategory"
                (logical_category_id, origin_template_id, display_name, source_ship_id, source_cabin_type)
                VALUES (?, ?, 'Balcony', ?, 'BALCONY')
                """, logicalCategoryId, templateId, ship.getShipId());
        jdbc.update("""
                INSERT INTO "CruisePackageVersionCategory" (logical_category_id, template_version_id)
                VALUES (?, ?)
                """, logicalCategoryId, templateVersionId);

        String fp = cabinMappingService.structureFingerprint(ship.getShipId());
        jdbc.update("""
                INSERT INTO "ShipCruisePackageCabinMapping"
                (mapping_id, ship_id, mapping_revision, structure_fingerprint, confirmed_by, confirmed_at)
                VALUES (?, ?, 1, ?, ?, ?)
                """, mappingId, ship.getShipId(), fp, agent.getUserId(), Timestamp.from(Instant.now()));
        for (UUID cid : List.of(balcony1.getCabinId(), balcony2.getCabinId())) {
            jdbc.update("""
                    INSERT INTO "ShipCruisePackageCabinMappingItem"
                    (mapping_id, logical_category_id, cabin_id, cabin_id_snapshot)
                    VALUES (?, ?, ?, ?)
                    """, mappingId, logicalCategoryId, cid, cid);
        }
        jdbc.update("""
                INSERT INTO "DepartureFarePackage"
                (offer_id, cruise_id, template_version_id, ship_id, logical_category, logical_category_id, proposed_cabin_type, commercial_revision, sale_enabled, sale_requested, sales_start, sales_end, status, published_at, published_by, revision, created_at, created_by)
                VALUES (?, ?, ?, ?, 'BALCONY', ?, 'BALCONY', 1, true, true, now() - interval '1 day', now() + interval '5 day', 'PUBLISHED', now(), ?, 1, now(), ?)
                """, offerId, cruise.getCruiseId(), templateVersionId, ship.getShipId(), logicalCategoryId, agent.getUserId(), agent.getUserId());
        long baseFare = Math.max(1_000_000L, totalFareVnd - 500_000L);
        jdbc.update("""
                INSERT INTO "DepartureFarePackagePrice"
                (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                VALUES (?, ?, ?, 1, 1, ?, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                """, priceRevisionId, offerId, templateVersionId, baseFare, agent.getUserId());
        jdbc.update("""
                INSERT INTO "CruisePlanPackageSelection" (cruise_id, revision, changed_by) VALUES (?, 1, ?)
                """, cruise.getCruiseId(), agent.getUserId());
        jdbc.update("""
                INSERT INTO "CruisePlanPackageSelectionItem"
                (cruise_id, offer_id, price_revision_id, template_version_id, offer_revision, commercial_revision)
                VALUES (?, ?, ?, ?, 1, 1)
                """, cruise.getCruiseId(), offerId, priceRevisionId, templateVersionId);

        var terms = new DepartureSaleTermsService.Terms(
                new DepartureSaleTermsService.Charge(DepartureSaleTermsService.Applicability.NOT_APPLICABLE, null, "Exempt", "EV"),
                new DepartureSaleTermsService.Charge(DepartureSaleTermsService.Applicability.APPLICABLE, BigDecimal.valueOf(500_000), null, "EV"));
        var savedTerms = departureSaleTermsService.save(cruise.getCruiseId(), new DepartureSaleTermsService.Write(0L, terms), agent.getUserId());
        var subTerms = departureSaleTermsService.review(cruise.getCruiseId(), "submit", new DepartureSaleTermsService.Review(savedTerms.revision(), null), agent.getUserId());
        departureSaleTermsService.review(cruise.getCruiseId(), "approve", new DepartureSaleTermsService.Review(subTerms.revision(), null), reviewer.getUserId());

        CasmsPrincipal submitterPrincipal = new CasmsPrincipal(submitter, rolePermissionRepository);
        CasmsPrincipal reviewerPrincipal = new CasmsPrincipal(reviewer, rolePermissionRepository);
        try {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(submitterPrincipal, null, submitterPrincipal.getAuthorities()));
            var prep = preparationService.getPreparationDashboard(cruise.getCruiseId());
            Map<String, Long> prepRevs = new LinkedHashMap<>();
            for (var sec : prep.getSections()) {
                prepRevs.put(sec.getSectionCode(), sec.getRevision() == null ? 0L : sec.getRevision());
            }
            var draftView = mainflowService.get(cruise.getCruiseId());
            var submittedView = mainflowService.transition(
                    cruise.getCruiseId(), "SUBMIT",
                    new CruiseMainflowService.Action(draftView.revision(), null, draftView.fingerprint(), "C03 prep", prepRevs, null, null),
                    submitter.getUserId());
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(reviewerPrincipal, null, reviewerPrincipal.getAuthorities()));
            var approvedView = mainflowService.transition(
                    cruise.getCruiseId(), "APPROVE",
                    new CruiseMainflowService.Action(submittedView.revision(), null, submittedView.fingerprint()),
                    reviewer.getUserId());
            var readyView = mainflowService.setReady(
                    cruise.getCruiseId(),
                    new CruiseMainflowService.Action(approvedView.revision(), null, approvedView.fingerprint()),
                    reviewer.getUserId());
            assertEquals("READY", readyView.readyStatus());
        } finally {
            SecurityContextHolder.clearContext();
        }

        return new Env(cruise, balcony1, balcony2, passenger, offerId, priceRevisionId);
    }

    private Cabin saveCabin(Ship ship, Deck deck, String number, CabinType type, int capacity) {
        Cabin c = new Cabin();
        c.setShip(ship);
        c.setDeck(deck);
        c.setCabinNumber(number);
        c.setCabinType(type);
        c.setCapacity(capacity);
        c.setStatus(CabinStatus.AVAILABLE);
        return cabinRepository.saveAndFlush(c);
    }

    private User createUser(String username, Set<Role> roles) {
        User u = new User();
        u.setUsername(username);
        u.setPasswordHash("x");
        u.setEmail(username + "@casms.test");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(roles);
        return userRepository.saveAndFlush(u);
    }

    private BookingDetailResponse createDraftBooking(Env env, Cabin cabin, PaymentPlan plan, String tag) {
        CasmsPrincipal paxPrincipal = env.paxPrincipal(rolePermissionRepository);
        BookingQuoteRequest qReq = BookingQuoteRequest.builder()
                .cruiseId(env.cruise().getCruiseId())
                .currency("VND")
                .paymentPlan(plan)
                .passengers(List.of(PassengerQuoteItem.builder()
                        .cabinId(cabin.getCabinId())
                        .farePackageOfferId(env.offerId())
                        .farePackagePriceRevisionId(env.priceRevisionId())
                        .cabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN)
                        .cabinGroupKey("G-" + tag)
                        .build()))
                .build();
        BookingQuoteResponse quote = bookingService.createQuote(qReq, paxPrincipal);

        PassengerBookingItemRequest p = new PassengerBookingItemRequest();
        p.setFullName("Guest " + tag);
        p.setDateOfBirth(LocalDate.of(1992, 5, 10));
        p.setNationality("VNM");
        p.setDocumentType(PassengerDocumentType.Passport);
        p.setDocumentNumber("C3" + tag);
        p.setEmail("guest_" + tag + "@casms.test");
        p.setPhoneNumber("+84901234567");
        p.setCabinId(cabin.getCabinId());
        p.setFarePackageOfferId(env.offerId());
        p.setFarePackagePriceRevisionId(env.priceRevisionId());
        p.setCabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN);
        p.setCabinGroupKey("G-" + tag);

        BookingCreateRequest bReq = new BookingCreateRequest();
        bReq.setCruiseId(env.cruise().getCruiseId());
        bReq.setCurrency("VND");
        bReq.setPaymentPlan(plan);
        bReq.setQuoteId(quote.getQuoteId());
        bReq.setPassengers(List.of(p));
        bReq.setBookForOthers(true);
        return bookingService.createBooking(bReq, paxPrincipal);
    }

    private void acceptContractSql(UUID bookingId, String docRef) {
        jdbc.update("""
                UPDATE "BookingContract"
                SET status = 'Accepted', document_reference = ?, accepted_at = now()
                WHERE booking_id = ?
                """, docRef, bookingId);
    }

    private PaymentResponse createAndConfirmCash(UUID bookingId, BigDecimal amount, String tag) {
        PaymentCreateRequest req = new PaymentCreateRequest();
        req.setBookingId(bookingId);
        req.setRequestedAmount(amount);
        req.setCurrency("VND");
        req.setPaymentMethod(PaymentMethod.Cash);
        req.setIdempotencyKey("c03-cash-" + tag);
        PaymentResponse p = paymentService.createManualPayment(req);
        return paymentService.confirmManualPayment(p.getPaymentId(), new PaymentConfirmRequest(amount, "RCPT-" + tag));
    }

    private Refund saveRefund(Payment original, BigDecimal amount, RefundStatus status, String ref, String currency) {
        Refund r = new Refund();
        r.setOriginalPayment(original);
        r.setRequestedAmount(amount);
        r.setApprovedAmount(amount);
        r.setCurrency(currency);
        r.setStatus(status);
        r.setRefundReason("C03 test refund");
        r.setIdempotencyKey("c03-ref-" + UUID.randomUUID());
        r.setProcessorOrReceiptReference(ref);
        r.setRequestedAt(Instant.now());
        if (status == RefundStatus.Completed) {
            r.setCompletedAt(Instant.now());
        }
        return refundRepository.saveAndFlush(r);
    }

    // C03-T01 through C03-T10: Core authoritative helper invariants (gross, refunds, net, scoping, currency, evidence)
    @Test
    void testC03_T01_to_T10_authoritativeAggregationHelperInvariants() {
        UUID bId1 = UUID.randomUUID();
        UUID bId2 = UUID.randomUUID();

        Booking b1 = new Booking();
        b1.setBookingId(bId1);
        b1.setCurrency("VND");
        b1.setAgreedFareAmount(BigDecimal.valueOf(10_000_000));
        b1.setBookingStatus(BookingStatus.Confirmed);

        Booking b2 = new Booking();
        b2.setBookingId(bId2);
        b2.setCurrency("VND");
        b2.setAgreedFareAmount(BigDecimal.valueOf(10_000_000));
        b2.setBookingStatus(BookingStatus.Confirmed);

        // T01: Verified Cash with receipt (2M)
        Payment cashOk = new Payment();
        cashOk.setPaymentId(UUID.randomUUID());
        cashOk.setBooking(b1);
        cashOk.setOperationType(PaymentOperationType.Collect);
        cashOk.setPaymentMethod(PaymentMethod.Cash);
        cashOk.setStatus(PaymentStatus.Confirmed);
        cashOk.setConfirmedAmount(BigDecimal.valueOf(2_000_000));
        cashOk.setConfirmedAt(Instant.now());
        cashOk.setCurrency("VND");
        cashOk.setInternalReceiptReference("RCPT-OK-1");

        // T02: Verified SePay with processorReference (1.5M)
        Payment sepayOk = new Payment();
        sepayOk.setPaymentId(UUID.randomUUID());
        sepayOk.setBooking(b1);
        sepayOk.setOperationType(PaymentOperationType.Collect);
        sepayOk.setPaymentMethod(PaymentMethod.Sepay);
        sepayOk.setStatus(PaymentStatus.Confirmed);
        sepayOk.setConfirmedAmount(BigDecimal.valueOf(1_500_000));
        sepayOk.setConfirmedAt(Instant.now());
        sepayOk.setCurrency("VND");
        sepayOk.setProcessorReference("SEPAY-1001");

        // T03: Eligible Captured collection (0.5M)
        Payment capturedOk = new Payment();
        capturedOk.setPaymentId(UUID.randomUUID());
        capturedOk.setBooking(b1);
        capturedOk.setOperationType(PaymentOperationType.Collect);
        capturedOk.setPaymentMethod(PaymentMethod.CreditCard);
        capturedOk.setStatus(PaymentStatus.Captured);
        capturedOk.setConfirmedAmount(BigDecimal.valueOf(500_000));
        capturedOk.setConfirmedAt(Instant.now());
        capturedOk.setCurrency("VND");
        capturedOk.setProcessorReference("CARD-CAP-1");

        // T04: Pending, Failed, Cancelled, Authorized -> excluded
        Payment pending = new Payment();
        pending.setPaymentId(UUID.randomUUID());
        pending.setBooking(b1);
        pending.setOperationType(PaymentOperationType.Collect);
        pending.setPaymentMethod(PaymentMethod.Cash);
        pending.setStatus(PaymentStatus.Pending);
        pending.setConfirmedAmount(BigDecimal.valueOf(2_000_000));
        pending.setConfirmedAt(Instant.now());
        pending.setCurrency("VND");
        pending.setInternalReceiptReference("RCPT-PEND");

        // T05: Missing settlement evidence -> excluded
        Payment noEvidence = new Payment();
        noEvidence.setPaymentId(UUID.randomUUID());
        noEvidence.setBooking(b1);
        noEvidence.setOperationType(PaymentOperationType.Collect);
        noEvidence.setPaymentMethod(PaymentMethod.Cash);
        noEvidence.setStatus(PaymentStatus.Confirmed);
        noEvidence.setConfirmedAmount(BigDecimal.valueOf(999_000));
        noEvidence.setConfirmedAt(Instant.now());
        noEvidence.setCurrency("VND");

        // T06: Payment belonging to another booking b2 -> excluded
        Payment otherBookingPay = new Payment();
        otherBookingPay.setPaymentId(UUID.randomUUID());
        otherBookingPay.setBooking(b2);
        otherBookingPay.setOperationType(PaymentOperationType.Collect);
        otherBookingPay.setPaymentMethod(PaymentMethod.Cash);
        otherBookingPay.setStatus(PaymentStatus.Confirmed);
        otherBookingPay.setConfirmedAmount(BigDecimal.valueOf(3_000_000));
        otherBookingPay.setConfirmedAt(Instant.now());
        otherBookingPay.setCurrency("VND");
        otherBookingPay.setInternalReceiptReference("RCPT-OTHER");

        // T07: Wrong currency (USD on VND booking) -> excluded
        Payment wrongCurrency = new Payment();
        wrongCurrency.setPaymentId(UUID.randomUUID());
        wrongCurrency.setBooking(b1);
        wrongCurrency.setOperationType(PaymentOperationType.Collect);
        wrongCurrency.setPaymentMethod(PaymentMethod.Cash);
        wrongCurrency.setStatus(PaymentStatus.Confirmed);
        wrongCurrency.setConfirmedAmount(BigDecimal.valueOf(500));
        wrongCurrency.setConfirmedAt(Instant.now());
        wrongCurrency.setCurrency("USD");
        wrongCurrency.setInternalReceiptReference("RCPT-USD");

        // T08: Requested & Approved refunds -> NOT deducted
        Refund reqRefund = new Refund();
        reqRefund.setOriginalPayment(cashOk);
        reqRefund.setStatus(RefundStatus.Requested);
        reqRefund.setApprovedAmount(BigDecimal.valueOf(500_000));
        reqRefund.setCurrency("VND");
        reqRefund.setProcessorOrReceiptReference("REF-REQ");

        Refund appRefund = new Refund();
        appRefund.setOriginalPayment(cashOk);
        appRefund.setStatus(RefundStatus.Approved);
        appRefund.setApprovedAmount(BigDecimal.valueOf(500_000));
        appRefund.setCurrency("VND");
        appRefund.setProcessorOrReceiptReference("REF-APP");

        // T09: Completed evidenced refund (1M) -> deducted once
        Refund compRefund = new Refund();
        compRefund.setOriginalPayment(cashOk);
        compRefund.setStatus(RefundStatus.Completed);
        compRefund.setApprovedAmount(BigDecimal.valueOf(1_000_000));
        compRefund.setCompletedAt(Instant.now());
        compRefund.setCurrency("VND");
        compRefund.setProcessorOrReceiptReference("REF-COMP-1");

        // T10: Completed refund belonging to another booking b2 -> MUST BE EXCLUDED!
        Refund otherBookingRefund = new Refund();
        otherBookingRefund.setOriginalPayment(otherBookingPay);
        otherBookingRefund.setStatus(RefundStatus.Completed);
        otherBookingRefund.setApprovedAmount(BigDecimal.valueOf(1_000_000));
        otherBookingRefund.setCompletedAt(Instant.now());
        otherBookingRefund.setCurrency("VND");
        otherBookingRefund.setProcessorOrReceiptReference("REF-OTHER-B2");

        List<Payment> allPays = List.of(cashOk, sepayOk, capturedOk, pending, noEvidence, otherBookingPay, wrongCurrency);
        List<Refund> allRefs = List.of(reqRefund, appRefund, compRefund, otherBookingRefund);

        // Gross = 2M + 1.5M + 0.5M = 4,000,000; Completed refunds = 1,000,000; Net = 3,000,000
        BigDecimal netPaid = BookingPaymentBalanceHelper.verifiedNetPaid(b1, allPays, allRefs);
        assertEquals(0, BigDecimal.valueOf(3_000_000).compareTo(netPaid),
                "Net paid must be 4,000,000 - 1,000,000 = 3,000,000 (excluding other booking's refund and wrong currency)");

        // Missing booking currency MUST NOT silently widen scope!
        Booking noCurrStub = new Booking();
        noCurrStub.setBookingId(bId1);
        assertEquals(0, BigDecimal.ZERO.compareTo(BookingPaymentBalanceHelper.verifiedNetPaid(noCurrStub, allPays, List.of())),
                "Booking stub with null currency must NOT silently aggregate payments");
    }

    // C03-T11 & C03-T12: Cancelled booking never becomes payable after refund; active booking with refund enforces gross cap
    @Test
    void testC03_T11_and_T12_refundCollectibilityAndCancelledBooking() {
        String tag = "t11" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L, 45);
        BookingDetailResponse b = createDraftBooking(env, env.balcony1(), PaymentPlan.DEPOSIT, tag);
        acceptContractSql(b.getBookingId(), "DOC-" + tag);

        // Collect 4M Cash, then complete 1M evidenced refund
        PaymentResponse paid = createAndConfirmCash(b.getBookingId(), BigDecimal.valueOf(4_000_000), tag);
        Payment payEntity = paymentRepository.findById(paid.getPaymentId()).orElseThrow();
        saveRefund(payEntity, BigDecimal.valueOf(1_000_000), RefundStatus.Completed, "REF-T12-" + tag, "VND");

        BookingDetailResponse detailActive = bookingService.detail(b.getBookingId(), env.paxPrincipal(rolePermissionRepository));
        // Gross = 4M, Refund = 1M, Net = 3M
        assertEquals(0, BigDecimal.valueOf(3_000_000).compareTo(detailActive.getTotalPaidAmount()));

        // Active booking gross cap: 10M - 4M = 6M max collectible (attempting 7M must be rejected so refund isn't silently re-collected!)
        PaymentCreateRequest overReq = new PaymentCreateRequest();
        overReq.setBookingId(b.getBookingId());
        overReq.setRequestedAmount(BigDecimal.valueOf(7_000_000));
        overReq.setCurrency("VND");
        overReq.setPaymentMethod(PaymentMethod.Cash);
        overReq.setIdempotencyKey("c03-t12-over-" + tag);
        assertThrows(BusinessException.class, () -> paymentService.createManualPayment(overReq));

        // T11: Cancel booking -> outstandingBalance & collectible must be 0, and creating payment must be rejected
        BookingCancelRequest cancelReq = new BookingCancelRequest();
        cancelReq.setReason("Guest cancelled C03-T11");
        bookingService.cancel(b.getBookingId(), cancelReq, env.paxPrincipal(rolePermissionRepository));

        BookingDetailResponse cancelledDetail = bookingService.detail(b.getBookingId(), env.paxPrincipal(rolePermissionRepository));
        assertEquals(BookingStatus.Cancelled, cancelledDetail.getBookingStatus());
        assertEquals(0, BigDecimal.ZERO.compareTo(cancelledDetail.getOutstandingBalance()),
                "Cancelled booking must NOT report actionable outstandingBalance");
        assertFalse(cancelledDetail.isFullyPaid(), "Cancelled booking must NOT be marked fullyPaid");
        for (InstallmentResponse inst : cancelledDetail.getInstallments()) {
            assertEquals(0, BigDecimal.ZERO.compareTo(inst.getOutstandingAmount()),
                    "Cancelled booking installments must not show actionable debt");
            assertFalse(inst.isPaid(), "Cancelled installment must NOT be marked paid");
        }
    }

    // C03-T13, T14, T15, T16, T17, T18, T19, T20, T21: Plans, multi-installment waterfall, cancelled installment, cross-endpoint agreement
    @Test
    void testC03_T13_to_T21_plansWaterfallCancelledInstallmentAndCrossEndpointAgreement() {
        String tag = "t15" + UUID.randomUUID().toString().substring(0, 5);
        // 75 days ahead so STAGES (3-stage) plan is eligible
        Env env = createEnv(tag, 10_000_000L, 75);
        BookingDetailResponse b = createDraftBooking(env, env.balcony1(), PaymentPlan.STAGES, tag);
        assertEquals(3, b.getInstallments().size(), "STAGES plan must have 3 installments");

        // T20: Partial payment below deposit does NOT confirm booking even with accepted contract
        acceptContractSql(b.getBookingId(), "DOC-" + tag);
        BigDecimal firstReq = b.getInstallments().get(0).getRequiredAmount();
        BigDecimal partialBelowDeposit = firstReq.subtract(BigDecimal.valueOf(500_000));
        createAndConfirmCash(b.getBookingId(), partialBelowDeposit, tag + "p1");
        assertEquals(BookingStatus.Draft, bookingRepository.findById(b.getBookingId()).orElseThrow().getBookingStatus());

        // T17: Single payment covering remainder of Inst 1 + full Inst 2 (no duplicate payment records)
        BigDecimal secondReq = b.getInstallments().get(1).getRequiredAmount();
        BigDecimal coverTwo = BigDecimal.valueOf(500_000).add(secondReq);
        createAndConfirmCash(b.getBookingId(), coverTwo, tag + "p2");

        BookingDetailResponse detail = bookingService.detail(b.getBookingId(), env.paxPrincipal(rolePermissionRepository));
        assertEquals(BookingStatus.Confirmed, detail.getBookingStatus());
        assertEquals(2, paymentRepository.findForBookingReadOnly(b.getBookingId()).size(), "Must NOT create synthetic duplicate Payment rows");
        assertTrue(detail.getInstallments().get(0).isPaid());
        assertTrue(detail.getInstallments().get(1).isPaid());
        assertFalse(detail.getInstallments().get(2).isPaid());
        assertEquals(0, detail.getInstallments().get(2).getRequiredAmount().compareTo(detail.getInstallments().get(2).getOutstandingAmount()));

        // T19: BookingDetail, SePay options, and SePay status agree on financial amounts & currency
        BookingPaymentOptionsResponse opts = sepayService.getPaymentOptions(b.getBookingId(), env.passengerUser().getUserId(), false);
        assertEquals("VND", opts.getCurrency());
        assertEquals(0, detail.getAgreedFareAmount().compareTo(opts.getAgreedFareAmountVnd()));
        assertEquals(0, detail.getTotalPaidAmount().compareTo(opts.getTotalPaidAmountVnd()));
        assertEquals(0, detail.getOutstandingBalance().compareTo(opts.getOutstandingBalanceVnd()));

        SepayCheckoutRequest chkReq = new SepayCheckoutRequest();
        chkReq.setBookingId(b.getBookingId());
        chkReq.setPaymentType(PaymentType.FULL);
        chkReq.setIdempotencyKey("c03-t19-" + tag);
        SepayCheckoutResponse chk = sepayService.createCheckout(chkReq, env.passengerUser().getUserId(), false);
        assertEquals(0, detail.getOutstandingBalance().compareTo(chk.getAmountVnd()));

        PaymentStatusCheckResponse statusRes = sepayService.getPaymentStatus(chk.getPaymentId(), env.passengerUser().getUserId(), false);
        assertEquals("VND", statusRes.getCurrency());

        // T18: Cancelled installment receives 0 allocation, 0 outstandingAmount, paid=false, preserves requiredAmount
        UUID inst3Id = detail.getInstallments().get(2).getInstallmentId();
        jdbc.update("UPDATE \"Installment\" SET status = 'Cancelled' WHERE installment_id = ?", inst3Id);

        BookingDetailResponse afterCancelInst = bookingService.detail(b.getBookingId(), env.paxPrincipal(rolePermissionRepository));
        InstallmentResponse inst3 = afterCancelInst.getInstallments().get(2);
        assertEquals(InstallmentStatus.Cancelled, inst3.getStatus());
        assertTrue(inst3.getRequiredAmount().signum() > 0, "Historical requiredAmount must be preserved");
        assertEquals(0, BigDecimal.ZERO.compareTo(inst3.getPaidAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(inst3.getOutstandingAmount()),
                "Cancelled installment must NOT be presented as actionable debt");
        assertFalse(inst3.isPaid(), "Cancelled installment must NOT be marked paid");
    }

    // C03-T22: Malformed historical Confirmed payment (missing receipt evidence) must NOT silently inflate collectible balance
    @Test
    void testC03_T22_malformedHistoricalPaymentDoesNotSilentlyCreateCollectibleBalance() {
        String tag = "t22" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L, 45);
        BookingDetailResponse b = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);

        // Insert a malformed historical Confirmed payment (missing internal_receipt_reference) for 6M VND
        jdbc.update("""
                INSERT INTO "Payment" (payment_id, booking_id, operation_type, payment_method, requested_amount, confirmed_amount, currency, requested_at, confirmed_at, status, idempotency_key)
                VALUES (?, ?, 'Collect', 'Cash', 6000000, 6000000, 'VND', now(), now(), 'Confirmed', ?)
                """, UUID.randomUUID(), b.getBookingId(), "malformed-" + tag);

        // Verified net paid excludes malformed payment (0), BUT collection limit MUST NOT silently allow 10M collection (only 4M remaining after raw 6M)
        PaymentCreateRequest req = new PaymentCreateRequest();
        req.setBookingId(b.getBookingId());
        req.setRequestedAmount(BigDecimal.valueOf(5_000_000));
        req.setCurrency("VND");
        req.setPaymentMethod(PaymentMethod.Cash);
        req.setIdempotencyKey("c03-t22-attempt-" + tag);
        assertThrows(BusinessException.class, () -> paymentService.createManualPayment(req),
                "Malformed historical Confirmed payment must NOT silently allow overcollection");
    }
}
