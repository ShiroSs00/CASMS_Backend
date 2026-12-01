package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.response.QuoteLineItem;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackagePurchaseSelection;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * MF3-A01 live PostgreSQL integration tests for FareHoldInventory private-cabin feasibility.
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest
@ActiveProfiles("test")
class FareHoldInventoryPostgresIntegrationTest {

    @Autowired private FareHoldInventory fareHoldInventory;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PassengerRepository passengerRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    private record Env(
            Ship ship,
            Deck deck,
            Cruise cruise,
            User actor,
            UUID offerId,
            UUID templateVersionId,
            UUID priceRevisionId) {}

    private Env createEnv(String tag) {
        Ship ship = new Ship();
        ship.setShipCode("MF3-" + tag);
        ship.setShipName("MF3 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new com.casms.ship.dto.request.ShipOperationalProfile(
                null, imo, null, null, null, java.time.LocalDate.of(2020, 1, 1), "VN",
                "MF3-" + UUID.randomUUID(), "Registry",
                java.time.LocalDate.of(2020, 2, 1), java.time.LocalDate.of(2100, 1, 1),
                null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(3);
        deck.setDeckName("Deck 3");
        deck = deckRepository.saveAndFlush(deck);

        var ports = portRepository.findAll();
        assertFalse(ports.isEmpty(), "Seeded ports required");

        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-MF3-" + tag);
        cruise.setCruiseName("MF3 Cruise " + tag);
        cruise.setShip(ship);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(ports.get(0));
        cruise.setReturnPort(ports.get(ports.size() > 1 ? 1 : 0));
        cruise.setDepartureDatetime(Instant.now().plus(30, ChronoUnit.DAYS));
        cruise.setReturnDatetime(Instant.now().plus(33, ChronoUnit.DAYS));
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise = cruiseRepository.saveAndFlush(cruise);

        User actor = new User();
        actor.setUsername("mf3_actor_" + tag);
        actor.setEmail("mf3_actor_" + tag + "@test.local");
        actor.setPasswordHash("hashed");
        actor.setRoles(EnumSet.of(Role.BOOKING_AGENT));
        actor.setStatus(UserStatus.ACTIVE);
        actor = userRepository.saveAndFlush(actor);

        UUID templateId = UUID.randomUUID();
        UUID templateVersionId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceRevisionId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO "FarePackageTemplate" (template_id, template_code, created_by, created_at, revision)
                VALUES (?, ?, ?, now(), 1)
                """,
                templateId, "TPL-MF3-" + tag, actor.getUserId());
        jdbc.update(
                """
                INSERT INTO "FarePackageTemplateVersion"
                (template_version_id, template_id, version_number, name, description, logical_categories, status, revision, created_at, published_at, published_by, source_ship_id)
                VALUES (?, ?, 1, 'Balcony MF3', 'Test', '["BALCONY"]'::jsonb, 'PUBLISHED', 1, now(), now(), ?, ?)
                """,
                templateVersionId, templateId, actor.getUserId(), ship.getShipId());
        jdbc.update(
                """
                INSERT INTO "DepartureFarePackage"
                (offer_id, cruise_id, template_version_id, ship_id, logical_category, proposed_cabin_type, commercial_revision, sale_enabled, sale_requested, sales_start, sales_end, status, published_at, published_by, revision, created_at, created_by)
                VALUES (?, ?, ?, ?, 'BALCONY', 'BALCONY', 1, true, true, now() - interval '1 day', now() + interval '5 day', 'PUBLISHED', now(), ?, 1, now(), ?)
                """,
                offerId, cruise.getCruiseId(), templateVersionId, ship.getShipId(), actor.getUserId(), actor.getUserId());
        jdbc.update(
                """
                INSERT INTO "DepartureFarePackagePrice"
                (price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision, amount, currency_code, price_unit, status, revision, created_at, created_by)
                VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'APPROVED', 1, now(), ?)
                """,
                priceRevisionId, offerId, templateVersionId, actor.getUserId());

        return new Env(ship, deck, cruise, actor, offerId, templateVersionId, priceRevisionId);
    }

    private Cabin addCabin(Env env, String number, CabinType type, int capacity) {
        Cabin c = new Cabin();
        c.setShip(env.ship());
        c.setDeck(env.deck());
        c.setCabinNumber(number);
        c.setCabinType(type);
        c.setCapacity(capacity);
        c.setStatus(CabinStatus.AVAILABLE);
        c.setIsAccessible(false);
        return cabinRepository.saveAndFlush(c);
    }

    private CruisePackagePurchaseSelection selection(Env env, List<UUID> allowedCabinIds) {
        return new CruisePackagePurchaseSelection(
                env.offerId(),
                env.templateVersionId(),
                env.priceRevisionId(),
                env.ship().getShipId(),
                "BALCONY",
                CabinType.BALCONY,
                new BigDecimal("5000000"),
                "Balcony MF3",
                "Test",
                1,
                1,
                1L,
                List.of(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                allowedCabinIds,
                "VND");
    }

    private Booking persistBooking(
            Env env,
            String suffix,
            BookingStatus status,
            Instant holdExpiresAt,
            CabinSelectionMode mode,
            String groupKey,
            int passengersCount,
            List<UUID> allowedCabinIds,
            Cabin assignedCabin) throws Exception {
        User owner = new User();
        owner.setUsername("mf3_pax_" + suffix);
        owner.setEmail("mf3_pax_" + suffix + "@test.local");
        owner.setPasswordHash("hashed");
        owner.setRoles(EnumSet.of(Role.PASSENGER));
        owner.setStatus(UserStatus.ACTIVE);
        owner = userRepository.saveAndFlush(owner);

        Booking booking = new Booking();
        booking.setBookingReference("BK-MF3-" + suffix);
        booking.setCruise(env.cruise());
        booking.setBookedByUser(owner);
        booking.setBookingStatus(status);
        if (status == BookingStatus.Confirmed) booking.setConfirmedAt(Instant.now());
        booking.setHoldExpiresAt(holdExpiresAt);
        booking.setAgreedFareAmount(new BigDecimal("10000000"));
        booking.setRequiredDepositAmount(new BigDecimal("3000000"));
        booking.setCurrency("VND");
        booking = bookingRepository.saveAndFlush(booking);

        String payload = objectMapper.writeValueAsString(selection(env, allowedCabinIds));
        for (int i = 0; i < passengersCount; i++) {
            Passenger p = new Passenger();
            p.setFullName("MF3 Guest " + suffix + " #" + (i + 1));
            p.setEmail("mf3_guest_" + suffix + "_" + i + "@test.local");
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
            bp.setCabinSelectionMode(mode);
            bp.setCabinGroupKey(groupKey);
            bp.setFareSelectionPayload(payload);
            bp = bookingPassengerRepository.saveAndFlush(bp);

            if (assignedCabin != null) {
                CabinAssignment ca = new CabinAssignment();
                ca.setBookingPassenger(bp);
                ca.setCabin(assignedCabin);
                ca.setValidFrom(Instant.now());
                ca.setValidTo(null);
                ca.setAssignedByUser(env.actor());
                ca.setChangeReason("Pre-assigned test");
                cabinAssignmentRepository.saveAndFlush(ca);
            }
        }
        return booking;
    }

    private List<QuoteLineItem> incomingCategoryHold(Env env, String groupKey, int count, List<UUID> allowedCabinIds) {
        CruisePackagePurchaseSelection sel = selection(env, allowedCabinIds);
        List<QuoteLineItem> lines = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            lines.add(QuoteLineItem.builder()
                    .cabinSelectionMode(CabinSelectionMode.CATEGORY_HOLD)
                    .cabinGroupKey(groupKey)
                    .cabinType(CabinType.BALCONY)
                    .fareSelection(sel)
                    .itemTotal(new BigDecimal("5000000"))
                    .build());
        }
        return lines;
    }

    private List<QuoteLineItem> incomingPhysical(Env env, Cabin cabin, int count, List<UUID> allowedCabinIds) {
        CruisePackagePurchaseSelection sel = selection(env, allowedCabinIds);
        List<QuoteLineItem> lines = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            lines.add(QuoteLineItem.builder()
                    .cabinId(cabin.getCabinId())
                    .cabinNumber(cabin.getCabinNumber())
                    .cabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN)
                    .cabinGroupKey("phys-" + cabin.getCabinNumber())
                    .cabinType(cabin.getCabinType())
                    .fareSelection(sel)
                    .itemTotal(new BigDecimal("5000000"))
                    .build());
        }
        return lines;
    }

    @Test
    void oneFourBedCabinRejectsSecondIndependentGroupOfTwo() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        Cabin cabin4 = addCabin(env, "301", CabinType.BALCONY, 4);
        List<UUID> mapped = List.of(cabin4.getCabinId());

        // Existing Confirmed CATEGORY_HOLD group of 2 guests
        persistBooking(env, tag + "A", BookingStatus.Confirmed, null, CabinSelectionMode.CATEGORY_HOLD, "grp-A", 2, mapped, null);

        // Second independent CATEGORY_HOLD group of 2 guests MUST be rejected (private-cabin policy!)
        List<QuoteLineItem> incoming = incomingCategoryHold(env, "grp-B", 2, mapped);
        BusinessException ex = assertThrows(
                BusinessException.class, () -> fareHoldInventory.verify(env.cruise(), incoming));
        assertEquals("FARE_CATEGORY_CAPACITY_UNAVAILABLE", ex.getCode());
    }

    @Test
    void twoSuitableCabinsAllowTwoIndependentGroupsOfTwo() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        Cabin cabin1 = addCabin(env, "301", CabinType.BALCONY, 4);
        Cabin cabin2 = addCabin(env, "302", CabinType.BALCONY, 2);
        List<UUID> mapped = List.of(cabin1.getCabinId(), cabin2.getCabinId());

        persistBooking(env, tag + "A", BookingStatus.Confirmed, null, CabinSelectionMode.CATEGORY_HOLD, "grp-A", 2, mapped, null);
        assertDoesNotThrow(() -> fareHoldInventory.verify(env.cruise(), incomingCategoryHold(env, "grp-B", 2, mapped)));
    }

    @Test
    void oneGroupOfFourFitsInOneFourBedCabin() {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        Cabin cabin4 = addCabin(env, "301", CabinType.BALCONY, 4);
        assertDoesNotThrow(() -> fareHoldInventory.verify(env.cruise(), incomingCategoryHold(env, "grp-4", 4, List.of(cabin4.getCabinId()))));
    }

    @Test
    void overlappingMappingsSucceedWhenFeasibleMatchingExists() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        Cabin cA = addCabin(env, "301", CabinType.BALCONY, 2);
        Cabin cB = addCabin(env, "302", CabinType.BALCONY, 2);
        Cabin cC = addCabin(env, "303", CabinType.BALCONY, 4);

        persistBooking(env, tag + "1", BookingStatus.Confirmed, null, CabinSelectionMode.CATEGORY_HOLD, "g1", 2, List.of(cA.getCabinId(), cC.getCabinId()), null);
        persistBooking(env, tag + "2", BookingStatus.Confirmed, null, CabinSelectionMode.CATEGORY_HOLD, "g2", 2, List.of(cA.getCabinId(), cB.getCabinId()), null);

        // Incoming 4-guest group only fits in cC -> bipartite matching shifts g1->cA, g2->cB, incoming->cC!
        assertDoesNotThrow(() -> fareHoldInventory.verify(env.cruise(), incomingCategoryHold(env, "g3", 4, List.of(cA.getCabinId(), cC.getCabinId()))));
    }

    @Test
    void alreadyAssignedCabinIsExcludedEvenWithUnusedBeds() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        Cabin cabin4 = addCabin(env, "301", CabinType.BALCONY, 4);
        List<UUID> mapped = List.of(cabin4.getCabinId());

        // 2 guests already have active CabinAssignment on cabin4 (2 of 4 beds occupied)
        persistBooking(env, tag + "P", BookingStatus.Confirmed, null, CabinSelectionMode.PHYSICAL_CABIN, "grp-P", 2, mapped, cabin4);

        // New independent CATEGORY_HOLD group of 2 MUST NOT share cabin4!
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> fareHoldInventory.verify(env.cruise(), incomingCategoryHold(env, "grp-H", 2, mapped)));
        assertEquals("FARE_CATEGORY_CAPACITY_UNAVAILABLE", ex.getCode());
    }

    @Test
    void expiredDraftHoldDoesNotBlockNewGroup() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        Cabin cabin4 = addCabin(env, "301", CabinType.BALCONY, 4);
        List<UUID> mapped = List.of(cabin4.getCabinId());

        // Expired Draft hold (expired 10 minutes ago)
        persistBooking(env, tag + "EXP", BookingStatus.Draft, Instant.now().minus(10, ChronoUnit.MINUTES),
                CabinSelectionMode.CATEGORY_HOLD, "grp-exp", 2, mapped, null);

        assertDoesNotThrow(() -> fareHoldInventory.verify(env.cruise(), incomingCategoryHold(env, "grp-new", 2, mapped)));
    }

    @Test
    void incomingPhysicalBookingCompetesForEntireCabinAgainstCategoryHold() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        Cabin cabin4 = addCabin(env, "301", CabinType.BALCONY, 4);
        List<UUID> mapped = List.of(cabin4.getCabinId());

        // Existing 2-guest CATEGORY_HOLD on cabin4
        persistBooking(env, tag + "H", BookingStatus.Confirmed, null, CabinSelectionMode.CATEGORY_HOLD, "grp-H", 2, mapped, null);

        // Incoming 2-guest PHYSICAL_CABIN booking on cabin4 consumes entire cabin -> leaves 0 private cabins for grp-H!
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> fareHoldInventory.verify(env.cruise(), incomingPhysical(env, cabin4, 2, mapped)));
        assertEquals("FARE_CATEGORY_CAPACITY_UNAVAILABLE", ex.getCode());
    }

    @Test
    void allocationFeasibilityPreventsStealingLastLargeCabinFromRemainingHold() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        Env env = createEnv(tag);
        Cabin cap2 = addCabin(env, "301", CabinType.BALCONY, 2);
        Cabin cap4 = addCabin(env, "302", CabinType.BALCONY, 4);
        List<UUID> mapped = List.of(cap2.getCabinId(), cap4.getCabinId());

        Booking bSmall = persistBooking(env, tag + "S", BookingStatus.Confirmed, null, CabinSelectionMode.CATEGORY_HOLD, "grp-2", 2, mapped, null);
        persistBooking(env, tag + "L", BookingStatus.Confirmed, null, CabinSelectionMode.CATEGORY_HOLD, "grp-4", 4, mapped, null);

        // Allocating grp-2 into cap4 would consume cap4 completely, leaving only cap2 for grp-4 -> MUST be false!
        assertFalse(fareHoldInventory.canFitWithAllocation(env.cruise(), bSmall.getBookingId(), "grp-2", cap4.getCabinId(), 2));
        // Allocating grp-2 into cap2 leaves cap4 unoccupied for grp-4 -> MUST be true!
        assertTrue(fareHoldInventory.canFitWithAllocation(env.cruise(), bSmall.getBookingId(), "grp-2", cap2.getCabinId(), 2));
    }
}
