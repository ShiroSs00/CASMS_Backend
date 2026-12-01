package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.BookingCancelRequest;
import com.casms.booking.dto.request.BookingContractAcceptRequest;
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
import com.casms.payment.dto.request.SepayReconciliationResolveRequest;
import com.casms.payment.dto.request.SepayWebhookPayload;
import com.casms.payment.dto.response.PaymentResponse;
import com.casms.payment.dto.response.SepayCheckoutResponse;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.SepayTransaction;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.PaymentType;
import com.casms.payment.enums.SepayReconciliationAction;
import com.casms.payment.enums.SepayReconciliationStatus;
import com.casms.payment.enums.SepayTransactionStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.SepayTransactionRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

/**
 * MF3-C02 live PostgreSQL concurrency integration tests (C02-T01 through C02-T12).
 * Uses independent transactions and connections coordinated via CountDownLatch/CyclicBarrier.
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "casms.payment.sepay.enabled=true",
            "casms.payment.sepay.api-key=c02-test-sepay-secret",
            "casms.payment.sepay.account-number=0123456789",
            "casms.payment.sepay.bank-name=MBBank",
            "casms.payment.sepay.account-name=CASMS TEST"
        })
class BookingPaymentConcurrencyPostgresIntegrationTest {

    @Autowired private BookingService bookingService;
    @Autowired private PaymentService paymentService;
    @Autowired private SepayService sepayService;
    @Autowired private SepayWebhookIngestionService sepayWebhookIngestionService;
    @Autowired private SepayReconciliationService sepayReconciliationService;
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
    @Autowired private SepayTransactionRepository sepayTransactionRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager txManager;

    private record Env(
            Cruise cruise,
            Cabin balcony1,
            Cabin balcony2,
            User financeUser,
            User passengerUser,
            UUID offerId,
            UUID priceRevisionId) {
        CasmsPrincipal passengerPrincipal(RolePermissionRepository repo) {
            return new CasmsPrincipal(passengerUser, repo);
        }

        CasmsPrincipal financePrincipal(RolePermissionRepository repo) {
            return new CasmsPrincipal(financeUser, repo);
        }
    }

    private Env createEnv(String tag, long fareAmountVnd) {
        Ship ship = new Ship();
        ship.setShipCode("C02-" + tag);
        ship.setShipName("C02 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(
                new com.casms.ship.dto.request.ShipOperationalProfile(
                        null,
                        imo,
                        null,
                        null,
                        null,
                        LocalDate.of(2020, 1, 1),
                        "VN",
                        "MF3C02-" + UUID.randomUUID(),
                        "Registry",
                        LocalDate.of(2020, 2, 1),
                        LocalDate.of(2100, 1, 1),
                        null,
                        null,
                        null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(4);
        deck.setDeckName("Deck 4");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin balcony1 = saveCabin(ship, deck, "D401", CabinType.BALCONY, 4);
        Cabin balcony2 = saveCabin(ship, deck, "D402", CabinType.BALCONY, 4);

        var ports =
                portRepository.findAll().stream()
                        .filter(
                                p ->
                                        "VN".equalsIgnoreCase(p.getCountryCode())
                                                && p.getTimeZoneId() != null)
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
        cruise.setCruiseCode("CR-C02-" + tag);
        cruise.setCruiseName("MF3-C02 Cruise " + tag);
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
        itinerary.setItineraryName("IT-C02-" + tag);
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
                    UUID.randomUUID(),
                    itinerary.getItineraryId(),
                    day,
                    Date.valueOf(startDate.plusDays(day - 1)),
                    type,
                    role);
        }

        User finance = createUser("c02_fin_" + tag, EnumSet.of(Role.FINANCE_OFFICER));
        User agent = createUser("c02_agt_" + tag, EnumSet.of(Role.BOOKING_AGENT));
        User passenger = createUser("c02_pax_" + tag, EnumSet.of(Role.PASSENGER));
        User reviewer =
                createUser("c02_ops_" + tag, EnumSet.of(Role.OPERATIONS_MANAGER, Role.CRUISE_MANAGER));
        User submitter = createUser("c02_crm_" + tag, EnumSet.of(Role.CRUISE_MANAGER));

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
                """, templateId, "TPL-C02-" + tag, agent.getUserId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony C02', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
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
        // Total agreed fare = fareAmountVnd (base fare = fareAmountVnd - 500_000 port fee)
        long baseFare = Math.max(1_000_000L, fareAmountVnd - 500_000L);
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
                    new CruiseMainflowService.Action(draftView.revision(), null, draftView.fingerprint(), "C02 prep", prepRevs, null, null),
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

        return new Env(cruise, balcony1, balcony2, finance, passenger, offerId, priceRevisionId);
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
        CasmsPrincipal paxPrincipal = env.passengerPrincipal(rolePermissionRepository);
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
        p.setDocumentNumber("P" + tag);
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
        jdbc.update(
                """
                UPDATE "BookingContract"
                SET status = 'Accepted', document_reference = ?, accepted_at = now()
                WHERE booking_id = ?
                """,
                docRef, bookingId);
    }

    private PaymentResponse createPendingCash(UUID bookingId, BigDecimal amount, String key) {
        PaymentCreateRequest req = new PaymentCreateRequest();
        req.setBookingId(bookingId);
        req.setRequestedAmount(amount);
        req.setCurrency("VND");
        req.setPaymentMethod(PaymentMethod.Cash);
        req.setIdempotencyKey(key);
        return paymentService.createManualPayment(req);
    }

    private SepayCheckoutResponse createSepayOrder(Env env, UUID bookingId) {
        SepayCheckoutRequest req = new SepayCheckoutRequest();
        req.setBookingId(bookingId);
        req.setPaymentType(PaymentType.FULL);
        req.setIdempotencyKey("c02-sepay-" + UUID.randomUUID());
        return sepayService.createCheckout(req, env.passengerUser().getUserId(), false);
    }

    private BigDecimal committedConfirmedTotal(UUID bookingId) {
        return paymentRepository.findForBookingReadOnly(bookingId).stream()
                .filter(p -> p.getStatus() == PaymentStatus.Confirmed && p.getOperationType() == PaymentOperationType.Collect)
                .map(p -> p.getConfirmedAmount() == null ? BigDecimal.ZERO : p.getConfirmedAmount())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean hasSqlState(Throwable t, String sqlState) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof SQLException sqlEx && sqlState.equals(sqlEx.getSQLState())) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private record Outcome(boolean succeeded, Throwable error) {}

    private List<Outcome> runConcurrently(List<Runnable> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        try {
            for (Runnable task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(10, TimeUnit.SECONDS));
                    try {
                        task.run();
                        return new Outcome(true, null);
                    } catch (Throwable t) {
                        return new Outcome(false, t);
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            assertTrue(ready.await(15, TimeUnit.SECONDS));
            go.countDown();
            List<Outcome> results = new ArrayList<>();
            for (Future<Outcome> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    // C02-T01: Concurrent overcollection (repeated 5x) — Outstanding 10,000,000 VND, two Pending Cash of 6,000,000 VND
    @Test
    void testC02_T01_concurrentOvercollectionSerializedWithoutDeadlockOrOvercollection() throws Exception {
        for (int iter = 0; iter < 5; iter++) {
            String tag = "t01i" + iter + UUID.randomUUID().toString().substring(0, 4);
            Env env = createEnv(tag, 10_000_000L);
            BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
            assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(booking.getAgreedFareAmount()));
            acceptContractSql(booking.getBookingId(), "DOC-" + tag);

            BigDecimal sixMillion = BigDecimal.valueOf(6_000_000);
            PaymentResponse p1 = createPendingCash(booking.getBookingId(), sixMillion, "c02-t01-p1-" + tag);
            PaymentResponse p2 = createPendingCash(booking.getBookingId(), sixMillion, "c02-t01-p2-" + tag);

            List<Outcome> outcomes = runConcurrently(List.of(
                    () -> paymentService.confirmManualPayment(p1.getPaymentId(), new PaymentConfirmRequest(sixMillion, "RCPT-1-" + tag)),
                    () -> paymentService.confirmManualPayment(p2.getPaymentId(), new PaymentConfirmRequest(sixMillion, "RCPT-2-" + tag))
            ));

            for (Outcome o : outcomes) {
                if (!o.succeeded()) {
                    assertFalse(hasSqlState(o.error(), "40P01"), "Deadlock 40P01 detected on iteration " + iter + ": " + o.error());
                    assertInstanceOf(BusinessException.class, o.error(), "Expected clean BusinessException, got: " + o.error());
                    assertEquals("CONFIRMED_AMOUNT_EXCEEDS_OUTSTANDING", ((BusinessException) o.error()).getCode());
                }
            }
            long successCount = outcomes.stream().filter(Outcome::succeeded).count();
            assertEquals(1, successCount, "Exactly one 6M confirmation must succeed on iteration " + iter);

            BigDecimal totalConfirmed = committedConfirmedTotal(booking.getBookingId());
            assertEquals(0, sixMillion.compareTo(totalConfirmed), "Committed confirmed total must be exactly 6,000,000 VND");
            List<Payment> all = paymentRepository.findForBookingReadOnly(booking.getBookingId());
            assertEquals(1, all.stream().filter(p -> p.getStatus() == PaymentStatus.Confirmed).count());
            assertEquals(1, all.stream().filter(p -> p.getStatus() == PaymentStatus.Pending).count());
        }
    }

    // C02-T02: Valid concurrent partial collections (repeated 5x) — 4,000,000 + 6,000,000 = 10,000,000 VND
    @Test
    void testC02_T02_validConcurrentPartialCollectionsBothSucceedWithoutDeadlock() throws Exception {
        for (int iter = 0; iter < 5; iter++) {
            String tag = "t02i" + iter + UUID.randomUUID().toString().substring(0, 4);
            Env env = createEnv(tag, 10_000_000L);
            BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
            acceptContractSql(booking.getBookingId(), "DOC-" + tag);

            BigDecimal fourM = BigDecimal.valueOf(4_000_000);
            BigDecimal sixM = BigDecimal.valueOf(6_000_000);
            PaymentResponse p1 = createPendingCash(booking.getBookingId(), fourM, "c02-t02-p1-" + tag);
            PaymentResponse p2 = createPendingCash(booking.getBookingId(), sixM, "c02-t02-p2-" + tag);

            List<Outcome> outcomes = runConcurrently(List.of(
                    () -> paymentService.confirmManualPayment(p1.getPaymentId(), new PaymentConfirmRequest(fourM, "RCPT-4M-" + tag)),
                    () -> paymentService.confirmManualPayment(p2.getPaymentId(), new PaymentConfirmRequest(sixM, "RCPT-6M-" + tag))
            ));

            for (Outcome o : outcomes) {
                assertTrue(o.succeeded(), "Both partial collections must succeed without deadlock on iter " + iter + ", got: " + o.error());
            }
            assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(committedConfirmedTotal(booking.getBookingId())));
            assertEquals(BookingStatus.Confirmed, bookingRepository.findById(booking.getBookingId()).orElseThrow().getBookingStatus());
        }
    }

    // C02-T03: Checkout versus webhook (repeated 5x) — No lock inversion (40P01) and consistent state
    @Test
    void testC02_T03_checkoutVersusWebhookNoLockInversion() throws Exception {
        for (int iter = 0; iter < 5; iter++) {
            String tag = "t03i" + iter + UUID.randomUUID().toString().substring(0, 4);
            Env env = createEnv(tag, 10_000_000L);
            BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
            acceptContractSql(booking.getBookingId(), "DOC-" + tag);

            SepayCheckoutResponse order1 = createSepayOrder(env, booking.getBookingId());
            SepayWebhookPayload payload = new SepayWebhookPayload();
            payload.setId(930000L + ThreadLocalRandom.current().nextInt(99999));
            payload.setGateway("MBBank");
            payload.setTransactionDate("2026-12-01 22:00:00");
            payload.setAccountNumber("0123456789");
            payload.setTransferType("in");
            payload.setTransferAmount(order1.getAmountVnd());
            payload.setContent(order1.getTransferContent());
            payload.setReferenceCode("FT-T03-" + tag);
            var ingested = sepayWebhookIngestionService.ingestEvent(payload);

            List<Outcome> outcomes = runConcurrently(List.of(
                    () -> sepayWebhookIngestionService.postTransaction(ingested.transactionId()),
                    () -> {
                        SepayCheckoutRequest req = new SepayCheckoutRequest();
                        req.setBookingId(booking.getBookingId());
                        req.setPaymentType(PaymentType.FULL);
                        req.setIdempotencyKey("c02-t03-chk-" + tag);
                        sepayService.createCheckout(req, env.passengerUser().getUserId(), false);
                    }
            ));

            for (Outcome o : outcomes) {
                if (!o.succeeded()) {
                    assertFalse(hasSqlState(o.error(), "40P01"), "Lock inversion deadlock 40P01 between checkout and webhook: " + o.error());
                }
            }
            // No overcollection
            assertTrue(committedConfirmedTotal(booking.getBookingId()).compareTo(BigDecimal.valueOf(10_000_000)) <= 0);
        }
    }

    // C02-T04: Manual Cash payment confirmation versus SePay webhook on same outstanding balance
    @Test
    void testC02_T04_manualPaymentVersusWebhookPreservesProviderEvidenceWithoutOvercollection() throws Exception {
        String tag = "t04" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L);
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(booking.getBookingId(), "DOC-" + tag);

        SepayCheckoutResponse qrOrder = createSepayOrder(env, booking.getBookingId());
        PaymentResponse cashP = createPendingCash(booking.getBookingId(), BigDecimal.valueOf(10_000_000), "c02-t04-cash-" + tag);

        SepayWebhookPayload payload = new SepayWebhookPayload();
        payload.setId(940000L + ThreadLocalRandom.current().nextInt(99999));
        payload.setGateway("MBBank");
        payload.setTransactionDate("2026-12-01 22:05:00");
        payload.setAccountNumber("0123456789");
        payload.setTransferType("in");
        payload.setTransferAmount(qrOrder.getAmountVnd());
        payload.setContent(qrOrder.getTransferContent());
        payload.setReferenceCode("FT-T04-" + tag);
        var ingested = sepayWebhookIngestionService.ingestEvent(payload);

        List<Outcome> outcomes = runConcurrently(List.of(
                () -> paymentService.confirmManualPayment(cashP.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-T04-" + tag)),
                () -> sepayWebhookIngestionService.postTransaction(ingested.transactionId())
        ));

        for (Outcome o : outcomes) {
            if (!o.succeeded()) {
                assertFalse(hasSqlState(o.error(), "40P01"), "Deadlock 40P01 detected: " + o.error());
            }
        }
        assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(committedConfirmedTotal(booking.getBookingId())),
                "Exactly 10,000,000 VND must be collected across Cash vs Webhook");
        SepayTransaction tx = sepayTransactionRepository.findById(ingested.transactionId()).orElseThrow();
        assertTrue(
                tx.getStatus() == SepayTransactionStatus.PROCESSED || tx.getStatus() == SepayTransactionStatus.RECONCILIATION_REQUIRED,
                "Provider transaction evidence must be preserved as PROCESSED or RECONCILIATION_REQUIRED, got: " + tx.getStatus());
    }

    // C02-T05: Two distinct provider events for the same booking — no duplicate/excessive collection
    @Test
    void testC02_T05_twoDistinctProviderEventsNoOvercollection() throws Exception {
        String tag = "t05" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L);
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(booking.getBookingId(), "DOC-" + tag);

        SepayCheckoutResponse qrOrder = createSepayOrder(env, booking.getBookingId());

        SepayWebhookPayload p1 = new SepayWebhookPayload();
        p1.setId(950000L + ThreadLocalRandom.current().nextInt(40000));
        p1.setGateway("MBBank");
        p1.setTransactionDate("2026-12-01 22:10:00");
        p1.setAccountNumber("0123456789");
        p1.setTransferType("in");
        p1.setTransferAmount(qrOrder.getAmountVnd());
        p1.setContent(qrOrder.getTransferContent());
        p1.setReferenceCode("FT-T05A-" + tag);

        SepayWebhookPayload p2 = new SepayWebhookPayload();
        p2.setId(p1.getId() + 1);
        p2.setGateway("MBBank");
        p2.setTransactionDate("2026-12-01 22:10:01");
        p2.setAccountNumber("0123456789");
        p2.setTransferType("in");
        p2.setTransferAmount(qrOrder.getAmountVnd());
        p2.setContent(qrOrder.getTransferContent());
        p2.setReferenceCode("FT-T05B-" + tag);

        var ing1 = sepayWebhookIngestionService.ingestEvent(p1);
        var ing2 = sepayWebhookIngestionService.ingestEvent(p2);

        List<Outcome> outcomes = runConcurrently(List.of(
                () -> sepayWebhookIngestionService.postTransaction(ing1.transactionId()),
                () -> sepayWebhookIngestionService.postTransaction(ing2.transactionId())
        ));
        for (Outcome o : outcomes) {
            if (!o.succeeded()) {
                assertFalse(hasSqlState(o.error(), "40P01"), "Deadlock 40P01 detected: " + o.error());
            }
        }

        assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(committedConfirmedTotal(booking.getBookingId())));
        SepayTransaction tx1 = sepayTransactionRepository.findById(ing1.transactionId()).orElseThrow();
        SepayTransaction tx2 = sepayTransactionRepository.findById(ing2.transactionId()).orElseThrow();
        List<SepayTransactionStatus> statuses = List.of(tx1.getStatus(), tx2.getStatus());
        assertEquals(1, statuses.stream().filter(s -> s == SepayTransactionStatus.PROCESSED).count());
        assertEquals(1, statuses.stream().filter(s -> s == SepayTransactionStatus.RECONCILIATION_REQUIRED).count());
    }

    // C02-T06: Duplicate provider event (same sepayId) — event idempotency intact
    @Test
    void testC02_T06_duplicateProviderEventIdempotent() throws Exception {
        String tag = "t06" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L);
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(booking.getBookingId(), "DOC-" + tag);

        SepayCheckoutResponse qrOrder = createSepayOrder(env, booking.getBookingId());
        long sameSepayId = 960000L + ThreadLocalRandom.current().nextInt(99999);

        SepayWebhookPayload p = new SepayWebhookPayload();
        p.setId(sameSepayId);
        p.setGateway("MBBank");
        p.setTransactionDate("2026-12-01 22:15:00");
        p.setAccountNumber("0123456789");
        p.setTransferType("in");
        p.setTransferAmount(qrOrder.getAmountVnd());
        p.setContent(qrOrder.getTransferContent());
        p.setReferenceCode("FT-T06-" + tag);

        var ing1 = sepayWebhookIngestionService.ingestEvent(p);
        var ing2 = sepayWebhookIngestionService.ingestEvent(p);
        assertEquals(ing1.transactionId(), ing2.transactionId());

        runConcurrently(List.of(
                () -> sepayWebhookIngestionService.postTransaction(ing1.transactionId()),
                () -> sepayWebhookIngestionService.postTransaction(ing1.transactionId())
        ));
        assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(committedConfirmedTotal(booking.getBookingId())));
        assertEquals(1, paymentRepository.findForBookingReadOnly(booking.getBookingId()).stream()
                .filter(pay -> pay.getStatus() == PaymentStatus.Confirmed).count());
    }

    // C02-T07: Payment confirmation versus booking cancellation
    @Test
    void testC02_T07_paymentVersusBookingCancellationSerialOrderNoResurrection() throws Exception {
        String tag = "t07" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L);
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(booking.getBookingId(), "DOC-" + tag);

        PaymentResponse cashP = createPendingCash(booking.getBookingId(), BigDecimal.valueOf(10_000_000), "c02-t07-" + tag);
        CasmsPrincipal paxPrincipal = env.passengerPrincipal(rolePermissionRepository);

        List<Outcome> outcomes = runConcurrently(List.of(
                () -> paymentService.confirmManualPayment(cashP.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-T07-" + tag)),
                () -> {
                    BookingCancelRequest req = new BookingCancelRequest();
                    req.setReason("Guest cancelled concurrently");
                    bookingService.cancel(booking.getBookingId(), req, paxPrincipal);
                }
        ));
        for (Outcome o : outcomes) {
            if (!o.succeeded()) {
                assertFalse(hasSqlState(o.error(), "40P01"), "Deadlock 40P01 detected: " + o.error());
            }
        }

        Booking finalBooking = bookingRepository.findById(booking.getBookingId()).orElseThrow();
        Payment finalPayment = paymentRepository.findById(cashP.getPaymentId()).orElseThrow();
        if (finalBooking.getBookingStatus() == BookingStatus.Cancelled) {
            // Either cancelled before payment (payment Pending) OR cancelled after payment (payment Confirmed evidence preserved)
            assertTrue(finalPayment.getStatus() == PaymentStatus.Pending || finalPayment.getStatus() == PaymentStatus.Confirmed);
        } else {
            assertEquals(BookingStatus.Confirmed, finalBooking.getBookingStatus());
            assertEquals(PaymentStatus.Confirmed, finalPayment.getStatus());
        }
    }

    // C02-T08: Payment confirmation versus expiration scheduler
    @Test
    void testC02_T08_paymentVersusExpirationSchedulerNeverOverwritesConfirmed() throws Exception {
        String tag = "t08" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L);
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(booking.getBookingId(), "DOC-" + tag);

        PaymentResponse cashP = createPendingCash(booking.getBookingId(), BigDecimal.valueOf(10_000_000), "c02-t08-" + tag);

        List<Outcome> outcomes = runConcurrently(List.of(
                () -> paymentService.confirmManualPayment(cashP.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-T08-" + tag)),
                () -> bookingService.releaseExpiredHolds()
        ));
        for (Outcome o : outcomes) {
            assertTrue(o.succeeded(), "Unexpected error: " + o.error());
        }
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(booking.getBookingId()).orElseThrow().getBookingStatus());
    }

    // C02-T09: Contract acceptance versus payment posting — consistent booking confirmation, no lost confirmation
    @Test
    void testC02_T09_contractAcceptanceVersusPaymentPostingNoLostConfirmation() throws Exception {
        for (int iter = 0; iter < 5; iter++) {
            String tag = "t09i" + iter + UUID.randomUUID().toString().substring(0, 4);
            Env env = createEnv(tag, 10_000_000L);
            BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
            PaymentResponse cashP = createPendingCash(booking.getBookingId(), BigDecimal.valueOf(10_000_000), "c02-t09-" + tag);
            CasmsPrincipal paxPrincipal = env.passengerPrincipal(rolePermissionRepository);

            List<Outcome> outcomes = runConcurrently(List.of(
                    () -> paymentService.confirmManualPayment(cashP.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-T09-" + tag)),
                    () -> {
                        BookingContractAcceptRequest req = new BookingContractAcceptRequest();
                        req.setDocumentReference("E-SIGN-" + tag);
                        bookingService.acceptContract(booking.getBookingId(), req, paxPrincipal);
                    }
            ));
            for (Outcome o : outcomes) {
                assertTrue(o.succeeded(), "Both contract acceptance and payment posting must succeed on iter " + iter + ": " + o.error());
            }
            assertEquals(BookingStatus.Confirmed, bookingRepository.findById(booking.getBookingId()).orElseThrow().getBookingStatus(),
                    "Booking must be Confirmed when both contract and payment complete concurrently (no lost confirmation)");
        }
    }

    // C02-T10: Reconciliation versus existing payment posting — no duplicate application
    @Test
    void testC02_T10_reconciliationVersusPaymentPostingNoDuplicateApplication() throws Exception {
        String tag = "t10" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L);
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(booking.getBookingId(), "DOC-" + tag);

        PaymentResponse cashP = createPendingCash(booking.getBookingId(), BigDecimal.valueOf(10_000_000), "c02-t10-cash-" + tag);

        SepayWebhookPayload unmatched = new SepayWebhookPayload();
        unmatched.setId(970000L + ThreadLocalRandom.current().nextInt(99999));
        unmatched.setGateway("MBBank");
        unmatched.setTransactionDate("2026-12-01 22:20:00");
        unmatched.setAccountNumber("0123456789");
        unmatched.setTransferType("in");
        unmatched.setTransferAmount(BigDecimal.valueOf(10_000_000));
        unmatched.setContent("UNMATCHED T10 " + tag);
        unmatched.setReferenceCode("FT-T10-" + tag);
        var ingested = sepayWebhookIngestionService.ingestEvent(unmatched);
        sepayWebhookIngestionService.postTransaction(ingested.transactionId());

        SepayReconciliationResolveRequest resolveReq = new SepayReconciliationResolveRequest();
        resolveReq.setAction(SepayReconciliationAction.APPLY_TO_BOOKING);
        resolveReq.setTargetBookingId(booking.getBookingId());
        resolveReq.setReason("Đối chiếu sao kê C02-T10");
        resolveReq.setEvidenceReference("STMT-T10-" + tag);

        List<Outcome> outcomes = runConcurrently(List.of(
                () -> paymentService.confirmManualPayment(cashP.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-T10-" + tag)),
                () -> sepayReconciliationService.resolve(ingested.transactionId(), resolveReq, env.financeUser().getUserId(), env.financeUser().getUsername())
        ));
        for (Outcome o : outcomes) {
            if (!o.succeeded()) {
                assertFalse(hasSqlState(o.error(), "40P01"), "Deadlock 40P01 detected: " + o.error());
            }
        }
        long okCount = outcomes.stream().filter(Outcome::succeeded).count();
        assertEquals(1, okCount, "Exactly one full-amount posting (Cash or Reconciliation) must succeed");
        assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(committedConfirmedTotal(booking.getBookingId())));
    }

    // C02-T11: Different bookings processed concurrently without global lock serialization
    @Test
    void testC02_T11_differentBookingsProcessedIndependently() throws Exception {
        String tag = "t11" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L);
        BookingDetailResponse b1 = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag + "A");
        BookingDetailResponse b2 = createDraftBooking(env, env.balcony2(), PaymentPlan.FULL, tag + "B");
        acceptContractSql(b1.getBookingId(), "DOC-A-" + tag);
        acceptContractSql(b2.getBookingId(), "DOC-B-" + tag);

        PaymentResponse p1 = createPendingCash(b1.getBookingId(), BigDecimal.valueOf(10_000_000), "c02-t11-1-" + tag);
        PaymentResponse p2 = createPendingCash(b2.getBookingId(), BigDecimal.valueOf(10_000_000), "c02-t11-2-" + tag);

        List<Outcome> outcomes = runConcurrently(List.of(
                () -> paymentService.confirmManualPayment(p1.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-A-" + tag)),
                () -> paymentService.confirmManualPayment(p2.getPaymentId(), new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-B-" + tag))
        ));
        assertTrue(outcomes.stream().allMatch(Outcome::succeeded));
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(b1.getBookingId()).orElseThrow().getBookingStatus());
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(b2.getBookingId()).orElseThrow().getBookingStatus());
    }

    // C02-T12: Forced downstream failure rolls back all affected financial mutations atomically
    @Test
    void testC02_T12_forcedDownstreamFailureRollsBackAtomically() {
        String tag = "t12" + UUID.randomUUID().toString().substring(0, 5);
        Env env = createEnv(tag, 10_000_000L);
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, tag);
        acceptContractSql(booking.getBookingId(), "DOC-" + tag);
        PaymentResponse cashP = createPendingCash(booking.getBookingId(), BigDecimal.valueOf(10_000_000), "c02-t12-" + tag);

        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThrows(IllegalStateException.class, () -> tt.executeWithoutResult(status -> {
            paymentService.confirmManualPayment(
                    cashP.getPaymentId(),
                    new PaymentConfirmRequest(BigDecimal.valueOf(10_000_000), "RCPT-RB-" + tag));
            throw new IllegalStateException("Simulated downstream failure after confirm");
        }));

        Payment persisted = paymentRepository.findById(cashP.getPaymentId()).orElseThrow();
        assertEquals(PaymentStatus.Pending, persisted.getStatus(), "Payment status must roll back to Pending");
        assertNull(persisted.getConfirmedAmount());
        assertEquals(BookingStatus.Draft, bookingRepository.findById(booking.getBookingId()).orElseThrow().getBookingStatus(),
                "Booking status must roll back to Draft");
    }
}
