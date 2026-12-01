package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.BookingQuoteRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.BookingQuoteResponse;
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
import com.casms.payment.dto.response.PaymentResponse;
import com.casms.payment.dto.response.SepayCheckoutResponse;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.PaymentType;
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
import java.util.concurrent.*;

/**
 * MF3-C04 live PostgreSQL payment idempotency & mutation recovery integration tests (C04-T01 through C04-T18).
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "casms.payment.sepay.enabled=true",
            "casms.payment.sepay.api-key=c04-test-sepay-secret",
            "casms.payment.sepay.account-number=0123456789",
            "casms.payment.sepay.bank-name=MBBank",
            "casms.payment.sepay.account-name=CASMS TEST"
        })
class PaymentIdempotencyPostgresIntegrationTest {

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
    @Autowired private PaymentRepository paymentRepository;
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

    private Env createEnv(String tag) {
        Ship ship = new Ship();
        ship.setShipCode("C04-" + tag);
        ship.setShipName("C04 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(
                new com.casms.ship.dto.request.ShipOperationalProfile(
                        null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                        "MF3C04-" + UUID.randomUUID(), "Registry",
                        LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                        null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(4);
        deck.setDeckName("Deck 4");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin balcony1 = saveCabin(ship, deck, "F401", CabinType.BALCONY, 4);
        Cabin balcony2 = saveCabin(ship, deck, "F402", CabinType.BALCONY, 4);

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
        LocalDate startDate = LocalDate.now(vn).plusDays(25);
        LocalDate endDate = startDate.plusDays(2);

        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-C04-" + tag);
        cruise.setCruiseName("MF3-C04 Cruise " + tag);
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
        itinerary.setItineraryName("IT-C04-" + tag);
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

        User agent = createUser("c04_agt_" + tag, EnumSet.of(Role.BOOKING_AGENT));
        User passenger = createUser("c04_pax_" + tag, EnumSet.of(Role.PASSENGER));
        User reviewer = createUser("c04_ops_" + tag, EnumSet.of(Role.OPERATIONS_MANAGER, Role.CRUISE_MANAGER));
        User submitter = createUser("c04_crm_" + tag, EnumSet.of(Role.CRUISE_MANAGER));

        cruise.setPreparationCoordinator(submitter);
        cruise = cruiseRepository.saveAndFlush(cruise);
        jdbc.update("UPDATE \"Cruise\" SET planned_scope = 'DOMESTIC' WHERE cruise_id = ?", cruise.getCruiseId());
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
                """, templateId, "TPL-C04-" + tag, agent.getUserId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony C04', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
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
                VALUES (?, ?, ?, 1, 1, 9500000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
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
                    new CruiseMainflowService.Action(draftView.revision(), null, draftView.fingerprint(), "C04 prep", prepRevs, null, null),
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
        p.setDocumentNumber("C4" + tag);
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

    private PaymentCreateRequest cashReq(UUID bookingId, BigDecimal amount, String key) {
        PaymentCreateRequest req = new PaymentCreateRequest();
        req.setBookingId(bookingId);
        req.setRequestedAmount(amount);
        req.setCurrency("VND");
        req.setPaymentMethod(PaymentMethod.Cash);
        req.setIdempotencyKey(key);
        return req;
    }

    // C04-T01 through C04-T07 + T17: Creation intent comparison, method mismatch, installment selector & auto-replay
    @Test
    void testC04_T01_to_T07_and_T17_creationIdempotencyAndIntentComparison() {
        // Verify PostgreSQL UNIQUE constraint on "Payment".idempotency_key exists
        Integer uniqueCount = jdbc.queryForObject("""
                SELECT count(*) FROM pg_indexes
                WHERE schemaname = 'public' AND tablename = 'Payment'
                  AND indexdef ILIKE '%UNIQUE%' AND indexdef ILIKE '%idempotency_key%'
                """, Integer.class);
        assertTrue(uniqueCount != null && uniqueCount >= 1, "PostgreSQL UNIQUE index on Payment.idempotency_key must exist");

        String tag = "t01" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag);
        BookingDetailResponse b1 = createDraftBooking(env, env.balcony1(), PaymentPlan.DEPOSIT, tag + "A");
        BookingDetailResponse b2 = createDraftBooking(env, env.balcony2(), PaymentPlan.DEPOSIT, tag + "B");
        acceptContractSql(b1.getBookingId(), "DOC-" + tag);

        String key = "c04-key-" + tag;
        PaymentResponse first = paymentService.createManualPayment(cashReq(b1.getBookingId(), BigDecimal.valueOf(3_000_000), key));
        assertNotNull(first.getPaymentId());

        // T01: Same key + same normalized intent (scale-insensitive 3000000.00) -> returns same paymentId
        PaymentResponse replay = paymentService.createManualPayment(cashReq(b1.getBookingId(), new BigDecimal("3000000.00"), key));
        assertEquals(first.getPaymentId(), replay.getPaymentId());
        assertEquals(1, paymentRepository.findForBookingReadOnly(b1.getBookingId()).size());

        // T02: Same key + different paymentMethod (GatewaySandbox vs Cash) -> 409 IDEMPOTENCY_KEY_CONFLICT!
        PaymentCreateRequest diffMethod = cashReq(b1.getBookingId(), BigDecimal.valueOf(3_000_000), key);
        diffMethod.setPaymentMethod(PaymentMethod.GatewaySandbox);
        BusinessException exMethod = assertThrows(BusinessException.class, () -> paymentService.createManualPayment(diffMethod));
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", exMethod.getCode());

        // T17: Same key + prohibited provider method (Sepay) -> C01 trust boundary still enforced!
        PaymentCreateRequest sepayReplay = cashReq(b1.getBookingId(), BigDecimal.valueOf(3_000_000), key);
        sepayReplay.setPaymentMethod(PaymentMethod.Sepay);
        BusinessException exProvider = assertThrows(BusinessException.class, () -> paymentService.createManualPayment(sepayReplay));
        assertEquals("MANUAL_PAYMENT_METHOD_NOT_ALLOWED", exProvider.getCode());

        // T03: Same key + different amount -> 409 IDEMPOTENCY_KEY_CONFLICT
        BusinessException exAmt = assertThrows(BusinessException.class,
                () -> paymentService.createManualPayment(cashReq(b1.getBookingId(), BigDecimal.valueOf(4_000_000), key)));
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", exAmt.getCode());

        // T04: Same key + different booking -> 409 IDEMPOTENCY_KEY_CONFLICT (no cross-booking leak)
        BusinessException exBooking = assertThrows(BusinessException.class,
                () -> paymentService.createManualPayment(cashReq(b2.getBookingId(), BigDecimal.valueOf(3_000_000), key)));
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", exBooking.getCode());

        // T05: Same key + different currency -> 409 IDEMPOTENCY_KEY_CONFLICT
        PaymentCreateRequest diffCurr = cashReq(b1.getBookingId(), BigDecimal.valueOf(3_000_000), key);
        diffCurr.setCurrency("USD");
        BusinessException exCurr = assertThrows(BusinessException.class, () -> paymentService.createManualPayment(diffCurr));
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", exCurr.getCode());

        // T06: Explicit installment selector conflict (requesting installment 2 with key created for installment 1)
        UUID inst2Id = b1.getInstallments().get(1).getInstallmentId();
        PaymentCreateRequest diffInst = cashReq(b1.getBookingId(), BigDecimal.valueOf(3_000_000), key);
        diffInst.setInstallmentId(inst2Id);
        BusinessException exInst = assertThrows(BusinessException.class, () -> paymentService.createManualPayment(diffInst));
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", exInst.getCode());

        // T07: Confirm first payment (completing Inst 1), then replay original automatic-selection request -> returns original payment (NOT creating Inst 2!)
        paymentService.confirmManualPayment(first.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(3_000_000), "RCPT-T07-" + tag));
        PaymentResponse afterProgressReplay = paymentService.createManualPayment(cashReq(b1.getBookingId(), BigDecimal.valueOf(3_000_000), key));
        assertEquals(first.getPaymentId(), afterProgressReplay.getPaymentId());
        assertEquals(PaymentStatus.Confirmed, afterProgressReplay.getStatus());
        assertEquals(1, paymentRepository.findForBookingReadOnly(b1.getBookingId()).size());
    }

    // C04-T08, T09, T10, T14, T15, T16: Confirmation replay evidence verification & no duplicate downstream side effects
    @Test
    void testC04_T08_to_T10_and_T14_to_T16_confirmationReplayEvidenceAndNoDuplicateSideEffects() {
        String tag = "t08" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag);
        BookingDetailResponse b = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(b.getBookingId(), "DOC-" + tag);

        String key = "c04-t08-" + tag;
        PaymentResponse created = paymentService.createManualPayment(cashReq(b.getBookingId(), BigDecimal.valueOf(10_000_000), key));
        // T14: Lost creation response -> retry returns same paymentId
        PaymentResponse retriedCreate = paymentService.createManualPayment(cashReq(b.getBookingId(), BigDecimal.valueOf(10_000_000), key));
        assertEquals(created.getPaymentId(), retriedCreate.getPaymentId());

        String receipt = "RCPT-C04-T08-" + tag;
        PaymentResponse confirmed1 = paymentService.confirmManualPayment(
                created.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), receipt));
        Instant origConfirmedAt = paymentRepository.findById(created.getPaymentId()).orElseThrow().getConfirmedAt();
        Instant origBookingConfirmedAt = bookingRepository.findById(b.getBookingId()).orElseThrow().getConfirmedAt();
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(b.getBookingId()).orElseThrow().getBookingStatus());

        // T08 & T15 & T16: Replay with EXACT matching amount & receipt -> returns same Confirmed payment without mutating confirmedAt or duplicating side effects
        PaymentResponse confirmedReplay = paymentService.confirmManualPayment(
                created.getPaymentId(), new PaymentConfirmRequest(new BigDecimal("10000000.00"), "  " + receipt + "  "));
        assertEquals(confirmed1.getPaymentId(), confirmedReplay.getPaymentId());
        assertEquals(origConfirmedAt, paymentRepository.findById(created.getPaymentId()).orElseThrow().getConfirmedAt());
        assertEquals(origBookingConfirmedAt, bookingRepository.findById(b.getBookingId()).orElseThrow().getConfirmedAt());

        // T09: Replay with different amount -> 409 PAYMENT_ALREADY_CONFIRMED
        BusinessException exAmt = assertThrows(BusinessException.class,
                () -> paymentService.confirmManualPayment(created.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(9_000_000), receipt)));
        assertEquals("PAYMENT_ALREADY_CONFIRMED", exAmt.getCode());

        // T10: Replay with different receipt -> 409 PAYMENT_ALREADY_CONFIRMED
        BusinessException exRef = assertThrows(BusinessException.class,
                () -> paymentService.confirmManualPayment(created.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-OTHER-" + tag)));
        assertEquals("PAYMENT_ALREADY_CONFIRMED", exRef.getCode());

        // Original persisted evidence untouched
        Payment persisted = paymentRepository.findById(created.getPaymentId()).orElseThrow();
        assertEquals(receipt, persisted.getInternalReceiptReference());
        assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(persisted.getConfirmedAmount()));
    }

    // C04-T11, T12, T13: Concurrent same-key same-intent, incompatible intent, and cross-booking duplicate key
    @Test
    void testC04_T11_to_T13_concurrentDuplicateIdempotencyKeys() throws Exception {
        String tag = "t11" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag);
        BookingDetailResponse b1 = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag + "A");
        BookingDetailResponse b2 = createDraftBooking(env, env.balcony2(), PaymentPlan.FULL, tag + "B");

        // T11: Concurrent same-key, same-intent -> 1 Payment row, both return same paymentId
        String sameKey = "c04-t11-" + tag;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready1 = new CountDownLatch(2);
            CountDownLatch go1 = new CountDownLatch(1);
            Future<PaymentResponse> f1 = pool.submit(() -> {
                ready1.countDown();
                assertTrue(go1.await(10, TimeUnit.SECONDS));
                return paymentService.createManualPayment(cashReq(b1.getBookingId(), BigDecimal.valueOf(2_000_000), sameKey));
            });
            Future<PaymentResponse> f2 = pool.submit(() -> {
                ready1.countDown();
                assertTrue(go1.await(10, TimeUnit.SECONDS));
                return paymentService.createManualPayment(cashReq(b1.getBookingId(), BigDecimal.valueOf(2_000_000), sameKey));
            });
            assertTrue(ready1.await(10, TimeUnit.SECONDS));
            go1.countDown();
            PaymentResponse r1 = f1.get(30, TimeUnit.SECONDS);
            PaymentResponse r2 = f2.get(30, TimeUnit.SECONDS);
            assertEquals(r1.getPaymentId(), r2.getPaymentId());
            assertEquals(1, paymentRepository.findByIdempotencyKey(sameKey).stream().count());

            // T12: Concurrent incompatible same-key on same booking -> 1 succeeds, 1 gets 409 IDEMPOTENCY_KEY_CONFLICT
            String conflictKey = "c04-t12-" + tag;
            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch go2 = new CountDownLatch(1);
            Future<Object> c1 = pool.submit(() -> {
                ready2.countDown();
                assertTrue(go2.await(10, TimeUnit.SECONDS));
                try { return paymentService.createManualPayment(cashReq(b1.getBookingId(), BigDecimal.valueOf(2_000_000), conflictKey)); }
                catch (Throwable t) { return t; }
            });
            Future<Object> c2 = pool.submit(() -> {
                ready2.countDown();
                assertTrue(go2.await(10, TimeUnit.SECONDS));
                try { return paymentService.createManualPayment(cashReq(b1.getBookingId(), BigDecimal.valueOf(3_000_000), conflictKey)); }
                catch (Throwable t) { return t; }
            });
            assertTrue(ready2.await(10, TimeUnit.SECONDS));
            go2.countDown();
            List<Object> t12Results = List.of(c1.get(30, TimeUnit.SECONDS), c2.get(30, TimeUnit.SECONDS));
            assertEquals(1, t12Results.stream().filter(o -> o instanceof PaymentResponse).count());
            Throwable t12Err = (Throwable) t12Results.stream().filter(o -> o instanceof Throwable).findFirst().orElseThrow();
            assertInstanceOf(BusinessException.class, t12Err, "Expected controlled BusinessException, got: " + t12Err);
            assertEquals("IDEMPOTENCY_KEY_CONFLICT", ((BusinessException) t12Err).getCode());

            // T13: Cross-booking concurrent duplicate key -> 1 succeeds, 1 gets controlled 409 IDEMPOTENCY_KEY_CONFLICT (no raw SQL error)
            String crossKey = "c04-t13-" + tag;
            CountDownLatch ready3 = new CountDownLatch(2);
            CountDownLatch go3 = new CountDownLatch(1);
            Future<Object> x1 = pool.submit(() -> {
                ready3.countDown();
                assertTrue(go3.await(10, TimeUnit.SECONDS));
                try { return paymentService.createManualPayment(cashReq(b1.getBookingId(), BigDecimal.valueOf(2_000_000), crossKey)); }
                catch (Throwable t) { return t; }
            });
            Future<Object> x2 = pool.submit(() -> {
                ready3.countDown();
                assertTrue(go3.await(10, TimeUnit.SECONDS));
                try { return paymentService.createManualPayment(cashReq(b2.getBookingId(), BigDecimal.valueOf(2_000_000), crossKey)); }
                catch (Throwable t) { return t; }
            });
            assertTrue(ready3.await(10, TimeUnit.SECONDS));
            go3.countDown();
            List<Object> t13Results = List.of(x1.get(30, TimeUnit.SECONDS), x2.get(30, TimeUnit.SECONDS));
            assertEquals(1, t13Results.stream().filter(o -> o instanceof PaymentResponse).count());
            Throwable t13Err = (Throwable) t13Results.stream().filter(o -> o instanceof Throwable).findFirst().orElseThrow();
            assertInstanceOf(BusinessException.class, t13Err, "Cross-booking duplicate key must return controlled BusinessException, got: " + t13Err);
            assertEquals("IDEMPOTENCY_KEY_CONFLICT", ((BusinessException) t13Err).getCode());
        } finally {
            pool.shutdownNow();
        }
    }

    // C04-T18: B03 SePay checkout replay & duplicate webhook remain intact
    @Test
    void testC04_T18_sepayCheckoutReplayAndDuplicateWebhookIntact() {
        String tag = "t18" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag);
        BookingDetailResponse b = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(b.getBookingId(), "DOC-" + tag);

        String idemKey = "c04-sepay-" + tag;
        SepayCheckoutRequest req = new SepayCheckoutRequest();
        req.setBookingId(b.getBookingId());
        req.setPaymentType(PaymentType.FULL);
        req.setIdempotencyKey(idemKey);

        SepayCheckoutResponse o1 = sepayService.createCheckout(req, env.passengerUser().getUserId(), false);
        SepayCheckoutResponse o2 = sepayService.createCheckout(req, env.passengerUser().getUserId(), false);
        assertEquals(o1.getPaymentId(), o2.getPaymentId());

        SepayWebhookPayload wh = new SepayWebhookPayload();
        wh.setId(990000L + ThreadLocalRandom.current().nextInt(99999));
        wh.setGateway("MBBank");
        wh.setTransactionDate("2026-12-01 23:30:00");
        wh.setAccountNumber("0123456789");
        wh.setTransferType("in");
        wh.setTransferAmount(o1.getAmountVnd());
        wh.setContent(o1.getTransferContent());
        wh.setReferenceCode("FT-C04-T18-" + tag);

        var ing1 = sepayWebhookIngestionService.ingestEvent(wh);
        var ing2 = sepayWebhookIngestionService.ingestEvent(wh);
        assertEquals(ing1.transactionId(), ing2.transactionId());
        sepayWebhookIngestionService.postTransaction(ing1.transactionId());
        sepayWebhookIngestionService.postTransaction(ing2.transactionId());

        assertEquals(1, paymentRepository.findForBookingReadOnly(b.getBookingId()).stream()
                .filter(p -> p.getStatus() == PaymentStatus.Confirmed).count());
    }
}
