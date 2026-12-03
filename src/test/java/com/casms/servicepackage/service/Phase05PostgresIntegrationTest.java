package com.casms.servicepackage.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.service.CruisePackageEntitlementService;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.entity.CruiseServiceOperationalWindow;
import com.casms.servicepackage.entity.Service;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.enums.ServiceRequestStatus;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.servicepackage.enums.ServiceUsagePolicy;
import com.casms.servicepackage.repository.CruiseServiceOperationalWindowRepository;
import com.casms.servicepackage.repository.ServiceRepository;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.DeckServiceAssignment;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.DeckServiceAssignmentRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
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
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Isolated real-PostgreSQL QA verification for Phase 05 (R089, R091-R107).
 * Covers all 10 mandatory QA cases: migrations (fresh + V27->V28 upgrade),
 * lifecycle/quota/no-show/cross-midnight, real concurrent transactions & barriers,
 * shared pool concurrency/adjacent/closed-holds/legacy-bypass/cruise-isolation,
 * snapshot immutability, Spring Security scope/permissions, and idempotency/rollback.
 */
@SpringBootTest(properties = {
        "casms.booking-email.enabled=false",
        "casms.employee-activation-email.enabled=false",
        "casms.staff-assignment-email.enabled=false",
        "sepay.enabled=false"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
class Phase05PostgresIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("CASMS_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("CASMS_TEST_POSTGRES_USERNAME", "postgres");
        String pass = System.getenv().getOrDefault("CASMS_TEST_POSTGRES_PASSWORD", "");
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> pass);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager txManager;
    @Autowired ServiceRequestService requestService;
    @Autowired ServiceRosterService rosterService;
    @Autowired FixedServiceSlotService fixedSlotService;
    @Autowired ServiceScheduleManagementService scheduleManagement;
    @Autowired CruisePackageEntitlementService entitlementService;
    @Autowired ServiceUsageQuotaService quotaService;
    @Autowired ServiceRequestRepository requestRepo;
    @Autowired ServiceScheduleRepository scheduleRepo;
    @Autowired ServiceRepository serviceRepo;
    @Autowired CruiseRepository cruiseRepo;
    @Autowired ShipRepository shipRepo;
    @Autowired DeckRepository deckRepo;
    @Autowired PortRepository portRepo;
    @Autowired DeckServiceAssignmentRepository deckServiceRepo;
    @Autowired CruiseServiceOperationalWindowRepository opWindowRepo;

    private <T> T inNewTx(Supplier<T> action) {
        var tx = new TransactionTemplate(txManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx.execute(status -> action.get());
    }

    private void inNewTxVoid(Runnable action) {
        inNewTx(() -> {
            action.run();
            return null;
        });
    }

    private static void requireExpectedRaceRejection(Exception failure, String expected) {
        if ("SLOT_FULL".equals(expected)) {
            assertInstanceOf(IllegalStateException.class,failure);
            assertEquals("Requested quantity exceeds remaining schedule capacity",failure.getMessage());
        } else if ("INVALID_TRANSITION".equals(expected)) {
            assertInstanceOf(IllegalStateException.class,failure);
            assertEquals("Invalid service request transition",failure.getMessage());
        } else {
            assertEquals(expected,assertInstanceOf(BusinessException.class,failure).getCode());
        }
    }

    private static String tag() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private static UsernamePasswordAuthenticationToken authOf(UUID userId, String username, Set<Role> roles, String... authorities) {
        var granted = new ArrayList<SimpleGrantedAuthority>();
        for (Role r : roles) {
            granted.add(new SimpleGrantedAuthority("ROLE_" + r.name()));
            granted.add(new SimpleGrantedAuthority(r.name()));
        }
        for (String a : authorities) granted.add(new SimpleGrantedAuthority(a));
        User user = new User();
        user.setUserId(userId);
        user.setUsername(username);
        user.setPasswordHash("pw");
        user.setStatus(UserStatus.ACTIVE);
        user.setRoles(roles);
        var principal = new CasmsPrincipal(user, null);
        return new UsernamePasswordAuthenticationToken(principal, null, granted);
    }

    record Fixture(UUID shipId, UUID deckId, UUID portId, UUID cruiseId, UUID serviceId,
                   UUID opsUserId, UUID staffUserId, UUID passengerUserId, UUID passengerId,
                   UUID bookingId, UUID bookingPassengerId, UUID grantId,
                   UUID fareOfferId, UUID fareTemplateVersionId, UUID farePriceRevisionId, UUID sourceBenefitId) {}

    private Fixture createBaseFixture(CruiseStatus cruiseStatus, BigDecimal price, String currency,
                                      String unitCode, ServiceUsagePolicy usagePolicy, Integer usageLimit,
                                      String fareInclusion, Integer fareLimit) {
        return inNewTx(() -> {
            String t = tag();
            Ship ship = new Ship();
            ship.setShipCode("S-" + t);
            ship.setShipName("QA Ship " + t);
            ship.setStatus(ShipStatus.READY);
            ship.setTotalCapacity(200);
            ship.setTotalDecks(2);
            ship = shipRepo.saveAndFlush(ship);

            Deck deck = new Deck();
            deck.setShip(ship);
            deck.setDeckName("Deck 1 " + t);
            deck.setDeckNumber(1);
            deck = deckRepo.saveAndFlush(deck);

            Port port = new Port();
            port.setPortCode("P-" + t);
            port.setPortName("QA Port " + t);
            port.setCountryCode("VN");
            port.setTimeZoneId("Asia/Ho_Chi_Minh");
            port.setStatus(PortStatus.ACTIVE);
            port = portRepo.saveAndFlush(port);

            Cruise cruise = new Cruise();
            cruise.setCruiseCode("C-" + t);
            cruise.setCruiseName("QA Cruise " + t);
            cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
            cruise.setShip(ship);
            cruise.setDeparturePort(port);
            cruise.setReturnPort(port);
            cruise.setStatus(cruiseStatus);
            if (cruiseStatus == CruiseStatus.IN_PROGRESS) {
                cruise.setDepartureDatetime(Instant.now().minus(1, ChronoUnit.DAYS));
            } else {
                cruise.setDepartureDatetime(Instant.now().plus(1, ChronoUnit.HOURS));
            }
            cruise.setReturnDatetime(Instant.now().plus(5, ChronoUnit.DAYS));
            cruise = cruiseRepo.saveAndFlush(cruise);

            Service svc = new Service();
            svc.setServiceCode("SV-" + t);
            svc.setServiceName("QA Spa " + t);
            svc.setServiceType("WELLNESS");
            svc.setPrice(price);
            svc.setCurrencyCode(currency);
            svc.setCapacity(20);
            svc.setRequiresSchedule(true);
            svc.setCanBuyPreCruise(true);
            svc.setCanBuyOnboard(true);
            svc.setCanSellIndependently(true);
            svc.setUnitCode(unitCode);
            svc.setPreCruiseUsagePolicy(usagePolicy);
            svc.setPreCruiseUsageLimit(usageLimit);
            svc.setUsageTimeZone("Asia/Ho_Chi_Minh");
            svc.setDurationMinutes(60);
            svc.setAdvanceNoticeMinutes(0);
            svc.setStatus(ServiceStatus.ACTIVE);
            svc = serviceRepo.saveAndFlush(svc);

            DeckServiceAssignment dsa = new DeckServiceAssignment();
            dsa.setDeck(deck);
            dsa.setService(svc);
            deckServiceRepo.saveAndFlush(dsa);

            User opsUser = new User();
            opsUser.setUsername("ops-" + t);
            opsUser.setPasswordHash("x");
            opsUser.setStatus(UserStatus.ACTIVE);
            em.persist(opsUser);

            User staffUser = new User();
            staffUser.setUsername("staff-" + t);
            staffUser.setPasswordHash("x");
            staffUser.setStatus(UserStatus.ACTIVE);
            staffUser.setRoles(Set.of(Role.ONBOARD_STAFF));
            em.persist(staffUser);

            User paxUser = new User();
            paxUser.setUsername("pax-" + t);
            paxUser.setPasswordHash("x");
            paxUser.setStatus(UserStatus.ACTIVE);
            em.persist(paxUser);

            Passenger pax = new Passenger();
            pax.setUser(paxUser);
            pax.setFullName("Guest " + t);
            em.persist(pax);

            Booking booking = new Booking();
            booking.setCruise(cruise);
            booking.setBookedByUser(paxUser);
            booking.setBookingReference("BK-" + t);
            booking.setBookingStatus(BookingStatus.Confirmed);
            booking.setAgreedFareAmount(BigDecimal.ZERO);
            booking.setRequiredDepositAmount(BigDecimal.ZERO);
            booking.setCurrency(currency);
            em.persist(booking);
            em.flush();

            UUID offerId = null, templateVersionId = null, priceRevisionId = null, sourceBenefitId = null;
            if (fareInclusion != null) {
                UUID templateId = UUID.randomUUID();
                templateVersionId = UUID.randomUUID();
                sourceBenefitId = UUID.randomUUID();
                offerId = UUID.randomUUID();
                priceRevisionId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO "FarePackageTemplate"(template_id, template_code, created_by, created_at)
                        VALUES (?, ?, ?, now())
                        """, templateId, "TPL-" + t, opsUser.getUserId());
                jdbc.update("""
                        INSERT INTO "FarePackageTemplateVersion"(template_version_id, template_id, version_number, name,
                            logical_categories, status, created_at)
                        VALUES (?, ?, 1, ?, '["BALCONY"]'::jsonb, 'PUBLISHED', now())
                        """, templateVersionId, templateId, "QA Package " + t);
                String usagePolicyStr = "LIMITED_INCLUDED".equals(fareInclusion) ? "LIMITED"
                        : "INCLUDED".equals(fareInclusion) ? "UNLIMITED" : null;
                jdbc.update("""
                        INSERT INTO "FarePackageBenefit"(benefit_id, template_version_id, inclusion, service_id,
                            quantity_limit, eligibility, usage_unit, usage_policy, service_unit_code, requires_reservation)
                        VALUES (?, ?, ?, ?, ?, 'ALL', 'SERVICE_UNIT', ?, ?, true)
                        """, sourceBenefitId, templateVersionId, fareInclusion, svc.getServiceId(), fareLimit,
                        usagePolicyStr, unitCode);
                jdbc.update("""
                        INSERT INTO "DepartureFarePackage"(offer_id, cruise_id, template_version_id, ship_id,
                            logical_category, proposed_cabin_type, sales_start, sales_end, status, created_at, created_by)
                        VALUES (?, ?, ?, ?, 'BALCONY', 'BALCONY', now() - interval '1 day', now() + interval '10 days',
                            'PUBLISHED', now(), ?)
                        """, offerId, cruise.getCruiseId(), templateVersionId, ship.getShipId(), opsUser.getUserId());
                jdbc.update("""
                        INSERT INTO "DepartureFarePackagePrice"(price_revision_id, offer_id, template_version_id,
                            revision_number, offer_commercial_revision, amount, currency_code, price_unit, status,
                            created_by, created_at)
                        VALUES (?, ?, ?, 1, 1, 1000000, ?, 'PERSON', 'APPROVED', ?, now())
                        """, priceRevisionId, offerId, templateVersionId, currency, opsUser.getUserId());
            }

            BookingPassenger bp = new BookingPassenger();
            bp.setBooking(booking);
            bp.setPassenger(pax);
            bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
            if (fareInclusion != null) {
                bp.setFareOfferId(offerId);
                bp.setFareTemplateVersionId(templateVersionId);
                bp.setFarePriceRevisionId(priceRevisionId);
                bp.setFareCabinCategory("BALCONY");
                bp.setFareSelectionPayload("{\"qa\":true}");
                bp.setCabinGroupKey("G-" + t);
                bp.setCabinSelectionMode(com.casms.booking.enums.CabinSelectionMode.CATEGORY_HOLD);
            }
            em.persist(bp);
            em.flush();

            // Register cruise in CruisePlanReview so OPERATIONS_MANAGER has cruise visibility scope
            jdbc.update("""
                    INSERT INTO "CruisePlanReview"(cruise_id, status, submitted_at, submitted_by)
                    VALUES (?, 'APPROVED', now(), ?)
                    """, cruise.getCruiseId(), opsUser.getUserId());

            // Assign staffUser as ACTIVE ONBOARD_STAFF on cruise
            jdbc.update("""
                    INSERT INTO "CruiseStaff"(cruise_staff_id, cruise_id, user_id, role_in_cruise, status)
                    VALUES (?, ?, ?, 'ONBOARD_STAFF', 'ACTIVE')
                    """, UUID.randomUUID(), cruise.getCruiseId(), staffUser.getUserId());

            UUID grantId = null;
            if (fareInclusion != null) {
                jdbc.update("""
                        INSERT INTO "BookingFareSnapshot"(booking_passenger_id, booking_id, offer_id, template_version_id,
                            price_revision_id, ship_id, logical_category, cabin_type, amount, currency_code, price_unit,
                            template_name, purchased_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'BALCONY', 'BALCONY', 1000000, ?, 'PERSON', ?, now())
                        """, bp.getBookingPassengerId(), booking.getBookingId(), offerId, templateVersionId,
                        priceRevisionId, ship.getShipId(), currency, "QA Package " + t);

                grantId = UUID.randomUUID();
                String usagePolicyStr = "LIMITED_INCLUDED".equals(fareInclusion) ? "LIMITED"
                        : "INCLUDED".equals(fareInclusion) ? "UNLIMITED" : null;
                Timestamp grantedAt = ("INCLUDED".equals(fareInclusion) || "LIMITED_INCLUDED".equals(fareInclusion))
                        ? Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)) : null;
                jdbc.update("""
                        INSERT INTO "BookingFareBenefitSnapshot"(snapshot_benefit_id, booking_passenger_id, source_benefit_id,
                            inclusion, service_id, quantity_limit, eligibility, resource_name, occurrence_bindings,
                            usage_unit, usage_policy, service_unit_code, requires_reservation, entitlement_granted_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'ALL', ?, '[]'::jsonb, 'SERVICE_UNIT', ?, ?, true, ?)
                        """, grantId, bp.getBookingPassengerId(), sourceBenefitId, fareInclusion,
                        svc.getServiceId(), fareLimit, svc.getServiceName(), usagePolicyStr, unitCode, grantedAt);
            }

            return new Fixture(ship.getShipId(), deck.getDeckId(), port.getPortId(), cruise.getCruiseId(),
                    svc.getServiceId(), opsUser.getUserId(), staffUser.getUserId(), paxUser.getUserId(),
                    pax.getPassengerId(), booking.getBookingId(), bp.getBookingPassengerId(), grantId,
                    offerId, templateVersionId, priceRevisionId, sourceBenefitId);
        });
    }

    private UUID createSchedule(UUID cruiseId, UUID serviceId, Instant startsAt, Instant endsAt, int capacity, String status) {
        return inNewTx(() -> {
            ServiceSchedule ss = new ServiceSchedule();
            ss.setScheduleCode("SS-" + tag());
            ss.setService(serviceRepo.findById(serviceId).orElseThrow());
            ss.setCruise(cruiseRepo.findById(cruiseId).orElseThrow());
            ss.setStartsAt(startsAt);
            ss.setEndsAt(endsAt);
            ss.setLocation("Deck 1 Spa");
            ss.setCapacity(capacity);
            ss.setRequiredStaffCount(1);
            ss.setStatus(status);
            ss.setCreatedAt(Instant.now());
            ss.setUpdatedAt(Instant.now());
            return scheduleRepo.saveAndFlush(ss).getServiceScheduleId();
        });
    }

    private UUID[] addSecondPassenger(Fixture f, String fareInclusion, Integer fareLimit, String unitCode) {
        return inNewTx(() -> {
            String t = tag();
            User u = new User();
            u.setUsername("pax2-" + t);
            u.setPasswordHash("x");
            u.setStatus(UserStatus.ACTIVE);
            em.persist(u);

            Passenger p = new Passenger();
            p.setUser(u);
            p.setFullName("Guest 2 " + t);
            em.persist(p);

            Booking b = em.find(Booking.class, f.bookingId());
            BookingPassenger bp = new BookingPassenger();
            bp.setBooking(b);
            bp.setPassenger(p);
            bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
            if (fareInclusion != null) {
                bp.setFareOfferId(f.fareOfferId());
                bp.setFareTemplateVersionId(f.fareTemplateVersionId());
                bp.setFarePriceRevisionId(f.farePriceRevisionId());
                bp.setFareCabinCategory("BALCONY");
                bp.setFareSelectionPayload("{\"qa\":true}");
                bp.setCabinGroupKey("G2-" + t);
                bp.setCabinSelectionMode(com.casms.booking.enums.CabinSelectionMode.CATEGORY_HOLD);
            }
            em.persist(bp);
            em.flush();

            if (fareInclusion != null) {
                jdbc.update("""
                        INSERT INTO "BookingFareSnapshot"(booking_passenger_id, booking_id, offer_id, template_version_id,
                            price_revision_id, ship_id, logical_category, cabin_type, amount, currency_code, price_unit,
                            template_name, purchased_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'BALCONY', 'BALCONY', 1000000, 'VND', 'PERSON', 'QA Pkg 2', now())
                        """, bp.getBookingPassengerId(), b.getBookingId(), f.fareOfferId(), f.fareTemplateVersionId(),
                        f.farePriceRevisionId(), f.shipId());
                jdbc.update("""
                        INSERT INTO "BookingFareBenefitSnapshot"(snapshot_benefit_id, booking_passenger_id, source_benefit_id,
                            inclusion, service_id, quantity_limit, eligibility, resource_name, occurrence_bindings,
                            usage_unit, usage_policy, service_unit_code, requires_reservation, entitlement_granted_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'ALL', 'QA Spa', '[]'::jsonb, 'SERVICE_UNIT', ?, ?, true, now())
                        """, UUID.randomUUID(), bp.getBookingPassengerId(), f.sourceBenefitId(), fareInclusion,
                        f.serviceId(), fareLimit, "LIMITED_INCLUDED".equals(fareInclusion) ? "LIMITED" : "UNLIMITED", unitCode);
            }
            return new UUID[]{u.getUserId(), bp.getBookingPassengerId()};
        });
    }

    // =========================================================================
    // CASE 1: Fresh install (V1..V28) + Upgrade from baseline V27 -> V28
    // =========================================================================
    @Test
    void case01_freshAndUpgradeMigrationValidated() {
        // 1a. Verify fresh DB is at V28 (fresh) or V178 (legacy) with NO_SHOW enum, snapshot column, no_show_at, and roster index
        String maxVersion = jdbc.queryForObject(
                "SELECT version FROM flyway_schema_history WHERE success = true ORDER BY installed_rank DESC LIMIT 1",
                String.class);
        assertTrue(Set.of("28", "178").contains(maxVersion), "Expected V28 or V178, got " + maxVersion);

        Integer noShowEnum = jdbc.queryForObject("""
                SELECT COUNT(*) FROM pg_enum e
                JOIN pg_type t ON t.oid = e.enumtypid
                WHERE t.typname = 'ServiceRequest_status' AND e.enumlabel = 'NO_SHOW'
                """, Integer.class);
        assertEquals(1, noShowEnum);

        Integer cols = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'ServiceRequest'
                  AND column_name IN ('fulfillment_unit_code_snapshot', 'no_show_at')
                """, Integer.class);
        assertEquals(2, cols);

        Integer idx = jdbc.queryForObject("""
                SELECT COUNT(*) FROM pg_indexes
                WHERE schemaname = 'public' AND indexname = 'service_request_schedule_roster_idx'
                """, Integer.class);
        assertEquals(1, idx);

        // 1b. Verify upgrade path V1..V27 -> seed legacy rows -> V28 backfill priority
        String upgradeUrl = System.getenv("CASMS_TEST_UPGRADE_POSTGRES_URL");
        assertNotNull(upgradeUrl, "CASMS_TEST_UPGRADE_POSTGRES_URL must be set to validate V27->V28 upgrade");
        String user = System.getenv().getOrDefault("CASMS_TEST_POSTGRES_USERNAME", "postgres");
        String pass = System.getenv().getOrDefault("CASMS_TEST_POSTGRES_PASSWORD", "");

        Flyway baseline = Flyway.configure()
                .dataSource(upgradeUrl, user, pass)
                .locations("classpath:db/migration")
                .target("27")
                .load();
        var baseResult = baseline.migrate();
        assertEquals("27", baseResult.targetSchemaVersion);

        var upgradeJdbc = new JdbcTemplate(baseline.getConfiguration().getDataSource());
        UUID svcId = UUID.randomUUID(), userId = UUID.randomUUID(), paxId = UUID.randomUUID();
        UUID reqCatalogId = UUID.randomUUID(), reqUsageId = UUID.randomUUID();
        upgradeJdbc.update("""
                INSERT INTO "Service"(service_id, service_code, service_name, service_type, price, currency_code,
                    unit_code, status, requires_schedule, can_buy_pre_cruise, can_buy_onboard, can_sell_independently,
                    pre_cruise_usage_policy, usage_time_zone, default_required_staff, created_at, updated_at)
                VALUES (?, 'UPG-SV1', 'Upgrade Spa', 'WELLNESS', 0, 'VND', 'CATALOG_UNIT', 'ACTIVE', false, true, true, true,
                    'UNLIMITED', 'Asia/Ho_Chi_Minh', 1, now(), now())
                """, svcId);
        upgradeJdbc.update("""
                INSERT INTO "User"(user_id, username, password_hash, status, created_at, updated_at)
                VALUES (?, 'upg-u1', 'x', 'ACTIVE', now(), now())
                """, userId);
        upgradeJdbc.update("""
                INSERT INTO "Passenger"(passenger_id, user_id, full_name, created_at)
                VALUES (?, ?, 'Upgrade Guest', now())
                """, paxId, userId);
        upgradeJdbc.update("""
                INSERT INTO "ServiceRequest"(service_request_id, passenger_id, service_id, request_time, quantity, status,
                    usage_mode, usage_policy_snapshot, usage_time_zone_snapshot, created_at, updated_at)
                VALUES (?, ?, ?, now(), 1, 'REQUESTED', 'PRE_CRUISE', 'UNLIMITED', 'Asia/Ho_Chi_Minh', now(), now()),
                       (?, ?, ?, now(), 1, 'COMPLETED', 'PRE_CRUISE', 'UNLIMITED', 'Asia/Ho_Chi_Minh', now(), now())
                """, reqCatalogId, paxId, svcId, reqUsageId, paxId, svcId);
        upgradeJdbc.update("""
                INSERT INTO "ServiceUsage"(service_usage_id, service_request_id, quantity, used_at, unit_code_snapshot)
                VALUES (?, ?, 1, now(), 'USAGE_HIST_UNIT')
                """, UUID.randomUUID(), reqUsageId);

        Flyway upgraded = Flyway.configure()
                .dataSource(upgradeUrl, user, pass)
                .locations("classpath:db/migration")
                .load();
        var upgResult = upgraded.migrate();
        assertEquals("28", upgResult.targetSchemaVersion);

        // Verify backfill priority: ServiceUsage unit_code_snapshot beats Service.unit_code fallback
        assertEquals("USAGE_HIST_UNIT", upgradeJdbc.queryForObject(
                "SELECT fulfillment_unit_code_snapshot FROM \"ServiceRequest\" WHERE service_request_id=?",
                String.class, reqUsageId));
        assertEquals("CATALOG_UNIT", upgradeJdbc.queryForObject(
                "SELECT fulfillment_unit_code_snapshot FROM \"ServiceRequest\" WHERE service_request_id=?",
                String.class, reqCatalogId));
    }

    // =========================================================================
    // CASE 2: Book -> Accept -> Start -> Complete -> Fresh DB readback
    // =========================================================================
    @Test
    void case02_bookAcceptStartCompleteAndReadback() {
        Fixture f = createBaseFixture(CruiseStatus.IN_PROGRESS, new BigDecimal("500000"), "VND",
                "SESSION_V1", ServiceUsagePolicy.UNLIMITED, null, "LIMITED_INCLUDED", 2);
        Instant start = Instant.now().minus(5, ChronoUnit.MINUTES);
        Instant end = Instant.now().plus(55, ChronoUnit.MINUTES);
        // For booking, startsAt must be in the future; we'll book a future slot then shift startsAt into current window for completion
        UUID schedId = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(10, ChronoUnit.MINUTES), Instant.now().plus(70, ChronoUnit.MINUTES), 5, "OPEN");

        ServiceRequest created = inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), schedId, 1, "first booking", "case02-" + tag()));
        UUID reqId = created.getServiceRequestId();

        // Read back held state from fresh DB connection
        assertEquals("REQUESTED", jdbc.queryForObject(
                "SELECT status::text FROM \"ServiceRequest\" WHERE service_request_id=?", String.class, reqId));
        assertEquals("SESSION_V1", jdbc.queryForObject(
                "SELECT fulfillment_unit_code_snapshot FROM \"ServiceRequest\" WHERE service_request_id=?", String.class, reqId));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"ServiceUsage\" WHERE service_request_id=?", Long.class, reqId));

        // Assign -> Accept -> Move slot to currently active window -> Start -> Complete
        inNewTxVoid(() -> requestService.transition(reqId, f.staffUserId(), "assign"));
        inNewTxVoid(() -> requestService.transitionAssignedRequest(reqId, f.staffUserId(), "accept", null, null));
        inNewTxVoid(() -> jdbc.update("UPDATE \"ServiceSchedule\" SET starts_at=?, ends_at=? WHERE service_schedule_id=?",
                Timestamp.from(start), Timestamp.from(end), schedId));
        inNewTxVoid(() -> requestService.transitionAssignedRequest(reqId, f.staffUserId(), "start", null, null));
        inNewTxVoid(() -> requestService.transitionAssignedRequest(reqId, f.staffUserId(), "complete", 1, "SESSION_V1"));

        // Fresh DB readback
        assertEquals("COMPLETED", jdbc.queryForObject(
                "SELECT status::text FROM \"ServiceRequest\" WHERE service_request_id=?", String.class, reqId));
        assertNotNull(jdbc.queryForObject(
                "SELECT completed_at FROM \"ServiceRequest\" WHERE service_request_id=?", Timestamp.class, reqId));
        assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"ServiceUsage\" WHERE service_request_id=?", Long.class, reqId));
        assertEquals("SESSION_V1", jdbc.queryForObject(
                "SELECT unit_code_snapshot FROM \"ServiceUsage\" WHERE service_request_id=?", String.class, reqId));

        var view = inNewTx(() -> entitlementService.operationGrant(f.grantId(), f.bookingPassengerId()));
        assertEquals(1L, view.usedQuantity());
        assertEquals(1L, view.remainingQuantity());
    }

    // =========================================================================
    // CASE 3: Book -> Valid Cancel -> Readback -> Retry Cancel -> Rebook
    // =========================================================================
    @Test
    void case03_bookCancelRebookAndRetryCancelIdempotent() {
        Fixture f = createBaseFixture(CruiseStatus.PUBLISHED, new BigDecimal("300000"), "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, "LIMITED_INCLUDED", 1);
        UUID schedId = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 1, "OPEN");

        ServiceRequest r1 = inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), schedId, 1, "hold", "case03-1-" + tag()));

        // Slot full & quota held -> second booking must fail
        assertThrows(Exception.class, () -> inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), schedId, 1, "dup", "case03-dup-" + tag())));

        // Cancel & retry cancel
        inNewTxVoid(() -> requestService.transition(r1.getServiceRequestId(), f.passengerUserId(), "cancel"));
        ServiceRequest retryCancel = inNewTx(() -> requestService.transition(r1.getServiceRequestId(), f.passengerUserId(), "cancel"));
        assertEquals(ServiceRequestStatus.CANCELLED, retryCancel.getStatus());

        // Read back DB: 0 held, 0 usage
        assertEquals(0L, jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantity),0) FROM \"ServiceRequest\" WHERE service_schedule_id=? AND status IN ('REQUESTED','ACCEPTED','IN_PROGRESS')",
                Long.class, schedId));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"ServiceUsage\" WHERE service_request_id=?", Long.class, r1.getServiceRequestId()));

        // Rebook same slot succeeds!
        ServiceRequest r2 = inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), schedId, 1, "rebooked", "case03-2-" + tag()));
        assertEquals(ServiceRequestStatus.REQUESTED, r2.getStatus());
        assertEquals(1L, jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantity),0) FROM \"ServiceRequest\" WHERE service_schedule_id=? AND status IN ('REQUESTED','ACCEPTED','IN_PROGRESS')",
                Long.class, schedId));
    }

    // =========================================================================
    // CASE 4: No-Show, Retry, Guards, Late after COMPLETED, Cross-Midnight Quota Day
    // =========================================================================
    @Test
    void case04_noShowLifecycleRetryGuardsAndCrossMidnightQuotaDay() throws Exception {
        Fixture f = createBaseFixture(CruiseStatus.IN_PROGRESS, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.PER_DAY, 1, null, null);

        // 4a. Too early (future slot) -> SERVICE_NO_SHOW_TOO_EARLY via HTTP MockMvc
        UUID futureSchedId = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 5, "OPEN");
        ServiceRequest futureReq = inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), futureSchedId, 1, "early", null));

        var opsAuth = authOf(f.opsUserId(), "ops", Set.of(Role.OPERATIONS_MANAGER),
                "SERVICE_REQUEST_READ", "SERVICE_REQUEST_EXECUTE");
        var staffAuth = authOf(f.staffUserId(), "staff", Set.of(Role.ONBOARD_STAFF),
                "SERVICE_REQUEST_READ", "SERVICE_REQUEST_EXECUTE");

        mvc.perform(post("/servicepackage/cruises/{c}/schedules/{s}/requests/{r}/no-show",
                        f.cruiseId(), futureSchedId, futureReq.getServiceRequestId())
                        .with(authentication(opsAuth)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SERVICE_NO_SHOW_TOO_EARLY"));

        // 4b. Unassigned ONBOARD_STAFF -> 403 Forbidden
        mvc.perform(post("/servicepackage/cruises/{c}/schedules/{s}/requests/{r}/no-show",
                        f.cruiseId(), futureSchedId, futureReq.getServiceRequestId())
                        .with(authentication(staffAuth)).with(csrf()))
                .andExpect(status().isForbidden());

        // 4c. Cross-midnight slot (23:30 Day D -> 00:30 Day D+1 in Asia/Ho_Chi_Minh) that has already ended,
        //     and cruise is now COMPLETED (late no-show recording!)
        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
        ZonedDateTime dayD2330 = ZonedDateTime.now(vn).minusDays(2).withHour(23).withMinute(30).withSecond(0).withNano(0);
        Instant crossStart = dayD2330.toInstant();
        Instant crossEnd = crossStart.plus(1, ChronoUnit.HOURS); // 00:30 on Day D+1

        // Shift futureReq's schedule to crossStart..crossEnd and cruise to COMPLETED
        inNewTxVoid(() -> {
            jdbc.update("UPDATE \"ServiceSchedule\" SET starts_at=?, ends_at=? WHERE service_schedule_id=?",
                    Timestamp.from(crossStart), Timestamp.from(crossEnd), futureSchedId);
            jdbc.update("UPDATE \"Cruise\" SET status='COMPLETED' WHERE cruise_id=?", f.cruiseId());
        });

        // Record no-show via HTTP endpoint
        mvc.perform(post("/servicepackage/cruises/{c}/schedules/{s}/requests/{r}/no-show",
                        f.cruiseId(), futureSchedId, futureReq.getServiceRequestId())
                        .with(authentication(opsAuth)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NO_SHOW"))
                .andExpect(jsonPath("$.data.noShowAt").isNotEmpty())
                .andExpect(jsonPath("$.data.fulfilledQuantity").value(1));

        // Retry no-show -> idempotent, still exactly 1 ServiceUsage row
        mvc.perform(post("/servicepackage/cruises/{c}/schedules/{s}/requests/{r}/no-show",
                        f.cruiseId(), futureSchedId, futureReq.getServiceRequestId())
                        .with(authentication(opsAuth)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NO_SHOW"));

        assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"ServiceUsage\" WHERE service_request_id=?", Long.class, futureReq.getServiceRequestId()));
        Instant recordedUsedAt = jdbc.queryForObject(
                "SELECT used_at FROM \"ServiceUsage\" WHERE service_request_id=?", Timestamp.class, futureReq.getServiceRequestId()).toInstant();
        assertEquals(crossStart, recordedUsedAt);

        // Verify Day D quota is EXHAUSTED, while Day D+1 quota is STILL AVAILABLE!
        inNewTxVoid(() -> {
            var probe = requestRepo.findById(futureReq.getServiceRequestId()).orElseThrow();
            var nextReq = new ServiceRequest();
            nextReq.setService(probe.getService());
            nextReq.setBookingPassenger(probe.getBookingPassenger());
            nextReq.setUsageMode("PRE_CRUISE");
            nextReq.setUsagePolicySnapshot(ServiceUsagePolicy.PER_DAY);
            nextReq.setUsageLimitSnapshot(1);
            nextReq.setUsageTimeZoneSnapshot("Asia/Ho_Chi_Minh");
            nextReq.setQuantity(1);
            assertEquals("SERVICE_USAGE_LIMIT_EXCEEDED", assertThrows(BusinessException.class,
                    () -> quotaService.requireAvailable(nextReq, crossStart)).getCode());
            assertDoesNotThrow(() -> quotaService.requireAvailable(nextReq, crossEnd));
        });

        // 4d. NO_SHOW cannot be cancelled or completed; IN_PROGRESS/CANCELLED/COMPLETED cannot be marked NO_SHOW
        assertThrows(IllegalStateException.class, () -> inNewTx(() ->
                requestService.transition(futureReq.getServiceRequestId(), f.opsUserId(), "cancel")));
        assertThrows(IllegalStateException.class, () -> inNewTx(() ->
                requestService.transition(futureReq.getServiceRequestId(), f.opsUserId(), "complete")));

        // Mark a request IN_PROGRESS and verify no-show returns SERVICE_NO_SHOW_INVALID_STATE
        inNewTxVoid(() -> jdbc.update("UPDATE \"ServiceRequest\" SET status='IN_PROGRESS' WHERE service_request_id=?",
                futureReq.getServiceRequestId()));
        mvc.perform(post("/servicepackage/cruises/{c}/schedules/{s}/requests/{r}/no-show",
                        f.cruiseId(), futureSchedId, futureReq.getServiceRequestId())
                        .with(authentication(opsAuth)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SERVICE_NO_SHOW_INVALID_STATE"));
    }

    // =========================================================================
    // CASE 5: Concurrency — Last Slot (2 guests) & Last Quota across 2 Slots (1 guest)
    // =========================================================================
    @Test
    void case05_concurrentLastSlotAndLastQuotaAcrossTwoSlots() throws Exception {
        // 5a. Two guests race for 1 last slot
        Fixture f = createBaseFixture(CruiseStatus.PUBLISHED, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, "INCLUDED", null);
        UUID[] pax2 = addSecondPassenger(f, "INCLUDED", null, "SESSION");
        UUID lastSlotId = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 1, "OPEN");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CyclicBarrier barrier = new CyclicBarrier(2);
            AtomicInteger ok = new AtomicInteger(), fail = new AtomicInteger();
            Future<?> t1 = pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    inNewTx(() -> requestService.create(f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), lastSlotId, 1, "p1", null));
                    ok.incrementAndGet();
                } catch (Exception e) {
                    requireExpectedRaceRejection(e,"SLOT_FULL");
                    fail.incrementAndGet();
                }
            });
            Future<?> t2 = pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    inNewTx(() -> requestService.create(pax2[0], f.serviceId(), pax2[1], lastSlotId, 1, "p2", null));
                    ok.incrementAndGet();
                } catch (Exception e) {
                    requireExpectedRaceRejection(e,"SLOT_FULL");
                    fail.incrementAndGet();
                }
            });
            t1.get(15, TimeUnit.SECONDS);
            t2.get(15, TimeUnit.SECONDS);
            assertEquals(1, ok.get(), "Exactly 1 guest must win the last slot");
            assertEquals(1, fail.get(), "Exactly 1 guest must lose the last slot");
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COALESCE(SUM(quantity),0) FROM \"ServiceRequest\" WHERE service_schedule_id=? AND status='REQUESTED'",
                    Long.class, lastSlotId));

            // 5b. One guest races for 1 last quota across 2 different slots of the same service
            Fixture fQuota = createBaseFixture(CruiseStatus.PUBLISHED, BigDecimal.ZERO, "VND",
                    "SESSION", ServiceUsagePolicy.UNLIMITED, null, "LIMITED_INCLUDED", 1);
            UUID slotA = createSchedule(fQuota.cruiseId(), fQuota.serviceId(),
                    Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 5, "OPEN");
            UUID slotB = createSchedule(fQuota.cruiseId(), fQuota.serviceId(),
                    Instant.now().plus(4, ChronoUnit.HOURS), Instant.now().plus(5, ChronoUnit.HOURS), 5, "OPEN");

            CyclicBarrier barrier2 = new CyclicBarrier(2);
            AtomicInteger ok2 = new AtomicInteger(), fail2 = new AtomicInteger();
            Future<?> q1 = pool.submit(() -> {
                try {
                    barrier2.await(5, TimeUnit.SECONDS);
                    inNewTx(() -> requestService.create(fQuota.passengerUserId(), fQuota.serviceId(), fQuota.bookingPassengerId(), slotA, 1, "slotA", null));
                    ok2.incrementAndGet();
                } catch (Exception e) {
                    requireExpectedRaceRejection(e,"ENTITLEMENT_EXHAUSTED");
                    fail2.incrementAndGet();
                }
            });
            Future<?> q2 = pool.submit(() -> {
                try {
                    barrier2.await(5, TimeUnit.SECONDS);
                    inNewTx(() -> requestService.create(fQuota.passengerUserId(), fQuota.serviceId(), fQuota.bookingPassengerId(), slotB, 1, "slotB", null));
                    ok2.incrementAndGet();
                } catch (Exception e) {
                    requireExpectedRaceRejection(e,"ENTITLEMENT_EXHAUSTED");
                    fail2.incrementAndGet();
                }
            });
            q1.get(15, TimeUnit.SECONDS);
            q2.get(15, TimeUnit.SECONDS);
            assertEquals(1, ok2.get(), "Exactly 1 slot booking must win the last quota");
            assertEquals(1, fail2.get(), "Second concurrent slot booking must fail ENTITLEMENT_EXHAUSTED");
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM \"ServiceRequest\" WHERE fare_benefit_snapshot_id=? AND status='REQUESTED'",
                    Long.class, fQuota.grantId()));
        } finally {
            pool.shutdownNow();
        }
    }

    // =========================================================================
    // CASE 6: Concurrency — Cancel-vs-Start & No-Show/Complete Retry Races
    // =========================================================================
    @Test
    void case06_concurrentCancelVsStartAndNoShowRetryRace() throws Exception {
        Fixture f = createBaseFixture(CruiseStatus.IN_PROGRESS, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, "LIMITED_INCLUDED", 2);
        UUID schedId = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(1, ChronoUnit.HOURS), Instant.now().plus(2, ChronoUnit.HOURS), 5, "OPEN");
        ServiceRequest req = inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), schedId, 1, "race", null));
        UUID reqId = req.getServiceRequestId();
        inNewTxVoid(() -> requestService.transition(reqId, f.staffUserId(), "assign"));
        inNewTxVoid(() -> requestService.transitionAssignedRequest(reqId, f.staffUserId(), "accept", null, null));

        inNewTxVoid(() -> jdbc.update("UPDATE \"ServiceSchedule\" SET starts_at=?, ends_at=? WHERE service_schedule_id=?",
                Timestamp.from(Instant.now().minus(5, ChronoUnit.MINUTES)),
                Timestamp.from(Instant.now().plus(55, ChronoUnit.MINUTES)), schedId));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 6a. Cancel vs Start race
            CyclicBarrier b1 = new CyclicBarrier(2);
            AtomicInteger ok1 = new AtomicInteger(), fail1 = new AtomicInteger();
            Future<?> cancelTask = pool.submit(() -> {
                try {
                    b1.await(5, TimeUnit.SECONDS);
                    inNewTx(() -> requestService.transition(reqId, f.passengerUserId(), "cancel"));
                    ok1.incrementAndGet();
                } catch (Exception e) {
                    requireExpectedRaceRejection(e,"INVALID_TRANSITION");
                    fail1.incrementAndGet();
                }
            });
            Future<?> startTask = pool.submit(() -> {
                try {
                    b1.await(5, TimeUnit.SECONDS);
                    inNewTx(() -> requestService.transitionAssignedRequest(reqId, f.staffUserId(), "start", null, null));
                    ok1.incrementAndGet();
                } catch (Exception e) {
                    requireExpectedRaceRejection(e,"INVALID_TRANSITION");
                    fail1.incrementAndGet();
                }
            });
            cancelTask.get(15, TimeUnit.SECONDS);
            startTask.get(15, TimeUnit.SECONDS);
            assertEquals(1, ok1.get());
            assertEquals(1, fail1.get());
            String statusAfter = jdbc.queryForObject(
                    "SELECT status::text FROM \"ServiceRequest\" WHERE service_request_id=?", String.class, reqId);
            assertTrue(Set.of("CANCELLED", "IN_PROGRESS").contains(statusAfter));

            // 6b. Concurrent no-show vs no-show retry race -> exactly 1 ServiceUsage row
            UUID sched2 = createSchedule(f.cruiseId(), f.serviceId(),
                    Instant.now().plus(1, ChronoUnit.HOURS), Instant.now().plus(2, ChronoUnit.HOURS), 5, "OPEN");
            ServiceRequest req2 = inNewTx(() -> requestService.create(
                    f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), sched2, 1, "noshow-race", null));
            inNewTxVoid(() -> jdbc.update("UPDATE \"ServiceSchedule\" SET starts_at=?, ends_at=? WHERE service_schedule_id=?",
                    Timestamp.from(Instant.now().minus(2, ChronoUnit.HOURS)),
                    Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)), sched2));

            CyclicBarrier b2 = new CyclicBarrier(2);
            Future<ServiceRequestStatus> ns1 = pool.submit(() -> {
                b2.await(5, TimeUnit.SECONDS);
                return inNewTx(() -> requestService.markNoShow(req2.getServiceRequestId(), f.opsUserId()).getStatus());
            });
            Future<ServiceRequestStatus> ns2 = pool.submit(() -> {
                b2.await(5, TimeUnit.SECONDS);
                return inNewTx(() -> requestService.markNoShow(req2.getServiceRequestId(), f.opsUserId()).getStatus());
            });
            assertEquals(ServiceRequestStatus.NO_SHOW, ns1.get(15, TimeUnit.SECONDS));
            assertEquals(ServiceRequestStatus.NO_SHOW, ns2.get(15, TimeUnit.SECONDS));
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM \"ServiceUsage\" WHERE service_request_id=?", Long.class, req2.getServiceRequestId()));
        } finally {
            pool.shutdownNow();
        }
    }

    // =========================================================================
    // CASE 7: Shared Pool — Concurrent Open, Adjacent [start,end), Closed Holds, Legacy Bypass, Cruise Isolation
    // =========================================================================
    @Test
    void case07_sharedPoolConcurrentOpenAdjacentClosedHoldsLegacyAndCruiseIsolation() throws Exception {
        Fixture f = createBaseFixture(CruiseStatus.PUBLISHED, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, null, null);
        // Add second service on same ship/deck + valid staffing placement for both services
        UUID[] extra = inNewTx(() -> {
            String t = tag();
            Service svcB = new Service();
            svcB.setServiceCode("SVB-" + t);
            svcB.setServiceName("QA Massage " + t);
            svcB.setServiceType("WELLNESS");
            svcB.setPrice(BigDecimal.ZERO);
            svcB.setCurrencyCode("VND");
            svcB.setCapacity(10);
            svcB.setRequiresSchedule(true);
            svcB.setCanBuyPreCruise(true);
            svcB.setCanBuyOnboard(true);
            svcB.setCanSellIndependently(true);
            svcB.setUnitCode("SESSION");
            svcB.setPreCruiseUsagePolicy(ServiceUsagePolicy.UNLIMITED);
            svcB.setUsageTimeZone("Asia/Ho_Chi_Minh");
            svcB.setDurationMinutes(60);
            svcB.setAdvanceNoticeMinutes(0);
            svcB.setStatus(ServiceStatus.ACTIVE);
            svcB = serviceRepo.saveAndFlush(svcB);

            DeckServiceAssignment dsaB = new DeckServiceAssignment();
            dsaB.setDeck(deckRepo.findById(f.deckId()).orElseThrow());
            dsaB.setService(svcB);
            deckServiceRepo.saveAndFlush(dsaB);

            // Seed StaffingRequest + ActiveArea + AreaServiceAssignment + StaffingServicePlacement for both services
            UUID modelId = UUID.randomUUID(), areaId = UUID.randomUUID(), terminalId = UUID.randomUUID(), staffReqId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "ShipModel"(ship_model_id, ship_id, version, file_uri, file_format, status)
                    VALUES (?, ?, 1, 'qa://model', 'GLB', 'READY')
                    """, modelId, f.shipId());
            jdbc.update("""
                    INSERT INTO "ShipModelObject"(ship_model_object_id, ship_model_id, deck_id, node_key, object_type, display_name)
                    VALUES (?, ?, ?, 'area-qa', 'FACILITY', 'Spa Zone')
                    """, areaId, modelId, f.deckId());
            jdbc.update("""
                    INSERT INTO "AreaServiceAssignment"(assignment_id, area_object_id, service_id, enabled)
                    VALUES (?, ?, ?, true), (?, ?, ?, true)
                    """, UUID.randomUUID(), areaId, f.serviceId(), UUID.randomUUID(), areaId, svcB.getServiceId());
            jdbc.update("""
                    INSERT INTO "PosTerminal"(terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, enabled)
                    VALUES (?, ?, ?, ?, 'POS Spa', 'hash', true)
                    """, terminalId, f.shipId(), areaId, "T-" + t);
            jdbc.update("""
                    INSERT INTO "StaffingRequest"(request_id, cruise_id, schedule_revision, status, requested_by,
                        hr_submitted_by, ship_confirmed_by, planner_confirmed_by, ops_approved_by)
                    VALUES (?, ?, 1, 'OPS_APPROVED', ?, ?, ?, ?, ?)
                    """, staffReqId, f.cruiseId(), f.opsUserId(), f.opsUserId(), f.opsUserId(), f.opsUserId(), f.opsUserId());
            jdbc.update("""
                    INSERT INTO "StaffingActiveArea"(request_id, area_id, terminal_id) VALUES (?, ?, ?)
                    """, staffReqId, areaId, terminalId);
            jdbc.update("""
                    INSERT INTO "StaffingServicePlacement"(request_id, service_id, area_id) VALUES (?, ?, ?), (?, ?, ?)
                    """, staffReqId, f.serviceId(), areaId, staffReqId, svcB.getServiceId(), areaId);

            // Operational windows: [baseStart, baseStart+2h) for Service A and Service B
            Instant baseStart = Instant.now().plus(4, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
            Instant baseEnd = baseStart.plus(2, ChronoUnit.HOURS);

            var winA = new CruiseServiceOperationalWindow();
            winA.setCruise(cruiseRepo.findById(f.cruiseId()).orElseThrow());
            winA.setService(serviceRepo.findById(f.serviceId()).orElseThrow());
            winA.setStartsAt(baseStart);
            winA.setEndsAt(baseEnd);
            winA.setRequiredStaffCount(1);
            winA.setStatus("ACTIVE");
            winA.setCreatedAt(Instant.now());
            winA.setUpdatedAt(Instant.now());
            winA = opWindowRepo.saveAndFlush(winA);

            var winB = new CruiseServiceOperationalWindow();
            winB.setCruise(cruiseRepo.findById(f.cruiseId()).orElseThrow());
            winB.setService(svcB);
            winB.setStartsAt(baseStart);
            winB.setEndsAt(baseEnd);
            winB.setRequiredStaffCount(1);
            winB.setStatus("ACTIVE");
            winB.setCreatedAt(Instant.now());
            winB.setUpdatedAt(Instant.now());
            winB = opWindowRepo.saveAndFlush(winB);

            return new UUID[]{svcB.getServiceId(), winA.getOperationalWindowId(), winB.getOperationalWindowId()};
        });
        UUID svcBId = extra[0], winAId = extra[1], winBId = extra[2];

        var slotsA = inNewTx(() -> fixedSlotService.generate(f.cruiseId(), winAId, "Spa A"));
        var slotsB = inNewTx(() -> fixedSlotService.generate(f.cruiseId(), winBId, "Spa B"));
        assertEquals(2, slotsA.size());
        assertEquals(2, slotsB.size());

        // 7a. Concurrent open on same interval [T, T+1h) with pool=4, each asking cap=3 (3+3=6 > 4)
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CyclicBarrier barrier = new CyclicBarrier(2);
            AtomicInteger ok = new AtomicInteger(), fail = new AtomicInteger();
            Future<?> openA = pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    inNewTx(() -> fixedSlotService.setOpen(f.cruiseId(), winAId, slotsA.get(0).id(), true, 4, 3));
                    ok.incrementAndGet();
                } catch (Exception e) {
                    requireExpectedRaceRejection(e,"FIXED_SLOT_SHARED_CAPACITY");
                    fail.incrementAndGet();
                }
            });
            Future<?> openB = pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    inNewTx(() -> fixedSlotService.setOpen(f.cruiseId(), winBId, slotsB.get(0).id(), true, 4, 3));
                    ok.incrementAndGet();
                } catch (Exception e) {
                    requireExpectedRaceRejection(e,"FIXED_SLOT_SHARED_CAPACITY");
                    fail.incrementAndGet();
                }
            });
            openA.get(15, TimeUnit.SECONDS);
            openB.get(15, TimeUnit.SECONDS);
            assertEquals(1, ok.get(), "Only 1 overlapping slot may open when 3+3 > pool 4");
            assertEquals(1, fail.get());
        } finally {
            pool.shutdownNow();
        }

        // Identify which service won slot 0
        boolean aWon = "OPEN".equals(jdbc.queryForObject(
                "SELECT status FROM \"ServiceSchedule\" WHERE service_schedule_id=?", String.class, slotsA.get(0).id()));
        UUID winnerSlot0 = aWon ? slotsA.get(0).id() : slotsB.get(0).id();
        UUID winnerWin = aWon ? winAId : winBId;
        UUID winnerSvc = aWon ? f.serviceId() : svcBId;
        UUID loserSlot0 = aWon ? slotsB.get(0).id() : slotsA.get(0).id();
        UUID loserWin = aWon ? winBId : winAId;
        UUID loserSlot1 = aWon ? slotsB.get(1).id() : slotsA.get(1).id();

        // 7b. Adjacent [T+1h, T+2h) slot opens with full pool cap=4 (half-open [start,end) does NOT add!)
        var adjView = inNewTx(() -> fixedSlotService.setOpen(f.cruiseId(), loserWin, loserSlot1, true, 4, 4));
        assertEquals("OPEN", adjView.status());

        // 7c. Winner slot 0 gets booking of qty=2, then closes -> closed slot still holds 2 against pool 4!
        inNewTx(() -> requestService.create(f.passengerUserId(), winnerSvc, f.bookingPassengerId(), winnerSlot0, 2, "hold2", null));
        inNewTx(() -> fixedSlotService.setOpen(f.cruiseId(), winnerWin, winnerSlot0, false));
        // Loser slot 0 asking cap=3 must fail (2 held + 3 = 5 > 4)
        assertEquals("FIXED_SLOT_SHARED_CAPACITY", assertThrows(BusinessException.class, () ->
                inNewTx(() -> fixedSlotService.setOpen(f.cruiseId(), loserWin, loserSlot0, true, 4, 3))).getCode());
        // Loser slot 0 asking cap=2 succeeds (2 held + 2 = 4 <= 4)
        var opened2 = inNewTx(() -> fixedSlotService.setOpen(f.cruiseId(), loserWin, loserSlot0, true, 4, 2));
        assertEquals("OPEN", opened2.status());

        // 7d. Legacy schedule API cannot bypass shared pool overlap
        UUID thirdSvcId = inNewTx(() -> {
            String t = tag();
            Service s3 = new Service();
            s3.setServiceCode("SV3-" + t); s3.setServiceName("Legacy " + t); s3.setServiceType("WELLNESS");
            s3.setPrice(BigDecimal.ZERO); s3.setCurrencyCode("VND"); s3.setCapacity(10);
            s3.setRequiresSchedule(true); s3.setCanBuyPreCruise(true); s3.setCanBuyOnboard(true);
            s3.setCanSellIndependently(true); s3.setUnitCode("SESSION");
            s3.setPreCruiseUsagePolicy(ServiceUsagePolicy.UNLIMITED); s3.setUsageTimeZone("Asia/Ho_Chi_Minh");
            s3.setDurationMinutes(60); s3.setStatus(ServiceStatus.ACTIVE);
            s3 = serviceRepo.saveAndFlush(s3);
            DeckServiceAssignment dsa3 = new DeckServiceAssignment();
            dsa3.setDeck(deckRepo.findById(f.deckId()).orElseThrow()); dsa3.setService(s3);
            deckServiceRepo.saveAndFlush(dsa3);
            return s3.getServiceId();
        });
        // 7d. Legacy schedule API cannot bypass shared pool overlap (blocked by both PLAN_FROZEN guard and FIXED_SLOT_SHARED_CAPACITY)
        assertEquals("PLAN_FROZEN", assertThrows(BusinessException.class, () ->
                inNewTx(() -> scheduleManagement.create(thirdSvcId, f.cruiseId(), null, null,
                        slotsA.get(0).startsAt(), slotsA.get(0).endsAt(), "Deck 1", 2))).getCode());
        ServiceScheduleManagementService unwrapped = org.springframework.test.util.AopTestUtils.getTargetObject(scheduleManagement);
        assertEquals("FIXED_SLOT_SHARED_CAPACITY", assertThrows(BusinessException.class, () ->
                inNewTx(() -> unwrapped.create(thirdSvcId, f.cruiseId(), null, null,
                        slotsA.get(0).startsAt(), slotsA.get(0).endsAt(), "Deck 1", 2))).getCode());

        // 7e. Different cruise is completely isolated from Cruise 1's pool
        Fixture f2 = createBaseFixture(CruiseStatus.PUBLISHED, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, null, null);
        var otherCruiseSched = inNewTx(() -> unwrapped.create(f2.serviceId(), f2.cruiseId(), null, null,
                slotsA.get(0).startsAt(), slotsA.get(0).endsAt(), "Cruise 2 Spa", 10));
        assertEquals("OPEN", otherCruiseSched.getStatus());
    }

    // =========================================================================
    // CASE 8: Snapshot Immutability, Package INCLUDED, OPTIONAL, and Retail
    // =========================================================================
    @Test
    void case08_snapshotImmutabilityIncludedOptionalAndRetail() {
        // 8a. Package INCLUDED -> edit Service price/currency/unit_code after booking -> old request still completes with old snapshot & no POS charge
        Fixture fInc = createBaseFixture(CruiseStatus.IN_PROGRESS, new BigDecimal("500000"), "VND",
                "SESSION_OLD", ServiceUsagePolicy.UNLIMITED, null, "INCLUDED", null);
        UUID schedId = createSchedule(fInc.cruiseId(), fInc.serviceId(),
                Instant.now().plus(15, ChronoUnit.MINUTES), Instant.now().plus(75, ChronoUnit.MINUTES), 5, "OPEN");
        ServiceRequest req = inNewTx(() -> requestService.create(
                fInc.passengerUserId(), fInc.serviceId(), fInc.bookingPassengerId(), schedId, 1, "pkg", null));

        // Mutate catalog service after purchase & booking
        inNewTxVoid(() -> jdbc.update("""
                UPDATE "Service" SET price=999000, currency_code='USD', unit_code='HOUR_NEW' WHERE service_id=?
                """, fInc.serviceId()));

        inNewTxVoid(() -> requestService.transition(req.getServiceRequestId(), fInc.staffUserId(), "assign"));
        inNewTxVoid(() -> requestService.transitionAssignedRequest(req.getServiceRequestId(), fInc.staffUserId(), "accept", null, null));
        inNewTxVoid(() -> jdbc.update("UPDATE \"ServiceSchedule\" SET starts_at=?, ends_at=? WHERE service_schedule_id=?",
                Timestamp.from(Instant.now().minus(5, ChronoUnit.MINUTES)),
                Timestamp.from(Instant.now().plus(55, ChronoUnit.MINUTES)), schedId));
        inNewTxVoid(() -> requestService.transitionAssignedRequest(req.getServiceRequestId(), fInc.staffUserId(), "start", null, null));
        inNewTxVoid(() -> requestService.transitionAssignedRequest(req.getServiceRequestId(), fInc.staffUserId(), "complete", 1, "SESSION_OLD"));

        assertEquals(0, new BigDecimal("500000").compareTo(jdbc.queryForObject(
                "SELECT unit_price_snapshot FROM \"ServiceRequest\" WHERE service_request_id=?", BigDecimal.class, req.getServiceRequestId())));
        assertEquals("VND", jdbc.queryForObject(
                "SELECT currency_snapshot FROM \"ServiceRequest\" WHERE service_request_id=?", String.class, req.getServiceRequestId()).trim());
        assertEquals("SESSION_OLD", jdbc.queryForObject(
                "SELECT unit_code_snapshot FROM \"ServiceUsage\" WHERE service_request_id=?", String.class, req.getServiceRequestId()));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"PosSale\" WHERE service_request_id=?", Long.class, req.getServiceRequestId()));

        // 8b. Package OPTIONAL -> blocked with ADDON_PURCHASE_REQUIRED (never becomes free)
        Fixture fOpt = createBaseFixture(CruiseStatus.PUBLISHED, new BigDecimal("500000"), "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, "OPTIONAL", null);
        UUID optSched = createSchedule(fOpt.cruiseId(), fOpt.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 5, "OPEN");
        assertEquals("ADDON_PURCHASE_REQUIRED", assertThrows(BusinessException.class, () -> inNewTx(() ->
                requestService.create(fOpt.passengerUserId(), fOpt.serviceId(), fOpt.bookingPassengerId(), optSched, 1, "opt", null))).getCode());

        // 8c. Non-package retail guest: paid service -> PREPAID_ENTITLEMENT_REQUIRED; free service -> succeeds
        Fixture fPaid = createBaseFixture(CruiseStatus.PUBLISHED, new BigDecimal("200000"), "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, null, null);
        UUID paidSched = createSchedule(fPaid.cruiseId(), fPaid.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 5, "OPEN");
        assertEquals("PREPAID_ENTITLEMENT_REQUIRED", assertThrows(BusinessException.class, () -> inNewTx(() ->
                requestService.create(fPaid.passengerUserId(), fPaid.serviceId(), fPaid.bookingPassengerId(), paidSched, 1, "paid", null))).getCode());

        Fixture fFree = createBaseFixture(CruiseStatus.PUBLISHED, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, null, null);
        UUID freeSched = createSchedule(fFree.cruiseId(), fFree.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 5, "OPEN");
        ServiceRequest freeReq = inNewTx(() -> requestService.create(
                fFree.passengerUserId(), fFree.serviceId(), fFree.bookingPassengerId(), freeSched, 1, "free", null));
        assertEquals(ServiceRequestStatus.REQUESTED, freeReq.getStatus());
    }

    // =========================================================================
    // CASE 9: Scope, Security, Action Permission Split, Negative Paths & Cruise Status
    // =========================================================================
    @Test
    void case09_scopeSecurityNegativePathsAndCruiseStatusChange() throws Exception {
        Fixture f = createBaseFixture(CruiseStatus.PUBLISHED, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, null, null);
        UUID[] pax2 = addSecondPassenger(f, null, null, "SESSION");
        UUID schedId = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 5, "OPEN");

        ServiceRequest req1 = inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), schedId, 1, "assigned", null));
        ServiceRequest req2 = inNewTx(() -> requestService.create(
                pax2[0], f.serviceId(), pax2[1], schedId, 1, "unassigned", null));
        inNewTxVoid(() -> requestService.transition(req1.getServiceRequestId(), f.staffUserId(), "assign"));

        var opsAuth = authOf(f.opsUserId(), "ops", Set.of(Role.OPERATIONS_MANAGER),
                "SERVICE_REQUEST_READ", "SERVICE_REQUEST_ASSIGN", "SERVICE_REQUEST_EXECUTE");
        var assignOnlyAuth = authOf(f.opsUserId(), "ops-assign", Set.of(Role.OPERATIONS_MANAGER), "SERVICE_REQUEST_ASSIGN");
        var execOnlyAuth = authOf(f.opsUserId(), "ops-exec", Set.of(Role.OPERATIONS_MANAGER), "SERVICE_REQUEST_EXECUTE");
        var staffAuth = authOf(f.staffUserId(), "staff", Set.of(Role.ONBOARD_STAFF),
                "SERVICE_REQUEST_READ", "SERVICE_REQUEST_EXECUTE");
        var pax1Auth = authOf(f.passengerUserId(), "pax1", Set.of(Role.PASSENGER),
                "SERVICE_REQUEST_READ", "SERVICE_REQUEST_CREATE");
        var pax2Auth = authOf(pax2[0], "pax2", Set.of(Role.PASSENGER),
                "SERVICE_REQUEST_READ", "SERVICE_REQUEST_CREATE");

        // 9a. Roster: OPS sees both (including unassigned), ONBOARD_STAFF sees only assigned (1), PASSENGER gets 403
        mvc.perform(get("/servicepackage/cruises/{c}/schedules/{s}/requests?page=0&size=20", f.cruiseId(), schedId)
                        .with(authentication(opsAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));

        mvc.perform(get("/servicepackage/cruises/{c}/schedules/{s}/requests?page=0&size=20", f.cruiseId(), schedId)
                        .with(authentication(staffAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].id").value(req1.getServiceRequestId().toString()));

        mvc.perform(get("/servicepackage/cruises/{c}/schedules/{s}/requests", f.cruiseId(), schedId)
                        .with(authentication(pax1Auth)))
                .andExpect(status().isForbidden());

        // 9b. Action permission split: assign-only cannot accept; execute-only cannot assign
        mvc.perform(post("/servicepackage/requests/{id}/actions/accept", req1.getServiceRequestId())
                        .with(authentication(assignOnlyAuth)).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/servicepackage/requests/{id}/actions/assign", req2.getServiceRequestId())
                        .with(authentication(execOnlyAuth)).with(csrf()))
                .andExpect(status().isForbidden());

        // 9c. Cross-owner read/cancel blocked with 403
        mvc.perform(get("/servicepackage/requests/{id}", req1.getServiceRequestId())
                        .with(authentication(pax2Auth)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/servicepackage/requests/{id}/cancel", req1.getServiceRequestId())
                        .with(authentication(pax2Auth)).with(csrf()))
                .andExpect(status().isForbidden());

        // 9d. Wrong cruise schedule -> SERVICE_SCHEDULE_CRUISE_MISMATCH
        Fixture fOther = createBaseFixture(CruiseStatus.PUBLISHED, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, null, null);
        UUID otherSched = createSchedule(fOther.cruiseId(), f.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 5, "OPEN");
        assertEquals("SERVICE_SCHEDULE_CRUISE_MISMATCH", assertThrows(BusinessException.class, () -> inNewTx(() ->
                requestService.create(f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), otherSched, 1, "x", null))).getCode());

        // 9e. Cruise status DRAFT -> SERVICE_BOOKING_NOT_OPEN, 0 rows written
        inNewTxVoid(() -> jdbc.update("UPDATE \"Cruise\" SET status='DRAFT' WHERE cruise_id=?", f.cruiseId()));
        assertEquals("SERVICE_BOOKING_NOT_OPEN", assertThrows(BusinessException.class, () -> inNewTx(() ->
                requestService.create(f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), schedId, 1, "draft", null))).getCode());
    }

    // =========================================================================
    // CASE 10: Idempotency Readback, Replay, Conflict & Reschedule Rollback
    // =========================================================================
    @Test
    void case10_idempotencyReadbackReplayConflictAndRescheduleRollback() throws Exception {
        Fixture f = createBaseFixture(CruiseStatus.PUBLISHED, BigDecimal.ZERO, "VND",
                "SESSION", ServiceUsagePolicy.UNLIMITED, null, null, null);
        UUID[] pax2 = addSecondPassenger(f, null, null, "SESSION");
        UUID sched1 = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(2, ChronoUnit.HOURS), Instant.now().plus(3, ChronoUnit.HOURS), 5, "OPEN");
        UUID schedFull = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(4, ChronoUnit.HOURS), Instant.now().plus(5, ChronoUnit.HOURS), 1, "OPEN");
        UUID schedOpen = createSchedule(f.cruiseId(), f.serviceId(),
                Instant.now().plus(6, ChronoUnit.HOURS), Instant.now().plus(7, ChronoUnit.HOURS), 5, "OPEN");

        // Fill schedFull with pax2
        inNewTx(() -> requestService.create(pax2[0], f.serviceId(), pax2[1], schedFull, 1, "filler", null));

        String opKey = "op-" + tag();
        ServiceRequest first = inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), sched1, 2, "orig", opKey));

        // 10a. Replay same actor + same payload -> same request ID, still 1 row
        ServiceRequest replay = inNewTx(() -> requestService.create(
                f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), sched1, 2, "orig", opKey));
        assertEquals(first.getServiceRequestId(), replay.getServiceRequestId());
        assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"ServiceRequest\" WHERE idempotency_key=?", Long.class, opKey));

        // 10b. Replay same key + different payload -> IDEMPOTENCY_CONFLICT
        assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(BusinessException.class, () -> inNewTx(() ->
                requestService.create(f.passengerUserId(), f.serviceId(), f.bookingPassengerId(), sched1, 3, "orig", opKey))).getCode());

        // 10c. Readback via HTTP /by-operation-key: same actor -> 200; other actor -> 403
        var pax1Auth = authOf(f.passengerUserId(), "pax1", Set.of(Role.PASSENGER), "SERVICE_REQUEST_CREATE");
        var pax2Auth = authOf(pax2[0], "pax2", Set.of(Role.PASSENGER), "SERVICE_REQUEST_CREATE");
        mvc.perform(get("/servicepackage/requests/by-operation-key").param("key", opKey).with(authentication(pax1Auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(first.getServiceRequestId().toString()));
        mvc.perform(get("/servicepackage/requests/by-operation-key").param("key", opKey).with(authentication(pax2Auth)))
                .andExpect(status().isForbidden());

        // 10d. Reschedule to FULL target -> SERVICE_SCHEDULE_FULL, rollback preserves old slot & qty=2
        assertEquals("SERVICE_SCHEDULE_FULL", assertThrows(BusinessException.class, () -> inNewTx(() ->
                requestService.reschedule(first.getServiceRequestId(), f.passengerUserId(), sched1, schedFull, 1, "resched-full"))).getCode());
        assertEquals(sched1, jdbc.queryForObject(
                "SELECT service_schedule_id FROM \"ServiceRequest\" WHERE service_request_id=?", UUID.class, first.getServiceRequestId()));
        assertEquals(2, jdbc.queryForObject(
                "SELECT quantity FROM \"ServiceRequest\" WHERE service_request_id=?", Integer.class, first.getServiceRequestId()));

        // 10e. Reschedule to OPEN target -> succeeds, replay succeeds, conflict fails
        String reschedKey = "resched-" + tag();
        var moved = inNewTx(() -> requestService.reschedule(
                first.getServiceRequestId(), f.passengerUserId(), sched1, schedOpen, 3, reschedKey));
        assertEquals(schedOpen, moved.scheduleId());
        assertEquals(3, moved.quantity());
        var movedReplay = inNewTx(() -> requestService.reschedule(
                first.getServiceRequestId(), f.passengerUserId(), sched1, schedOpen, 3, reschedKey));
        assertEquals(moved, movedReplay);
        assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(BusinessException.class, () -> inNewTx(() ->
                requestService.reschedule(first.getServiceRequestId(), f.passengerUserId(), sched1, schedOpen, 4, reschedKey))).getCode());
    }

    @Test
    void case11_assignmentSelectsEmployeeAndStartEnforcesRealServingWindow() throws Exception {
        Fixture f=createBaseFixture(CruiseStatus.IN_PROGRESS,BigDecimal.ZERO,"VND","SESSION",ServiceUsagePolicy.UNLIMITED,null,null,null);
        UUID slot=createSchedule(f.cruiseId(),f.serviceId(),Instant.now().plus(1,ChronoUnit.HOURS),Instant.now().plus(2,ChronoUnit.HOURS),5,"OPEN");
        var request=inNewTx(()->requestService.create(f.passengerUserId(),f.serviceId(),f.bookingPassengerId(),slot,1,"guard test",null));
        var ops=authOf(f.opsUserId(),"ops-assign-target",Set.of(Role.OPERATIONS_MANAGER),"SERVICE_REQUEST_ASSIGN","SERVICE_REQUEST_EXECUTE");
        var employee=authOf(f.staffUserId(),"employee-start",Set.of(Role.ONBOARD_STAFF),"SERVICE_REQUEST_EXECUTE");
        String assignmentUrl="/servicepackage/requests/"+request.getServiceRequestId()+"/actions/assign";
        mvc.perform(post(assignmentUrl).with(authentication(ops)).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SERVICE_ASSIGNEE_REQUIRED"));
        mvc.perform(post(assignmentUrl).with(authentication(ops)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assignedUserId\":\""+f.opsUserId()+"\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVICE_ASSIGNEE_INELIGIBLE"));
        Fixture other=createBaseFixture(CruiseStatus.IN_PROGRESS,BigDecimal.ZERO,"VND","SESSION",ServiceUsagePolicy.UNLIMITED,null,null,null);
        mvc.perform(post(assignmentUrl).with(authentication(ops)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assignedUserId\":\""+other.staffUserId()+"\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVICE_ASSIGNEE_INELIGIBLE"));
        mvc.perform(post(assignmentUrl).with(authentication(ops)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assignedUserId\":\""+f.staffUserId()+"\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.assignedUserId").value(f.staffUserId().toString()));
        assertEquals(f.staffUserId(),jdbc.queryForObject("SELECT assigned_user_id FROM \"ServiceRequest\" WHERE service_request_id=?",UUID.class,request.getServiceRequestId()));
        inNewTxVoid(()->requestService.transitionAssignedRequest(request.getServiceRequestId(),f.staffUserId(),"accept",null,null));
        String startUrl="/servicepackage/requests/"+request.getServiceRequestId()+"/actions/start";
        mvc.perform(post(startUrl).with(authentication(employee)).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVICE_START_OUTSIDE_WINDOW"));
        assertEquals("ACCEPTED",jdbc.queryForObject("SELECT status::text FROM \"ServiceRequest\" WHERE service_request_id=?",String.class,request.getServiceRequestId()));
        inNewTxVoid(()->jdbc.update("UPDATE \"ServiceSchedule\" SET starts_at=?, ends_at=? WHERE service_schedule_id=?",Timestamp.from(Instant.now().minus(1,ChronoUnit.HOURS)),Timestamp.from(Instant.now().minus(1,ChronoUnit.MINUTES)),slot));
        mvc.perform(post(startUrl).with(authentication(employee)).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVICE_START_OUTSIDE_WINDOW"));
        inNewTxVoid(()->jdbc.update("UPDATE \"ServiceSchedule\" SET starts_at=?, ends_at=?, status='CLOSED' WHERE service_schedule_id=?",Timestamp.from(Instant.now().minus(5,ChronoUnit.MINUTES)),Timestamp.from(Instant.now().plus(55,ChronoUnit.MINUTES)),slot));
        inNewTxVoid(()->jdbc.update("UPDATE \"Cruise\" SET status='PUBLISHED' WHERE cruise_id=?",f.cruiseId()));
        mvc.perform(post(startUrl).with(authentication(employee)).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVICE_START_NOT_ALLOWED"));
        inNewTxVoid(()->jdbc.update("UPDATE \"Cruise\" SET status='IN_PROGRESS' WHERE cruise_id=?",f.cruiseId()));
        inNewTxVoid(()->jdbc.update("UPDATE \"User\" SET status='LOCKED' WHERE user_id=?",f.staffUserId()));
        mvc.perform(post(assignmentUrl).with(authentication(ops)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assignedUserId\":\""+f.staffUserId()+"\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVICE_ASSIGNEE_INELIGIBLE"));
        inNewTxVoid(()->jdbc.update("UPDATE \"User\" SET status='ACTIVE' WHERE user_id=?",f.staffUserId()));
        mvc.perform(post(startUrl).with(authentication(employee)).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));
    }
}
