package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.casms.cruisepackage.service.CruisePackageCabinMappingService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.PassengerDocumentType;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.request.SepayCheckoutRequest;
import com.casms.payment.dto.request.SepayReconciliationResolveRequest;
import com.casms.payment.dto.request.SepayWebhookPayload;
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
import com.casms.payment.repository.SepayReconciliationAuditRepository;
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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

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
 * MF3-C01 live PostgreSQL + MockMvc integration tests (C01-T01 through C01-T15)
 * verifying manual payment confirmation & provider trust boundary.
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "casms.payment.sepay.enabled=true",
            "casms.payment.sepay.api-key=c01-test-sepay-secret",
            "casms.payment.sepay.account-number=0123456789",
            "casms.payment.sepay.bank-name=MBBank",
            "casms.payment.sepay.account-name=CASMS TEST"
        })
class ManualPaymentTrustBoundaryPostgresIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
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
    @Autowired private SepayReconciliationAuditRepository sepayAuditRepository;
    @Autowired private JdbcTemplate jdbc;

    private record Env(
            Cruise cruise,
            Cabin balcony1,
            Cabin balcony2,
            User financeUser,
            User bookingAgentUser,
            User passengerUser,
            UUID offerId,
            UUID priceRevisionId) {
        Authentication financeAuth(RolePermissionRepository repo) {
            var p = new CasmsPrincipal(financeUser, repo);
            return new UsernamePasswordAuthenticationToken(p, null, p.getAuthorities());
        }

        Authentication agentAuth(RolePermissionRepository repo) {
            var p = new CasmsPrincipal(bookingAgentUser, repo);
            return new UsernamePasswordAuthenticationToken(p, null, p.getAuthorities());
        }

        Authentication passengerAuth(RolePermissionRepository repo) {
            var p = new CasmsPrincipal(passengerUser, repo);
            return new UsernamePasswordAuthenticationToken(p, null, p.getAuthorities());
        }
    }

    private Env createEnv(String tag) {
        Ship ship = new Ship();
        ship.setShipCode("C01-" + tag);
        ship.setShipName("C01 Ship " + tag);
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
                        "MF3C01-" + UUID.randomUUID(),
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

        Cabin balcony1 = saveCabin(ship, deck, "C401", CabinType.BALCONY, 4);
        Cabin balcony2 = saveCabin(ship, deck, "C402", CabinType.BALCONY, 4);

        var ports =
                portRepository.findAll().stream()
                        .filter(
                                p ->
                                        "VN".equalsIgnoreCase(p.getCountryCode())
                                                && p.getTimeZoneId() != null)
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
        cruise.setCruiseCode("CR-C01-" + tag);
        cruise.setCruiseName("MF3-C01 Cruise " + tag);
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
        itinerary.setItineraryName("IT-C01-" + tag);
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

        User finance = createUser("c01_fin_" + tag, EnumSet.of(Role.FINANCE_OFFICER));
        User agent = createUser("c01_agt_" + tag, EnumSet.of(Role.BOOKING_AGENT));
        User passenger = createUser("c01_pax_" + tag, EnumSet.of(Role.PASSENGER));
        User reviewer =
                createUser("c01_ops_" + tag, EnumSet.of(Role.OPERATIONS_MANAGER, Role.CRUISE_MANAGER));
        User submitter = createUser("c01_crm_" + tag, EnumSet.of(Role.CRUISE_MANAGER));

        cruise.setPreparationCoordinator(submitter);
        cruise = cruiseRepository.saveAndFlush(cruise);
        jdbc.update(
                "UPDATE \"Cruise\" SET planned_scope = 'DOMESTIC' WHERE cruise_id = ?",
                cruise.getCruiseId());
        jdbc.update(
                """
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', now()), (?, ?, ?, 'CRUISE_MANAGER', 'ACTIVE', now())
                """,
                UUID.randomUUID(),
                cruise.getCruiseId(),
                agent.getUserId(),
                UUID.randomUUID(),
                cruise.getCruiseId(),
                submitter.getUserId());

        UUID templateId = UUID.randomUUID();
        UUID templateVersionId = UUID.randomUUID();
        UUID logicalCategoryId = UUID.randomUUID();
        UUID mappingId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceRevisionId = UUID.randomUUID();

        jdbc.update(
                """
                INSERT INTO "FarePackageTemplate" (template_id, template_code, created_by, created_at, revision)
                VALUES (?, ?, ?, now(), 1)
                """,
                templateId,
                "TPL-C01-" + tag,
                agent.getUserId());
        jdbc.update(
                """
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony C01', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
                """,
                templateVersionId,
                templateId,
                agent.getUserId(),
                ship.getShipId());
        jdbc.update(
                """
                INSERT INTO "CruisePackageLogicalCategory"
                (logical_category_id, origin_template_id, display_name, source_ship_id, source_cabin_type)
                VALUES (?, ?, 'Balcony', ?, 'BALCONY')
                """,
                logicalCategoryId,
                templateId,
                ship.getShipId());
        jdbc.update(
                """
                INSERT INTO "CruisePackageVersionCategory" (logical_category_id, template_version_id)
                VALUES (?, ?)
                """,
                logicalCategoryId,
                templateVersionId);

        String fp = cabinMappingService.structureFingerprint(ship.getShipId());
        jdbc.update(
                """
                INSERT INTO "ShipCruisePackageCabinMapping"
                (mapping_id, ship_id, mapping_revision, structure_fingerprint, confirmed_by, confirmed_at)
                VALUES (?, ?, 1, ?, ?, ?)
                """,
                mappingId,
                ship.getShipId(),
                fp,
                agent.getUserId(),
                Timestamp.from(Instant.now()));
        for (UUID cid : List.of(balcony1.getCabinId(), balcony2.getCabinId())) {
            jdbc.update(
                    """
                    INSERT INTO "ShipCruisePackageCabinMappingItem"
                    (mapping_id, logical_category_id, cabin_id, cabin_id_snapshot)
                    VALUES (?, ?, ?, ?)
                    """,
                    mappingId,
                    logicalCategoryId,
                    cid,
                    cid);
        }
        jdbc.update(
                """
                INSERT INTO "DepartureFarePackage"
                (offer_id, cruise_id, template_version_id, ship_id, logical_category, logical_category_id, proposed_cabin_type, commercial_revision, sale_enabled, sale_requested, sales_start, sales_end, status, published_at, published_by, revision, created_at, created_by)
                VALUES (?, ?, ?, ?, 'BALCONY', ?, 'BALCONY', 1, true, true, now() - interval '1 day', now() + interval '5 day', 'PUBLISHED', now(), ?, 1, now(), ?)
                """,
                offerId,
                cruise.getCruiseId(),
                templateVersionId,
                ship.getShipId(),
                logicalCategoryId,
                agent.getUserId(),
                agent.getUserId());
        jdbc.update(
                """
                INSERT INTO "DepartureFarePackagePrice"
                (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                """,
                priceRevisionId,
                offerId,
                templateVersionId,
                agent.getUserId());
        jdbc.update(
                """
                INSERT INTO "CruisePlanPackageSelection" (cruise_id, revision, changed_by) VALUES (?, 1, ?)
                """,
                cruise.getCruiseId(),
                agent.getUserId());
        jdbc.update(
                """
                INSERT INTO "CruisePlanPackageSelectionItem"
                (cruise_id, offer_id, price_revision_id, template_version_id, offer_revision, commercial_revision)
                VALUES (?, ?, ?, ?, 1, 1)
                """,
                cruise.getCruiseId(),
                offerId,
                priceRevisionId,
                templateVersionId);

        var terms =
                new DepartureSaleTermsService.Terms(
                        new DepartureSaleTermsService.Charge(
                                DepartureSaleTermsService.Applicability.NOT_APPLICABLE,
                                null,
                                "Exempt",
                                "EV"),
                        new DepartureSaleTermsService.Charge(
                                DepartureSaleTermsService.Applicability.APPLICABLE,
                                BigDecimal.valueOf(500_000),
                                null,
                                "EV"));
        var savedTerms =
                departureSaleTermsService.save(
                        cruise.getCruiseId(),
                        new DepartureSaleTermsService.Write(0L, terms),
                        agent.getUserId());
        var subTerms =
                departureSaleTermsService.review(
                        cruise.getCruiseId(),
                        "submit",
                        new DepartureSaleTermsService.Review(savedTerms.revision(), null),
                        agent.getUserId());
        departureSaleTermsService.review(
                cruise.getCruiseId(),
                "approve",
                new DepartureSaleTermsService.Review(subTerms.revision(), null),
                reviewer.getUserId());

        CasmsPrincipal submitterPrincipal = new CasmsPrincipal(submitter, rolePermissionRepository);
        CasmsPrincipal reviewerPrincipal = new CasmsPrincipal(reviewer, rolePermissionRepository);
        try {
            SecurityContextHolder.getContext()
                    .setAuthentication(
                            new UsernamePasswordAuthenticationToken(
                                    submitterPrincipal, null, submitterPrincipal.getAuthorities()));
            var prep = preparationService.getPreparationDashboard(cruise.getCruiseId());
            Map<String, Long> prepRevs = new LinkedHashMap<>();
            for (var sec : prep.getSections()) {
                prepRevs.put(
                        sec.getSectionCode(), sec.getRevision() == null ? 0L : sec.getRevision());
            }
            var draftView = mainflowService.get(cruise.getCruiseId());
            var submittedView =
                    mainflowService.transition(
                            cruise.getCruiseId(),
                            "SUBMIT",
                            new CruiseMainflowService.Action(
                                    draftView.revision(),
                                    null,
                                    draftView.fingerprint(),
                                    "C01 prep",
                                    prepRevs,
                                    null,
                                    null),
                            submitter.getUserId());
            SecurityContextHolder.getContext()
                    .setAuthentication(
                            new UsernamePasswordAuthenticationToken(
                                    reviewerPrincipal, null, reviewerPrincipal.getAuthorities()));
            var approvedView =
                    mainflowService.transition(
                            cruise.getCruiseId(),
                            "APPROVE",
                            new CruiseMainflowService.Action(
                                    submittedView.revision(), null, submittedView.fingerprint()),
                            reviewer.getUserId());
            var readyView =
                    mainflowService.setReady(
                            cruise.getCruiseId(),
                            new CruiseMainflowService.Action(
                                    approvedView.revision(), null, approvedView.fingerprint()),
                            reviewer.getUserId());
            assertEquals("READY", readyView.readyStatus());
        } finally {
            SecurityContextHolder.clearContext();
        }

        return new Env(
                cruise, balcony1, balcony2, finance, agent, passenger, offerId, priceRevisionId);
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

    private BookingDetailResponse createDraftBooking(
            Env env, Cabin cabin, PaymentPlan plan, String paxSuffix) {
        CasmsPrincipal paxPrincipal =
                new CasmsPrincipal(env.passengerUser(), rolePermissionRepository);
        BookingQuoteRequest qReq =
                BookingQuoteRequest.builder()
                        .cruiseId(env.cruise().getCruiseId())
                        .currency("VND")
                        .paymentPlan(plan)
                        .passengers(
                                List.of(
                                        PassengerQuoteItem.builder()
                                                .cabinId(cabin.getCabinId())
                                                .farePackageOfferId(env.offerId())
                                                .farePackagePriceRevisionId(env.priceRevisionId())
                                                .cabinSelectionMode(
                                                        CabinSelectionMode.PHYSICAL_CABIN)
                                                .cabinGroupKey("G1-" + paxSuffix)
                                                .build()))
                        .build();

        BookingQuoteResponse quote = bookingService.createQuote(qReq, paxPrincipal);

        var pItem = new PassengerBookingItemRequest();
        pItem.setFullName("Guest " + paxSuffix);
        pItem.setDateOfBirth(LocalDate.of(1992, 5, 10));
        pItem.setNationality("VNM");
        pItem.setDocumentType(PassengerDocumentType.Passport);
        pItem.setDocumentNumber("PC" + paxSuffix);
        pItem.setEmail("guest_" + paxSuffix + "@casms.test");
        pItem.setPhoneNumber("+84901234567");
        pItem.setCabinId(cabin.getCabinId());
        pItem.setFarePackageOfferId(env.offerId());
        pItem.setFarePackagePriceRevisionId(env.priceRevisionId());
        pItem.setCabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN);
        pItem.setCabinGroupKey("G1-" + paxSuffix);

        var bReq = new BookingCreateRequest();
        bReq.setCruiseId(env.cruise().getCruiseId());
        bReq.setCurrency("VND");
        bReq.setPaymentPlan(plan);
        bReq.setQuoteId(quote.getQuoteId());
        bReq.setPassengers(List.of(pItem));
        bReq.setBookForOthers(true);

        return bookingService.createBooking(bReq, paxPrincipal);
    }

    private void acceptContract(UUID bookingId, String docRef) {
        jdbc.update(
                """
                UPDATE "BookingContract"
                SET status = 'Accepted', document_reference = ?, accepted_at = now()
                WHERE booking_id = ?
                """,
                docRef,
                bookingId);
    }

    private SepayCheckoutResponse createSepayOrder(Env env, UUID bookingId) {
        SepayCheckoutRequest req = new SepayCheckoutRequest();
        req.setBookingId(bookingId);
        req.setPaymentType(PaymentType.FULL);
        req.setIdempotencyKey("c01-sepay-" + UUID.randomUUID());
        return sepayService.createCheckout(req, env.passengerUser().getUserId(), false);
    }

    private UUID extractPaymentId(MvcResult result) throws Exception {
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return UUID.fromString(root.path("data").path("paymentId").asText());
    }

    // C01-T01: Finance creates Pending Cash payment
    @Test
    void testC01_T01_financeCreatesPendingCashPayment() throws Exception {
        Env env = createEnv("t01" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T01");

        String body =
                objectMapper.writeValueAsString(
                        Map.of(
                                "bookingId", booking.getBookingId(),
                                "requestedAmount", booking.getAgreedFareAmount(),
                                "currency", "VND",
                                "paymentMethod", "Cash",
                                "idempotencyKey", "c01-t01-" + UUID.randomUUID()));

        MvcResult res =
                mockMvc.perform(
                                post("/payment/process")
                                        .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.status").value("Pending"))
                        .andExpect(jsonPath("$.data.paymentMethod").value("Cash"))
                        .andExpect(jsonPath("$.data.operationType").value("Collect"))
                        .andReturn();

        UUID paymentId = extractPaymentId(res);
        Payment persisted = paymentRepository.findById(paymentId).orElseThrow();
        assertEquals(PaymentStatus.Pending, persisted.getStatus());
        assertEquals(PaymentMethod.Cash, persisted.getPaymentMethod());
        assertEquals(PaymentOperationType.Collect, persisted.getOperationType());
    }

    // C01-T02: Finance confirms Pending Cash payment with valid unique receipt reference
    @Test
    void testC01_T02_financeConfirmsPendingCashPaymentWithUniqueReceipt() throws Exception {
        Env env = createEnv("t02" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T02");
        acceptContract(booking.getBookingId(), "DOC-C01-T02");

        String createBody =
                objectMapper.writeValueAsString(
                        Map.of(
                                "bookingId", booking.getBookingId(),
                                "requestedAmount", booking.getAgreedFareAmount(),
                                "currency", "VND",
                                "paymentMethod", "Cash",
                                "idempotencyKey", "c01-t02-" + UUID.randomUUID()));
        UUID paymentId =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(createBody))
                                .andExpect(status().isCreated())
                                .andReturn());

        String receipt = "RCPT-C01-T02-" + UUID.randomUUID().toString().substring(0, 6);
        String confirmBody =
                objectMapper.writeValueAsString(
                        Map.of(
                                "confirmedAmount", booking.getAgreedFareAmount(),
                                "processorReference", receipt));

        mockMvc.perform(
                        post("/payment/{id}/confirm", paymentId)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(confirmBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Confirmed"))
                .andExpect(jsonPath("$.data.internalReceiptReference").value(receipt));

        Payment persisted = paymentRepository.findById(paymentId).orElseThrow();
        assertEquals(PaymentStatus.Confirmed, persisted.getStatus());
        assertEquals(receipt, persisted.getInternalReceiptReference());
        Booking reloaded = bookingRepository.findById(booking.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Confirmed, reloaded.getBookingStatus());
    }

    // C01-T03: Finance confirms Pending Cash payment with duplicate receipt reference -> rejected
    @Test
    void testC01_T03_duplicateCashReceiptReferenceRejected() throws Exception {
        Env env = createEnv("t03" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse b1 = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T03A");
        BookingDetailResponse b2 = createDraftBooking(env, env.balcony2(), PaymentPlan.FULL, "T03B");

        UUID p1 =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", b1.getBookingId(),
                                                                        "requestedAmount", b1.getAgreedFareAmount(),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "Cash",
                                                                        "idempotencyKey", "c01-t03a-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());
        UUID p2 =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", b2.getBookingId(),
                                                                        "requestedAmount", b2.getAgreedFareAmount(),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "Cash",
                                                                        "idempotencyKey", "c01-t03b-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());

        String sharedReceipt = "RCPT-DUP-" + UUID.randomUUID().toString().substring(0, 6);
        mockMvc.perform(
                        post("/payment/{id}/confirm", p1)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", b1.getAgreedFareAmount(),
                                                        "processorReference", sharedReceipt))))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/payment/{id}/confirm", p2)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", b2.getAgreedFareAmount(),
                                                        "processorReference", sharedReceipt))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_PAYMENT_REFERENCE"));

        assertEquals(PaymentStatus.Pending, paymentRepository.findById(p2).orElseThrow().getStatus());
    }

    // C01-T04: Finance attempts POST /payment/{id}/confirm (and /fail) on Pending Sepay payment -> REJECTED
    @Test
    void testC01_T04_financeManualConfirmAndFailOnPendingSepayPaymentRejected() throws Exception {
        Env env = createEnv("t04" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T04");
        acceptContract(booking.getBookingId(), "DOC-C01-T04");

        SepayCheckoutResponse checkout = createSepayOrder(env, booking.getBookingId());
        UUID sepayPaymentId = checkout.getPaymentId();

        mockMvc.perform(
                        post("/payment/{id}/confirm", sepayPaymentId)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", booking.getAgreedFareAmount(),
                                                        "processorReference", "FORGED-BANK-REF-001"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MANUAL_PAYMENT_METHOD_NOT_ALLOWED"));

        // Also manual fail on provider-managed Sepay payment must be rejected
        mockMvc.perform(
                        post("/payment/{id}/fail", sepayPaymentId)
                                .param("reason", "Manual override")
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MANUAL_PAYMENT_METHOD_NOT_ALLOWED"));

        Payment persisted = paymentRepository.findById(sepayPaymentId).orElseThrow();
        assertEquals(PaymentStatus.Pending, persisted.getStatus());
        assertNull(persisted.getConfirmedAmount());
        assertNull(persisted.getProcessorReference());
        assertEquals(
                BookingStatus.Draft,
                bookingRepository.findById(booking.getBookingId()).orElseThrow().getBookingStatus());
    }

    // C01-T05: Finance attempts POST /payment/process with Sepay, CreditCard, or TokenizedCard -> REJECTED
    @Test
    void testC01_T05_financeManualCreateWithProviderMethodsRejected() throws Exception {
        Env env = createEnv("t05" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T05");

        for (String method : List.of("Sepay", "CreditCard", "TokenizedCard")) {
            mockMvc.perform(
                            post("/payment/process")
                                    .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            objectMapper.writeValueAsString(
                                                    Map.of(
                                                            "bookingId", booking.getBookingId(),
                                                            "requestedAmount", booking.getAgreedFareAmount(),
                                                            "currency", "VND",
                                                            "paymentMethod", method,
                                                            "idempotencyKey", "c01-t05-" + method + "-" + UUID.randomUUID()))))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("MANUAL_PAYMENT_METHOD_NOT_ALLOWED"));
        }

        assertTrue(
                paymentRepository.findByBooking_BookingId(booking.getBookingId()).isEmpty(),
                "No Payment record should be persisted for rejected provider methods");
    }

    // C01-T06: GatewaySandbox allowed in non-prod when enabled, blocked when sandbox disabled
    @Test
    void testC01_T06_gatewaySandboxPolicyEnforced() throws Exception {
        Env env = createEnv("t06" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T06");

        // Enabled in non-prod test profile -> succeeds
        UUID sandboxPaymentId =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", booking.getBookingId(),
                                                                        "requestedAmount", BigDecimal.valueOf(1_000_000),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "GatewaySandbox",
                                                                        "idempotencyKey", "c01-t06-ok-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());

        // Disable sandbox -> both confirm and create must be rejected
        try {
            ReflectionTestUtils.setField(paymentService, "sandboxEnabled", false);

            mockMvc.perform(
                            post("/payment/{id}/confirm", sandboxPaymentId)
                                    .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            objectMapper.writeValueAsString(
                                                    Map.of(
                                                            "confirmedAmount", BigDecimal.valueOf(1_000_000),
                                                            "processorReference", "SBX-BLOCKED-1"))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PAYMENT_SANDBOX_DISABLED"));

            mockMvc.perform(
                            post("/payment/process")
                                    .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            objectMapper.writeValueAsString(
                                                    Map.of(
                                                            "bookingId", booking.getBookingId(),
                                                            "requestedAmount", BigDecimal.valueOf(1_000_000),
                                                            "currency", "VND",
                                                            "paymentMethod", "GatewaySandbox",
                                                            "idempotencyKey", "c01-t06-no-" + UUID.randomUUID()))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PAYMENT_SANDBOX_DISABLED"));
        } finally {
            ReflectionTestUtils.setField(paymentService, "sandboxEnabled", true);
        }

        // Re-enabled -> confirm succeeds
        mockMvc.perform(
                        post("/payment/{id}/confirm", sandboxPaymentId)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", BigDecimal.valueOf(1_000_000),
                                                        "processorReference", "SBX-OK-" + UUID.randomUUID().toString().substring(0, 6)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Confirmed"));
    }

    // C01-T07: Passenger calls POST /payment/process, /confirm, /fail -> rejected 403
    @Test
    void testC01_T07_passengerCannotCallManualPaymentEndpoints() throws Exception {
        Env env = createEnv("t07" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T07");

        // Finance creates a Pending Cash payment first
        UUID cashId =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", booking.getBookingId(),
                                                                        "requestedAmount", booking.getAgreedFareAmount(),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "Cash",
                                                                        "idempotencyKey", "c01-t07-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());

        Authentication paxAuth = env.passengerAuth(rolePermissionRepository);

        mockMvc.perform(
                        post("/payment/process")
                                .with(csrf()).with(authentication(paxAuth))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "bookingId", booking.getBookingId(),
                                                        "requestedAmount", booking.getAgreedFareAmount(),
                                                        "currency", "VND",
                                                        "paymentMethod", "Cash",
                                                        "idempotencyKey", "c01-t07-pax-" + UUID.randomUUID()))))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        post("/payment/{id}/confirm", cashId)
                                .with(csrf()).with(authentication(paxAuth))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", booking.getAgreedFareAmount(),
                                                        "processorReference", "PAX-FORGED"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/payment/{id}/fail", cashId).with(csrf()).with(authentication(paxAuth)))
                .andExpect(status().isForbidden());

        assertEquals(PaymentStatus.Pending, paymentRepository.findById(cashId).orElseThrow().getStatus());
    }

    // C01-T08: Booking Agent (without PAYMENT_PROCESS) calls manual payment endpoints -> rejected 403
    @Test
    void testC01_T08_bookingAgentCannotCallManualPaymentEndpoints() throws Exception {
        Env env = createEnv("t08" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T08");

        UUID cashId =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", booking.getBookingId(),
                                                                        "requestedAmount", booking.getAgreedFareAmount(),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "Cash",
                                                                        "idempotencyKey", "c01-t08-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());

        Authentication agentAuth = env.agentAuth(rolePermissionRepository);

        mockMvc.perform(
                        post("/payment/process")
                                .with(csrf()).with(authentication(agentAuth))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "bookingId", booking.getBookingId(),
                                                        "requestedAmount", booking.getAgreedFareAmount(),
                                                        "currency", "VND",
                                                        "paymentMethod", "Cash",
                                                        "idempotencyKey", "c01-t08-agt-" + UUID.randomUUID()))))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        post("/payment/{id}/confirm", cashId)
                                .with(csrf()).with(authentication(agentAuth))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", booking.getAgreedFareAmount(),
                                                        "processorReference", "AGT-FORGED"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/payment/{id}/fail", cashId).with(csrf()).with(authentication(agentAuth)))
                .andExpect(status().isForbidden());

        assertEquals(PaymentStatus.Pending, paymentRepository.findById(cashId).orElseThrow().getStatus());
    }

    // C01-T09: Confirmed payment cannot be overwritten through repeated manual request
    @Test
    void testC01_T09_confirmedPaymentCannotBeOverwrittenByRepeatedManualRequest() throws Exception {
        Env env = createEnv("t09" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T09");

        UUID cashId =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", booking.getBookingId(),
                                                                        "requestedAmount", booking.getAgreedFareAmount(),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "Cash",
                                                                        "idempotencyKey", "c01-t09-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());

        String originalReceipt = "RCPT-ORIG-" + UUID.randomUUID().toString().substring(0, 6);
        mockMvc.perform(
                        post("/payment/{id}/confirm", cashId)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", booking.getAgreedFareAmount(),
                                                        "processorReference", originalReceipt))))
                .andExpect(status().isOk());

        // Attempt overwrite with different receipt/amount -> rejected 409 and original fields preserved
        mockMvc.perform(
                        post("/payment/{id}/confirm", cashId)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", BigDecimal.valueOf(1000),
                                                        "processorReference", "RCPT-OVERWRITE"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_ALREADY_CONFIRMED"));

        Payment persisted = paymentRepository.findById(cashId).orElseThrow();
        assertEquals(originalReceipt, persisted.getInternalReceiptReference());
        assertEquals(0, booking.getAgreedFareAmount().compareTo(persisted.getConfirmedAmount()));
    }

    // C01-T10: Valid authenticated SePay webhook confirms Pending Sepay payment through trusted internal path
    @Test
    void testC01_T10_validAuthenticatedSepayWebhookConfirmsPendingSepayPayment() throws Exception {
        Env env = createEnv("t10" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T10");
        acceptContract(booking.getBookingId(), "DOC-C01-T10");

        SepayCheckoutResponse checkout = createSepayOrder(env, booking.getBookingId());

        long sepayId = 810000L + ThreadLocalRandom.current().nextInt(99999);
        String webhookBody =
                objectMapper.writeValueAsString(
                        Map.of(
                                "id", sepayId,
                                "gateway", "MBBank",
                                "transactionDate", "2026-12-01 21:00:00",
                                "accountNumber", "0123456789",
                                "transferType", "in",
                                "transferAmount", checkout.getAmountVnd(),
                                "content", checkout.getTransferContent(),
                                "referenceCode", "FT-C01-T10-" + sepayId));

        mockMvc.perform(
                        post("/payment/sepay/webhook")
                                .header("Authorization", "Apikey c01-test-sepay-secret")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(webhookBody))
                .andExpect(status().isOk());

        Payment persisted = paymentRepository.findById(checkout.getPaymentId()).orElseThrow();
        assertEquals(PaymentStatus.Confirmed, persisted.getStatus());
        assertEquals(0, checkout.getAmountVnd().compareTo(persisted.getConfirmedAmount()));
        Booking reloaded = bookingRepository.findById(booking.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Confirmed, reloaded.getBookingStatus());
    }

    // C01-T11: Invalid/unauthenticated SePay webhook rejected; Pending Sepay payment unchanged
    @Test
    void testC01_T11_unauthenticatedSepayWebhookRejected() throws Exception {
        Env env = createEnv("t11" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T11");
        SepayCheckoutResponse checkout = createSepayOrder(env, booking.getBookingId());

        long sepayId = 820000L + ThreadLocalRandom.current().nextInt(99999);
        String webhookBody =
                objectMapper.writeValueAsString(
                        Map.of(
                                "id", sepayId,
                                "gateway", "MBBank",
                                "transactionDate", "2026-12-01 21:05:00",
                                "accountNumber", "0123456789",
                                "transferType", "in",
                                "transferAmount", checkout.getAmountVnd(),
                                "content", checkout.getTransferContent(),
                                "referenceCode", "FT-C01-T11-" + sepayId));

        mockMvc.perform(
                        post("/payment/sepay/webhook")
                                .header("Authorization", "Apikey WRONG-SECRET")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(webhookBody))
                .andExpect(status().isUnauthorized());

        Payment persisted = paymentRepository.findById(checkout.getPaymentId()).orElseThrow();
        assertEquals(PaymentStatus.Pending, persisted.getStatus());
        assertNull(persisted.getConfirmedAmount());
    }

    // C01-T12: Finance reconciliation posts RECONCILIATION_REQUIRED SePay transaction via trusted path
    @Test
    void testC01_T12_financeReconciliationPostsExceptionSepayTransaction() {
        Env env = createEnv("t12" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T12");
        acceptContract(booking.getBookingId(), "DOC-C01-T12");

        // Ingest an unmatched/underpaid transfer -> enters RECONCILIATION_REQUIRED / UNMATCHED
        SepayWebhookPayload payload = new SepayWebhookPayload();
        payload.setId(830000L + ThreadLocalRandom.current().nextInt(99999));
        payload.setGateway("MBBank");
        payload.setTransactionDate("2026-12-01 21:10:00");
        payload.setAccountNumber("0123456789");
        payload.setTransferType("in");
        payload.setTransferAmount(booking.getAgreedFareAmount());
        payload.setContent("UNMATCHED BANK TRANSFER NO CODE");
        payload.setReferenceCode("FT-C01-T12-" + payload.getId());

        var ingested = sepayWebhookIngestionService.ingestEvent(payload);
        sepayWebhookIngestionService.postTransaction(ingested.transactionId());

        SepayTransaction before =
                sepayTransactionRepository.findById(ingested.transactionId()).orElseThrow();
        assertEquals(SepayReconciliationStatus.PENDING_REVIEW, before.getReconciliationStatus());

        SepayReconciliationResolveRequest resolveReq = new SepayReconciliationResolveRequest();
        resolveReq.setAction(SepayReconciliationAction.APPLY_TO_BOOKING);
        resolveReq.setTargetBookingId(booking.getBookingId());
        resolveReq.setReason("Đối chiếu sao kê ngân hàng khớp khách hàng");
        resolveReq.setEvidenceReference("STMT-C01-T12-" + payload.getId());

        sepayReconciliationService.resolve(
                ingested.transactionId(),
                resolveReq,
                env.financeUser().getUserId(),
                env.financeUser().getUsername());

        SepayTransaction after =
                sepayTransactionRepository.findById(ingested.transactionId()).orElseThrow();
        assertEquals(SepayTransactionStatus.PROCESSED, after.getStatus());
        assertEquals(SepayReconciliationStatus.RESOLVED, after.getReconciliationStatus());
        assertNotNull(after.getPayment());

        Payment posted = paymentRepository.findById(after.getPayment().getPaymentId()).orElseThrow();
        assertEquals(PaymentStatus.Confirmed, posted.getStatus());
        assertEquals("SEPAY_VIETQR_RECONCILED", posted.getProvider());
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(booking.getBookingId()).orElseThrow().getBookingStatus());
        assertFalse(sepayAuditRepository.findBySepayTransactionIdOrderByCreatedAtAsc(ingested.transactionId()).isEmpty());
    }

    // C01-T13: Rejected manual confirmation leaves payment, installment, and booking state completely unchanged
    @Test
    void testC01_T13_rejectedManualConfirmationLeavesStateCompletelyUnchanged() throws Exception {
        Env env = createEnv("t13" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T13");
        SepayCheckoutResponse checkout = createSepayOrder(env, booking.getBookingId());

        var installmentsBefore =
                installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(booking.getBookingId());

        mockMvc.perform(
                        post("/payment/{id}/confirm", checkout.getPaymentId())
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", booking.getAgreedFareAmount(),
                                                        "processorReference", "FORGED-T13"))))
                .andExpect(status().isUnprocessableEntity());

        Payment paymentAfter = paymentRepository.findById(checkout.getPaymentId()).orElseThrow();
        assertEquals(PaymentStatus.Pending, paymentAfter.getStatus());
        assertNull(paymentAfter.getConfirmedAt());
        assertNull(paymentAfter.getConfirmedAmount());
        assertEquals(
                BookingStatus.Draft,
                bookingRepository.findById(booking.getBookingId()).orElseThrow().getBookingStatus());
        var installmentsAfter =
                installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(booking.getBookingId());
        assertEquals(installmentsBefore.size(), installmentsAfter.size());
        for (int i = 0; i < installmentsBefore.size(); i++) {
            assertEquals(installmentsBefore.get(i).getStatus(), installmentsAfter.get(i).getStatus());
        }
    }

    // C01-T14: Manual confirmation on expired Draft hold or Cancelled booking is rejected
    @Test
    void testC01_T14_manualConfirmOnExpiredHoldOrCancelledBookingRejected() throws Exception {
        Env env = createEnv("t14" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse bExpired = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T14A");
        BookingDetailResponse bCancelled = createDraftBooking(env, env.balcony2(), PaymentPlan.FULL, "T14B");

        UUID pExp =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", bExpired.getBookingId(),
                                                                        "requestedAmount", bExpired.getAgreedFareAmount(),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "Cash",
                                                                        "idempotencyKey", "c01-t14a-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());
        UUID pCan =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", bCancelled.getBookingId(),
                                                                        "requestedAmount", bCancelled.getAgreedFareAmount(),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "Cash",
                                                                        "idempotencyKey", "c01-t14b-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());

        jdbc.update(
                "UPDATE \"Booking\" SET hold_expires_at = now() - interval '2 minutes' WHERE booking_id = ?",
                bExpired.getBookingId());
        jdbc.update(
                "UPDATE \"Booking\" SET booking_status = 'Cancelled' WHERE booking_id = ?",
                bCancelled.getBookingId());

        mockMvc.perform(
                        post("/payment/{id}/confirm", pExp)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", bExpired.getAgreedFareAmount(),
                                                        "processorReference", "RCPT-T14-EXP"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BOOKING_HOLD_EXPIRED"));

        mockMvc.perform(
                        post("/payment/{id}/confirm", pCan)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", bCancelled.getAgreedFareAmount(),
                                                        "processorReference", "RCPT-T14-CAN"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BOOKING_CANCELLED"));
    }

    // C01-T15: Manual Cash confirmation still respects contract acceptance prerequisite before Confirmed
    @Test
    void testC01_T15_manualCashConfirmationRespectsContractAcceptancePrerequisite() throws Exception {
        Env env = createEnv("t15" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse booking = createDraftBooking(env, env.balcony1(), PaymentPlan.FULL, "T15");

        UUID cashId =
                extractPaymentId(
                        mockMvc.perform(
                                        post("/payment/process")
                                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "bookingId", booking.getBookingId(),
                                                                        "requestedAmount", booking.getAgreedFareAmount(),
                                                                        "currency", "VND",
                                                                        "paymentMethod", "Cash",
                                                                        "idempotencyKey", "c01-t15-" + UUID.randomUUID()))))
                                .andExpect(status().isCreated())
                                .andReturn());

        mockMvc.perform(
                        post("/payment/{id}/confirm", cashId)
                                .with(csrf()).with(authentication(env.financeAuth(rolePermissionRepository)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "confirmedAmount", booking.getAgreedFareAmount(),
                                                        "processorReference", "RCPT-T15-" + UUID.randomUUID().toString().substring(0, 6)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Confirmed"));

        Booking after = bookingRepository.findById(booking.getBookingId()).orElseThrow();
        assertEquals(
                BookingStatus.Draft,
                after.getBookingStatus(),
                "RG-11: Full Cash payment without Accepted contract must keep booking Draft");
    }
}
