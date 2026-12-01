package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.BookingContractAcceptRequest;
import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.BookingQuoteRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.BookingQuoteResponse;
import com.casms.booking.dto.response.InstallmentResponse;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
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
import com.casms.payment.dto.response.PaymentResponse;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.service.PaymentService;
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
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

/**
 * MF3-B02 live PostgreSQL integration tests (B02-T01 through B02-T12) for Contract & Installment Consistency.
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
class ContractAndInstallmentConsistencyPostgresIntegrationTest {

    @Autowired private BookingService bookingService;
    @Autowired private PaymentService paymentService;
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
    @Autowired private BookingContractRepository bookingContractRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private JdbcTemplate jdbc;

    private record Env(
            Cruise cruise,
            Cabin balcony1,
            Cabin balcony2,
            Cabin balcony3,
            CasmsPrincipal assignedAgent,
            CasmsPrincipal unassignedAgent,
            CasmsPrincipal ownerPassenger,
            CasmsPrincipal otherPassenger,
            CasmsPrincipal financeOfficer,
            UUID offerId,
            UUID priceRevisionId) {}

    private Env createUnifiedEnv(String tag) {
        Ship ship = new Ship();
        ship.setShipCode("B02-" + tag);
        ship.setShipName("B02 Ship " + tag);
        ship.setTotalCapacity(60);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new com.casms.ship.dto.request.ShipOperationalProfile(
                null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                "MF3B02-" + UUID.randomUUID(), "Registry",
                LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(2);
        deck.setDeckName("Deck 2");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin balcony1 = saveCabin(ship, deck, "B201", CabinType.BALCONY, 2);
        Cabin balcony2 = saveCabin(ship, deck, "B202", CabinType.BALCONY, 2);
        Cabin balcony3 = saveCabin(ship, deck, "B203", CabinType.BALCONY, 2);

        List<Port> ports = portRepository.findAll().stream()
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
        cruise.setCruiseCode("CR-B02-" + tag);
        cruise.setCruiseName("MF3-B02 Cruise " + tag);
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
        itinerary.setItineraryName("IT-B02-" + tag);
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

        User assignedAgent = createUser("b02_agent_ok_" + tag, EnumSet.of(Role.BOOKING_AGENT));
        User unassignedAgent = createUser("b02_agent_no_" + tag, EnumSet.of(Role.BOOKING_AGENT));
        User ownerPax = createUser("b02_owner_" + tag, EnumSet.of(Role.PASSENGER));
        User otherPax = createUser("b02_other_" + tag, EnumSet.of(Role.PASSENGER));
        User finance = createUser("b02_fin_" + tag, EnumSet.of(Role.FINANCE_OFFICER));
        User reviewer = createUser("b02_ops_" + tag, EnumSet.of(Role.OPERATIONS_MANAGER, Role.CRUISE_MANAGER));
        User submitter = createUser("b02_crm_" + tag, EnumSet.of(Role.CRUISE_MANAGER));

        cruise.setPreparationCoordinator(submitter);
        cruise = cruiseRepository.saveAndFlush(cruise);
        jdbc.update("UPDATE \"Cruise\" SET planned_scope = 'DOMESTIC' WHERE cruise_id = ?", cruise.getCruiseId());
        jdbc.update(
                """
                INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', now()), (?, ?, ?, 'CRUISE_MANAGER', 'ACTIVE', now())
                """,
                UUID.randomUUID(), cruise.getCruiseId(), assignedAgent.getUserId(),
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
                """, templateId, "TPL-B02-" + tag, assignedAgent.getUserId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony B02', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
                """, templateVersionId, templateId, assignedAgent.getUserId(), ship.getShipId());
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
                """, mappingId, ship.getShipId(), fp, assignedAgent.getUserId(), Timestamp.from(Instant.now()));
        for (UUID cid : List.of(balcony1.getCabinId(), balcony2.getCabinId(), balcony3.getCabinId())) {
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
                """, offerId, cruise.getCruiseId(), templateVersionId, ship.getShipId(), logicalCategoryId, assignedAgent.getUserId(), assignedAgent.getUserId());
        jdbc.update("""
                INSERT INTO "DepartureFarePackagePrice"
                (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                """, priceRevisionId, offerId, templateVersionId, assignedAgent.getUserId());
        jdbc.update("""
                INSERT INTO "CruisePlanPackageSelection" (cruise_id, revision, changed_by) VALUES (?, 1, ?)
                """, cruise.getCruiseId(), assignedAgent.getUserId());
        jdbc.update("""
                INSERT INTO "CruisePlanPackageSelectionItem"
                (cruise_id, offer_id, price_revision_id, template_version_id, offer_revision, commercial_revision)
                VALUES (?, ?, ?, ?, 1, 1)
                """, cruise.getCruiseId(), offerId, priceRevisionId, templateVersionId);

        var terms = new DepartureSaleTermsService.Terms(
                new DepartureSaleTermsService.Charge(DepartureSaleTermsService.Applicability.NOT_APPLICABLE, null, "Exempt", "EV"),
                new DepartureSaleTermsService.Charge(DepartureSaleTermsService.Applicability.APPLICABLE, BigDecimal.valueOf(500_000), null, "EV"));
        var savedTerms = departureSaleTermsService.save(cruise.getCruiseId(), new DepartureSaleTermsService.Write(0L, terms), assignedAgent.getUserId());
        var subTerms = departureSaleTermsService.review(cruise.getCruiseId(), "submit", new DepartureSaleTermsService.Review(savedTerms.revision(), null), assignedAgent.getUserId());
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
                    new CruiseMainflowService.Action(draftView.revision(), null, draftView.fingerprint(), "B02 prep", prepRevs, null, null),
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

        return new Env(
                cruise, balcony1, balcony2, balcony3,
                new CasmsPrincipal(assignedAgent, rolePermissionRepository),
                new CasmsPrincipal(unassignedAgent, rolePermissionRepository),
                new CasmsPrincipal(ownerPax, rolePermissionRepository),
                new CasmsPrincipal(otherPax, rolePermissionRepository),
                new CasmsPrincipal(finance, rolePermissionRepository),
                offerId, priceRevisionId);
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

    private record QuoteAndBooking(BookingQuoteResponse quote, BookingDetailResponse booking) {}

    private QuoteAndBooking createBookingWithQuote(Env env, Cabin cabin, PaymentPlan plan, CasmsPrincipal actor, String tag) {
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
        BookingQuoteResponse quote = bookingService.createQuote(qReq, actor);

        PassengerBookingItemRequest p = new PassengerBookingItemRequest();
        p.setFullName("Guest " + actor.getUsername());
        p.setDateOfBirth(LocalDate.of(1992, 5, 10));
        p.setNationality("VNM");
        p.setDocumentType(PassengerDocumentType.Passport);
        p.setDocumentNumber("PB" + actor.getUsername().replaceAll("[^A-Za-z0-9]", "").substring(0, Math.min(12, actor.getUsername().replaceAll("[^A-Za-z0-9]", "").length())));
        p.setEmail(actor.getUser().getEmail());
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
        bReq.setBookForOthers(actor != env.ownerPassenger());
        BookingDetailResponse booking = bookingService.createBooking(bReq, actor);
        return new QuoteAndBooking(quote, booking);
    }

    private PaymentResponse payAndConfirm(UUID bookingId, BigDecimal amount, String tag) {
        PaymentCreateRequest createReq = new PaymentCreateRequest();
        createReq.setBookingId(bookingId);
        createReq.setRequestedAmount(amount);
        createReq.setCurrency("VND");
        createReq.setPaymentMethod(PaymentMethod.Cash);
        createReq.setIdempotencyKey("idem-b02-" + tag + "-" + UUID.randomUUID());
        PaymentResponse created = paymentService.createPayment(createReq);

        PaymentConfirmRequest confirmReq = new PaymentConfirmRequest();
        confirmReq.setConfirmedAmount(amount);
        confirmReq.setProcessorReference("RCPT-B02-" + tag + "-" + UUID.randomUUID().toString().substring(0, 8));
        return paymentService.confirmPayment(created.getPaymentId(), confirmReq);
    }

    // B02-T01 & B02-T02: Quote and persisted installment amounts match, and sum exactly to agreed fare
    @Test
    void testB02_T01_T02_quoteAndPersistedInstallmentsMatchAndSumToAgreedFare() {
        Env env = createUnifiedEnv("t01" + UUID.randomUUID().toString().substring(0, 5));
        QuoteAndBooking qb = createBookingWithQuote(env, env.balcony1(), PaymentPlan.DEPOSIT, env.ownerPassenger(), "T01");

        assertEquals(0, qb.quote().getTotalAmount().compareTo(qb.booking().getAgreedFareAmount()));
        assertEquals(qb.quote().getInstallments().size(), qb.booking().getInstallments().size());
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = 0; i < qb.quote().getInstallments().size(); i++) {
            BigDecimal qAmt = qb.quote().getInstallments().get(i).getAmount();
            BigDecimal bAmt = qb.booking().getInstallments().get(i).getRequiredAmount();
            assertEquals(0, qAmt.compareTo(bAmt), "Installment #" + (i + 1) + " quote vs booking mismatch");
            sum = sum.add(bAmt);
        }
        assertEquals(0, qb.booking().getAgreedFareAmount().compareTo(sum), "Installments must sum exactly to agreedFareAmount");
    }

    // B02-T03 & B02-T04: FULL, DEPOSIT, STAGES presentation without misleading hard-coded 30%/70% on DEPOSIT
    @Test
    void testB02_T03_T04_planDescriptionsHaveNoHardCodedMisleadingRatesOnDeposit() {
        Env env = createUnifiedEnv("t03" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse full = createBookingWithQuote(env, env.balcony1(), PaymentPlan.FULL, env.ownerPassenger(), "T03F").booking();
        BookingDetailResponse deposit = createBookingWithQuote(env, env.balcony2(), PaymentPlan.DEPOSIT, env.ownerPassenger(), "T03D").booking();

        assertEquals(1, full.getInstallments().size());
        assertEquals(2, deposit.getInstallments().size());
        String depDesc1 = deposit.getInstallments().get(0).getDescription();
        String depDesc2 = deposit.getInstallments().get(1).getDescription();
        assertNotNull(depDesc1);
        assertNotNull(depDesc2);
        assertFalse(depDesc1.contains("30%"), "DEPOSIT installment 1 description must not hard-code 30%: " + depDesc1);
        assertFalse(depDesc2.contains("70%"), "DEPOSIT installment 2 description must not hard-code 70%: " + depDesc2);
        assertEquals(0, deposit.getRequiredDepositAmount().compareTo(deposit.getInstallments().get(0).getRequiredAmount()));

        // STAGES if eligible under BK-DEC-02
        QuoteAndBooking stagesProbe = createBookingWithQuote(env, env.balcony3(), PaymentPlan.STAGES, env.ownerPassenger(), "T03S");
        assertEquals(3, stagesProbe.booking().getInstallments().size());
        BigDecimal stagesSum = stagesProbe.booking().getInstallments().stream()
                .map(InstallmentResponse::getRequiredAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, stagesProbe.booking().getAgreedFareAmount().compareTo(stagesSum));
    }

    // B02-T05: Contract accepted with valid evidence (assigned agent & booking owner)
    @Test
    void testB02_T05_contractAcceptedWithValidEvidence() {
        Env env = createUnifiedEnv("t05" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse b1 = createBookingWithQuote(env, env.balcony1(), PaymentPlan.FULL, env.ownerPassenger(), "T05A").booking();
        BookingContractAcceptRequest staffReq = new BookingContractAcceptRequest();
        staffReq.setDocumentReference("PHYS-DOC-T05");
        BookingDetailResponse acceptedByStaff = bookingService.acceptContract(b1.getBookingId(), staffReq, env.assignedAgent());
        assertEquals(BookingContractStatus.Accepted, acceptedByStaff.getContractStatus());
        assertEquals("PHYS-DOC-T05", acceptedByStaff.getContractDocumentReference());

        BookingDetailResponse b2 = createBookingWithQuote(env, env.balcony2(), PaymentPlan.FULL, env.ownerPassenger(), "T05B").booking();
        BookingContractAcceptRequest ownerReq = new BookingContractAcceptRequest();
        BookingDetailResponse acceptedByOwner = bookingService.acceptContract(b2.getBookingId(), ownerReq, env.ownerPassenger());
        assertEquals(BookingContractStatus.Accepted, acceptedByOwner.getContractStatus());
        assertEquals("E-CONTRACT-" + b2.getBookingReference(), acceptedByOwner.getContractDocumentReference());
    }

    // B02-T06: Unauthorized acceptance rejected (unassigned agent, other passenger, finance without permission)
    @Test
    void testB02_T06_unauthorizedContractAcceptanceRejected() {
        Env env = createUnifiedEnv("t06" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse b = createBookingWithQuote(env, env.balcony1(), PaymentPlan.FULL, env.ownerPassenger(), "T06").booking();

        BookingContractAcceptRequest req = new BookingContractAcceptRequest();
        req.setDocumentReference("DOC-UNAUTH");

        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> bookingService.acceptContract(b.getBookingId(), req, env.unassignedAgent()),
                "Unassigned booking agent must be rejected with AccessDeniedException");
        assertThrows(BusinessException.class, () -> bookingService.acceptContract(b.getBookingId(), req, env.otherPassenger()),
                "Another passenger must be rejected");
        assertThrows(BusinessException.class, () -> bookingService.acceptContract(b.getBookingId(), req, env.financeOfficer()),
                "Finance officer without BOOKING_CONTRACT_MANAGE must be rejected");
    }

    // B02-T07: Wrong or inactive passenger signer rejected
    @Test
    void testB02_T07_wrongOrInactivePassengerSignerRejected() {
        Env env = createUnifiedEnv("t07" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse b = createBookingWithQuote(env, env.balcony1(), PaymentPlan.FULL, env.ownerPassenger(), "T07").booking();

        BookingContractAcceptRequest wrongSigner = new BookingContractAcceptRequest();
        wrongSigner.setDocumentReference("DOC-WRONG");
        wrongSigner.setAcceptedByBookingPassengerId(UUID.randomUUID());
        BusinessException ex1 = assertThrows(BusinessException.class,
                () -> bookingService.acceptContract(b.getBookingId(), wrongSigner, env.assignedAgent()));
        assertEquals("PASSENGER_MISMATCH", ex1.getCode());

        // Mark actual passenger inactive
        UUID bpId = b.getPassengers().getFirst().getBookingPassengerId();
        var bp = bookingPassengerRepository.findById(bpId).orElseThrow();
        bp.setParticipationStatus(BookingPassengerParticipationStatus.Cancelled);
        bookingPassengerRepository.saveAndFlush(bp);

        BookingContractAcceptRequest inactiveSigner = new BookingContractAcceptRequest();
        inactiveSigner.setDocumentReference("DOC-INACTIVE");
        inactiveSigner.setAcceptedByBookingPassengerId(bpId);
        BusinessException ex2 = assertThrows(BusinessException.class,
                () -> bookingService.acceptContract(b.getBookingId(), inactiveSigner, env.assignedAgent()));
        assertEquals("PASSENGER_MISMATCH", ex2.getCode());
    }

    // B02-T08: Expired booking does not accept contract or become Confirmed (even if deposit was paid before expiry)
    @Test
    void testB02_T08_expiredBookingCannotAcceptContractOrBecomeConfirmed() {
        Env env = createUnifiedEnv("t08" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse b = createBookingWithQuote(env, env.balcony1(), PaymentPlan.FULL, env.ownerPassenger(), "T08").booking();
        payAndConfirm(b.getBookingId(), b.getAgreedFareAmount(), "T08");

        // Expire hold
        jdbc.update("UPDATE \"Booking\" SET hold_expires_at = now() - interval '2 minutes' WHERE booking_id = ?", b.getBookingId());

        BookingContractAcceptRequest req = new BookingContractAcceptRequest();
        req.setDocumentReference("DOC-EXPIRED");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> bookingService.acceptContract(b.getBookingId(), req, env.assignedAgent()));
        assertEquals("BOOKING_HOLD_EXPIRED", ex.getCode());

        Booking reloaded = bookingRepository.findById(b.getBookingId()).orElseThrow();
        assertNotEquals(BookingStatus.Confirmed, reloaded.getBookingStatus(), "Expired booking must never become Confirmed");
    }

    // B02-T09 & B02-T10: Same-intent retry is safe; changed evidence cannot silently overwrite accepted evidence
    @Test
    void testB02_T09_T10_sameIntentRetrySafeAndConflictingEvidenceRejected() {
        Env env = createUnifiedEnv("t09" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse b = createBookingWithQuote(env, env.balcony1(), PaymentPlan.FULL, env.ownerPassenger(), "T09").booking();

        BookingContractAcceptRequest first = new BookingContractAcceptRequest();
        first.setDocumentReference("PHYS-DOC-ORIG");
        BookingDetailResponse accepted = bookingService.acceptContract(b.getBookingId(), first, env.assignedAgent());
        assertEquals("PHYS-DOC-ORIG", accepted.getContractDocumentReference());

        // Same-intent retry succeeds safely
        BookingContractAcceptRequest sameRetry = new BookingContractAcceptRequest();
        sameRetry.setDocumentReference("PHYS-DOC-ORIG");
        BookingDetailResponse retried = bookingService.acceptContract(b.getBookingId(), sameRetry, env.assignedAgent());
        assertEquals(BookingContractStatus.Accepted, retried.getContractStatus());
        assertEquals("PHYS-DOC-ORIG", retried.getContractDocumentReference());

        // Changed documentReference must be rejected with conflict and must NOT overwrite
        BookingContractAcceptRequest conflicting = new BookingContractAcceptRequest();
        conflicting.setDocumentReference("PHYS-DOC-DIFFERENT");
        BusinessException conflictEx = assertThrows(BusinessException.class,
                () -> bookingService.acceptContract(b.getBookingId(), conflicting, env.assignedAgent()));
        assertEquals("CONTRACT_ALREADY_ACCEPTED_CONFLICT", conflictEx.getCode());

        BookingContract persisted = bookingContractRepository.findByBookingBookingId(b.getBookingId()).orElseThrow();
        assertEquals("PHYS-DOC-ORIG", persisted.getDocumentReference());
    }

    // B02-T11: Contract and payment prerequisites both required before confirmation
    @Test
    void testB02_T11_contractAndPaymentBothRequiredBeforeConfirmation() {
        Env env = createUnifiedEnv("t11" + UUID.randomUUID().toString().substring(0, 5));
        // Booking 1: contract accepted without payment -> stays Draft
        BookingDetailResponse b1 = createBookingWithQuote(env, env.balcony1(), PaymentPlan.DEPOSIT, env.ownerPassenger(), "T11A").booking();
        BookingContractAcceptRequest cReq = new BookingContractAcceptRequest();
        cReq.setDocumentReference("DOC-T11A");
        BookingDetailResponse afterContractOnly = bookingService.acceptContract(b1.getBookingId(), cReq, env.assignedAgent());
        assertEquals(BookingStatus.Draft, afterContractOnly.getBookingStatus());

        // Now pay deposit -> auto-confirms!
        payAndConfirm(b1.getBookingId(), b1.getRequiredDepositAmount(), "T11A");
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(b1.getBookingId()).orElseThrow().getBookingStatus());

        // Booking 2: payment received without contract -> stays Draft
        BookingDetailResponse b2 = createBookingWithQuote(env, env.balcony2(), PaymentPlan.DEPOSIT, env.ownerPassenger(), "T11B").booking();
        payAndConfirm(b2.getBookingId(), b2.getRequiredDepositAmount(), "T11B");
        assertEquals(BookingStatus.Draft, bookingRepository.findById(b2.getBookingId()).orElseThrow().getBookingStatus());

        // Now accept contract -> auto-confirms!
        BookingContractAcceptRequest cReq2 = new BookingContractAcceptRequest();
        cReq2.setDocumentReference("DOC-T11B");
        BookingDetailResponse afterBoth = bookingService.acceptContract(b2.getBookingId(), cReq2, env.assignedAgent());
        assertEquals(BookingStatus.Confirmed, afterBoth.getBookingStatus());
    }

    // B02-T12: Partial payment does not incorrectly mark installment fully paid
    @Test
    void testB02_T12_partialPaymentDoesNotMarkInstallmentFullyPaid() {
        Env env = createUnifiedEnv("t12" + UUID.randomUUID().toString().substring(0, 5));
        BookingDetailResponse b = createBookingWithQuote(env, env.balcony1(), PaymentPlan.DEPOSIT, env.ownerPassenger(), "T12").booking();
        BigDecimal partial = BigDecimal.valueOf(500_000);
        assertTrue(partial.compareTo(b.getRequiredDepositAmount()) < 0);

        payAndConfirm(b.getBookingId(), partial, "T12");
        BookingDetailResponse reloaded = bookingService.detail(b.getBookingId(), env.ownerPassenger());
        InstallmentResponse inst1 = reloaded.getInstallments().getFirst();
        assertFalse(inst1.isPaid(), "Partially paid installment must NOT be marked paid=true");
        assertEquals(0, partial.compareTo(inst1.getPaidAmount()));
        assertTrue(inst1.getOutstandingAmount().signum() > 0);
    }
}
