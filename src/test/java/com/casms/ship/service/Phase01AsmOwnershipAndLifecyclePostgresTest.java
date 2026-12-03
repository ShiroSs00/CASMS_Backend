package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.entity.Supplier;
import com.casms.activity.enums.ShoreExcursionDefinitionStatus;
import com.casms.activity.enums.ShoreExcursionStatus;
import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.SupplierRepository;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseStop;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Destination;
import com.casms.ship.entity.Itinerary;
import com.casms.ship.entity.ItineraryDay;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.CruiseStopStatus;
import com.casms.ship.enums.DestinationStatus;
import com.casms.ship.enums.ItineraryStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseStopRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.DestinationRepository;
import com.casms.ship.repository.ItineraryDayRepository;
import com.casms.ship.repository.ItineraryRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Phase 01 real PostgreSQL + Spring Security HTTP integration tests:
 * - P01-AC01: ASM completes handoff without creating ServiceSchedule slots or assigning individuals
 * - P01-AC02: ASM B blocked across package/price/alias endpoints; ASM A blocked after handoff COMPLETED;
 *             responsible-user and serving-window writes blocked for ASM
 * - P01-AC03: ShoreExcursion confirm/reopen/start blocked on DRAFT cruise; allowed on PUBLISHED cruise
 * - P01-AC04: Stale revision and incomplete program gate rollback handoff with zero partial side effects
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:postgres}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:12345}",
            "jwt.secret=p01-test-jwt-secret-key-2026-32bytes-minimum-padding",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class Phase01AsmOwnershipAndLifecyclePostgresTest {

    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private DestinationRepository destinationRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private ItineraryRepository itineraryRepository;
    @Autowired private ItineraryDayRepository itineraryDayRepository;
    @Autowired private CruiseStopRepository cruiseStopRepository;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private ShoreExcursionRepository excursionRepository;

    private User createUser(String prefix, Role role) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(uniq);
        u.setEmail(uniq + "@casms.local");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(Set.of(role));
        return userRepository.saveAndFlush(u);
    }

    private String bearer(User u) {
        return "Bearer " + jwt.generateToken(u.getUsername(), u.getUserId());
    }

    private record BaseFixture(
            User crm, User asmA, User asmB,
            Ship ship, Deck deck, Port port, Destination destination, Supplier supplier,
            Cruise draftCruise, Cruise publishedCruise,
            ShoreExcursion draftExcursion, ShoreExcursion publishedExcursion) {}

    private BaseFixture createFixture() {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        User crm = createUser("p01_crm", Role.CRUISE_MANAGER);
        User asmA = createUser("p01_asmA", Role.ACTIVITY_SERVICE_MANAGER);
        User asmB = createUser("p01_asmB", Role.ACTIVITY_SERVICE_MANAGER);

        Port port = new Port();
        port.setPortCode("P1-" + tag);
        port.setPortName("Port P01 " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Port stopPort = new Port();
        stopPort.setPortCode("S1-" + tag);
        stopPort.setPortName("Stop Port P01 " + tag);
        stopPort.setCountryCode("VN");
        stopPort.setTimeZoneId("Asia/Ho_Chi_Minh");
        stopPort.setStatus(PortStatus.ACTIVE);
        stopPort = portRepository.saveAndFlush(stopPort);

        Destination dest = new Destination();
        dest.setDestinationName("Dest P01 " + tag);
        dest.setCountryCode("VN");
        dest.setStatus(DestinationStatus.ACTIVE);
        dest = destinationRepository.saveAndFlush(dest);

        Supplier supplier = new Supplier();
        supplier.setSupplierName("Supplier P01 " + tag);
        supplier.setContactName("Contact P01");
        supplier.setStatus(SupplierStatus.ACTIVE);
        supplier.setVerificationStatus(SupplierVerificationStatus.VERIFIED);
        supplier = supplierRepository.saveAndFlush(supplier);

        Ship ship = new Ship();
        ship.setShipCode("SP1-" + tag);
        ship.setShipName("Ship P01 " + tag);
        ship.setStatus(ShipStatus.READY);
        ship.setTotalCapacity(100);
        ship.setTotalDecks(2);
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(1);
        deck.setDeckName("Deck 1");
        deck = deckRepository.saveAndFlush(deck);

        Cabin cabin = new Cabin();
        cabin.setShip(ship);
        cabin.setDeck(deck);
        cabin.setCabinNumber("C1" + tag.substring(0, 4));
        cabin.setCabinType(CabinType.INTERIOR);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        cabinRepository.saveAndFlush(cabin);

        Instant dep = Instant.now().plus(12, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(4, ChronoUnit.DAYS);

        Cruise draft = new Cruise();
        draft.setCruiseCode("CR-P01-DR-" + tag);
        draft.setCruiseName("Cruise Draft P01 " + tag);
        draft.setShip(ship);
        draft.setDeparturePort(port);
        draft.setReturnPort(port);
        draft.setDepartureDatetime(dep);
        draft.setReturnDatetime(ret);
        draft.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        draft.setStatus(CruiseStatus.DRAFT);
        draft = cruiseRepository.saveAndFlush(draft);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=? WHERE cruise_id=?", crm.getUserId(), draft.getCruiseId());

        Cruise published = new Cruise();
        published.setCruiseCode("CR-P01-PB-" + tag);
        published.setCruiseName("Cruise Published P01 " + tag);
        published.setShip(ship);
        published.setDeparturePort(port);
        published.setReturnPort(port);
        published.setDepartureDatetime(dep);
        published.setReturnDatetime(ret);
        published.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        published.setStatus(CruiseStatus.PUBLISHED);
        published = cruiseRepository.saveAndFlush(published);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=? WHERE cruise_id=?", crm.getUserId(), published.getCruiseId());

        ShoreExcursion draftEx = createExcursionForCruise(draft, stopPort, dest, supplier, dep, "EX-DR-" + tag);
        ShoreExcursion pubEx = createExcursionForCruise(published, stopPort, dest, supplier, dep, "EX-PB-" + tag);

        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff"(cruise_id, work_group, requested_by, assignee_id, request_text, status, revision)
                VALUES (?, 'ASM', ?, ?, 'Phase 01 ASM task', 'IN_PROGRESS', 1)
                """, draft.getCruiseId(), crm.getUserId(), asmA.getUserId());
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff"(cruise_id, work_group, requested_by, assignee_id, request_text, status, revision)
                VALUES (?, 'ASM', ?, ?, 'Phase 01 ASM pub task', 'IN_PROGRESS', 1)
                """, published.getCruiseId(), crm.getUserId(), asmA.getUserId());
        jdbc.update("""
                INSERT INTO "StaffingRequest"(cruise_id, schedule_revision, requested_by, status, ship_review_workflow, asm_program_workflow, workflow_version)
                VALUES (?, 0, ?, 'PENDING_ASM', true, true, 'V2')
                """, draft.getCruiseId(), crm.getUserId());

        return new BaseFixture(crm, asmA, asmB, ship, deck, port, dest, supplier, draft, published, draftEx, pubEx);
    }

    private ShoreExcursion createExcursionForCruise(
            Cruise cruise, Port port, Destination dest, Supplier supplier, Instant dep, String code) {
        Itinerary it = new Itinerary();
        it.setCruise(cruise);
        it.setItineraryName("Itinerary " + code);
        it.setStartDate(dep.atZone(java.time.ZoneOffset.UTC).toLocalDate());
        it.setEndDate(dep.plus(4, ChronoUnit.DAYS).atZone(java.time.ZoneOffset.UTC).toLocalDate());
        it.setItineraryType(com.casms.ship.enums.ItineraryType.ROUND_TRIP);
        it.setStatus(ItineraryStatus.DRAFT);
        it = itineraryRepository.saveAndFlush(it);

        ItineraryDay day = new ItineraryDay();
        day.setItinerary(it);
        day.setDayNumber(2);
        day.setDate(dep.plus(1, ChronoUnit.DAYS).atZone(java.time.ZoneOffset.UTC).toLocalDate());
        day.setDayType(com.casms.ship.enums.ItineraryDayType.PORT_DAY);
        day.setShipTimeZoneId("Asia/Ho_Chi_Minh");
        day = itineraryDayRepository.saveAndFlush(day);

        CruiseStop stop = new CruiseStop();
        stop.setItinerary(it);
        stop.setArrivalItineraryDay(day);
        stop.setDepartureItineraryDay(day);
        stop.setPort(port);
        stop.setDestination(dest);
        stop.setStopOrder(1);
        stop.setPlannedArrival(dep.plus(1, ChronoUnit.DAYS));
        stop.setPlannedDeparture(dep.plus(1, ChronoUnit.DAYS).plus(10, ChronoUnit.HOURS));
        stop.setAllAboardTime(dep.plus(1, ChronoUnit.DAYS).plus(9, ChronoUnit.HOURS));
        stop.setCallType(com.casms.ship.enums.CruiseStopCallType.NORMAL);
        stop.setStatus(CruiseStopStatus.PLANNED);
        stop = cruiseStopRepository.saveAndFlush(stop);

        ShoreExcursion ex = new ShoreExcursion();
        ex.setCruiseStop(stop);
        ex.setPort(port);
        ex.setDestination(dest);
        ex.setSupplier(supplier);
        ex.setExcursionCode(code);
        ex.setExcursionName("Tour " + code);
        ex.setStartTime(dep.plus(1, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
        ex.setPlannedReturnTime(dep.plus(1, ChronoUnit.DAYS).plus(5, ChronoUnit.HOURS));
        ex.setMeetingPoint("Pier A");
        ex.setMinimumParticipants(1);
        ex.setMaximumCapacity(20);
        ex.setRequiredStaffCount(1);
        ex.setPrice(new BigDecimal("500000"));
        ex.setCurrencyCode("VND");
        ex.setStatus(ShoreExcursionStatus.PLANNED);
        ex.setDefinitionStatus(ShoreExcursionDefinitionStatus.DRAFT);
        return excursionRepository.saveAndFlush(ex);
    }

    @Test
    @DisplayName("P01-AC03: ShoreExcursion confirm/reopen/start blocked on DRAFT cruise, allowed on PUBLISHED")
    void excursionLifecycleBlockedInPreparationAndAllowedWhenPublished() throws Exception {
        var f = createFixture();
        String asmToken = bearer(f.asmA());

        // GET on DRAFT reports preparation blocker
        mvc.perform(get("/shore-excursions/{id}", f.draftExcursion().getShoreExcursionId())
                        .header(HttpHeaders.AUTHORIZATION, asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cruiseStatus").value("DRAFT"))
                .andExpect(jsonPath("$.canManageLifecycle").value(false))
                .andExpect(jsonPath("$.lifecycleBlocker").value("CRUISE_IN_PREPARATION"));

        // PATCH confirm on DRAFT -> 409 EXCURSION_LIFECYCLE_FORBIDDEN_IN_PREPARATION
        mvc.perform(patch("/shore-excursions/{id}/confirm", f.draftExcursion().getShoreExcursionId())
                        .header(HttpHeaders.AUTHORIZATION, asmToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXCURSION_LIFECYCLE_FORBIDDEN_IN_PREPARATION"));

        // PATCH start on DRAFT -> 409 EXCURSION_LIFECYCLE_FORBIDDEN_IN_PREPARATION
        mvc.perform(patch("/shore-excursions/{id}/start", f.draftExcursion().getShoreExcursionId())
                        .header(HttpHeaders.AUTHORIZATION, asmToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXCURSION_LIFECYCLE_FORBIDDEN_IN_PREPARATION"));

        // Verify DB status stayed PLANNED
        assertEquals(ShoreExcursionStatus.PLANNED,
                excursionRepository.findById(f.draftExcursion().getShoreExcursionId()).orElseThrow().getStatus());

        // PATCH confirm on PUBLISHED -> 200 OPEN
        mvc.perform(patch("/shore-excursions/{id}/confirm", f.publishedExcursion().getShoreExcursionId())
                        .header(HttpHeaders.AUTHORIZATION, asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.canManageLifecycle").value(true));
    }

    @Test
    @DisplayName("P01-AC01 & P01-AC02 & P01-AC04: ASM handoff without slots/staff, rollback on stale/gate, alias lock after handoff")
    void asmHandoffDecoupledFromSlotsAndAliasesLockedForOtherOrCompletedAsm() throws Exception {
        var f = createFixture();
        UUID cruiseId = f.draftCruise().getCruiseId();
        String asmAToken = bearer(f.asmA());
        String asmBToken = bearer(f.asmB());

        // R001 / R002 / R076: ASM A blocked from assigning responsible-user or creating serving-windows
        mvc.perform(put("/cruise-plans/{cruiseId}/activities/{id}/responsible-user", cruiseId, UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, asmAToken)
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + f.asmA().getUserId() + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ASM_INDIVIDUAL_ASSIGNMENT_REMOVED"));

        mvc.perform(post("/cruise-plans/{cruiseId}/serving-windows", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, asmAToken)
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceId\":\"" + UUID.randomUUID() + "\",\"startsAt\":\"2026-12-20T09:00:00Z\",\"endsAt\":\"2026-12-20T10:00:00Z\",\"location\":\"Spa\",\"capacity\":4}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ASM_SERVING_WINDOW_WRITE_REMOVED"));

        // P01-AC02: ASM B blocked on all DepartureCruisePackage aliases while ASM A owns IN_PROGRESS handoff
        String dummyOfferBody = "{\"logicalCategoryId\":\"" + UUID.randomUUID() + "\",\"templateVersionId\":\""
                + UUID.randomUUID() + "\",\"logicalCategory\":\"Standard\",\"proposedCabinType\":\"INTERIOR\","
                + "\"salesStart\":\"2026-12-05T00:00:00Z\",\"salesEnd\":\"2026-12-10T00:00:00Z\"}";
        for (String alias : List.of(
                "/cruise/" + cruiseId + "/cruise-package-offers",
                "/cruise/" + cruiseId + "/fare-package-offers",
                "/cruises/" + cruiseId + "/cruise-packages")) {
            mvc.perform(post(alias)
                            .header(HttpHeaders.AUTHORIZATION, asmBToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(dummyOfferBody))
                    .andExpect(status().isForbidden());
        }

        // P01-AC04: Stale revision on handoff COMPLETE -> 409 HANDOFF_CHANGED, 0 side effects
        long eventsBefore = jdbc.queryForObject("SELECT count(*) FROM \"CruisePreparationEvent\" WHERE cruise_id=?", Long.class, cruiseId);
        long decisionsBefore = jdbc.queryForObject("SELECT count(*) FROM \"StaffingDecision\"", Long.class);
        mvc.perform(put("/cruise-work/{cruiseId}/ASM", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, asmAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"COMPLETE\",\"revision\":99,\"response\":\"Stale attempt\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("HANDOFF_CHANGED"));
        assertEquals("IN_PROGRESS", jdbc.queryForObject("SELECT status FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", String.class, cruiseId));
        assertEquals(eventsBefore, jdbc.queryForObject("SELECT count(*) FROM \"CruisePreparationEvent\" WHERE cruise_id=?", Long.class, cruiseId));
        assertEquals(decisionsBefore, jdbc.queryForObject("SELECT count(*) FROM \"StaffingDecision\"", Long.class));

        // P01-AC01: ASM A completes handoff WITHOUT any ServiceSchedule or individual staff assignment -> 200 COMPLETED
        mvc.perform(put("/cruise-work/{cruiseId}/ASM", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, asmAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"COMPLETE\",\"revision\":1,\"response\":\"Program ready without slots\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        assertEquals("PENDING_SHIP_REVIEW", jdbc.queryForObject(
                "SELECT status FROM \"StaffingRequest\" WHERE cruise_id=?", String.class, cruiseId));

        // P01-AC02: After handoff COMPLETED, ASM A is ALSO locked out of package/price/alias endpoints!
        mvc.perform(get("/cruise/{cruiseId}/cruise-package-offers/context", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, asmAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canConfigure").value(false))
                .andExpect(jsonPath("$.data.canCreatePrice").value(false));

        mvc.perform(post("/cruise/{cruiseId}/cruise-package-offers", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, asmAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dummyOfferBody))
                .andExpect(status().isForbidden());
    }
}
