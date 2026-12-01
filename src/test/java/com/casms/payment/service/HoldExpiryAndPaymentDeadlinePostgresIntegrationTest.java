package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.BookingQuoteRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.BookingQuoteResponse;
import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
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
import com.casms.payment.dto.request.SepayWebhookPayload;
import com.casms.payment.dto.response.PaymentResponse;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.SepayTransaction;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.SepayTransactionStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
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
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

/**
 * MF3-B01 live PostgreSQL integration tests (B01-01 through B01-11) for Hold Expiry & Payment Deadline Consistency.
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
class HoldExpiryAndPaymentDeadlinePostgresIntegrationTest {

    @Autowired private BookingService bookingService;
    @Autowired private PaymentService paymentService;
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
    @Autowired private com.casms.payment.repository.SepayTransactionRepository sepayTransactionRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private JdbcTemplate jdbc;

    private record Env(
            Cruise cruise,
            Cabin balcony1,
            Cabin balcony2,
            User agent,
            CasmsPrincipal agentPrincipal,
            UUID offerId,
            UUID priceRevisionId) {}

    private Env createUnifiedEnv(String tag) {
        Ship ship = new Ship();
        ship.setShipCode("B01-" + tag);
        ship.setShipName("B01 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new com.casms.ship.dto.request.ShipOperationalProfile(
                null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                "MF3B01-" + UUID.randomUUID(), "Registry",
                LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(4);
        deck.setDeckName("Deck 4");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin balcony1 = saveCabin(ship, deck, "B401", CabinType.BALCONY, 4);
        Cabin balcony2 = saveCabin(ship, deck, "B402", CabinType.BALCONY, 4);

        var ports = portRepository.findAll().stream()
                .filter(p -> "VN".equalsIgnoreCase(p.getCountryCode()) && p.getTimeZoneId() != null)
                .toList();
        assertFalse(ports.isEmpty());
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
        LocalDate startDate = LocalDate.now(vn).plusDays(25);
        LocalDate endDate = startDate.plusDays(2);
        Instant depInstant = startDate.atTime(9, 0).atZone(vn).toInstant();
        Instant retInstant = endDate.atTime(12, 0).atZone(vn).toInstant();

        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-B01-" + tag);
        cruise.setCruiseName("MF3-B01 Cruise " + tag);
        cruise.setShip(ship);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(depPort);
        cruise.setReturnPort(retPort);
        cruise.setDepartureDatetime(depInstant);
        cruise.setReturnDatetime(retInstant);
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setSaleCurrency("VND");
        cruise.setOperatingBudgetVnd(BigDecimal.valueOf(500_000_000L));
        cruise.setOpenedForSaleAt(Instant.now().minus(1, ChronoUnit.HOURS));
        cruise = cruiseRepository.saveAndFlush(cruise);

        Itinerary itinerary = new Itinerary();
        itinerary.setCruise(cruise);
        itinerary.setItineraryName("IT-" + tag);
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
            jdbc.update(
                    """
                    INSERT INTO "ItineraryDay" (itinerary_day_id, itinerary_id, day_number, date, day_type, day_role, ship_time_zone_id)
                    VALUES (?, ?, ?, ?, ?::"ItineraryDay_day_type", ?, 'Asia/Ho_Chi_Minh')
                    """,
                    UUID.randomUUID(), itinerary.getItineraryId(), day, Date.valueOf(startDate.plusDays(day - 1)), type, role);
        }

        User agent = createUser("b01_agent_" + tag, EnumSet.of(Role.BOOKING_AGENT, Role.FINANCE_OFFICER));
        User reviewer = createUser("b01_ops_" + tag, EnumSet.of(Role.OPERATIONS_MANAGER, Role.CRUISE_MANAGER));
        User submitter = createUser("b01_crm_" + tag, EnumSet.of(Role.CRUISE_MANAGER));

        cruise.setPreparationCoordinator(submitter);
        cruise = cruiseRepository.saveAndFlush(cruise);
        jdbc.update("UPDATE \"Cruise\" SET planned_scope = 'DOMESTIC' WHERE cruise_id = ?", cruise.getCruiseId());
        jdbc.update(
                """
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', now()), (?, ?, ?, 'CRUISE_MANAGER', 'ACTIVE', now())
                """,
                UUID.randomUUID(), cruise.getCruiseId(), agent.getUserId(),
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
                """, templateId, "TPL-B01-" + tag, agent.getUserId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony B01', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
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
        jdbc.update("""
                INSERT INTO "DepartureFarePackagePrice"
                (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                """, priceRevisionId, offerId, templateVersionId, agent.getUserId());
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
                    new CruiseMainflowService.Action(draftView.revision(), null, draftView.fingerprint(), "B01 prep", prepRevs, null, null),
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

        return new Env(cruise, balcony1, balcony2, agent, new CasmsPrincipal(agent, rolePermissionRepository), offerId, priceRevisionId);
    }

    private User createUser(String username, Set<Role> roles) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(username + "@test.local");
        u.setPasswordHash("hashed");
        u.setRoles(roles);
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.saveAndFlush(u);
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

    private BookingDetailResponse createDraftBooking(Env env, Cabin cabin, PaymentPlan plan, String tag) {
        BookingQuoteRequest qReq = BookingQuoteRequest.builder()
                .cruiseId(env.cruise().getCruiseId())
                .currency("VND")
                .paymentPlan(plan)
                .passengers(List.of(PassengerQuoteItem.builder()
                        .cabinId(cabin.getCabinId())
                        .farePackageOfferId(env.offerId())
                        .farePackagePriceRevisionId(env.priceRevisionId())
                        .cabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN)
                        .cabinGroupKey("grp-" + tag)
                        .build()))
                .build();
        BookingQuoteResponse quote = bookingService.createQuote(qReq, env.agentPrincipal());

        PassengerBookingItemRequest p = new PassengerBookingItemRequest();
        p.setFullName("Guest " + tag);
        p.setDateOfBirth(LocalDate.of(1992, 5, 10));
        p.setNationality("VNM");
        p.setDocumentType(PassengerDocumentType.Passport);
        p.setDocumentNumber("PB" + tag);
        p.setEmail("guest_" + tag + "@test.local");
        p.setPhoneNumber("+84901234567");
        p.setCabinId(cabin.getCabinId());
        p.setFarePackageOfferId(env.offerId());
        p.setFarePackagePriceRevisionId(env.priceRevisionId());
        p.setCabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN);
        p.setCabinGroupKey("grp-" + tag);

        BookingCreateRequest bReq = new BookingCreateRequest();
        bReq.setCruiseId(env.cruise().getCruiseId());
        bReq.setCurrency("VND");
        bReq.setPaymentPlan(plan);
        bReq.setQuoteId(quote.getQuoteId());
        bReq.setPassengers(List.of(p));
        bReq.setBookForOthers(true);
        return bookingService.createBooking(bReq, env.agentPrincipal());
    }

    private PaymentResponse createPendingPayment(UUID bookingId, BigDecimal amount, String idemKey) {
        PaymentCreateRequest req = new PaymentCreateRequest();
        req.setBookingId(bookingId);
        req.setRequestedAmount(amount);
        req.setCurrency("VND");
        req.setPaymentMethod(PaymentMethod.Cash);
        req.setIdempotencyKey(idemKey);
        return paymentService.createPayment(req);
    }

    private PaymentResponse confirmPayment(UUID paymentId, BigDecimal amount, String ref) {
        PaymentConfirmRequest req = new PaymentConfirmRequest();
        req.setConfirmedAmount(amount);
        req.setProcessorReference(ref + "-" + UUID.randomUUID().toString().substring(0, 8));
        return paymentService.confirmPayment(paymentId, req);
    }

    private void acceptContract(UUID bookingId, String ref) {
        jdbc.update(
                """
                UPDATE "BookingContract"
                SET status = 'Accepted', document_reference = ?, accepted_at = now()
                WHERE booking_id = ?
                """,
                ref, bookingId);
    }

    // B01-01: New booking has 30-minute hold and initial installment dueAt aligned with holdExpiresAt
    @Test
    void testB01_01_newBookingHas30MinHoldAndAlignedInitialInstallmentDueAt() {
        Env env = createUnifiedEnv("01" + UUID.randomUUID().toString().substring(0, 5));
        Instant before = Instant.now();
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.DEPOSIT, "B0101");
        Booking booking = bookingRepository.findById(created.getBookingId()).orElseThrow();
        List<Installment> installments = installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(booking.getBookingId());

        assertNotNull(booking.getHoldExpiresAt());
        long holdMinutes = Duration.between(before, booking.getHoldExpiresAt()).toMinutes();
        assertTrue(holdMinutes >= 29 && holdMinutes <= 31, "Expected ~30m hold, got " + holdMinutes + "m");
        assertFalse(installments.isEmpty());
        assertFalse(installments.getFirst().getDueAt().isAfter(booking.getHoldExpiresAt()),
                "Installment #1 dueAt must not exceed holdExpiresAt");
    }

    // B01-02: Before deadline, payment initiation and confirmation succeed
    @Test
    void testB01_02_beforeDeadlinePaymentCreationAndConfirmationSucceed() {
        Env env = createUnifiedEnv("02" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0102");
        acceptContract(created.getBookingId(), "DOC-B0102");

        PaymentResponse p = createPendingPayment(created.getBookingId(), created.getAgreedFareAmount(), "idem-b0102-" + UUID.randomUUID());
        PaymentResponse confirmed = confirmPayment(p.getPaymentId(), created.getAgreedFareAmount(), "RCPT-B0102");
        assertEquals(PaymentStatus.Confirmed, confirmed.getStatus());

        Booking reloaded = bookingRepository.findById(created.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Confirmed, reloaded.getBookingStatus());
        assertNull(reloaded.getHoldExpiresAt());
    }

    // B01-03: Exact boundary now == holdExpiresAt is treated as expired across helper & repository
    @Test
    void testB01_03_exactBoundaryNowEqualsHoldExpiresAtIsExpired() {
        Env env = createUnifiedEnv("03" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0103");
        Booking booking = bookingRepository.findById(created.getBookingId()).orElseThrow();
        Instant exactDeadline = booking.getHoldExpiresAt();

        assertTrue(BookingPaymentBalanceHelper.isHoldExpired(booking, exactDeadline),
                "now == holdExpiresAt must be expired");
        List<Booking> expiredAtBoundary = bookingRepository.findExpiredHoldBookings(exactDeadline);
        assertTrue(expiredAtBoundary.stream().anyMatch(b -> b.getBookingId().equals(booking.getBookingId())),
                "findExpiredHoldBookings(exactDeadline) must include booking with holdExpiresAt == cutoffTime");
    }

    // B01-04: After deadline (even within old unapproved 5-min grace period), confirmPayment MUST fail
    @Test
    void testB01_04_noUnapprovedFiveMinuteGracePeriodOnConfirmPayment() {
        Env env = createUnifiedEnv("04" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0104");
        PaymentResponse p = createPendingPayment(created.getBookingId(), created.getAgreedFareAmount(), "idem-b0104-" + UUID.randomUUID());

        // Move holdExpiresAt to 2 minutes ago (inside the old unapproved 5-minute grace window!)
        jdbc.update("UPDATE \"Booking\" SET hold_expires_at = now() - interval '2 minutes' WHERE booking_id = ?", created.getBookingId());

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> confirmPayment(p.getPaymentId(), created.getAgreedFareAmount(), "RCPT-B0104"));
        assertEquals("BOOKING_HOLD_EXPIRED", ex.getCode());
    }

    // B01-05: Partial payment before deadline MUST NOT auto-extend holdExpiresAt by 24 hours
    @Test
    void testB01_05_partialPaymentBeforeDeadlineMustNotAutoExtendHold24Hours() {
        Env env = createUnifiedEnv("05" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0105");
        Instant originalHold = bookingRepository.findById(created.getBookingId()).orElseThrow().getHoldExpiresAt();

        BigDecimal partial = BigDecimal.valueOf(1_000_000);
        PaymentResponse p = createPendingPayment(created.getBookingId(), partial, "idem-b0105-" + UUID.randomUUID());
        confirmPayment(p.getPaymentId(), partial, "RCPT-B0105");

        Booking after = bookingRepository.findById(created.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Draft, after.getBookingStatus());
        assertEquals(originalHold.truncatedTo(ChronoUnit.SECONDS), after.getHoldExpiresAt().truncatedTo(ChronoUnit.SECONDS),
                "BK-DEC-01: partial payment must NOT auto-extend holdExpiresAt by 24h");
    }

    // B01-06: Full payment before deadline with unsigned contract MUST NOT auto-extend hold 24h or auto-confirm
    @Test
    void testB01_06_paidBeforeDeadlineWithoutAcceptedContractMustNotAutoExtendOrConfirm() {
        Env env = createUnifiedEnv("06" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0106");
        Instant originalHold = bookingRepository.findById(created.getBookingId()).orElseThrow().getHoldExpiresAt();

        PaymentResponse p = createPendingPayment(created.getBookingId(), created.getAgreedFareAmount(), "idem-b0106-" + UUID.randomUUID());
        confirmPayment(p.getPaymentId(), created.getAgreedFareAmount(), "RCPT-B0106");

        Booking after = bookingRepository.findById(created.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Draft, after.getBookingStatus(), "Must not auto-confirm without Accepted contract (RG-11)");
        assertEquals(originalHold.truncatedTo(ChronoUnit.SECONDS), after.getHoldExpiresAt().truncatedTo(ChronoUnit.SECONDS),
                "BK-DEC-01: must NOT auto-extend holdExpiresAt by 24h when contract is unsigned");
        assertEquals(1, paymentRepository.findByBooking_BookingId(created.getBookingId()).stream()
                .filter(pay -> pay.getStatus() == PaymentStatus.Confirmed).count());
    }

    // B01-07: Unpaid Draft expires -> releaseExpiredHolds cancels booking and releases cabin inventory
    @Test
    void testB01_07_unpaidDraftHoldExpiryReleasesInventory() {
        Env env = createUnifiedEnv("07" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0107");
        jdbc.update("UPDATE \"Booking\" SET hold_expires_at = now() - interval '1 minute' WHERE booking_id = ?", created.getBookingId());

        int released = bookingService.releaseExpiredHolds();
        assertTrue(released >= 1);

        Booking after = bookingRepository.findById(created.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Cancelled, after.getBookingStatus());
        assertEquals("HOLD_EXPIRED", after.getCancellationReason());
        assertEquals(0L, cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                env.balcony1().getCabinId(), env.cruise().getCruiseId()));
    }

    // B01-08: Paid Draft expires -> payment evidence preserved, inventory NOT held indefinitely, cannot revive/confirm
    @Test
    void testB01_08_paidDraftExpiryPreservesPaymentEvidenceAndDoesNotHoldInventoryIndefinitely() {
        Env env = createUnifiedEnv("08" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0108");
        PaymentResponse p = createPendingPayment(created.getBookingId(), created.getAgreedFareAmount(), "idem-b0108-" + UUID.randomUUID());
        confirmPayment(p.getPaymentId(), created.getAgreedFareAmount(), "RCPT-B0108");

        // Now expire hold
        jdbc.update("UPDATE \"Booking\" SET hold_expires_at = now() - interval '5 minutes' WHERE booking_id = ?", created.getBookingId());
        bookingService.releaseExpiredHolds();

        // Financial evidence is preserved (Confirmed payment intact, no auto-refund)
        assertEquals(1, paymentRepository.findByBooking_BookingId(created.getBookingId()).stream()
                .filter(pay -> pay.getStatus() == PaymentStatus.Confirmed).count());
        // Cabin inventory does NOT count expired Draft booking as an active commitment
        assertEquals(0L, cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                env.balcony1().getCabinId(), env.cruise().getCruiseId()));
        // Cannot revive or confirm expired Draft booking
        acceptContract(created.getBookingId(), "DOC-B0108-LATE");
        assertFalse(bookingService.tryAutoConfirm(bookingRepository.findById(created.getBookingId()).orElseThrow()));
    }

    // B01-09: Late SePay webhook routes to RECONCILIATION_REQUIRED and never revives expired booking
    @Test
    void testB01_09_lateSepayWebhookGoesToReconciliationAndNeverRevivesExpiredBooking() {
        Env env = createUnifiedEnv("09" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0109");
        acceptContract(created.getBookingId(), "DOC-B0109");
        jdbc.update("UPDATE \"Booking\" SET hold_expires_at = now() - interval '5 minutes' WHERE booking_id = ?", created.getBookingId());

        SepayWebhookPayload payload = new SepayWebhookPayload();
        payload.setId(900000L + ThreadLocalRandom.current().nextInt(99999));
        payload.setGateway("MBBank");
        payload.setTransactionDate("2026-12-01 20:00:00");
        payload.setAccountNumber("0123456789");
        payload.setTransferType("in");
        payload.setTransferAmount(created.getAgreedFareAmount());
        payload.setContent("CASMS " + created.getBookingReference());
        payload.setReferenceCode("FT-B0109-" + UUID.randomUUID().toString().substring(0, 6));

        var ingested = sepayWebhookIngestionService.ingestEvent(payload);
        sepayWebhookIngestionService.postTransaction(ingested.transactionId());
        SepayTransaction tx = sepayTransactionRepository.findById(ingested.transactionId()).orElseThrow();
        assertEquals(SepayTransactionStatus.RECONCILIATION_REQUIRED, tx.getStatus());
        Booking reloaded = bookingRepository.findById(created.getBookingId()).orElseThrow();
        assertNotEquals(BookingStatus.Confirmed, reloaded.getBookingStatus(), "Late webhook must never revive/confirm expired booking");
    }

    // B01-10: Concurrent scheduler and payment confirmation never cancel a validly Confirmed booking
    @Test
    void testB01_10_concurrentSchedulerAndPaymentConfirmationNeverCancelsConfirmedBooking() throws Exception {
        Env env = createUnifiedEnv("10" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "B0110");
        acceptContract(created.getBookingId(), "DOC-B0110");
        PaymentResponse p = createPendingPayment(created.getBookingId(), created.getAgreedFareAmount(), "idem-b0110-" + UUID.randomUUID());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> payTask = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    confirmPayment(p.getPaymentId(), created.getAgreedFareAmount(), "RCPT-B0110");
                } catch (Exception ignored) {
                }
            });
            Future<?> schedTask = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    bookingService.releaseExpiredHolds();
                } catch (Exception ignored) {
                }
            });
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            payTask.get(30, TimeUnit.SECONDS);
            schedTask.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        Booking after = bookingRepository.findById(created.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Confirmed, after.getBookingStatus(), "Validly confirmed booking must never be cancelled by scheduler");
        assertEquals(1L, cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                env.balcony1().getCabinId(), env.cruise().getCruiseId()));
    }

    // B01-11: Confirmed booking with remaining future installment can still be paid
    @Test
    void testB01_11_confirmedBookingWithRemainingInstallmentCanStillBePaid() {
        Env env = createUnifiedEnv("11" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse created = createDraftBooking(env, env.balcony1(), PaymentPlan.DEPOSIT, "B0111");
        acceptContract(created.getBookingId(), "DOC-B0111");

        BigDecimal deposit = created.getRequiredDepositAmount();
        PaymentResponse p1 = createPendingPayment(created.getBookingId(), deposit, "idem-b0111-1-" + UUID.randomUUID());
        confirmPayment(p1.getPaymentId(), deposit, "RCPT-B0111-1");

        Booking confirmed = bookingRepository.findById(created.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Confirmed, confirmed.getBookingStatus());
        assertNull(confirmed.getHoldExpiresAt());

        BigDecimal remaining = created.getAgreedFareAmount().subtract(deposit);
        PaymentResponse p2 = createPendingPayment(created.getBookingId(), remaining, "idem-b0111-2-" + UUID.randomUUID());
        PaymentResponse p2Confirmed = confirmPayment(p2.getPaymentId(), remaining, "RCPT-B0111-2");
        assertEquals(PaymentStatus.Confirmed, p2Confirmed.getStatus());
    }
}
