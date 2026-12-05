package com.casms.cruisepackage.service;

import org.springframework.boot.test.mock.mockito.SpyBean;
import com.casms.booking.dto.request.CabinChangeRequest;
import com.casms.ship.service.CruisePlanPackageSelectionService;

import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.BookingQuoteRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.service.BookingService;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.repository.PaymentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackageContracts.*;
import com.casms.cruisepackage.entity.BookingCruisePackageBenefitSnapshot;
import com.casms.cruisepackage.entity.BookingCruisePackageSnapshot;
import com.casms.cruisepackage.repository.CruisePackageRepository;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.CruiseOpenSaleRequest;
import com.casms.ship.entity.*;
import com.casms.ship.service.CruiseService;
import com.casms.ship.enums.*;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.DepartureSaleTermsService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "casms.booking-email.enabled=false",
        "casms.employee-activation-email.enabled=false",
        "casms.staff-assignment-email.enabled=false",
        "sepay.enabled=false"
})
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
class Phase03PackageCabinAndReadinessPostgresTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("CASMS_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("CASMS_TEST_POSTGRES_USERNAME", "postgres");
        String pass = System.getenv().getOrDefault("CASMS_TEST_POSTGRES_PASSWORD", "");
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> pass);
    }

    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired RolePermissionRepository rolePermissions;
    @Autowired CruisePackageService packageService;
    @Autowired CruisePackageCabinMappingService cabinMappingService;
    @Autowired PackageCoverageService packageCoverageService;
    @Autowired CruisePackageRepository packageRepository;
    @Autowired CruiseWorkHandoffService handoffs;
    @SpyBean CruiseMainflowService mainframeService;
    @Autowired DepartureSaleTermsService saleTermsService;
    @Autowired CruiseService cruiseService;
    @Autowired CruisePlanPackageSelectionService selections;
    @Autowired BookingService bookingService;
    @Autowired BookingRepository bookingRepository;
    @Autowired BookingContractRepository bookingContractRepository;
    @Autowired PaymentRepository paymentRepository;

    private final Instant departure = Instant.parse("2032-06-10T00:00:00Z");
    private final Instant returnAt = departure.plusSeconds(3 * 86400);
    private final Instant salesStart = Instant.now().minusSeconds(3600);
    private final Instant salesEnd = departure.minusSeconds(10 * 86400);

    private <T> T inNewTx(Supplier<T> action) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> action.get());
    }

    private void inNewTxVoid(Runnable action) {
        inNewTx(() -> { action.run(); return null; });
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

    private CasmsPrincipal createActor(Role... roles) {
        return inNewTx(() -> {
            User user = new User();
            user.setUsername("p03-" + UUID.randomUUID());
            user.setPasswordHash("unused-hash");
            user.setStatus(UserStatus.ACTIVE);
            user.setRoles(Set.of(roles));
            em.persist(user);
            em.flush();
            return new CasmsPrincipal(user, rolePermissions);
        });
    }

    private record BaseFixture(
            UUID shipId, UUID deckId, UUID balconyCabinId, UUID cruiseId,
            UUID sourceActivityId, UUID reqServiceId, UUID optServiceId, UUID exclServiceId,
            CasmsPrincipal crm, CasmsPrincipal asm, CasmsPrincipal shipManager, CasmsPrincipal ops, CasmsPrincipal agent
    ) {}

    private BaseFixture createBaseFixture() {
        CasmsPrincipal crm = createActor(Role.CRUISE_MANAGER);
        CasmsPrincipal asm = createActor(Role.ACTIVITY_SERVICE_MANAGER);
        CasmsPrincipal shipManager = createActor(Role.SHIP_MANAGER);
        CasmsPrincipal ops = createActor(Role.OPERATIONS_MANAGER);
        CasmsPrincipal agent = createActor(Role.BOOKING_AGENT);

        return inNewTx(() -> {
            String code = UUID.randomUUID().toString().substring(0, 8);
            Ship ship = new Ship();
            ship.setShipCode("P03-" + code);
            ship.setShipName("Phase03 Ship " + code);
            ship.setStatus(ShipStatus.READY);
            ship.setTotalCapacity(100);
            ship.setTotalDecks(2);
            em.persist(ship);

            Deck deck = new Deck();
            deck.setShip(ship);
            deck.setDeckNumber(1);
            deck.setDeckName("Main Deck");
            deck.setPriceMultiplier(BigDecimal.ONE);
            em.persist(deck);

            Cabin balcony = new Cabin();
            balcony.setShip(ship);
            balcony.setDeck(deck);
            balcony.setCabinNumber("B-" + code.substring(0, 4));
            balcony.setCabinType(CabinType.BALCONY);
            balcony.setCapacity(2);
            balcony.setStatus(CabinStatus.AVAILABLE);
            em.persist(balcony);

            Port port = new Port();
            port.setPortCode("P3-" + code);
            port.setPortName("Ha Long " + code);
            port.setCountryCode("VN");
            port.setTimeZoneId("Asia/Ho_Chi_Minh");
            port.setStatus(PortStatus.ACTIVE);
            em.persist(port);

            Cruise cruise = new Cruise();
            cruise.setCruiseCode("CR3-" + code);
            cruise.setCruiseName("Phase03 Cruise " + code);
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
                        planned_scope='DOMESTIC',
                        booking_opens_at=?, booking_closes_at=?, sale_currency='VND'
                    WHERE cruise_id=?
                    """, crm.getUserId(), Timestamp.from(salesStart.minusSeconds(86400)),
                    Timestamp.from(salesEnd.plusSeconds(86400)), cruise.getCruiseId());

            jdbc.update("""
                    INSERT INTO "CruiseWorkHandoff" (cruise_id, work_group, requested_by, assignee_id,
                        request_text, status, revision, updated_at)
                    VALUES (?, 'ASM', ?, ?, 'Phase 03 setup', 'IN_PROGRESS', 1, now())
                    """, cruise.getCruiseId(), crm.getUserId(), asm.getUserId());

            UUID sourceActivityId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "OnboardActivity" (onboard_activity_id, activity_code, activity_name, category, start_time, end_time,
                        location, capacity, status, catalog_entry, created_at, updated_at)
                    VALUES (?, ?, ?, 'ENTERTAINMENT', NULL, NULL, NULL, 30, 'PLANNED', true, now(), now())
                    """, sourceActivityId, "ACT-" + code, "Sunset Yoga " + code);

            UUID reqServiceId = UUID.randomUUID();
            UUID optServiceId = UUID.randomUUID();
            UUID exclServiceId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "Service" (service_id, service_code, service_name, service_type, price, currency_code, status,
                        requires_schedule, unit_code, created_at, updated_at)
                    VALUES (?, ?, ?, 'SPA', 500000, 'VND', 'ACTIVE', true, 'SESSION', now(), now()),
                           (?, ?, ?, 'DINING', 300000, 'VND', 'ACTIVE', false, 'MEAL', now(), now()),
                           (?, ?, ?, 'OTHER', 200000, 'VND', 'ACTIVE', false, 'ITEM', now(), now())
                    """,
                    reqServiceId, "SVC-REQ-" + code, "Massage 60m " + code,
                    optServiceId, "SVC-OPT-" + code, "Wine Tasting " + code,
                    exclServiceId, "SVC-EXC-" + code, "Private Butler " + code);

            return new BaseFixture(ship.getShipId(), deck.getDeckId(), balcony.getCabinId(), cruise.getCruiseId(),
                    sourceActivityId, reqServiceId, optServiceId, exclServiceId, crm, asm, shipManager, ops, agent);
        });
    }

    private VersionView publishTemplate(BaseFixture f, String codeSuffix, List<BenefitInput> benefits) {
        return asActor(f.asm(), () -> {
            var created = packageService.createWithVersion(new CreateTemplateWithVersion(
                    "PKG-" + codeSuffix,
                    new CreateVersion(0L, "Package " + codeSuffix, "Desc", f.shipId(), List.of(CabinType.BALCONY), benefits)));
            return packageService.publish(created.version().getId(), new Revision(created.version().getRevision()));
        });
    }

    @Test
    void p03Ac01AndAc05_benefitResolverZeroOneTwoOccurrencesAndPreparationReadiness() {
        BaseFixture f = createBaseFixture();
        var version = publishTemplate(f, UUID.randomUUID().toString().substring(0, 6), List.of(
                new BenefitInput(ResourceType.ACTIVITY, f.sourceActivityId(), Inclusion.LIMITED_INCLUDED, 1,
                        "1 lần mỗi hành khách", "PARTICIPATION", true, "LIMITED", null, null, null),
                new BenefitInput(ResourceType.SERVICE, f.reqServiceId(), Inclusion.INCLUDED, null,
                        "Bao gồm dịch vụ spa", "SERVICE_UNIT", true, "UNLIMITED", "SESSION", null, null),
                new BenefitInput(ResourceType.SERVICE, f.optServiceId(), Inclusion.OPTIONAL, null,
                        "Tùy chọn mua thêm", "SERVICE_UNIT", false, "UNLIMITED", "MEAL", null, null),
                new BenefitInput(ResourceType.SERVICE, f.exclServiceId(), Inclusion.NOT_INCLUDED, null,
                        "Không bao gồm", "SERVICE_UNIT", false, "UNLIMITED", "ITEM", null, null)
        ));
        var category = version.logicalCategoryReferences().getFirst();

        OfferView offer = asActor(f.asm(), () -> packageService.createOffer(f.cruiseId(), new OfferInput(
                version.version().getId(), category.name(), category.id(), CabinType.BALCONY, salesStart, salesEnd)));

        // Verify deprecated manual/auto binding endpoints return 410 GONE (R019, R020)
        var bindErr = assertThrows(BusinessException.class, () -> asActor(f.asm(), () ->
                packageService.bindBenefit(f.cruiseId(), offer.offer().getId(),
                        new BindBenefit(offer.offer().getRevision(), version.benefits().getFirst().getId(), f.sourceActivityId()))));
        assertEquals(HttpStatus.GONE, bindErr.getStatus());
        assertEquals("BENEFIT_BINDING_REMOVED", bindErr.getCode());

        // 0 occurrences: preparationEligibility fails with INCLUDED_BENEFIT_UNAVAILABLE & SERVICE_NOT_AVAILABLE_ON_SHIP (NEVER BENEFIT_OCCURRENCE_UNBOUND)
        assertNotNull(offer.preparationEligibility());
        assertFalse(offer.preparationEligibility().eligible());
        assertTrue(offer.preparationEligibility().blockers().stream().noneMatch(b -> "BENEFIT_OCCURRENCE_UNBOUND".equals(b.code())));
        assertTrue(offer.preparationEligibility().blockers().stream().anyMatch(b -> "INCLUDED_BENEFIT_UNAVAILABLE".equals(b.code())));
        assertTrue(offer.preparationEligibility().blockers().stream().anyMatch(b -> "SERVICE_NOT_AVAILABLE_ON_SHIP".equals(b.code())));

        // Add 1 PLANNED activity occurrence and 1 planned service (NO ServiceSchedule slots, NO OPS price approval, NO OPEN state)
        inNewTxVoid(() -> {
            jdbc.update("""
                    INSERT INTO "OnboardActivity" (onboard_activity_id, cruise_id, source_activity_id, activity_code, activity_name,
                        category, start_time, end_time, location, capacity, status, catalog_entry, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'Sunset Yoga #1', 'ENTERTAINMENT', ?, ?, 'Deck 1', 20, 'PLANNED', false, now(), now())
                    """, UUID.randomUUID(), f.cruiseId(), f.sourceActivityId(), "ACT-O1-" + UUID.randomUUID().toString().substring(0, 6),
                    Timestamp.from(departure.plusSeconds(3600)), Timestamp.from(departure.plusSeconds(7200)));
            jdbc.update("""
                    INSERT INTO "CruisePlannedService" (cruise_id, service_id, created_by)
                    VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                    """, f.cruiseId(), f.reqServiceId(), f.asm().getUserId());
        });

        // P03-AC05: Preparation readiness is TRUE with 1 occurrence, PLANNED status, no ServiceSchedule slots, no OPS approval!
        OfferView readyOne = asActor(f.asm(), () -> packageService.offers(f.cruiseId()).getFirst());
        assertTrue(readyOne.preparationEligibility().eligible(),
                "Expected preparationEligibility=true without ServiceSchedule/OPS/OPEN, blockers=" + readyOne.preparationEligibility().blockers());

        // Add a 2nd PLANNED activity occurrence -> P03-AC01: still eligible, NO BENEFIT_OCCURRENCE_UNBOUND
        inNewTxVoid(() -> {
            jdbc.update("""
                    INSERT INTO "OnboardActivity" (onboard_activity_id, cruise_id, source_activity_id, activity_code, activity_name,
                        category, start_time, end_time, location, capacity, status, catalog_entry, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'Sunset Yoga #2', 'ENTERTAINMENT', ?, ?, 'Deck 1', 20, 'PLANNED', false, now(), now())
                    """, UUID.randomUUID(), f.cruiseId(), f.sourceActivityId(), "ACT-O2-" + UUID.randomUUID().toString().substring(0, 6),
                    Timestamp.from(departure.plusSeconds(24 * 3600 + 3600)), Timestamp.from(departure.plusSeconds(24 * 3600 + 7200)));
        });

        OfferView readyTwo = asActor(f.asm(), () -> packageService.offers(f.cruiseId()).getFirst());
        assertTrue(readyTwo.preparationEligibility().eligible());
        assertTrue(readyTwo.preparationEligibility().blockers().stream().noneMatch(b -> "BENEFIT_OCCURRENCE_UNBOUND".equals(b.code())));
    }

    @Test
    void p03Ac02_subsetProgramUpdateWithoutForcingOptionalAndUnifiedCoverage() {
        BaseFixture f = createBaseFixture();
        var version = publishTemplate(f, UUID.randomUUID().toString().substring(0, 6), List.of(
                new BenefitInput(ResourceType.ACTIVITY, f.sourceActivityId(), Inclusion.INCLUDED, null,
                        "Hoạt động bắt buộc", "PARTICIPATION", true, "UNLIMITED", null, null, null),
                new BenefitInput(ResourceType.SERVICE, f.reqServiceId(), Inclusion.INCLUDED, null,
                        "Dịch vụ bắt buộc", "SERVICE_UNIT", true, "UNLIMITED", "SESSION", null, null),
                new BenefitInput(ResourceType.SERVICE, f.optServiceId(), Inclusion.OPTIONAL, null,
                        "Dịch vụ tùy chọn", "SERVICE_UNIT", false, "UNLIMITED", "MEAL", null, null)
        ));
        var category = version.logicalCategoryReferences().getFirst();

        asActor(f.asm(), () -> packageService.createOffer(f.cruiseId(), new OfferInput(
                version.version().getId(), category.name(), category.id(), CabinType.BALCONY, salesStart, salesEnd)));

        // Unified coverage sees the applied offer's services even without a separate CruisePackageIntent row
        var coverageBefore = packageCoverageService.coverage(f.cruiseId());
        assertEquals(1, coverageBefore.summary().requiredCount());
        assertEquals(1, coverageBefore.summary().missingCount());
        assertEquals(1, coverageBefore.summary().optionalCount());

        // programCheck marks required=true for required items and required=false for OPTIONAL item
        ProgramCheck checkBefore = asActor(f.asm(), () -> packageService.programCheck(f.cruiseId()));
        assertEquals(3, checkBefore.items().size());
        var reqActivity = checkBefore.items().stream().filter(i -> i.resourceId().equals(f.sourceActivityId())).findFirst().orElseThrow();
        var reqService = checkBefore.items().stream().filter(i -> i.resourceId().equals(f.reqServiceId())).findFirst().orElseThrow();
        var optService = checkBefore.items().stream().filter(i -> i.resourceId().equals(f.optServiceId())).findFirst().orElseThrow();
        assertTrue(reqActivity.required());
        assertTrue(reqService.required());
        assertFalse(optService.required());

        // Update ONLY the required subset (skip OPTIONAL service; send service without serviceDeckId and without serviceSchedule)
        ProgramCheck checkAfter = asActor(f.asm(), () -> packageService.programUpdate(f.cruiseId(), new ProgramUpdate(
                checkBefore.cruiseRevision(),
                List.of(
                        new ProgramUpdateItem(ResourceType.ACTIVITY, reqActivity.resourceId(),
                                reqActivity.targets().stream().map(t -> new ProgramTargetRevision(t.offerId(), t.offerRevision(), t.benefitId())).toList(),
                                new ProgramActivitySchedule(departure.plusSeconds(3600), departure.plusSeconds(9000),
                                        "Deck 1 Lounge", f.deckId(), null, 20, null, 1, null),
                                null, null, null),
                        new ProgramUpdateItem(ResourceType.SERVICE, reqService.resourceId(),
                                reqService.targets().stream().map(t -> new ProgramTargetRevision(t.offerId(), t.offerRevision(), t.benefitId())).toList(),
                                null, null, null, "Cần bố trí khu Spa cho gói")
                ))));

        // Only the OPTIONAL service remains in programCheck
        assertEquals(1, checkAfter.items().size());
        assertEquals(f.optServiceId(), checkAfter.items().getFirst().resourceId());
        assertFalse(checkAfter.items().getFirst().required());

        // Unified packageCoverage agrees: 0 missing required services, 0 blocking issues for handoff
        var coverageAfter = packageCoverageService.coverage(f.cruiseId());
        assertEquals(0, coverageAfter.summary().missingCount());
        assertEquals(1, coverageAfter.summary().plannedCount());
        assertTrue(packageCoverageService.missingIssues(f.cruiseId()).isEmpty());
    }

    @Test
    void p03Ac03AndAc04_automaticCabinPoolSharedLastCabinConcurrencyAndVersionPricingIsolation() throws Exception {
        BaseFixture f = createBaseFixture();

        // 1. Verify manual Ship Manager cabin confirmation is removed (410 GONE)
        var confirmErr = assertThrows(BusinessException.class, () -> cabinMappingService.confirm(
                f.shipId(),
                new CruisePackageCabinMappingService.Confirmation(null, "fp", List.of()),
                f.shipManager()));
        assertEquals(HttpStatus.GONE, confirmErr.getStatus());
        assertEquals("CABIN_MAPPING_CONFIRMATION_REMOVED", confirmErr.getCode());

        // 2. Create TWO offers (Offer A & Offer B) sharing the SAME single BALCONY cabin on the ship (NO manual mapping!)
        var versionA1 = publishTemplate(f, "A" + UUID.randomUUID().toString().substring(0, 5), List.of(
                new BenefitInput(ResourceType.ACTIVITY, f.sourceActivityId(), Inclusion.LIMITED_INCLUDED, 1,
                        "1 lần Yoga", "PARTICIPATION", true, "LIMITED", null, null, null)));
        var versionB1 = publishTemplate(f, "B" + UUID.randomUUID().toString().substring(0, 5), List.of(
                new BenefitInput(ResourceType.ACTIVITY, f.sourceActivityId(), Inclusion.LIMITED_INCLUDED, 1,
                        "1 lần Yoga Premium", "PARTICIPATION", true, "LIMITED", null, null, null)));

        // Add 2 OPEN activity occurrences on the cruise (with a valid ShipModelObject area) so both offers are ready for Open Sale & 2-occurrence snapshot check
        inNewTxVoid(() -> {
            String sfx = UUID.randomUUID().toString().substring(0, 6);
            Ship shipRef = em.find(Ship.class, f.shipId());
            Deck deckRef = em.find(Deck.class, f.deckId());
            ShipModel model = new ShipModel();
            model.setShip(shipRef);
            model.setVersion("m-" + sfx);
            model.setFileUri("/p03-" + sfx + ".glb");
            model.setFileFormat("glb");
            model.setStatus(ShipModelStatus.READY);
            em.persist(model);

            ShipModelObject area = new ShipModelObject();
            area.setShipModel(model);
            area.setDeck(deckRef);
            area.setNodeKey("p03-node-" + sfx);
            area.setDisplayName("Yoga Deck Area");
            area.setObjectType(ShipModelObjectType.FACILITY);
            em.persist(area);
            em.flush();
            jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='ACTIVITY_SPACE' WHERE ship_model_object_id=?",
                    area.getShipModelObjectId());

            jdbc.update("""
                    INSERT INTO "OnboardActivity" (onboard_activity_id, cruise_id, source_activity_id, area_object_id, deck_id, activity_code, activity_name,
                        category, start_time, end_time, location, capacity, price, currency_code, status, catalog_entry, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, 'Yoga Slot 1', 'ENTERTAINMENT', ?, ?, 'Deck 1', 20, 0, 'VND', 'OPEN', false, now(), now()),
                           (?, ?, ?, ?, ?, ?, 'Yoga Slot 2', 'ENTERTAINMENT', ?, ?, 'Deck 1', 20, 0, 'VND', 'OPEN', false, now(), now())
                    """,
                    UUID.randomUUID(), f.cruiseId(), f.sourceActivityId(), area.getShipModelObjectId(), f.deckId(), "ACT-S1-" + sfx,
                    Timestamp.from(departure.plusSeconds(3600)), Timestamp.from(departure.plusSeconds(7200)),
                    UUID.randomUUID(), f.cruiseId(), f.sourceActivityId(), area.getShipModelObjectId(), f.deckId(), "ACT-S2-" + sfx,
                    Timestamp.from(departure.plusSeconds(86400 + 3600)), Timestamp.from(departure.plusSeconds(86400 + 7200)));
        });

        var catA = versionA1.logicalCategoryReferences().getFirst();
        var catB = versionB1.logicalCategoryReferences().getFirst();

        OfferView offerA = asActor(f.asm(), () -> packageService.createOffer(f.cruiseId(), new OfferInput(
                versionA1.version().getId(), catA.name(), catA.id(), CabinType.BALCONY, salesStart, salesEnd)));
        OfferView offerB = asActor(f.asm(), () -> packageService.createOffer(f.cruiseId(), new OfferInput(
                versionB1.version().getId(), catB.name(), catB.id(), CabinType.BALCONY, salesStart, salesEnd)));

        // Both offers automatically resolve to the SAME physical balcony cabin with zero cabinMapping blockers
        assertTrue(offerA.cabinMapping().blockers().isEmpty());
        assertEquals(List.of(f.balconyCabinId()), offerA.cabinMapping().cabinIds());
        assertTrue(offerB.cabinMapping().blockers().isEmpty());
        assertEquals(List.of(f.balconyCabinId()), offerB.cabinMapping().cabinIds());

        var invalidCap = assertThrows(BusinessException.class, () -> asActor(f.asm(),
                () -> packageService.updateSaleCaps(f.cruiseId(),offerA.offer().getId(),
                        new SaleCaps(offerA.offer().getRevision(),1,2))));
        assertEquals("FARE_CAP_EXCEEDS_CABIN_POOL",invalidCap.getCode());
        var cappedA=asActor(f.asm(), () -> packageService.updateSaleCaps(f.cruiseId(),offerA.offer().getId(),
                new SaleCaps(offerA.offer().getRevision(),1,1)));
        assertEquals(1,cappedA.offer().getMaxSaleQuantity());
        var cappedB=asActor(f.asm(), () -> packageService.updateSaleCaps(f.cruiseId(),offerB.offer().getId(),
                new SaleCaps(offerB.offer().getRevision(),1,1)));

        var firstReady = asActor(f.asm(), () -> packageService.createPrice(f.cruiseId(), offerA.offer().getId(),
                new CreatePrice(cappedA.offer().getRevision(), new BigDecimal("4500000"))));
        var historicPrice = firstReady.prices().getFirst();
        assertEquals("READY", historicPrice.getStatus());
        assertEquals(historicPrice.getId(), firstReady.currentPreparationPriceRevisionId());
        assertNull(firstReady.currentApprovedPriceRevisionId());
        for (String action : List.of("submit", "approve", "return")) {
            var retiredReview = assertThrows(BusinessException.class, () -> asActor(
                    action.equals("submit") ? f.asm() : f.ops(),
                    () -> packageService.reviewPrice(f.cruiseId(), offerA.offer().getId(), historicPrice.getId(),
                            action, new ReviewPrice(historicPrice.getRevision(), "QA"))));
            assertEquals(HttpStatus.GONE, retiredReview.getStatus());
            assertEquals("FARE_PRICE_REVIEW_REMOVED", retiredReview.getCode());
        }
        assertTrue(packageService.validPlanChoice(f.cruiseId(), offerA.offer().getId(), historicPrice.getId()));
        assertThrows(BusinessException.class, () -> packageService.preparePurchase(
                f.cruiseId(), offerA.offer().getId(), historicPrice.getId()));

        var initialSelection = asActor(f.crm(), () -> selections.save(f.cruiseId(),
                new CruisePlanPackageSelectionService.Write(0L, List.of(
                        new CruisePlanPackageSelectionService.Choice(offerA.offer().getId(), historicPrice.getId()))),
                f.crm().getUserId()));
        OfferView pricedA = createReadyAndApproveForPlan(f, firstReady, new BigDecimal("5000000"));
        var refreshedSelection = selections.read(f.cruiseId());
        assertEquals(initialSelection.selectionRevision() + 1, refreshedSelection.selectionRevision());
        assertEquals(pricedA.currentApprovedPriceRevisionId(), refreshedSelection.selections().getFirst().priceRevisionId());
        OfferView pricedB = createReadyAndApproveForPlan(f, cappedB, new BigDecimal("7000000"));
        assertEquals(2, pricedA.prices().size());
        assertEquals("READY", pricedA.prices().stream().filter(price -> price.getId().equals(historicPrice.getId()))
                .findFirst().orElseThrow().getStatus());
        assertFalse(packageService.validPlanChoice(f.cruiseId(), offerA.offer().getId(), historicPrice.getId()));

        // Supply effective catalog fixtures before freezing the commercial portion of the dossier.
        inNewTxVoid(() -> {
            jdbc.update("""
                    UPDATE "PortPassengerFeeCatalog" f SET active=false FROM "Cruise" c
                    WHERE c.cruise_id=? AND f.port_id=c.departure_port_id AND f.source_kind='INTERNAL_POLICY'
                    """, f.cruiseId());
            jdbc.update("""
                    INSERT INTO "PortPassengerFeeCatalog" (port_id,fee_code,name_vi,name_en,traffic_scope,
                        passenger_scope,charge_event,amount,currency_code,vat_included,effective_from,
                        source_ref,source_url,applicability_note)
                    SELECT c.departure_port_id,'QA-' || event,'QA port fee','QA port fee','DOMESTIC',
                        'CRUISE_PASSENGER',event,0,'VND',true,DATE '2020-01-01',
                        'QA','https://example.test/fee','QA no-charge policy'
                    FROM "Cruise" c CROSS JOIN (VALUES ('ARRIVAL'),('DEPARTURE')) e(event)
                    WHERE c.cruise_id=?
                    """, f.cruiseId());
        });
        saleTermsService.ensureApprovedForPlan(f.cruiseId(), f.ops().getUserId());

        inNewTxVoid(() -> {
            jdbc.update("""
                    INSERT INTO "CruisePlanPackageSelection" (cruise_id, revision, changed_by, changed_at)
                    VALUES (?, 1, ?, now()) ON CONFLICT (cruise_id) DO NOTHING
                    """, f.cruiseId(), f.crm().getUserId());
            for (var o : List.of(pricedA, pricedB)) {
                jdbc.update("""
                        INSERT INTO "CruisePlanPackageSelectionItem"
                            (cruise_id, offer_id, price_revision_id, template_version_id, offer_revision, commercial_revision)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (cruise_id, offer_id) DO UPDATE SET offer_revision=EXCLUDED.offer_revision
                        """, f.cruiseId(), o.offer().getId(), o.currentApprovedPriceRevisionId(),
                        o.offer().getTemplateVersionId(), o.offer().getRevision(), o.offer().getCommercialRevision());
            }
            Cruise cruiseEntity = em.find(Cruise.class, f.cruiseId());
            Itinerary itinerary = new Itinerary();
            itinerary.setCruise(cruiseEntity);
            itinerary.setItineraryName("P03 Open Itinerary");
            itinerary.setStartDate(LocalDate.of(2032, 6, 10));
            itinerary.setEndDate(LocalDate.of(2032, 6, 13));
            itinerary.setItineraryType(ItineraryType.ROUND_TRIP);
            itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);
            itinerary.setDeparturePortFacts(com.casms.ship.dto.PortFacts.capture(cruiseEntity.getDeparturePort()));
            em.persist(itinerary);

            for (int d = 0; d < 4; d++) {
                ItineraryDay day = new ItineraryDay();
                day.setItinerary(itinerary);
                day.setDayNumber(d + 1);
                day.setDate(LocalDate.of(2032, 6, 10).plusDays(d));
                day.setDayType(ItineraryDayType.SEA_DAY);
                em.persist(day);
            }
            em.flush();
            jdbc.update("UPDATE \"CruiseWorkHandoff\" SET status='COMPLETED' WHERE cruise_id=?", f.cruiseId());
            jdbc.update("""
                    UPDATE "Cruise" SET status='PUBLISHED', opened_for_sale_at=now()
                    WHERE cruise_id=?
                    """, f.cruiseId());
            jdbc.update("""
                    UPDATE "DepartureFarePackage" SET sale_requested=true, sale_enabled=true
                    WHERE offer_id IN (?, ?)
                    """, pricedA.offer().getId(), pricedB.offer().getId());
            jdbc.update("""
                    INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_by_user_id)
                    VALUES (?, ?, ?, 'BOOKING_AGENT', 'ACTIVE', ?)
                    """, UUID.randomUUID(), f.cruiseId(), f.agent().getUserId(), f.crm().getUserId());
            CruiseMainflowService rawMainflow = AopTestUtils.getTargetObject(mainframeService);
            String snap = ReflectionTestUtils.invokeMethod(rawMainflow, "planSnapshot", f.cruiseId());
            String fp = CruiseMainflowService.hash(snap);
            jdbc.update("""
                    INSERT INTO "CruisePlanReview" (cruise_id, revision, status, snapshot, fingerprint, submitted_by, submitted_at, reviewed_by, reviewed_at, ready_by, ready_at)
                    VALUES (?, 1, 'APPROVED', CAST(? AS jsonb), ?, ?, now(), ?, now(), ?, now())
                    ON CONFLICT (cruise_id) DO UPDATE SET status='APPROVED', snapshot=excluded.snapshot,
                        fingerprint=excluded.fingerprint, reviewed_by=excluded.reviewed_by, reviewed_at=now(),
                        ready_by=excluded.ready_by, ready_at=now()
                    """, f.cruiseId(), snap, fp, f.crm().getUserId(), f.ops().getUserId(), f.ops().getUserId());
            String readyFp = ReflectionTestUtils.invokeMethod(rawMainflow, "readinessFingerprint", f.cruiseId());
            jdbc.update("UPDATE \"CruisePlanReview\" SET ready_fingerprint=? WHERE cruise_id=?", readyFp, f.cruiseId());
        });
        var mfView = mainframeService.get(f.cruiseId());
        assertEquals("READY", mfView.readyStatus(), () -> "Expected READY, view=" + mfView);

        verifyCabinOnlyCommit(f);
        verifyNoFareSaleScope(f);

        // Verify preparePurchase resolves BOTH activity occurrences without multiplying quantityLimit=1
        var selectionA = packageService.preparePurchase(f.cruiseId(), pricedA.offer().getId(), pricedA.currentApprovedPriceRevisionId());
        assertEquals(1,selectionA.maxSaleQuantity());
        assertEquals(1,selectionA.maxCabins());
        assertNull(selectionA.cabinMappingId());
        assertEquals(List.of(f.balconyCabinId()), selectionA.physicalCabinIds());
        assertEquals(2, selectionA.benefits().getFirst().occurrences().size());
        assertEquals(1, selectionA.benefits().getFirst().quantityLimit());

        // Concurrency test (P03-AC03): 2 threads simultaneously book Offer A and Offer B for the SAME last BALCONY cabin
        UUID quoteA = createQuote(f, pricedA.offer().getId(), pricedA.currentApprovedPriceRevisionId());
        UUID quoteB = createQuote(f, pricedB.offer().getId(), pricedB.currentApprovedPriceRevisionId());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<String> taskA = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            return asActor(f.agent(), () -> bookAndConfirm(f, quoteA, pricedA.offer().getId(),
                    pricedA.currentApprovedPriceRevisionId(), "Guest A", "a@example.com", "+84900000001", "P-A1"));
        };
        Callable<String> taskB = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            return asActor(f.agent(), () -> bookAndConfirm(f, quoteB, pricedB.offer().getId(),
                    pricedB.currentApprovedPriceRevisionId(), "Guest B", "b@example.com", "+84900000002", "P-B1"));
        };

        Future<String> resA = pool.submit(taskA);
        Future<String> resB = pool.submit(taskB);
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();
        String outcomeA = resA.get(15, TimeUnit.SECONDS);
        String outcomeB = resB.get(15, TimeUnit.SECONDS);
        pool.shutdownNow();

        long okCount = List.of(outcomeA, outcomeB).stream().filter(s -> s.startsWith("OK:")).count();
        long errCount = List.of(outcomeA, outcomeB).stream().filter(s -> s.startsWith("ERR:")).count();
        assertEquals(1, okCount, "Exactly 1 offer should win the last shared BALCONY cabin; outcomes=" + List.of(outcomeA, outcomeB));
        assertEquals(1, errCount, "Second competing offer must fail without overselling; outcomes=" + List.of(outcomeA, outcomeB));

        // Verify exhausted cabin pool reports CABIN_INVENTORY_EXHAUSTED (distinct from misconfiguration)
        OfferView afterSoldOut = asActor(f.asm(), () -> packageService.offers(f.cruiseId()).stream()
                .filter(o -> o.offer().getId().equals(pricedA.offer().getId())).findFirst().orElseThrow());
        assertTrue(afterSoldOut.eligibility().blockers().stream().anyMatch(b -> "CABIN_INVENTORY_EXHAUSTED".equals(b.code())),
                "Expected CABIN_INVENTORY_EXHAUSTED after last cabin booked, blockers=" + afterSoldOut.eligibility().blockers());

        // P03-AC04: Historical booking snapshot is preserved and v1 approved price never applies to upgraded v2!
        UUID winnerBookingId = UUID.fromString((outcomeA.startsWith("OK:") ? outcomeA : outcomeB).substring(3));
        UUID winnerOfferId = outcomeA.startsWith("OK:") ? pricedA.offer().getId() : pricedB.offer().getId();
        UUID winnerTemplateId = outcomeA.startsWith("OK:") ? versionA1.version().getTemplateId() : versionB1.version().getTemplateId();
        BigDecimal winnerAmount = outcomeA.startsWith("OK:") ? new BigDecimal("5000000") : new BigDecimal("7000000");

        // Re-open cruise, plan review, and ASM handoff to DRAFT/IN_PROGRESS to simulate template/offer upgrade on a new commercial version
        inNewTxVoid(() -> {
            jdbc.update("UPDATE \"Cruise\" SET status='DRAFT' WHERE cruise_id=?", f.cruiseId());
            jdbc.update("UPDATE \"CruisePlanReview\" SET status='DRAFT' WHERE cruise_id=?", f.cruiseId());
            jdbc.update("UPDATE \"CruiseWorkHandoff\" SET status='IN_PROGRESS' WHERE cruise_id=?", f.cruiseId());
        });

        var templateV2 = asActor(f.asm(), () -> {
            var tpl = packageService.templates().stream().filter(t -> t.getId().equals(winnerTemplateId)).findFirst().orElseThrow();
            var v2 = packageService.createVersion(tpl.getId(), new CreateVersion(
                    tpl.getRevision(), "Package v2 Upgraded", "Updated terms", f.shipId(), List.of(CabinType.BALCONY),
                    List.of(new BenefitInput(ResourceType.ACTIVITY, f.sourceActivityId(), Inclusion.LIMITED_INCLUDED, 2,
                            "2 lần Yoga mới", "PARTICIPATION", true, "LIMITED", null, null, null))));
            return packageService.publish(v2.version().getId(), new Revision(v2.version().getRevision()));
        });
        var catV2 = templateV2.logicalCategoryReferences().getFirst();
        OfferView latestWinnerOffer = asActor(f.asm(), () -> packageService.offers(f.cruiseId()).stream()
                .filter(o -> o.offer().getId().equals(winnerOfferId)).findFirst().orElseThrow());
        OfferView upgradedOffer = asActor(f.asm(), () -> packageService.upgradeOffer(
                f.cruiseId(), winnerOfferId, new UpgradeOffer(latestWinnerOffer.offer().getRevision(),
                        new OfferInput(templateV2.version().getId(), catV2.name(), catV2.id(), CabinType.BALCONY, salesStart, salesEnd))));

        // Old approved price NEVER applies to upgraded v2!
        assertNull(upgradedOffer.currentApprovedPriceRevisionId(), "Approved price from v1 must NOT apply to v2");
        assertEquals("DRAFT", upgradedOffer.offer().getStatus());
        assertFalse(upgradedOffer.offer().isSaleEnabled());

        // Historical booking snapshot retains v1 price, name, and quantityLimit=1!
        inNewTxVoid(() -> {
            UUID passengerId = jdbc.queryForObject(
                    "SELECT booking_passenger_id FROM \"BookingPassenger\" WHERE booking_id = ? LIMIT 1",
                    UUID.class, winnerBookingId);
            BookingCruisePackageSnapshot snap = packageRepository.find(BookingCruisePackageSnapshot.class, passengerId, false);
            assertNotNull(snap);
            assertEquals(0, winnerAmount.compareTo(snap.getAmount()));
            List<BookingCruisePackageBenefitSnapshot> bSnaps = packageRepository.purchasedBenefits(passengerId);
            assertEquals(1, bSnaps.size());
            assertEquals(1, bSnaps.getFirst().getQuantityLimit());
        });
    }

    private void verifyNoFareSaleScope(BaseFixture fixture) {
        // Keep real sale/catalog/availability paths while isolating the approved-workforce gate.
        var target = AopTestUtils.<CruiseMainflowService>getTargetObject(mainframeService);
        org.mockito.Mockito.doReturn(true).when(target).isReady(fixture.cruiseId());
        org.mockito.Mockito.doCallRealMethod().when(mainframeService).approvedRoomRates(fixture.cruiseId());
        var tx = new TransactionTemplate(txManager);
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.update("""
                    DELETE FROM "CruisePlanPackageSelectionItem" WHERE cruise_id=?
                    """, fixture.cruiseId());
            jdbc.update("""
                    INSERT INTO "StaffingRequest" (cruise_id,schedule_revision,requested_by,status,workflow_version,
                        ship_review_workflow,asm_program_workflow)
                    SELECT cruise_id,revision,?,'PENDING_ASM','V3',true,true FROM "Cruise" WHERE cruise_id=?
                    """, fixture.crm().getUserId(), fixture.cruiseId());
            jdbc.update("""
                    UPDATE "Cruise" SET opened_for_sale_at=NULL,sale_scope=NULL,sale_event_identity=NULL
                    WHERE cruise_id=?
                    """, fixture.cruiseId());
            String roomSnapshot = ReflectionTestUtils.invokeMethod(target, "planSnapshot", fixture.cruiseId(), true, true);
            jdbc.update("""
                    UPDATE "CruisePlanReview" SET revision=2, submitted_revision=1,
                        snapshot=?::jsonb, fingerprint=?
                    WHERE cruise_id=?
                    """, roomSnapshot, CruiseMainflowService.hash(roomSnapshot), fixture.cruiseId());
            BigDecimal roomPrice = mainframeService.approvedRoomRates(fixture.cruiseId())
                    .get(CabinType.BALCONY).roomAmountVnd();
            var ready = asActor(fixture.ops(), () -> cruiseService.validateSaleReadiness(
                    fixture.cruiseId(), "CABIN_ONLY", Set.of(), Set.of()));
            assertTrue(ready.isReady(), () -> "Cabin-only preflight " + ready.getBlockers());
            var input = new CruiseOpenSaleRequest();
            input.setExpectedRevision(ready.getCruiseRevision());
            input.setSaleScope("CABIN_ONLY");
            input.setFingerprint(ready.getFingerprint());
            input.setEventIdentity("QA-CABIN-ONLY-" + UUID.randomUUID());
            var opened = asActor(fixture.ops(), () -> cruiseService.openSale(fixture.cruiseId(),input,fixture.ops().getUserId()));
            assertEquals("CABIN_ONLY",opened.getSaleScope());
            assertTrue(packageService.requestedSaleOfferIds(fixture.cruiseId()).isEmpty());
            var publicSale = cruiseService.getPublicSellability(fixture.cruiseId());
            assertEquals("OPEN_FOR_SALE",publicSale.getSaleState());
            assertEquals("CABIN_ONLY",publicSale.getSaleScope());
            var balcony = publicSale.getCabinTypes().stream().filter(item -> item.getCabinType()==CabinType.BALCONY)
                    .findFirst().orElseThrow();
            assertTrue(balcony.isSellable());
            assertEquals(2,balcony.getAvailableSlots());
            assertEquals(0,roomPrice.compareTo(balcony.getApprovedRoomPriceVnd()));
            var quoted = asActor(fixture.agent(), () -> bookingService.createQuote(BookingQuoteRequest.builder()
                    .cruiseId(fixture.cruiseId()).currency("VND").paymentPlan(PaymentPlan.FULL).cabinOnly(true)
                    .passengers(List.of(PassengerQuoteItem.builder().cabinId(fixture.balconyCabinId()).build()))
                    .build(), fixture.agent()));
            assertEquals(0,roomPrice.compareTo(quoted.getSubtotalAmount()));
        });
        org.mockito.Mockito.doCallRealMethod().when(target).isReady(fixture.cruiseId());
    }

    private void verifyCabinOnlyCommit(BaseFixture fixture) {
        var rate = new BigDecimal("3300000");
        org.mockito.Mockito.doReturn(java.util.Map.of(CabinType.BALCONY,
                        new CruiseMainflowService.ApprovedRoomRate(rate, 8L)))
                .when(mainframeService).approvedRoomRates(fixture.cruiseId());
        var tx = new TransactionTemplate(txManager);
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            asActor(fixture.agent(), () -> {
                var quoteInput = BookingQuoteRequest.builder().cruiseId(fixture.cruiseId()).currency("VND")
                        .cabinOnly(true).paymentPlan(PaymentPlan.FULL).passengers(List.of(
                                PassengerQuoteItem.builder().cabinId(fixture.balconyCabinId()).build(),
                                PassengerQuoteItem.builder().cabinId(fixture.balconyCabinId()).build())).build();
                var firstQuote = bookingService.createQuote(quoteInput, fixture.agent());
                var secondQuote = bookingService.createQuote(quoteInput, fixture.agent());
                assertEquals(0,rate.compareTo(firstQuote.getSubtotalAmount()));
                assertEquals(8L, firstQuote.getLineItems().getFirst().getRoomRateApprovalRevision());
                var contact = new PassengerBookingItemRequest();
                contact.setFullName("QA private cabin");
                contact.setDateOfBirth(LocalDate.of(1990, 1, 1));
                contact.setNationality("VNM");
                contact.setDocumentNumber("P-ROOM-QA");
                contact.setEmail("qa-private-cabin@example.com");
                contact.setPhoneNumber("+84900000003");
                contact.setCabinId(fixture.balconyCabinId());
                var request = new BookingCreateRequest();
                request.setCruiseId(fixture.cruiseId());
                request.setCurrency("VND");
                request.setCabinOnly(true);
                request.setQuoteId(firstQuote.getQuoteId());
                var companion = new PassengerBookingItemRequest();
                companion.setFullName("QA cabin companion");
                companion.setDateOfBirth(LocalDate.of(1992,2,2));
                companion.setNationality("VNM");
                companion.setDocumentNumber("P-ROOM-QA-2");
                companion.setCabinId(fixture.balconyCabinId());
                request.setPassengers(List.of(contact,companion));
                var booking = bookingService.createBooking(request, fixture.agent());
                assertEquals(0,booking.getAgreedFareAmount().compareTo(firstQuote.getTotalAmount()));
                var secondCabin = new Cabin();
                secondCabin.setShip(em.getReference(Ship.class,fixture.shipId()));
                secondCabin.setDeck(em.getReference(Deck.class,fixture.deckId()));
                secondCabin.setCabinNumber("QA-MOVE");
                secondCabin.setCabinType(CabinType.BALCONY);
                secondCabin.setCapacity(2);
                secondCabin.setStatus(CabinStatus.AVAILABLE);
                em.persist(secondCabin);
                em.flush();

                var move = new CabinChangeRequest();
                move.setBookingPassengerId(booking.getPassengers().getFirst().getBookingPassengerId());
                move.setNewCabinId(secondCabin.getCabinId());
                move.setAssignWholeGroup(true);
                var moved = bookingService.changeCabin(move,fixture.agent());
                assertEquals(2,moved.getPassengers().size());
                assertTrue(moved.getPassengers().stream().allMatch(p -> secondCabin.getCabinId().equals(p.getCabinId())));
                assertEquals(0,moved.getAgreedFareAmount().compareTo(firstQuote.getTotalAmount()));
                assertEquals(booking.getHoldExpiresAt(),moved.getHoldExpiresAt());
                bookingService.changeCabin(move,fixture.agent());
                int history = jdbc.queryForObject("""
                        SELECT count(*) FROM "CabinAssignment" a JOIN "BookingPassenger" p USING (booking_passenger_id)
                        WHERE p.booking_id=?
                        """, Integer.class,booking.getBookingId());
                assertEquals(4,history);
                move.setNewCabinId(fixture.balconyCabinId());
                bookingService.changeCabin(move,fixture.agent());
                var readinessTarget = AopTestUtils.<CruiseMainflowService>getTargetObject(mainframeService);
                String plan = readinessTarget.planSnapshot(fixture.cruiseId());
                jdbc.update("""
                        UPDATE "CruisePlanReview" SET snapshot=?::jsonb,fingerprint=? WHERE cruise_id=?
                        """, plan,CruiseMainflowService.hash(plan),fixture.cruiseId());
                String readyFingerprint = ReflectionTestUtils.invokeMethod(readinessTarget, "readinessFingerprint", fixture.cruiseId());
                jdbc.update("""
                        UPDATE "CruisePlanReview" SET ready_fingerprint=? WHERE cruise_id=?
                        """, readyFingerprint,fixture.cruiseId());
                request.setQuoteId(secondQuote.getQuoteId());
                assertEquals("CABIN_OVERCAPACITY", assertThrows(BusinessException.class,
                        () -> bookingService.createBooking(request, fixture.agent())).getCode());
                return null;
            });
        });
    }

    private OfferView createReadyAndApproveForPlan(BaseFixture f, OfferView offer, BigDecimal amount) {
        OfferView withPrice = asActor(f.asm(), () -> packageService.createPrice(
                f.cruiseId(), offer.offer().getId(), new CreatePrice(offer.offer().getRevision(), amount)));
        var price = withPrice.prices().getFirst();
        assertEquals("READY", price.getStatus());
        assertTrue(packageService.validPlanChoice(f.cruiseId(), offer.offer().getId(), price.getId()));
        asActor(f.ops(), () -> {
            packageService.approveForPlan(f.cruiseId(), offer.offer().getId(), price.getId(), f.ops().getUserId());
            return null;
        });
        return asActor(f.asm(), () -> packageService.offers(f.cruiseId()).stream()
                .filter(o -> o.offer().getId().equals(offer.offer().getId())).findFirst().orElseThrow());
    }

    private UUID createQuote(BaseFixture f, UUID offerId, UUID priceId) {
        return asActor(f.agent(), () -> bookingService.createQuote(
                BookingQuoteRequest.builder()
                        .cruiseId(f.cruiseId())
                        .currency("VND")
                        .paymentPlan(PaymentPlan.FULL)
                        .passengers(List.of(PassengerQuoteItem.builder()
                                .farePackageOfferId(offerId)
                                .farePackagePriceRevisionId(priceId)
                                .cabinSelectionMode(CabinSelectionMode.CATEGORY_HOLD)
                                .cabinGroupKey("G1")
                                .build()))
                        .build(),
                f.agent()).getQuoteId());
    }

    private String bookAndConfirm(BaseFixture f, UUID quoteId, UUID offerId, UUID priceId,
            String name, String email, String phone, String docNo) {
        try {
            PassengerBookingItemRequest p = new PassengerBookingItemRequest();
            p.setFullName(name);
            p.setDateOfBirth(LocalDate.of(1990, 1, 1));
            p.setNationality("VNM");
            p.setDocumentNumber(docNo);
            p.setEmail(email);
            p.setPhoneNumber(phone);
            p.setFarePackageOfferId(offerId);
            p.setFarePackagePriceRevisionId(priceId);
            p.setCabinSelectionMode(CabinSelectionMode.CATEGORY_HOLD);
            p.setCabinGroupKey("G1");

            BookingCreateRequest req = new BookingCreateRequest();
            req.setCruiseId(f.cruiseId());
            req.setCurrency("VND");
            req.setPaymentPlan(PaymentPlan.FULL);
            req.setQuoteId(quoteId);
            req.setPassengers(List.of(p));

            var created = bookingService.createBooking(req, f.agent());
            UUID bookingId = created.getBookingId();
            inNewTxVoid(() -> {
                BookingContract contract = bookingContractRepository.findByBookingBookingId(bookingId).orElseThrow();
                contract.setStatus(BookingContractStatus.Accepted);
                bookingContractRepository.save(contract);

                Booking fresh = bookingRepository.findById(bookingId).orElseThrow();
                Payment pay = new Payment();
                pay.setBooking(fresh);
                pay.setRequestedAmount(fresh.getRequiredDepositAmount());
                pay.setConfirmedAmount(fresh.getRequiredDepositAmount());
                pay.setRequestedAt(Instant.now());
                pay.setConfirmedAt(Instant.now());
                pay.setStatus(PaymentStatus.Confirmed);
                pay.setOperationType(PaymentOperationType.Collect);
                pay.setPaymentMethod(PaymentMethod.Cash);
                pay.setCurrency(fresh.getCurrency());
                pay.setIdempotencyKey("P03-" + UUID.randomUUID());
                pay.setInternalReceiptReference("RCPT-" + docNo);
                paymentRepository.save(pay);
            });
            bookingService.confirm(bookingId, f.agent());
            return "OK:" + bookingId;
        } catch (BusinessException ex) {
            return "ERR:" + ex.getCode();
        }
    }
}
