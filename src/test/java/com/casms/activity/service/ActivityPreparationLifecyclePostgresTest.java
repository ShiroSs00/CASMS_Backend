package com.casms.activity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.activity.entity.OnboardActivity;
import com.casms.activity.enums.OnboardActivityStatus;
import com.casms.activity.repository.OnboardActivityRepository;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.service.CruisePackageService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

/**
 * Prompt 08 real PostgreSQL 16 + Spring Security JWT proxy regression tests:
 * - 08-AC02: Direct HTTP open / weather-reschedule blocked on DRAFT cruise
 * - 08-AC03: PLANNED valid activity accepted by package planEligibility; CANCELLED rejected
 * - 08-AC05: Availability separates physicalRemaining vs acceptingRegistrations & blockers
 * - 08-AC06 / 08-AC09: PUBLISHED cruise allows open & preserves registration guards
 * - 08-AC08: Real SQL GET /cruise-plans/{cruiseId}/package-coverage (empty & missing)
 * - 08-AC10: Historical OPEN activity + Registration preserved; new mutations blocked on DRAFT
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:postgres}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:}",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class ActivityPreparationLifecyclePostgresTest {

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JwtService jwtService;
    @Autowired private UserRepository userRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private OnboardActivityRepository activityRepository;
    @Autowired private ActivityService activityService;
    @Autowired private CruisePackageService cruisePackageService;

    private record Fixture(
            User asm,
            User ops,
            Ship ship,
            Deck deck,
            Cabin cabin,
            Cruise draftCruise,
            Cruise publishedCruise,
            OnboardActivity draftPlannedActivity,
            OnboardActivity publishedPlannedActivity) {}

    private Fixture createFixture() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        User asm = saveUser("asm_p08_" + tag, Role.ACTIVITY_SERVICE_MANAGER);
        User ops = saveUser("ops_p08_" + tag, Role.OPERATIONS_MANAGER);

        Ship ship = new Ship();
        ship.setShipCode("SP08-" + tag);
        ship.setShipName("Ship P08 " + tag);
        ship.setTotalCapacity(200);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(5);
        deck.setDeckName("Boong 5");
        deck = deckRepository.saveAndFlush(deck);

        Cabin cabin = new Cabin();
        cabin.setShip(ship);
        cabin.setDeck(deck);
        cabin.setCabinNumber("C" + tag.substring(0, 6));
        cabin.setCabinType(CabinType.INTERIOR);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        cabin = cabinRepository.saveAndFlush(cabin);

        Port port = new Port();
        port.setPortCode("PP08-" + tag);
        port.setPortName("Ha Long " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Instant dep = Instant.now().plus(10, ChronoUnit.DAYS);
        Instant ret = Instant.now().plus(14, ChronoUnit.DAYS);

        Cruise draft = new Cruise();
        draft.setCruiseCode("CR-P08-DR-" + tag);
        draft.setCruiseName("Cruise Draft P08 " + tag);
        draft.setShip(ship);
        draft.setDeparturePort(port);
        draft.setReturnPort(port);
        draft.setDepartureDatetime(dep);
        draft.setReturnDatetime(ret);
        draft.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        draft.setStatus(CruiseStatus.DRAFT);
        draft = cruiseRepository.saveAndFlush(draft);

        Cruise published = new Cruise();
        published.setCruiseCode("CR-P08-PB-" + tag);
        published.setCruiseName("Cruise Published P08 " + tag);
        published.setShip(ship);
        published.setDeparturePort(port);
        published.setReturnPort(port);
        published.setDepartureDatetime(dep);
        published.setReturnDatetime(ret);
        published.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        published.setStatus(CruiseStatus.PUBLISHED);
        published = cruiseRepository.saveAndFlush(published);

        OnboardActivity draftAct = saveActivity(
                "ACT-DR-" + tag, "Workshop Đèn Lồng " + tag, draft, deck,
                OnboardActivityStatus.PLANNED, dep.plus(1, ChronoUnit.DAYS), dep.plus(1, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS), 25);
        OnboardActivity pubAct = saveActivity(
                "ACT-PB-" + tag, "Gala Tối " + tag, published, deck,
                OnboardActivityStatus.PLANNED, dep.plus(1, ChronoUnit.DAYS), dep.plus(1, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS), 25);

        // Assign ASM to both cruises via CruiseWorkHandoff (IN_PROGRESS) so resource scope allows access
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff"(
                    cruise_id, work_group, requested_by, assignee_id, request_text, status)
                VALUES (?, 'ASM', ?, ?, 'Phân công ASM P08', 'IN_PROGRESS')
                """, draft.getCruiseId(), ops.getUserId(), asm.getUserId());
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff"(
                    cruise_id, work_group, requested_by, assignee_id, request_text, status)
                VALUES (?, 'ASM', ?, ?, 'Phân công ASM P08 Pub', 'IN_PROGRESS')
                """, published.getCruiseId(), ops.getUserId(), asm.getUserId());

        return new Fixture(asm, ops, ship, deck, cabin, draft, published, draftAct, pubAct);
    }

    private User saveUser(String username, Role role) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(username + "@test.local");
        u.setPasswordHash("$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5g4G6o7H9K3Y0k1fG5u1x3K5z2J6W");
        u.setRoles(Set.of(role));
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.saveAndFlush(u);
    }

    private OnboardActivity saveActivity(
            String code, String name, Cruise cruise, Deck deck, OnboardActivityStatus status,
            Instant start, Instant end, int capacity) {
        OnboardActivity a = new OnboardActivity();
        a.setActivityCode(code);
        a.setActivityName(name);
        a.setCruise(cruise);
        a.setDeck(deck);
        a.setLocation("Sảnh chính Boong 5");
        a.setStartTime(start);
        a.setEndTime(end);
        a.setCapacity(capacity);
        a.setRequiredStaffCount(2);
        a.setPrice(BigDecimal.ZERO);
        a.setCurrencyCode("VND");
        a.setStatus(status);
        a.setCatalogEntry(false);
        return activityRepository.saveAndFlush(a);
    }

    private String bearer(User user) {
        return "Bearer " + jwtService.generateToken(user.getUsername(), user.getUserId());
    }

    @Test
    @DisplayName("08-AC02: Direct HTTP open and weather-reschedule are blocked with 409 on DRAFT cruise")
    void draftCruise_directHttpOpenAndWeatherRescheduleBlocked() throws Exception {
        Fixture f = createFixture();
        UUID actId = f.draftPlannedActivity().getOnboardActivityId();

        mvc.perform(post("/activities/{id}/actions/open", actId)
                        .header("Authorization", bearer(f.asm())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACTIVITY_OPEN_FORBIDDEN_IN_PREPARATION"));

        String dbStatus = jdbc.queryForObject(
                "SELECT status FROM \"OnboardActivity\" WHERE onboard_activity_id = ?",
                String.class, actId);
        assertEquals("PLANNED", dbStatus);

        mvc.perform(post("/api/onboard-operations/activities/{id}/weather-reschedule", actId)
                        .header("Authorization", bearer(f.asm()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newLocation\":\"Phòng 502\",\"reason\":\"Mưa lớn\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACTIVITY_OPERATION_FORBIDDEN_IN_PREPARATION"));
    }

    @Test
    @DisplayName("08-AC05: Availability separates physicalRemaining from acceptingRegistrations on DRAFT cruise")
    void availabilityDetail_separatesPhysicalRemainingFromRegistrationState() throws Exception {
        Fixture f = createFixture();
        UUID actId = f.draftPlannedActivity().getOnboardActivityId();

        mvc.perform(get("/activities/{id}/availability", actId)
                        .header("Authorization", bearer(f.asm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.capacity").value(25))
                .andExpect(jsonPath("$.data.availableSeats").value(0))
                .andExpect(jsonPath("$.data.physicalRemaining").value(25))
                .andExpect(jsonPath("$.data.acceptingRegistrations").value(false))
                .andExpect(jsonPath("$.data.registrationBlocker").value("CRUISE_IN_PREPARATION"))
                .andExpect(jsonPath("$.data.canManageLifecycle").value(false))
                .andExpect(jsonPath("$.data.lifecycleBlocker").value("CRUISE_IN_PREPARATION"))
                .andExpect(jsonPath("$.data.cruiseStatus").value("DRAFT"));
    }

    @Test
    @DisplayName("08-AC06 & 08-AC09: PUBLISHED cruise allows open and preserves registration guards")
    void publishedCruise_lifecycleOpenAndRegistrationGuardsWork() throws Exception {
        Fixture f = createFixture();
        UUID actId = f.publishedPlannedActivity().getOnboardActivityId();

        mvc.perform(post("/activities/{id}/actions/open", actId)
                        .header("Authorization", bearer(f.asm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"));

        mvc.perform(get("/activities/{id}/availability", actId)
                        .header("Authorization", bearer(f.asm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.capacity").value(25))
                .andExpect(jsonPath("$.data.availableSeats").value(25))
                .andExpect(jsonPath("$.data.physicalRemaining").value(25))
                .andExpect(jsonPath("$.data.acceptingRegistrations").value(true))
                .andExpect(jsonPath("$.data.registrationBlocker").doesNotExist())
                .andExpect(jsonPath("$.data.canManageLifecycle").value(true))
                .andExpect(jsonPath("$.data.lifecycleBlocker").doesNotExist())
                .andExpect(jsonPath("$.data.cruiseStatus").value("PUBLISHED"));

        // 08-AC09: registering a non-existent / unconfirmed booking passenger still fails closed
        assertThrows(Exception.class, () ->
                activityService.register(UUID.randomUUID(), actId, 1, f.asm().getUserId(), true));
    }

    @Test
    @DisplayName("08-AC03: Package planEligibility accepts valid unbound PLANNED activity, rejects CANCELLED")
    void packagePlanEligibility_acceptsValidPlannedActivity_andRejectsCancelled() {
        Fixture f = createFixture();
        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID templateId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID benefitId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO "FarePackageTemplate"(template_id, template_code, created_by, created_at)
                VALUES (?, ?, ?, now())
                """, templateId, "TPL-P08-" + tag, f.asm().getUserId());

        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"(
                    template_version_id, template_id, version_number, name, logical_categories, status, created_at, source_ship_id)
                VALUES (?, ?, 1, ?, '["INTERIOR"]'::jsonb, 'PUBLISHED', now(), ?)
                """, versionId, templateId, "Gói P08 " + tag, f.ship().getShipId());

        jdbc.update("""
                INSERT INTO "CruisePackageLogicalCategory"(
                    logical_category_id, origin_template_id, display_name, source_ship_id, source_cabin_type)
                VALUES (?, ?, ?, ?, 'INTERIOR')
                """, categoryId, templateId, "Interior " + tag, f.ship().getShipId());

        jdbc.update("""
                INSERT INTO "CruisePackageVersionCategory"(logical_category_id, template_version_id)
                VALUES (?, ?)
                """, categoryId, versionId);

        jdbc.update("""
                INSERT INTO "FarePackageBenefit"(
                    benefit_id, template_version_id, inclusion, onboard_activity_id, eligibility)
                VALUES (?, ?, 'INCLUDED', ?, 'ALL')
                """, benefitId, versionId, f.draftPlannedActivity().getOnboardActivityId());

        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO "DepartureFarePackage"(
                    offer_id, cruise_id, template_version_id, ship_id, logical_category, proposed_cabin_type,
                    commercial_revision, sales_start, sales_end, status, created_at, created_by, logical_category_id)
                VALUES (?, ?, ?, ?, 'INTERIOR', 'INTERIOR', 1, ?, ?, 'DRAFT', now(), ?, ?)
                """,
                offerId, f.draftCruise().getCruiseId(), versionId, f.ship().getShipId(),
                Timestamp.from(now.minus(1, ChronoUnit.DAYS)),
                Timestamp.from(now.plus(5, ChronoUnit.DAYS)),
                f.asm().getUserId(), categoryId);

        jdbc.update("""
                INSERT INTO "DepartureFarePackagePrice"(
                    price_revision_id, offer_id, template_version_id, revision_number, offer_commercial_revision,
                    amount, currency_code, price_unit, status, created_by, created_at, submitted_by, submitted_at)
                VALUES (?, ?, ?, 1, 1, 5000000, 'VND', 'PERSON', 'SUBMITTED', ?, now(), ?, now())
                """, priceId, offerId, versionId, f.asm().getUserId(), f.asm().getUserId());

        var candidates = cruisePackageService.planCandidates(f.draftCruise().getCruiseId());
        var target = candidates.stream()
                .filter(c -> offerId.equals(c.product().offer().getId()))
                .findFirst()
                .orElseThrow();

        boolean hasIncludedUnavailable = target.planEligibility().blockers().stream()
                .anyMatch(b -> "INCLUDED_BENEFIT_UNAVAILABLE".equals(b.code()));
        assertFalse(hasIncludedUnavailable,
                "Valid PLANNED activity must satisfy preparation configuration readiness without requiring OPEN. Blockers: "
                        + target.planEligibility().blockers());

        // Now cancel the activity and verify INCLUDED_BENEFIT_UNAVAILABLE is raised
        jdbc.update("UPDATE \"OnboardActivity\" SET status = 'CANCELLED' WHERE onboard_activity_id = ?",
                f.draftPlannedActivity().getOnboardActivityId());

        var afterCancel = cruisePackageService.planCandidates(f.draftCruise().getCruiseId()).stream()
                .filter(c -> offerId.equals(c.product().offer().getId()))
                .findFirst()
                .orElseThrow();
        assertTrue(afterCancel.planEligibility().blockers().stream()
                .anyMatch(b -> "INCLUDED_BENEFIT_UNAVAILABLE".equals(b.code())),
                "CANCELLED activity must still block INCLUDED_BENEFIT_UNAVAILABLE");
    }

    @Test
    @DisplayName("08-AC08: Real PostgreSQL GET /cruise-plans/{cruiseId}/package-coverage empty vs missing")
    void packageCoverage_realSqlOnPostgres_emptyAndMissingRequiredService() throws Exception {
        Fixture f = createFixture();
        UUID cruiseId = f.draftCruise().getCruiseId();

        // 1. Empty intents
        mvc.perform(get("/cruise-plans/{cruiseId}/package-coverage", cruiseId)
                        .header("Authorization", bearer(f.asm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cruiseId").value(cruiseId.toString()))
                .andExpect(jsonPath("$.data.summary.requiredCount").value(0))
                .andExpect(jsonPath("$.data.summary.missingCount").value(0))
                .andExpect(jsonPath("$.data.requiredItems.length()").value(0));

        // 2. A package intent alone does not contribute to offer coverage.
        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID svcId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Service"(service_id, service_code, service_name, service_type, requires_schedule, status, created_at, updated_at)
                VALUES (?, ?, ?, 'SPA', false, 'ACTIVE', now(), now())
                """, svcId, "SV-P08-" + tag, "Spa Thư Giãn " + tag);
        jdbc.update("""
                INSERT INTO "FarePackageTemplate"(template_id, template_code, created_by, created_at)
                VALUES (?, ?, ?, now())
                """, tplId, "TPL-COV-" + tag, f.asm().getUserId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"(
                    template_version_id, template_id, version_number, name, logical_categories, status, created_at)
                VALUES (?, ?, 1, ?, '["INTERIOR"]'::jsonb, 'PUBLISHED', now())
                """, verId, tplId, "Gói Spa " + tag);
        jdbc.update("""
                INSERT INTO "FarePackageBenefit"(
                    benefit_id, template_version_id, inclusion, service_id, eligibility)
                VALUES (?, ?, 'INCLUDED', ?, 'ALL')
                """, UUID.randomUUID(), verId, svcId);
        jdbc.update("""
                INSERT INTO "CruisePackageIntent"(cruise_id, template_version_id, created_by)
                VALUES (?, ?, ?)
                """, cruiseId, verId, f.asm().getUserId());

        mvc.perform(get("/cruise-plans/{cruiseId}/package-coverage", cruiseId)
                        .header("Authorization", bearer(f.asm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.requiredCount").value(0))
                .andExpect(jsonPath("$.data.requiredItems.length()").value(0));

        // 3. Apply the version as an offer to expose the missing required service.
        UUID categoryId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "CruisePackageLogicalCategory"(
                    logical_category_id, origin_template_id, display_name, source_ship_id, source_cabin_type)
                VALUES (?, ?, ?, ?, 'INTERIOR')
                """, categoryId, tplId, "Interior " + tag, f.ship().getShipId());
        jdbc.update("""
                INSERT INTO "CruisePackageVersionCategory"(logical_category_id, template_version_id)
                VALUES (?, ?)
                """, categoryId, verId);
        jdbc.update("""
                INSERT INTO "DepartureFarePackage"(
                    offer_id, cruise_id, template_version_id, ship_id, logical_category, proposed_cabin_type,
                    commercial_revision, sales_start, sales_end, status, created_at, created_by, logical_category_id)
                VALUES (?, ?, ?, ?, 'INTERIOR', 'INTERIOR', 1, now(), now() + interval '1 day', 'DRAFT', now(), ?, ?)
                """, UUID.randomUUID(), cruiseId, verId, f.ship().getShipId(), f.asm().getUserId(), categoryId);

        mvc.perform(get("/cruise-plans/{cruiseId}/package-coverage", cruiseId)
                        .header("Authorization", bearer(f.asm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.requiredCount").value(1))
                .andExpect(jsonPath("$.data.summary.missingCount").value(1))
                .andExpect(jsonPath("$.data.requiredItems[0].serviceId").value(svcId.toString()))
                .andExpect(jsonPath("$.data.requiredItems[0].status").value("MISSING"));
    }

    @Test
    @DisplayName("08-AC10: Historical OPEN activity on DRAFT cruise is not reset; existing registration intact; new registration blocked")
    void historicalOpenActivityOnDraftCruise_preservedAndNewMutationsBlocked() throws Exception {
        Fixture f = createFixture();
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Instant dep = f.draftCruise().getDepartureDatetime();
        OnboardActivity historicalOpen = saveActivity(
                "ACT-HIST-" + tag, "Hoạt động lịch sử OPEN " + tag,
                f.draftCruise(), f.deck(), OnboardActivityStatus.OPEN,
                dep.plus(1, ChronoUnit.DAYS), dep.plus(1, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS), 20);

        UUID passengerId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID bpId = UUID.randomUUID();
        UUID regId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO "Passenger"(passenger_id, full_name, email, phone_number, nationality, created_at)
                VALUES (?, 'Nguyen Van Hist', ?, '0900000001', 'VN', now())
                """, passengerId, "hist_" + tag + "@test.local");
        jdbc.update("""
                INSERT INTO "Booking"(
                    booking_id, booking_reference, cruise_id, booked_by_user_id, booking_status,
                    agreed_fare_amount, currency, required_deposit_amount, created_at)
                VALUES (?, ?, ?, ?, 'Confirmed', 1000000, 'VND', 200000, now())
                """, bookingId, "BK-HIST-" + tag, f.draftCruise().getCruiseId(), f.ops().getUserId());
        jdbc.update("""
                INSERT INTO "BookingPassenger"(booking_passenger_id, booking_id, passenger_id, participation_status)
                VALUES (?, ?, ?, 'Active')
                """, bpId, bookingId, passengerId);
        jdbc.update("""
                INSERT INTO "Registration"(
                    registration_id, passenger_id, booking_passenger_id, onboard_activity_id,
                    quantity, status, registration_time, created_at, updated_at)
                VALUES (?, ?, ?, ?, 3, 'CONFIRMED', now(), now(), now())
                """, regId, passengerId, bpId, historicalOpen.getOnboardActivityId());

        // Reading availability does NOT reset status or delete registrations
        mvc.perform(get("/activities/{id}/availability", historicalOpen.getOnboardActivityId())
                        .header("Authorization", bearer(f.asm())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.capacity").value(20))
                .andExpect(jsonPath("$.data.physicalRemaining").value(17))
                .andExpect(jsonPath("$.data.availableSeats").value(0))
                .andExpect(jsonPath("$.data.acceptingRegistrations").value(false))
                .andExpect(jsonPath("$.data.registrationBlocker").value("CRUISE_IN_PREPARATION"))
                .andExpect(jsonPath("$.data.canManageLifecycle").value(false));

        String dbStatus = jdbc.queryForObject(
                "SELECT status FROM \"OnboardActivity\" WHERE onboard_activity_id = ?",
                String.class, historicalOpen.getOnboardActivityId());
        Integer regCount = jdbc.queryForObject(
                "SELECT count(*) FROM \"Registration\" WHERE onboard_activity_id = ?",
                Integer.class, historicalOpen.getOnboardActivityId());
        assertEquals("OPEN", dbStatus);
        assertEquals(1, regCount);

        // New registration mutation on DRAFT cruise is blocked by phase policy
        BusinessException ex = assertThrows(BusinessException.class, () ->
                activityService.register(bpId, historicalOpen.getOnboardActivityId(), 1, f.ops().getUserId(), true));
        assertEquals("ACTIVITY_REGISTRATION_FORBIDDEN_IN_PREPARATION", ex.getCode());
    }
}
