package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.BookingQuoteRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.BookingQuoteResponse;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.service.CruisePackageCabinMappingService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.PassengerDocumentType;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

/**
 * MF3-A02 live PostgreSQL integration tests for Quote & Cabin Group Integrity
 * (private-cabin policy across quote, booking creation, rollback, concurrency, and hold expiry).
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
class FareQuoteAndGroupIntegrityPostgresIntegrationTest {

    @Autowired private BookingService bookingService;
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
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private JdbcTemplate jdbc;

    private record Env(
            Ship ship,
            Ship otherShip,
            Cruise cruise,
            Cabin balcony1,   // cap 4, mapped to BALCONY offer
            Cabin balcony2,   // cap 4, mapped to BALCONY offer
            Cabin suiteCabin, // cap 2, wrong category (SUITE)
            Cabin otherShipCabin, // cap 4, wrong ship
            User agent,
            CasmsPrincipal agentPrincipal,
            UUID offerId,
            UUID priceRevisionId) {}

    private Ship buildShip(String code, String name, int capacity) {
        Ship ship = new Ship();
        ship.setShipCode(code);
        ship.setShipName(name);
        ship.setTotalCapacity(capacity);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new com.casms.ship.dto.request.ShipOperationalProfile(
                null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                "MF3A02-" + UUID.randomUUID(), "Registry",
                LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                null, null, null));
        return shipRepository.saveAndFlush(ship);
    }

    private Env createUnifiedEnv(String tag) {
        Ship ship = buildShip("A02-" + tag, "A02 Ship " + tag, 60);
        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(4);
        deck.setDeckName("Deck 4");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin balcony1 = saveCabin(ship, deck, "B401", CabinType.BALCONY, 4);
        Cabin balcony2 = saveCabin(ship, deck, "B402", CabinType.BALCONY, 4);
        Cabin suiteCabin = saveCabin(ship, deck, "S401", CabinType.SUITE, 2);

        Ship otherShip = buildShip("A02O-" + tag, "A02 Other " + tag, 40);
        Deck otherDeck = new Deck();
        otherDeck.setShip(otherShip);
        otherDeck.setDeckNumber(2);
        otherDeck.setDeckName("Other Deck");
        otherDeck.setServiceLevel(false);
        otherDeck = deckRepository.saveAndFlush(otherDeck);
        Cabin otherShipCabin = saveCabin(otherShip, otherDeck, "OB201", CabinType.BALCONY, 4);

        var ports = portRepository.findAll().stream()
                .filter(p -> "VN".equalsIgnoreCase(p.getCountryCode()) && p.getTimeZoneId() != null)
                .toList();
        if (ports.isEmpty()) {
            ports = portRepository.findAll().stream()
                    .filter(p -> p.getTimeZoneId() != null)
                    .toList();
        }
        assertFalse(ports.isEmpty(), "Seeded ports required");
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
        LocalDate startDate = LocalDate.now(vn).plusDays(30);
        LocalDate endDate = startDate.plusDays(2);
        Instant depInstant = startDate.atTime(9, 0).atZone(vn).toInstant();
        Instant retInstant = endDate.atTime(12, 0).atZone(vn).toInstant();

        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-A02-" + tag);
        cruise.setCruiseName("MF3-A02 Cruise " + tag);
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
        jdbc.update("UPDATE \"Cruise\" SET planned_scope = 'DOMESTIC' WHERE cruise_id = ?", cruise.getCruiseId());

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

        User agent = new User();
        agent.setUsername("a02_agent_" + tag);
        agent.setEmail("a02_agent_" + tag + "@test.local");
        agent.setPasswordHash("hashed");
        agent.setRoles(EnumSet.of(Role.BOOKING_AGENT));
        agent.setStatus(UserStatus.ACTIVE);
        agent = userRepository.saveAndFlush(agent);

        User reviewer = new User();
        reviewer.setUsername("a02_ops_" + tag);
        reviewer.setEmail("a02_ops_" + tag + "@test.local");
        reviewer.setPasswordHash("hashed");
        reviewer.setRoles(EnumSet.of(Role.OPERATIONS_MANAGER, Role.CRUISE_MANAGER));
        reviewer.setStatus(UserStatus.ACTIVE);
        reviewer = userRepository.saveAndFlush(reviewer);

        jdbc.update(
                """
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', now())
                """,
                UUID.randomUUID(), cruise.getCruiseId(), agent.getUserId());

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
                templateId, "TPL-A02-" + tag, agent.getUserId());
        jdbc.update(
                """
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony A02', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
                """,
                templateVersionId, templateId, agent.getUserId(), ship.getShipId());
        jdbc.update(
                """
                INSERT INTO "CruisePackageLogicalCategory"
                (logical_category_id, origin_template_id, display_name, source_ship_id, source_cabin_type)
                VALUES (?, ?, 'Balcony', ?, 'BALCONY')
                """,
                logicalCategoryId, templateId, ship.getShipId());
        jdbc.update(
                """
                INSERT INTO "CruisePackageVersionCategory" (logical_category_id, template_version_id)
                VALUES (?, ?)
                """,
                logicalCategoryId, templateVersionId);

        String fingerprint = cabinMappingService.structureFingerprint(ship.getShipId());
        jdbc.update(
                """
                INSERT INTO "ShipCruisePackageCabinMapping"
                (mapping_id, ship_id, mapping_revision, structure_fingerprint, confirmed_by, confirmed_at)
                VALUES (?, ?, 1, ?, ?, ?)
                """,
                mappingId, ship.getShipId(), fingerprint, agent.getUserId(), Timestamp.from(Instant.now()));
        for (UUID cid : List.of(balcony1.getCabinId(), balcony2.getCabinId())) {
            jdbc.update(
                    """
                    INSERT INTO "ShipCruisePackageCabinMappingItem"
                    (mapping_id, logical_category_id, cabin_id, cabin_id_snapshot)
                    VALUES (?, ?, ?, ?)
                    """,
                    mappingId, logicalCategoryId, cid, cid);
        }

        jdbc.update(
                """
                INSERT INTO "DepartureFarePackage"
                (offer_id, cruise_id, template_version_id, ship_id, logical_category, logical_category_id, proposed_cabin_type, commercial_revision, sale_enabled, sale_requested, sales_start, sales_end, status, published_at, published_by, revision, created_at, created_by)
                VALUES (?, ?, ?, ?, 'BALCONY', ?, 'BALCONY', 1, true, true, now() - interval '1 day', now() + interval '5 day', 'PUBLISHED', now(), ?, 1, now(), ?)
                """,
                offerId, cruise.getCruiseId(), templateVersionId, ship.getShipId(),
                logicalCategoryId, agent.getUserId(), agent.getUserId());
        jdbc.update(
                """
                INSERT INTO "DepartureFarePackagePrice"
                (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                """,
                priceRevisionId, offerId, templateVersionId, agent.getUserId());

        jdbc.update(
                """
                INSERT INTO "CruisePlanPackageSelection" (cruise_id, revision, changed_by)
                VALUES (?, 1, ?)
                """,
                cruise.getCruiseId(), agent.getUserId());
        jdbc.update(
                """
                INSERT INTO "CruisePlanPackageSelectionItem"
                (cruise_id, offer_id, price_revision_id, template_version_id, offer_revision, commercial_revision)
                VALUES (?, ?, ?, ?, 1, 1)
                """,
                cruise.getCruiseId(), offerId, priceRevisionId, templateVersionId);

        var terms = new DepartureSaleTermsService.Terms(
                new DepartureSaleTermsService.Charge(DepartureSaleTermsService.Applicability.NOT_APPLICABLE, null, "Exempt", "EV"),
                new DepartureSaleTermsService.Charge(DepartureSaleTermsService.Applicability.APPLICABLE, BigDecimal.valueOf(500_000), null, "EV"));
        var savedTerms = departureSaleTermsService.save(
                cruise.getCruiseId(), new DepartureSaleTermsService.Write(0L, terms), agent.getUserId());
        var submittedTerms = departureSaleTermsService.review(
                cruise.getCruiseId(), "submit", new DepartureSaleTermsService.Review(savedTerms.revision(), null), agent.getUserId());
        departureSaleTermsService.review(
                cruise.getCruiseId(), "approve", new DepartureSaleTermsService.Review(submittedTerms.revision(), null), reviewer.getUserId());

        User submitter = new User();
        submitter.setUsername("a02_crm_" + tag);
        submitter.setEmail("a02_crm_" + tag + "@test.local");
        submitter.setPasswordHash("hashed");
        submitter.setRoles(EnumSet.of(Role.CRUISE_MANAGER));
        submitter.setStatus(UserStatus.ACTIVE);
        submitter = userRepository.saveAndFlush(submitter);
        cruise.setPreparationCoordinator(submitter);
        cruise = cruiseRepository.saveAndFlush(cruise);
        jdbc.update("UPDATE \"Cruise\" SET planned_scope = 'DOMESTIC' WHERE cruise_id = ?", cruise.getCruiseId());
        jdbc.update(
                """
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'CRUISE_MANAGER', 'ACTIVE', now())
                """,
                UUID.randomUUID(), cruise.getCruiseId(), submitter.getUserId());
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
            assertTrue(draftView.planBlockers().isEmpty(),
                    "Expected no planBlockers before submit, got: " + draftView.planBlockers());
            var submittedView = mainflowService.transition(
                    cruise.getCruiseId(), "SUBMIT",
                    new CruiseMainflowService.Action(
                            draftView.revision(), null, draftView.fingerprint(),
                            "MF3-A02 preparation verified", prepRevs, null, null),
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
            assertEquals("READY", readyView.readyStatus(),
                    "Expected READY status, blockers: " + readyView.readyBlockers());
        } finally {
            SecurityContextHolder.clearContext();
        }

        CasmsPrincipal principal = new CasmsPrincipal(agent, rolePermissionRepository);
        return new Env(ship, otherShip, cruise, balcony1, balcony2, suiteCabin, otherShipCabin,
                agent, principal, offerId, priceRevisionId);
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

    private PassengerQuoteItem physicalQuoteItem(Env env, UUID cabinId, String groupKey) {
        return PassengerQuoteItem.builder()
                .cabinId(cabinId)
                .farePackageOfferId(env.offerId())
                .farePackagePriceRevisionId(env.priceRevisionId())
                .cabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN)
                .cabinGroupKey(groupKey)
                .build();
    }

    private PassengerBookingItemRequest physicalBookingItem(Env env, UUID cabinId, String groupKey, String idx) {
        PassengerBookingItemRequest p = new PassengerBookingItemRequest();
        p.setFullName("Guest " + idx);
        p.setDateOfBirth(LocalDate.of(1992, 4, 15));
        p.setNationality("VNM");
        p.setDocumentType(PassengerDocumentType.Passport);
        p.setDocumentNumber("P" + idx);
        p.setEmail("guest_" + idx + "@test.local");
        p.setPhoneNumber("+84901234567");
        p.setCabinId(cabinId);
        p.setFarePackageOfferId(env.offerId());
        p.setFarePackagePriceRevisionId(env.priceRevisionId());
        p.setCabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN);
        p.setCabinGroupKey(groupKey);
        return p;
    }

    private BookingQuoteRequest quoteRequest(Env env, List<PassengerQuoteItem> items) {
        return BookingQuoteRequest.builder()
                .cruiseId(env.cruise().getCruiseId())
                .currency("VND")
                .paymentPlan(PaymentPlan.FULL)
                .passengers(items)
                .build();
    }

    private BookingCreateRequest bookingRequest(Env env, UUID quoteId, List<PassengerBookingItemRequest> items) {
        BookingCreateRequest req = new BookingCreateRequest();
        req.setCruiseId(env.cruise().getCruiseId());
        req.setCurrency("VND");
        req.setPaymentPlan(PaymentPlan.FULL);
        req.setQuoteId(quoteId);
        req.setPassengers(items);
        req.setBookForOthers(true);
        return req;
    }

    // 1. Two different groupKeys selecting the same physical cabin must fail
    @Test
    void test1_twoDifferentGroupKeysSelectingSamePhysicalCabinRejected() {
        Env env = createUnifiedEnv("T1" + UUID.randomUUID().toString().substring(0, 6));
        BookingQuoteRequest req = quoteRequest(env, List.of(
                physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-A"),
                physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-B")));

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> bookingService.createQuote(req, env.agentPrincipal()));
        assertEquals("QUOTE_SELECTION_MISMATCH", ex.getCode());
    }

    // 2. Same groupKey selecting two different cabins must fail
    @Test
    void test2_sameGroupKeySelectingTwoDifferentCabinsRejected() {
        Env env = createUnifiedEnv("T2" + UUID.randomUUID().toString().substring(0, 6));
        BookingQuoteRequest req = quoteRequest(env, List.of(
                physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-A"),
                physicalQuoteItem(env, env.balcony2().getCabinId(), "grp-A")));

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> bookingService.createQuote(req, env.agentPrincipal()));
        assertEquals("QUOTE_SELECTION_MISMATCH", ex.getCode());
    }

    // 3. One group exceeding cabin capacity must fail
    @Test
    void test3_groupExceedingCabinCapacityRejected() {
        Env env = createUnifiedEnv("T3" + UUID.randomUUID().toString().substring(0, 6));
        List<PassengerQuoteItem> fiveGuests = List.of(
                physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-big"),
                physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-big"),
                physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-big"),
                physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-big"),
                physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-big"));

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> bookingService.createQuote(quoteRequest(env, fiveGuests), env.agentPrincipal()));
        assertEquals("CABIN_OVERCAPACITY", ex.getCode());
    }

    // 4. Mapping wrong ship or wrong cabin category must fail
    @Test
    void test4_wrongShipOrWrongCabinCategoryRejected() {
        Env env = createUnifiedEnv("T4" + UUID.randomUUID().toString().substring(0, 6));

        BusinessException wrongShip = assertThrows(
                BusinessException.class,
                () -> bookingService.createQuote(
                        quoteRequest(env, List.of(physicalQuoteItem(env, env.otherShipCabin().getCabinId(), "grp-1"))),
                        env.agentPrincipal()));
        assertEquals("CABIN_SHIP_MISMATCH", wrongShip.getCode());

        BusinessException wrongCategory = assertThrows(
                BusinessException.class,
                () -> bookingService.createQuote(
                        quoteRequest(env, List.of(physicalQuoteItem(env, env.suiteCabin().getCabinId(), "grp-2"))),
                        env.agentPrincipal()));
        assertEquals("FARE_CABIN_MAPPING_MISMATCH", wrongCategory.getCode());
    }

    // 5. Valid quote, inventory changes before booking creation -> fails & rolls back with 0 partial rows
    @Test
    void test5_validQuoteThenInventoryTakenBeforeBookingFailsAndRollsBack() {
        Env env = createUnifiedEnv("T5" + UUID.randomUUID().toString().substring(0, 6));

        // Both customers obtain valid quotes for the same 4-bed cabin (2 guests each)
        BookingQuoteResponse quote1 = bookingService.createQuote(
                quoteRequest(env, List.of(
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-1"),
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-1"))),
                env.agentPrincipal());
        BookingQuoteResponse quote2 = bookingService.createQuote(
                quoteRequest(env, List.of(
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-2"),
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-2"))),
                env.agentPrincipal());

        // Booking 1 succeeds and consumes cabin balcony1 (private cabin)
        BookingDetailResponse b1 = bookingService.createBooking(
                bookingRequest(env, quote1.getQuoteId(), List.of(
                        physicalBookingItem(env, env.balcony1().getCabinId(), "grp-1", "T5A1"),
                        physicalBookingItem(env, env.balcony1().getCabinId(), "grp-1", "T5A2"))),
                env.agentPrincipal());
        assertNotNull(b1.getBookingId());

        long bookingsBefore = bookingRepository.findAll().stream()
                .filter(b -> b.getCruise().getCruiseId().equals(env.cruise().getCruiseId())).count();
        long assignmentsBefore = cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                env.balcony1().getCabinId(), env.cruise().getCruiseId());
        assertEquals(1L, bookingsBefore);
        assertEquals(2L, assignmentsBefore);

        // Booking 2 must fail because balcony1 is already occupied by an independent fare group (even though 2 beds remain!)
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> bookingService.createBooking(
                        bookingRequest(env, quote2.getQuoteId(), List.of(
                                physicalBookingItem(env, env.balcony1().getCabinId(), "grp-2", "T5B1"),
                                physicalBookingItem(env, env.balcony1().getCabinId(), "grp-2", "T5B2"))),
                        env.agentPrincipal()));
        assertTrue(Set.of("CABIN_OVERCAPACITY", "FARE_CABIN_INVENTORY_EXHAUSTED").contains(ex.getCode()),
                "Expected private-cabin rejection, got: " + ex.getCode());

        // Verify rollback: zero partial Booking or CabinAssignment persisted for Booking 2
        long bookingsAfter = bookingRepository.findAll().stream()
                .filter(b -> b.getCruise().getCruiseId().equals(env.cruise().getCruiseId())).count();
        long assignmentsAfter = cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                env.balcony1().getCabinId(), env.cruise().getCruiseId());
        assertEquals(1L, bookingsAfter, "Failed booking must roll back completely");
        assertEquals(2L, assignmentsAfter, "Failed booking must not persist partial CabinAssignments");
    }

    // 6. Two concurrent requests competing for the same cabin -> exactly 1 succeeds, 1 fails
    @Test
    void test6_twoConcurrentBookingsCompetingForSameCabinExactlyOneSucceeds() throws Exception {
        Env env = createUnifiedEnv("T6" + UUID.randomUUID().toString().substring(0, 6));

        BookingQuoteResponse quote1 = bookingService.createQuote(
                quoteRequest(env, List.of(
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-c1"),
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-c1"))),
                env.agentPrincipal());
        BookingQuoteResponse quote2 = bookingService.createQuote(
                quoteRequest(env, List.of(
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-c2"),
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-c2"))),
                env.agentPrincipal());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Runnable r1 = () -> {
                ready.countDown();
                try {
                    start.await();
                    bookingService.createBooking(
                            bookingRequest(env, quote1.getQuoteId(), List.of(
                                    physicalBookingItem(env, env.balcony1().getCabinId(), "grp-c1", "T6A1"),
                                    physicalBookingItem(env, env.balcony1().getCabinId(), "grp-c1", "T6A2"))),
                            env.agentPrincipal());
                    successes.incrementAndGet();
                } catch (Exception e) {
                    failures.incrementAndGet();
                }
            };
            Runnable r2 = () -> {
                ready.countDown();
                try {
                    start.await();
                    bookingService.createBooking(
                            bookingRequest(env, quote2.getQuoteId(), List.of(
                                    physicalBookingItem(env, env.balcony1().getCabinId(), "grp-c2", "T6B1"),
                                    physicalBookingItem(env, env.balcony1().getCabinId(), "grp-c2", "T6B2"))),
                            env.agentPrincipal());
                    successes.incrementAndGet();
                } catch (Exception e) {
                    failures.incrementAndGet();
                }
            };
            Future<?> f1 = pool.submit(r1);
            Future<?> f2 = pool.submit(r2);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            f1.get(30, TimeUnit.SECONDS);
            f2.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, successes.get(), "Exactly one concurrent booking must succeed");
        assertEquals(1, failures.get(), "Exactly one concurrent booking must fail");
        long persistedBookings = bookingRepository.findAll().stream()
                .filter(b -> b.getCruise().getCruiseId().equals(env.cruise().getCruiseId())).count();
        long persistedAssignments = cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                env.balcony1().getCabinId(), env.cruise().getCruiseId());
        assertEquals(1L, persistedBookings);
        assertEquals(2L, persistedAssignments);
    }

    // 7. Quote and booking selection mismatch must fail
    @Test
    void test7_quoteAndBookingSelectionMismatchRejected() {
        Env env = createUnifiedEnv("T7" + UUID.randomUUID().toString().substring(0, 6));

        BookingQuoteResponse quote = bookingService.createQuote(
                quoteRequest(env, List.of(physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-1"))),
                env.agentPrincipal());

        // Request tries to book balcony2 instead of quoted balcony1
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> bookingService.createBooking(
                        bookingRequest(env, quote.getQuoteId(), List.of(
                                physicalBookingItem(env, env.balcony2().getCabinId(), "grp-1", "T7A1"))),
                        env.agentPrincipal()));
        assertEquals("QUOTE_SELECTION_MISMATCH", ex.getCode());
    }

    // 8. Expired hold releases inventory so a new booking succeeds
    @Test
    void test8_expiredHoldReleasesInventoryForNewBooking() {
        Env env = createUnifiedEnv("T8" + UUID.randomUUID().toString().substring(0, 6));

        BookingQuoteResponse quote1 = bookingService.createQuote(
                quoteRequest(env, List.of(
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-1"),
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-1"))),
                env.agentPrincipal());
        BookingDetailResponse b1 = bookingService.createBooking(
                bookingRequest(env, quote1.getQuoteId(), List.of(
                        physicalBookingItem(env, env.balcony1().getCabinId(), "grp-1", "T8A1"),
                        physicalBookingItem(env, env.balcony1().getCabinId(), "grp-1", "T8A2"))),
                env.agentPrincipal());
        assertNotNull(b1.getBookingId());

        // Expire b1's Draft hold (leave status='Draft' and valid_to=NULL to verify real hold-expiry release)
        jdbc.update(
                """
                UPDATE "Booking" SET hold_expires_at = now() - interval '10 minutes'
                WHERE booking_id = ?
                """,
                b1.getBookingId());

        // Now a new quote & booking for balcony1 must succeed
        BookingQuoteResponse quote2 = bookingService.createQuote(
                quoteRequest(env, List.of(
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-2"),
                        physicalQuoteItem(env, env.balcony1().getCabinId(), "grp-2"))),
                env.agentPrincipal());
        BookingDetailResponse b2 = bookingService.createBooking(
                bookingRequest(env, quote2.getQuoteId(), List.of(
                        physicalBookingItem(env, env.balcony1().getCabinId(), "grp-2", "T8B1"),
                        physicalBookingItem(env, env.balcony1().getCabinId(), "grp-2", "T8B2"))),
                env.agentPrincipal());
        assertNotNull(b2.getBookingId());
        assertEquals(2L, cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                env.balcony1().getCabinId(), env.cruise().getCruiseId()));
    }
}
