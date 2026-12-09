package com.casms.ship.service;

import com.casms.activity.repository.OnboardActivityRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.repository.TourPackageRepository;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import com.casms.ship.dto.request.CruiseUpdateDraftRequest;
import com.casms.ship.dto.response.CruiseResponse;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruisePreparationSection;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.*;
import com.casms.staffing.StaffingWorkflowService;
import com.casms.trip.repository.TripScheduleVersionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CruiseDraftPassengerScaleUi03bTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private CruiseRepository cruiseRepository;
    private BookingRepository bookingRepository;
    private CruisePreparationService preparationService;
    private CruiseAuditService auditService;
    private JdbcTemplate jdbc;
    private CruiseService cruiseService;

    private UUID cruiseId;
    private UUID coordinatorId;
    private Cruise draftCruise;

    @BeforeEach
    void setUp() {
        cruiseRepository = mock(CruiseRepository.class);
        bookingRepository = mock(BookingRepository.class);
        preparationService = mock(CruisePreparationService.class);
        auditService = mock(CruiseAuditService.class);
        jdbc = mock(JdbcTemplate.class);

        cruiseService = new CruiseService(
                cruiseRepository,
                mock(ShipRepository.class),
                mock(PortRepository.class),
                mock(DeckRepository.class),
                mock(CabinRepository.class),
                mock(ItineraryRepository.class),
                bookingRepository,
                mock(BookingPassengerRepository.class),
                mock(CabinAssignmentRepository.class),
                mock(CruiseCheckinRepository.class),
                mock(BusinessCodeGenerator.class),
                mock(TripScheduleVersionRepository.class),
                mock(ScheduleMaterializationService.class),
                mock(CruiseStaffRepository.class),
                mock(StaffingWorkflowService.class),
                mock(CruiseRegulationService.class),
                mock(OnboardActivityRepository.class),
                mock(ShoreExcursionRepository.class),
                mock(CruiseTourPackageRepository.class),
                mock(CruiseStopRepository.class),
                mock(CruiseRegulationRepository.class),
                mock(CruiseImpactTaskRepository.class),
                mock(TourPackageRepository.class),
                mock(UserRepository.class),
                mock(ItineraryDayRepository.class),
                mock(CruiseImpactAssessmentService.class),
                preparationService,
                mock(CruisePricingPolicyRepository.class),
                mock(OperationalIssueRepository.class),
                auditService,
                mock(CruisePackageService.class),
                mock(CruiseMainflowService.class),
                mock(ShipClassificationExpiryService.class),
                mock(ServiceScheduleManagementService.class),
                null // jdbc = null keeps unit tests isolated from raw SQL; jdbc-backed paths tested separately below
        );

        cruiseId = UUID.randomUUID();
        coordinatorId = UUID.randomUUID();

        User coord = new User();
        coord.setUserId(coordinatorId);

        Ship ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        ship.setShipCode("SH-600");
        ship.setShipName("Grand Ocean 600");
        ship.setTotalCapacity(600);

        Port port = new Port();
        port.setPortId(UUID.randomUUID());
        port.setPortName("Ha Long");

        Instant dep = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        draftCruise = new Cruise();
        draftCruise.setCruiseId(cruiseId);
        draftCruise.setCruiseCode("CR-UI03B");
        draftCruise.setCruiseName("UI03B Test Cruise");
        draftCruise.setStatus(CruiseStatus.DRAFT);
        draftCruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        draftCruise.setDepartureDatetime(dep);
        draftCruise.setReturnDatetime(dep.plus(3, ChronoUnit.DAYS));
        draftCruise.setBookingOpensAt(dep.minus(20, ChronoUnit.DAYS));
        draftCruise.setBookingClosesAt(dep.minus(2, ChronoUnit.DAYS));
        draftCruise.setGuidanceOpensAt(dep.minus(2, ChronoUnit.DAYS));
        draftCruise.setGuidanceClosesAt(dep.minus(1, ChronoUnit.HOURS));
        draftCruise.setDeparturePort(port);
        draftCruise.setReturnPort(port);
        draftCruise.setShip(ship);
        draftCruise.setRevision(12L);
        draftCruise.setExpectedPassengerCount(600);
        draftCruise.setPreparationCoordinator(coord);

        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(draftCruise));
        when(bookingRepository.countByCruiseCruiseId(cruiseId)).thenReturn(0L);
        when(cruiseRepository.save(any(Cruise.class))).thenAnswer(inv -> {
            Cruise c = inv.getArgument(0);
            c.setRevision(c.getRevision() + 1);
            return c;
        });
        when(preparationService.invalidateSignoffsForSections(eq(cruiseId), eq(List.of("SAFETY_CREW", "HOTEL_CABIN")), anyString()))
                .thenReturn(List.of("SAFETY_CREW", "HOTEL_CABIN"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(UUID userId, Role role) {
        CasmsPrincipal principal = mock(CasmsPrincipal.class);
        when(principal.getUserId()).thenReturn(userId);
        when(principal.hasRole(Role.ADMIN)).thenReturn(role == Role.ADMIN);
        when(principal.hasRole(role)).thenReturn(true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    @Test
    @DisplayName("UI-03B: Jackson distinguishes omitted expectedPassengerCount vs explicit null vs non-integer")
    void jsonDeserializationRules() throws Exception {
        // Omitted -> expectedPassengerCountProvided == false
        CruiseUpdateDraftRequest omitted = mapper.readValue("{\"cruiseName\":\"Only Name\",\"expectedRevision\":12}", CruiseUpdateDraftRequest.class);
        assertFalse(omitted.isExpectedPassengerCountProvided());
        assertNull(omitted.getExpectedPassengerCount());

        // Explicit null -> expectedPassengerCountProvided == true, value == null
        CruiseUpdateDraftRequest explicitNull = mapper.readValue("{\"expectedPassengerCount\":null,\"expectedRevision\":12}", CruiseUpdateDraftRequest.class);
        assertTrue(explicitNull.isExpectedPassengerCountProvided());
        assertNull(explicitNull.getExpectedPassengerCount());

        // Valid positive int -> provided == true, value == 300
        CruiseUpdateDraftRequest valid = mapper.readValue("{\"expectedPassengerCount\":300,\"expectedRevision\":12}", CruiseUpdateDraftRequest.class);
        assertTrue(valid.isExpectedPassengerCountProvided());
        assertEquals(300, valid.getExpectedPassengerCount());

        // Fractional / string -> rejected by PassengerCountDeserializer
        assertThrows(MismatchedInputException.class,
                () -> mapper.readValue("{\"expectedPassengerCount\":300.5}", CruiseUpdateDraftRequest.class));
        assertThrows(MismatchedInputException.class,
                () -> mapper.readValue("{\"expectedPassengerCount\":\"300\"}", CruiseUpdateDraftRequest.class));
    }

    @Test
    @DisplayName("UI-03B: CRM reduces expectedPassengerCount 600 -> 300, increments revision, selectively invalidates SAFETY_CREW & HOTEL_CABIN")
    void reduce600To300_success() {
        authenticateAs(coordinatorId, Role.CRUISE_MANAGER);
        CruiseUpdateDraftRequest req = new CruiseUpdateDraftRequest();
        req.setExpectedPassengerCount(300);
        req.setExpectedRevision(12L);

        CruiseResponse res = cruiseService.updateDraft(cruiseId, req);

        assertEquals(300, res.getExpectedPassengerCount());
        assertEquals(300, res.getExpectedPassengers());
        assertEquals(13L, res.getRevision());
        assertNotNull(res.getPassengerScaleImpact());
        assertEquals(600, res.getPassengerScaleImpact().previousExpectedPassengerCount());
        assertEquals(300, res.getPassengerScaleImpact().currentExpectedPassengerCount());
        assertTrue(res.getPassengerScaleImpact().changed());
        assertEquals(List.of("SAFETY_CREW", "HOTEL_CABIN"), res.getPassengerScaleImpact().invalidatedPreparationSections());
        assertTrue(res.getPassengerScaleImpact().reviewRequiredAreas().containsAll(
                List.of("WORKFORCE_REQUIREMENTS", "WORKFORCE_TEAMS", "ECONOMICS_FORECAST", "PREPARATION_SECTIONS")));

        verify(preparationService).invalidateSignoffsForSections(eq(cruiseId), eq(List.of("SAFETY_CREW", "HOTEL_CABIN")), contains("600"));
        verify(auditService).recordEvent(eq(draftCruise), eq("DRAFT_PASSENGER_SCALE_UPDATE"), anyString(), isNull(),
                eq("CRM"), eq("CRUISE_UPDATE_DRAFT"), eq("WHOLE_CRUISE"),
                eq("ExpectedPassengerCount=600"), eq("ExpectedPassengerCount=300"), anyString(), anyString());
    }

    @Test
    @DisplayName("UI-03B: CRM increases expectedPassengerCount within ship capacity (300 -> 550) succeeds")
    void increaseWithinCapacity_success() {
        draftCruise.setExpectedPassengerCount(300);
        authenticateAs(coordinatorId, Role.CRUISE_MANAGER);
        CruiseUpdateDraftRequest req = new CruiseUpdateDraftRequest();
        req.setExpectedPassengerCount(550);
        req.setExpectedRevision(12L);

        CruiseResponse res = cruiseService.updateDraft(cruiseId, req);
        assertEquals(550, res.getExpectedPassengerCount());
        assertEquals(13L, res.getRevision());
        assertTrue(res.getPassengerScaleImpact().changed());
    }

    @Test
    @DisplayName("UI-03B: Rejects exceeding ship capacity (601 > 600), null, 0, negative without mutating entity")
    void validationRejections() {
        authenticateAs(coordinatorId, Role.CRUISE_MANAGER);

        // Exceeds ship capacity -> 409 SHIP_CAPACITY_INSUFFICIENT
        CruiseUpdateDraftRequest overCap = new CruiseUpdateDraftRequest();
        overCap.setExpectedPassengerCount(601);
        overCap.setExpectedRevision(12L);
        BusinessException exCap = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, overCap));
        assertEquals(HttpStatus.CONFLICT, exCap.getStatus());
        assertEquals("SHIP_CAPACITY_INSUFFICIENT", exCap.getCode());

        // Explicit null -> 422 INVALID_EXPECTED_PASSENGER_COUNT
        CruiseUpdateDraftRequest nullReq = new CruiseUpdateDraftRequest();
        nullReq.setExpectedPassengerCount(null);
        BusinessException exNull = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, nullReq));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exNull.getStatus());
        assertEquals("INVALID_EXPECTED_PASSENGER_COUNT", exNull.getCode());

        // Zero -> 422 INVALID_EXPECTED_PASSENGER_COUNT
        CruiseUpdateDraftRequest zeroReq = new CruiseUpdateDraftRequest();
        zeroReq.setExpectedPassengerCount(0);
        BusinessException exZero = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, zeroReq));
        assertEquals("INVALID_EXPECTED_PASSENGER_COUNT", exZero.getCode());

        // Negative -> 422 INVALID_EXPECTED_PASSENGER_COUNT
        CruiseUpdateDraftRequest negReq = new CruiseUpdateDraftRequest();
        negReq.setExpectedPassengerCount(-5);
        BusinessException exNeg = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, negReq));
        assertEquals("INVALID_EXPECTED_PASSENGER_COUNT", exNeg.getCode());

        assertEquals(600, draftCruise.getExpectedPassengerCount());
        assertEquals(12L, draftCruise.getRevision());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    @DisplayName("UI-03B: Rejects non-DRAFT lifecycle, wrong coordinator, stale revision, and committed bookings")
    void lifecycleScopeConcurrencyGuards() {
        // Non-DRAFT lifecycle -> 409 CRUISE_NOT_DRAFT
        for (CruiseStatus blocked : List.of(CruiseStatus.PUBLISHED, CruiseStatus.IN_PROGRESS, CruiseStatus.COMPLETED, CruiseStatus.CANCELLED)) {
            draftCruise.setStatus(blocked);
            CruiseUpdateDraftRequest req = new CruiseUpdateDraftRequest();
            req.setExpectedPassengerCount(300);
            BusinessException ex = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, req));
            assertEquals("CRUISE_NOT_DRAFT", ex.getCode());
        }
        draftCruise.setStatus(CruiseStatus.DRAFT);

        // Wrong CRM coordinator -> 403 CRUISE_SCOPE_FORBIDDEN
        authenticateAs(UUID.randomUUID(), Role.CRUISE_MANAGER);
        CruiseUpdateDraftRequest scopeReq = new CruiseUpdateDraftRequest();
        scopeReq.setExpectedPassengerCount(300);
        BusinessException exScope = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, scopeReq));
        assertEquals(HttpStatus.FORBIDDEN, exScope.getStatus());
        assertEquals("CRUISE_SCOPE_FORBIDDEN", exScope.getCode());

        // Stale revision -> 409 STALE_REVISION
        authenticateAs(coordinatorId, Role.CRUISE_MANAGER);
        CruiseUpdateDraftRequest staleReq = new CruiseUpdateDraftRequest();
        staleReq.setExpectedPassengerCount(300);
        staleReq.setExpectedRevision(11L);
        BusinessException exStale = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, staleReq));
        assertEquals(HttpStatus.CONFLICT, exStale.getStatus());
        assertEquals("STALE_REVISION", exStale.getCode());

        // Committed bookings -> 409 CANNOT_MODIFY_COMMITTED_CRUISE_DIRECTLY
        when(bookingRepository.countByCruiseCruiseId(cruiseId)).thenReturn(3L);
        CruiseUpdateDraftRequest bookedReq = new CruiseUpdateDraftRequest();
        bookedReq.setExpectedPassengerCount(300);
        bookedReq.setExpectedRevision(12L);
        BusinessException exBooked = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, bookedReq));
        assertEquals("CANNOT_MODIFY_COMMITTED_CRUISE_DIRECTLY", exBooked.getCode());

        verify(cruiseRepository, never()).save(any());
    }

    @Test
    @DisplayName("UI-03B: No-op update (same expectedPassengerCount=600) does NOT increment revision or invalidate signoffs")
    void noOpSameValue_doesNotBumpRevisionOrInvalidate() {
        authenticateAs(coordinatorId, Role.CRUISE_MANAGER);
        CruiseUpdateDraftRequest req = new CruiseUpdateDraftRequest();
        req.setExpectedPassengerCount(600);
        req.setExpectedRevision(12L);

        CruiseResponse res = cruiseService.updateDraft(cruiseId, req);

        assertEquals(600, res.getExpectedPassengerCount());
        assertEquals(12L, res.getRevision());
        assertNotNull(res.getPassengerScaleImpact());
        assertFalse(res.getPassengerScaleImpact().changed());
        assertTrue(res.getPassengerScaleImpact().invalidatedPreparationSections().isEmpty());
        verify(cruiseRepository, never()).save(any());
        verify(preparationService, never()).invalidateSignoffsForSections(any(), any(), any());
    }

    @Test
    @DisplayName("UI-03B: PATCH omitting expectedPassengerCount preserves existing value and does not attach passengerScaleImpact")
    void omittedExpectedPassengerCount_preservesValue() {
        authenticateAs(coordinatorId, Role.CRUISE_MANAGER);
        CruiseUpdateDraftRequest req = new CruiseUpdateDraftRequest();
        req.setCruiseName("Renamed Cruise");
        req.setExpectedRevision(12L);

        CruiseResponse res = cruiseService.updateDraft(cruiseId, req);

        assertEquals("Renamed Cruise", res.getCruiseName());
        assertEquals(600, res.getExpectedPassengerCount());
        assertNull(res.getPassengerScaleImpact());
        verify(preparationService, never()).invalidateSignoffsForSections(any(), any(), any());
    }

    @Test
    @DisplayName("UI-03B: Failure during dependent signoff invalidation propagates so transaction rolls back")
    void rollbackPropagationWhenInvalidationFails() {
        authenticateAs(coordinatorId, Role.CRUISE_MANAGER);
        when(preparationService.invalidateSignoffsForSections(eq(cruiseId), anyList(), anyString()))
                .thenThrow(new IllegalStateException("Simulated DB failure during invalidation"));

        CruiseUpdateDraftRequest req = new CruiseUpdateDraftRequest();
        req.setExpectedPassengerCount(300);
        req.setExpectedRevision(12L);

        assertThrows(IllegalStateException.class, () -> cruiseService.updateDraft(cruiseId, req));
    }

    @Test
    @DisplayName("UI-03B: CruisePlanReview lock & committed passenger floor enforced via JDBC")
    void jdbcLocksAndCommittedPassengerFloor() {
        CruiseService jdbcCruiseService = new CruiseService(
                cruiseRepository, mock(ShipRepository.class), mock(PortRepository.class),
                mock(DeckRepository.class), mock(CabinRepository.class), mock(ItineraryRepository.class),
                bookingRepository, mock(BookingPassengerRepository.class), mock(CabinAssignmentRepository.class),
                mock(CruiseCheckinRepository.class), mock(BusinessCodeGenerator.class),
                mock(TripScheduleVersionRepository.class), mock(ScheduleMaterializationService.class),
                mock(CruiseStaffRepository.class), mock(StaffingWorkflowService.class),
                mock(CruiseRegulationService.class), mock(OnboardActivityRepository.class),
                mock(ShoreExcursionRepository.class), mock(CruiseTourPackageRepository.class),
                mock(CruiseStopRepository.class), mock(CruiseRegulationRepository.class),
                mock(CruiseImpactTaskRepository.class), mock(TourPackageRepository.class),
                mock(UserRepository.class), mock(ItineraryDayRepository.class),
                mock(CruiseImpactAssessmentService.class), preparationService,
                mock(CruisePricingPolicyRepository.class), mock(OperationalIssueRepository.class),
                auditService, mock(CruisePackageService.class), mock(CruiseMainflowService.class),
                mock(ShipClassificationExpiryService.class), mock(ServiceScheduleManagementService.class),
                jdbc);

        authenticateAs(coordinatorId, Role.CRUISE_MANAGER);

        // 1. Committed passengers = 350, requesting 300 -> 409 EXPECTED_PASSENGER_COUNT_BELOW_COMMITTED
        when(jdbc.queryForObject(contains("BookingPassenger"), eq(Integer.class), eq(cruiseId))).thenReturn(350);
        CruiseUpdateDraftRequest req = new CruiseUpdateDraftRequest();
        req.setExpectedPassengerCount(300);
        req.setExpectedRevision(12L);
        BusinessException exBelow = assertThrows(BusinessException.class, () -> jdbcCruiseService.updateDraft(cruiseId, req));
        assertEquals(HttpStatus.CONFLICT, exBelow.getStatus());
        assertEquals("EXPECTED_PASSENGER_COUNT_BELOW_COMMITTED", exBelow.getCode());

        // 2. CruisePlanReview status = SUBMITTED -> 409 CRUISE_PLAN_LOCKED
        when(jdbc.queryForObject(contains("BookingPassenger"), eq(Integer.class), eq(cruiseId))).thenReturn(0);
        when(jdbc.queryForList(contains("CruisePlanReview"), eq(String.class), eq(cruiseId))).thenReturn(List.of("SUBMITTED"));
        BusinessException exLocked = assertThrows(BusinessException.class, () -> jdbcCruiseService.updateDraft(cruiseId, req));
        assertEquals(HttpStatus.CONFLICT, exLocked.getStatus());
        assertEquals("CRUISE_PLAN_LOCKED", exLocked.getCode());
    }
}
