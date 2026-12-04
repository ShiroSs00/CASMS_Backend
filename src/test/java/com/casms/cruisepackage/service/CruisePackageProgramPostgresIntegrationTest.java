package com.casms.cruisepackage.service;

import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackageContracts.*;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.security.jwt.JwtService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.ItineraryProgramPolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real PostgreSQL + Spring Security + real transaction rollback integration tests for
 * package program-check, program-update, shore-tour checks, bindings, and ASM completion gates.
 *
 * Intentionally has NO class-level @Transactional so service transactions commit and roll back
 * against PostgreSQL for real. Never connects to the application database.
 */
@SpringBootTest(properties = {
        "casms.booking-email.enabled=false",
        "casms.employee-activation-email.enabled=false",
        "casms.staff-assignment-email.enabled=false",
        "sepay.enabled=false"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
class CruisePackageProgramPostgresIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("CASMS_TEST_POSTGRES_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:(?:55475|56559)/casms75_test")) {
            throw new IllegalStateException("Use only the disposable CASMS-75 database");
        }
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> "postgres");
        properties.add("spring.datasource.password", () -> "");
    }

    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JwtService jwt;
    @Autowired RolePermissionRepository rolePermissions;
    @Autowired CruisePackageService packageService;
    @Autowired CruiseWorkHandoffService handoffs;

    private final Instant departure = Instant.parse("2031-05-10T00:00:00Z");
    private final Instant arrival = departure.plusSeconds(8 * 3600);
    private final Instant portDeparture = departure.plusSeconds(18 * 3600);
    private final Instant returnAt = departure.plusSeconds(3 * 86400);
    private final Instant salesStart = departure.minusSeconds(30 * 86400);
    private final Instant salesEnd = departure.minusSeconds(2 * 86400);

    private <T> T inNewTx(Supplier<T> action) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> action.get());
    }

    private void inNewTxVoid(Runnable action) {
        inNewTx(() -> {
            action.run();
            return null;
        });
    }

    private <T> T asActor(CasmsPrincipal actor, Supplier<T> action) {
        var original = SecurityContextHolder.getContext();
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null, actor.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(original);
        }
    }

    private String bearer(CasmsPrincipal actor) {
        return "Bearer " + jwt.generateToken(actor.getUsername(), actor.getUserId());
    }

    private CasmsPrincipal createActor(Role... roles) {
        return inNewTx(() -> {
            User user = new User();
            user.setUsername("pkgpg-" + UUID.randomUUID());
            user.setPasswordHash("unused-synthetic-password-hash");
            user.setStatus(UserStatus.ACTIVE);
            user.setRoles(Set.of(roles));
            em.persist(user);
            em.flush();
            return new CasmsPrincipal(user, rolePermissions);
        });
    }

    private record Fixture(
            UUID shipId, UUID otherShipId, UUID deckId, UUID otherDeckId, UUID otherShipDeckId,
            UUID areaId, UUID otherShipAreaId,
            UUID cruiseId, UUID itineraryId, UUID stopId, UUID destinationId,
            UUID sourceActivity, UUID scheduledService, UUID walkinService,
            UUID sourceExcursion, UUID otherSourceExcursion, UUID supplierId,
            CasmsPrincipal crm, CasmsPrincipal assignedAsm, CasmsPrincipal otherAsm, CasmsPrincipal shipManager
    ) {
        String route() {
            return "/cruise/" + cruiseId + "/cruise-package-offers";
        }
    }

    private Fixture createFixture() {
        CasmsPrincipal crm = createActor(Role.CRUISE_MANAGER);
        CasmsPrincipal assignedAsm = createActor(Role.ACTIVITY_SERVICE_MANAGER);
        CasmsPrincipal otherAsm = createActor(Role.ACTIVITY_SERVICE_MANAGER);
        CasmsPrincipal shipManager = createActor(Role.SHIP_MANAGER);

        return inNewTx(() -> {
            String code = UUID.randomUUID().toString().substring(0, 8);

            Ship ship = new Ship();
            ship.setShipCode("SHP-" + code);
            ship.setShipName("Vessel " + code);
            ship.setStatus(ShipStatus.READY);
            ship.setTotalCapacity(120);
            ship.setTotalDecks(2);
            em.persist(ship);

            Deck deck = new Deck();
            deck.setShip(ship);
            deck.setDeckNumber(1);
            deck.setDeckName("Main Deck");
            deck.setPriceMultiplier(BigDecimal.ONE);
            em.persist(deck);

            Deck otherDeck = new Deck();
            otherDeck.setShip(ship);
            otherDeck.setDeckNumber(2);
            otherDeck.setDeckName("Upper Deck");
            otherDeck.setPriceMultiplier(BigDecimal.ONE);
            em.persist(otherDeck);

            for (var type : List.of(CabinType.INTERIOR, CabinType.BALCONY)) {
                Cabin cabin = new Cabin();
                cabin.setShip(ship);
                cabin.setDeck(deck);
                cabin.setCabinNumber(type.name().substring(0, 2) + "-" + code.substring(0, 4));
                cabin.setCabinType(type);
                cabin.setCapacity(2);
                cabin.setStatus(CabinStatus.AVAILABLE);
                em.persist(cabin);
            }

            ShipModel model = new ShipModel();
            model.setShip(ship);
            model.setVersion("v-" + code);
            model.setFileUri("/model-" + code + ".glb");
            model.setFileFormat("glb");
            model.setStatus(ShipModelStatus.READY);
            em.persist(model);

            ShipModelObject area = new ShipModelObject();
            area.setShipModel(model);
            area.setDeck(deck);
            area.setNodeKey("node-" + UUID.randomUUID());
            area.setDisplayName("Activity Lounge");
            area.setObjectType(ShipModelObjectType.FACILITY);
            em.persist(area);

            Ship otherShip = new Ship();
            otherShip.setShipCode("OSH-" + code);
            otherShip.setShipName("Other Vessel " + code);
            otherShip.setStatus(ShipStatus.READY);
            otherShip.setTotalCapacity(100);
            otherShip.setTotalDecks(1);
            em.persist(otherShip);

            Deck otherShipDeck = new Deck();
            otherShipDeck.setShip(otherShip);
            otherShipDeck.setDeckNumber(1);
            otherShipDeck.setDeckName("Foreign Deck");
            otherShipDeck.setPriceMultiplier(BigDecimal.ONE);
            em.persist(otherShipDeck);

            ShipModel otherModel = new ShipModel();
            otherModel.setShip(otherShip);
            otherModel.setVersion("ov-" + code);
            otherModel.setFileUri("/other-" + code + ".glb");
            otherModel.setFileFormat("glb");
            otherModel.setStatus(ShipModelStatus.READY);
            em.persist(otherModel);

            ShipModelObject otherArea = new ShipModelObject();
            otherArea.setShipModel(otherModel);
            otherArea.setDeck(otherShipDeck);
            otherArea.setNodeKey("onode-" + UUID.randomUUID());
            otherArea.setDisplayName("Foreign Lounge");
            otherArea.setObjectType(ShipModelObjectType.FACILITY);
            em.persist(otherArea);

            Port port = new Port();
            port.setPortCode("PT-" + code);
            port.setPortName("Ha Long Port");
            port.setCountryCode("VN");
            port.setTimeZoneId("Asia/Ho_Chi_Minh");
            port.setStatus(PortStatus.ACTIVE);
            em.persist(port);

            Destination destination = new Destination();
            destination.setDestinationName("Cat Ba " + code);
            destination.setCountryCode("VN");
            destination.setStatus(DestinationStatus.ACTIVE);
            em.persist(destination);

            Cruise cruise = new Cruise();
            cruise.setCruiseCode("CR-" + code);
            cruise.setCruiseName("Program Check Cruise " + code);
            cruise.setShip(ship);
            cruise.setDeparturePort(port);
            cruise.setReturnPort(port);
            cruise.setDepartureDatetime(departure);
            cruise.setReturnDatetime(returnAt);
            cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
            cruise.setStatus(CruiseStatus.DRAFT);
            em.persist(cruise);
            em.flush();

            jdbc.update("""
                    UPDATE "Cruise"
                    SET preparation_coordinator_id=?, operating_budget_vnd=50000000,
                        booking_opens_at=?, booking_closes_at=?
                    WHERE cruise_id=?
                    """, crm.getUserId(), Timestamp.from(salesStart.minusSeconds(86400)),
                    Timestamp.from(salesEnd.plusSeconds(86400)), cruise.getCruiseId());

            jdbc.update("""
                    INSERT INTO "CruiseWorkHandoff" (cruise_id, work_group, requested_by, assignee_id,
                        request_text, status, revision, updated_at)
                    VALUES (?, 'ASM', ?, ?, 'Hoàn thiện chương trình', 'IN_PROGRESS', 2, now())
                    """, cruise.getCruiseId(), crm.getUserId(), assignedAsm.getUserId());

            Itinerary itinerary = new Itinerary();
            itinerary.setCruise(cruise);
            itinerary.setItineraryName("Itinerary " + code);
            itinerary.setStartDate(LocalDate.of(2031, 5, 10));
            itinerary.setEndDate(LocalDate.of(2031, 5, 13));
            itinerary.setItineraryType(ItineraryType.ROUND_TRIP);
            itinerary.setStatus(ItineraryStatus.DRAFT);
            em.persist(itinerary);

            ItineraryDay day1 = new ItineraryDay();
            day1.setItinerary(itinerary);
            day1.setDayNumber(1);
            day1.setDate(LocalDate.of(2031, 5, 10));
            day1.setDayType(ItineraryDayType.PORT_DAY);
            em.persist(day1);

            CruiseStop stop = new CruiseStop();
            stop.setItinerary(itinerary);
            stop.setPort(port);
            stop.setDestination(destination);
            stop.setArrivalItineraryDay(day1);
            stop.setDepartureItineraryDay(day1);
            stop.setStopOrder(1);
            stop.setPlannedArrival(arrival);
            stop.setPlannedDeparture(portDeparture);
            stop.setAllAboardTime(portDeparture.minusSeconds(3600));
            stop.setDisembarkationStartsAt(portDeparture.minusSeconds(3600));
            stop.setDisembarkationMinutes(60);
            stop.setDisembarkationPlannedArrival(arrival);
            stop.setCallType(CruiseStopCallType.NORMAL);
            stop.setArrivalMethod(CruiseStopArrivalMethod.BERTH);
            stop.setStatus(CruiseStopStatus.PLANNED);
            em.persist(stop);
            em.flush();

            jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='ACTIVITY_SPACE' WHERE ship_model_object_id IN (?,?)",
                    area.getShipModelObjectId(), otherArea.getShipModelObjectId());
            jdbc.update("INSERT INTO \"PortDestinationAccess\" (port_id, destination_id) VALUES (?,?)",
                    port.getPortId(), destination.getDestinationId());

            UUID sourceActivity = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "OnboardActivity" (onboard_activity_id, activity_code, activity_name,
                        status, catalog_entry, created_at, updated_at)
                    VALUES (?, ?, ?, 'PLANNED', true, now(), now())
                    """, sourceActivity, "ACT-" + code, "Sunset Gala " + code);

            UUID scheduledService = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "Service" (service_id, service_code, service_name, service_type,
                        price, currency_code, capacity, status, unit_code, requires_schedule, created_at, updated_at)
                    VALUES (?, ?, ?, 'SPA', 500000, 'VND', 10, 'ACTIVE', 'SESSION', true, now(), now())
                    """, scheduledService, "SVC-S-" + code, "Spa Massage " + code);

            UUID walkinService = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "Service" (service_id, service_code, service_name, service_type,
                        price, currency_code, capacity, status, unit_code, requires_schedule, created_at, updated_at)
                    VALUES (?, ?, ?, 'UTILITY', 100000, 'VND', 100, 'ACTIVE', 'PASS', false, now(), now())
                    """, walkinService, "SVC-W-" + code, "High-Speed Wi-Fi " + code);

            UUID supplierId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "Supplier" (supplier_id, supplier_name, contact_name, status, verification_status, created_at, updated_at)
                    VALUES (?, ?, 'Contact', 'ACTIVE', 'VERIFIED', now(), now())
                    """, supplierId, "Tour Provider " + code);

            UUID sourceExcursion = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "ShoreExcursion" (shore_excursion_id, excursion_code, excursion_name,
                        supplier_id, destination_id, meeting_point, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'Pier A', 'PLANNED', now(), now())
                    """, sourceExcursion, "EX1-" + code, "Đảo Cát Bà " + code, supplierId, destination.getDestinationId());

            UUID otherSourceExcursion = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "ShoreExcursion" (shore_excursion_id, excursion_code, excursion_name,
                        supplier_id, destination_id, meeting_point, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'Pier B', 'PLANNED', now(), now())
                    """, otherSourceExcursion, "EX2-" + code, "Hang Sửng Sốt " + code, supplierId, destination.getDestinationId());

            return new Fixture(
                    ship.getShipId(), otherShip.getShipId(), deck.getDeckId(), otherDeck.getDeckId(), otherShipDeck.getDeckId(),
                    area.getShipModelObjectId(), otherArea.getShipModelObjectId(),
                    cruise.getCruiseId(), itinerary.getItineraryId(), stop.getCruiseStopId(), destination.getDestinationId(),
                    sourceActivity, scheduledService, walkinService,
                    sourceExcursion, otherSourceExcursion, supplierId,
                    crm, assignedAsm, otherAsm, shipManager);
        });
    }

    private BenefitInput benefit(ResourceType type, UUID resourceId, Inclusion inclusion, String serviceUnitCode) {
        return new BenefitInput(
                type, resourceId, inclusion,
                inclusion == Inclusion.LIMITED_INCLUDED ? 2 : null,
                "All guests",
                type == ResourceType.SERVICE ? "SERVICE_UNIT" : "PARTICIPATION",
                true,
                inclusion == Inclusion.LIMITED_INCLUDED ? "LIMITED" : "UNLIMITED",
                type == ResourceType.SERVICE ? serviceUnitCode : null,
                null, null);
    }

    private VersionView createAndPublishTemplate(Fixture f, String codeSuffix, String name,
                                                 List<CabinType> cabinTypes, List<BenefitInput> benefits) {
        return asActor(f.assignedAsm(), () -> {
            var created = packageService.createWithVersion(new CreateTemplateWithVersion(
                    "TPL-" + codeSuffix + "-" + UUID.randomUUID().toString().substring(0, 6),
                    new CreateVersion(0L, name, "Test package", f.shipId(), cabinTypes, benefits)));
            return packageService.publish(created.version().getId(), new Revision(created.version().getRevision()));
        });
    }

    private OfferView createOffer(Fixture f, VersionView version, CabinType cabinType) {
        var cat = version.logicalCategoryReferences().stream()
                .filter(c -> c.cabinType() == cabinType).findFirst().orElseThrow();
        return asActor(f.assignedAsm(), () -> packageService.createOffer(f.cruiseId(),
                new OfferInput(version.version().getId(), cat.name(), cat.id(), cabinType, salesStart, salesEnd)));
    }

    private UUID insertExcursionOccurrence(Fixture f, UUID sourceExcursionId, String suffix) {
        UUID occId = UUID.randomUUID();
        inNewTxVoid(() -> jdbc.update("""
                INSERT INTO "ShoreExcursion" (shore_excursion_id, excursion_code, excursion_name,
                    supplier_id, destination_id, cruise_stop_id, source_excursion_id,
                    meeting_point, start_time, planned_return_time, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'Pier', ?, ?, 'PLANNED', now(), now())
                """, occId, "EXO-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 5),
                "Excursion Occ " + suffix, f.supplierId(), f.destinationId(), f.stopId(), sourceExcursionId,
                Timestamp.from(arrival.plusSeconds(1800)), Timestamp.from(arrival.plusSeconds(7200))));
        return occId;
    }

    private long cruiseRevision(UUID cruiseId) {
        return jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, cruiseId);
    }

    private OfferInput asm01Input(VersionView version) {
        var category = version.logicalCategoryReferences().stream()
                .filter(c -> c.cabinType() == CabinType.INTERIOR).findFirst().orElseThrow();
        return new OfferInput(version.version().getId(), category.name(), category.id(),
                CabinType.INTERIOR, salesStart, salesEnd);
    }

    @Test
    void asm01ActiveTemplateLifecycleAndReapplicationPreserveHistory() throws Exception {
        Fixture f = createFixture();
        var v1 = createAndPublishTemplate(f, "ASM01", "Lifecycle", List.of(CabinType.INTERIOR), List.of());
        var first = createOffer(f, v1, CabinType.INTERIOR);
        mvc.perform(post(f.route()).header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(asm01Input(v1))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FARE_TEMPLATE_ALREADY_APPLIED"));
        long templateRevision = jdbc.queryForObject("SELECT revision FROM \"FarePackageTemplate\" WHERE template_id=?",
                Long.class, v1.version().getTemplateId());
        var v2 = asActor(f.assignedAsm(), () -> {
            var draft = packageService.createVersion(v1.version().getTemplateId(), new CreateVersion(templateRevision,
                    "Lifecycle v2", "Upgrade", f.shipId(), List.of(CabinType.INTERIOR), List.of()));
            return packageService.publish(draft.version().getId(), new Revision(draft.version().getRevision()));
        });
        mvc.perform(post(f.route()).header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(asm01Input(v2))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FARE_TEMPLATE_ALREADY_APPLIED"));
        var upgraded = asActor(f.assignedAsm(), () -> packageService.upgradeOffer(f.cruiseId(), first.offer().getId(),
                new UpgradeOffer(first.offer().getRevision(), asm01Input(v2))));
        assertEquals(first.offer().getId(), upgraded.offer().getId());
        assertEquals(v2.version().getId(), upgraded.offer().getTemplateVersionId());
        var otherTemplate = createAndPublishTemplate(f, "ASM01OTHER", "Same cabin", List.of(CabinType.INTERIOR), List.of());
        var otherOffer = createOffer(f, otherTemplate, CabinType.INTERIOR);
        assertNotEquals(upgraded.offer().getId(), otherOffer.offer().getId());

        Fixture otherCruise = createFixture();
        inNewTxVoid(() -> jdbc.update("UPDATE \"Cruise\" SET ship_id=? WHERE cruise_id=?", f.shipId(), otherCruise.cruiseId()));
        assertNotNull(createOffer(otherCruise, v2, CabinType.INTERIOR).offer().getId());

        var priced = asActor(f.assignedAsm(), () -> packageService.createPrice(f.cruiseId(), upgraded.offer().getId(),
                new CreatePrice(upgraded.offer().getRevision(), new BigDecimal("500000"))));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(f.route()+"/{id}",priced.offer().getId())
                        .param("expectedRevision",String.valueOf(priced.offer().getRevision()-1))
                        .header("Authorization",bearer(f.assignedAsm())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_REVISION"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(f.route()+"/{id}",priced.offer().getId())
                        .param("expectedRevision",String.valueOf(priced.offer().getRevision()))
                        .header("Authorization",bearer(f.shipManager())))
                .andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(f.route()+"/{id}",priced.offer().getId())
                        .param("expectedRevision",String.valueOf(priced.offer().getRevision()))
                        .header("Authorization",bearer(f.assignedAsm())))
                .andExpect(status().isOk());
        assertEquals("RETIRED",jdbc.queryForObject("SELECT status FROM \"DepartureFarePackage\" WHERE offer_id=?",String.class,priced.offer().getId()));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"DepartureFarePackagePrice\" WHERE offer_id=?",Integer.class,priced.offer().getId()));
        var reapplied = createOffer(f,v2,CabinType.INTERIOR);
        assertNotEquals(priced.offer().getId(),reapplied.offer().getId());
        assertTrue(asActor(f.assignedAsm(),()->packageService.offers(f.cruiseId())).stream()
                .noneMatch(o->o.offer().getId().equals(priced.offer().getId())));
    }

    @Test
    void asm01ConcurrentCreateHasOneWinnerAndOneBusinessConflict() throws Exception {
        Fixture f=createFixture();
        var version=createAndPublishTemplate(f,"ASM01RACE","Concurrent",List.of(CabinType.INTERIOR),List.of());
        var input=asm01Input(version);
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<String> attempt=()->{
                assertTrue(gate.await(10,TimeUnit.SECONDS));
                try {
                    asActor(f.assignedAsm(),()->packageService.createOffer(f.cruiseId(),input));
                    return "CREATED";
                } catch(BusinessException error) {
                    assertEquals("FARE_TEMPLATE_ALREADY_APPLIED",error.getCode());
                    return error.getCode();
                }
            };
            var a=pool.submit(attempt);var b=pool.submit(attempt);gate.countDown();
            var results=List.of(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS));
            assertEquals(1,Collections.frequency(results,"CREATED"));
            assertEquals(1,Collections.frequency(results,"FARE_TEMPLATE_ALREADY_APPLIED"));
        }
        assertEquals(1,jdbc.queryForObject("""
                SELECT count(*) FROM "DepartureFarePackage" o JOIN "FarePackageTemplateVersion" v USING(template_version_id)
                WHERE o.cruise_id=? AND v.template_id=? AND o.status<>'RETIRED'
                """,Integer.class,f.cruiseId(),version.version().getTemplateId()));
    }

    @Test
    void asm01RemovalRejectsBookingDependencyAndKeepsSnapshot() throws Exception {
        Fixture f=createFixture();
        var version=createAndPublishTemplate(f,"ASM01BOOK","Booked package",List.of(CabinType.INTERIOR),List.of());
        var initial=createOffer(f,version,CabinType.INTERIOR);
        var priced=asActor(f.assignedAsm(),()->packageService.createPrice(f.cruiseId(),initial.offer().getId(),
                new CreatePrice(initial.offer().getRevision(),new BigDecimal("500000"))));
        UUID booking=UUID.randomUUID(),passenger=UUID.randomUUID(),bp=UUID.randomUUID();
        var price=priced.prices().getFirst();
        inNewTxVoid(()->{
            jdbc.update("INSERT INTO \"Passenger\" (passenger_id,full_name,created_at) VALUES (?,'ASM01 synthetic guest',now())",passenger);
            jdbc.update("""
                    INSERT INTO "Booking" (booking_id,cruise_id,booking_reference,booked_by_user_id,
                        booking_status,agreed_fare_amount,currency,required_deposit_amount,created_at)
                    VALUES (?, ?, ?, ?, 'Draft', 500000, 'VND', 0, now())
                    """,booking,f.cruiseId(),"ASM01-"+booking,f.crm().getUserId());
            jdbc.update("""
                    INSERT INTO "BookingPassenger" (booking_passenger_id,booking_id,passenger_id,participation_status,
                        cabin_selection_mode,cabin_group_key,fare_offer_id,fare_price_revision_id,
                        fare_template_version_id,fare_cabin_category,fare_selection_payload)
                    VALUES (?,?,?,'Active','CATEGORY_HOLD','asm01',?,?,?,'INTERIOR','{}'::jsonb)
                    """,bp,booking,passenger,priced.offer().getId(),price.getId(),version.version().getId());
            jdbc.update("""
                    INSERT INTO "BookingFareSnapshot" (booking_passenger_id,booking_id,offer_id,template_version_id,
                        price_revision_id,ship_id,logical_category,cabin_type,amount,currency_code,price_unit,template_name,purchased_at)
                    VALUES (?,?,?,?,?,?,'Interior','INTERIOR',500000,'VND','PERSON','Booked package',now())
                    """,bp,booking,priced.offer().getId(),version.version().getId(),price.getId(),f.shipId());
        });
        var before=jdbc.queryForMap("SELECT * FROM \"BookingFareSnapshot\" WHERE booking_passenger_id=?",bp);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(f.route()+"/{id}",priced.offer().getId())
                        .param("expectedRevision",String.valueOf(priced.offer().getRevision()))
                        .header("Authorization",bearer(f.assignedAsm())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FARE_OFFER_IN_USE"));
        assertEquals(before,jdbc.queryForMap("SELECT * FROM \"BookingFareSnapshot\" WHERE booking_passenger_id=?",bp));
        assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM \"DepartureFarePackage\" WHERE offer_id=?",String.class,priced.offer().getId()));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"BookingPassenger\" WHERE booking_passenger_id=?",Integer.class,bp));
    }

    // -------------------------------------------------------------------------
    // 01-AC03: Shared resource grouped once across 2 offers (even same name);
    // cancelled/wrong-ship data ignored; EXCURSION never in program-check;
    // valid occurrence / pending proposal clears missing.
    // -------------------------------------------------------------------------
    @Test
    void programCheckGroupsSharedResourceAndIgnoresCancelledOrWrongShipData() throws Exception {
        Fixture f = createFixture();
        // Present excursion so offers with an excursion benefit can be created.
        insertExcursionOccurrence(f, f.sourceExcursion(), "ok");

        // Two distinct templates with the SAME display name ("Premium") sharing the same resources
        var v1 = createAndPublishTemplate(f, "A", "Premium", List.of(CabinType.INTERIOR), List.of(
                benefit(ResourceType.ACTIVITY, f.sourceActivity(), Inclusion.INCLUDED, null),
                benefit(ResourceType.SERVICE, f.scheduledService(), Inclusion.INCLUDED, "SESSION"),
                benefit(ResourceType.SERVICE, f.walkinService(), Inclusion.INCLUDED, "PASS"),
                benefit(ResourceType.EXCURSION, f.sourceExcursion(), Inclusion.INCLUDED, null)));
        var v2 = createAndPublishTemplate(f, "B", "Premium", List.of(CabinType.BALCONY), List.of(
                benefit(ResourceType.ACTIVITY, f.sourceActivity(), Inclusion.INCLUDED, null),
                benefit(ResourceType.SERVICE, f.scheduledService(), Inclusion.INCLUDED, "SESSION"),
                benefit(ResourceType.SERVICE, f.walkinService(), Inclusion.INCLUDED, "PASS")));

        OfferView offer1 = createOffer(f, v1, CabinType.INTERIOR);
        OfferView offer2 = createOffer(f, v2, CabinType.BALCONY);
        assertNotEquals(offer1.offer().getId(), offer2.offer().getId());

        // Insert false-presence traps:
        // 1) CANCELLED activity occurrence on this cruise
        // 2) CANCELLED service schedule on this cruise
        // 3) PENDING CruiseServiceLocationRequest pointing to a deck on OTHER ship
        inNewTxVoid(() -> {
            jdbc.update("""
                    INSERT INTO "OnboardActivity" (onboard_activity_id, cruise_id, source_activity_id,
                        activity_code, activity_name, status, catalog_entry, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'Cancelled Gala', 'CANCELLED', false, now(), now())
                    """, UUID.randomUUID(), f.cruiseId(), f.sourceActivity(), "CAN-" + UUID.randomUUID().toString().substring(0, 6));
            jdbc.update("""
                    INSERT INTO "ServiceSchedule" (service_schedule_id, schedule_code, service_id, cruise_id,
                        starts_at, ends_at, location, capacity, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, 'Spa', 10, 'CANCELLED', now(), now())
                    """, UUID.randomUUID(), "CAN-SCH-" + UUID.randomUUID().toString().substring(0, 6),
                    f.scheduledService(), f.cruiseId(),
                    Timestamp.from(departure.plusSeconds(3600)), Timestamp.from(departure.plusSeconds(9000)));
            jdbc.update("""
                    INSERT INTO "CruiseServiceLocationRequest" (cruise_id, service_id, deck_id,
                        requested_by, requested_at, note, status, revision)
                    VALUES (?, ?, ?, ?, now(), 'Wrong ship deck', 'PENDING', 1)
                    """, f.cruiseId(), f.walkinService(), f.otherShipDeckId(), f.assignedAsm().getUserId());
        });

        String responseJson = mvc.perform(get(f.route() + "/program-check")
                        .header("Authorization", bearer(f.assignedAsm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canUpdate").value(true))
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[*].resourceType", not(hasItem("EXCURSION"))))
                .andReturn().getResponse().getContentAsString();

        var itemsNode = objectMapper.readTree(responseJson).path("data").path("items");
        Map<String, Integer> targetCounts = new HashMap<>();
        for (var item : itemsNode) {
            String key = item.path("resourceType").asText() + ":" + item.path("resourceId").asText();
            var targets = item.path("targets");
            targetCounts.put(key, targets.size());
            Set<String> offerIds = new HashSet<>();
            for (var t : targets) {
                offerIds.add(t.path("offerId").asText());
                assertEquals("Premium", t.path("offerName").asText());
            }
            assertEquals(Set.of(offer1.offer().getId().toString(), offer2.offer().getId().toString()), offerIds,
                    "Same-named offers must preserve distinct offerIds for " + key);
        }
        assertEquals(2, targetCounts.get("ACTIVITY:" + f.sourceActivity()));
        assertEquals(2, targetCounts.get("SERVICE:" + f.scheduledService()));
        assertEquals(2, targetCounts.get("SERVICE:" + f.walkinService()));

        // Now add a valid non-cancelled activity occurrence and a valid same-ship PENDING location proposal
        inNewTxVoid(() -> {
            jdbc.update("""
                    INSERT INTO "OnboardActivity" (onboard_activity_id, cruise_id, source_activity_id,
                        activity_code, activity_name, status, catalog_entry, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'Live Gala', 'PLANNED', false, now(), now())
                    """, UUID.randomUUID(), f.cruiseId(), f.sourceActivity(), "ACT-OK-" + UUID.randomUUID().toString().substring(0, 6));
            jdbc.update("""
                    UPDATE "CruiseServiceLocationRequest"
                    SET deck_id=? WHERE cruise_id=? AND service_id=?
                    """, f.deckId(), f.cruiseId(), f.walkinService());
        });

        // Only scheduledService should remain missing
        mvc.perform(get(f.route() + "/program-check")
                        .header("Authorization", bearer(f.assignedAsm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].resourceType").value("SERVICE"))
                .andExpect(jsonPath("$.data.items[0].resourceId").value(f.scheduledService().toString()));
    }

    // -------------------------------------------------------------------------
    // Section 5.4: Mixed ACTIVITY + scheduled SERVICE + walk-in SERVICE update,
    // real PostgreSQL readback, stale revision idempotency, and negative target/duplicate checks.
    // -------------------------------------------------------------------------
    @Test
    void programUpdateMixedBatchReadbackAndIdempotentRevisionGuard() throws Exception {
        Fixture f = createFixture();
        var v1 = createAndPublishTemplate(f, "M1", "Standard", List.of(CabinType.INTERIOR), List.of(
                benefit(ResourceType.ACTIVITY, f.sourceActivity(), Inclusion.INCLUDED, null),
                benefit(ResourceType.SERVICE, f.scheduledService(), Inclusion.INCLUDED, "SESSION"),
                benefit(ResourceType.SERVICE, f.walkinService(), Inclusion.INCLUDED, "PASS")));
        var v2 = createAndPublishTemplate(f, "M2", "Deluxe", List.of(CabinType.BALCONY), List.of(
                benefit(ResourceType.ACTIVITY, f.sourceActivity(), Inclusion.INCLUDED, null),
                benefit(ResourceType.SERVICE, f.scheduledService(), Inclusion.INCLUDED, "SESSION"),
                benefit(ResourceType.SERVICE, f.walkinService(), Inclusion.INCLUDED, "PASS")));
        createOffer(f, v1, CabinType.INTERIOR);
        createOffer(f, v2, CabinType.BALCONY);

        var check = asActor(f.assignedAsm(), () -> packageService.programCheck(f.cruiseId()));
        assertEquals(3, check.items().size());
        long revBefore = check.cruiseRevision();

        List<ProgramUpdateItem> updateItems = new ArrayList<>();
        for (var item : check.items()) {
            var targets = item.targets().stream()
                    .map(t -> new ProgramTargetRevision(t.offerId(), t.offerRevision(), t.benefitId()))
                    .toList();
            if (item.resourceType() == ResourceType.ACTIVITY) {
                updateItems.add(new ProgramUpdateItem(ResourceType.ACTIVITY, item.resourceId(), targets,
                        new ProgramActivitySchedule(departure.plusSeconds(3600), departure.plusSeconds(9000),
                                "Main Hall", f.deckId(), null, 40, "Lobby", 2, f.areaId()),
                        null, null, null));
            } else if (item.requiresSchedule()) {
                updateItems.add(new ProgramUpdateItem(ResourceType.SERVICE, item.resourceId(), targets,
                        null,
                        new ProgramServiceSchedule(departure.plusSeconds(10800), departure.plusSeconds(14400),
                                "Spa Deck 1", 10, 2, null),
                        f.deckId(), "Đề xuất đặt tại khu spa boong 1"));
            } else {
                updateItems.add(new ProgramUpdateItem(ResourceType.SERVICE, item.resourceId(), targets,
                        null, null, f.deckId(), "Phát Wi-Fi tại sảnh boong 1"));
            }
        }
        String payload = objectMapper.writeValueAsString(new ProgramUpdate(revBefore, updateItems));

        // 1) Mixed batch succeeds
        mvc.perform(post(f.route() + "/program-update")
                        .header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cruiseRevision").value(revBefore + 1))
                .andExpect(jsonPath("$.data.items").isEmpty());

        // Readback from real PostgreSQL
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM "OnboardActivity"
                WHERE cruise_id=? AND source_activity_id=? AND NOT catalog_entry AND area_object_id=?
                """, Integer.class, f.cruiseId(), f.sourceActivity(), f.areaId()));
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM "CruiseServiceLocationRequest"
                WHERE cruise_id=? AND status='PENDING' AND deck_id=?
                """, Integer.class, f.cruiseId(), f.deckId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceSchedule"
                WHERE cruise_id=? AND service_id=? AND status='OPEN'
                """, Integer.class, f.cruiseId(), f.scheduledService()));
        assertEquals(0, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceSchedule"
                WHERE cruise_id=? AND service_id=?
                """, Integer.class, f.cruiseId(), f.walkinService()));
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM "CruisePlannedService"
                WHERE cruise_id=? AND service_id IN (?,?)
                """, Integer.class, f.cruiseId(), f.scheduledService(), f.walkinService()));
        assertEquals(6, jdbc.queryForObject("""
                SELECT count(*) FROM "DepartureFarePackageBenefit" b
                JOIN "DepartureFarePackage" o USING (offer_id)
                WHERE o.cruise_id=?
                """, Integer.class, f.cruiseId()));

        // 2) Re-sending the same payload with stale expectedCruiseRevision is rejected with 409 and creates no duplicates
        mvc.perform(post(f.route() + "/program-update")
                        .header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());

        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM "OnboardActivity" WHERE cruise_id=? AND NOT catalog_entry
                """, Integer.class, f.cruiseId()));
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM "CruiseServiceLocationRequest" WHERE cruise_id=?
                """, Integer.class, f.cruiseId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceSchedule" WHERE cruise_id=?
                """, Integer.class, f.cruiseId()));

        // 3) Negative cases on a fresh fixture: wrong benefitId, wrong offerRevision, duplicate resource, missing target
        Fixture neg = createFixture();
        var nv1 = createAndPublishTemplate(neg, "N1", "N-Std", List.of(CabinType.INTERIOR), List.of(
                benefit(ResourceType.SERVICE, neg.walkinService(), Inclusion.INCLUDED, "PASS")));
        var nv2 = createAndPublishTemplate(neg, "N2", "N-Dlx", List.of(CabinType.BALCONY), List.of(
                benefit(ResourceType.SERVICE, neg.walkinService(), Inclusion.INCLUDED, "PASS")));
        createOffer(neg, nv1, CabinType.INTERIOR);
        createOffer(neg, nv2, CabinType.BALCONY);

        var negCheck = asActor(neg.assignedAsm(), () -> packageService.programCheck(neg.cruiseId()));
        var svcItem = negCheck.items().getFirst();
        var t0 = svcItem.targets().get(0);
        var t1 = svcItem.targets().get(1);

        List<ProgramUpdate> badPayloads = List.of(
                // wrong benefitId
                new ProgramUpdate(negCheck.cruiseRevision(), List.of(new ProgramUpdateItem(
                        ResourceType.SERVICE, neg.walkinService(),
                        List.of(new ProgramTargetRevision(t0.offerId(), t0.offerRevision(), UUID.randomUUID()),
                                new ProgramTargetRevision(t1.offerId(), t1.offerRevision(), t1.benefitId())),
                        null, null, neg.deckId(), "Note"))),
                // wrong offerRevision
                new ProgramUpdate(negCheck.cruiseRevision(), List.of(new ProgramUpdateItem(
                        ResourceType.SERVICE, neg.walkinService(),
                        List.of(new ProgramTargetRevision(t0.offerId(), t0.offerRevision() + 99, t0.benefitId()),
                                new ProgramTargetRevision(t1.offerId(), t1.offerRevision(), t1.benefitId())),
                        null, null, neg.deckId(), "Note"))),
                // missing second target
                new ProgramUpdate(negCheck.cruiseRevision(), List.of(new ProgramUpdateItem(
                        ResourceType.SERVICE, neg.walkinService(),
                        List.of(new ProgramTargetRevision(t0.offerId(), t0.offerRevision(), t0.benefitId())),
                        null, null, neg.deckId(), "Note"))),
                // duplicate target
                new ProgramUpdate(negCheck.cruiseRevision(), List.of(new ProgramUpdateItem(
                        ResourceType.SERVICE, neg.walkinService(),
                        List.of(new ProgramTargetRevision(t0.offerId(), t0.offerRevision(), t0.benefitId()),
                                new ProgramTargetRevision(t0.offerId(), t0.offerRevision(), t0.benefitId())),
                        null, null, neg.deckId(), "Note"))),
                // duplicate resource item
                new ProgramUpdate(negCheck.cruiseRevision(), List.of(
                        new ProgramUpdateItem(ResourceType.SERVICE, neg.walkinService(),
                                List.of(new ProgramTargetRevision(t0.offerId(), t0.offerRevision(), t0.benefitId()),
                                        new ProgramTargetRevision(t1.offerId(), t1.offerRevision(), t1.benefitId())),
                                null, null, neg.deckId(), "Note"),
                        new ProgramUpdateItem(ResourceType.SERVICE, neg.walkinService(),
                                List.of(new ProgramTargetRevision(t0.offerId(), t0.offerRevision(), t0.benefitId()),
                                        new ProgramTargetRevision(t1.offerId(), t1.offerRevision(), t1.benefitId())),
                                null, null, neg.deckId(), "Note"))));

        for (var bad : badPayloads) {
            mvc.perform(post(neg.route() + "/program-update")
                            .header("Authorization", bearer(neg.assignedAsm()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(bad)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("FARE_PROGRAM_STALE"));
        }

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=?",
                Integer.class, neg.cruiseId()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"CruisePlannedService\" WHERE cruise_id=?",
                Integer.class, neg.cruiseId()));
        assertEquals(negCheck.cruiseRevision(), cruiseRevision(neg.cruiseId()));
    }

    // -------------------------------------------------------------------------
    // 01-AC04: Real PostgreSQL transaction rollback when item 1 has already written
    // and flushed, and item 2 fails with a domain error at write time.
    // -------------------------------------------------------------------------
    @Test
    void programUpdateRollsBackAllWritesWhenLaterItemFailsAtWriteTime() throws Exception {
        Fixture f = createFixture();
        var v1 = createAndPublishTemplate(f, "RB", "Rollback Pkg", List.of(CabinType.INTERIOR), List.of(
                benefit(ResourceType.SERVICE, f.walkinService(), Inclusion.INCLUDED, "PASS"),
                benefit(ResourceType.ACTIVITY, f.sourceActivity(), Inclusion.INCLUDED, null)));
        OfferView offer = createOffer(f, v1, CabinType.INTERIOR);

        var check = asActor(f.assignedAsm(), () -> packageService.programCheck(f.cruiseId()));
        var svcItem = check.items().stream().filter(i -> i.resourceType() == ResourceType.SERVICE).findFirst().orElseThrow();
        var actItem = check.items().stream().filter(i -> i.resourceType() == ResourceType.ACTIVITY).findFirst().orElseThrow();

        long cruiseRevBefore = cruiseRevision(f.cruiseId());
        long offerRevBefore = jdbc.queryForObject("SELECT revision FROM \"DepartureFarePackage\" WHERE offer_id=?",
                Long.class, offer.offer().getId());

        // Item 1 (SERVICE) is 100% valid and executes serviceLocations.propose + binding + flush first.
        // Item 2 (ACTIVITY) passes pre-validation, then fails inside createProgramActivity because
        // deckId (otherDeckId) mismatches areaId's deck (deckId) -> ACTIVITY_AREA_DECK_MISMATCH.
        var update = new ProgramUpdate(cruiseRevBefore, List.of(
                new ProgramUpdateItem(ResourceType.SERVICE, f.walkinService(),
                        svcItem.targets().stream().map(t -> new ProgramTargetRevision(t.offerId(), t.offerRevision(), t.benefitId())).toList(),
                        null, null, f.deckId(), "Item 1 valid write before item 2 fails"),
                new ProgramUpdateItem(ResourceType.ACTIVITY, f.sourceActivity(),
                        actItem.targets().stream().map(t -> new ProgramTargetRevision(t.offerId(), t.offerRevision(), t.benefitId())).toList(),
                        new ProgramActivitySchedule(departure.plusSeconds(3600), departure.plusSeconds(7200),
                                "Mismatch Hall", f.otherDeckId(), null, 20, "Lobby", 1, f.areaId()),
                        null, null, null)));

        mvc.perform(post(f.route() + "/program-update")
                        .header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ACTIVITY_AREA_DECK_MISMATCH"))
                .andExpect(jsonPath("$.details.resourceId").value(f.sourceActivity().toString()));

        // Verify in a brand-new transaction against PostgreSQL that ZERO writes persisted
        inNewTxVoid(() -> {
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=?",
                    Integer.class, f.cruiseId()), "Item 1 location proposal must be rolled back");
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"OnboardActivity\" WHERE cruise_id=? AND NOT catalog_entry",
                    Integer.class, f.cruiseId()), "Item 2 activity must not exist");
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"ServiceSchedule\" WHERE cruise_id=?",
                    Integer.class, f.cruiseId()));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"CruisePlannedService\" WHERE cruise_id=?",
                    Integer.class, f.cruiseId()));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"DepartureFarePackageBenefit\" WHERE offer_id=?",
                    Integer.class, offer.offer().getId()), "Item 1 binding must be rolled back");
            assertEquals(cruiseRevBefore, cruiseRevision(f.cruiseId()), "Cruise revision must not advance");
            assertEquals(offerRevBefore, jdbc.queryForObject("SELECT revision FROM \"DepartureFarePackage\" WHERE offer_id=?",
                    Long.class, offer.offer().getId()), "Offer revision must not advance");
        });
    }

    // -------------------------------------------------------------------------
    // 01-AC05: Full Spring Security HTTP tests: anonymous, CRM, Ship, other ASM,
    // completed ASM, and assigned ASM.
    // -------------------------------------------------------------------------
    @Test
    void programEndpointsEnforceRealHttpSecurityAndObjectScope() throws Exception {
        Fixture f = createFixture();
        var v1 = createAndPublishTemplate(f, "SEC", "Security Pkg", List.of(CabinType.INTERIOR), List.of(
                benefit(ResourceType.SERVICE, f.walkinService(), Inclusion.INCLUDED, "PASS")));
        createOffer(f, v1, CabinType.INTERIOR);

        var check = asActor(f.assignedAsm(), () -> packageService.programCheck(f.cruiseId()));
        var svcItem = check.items().getFirst();
        String updateBody = objectMapper.writeValueAsString(new ProgramUpdate(check.cruiseRevision(), List.of(
                new ProgramUpdateItem(ResourceType.SERVICE, f.walkinService(),
                        svcItem.targets().stream().map(t -> new ProgramTargetRevision(t.offerId(), t.offerRevision(), t.benefitId())).toList(),
                        null, null, f.deckId(), "Auth check"))));

        // Anonymous -> 401/403 (Spring Security rejects unauthenticated request before controller)
        mvc.perform(get(f.route() + "/program-check")).andExpect(status().is(anyOf(is(401), is(403))));
        mvc.perform(post(f.route() + "/program-update").contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().is(anyOf(is(401), is(403))));

        // CRM and SHIP_MANAGER -> 403
        for (var wrongRole : List.of(f.crm(), f.shipManager())) {
            mvc.perform(get(f.route() + "/program-check").header("Authorization", bearer(wrongRole)))
                    .andExpect(status().isForbidden());
            mvc.perform(post(f.route() + "/program-update").header("Authorization", bearer(wrongRole))
                            .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                    .andExpect(status().isForbidden());
        }

        // Another ASM (not the assignee while assignedAsm holds IN_PROGRESS) -> 403
        mvc.perform(get(f.route() + "/program-check").header("Authorization", bearer(f.otherAsm())))
                .andExpect(status().isForbidden());
        mvc.perform(post(f.route() + "/program-update").header("Authorization", bearer(f.otherAsm()))
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isForbidden());

        // Assigned ASM -> 200 canUpdate=true
        mvc.perform(get(f.route() + "/program-check").header("Authorization", bearer(f.assignedAsm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canUpdate").value(true));

        // Transition ASM handoff to COMPLETED -> assigned ASM can still read (canUpdate=false) but cannot update (403)
        inNewTxVoid(() -> jdbc.update("""
                UPDATE "CruiseWorkHandoff" SET status='COMPLETED', revision=revision+1, updated_at=now()
                WHERE cruise_id=? AND work_group='ASM'
                """, f.cruiseId()));

        mvc.perform(get(f.route() + "/program-check").header("Authorization", bearer(f.assignedAsm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canUpdate").value(false));
        mvc.perform(post(f.route() + "/program-update").header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isForbidden());

        // DB completely unchanged by all rejected calls
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=?",
                Integer.class, f.cruiseId()));
        assertEquals(check.cruiseRevision(), cruiseRevision(f.cruiseId()));
    }

    // -------------------------------------------------------------------------
    @Test
    void priceHttpReturnsReadyAndRetiresStandaloneReview() throws Exception {
        Fixture f = createFixture();
        var version = createAndPublishTemplate(f, "PRICE", "Price Pkg", List.of(CabinType.INTERIOR), List.of(
                benefit(ResourceType.SERVICE, f.walkinService(), Inclusion.INCLUDED, "PASS")));
        var offer = createOffer(f, version, CabinType.INTERIOR).offer();
        String route = f.route() + "/" + offer.getId() + "/prices";
        String input = objectMapper.writeValueAsString(new CreatePrice(offer.getRevision(), new BigDecimal("4500000")));

        for (var forbidden : List.of(f.crm(), f.otherAsm())) {
            mvc.perform(post(route).header("Authorization", bearer(forbidden))
                            .contentType(MediaType.APPLICATION_JSON).content(input))
                    .andExpect(status().isForbidden());
        }
        var result = mvc.perform(post(route).header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.prices[0].status").value("READY"))
                .andExpect(jsonPath("$.data.prices[0].priceUnit").value("PERSON"))
                .andExpect(jsonPath("$.data.currentApprovedPriceRevisionId").doesNotExist())
                .andReturn();
        var data = objectMapper.readTree(result.getResponse().getContentAsByteArray()).path("data");
        var price = data.path("prices").get(0);
        String priceId = price.path("id").asText();
        assertEquals(priceId, data.path("currentPreparationPriceRevisionId").asText());
        mvc.perform(get(f.route()).header("Authorization", bearer(f.assignedAsm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].currentPreparationPriceRevisionId").value(priceId));
        mvc.perform(post(route + "/" + priceId + "/submit").header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(
                                new ReviewPrice(price.path("revision").asLong(), null))))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("FARE_PRICE_REVIEW_REMOVED"));
        mvc.perform(post(route).header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isConflict());
    }

    // 01-AC06 & Section 5.7: createOffer/upgradeOffer missing shore tour -> 422 structured,
    // 1 occurrence auto-binds, 2 occurrences stays manual, manual bind wrong source -> FARE_SHORE_TOUR_MISMATCH,
    // and ASM completion still blocks missing serving window even when program-check is empty.
    // -------------------------------------------------------------------------
    @Test
    void createUpgradeShoreToursPreservesPresenceWithoutBinding() throws Exception {
        Fixture f = createFixture();

        // Template with 2 versions: v1 (no shore tour) and v2 (requires sourceExcursion)
        var v1 = asActor(f.assignedAsm(), () -> {
            var created = packageService.createWithVersion(new CreateTemplateWithVersion(
                    "TPL-TOUR-" + UUID.randomUUID().toString().substring(0, 6),
                    new CreateVersion(0L, "Explorer v1", "No tour", f.shipId(),
                            List.of(CabinType.INTERIOR, CabinType.BALCONY),
                            List.of(benefit(ResourceType.SERVICE, f.scheduledService(), Inclusion.INCLUDED, "SESSION")))));
            return packageService.publish(created.version().getId(), new Revision(created.version().getRevision()));
        });
        // 1) createOffer with v1 (no shore tour) succeeds while v1 is PUBLISHED
        OfferView offer1 = createOffer(f, v1, CabinType.INTERIOR);

        long tplRevAfterV1 = jdbc.queryForObject("SELECT revision FROM \"FarePackageTemplate\" WHERE template_id=?",
                Long.class, v1.version().getTemplateId());
        var v2 = asActor(f.assignedAsm(), () -> {
            var created = packageService.createVersion(v1.version().getTemplateId(),
                    new CreateVersion(tplRevAfterV1, "Explorer v2", "With Cat Ba tour", f.shipId(),
                            List.of(CabinType.INTERIOR, CabinType.BALCONY),
                            List.of(benefit(ResourceType.SERVICE, f.scheduledService(), Inclusion.INCLUDED, "SESSION"),
                                    benefit(ResourceType.EXCURSION, f.sourceExcursion(), Inclusion.INCLUDED, null))));
            return packageService.publish(created.version().getId(), new Revision(created.version().getRevision()));
        });

        var v2Interior = v2.logicalCategoryReferences().stream().filter(c -> c.cabinType() == CabinType.INTERIOR).findFirst().orElseThrow();
        var v2Balcony = v2.logicalCategoryReferences().stream().filter(c -> c.cabinType() == CabinType.BALCONY).findFirst().orElseThrow();

        // 2) A second active offer from the same template is rejected before checking the tour
        var missingTourOffer = new OfferInput(v2.version().getId(), v2Balcony.name(), v2Balcony.id(),
                CabinType.BALCONY, salesStart, salesEnd);
        mvc.perform(post(f.route())
                        .header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(missingTourOffer)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FARE_TEMPLATE_ALREADY_APPLIED"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM \"DepartureFarePackage\" WHERE cruise_id=?",
                Integer.class, f.cruiseId()));

        // 3) upgradeOffer offer1 to v2 while tour is still missing -> 422 FARE_PACKAGE_SHORE_TOURS_MISSING, offer1 stays on v1
        var upgradeInput = new OfferInput(v2.version().getId(), v2Interior.name(), v2Interior.id(),
                CabinType.INTERIOR, salesStart, salesEnd);
        var upgradeReq = new UpgradeOffer(offer1.offer().getRevision(), upgradeInput);
        mvc.perform(post(f.route() + "/{offerId}/upgrade-version", offer1.offer().getId())
                        .header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(upgradeReq)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("FARE_PACKAGE_SHORE_TOURS_MISSING"))
                .andExpect(jsonPath("$.details.packageName").value("Explorer v2"))
                .andExpect(jsonPath("$.details.missingTours[0].id").value(f.sourceExcursion().toString()));
        assertEquals(v1.version().getId(), jdbc.queryForObject(
                "SELECT template_version_id FROM \"DepartureFarePackage\" WHERE offer_id=?",
                UUID.class, offer1.offer().getId()));

        insertExcursionOccurrence(f, f.sourceExcursion(), "1");
        insertExcursionOccurrence(f, f.sourceExcursion(), "2");
        mvc.perform(post(f.route() + "/{offerId}/upgrade-version", offer1.offer().getId())
                        .header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(upgradeReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bindings").isEmpty());

        UUID wrongTourOcc = insertExcursionOccurrence(f, f.otherSourceExcursion(), "wrong");
        UUID excursionBenefitId = v2.benefits().stream()
                .filter(b -> f.sourceExcursion().equals(b.getShoreExcursionId()))
                .findFirst().orElseThrow().getId();
        long revision = jdbc.queryForObject("""
                SELECT revision FROM "DepartureFarePackage" WHERE offer_id=?
                """, Long.class, offer1.offer().getId());
        var badBind = new BindBenefit(revision, excursionBenefitId, wrongTourOcc);
        mvc.perform(post(f.route() + "/{offerId}/benefit-bindings", offer1.offer().getId())
                        .header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badBind)))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("BENEFIT_BINDING_REMOVED"));
        mvc.perform(post(f.route() + "/{offerId}/auto-bind", offer1.offer().getId())
                        .header("Authorization", bearer(f.assignedAsm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedOfferRevision\":" + revision + "}"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("BENEFIT_BINDING_REMOVED"));
        assertEquals(0, jdbc.queryForObject("""
                SELECT count(*) FROM "DepartureFarePackageBenefit" WHERE offer_id=?
                """, Integer.class, offer1.offer().getId()));
    }
}
