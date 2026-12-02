package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.activity.repository.OnboardActivityRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.identity.repository.UserRepository;
import com.casms.servicepackage.repository.TourPackageRepository;
import com.casms.ship.dto.request.CruiseCreateRequest;
import com.casms.ship.dto.request.CruiseChangeImpactRequest;
import com.casms.ship.dto.request.EligibleCruiseShipsRequest;
import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.dto.response.CruiseReadinessResponse;
import com.casms.ship.dto.response.CruiseResponse;
import com.casms.ship.dto.response.CruiseSchedulePreviewResponse;
import com.casms.ship.dto.response.EligibleCruiseShipsResponse;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import com.casms.ship.util.PortTimeZoneHelper;
import com.casms.trip.entity.Trip;
import com.casms.trip.entity.TripScheduleVersion;
import com.casms.trip.enums.TripScheduleVersionStatus;
import com.casms.trip.enums.TripStatus;
import com.casms.trip.repository.TripScheduleVersionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.casms.identity.entity.User;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import com.casms.staffing.StaffingWorkflowService;

@ExtendWith(MockitoExtension.class)
class CruiseServiceTest {

    @Mock private CruiseRepository cruiseRepository;
    @Mock private ShipRepository shipRepository;
    @Mock private PortRepository portRepository;
    @Mock private DeckRepository deckRepository;
    @Mock private CabinRepository cabinRepository;
    @Mock private ItineraryRepository itineraryRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private BookingPassengerRepository bookingPassengerRepository;
    @Mock private BusinessCodeGenerator businessCodeGenerator;

    @Mock
    private TripScheduleVersionRepository tripScheduleVersionRepository;

    @Mock private ScheduleMaterializationService scheduleMaterializationService;
    @Mock private CruiseStaffRepository cruiseStaffRepository;
    @Mock private CruiseRegulationService cruiseRegulationService;
    @Mock private OnboardActivityRepository onboardActivityRepository;
    @Mock private CruiseTourPackageRepository cruiseTourPackageRepository;
    @Mock private CruiseStopRepository cruiseStopRepository;
    @Mock private ShoreExcursionRepository shoreExcursionRepository;
    @Mock private CruiseRegulationRepository cruiseRegulationRepository;
    @Mock private CruiseImpactTaskRepository cruiseImpactTaskRepository;
    @Mock private TourPackageRepository tourPackageRepository;
    @Mock private CabinAssignmentRepository cabinAssignmentRepository;
    @Mock private CruiseCheckinRepository checkinRepository;
    @Mock private UserRepository userRepository;
    @Mock private ItineraryDayRepository itineraryDayRepository;
    @Mock private CruiseImpactAssessmentService cruiseImpactAssessmentService;
    @Mock private CruisePreparationService cruisePreparationService;
    @Mock private StaffingWorkflowService staffingWorkflow;
    @Mock private CruisePricingPolicyRepository cruisePricingPolicyRepository;
    @Mock private OperationalIssueRepository operationalIssueRepository;
    @Mock private CruiseAuditService cruiseAuditService;
    @Mock private CruisePackageService cruisePackageService;
    @Mock private CruiseMainflowService mainflow;
    @Mock private ShipClassificationExpiryService shipClassificationExpiry;
    @Mock private ServiceScheduleManagementService serviceSchedules;
    @Mock private JdbcTemplate jdbc;

    @InjectMocks private CruiseService cruiseService;

    private Ship testShip;
    private Port depPort;
    private Port retPort;
    private Cruise testCruise;
    private UUID cruiseId;
    private UUID shipId;

    @BeforeEach
    void setUp() {
        cruiseId = UUID.randomUUID();
        shipId = UUID.randomUUID();

        testShip = new Ship();
        testShip.setShipId(shipId);
        testShip.setShipCode("SH-01");
        testShip.setShipName("Queen of the Ocean");
        testShip.setStatus(ShipStatus.READY);
        testShip.setTotalCapacity(1000);
        testShip.setTotalDecks(10);

        depPort = new Port();
        depPort.setPortId(UUID.randomUUID());
        depPort.setPortName("Halong Port");
        depPort.setStatus(PortStatus.ACTIVE);

        retPort = new Port();
        retPort.setPortId(UUID.randomUUID());
        retPort.setPortName("Halong Port");
        retPort.setStatus(PortStatus.ACTIVE);

        testCruise = new Cruise();
        testCruise.setCruiseId(cruiseId);
        testCruise.setCruiseCode("CR-001");
        testCruise.setCruiseName("Halong 3D2N Tour");
        testCruise.setDepartureDatetime(Instant.now().plus(10, ChronoUnit.DAYS));
        testCruise.setReturnDatetime(Instant.now().plus(13, ChronoUnit.DAYS));
        testCruise.setDeparturePort(depPort);
        testCruise.setReturnPort(retPort);
        testCruise.setStatus(CruiseStatus.DRAFT);
    }

    @Test
    void shiftingDepartureMovesDisembarkationAndInvalidatesOldRevision() {
        Instant oldDeparture = Instant.parse("2027-01-01T00:00:00Z");
        Instant arrival = oldDeparture.plus(2, ChronoUnit.DAYS);
        Itinerary itinerary = new Itinerary();
        itinerary.setItineraryId(UUID.randomUUID());
        CruiseStop stop = new CruiseStop();
        stop.setPlannedArrival(arrival);
        stop.setPlannedDeparture(arrival.plus(4, ChronoUnit.HOURS));
        stop.setAllAboardTime(arrival.plus(3, ChronoUnit.HOURS));
        stop.setDisembarkationStartsAt(arrival.plus(2, ChronoUnit.HOURS));
        stop.setDisembarkationMinutes(60);
        stop.setDisembarkationPlannedArrival(arrival);
        stop.setDisembarkationRevision(7);
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));
        when(cruiseStopRepository.findByItineraryItineraryIdOrderByStopOrderAsc(itinerary.getItineraryId()))
                .thenReturn(List.of(stop));

        cruiseService.shiftScheduleAndPrograms(testCruise, oldDeparture, oldDeparture.plus(1, ChronoUnit.DAYS));

        assertEquals(arrival.plus(26, ChronoUnit.HOURS), stop.validDisembarkationStart());
        assertEquals(arrival.plus(27, ChronoUnit.HOURS), stop.getAllAboardTime());
        assertEquals(8, stop.getDisembarkationRevision());
        verify(cruiseStopRepository).save(stop);
    }

    @Test
    void assignShip_rejectsNonOperationalLifecycle() {
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(testShip));
        for (ShipStatus status :
                List.of(
                        ShipStatus.DRAFT,
                        ShipStatus.MAINTENANCE,
                        ShipStatus.SUSPENDED,
                        ShipStatus.RETIRED)) {
            testShip.setStatus(status);
            assertThrows(
                    BusinessException.class,
                    () -> cruiseService.assignShip(cruiseId, shipId),
                    status.name());
        }
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    void createCruise_requiresPositiveExpectedPassengers() {
        CruiseCreateRequest request = new CruiseCreateRequest();
        BusinessException error =
                assertThrows(BusinessException.class, () -> cruiseService.create(request));
        assertEquals("EXPECTED_PASSENGERS_REQUIRED", error.getCode());
        request.setExpectedPassengerCount(0);
        error = assertThrows(BusinessException.class, () -> cruiseService.create(request));
        assertEquals("EXPECTED_PASSENGERS_REQUIRED", error.getCode());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    void applyChange_retainingAssignedShipChecksOverlapAgainstProjectedReturn() {
        testCruise.setShip(testShip);
        Instant newDeparture = testCruise.getDepartureDatetime().plus(1, ChronoUnit.DAYS);
        Instant newReturn = testCruise.getReturnDatetime().plus(1, ChronoUnit.DAYS);
        setClassificationExpiry(testShip, newReturn.atZone(PortTimeZoneHelper.SHIP_TIME_ZONE).toLocalDate());
        var request = new CruiseChangeImpactRequest();
        request.setNewDepartureDatetime(newDeparture);
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(testShip));
        when(deckRepository.countByShipShipId(shipId)).thenReturn(1L);
        when(cabinRepository.countByShipShipId(shipId)).thenReturn(1L);
        when(cruiseRepository.existsOverlappingCruisesExcluding(
                shipId, cruiseId, newDeparture, newReturn)).thenReturn(true);

        BusinessException error = assertThrows(BusinessException.class,
                () -> cruiseService.applyChange(cruiseId, request, null));

        assertEquals("SHIP_SCHEDULE_CONFLICT", error.getCode());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    void eligibleShipsUsesProjectedArrivalDateInVietnamAndAllowsExpiryOnThatDate() {
        UUID sourceVersionId = UUID.randomUUID();
        Instant departure = Instant.parse("2030-04-10T01:00:00Z");
        Instant arrival = Instant.parse("2030-04-12T17:00:00Z");
        var request = new EligibleCruiseShipsRequest(sourceVersionId, 3L, departure, 25);
        when(scheduleMaterializationService.previewSchedule(sourceVersionId, departure))
                .thenReturn(CruiseSchedulePreviewResponse.builder()
                        .sourceVersionRevision(3L)
                        .returnDatetime(arrival)
                        .build());
        Ship noProfile = new Ship();
        Ship noExpiry = new Ship();
        setClassificationExpiry(noExpiry, null);
        Ship expiresOnUtcDate = new Ship();
        setClassificationExpiry(expiresOnUtcDate, LocalDate.of(2030, 4, 12));
        setClassificationExpiry(testShip, LocalDate.of(2030, 4, 13));
        Ship validLater = new Ship();
        validLater.setShipId(UUID.randomUUID());
        setClassificationExpiry(validLater, LocalDate.of(2030, 4, 14));
        when(shipRepository.findEligibleForCruise(25, departure, arrival))
                .thenReturn(List.of(noProfile, noExpiry, expiresOnUtcDate, testShip, validLater));

        var result = cruiseService.eligibleShips(request);

        assertEquals(arrival, result.returnDatetime());
        assertEquals(List.of(shipId, validLater.getShipId()), result.ships().stream()
                .map(EligibleCruiseShipsResponse.Candidate::shipId)
                .toList());
    }

    @Test
    void createWithoutSourceRejectsAssignedShipWithMissingClassificationExpiry() {
        setClassificationExpiry(testShip, null);
        var request = new CruiseCreateRequest();
        request.setExpectedPassengerCount(25);
        request.setDepartureDatetime(testCruise.getDepartureDatetime());
        request.setReturnDatetime(testCruise.getReturnDatetime());
        request.setDeparturePortId(depPort.getPortId());
        request.setReturnPortId(retPort.getPortId());
        request.setShipId(shipId);
        when(portRepository.findById(depPort.getPortId())).thenReturn(Optional.of(depPort));
        when(portRepository.findById(retPort.getPortId())).thenReturn(Optional.of(retPort));
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(testShip));

        BusinessException error = assertThrows(BusinessException.class, () -> cruiseService.create(request));

        assertEquals("SHIP_OPERATIONAL_PROFILE_INCOMPLETE", error.getCode());
        assertTrue(
                error.getDetails() instanceof java.util.Map<?, ?> details
                        && details.get("missingFields") instanceof List<?> missing
                        && missing.contains("classificationExpiryDate"));
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    @DisplayName("Tạo cruise bản nháp thành công")
    void createCruise_success() {
        CruiseCreateRequest request = new CruiseCreateRequest();
        request.setExpectedPassengerCount(25);
        request.setCruiseName("Halong 3D2N Tour");
        request.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        request.setDepartureDatetime(Instant.now().plus(5, ChronoUnit.DAYS));
        request.setReturnDatetime(Instant.now().plus(8, ChronoUnit.DAYS));
        request.setDeparturePortId(depPort.getPortId());
        request.setReturnPortId(retPort.getPortId());

        when(businessCodeGenerator.next("CR")).thenReturn("CR-0001");
        when(portRepository.findById(depPort.getPortId())).thenReturn(Optional.of(depPort));
        when(portRepository.findById(retPort.getPortId())).thenReturn(Optional.of(retPort));
        when(cruiseRepository.save(any(Cruise.class)))
                .thenAnswer(
                        i -> {
                            Cruise c = i.getArgument(0);
                            c.setCruiseId(cruiseId);
                            return c;
                        });

        CruiseResponse response = cruiseService.create(request);

        assertNotNull(response);
        assertEquals("CR-0001", response.getCruiseCode());
        assertEquals(25, response.getExpectedPassengers());
        assertEquals(CruiseStatus.DRAFT, response.getStatus());
        verify(cruiseRepository).save(any(Cruise.class));
    }

    @Test
    @DisplayName("Tạo cruise thất bại khi thời gian kết thúc trước thời gian khởi hành")
    void createCruise_invalidSchedule_throwsException() {
        CruiseCreateRequest request = new CruiseCreateRequest();
        request.setExpectedPassengerCount(25);
        request.setDepartureDatetime(Instant.now().plus(10, ChronoUnit.DAYS));
        request.setReturnDatetime(
                Instant.now().plus(5, ChronoUnit.DAYS)); // Return before departure

        BusinessException ex =
                assertThrows(BusinessException.class, () -> cruiseService.create(request));
        assertEquals("INVALID_SCHEDULE", ex.getCode());
    }

    @Test
    @DisplayName("Gán tàu cho cruise thành công khi tàu ACTIVE và không trùng lịch")
    void assignShip_success() {
        setClassificationExpiry(testShip,
                testCruise.getReturnDatetime().atZone(PortTimeZoneHelper.SHIP_TIME_ZONE).toLocalDate());
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(testShip));
        when(deckRepository.countByShipShipId(shipId)).thenReturn(5L);
        when(cabinRepository.countByShipShipId(shipId)).thenReturn(50L);
        when(cruiseRepository.existsOverlappingCruisesExcluding(
                        eq(shipId), eq(cruiseId), any(), any()))
                .thenReturn(false);
        when(cruiseRepository.save(any(Cruise.class))).thenAnswer(i -> i.getArgument(0));

        CruiseResponse response = cruiseService.assignShip(cruiseId, shipId);

        assertNotNull(response);
        assertEquals(shipId, response.getShipId());
        verify(cruiseRepository).save(any(Cruise.class));
    }

    @Test
    void assignShipRejectsExpiryBeforeCruiseArrivalDate() {
        setClassificationExpiry(testShip, testCruise.getReturnDatetime()
                .atZone(PortTimeZoneHelper.SHIP_TIME_ZONE).toLocalDate().minusDays(1));
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(testShip));

        BusinessException error = assertThrows(
                BusinessException.class, () -> cruiseService.assignShip(cruiseId, shipId));

        assertEquals("SHIP_CLASSIFICATION_EXPIRES_BEFORE_CRUISE_END", error.getCode());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    void startRechecksClassificationUnderShipLock() {
        testCruise.setStatus(CruiseStatus.PUBLISHED);
        testCruise.setShip(testShip);
        setClassificationExpiry(testShip, testCruise.getReturnDatetime()
                .atZone(PortTimeZoneHelper.SHIP_TIME_ZONE).toLocalDate().minusDays(1));
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(testShip));

        BusinessException error = assertThrows(BusinessException.class, () -> cruiseService.start(cruiseId));

        assertEquals("SHIP_CLASSIFICATION_EXPIRES_BEFORE_CRUISE_END", error.getCode());
        assertEquals(CruiseStatus.PUBLISHED, testCruise.getStatus());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    void startSetsShipInServiceAfterDepartureGatePasses() {
        setClassificationExpiry(testShip, LocalDate.now(PortTimeZoneHelper.SHIP_TIME_ZONE).plusYears(1));
        testCruise.setStatus(CruiseStatus.PUBLISHED);
        testCruise.setShip(testShip);
        testCruise.setDepartureDatetime(Instant.now().minusSeconds(60));
        givenLockedCruiseAndShip();
        when(cruiseRepository.save(testCruise)).thenReturn(testCruise);
        var readiness = new CruiseReadinessResponse();
        readiness.setReady(true);
        CruiseService service = spy(cruiseService);
        doReturn(readiness).when(service).validateDepartureReadiness(cruiseId);

        assertEquals(CruiseStatus.IN_PROGRESS, service.start(cruiseId).getStatus());
        assertEquals(ShipStatus.IN_SERVICE, testShip.getStatus());
    }

    @Test
    void completeLastCruiseSetsShipReadyWhenExpiryIsToday() {
        givenCompletableCruise();
        setClassificationExpiry(testShip, LocalDate.now(PortTimeZoneHelper.SHIP_TIME_ZONE));

        assertEquals(CruiseStatus.COMPLETED, cruiseService.complete(cruiseId).getStatus());
        assertEquals(ShipStatus.READY, testShip.getStatus());
        verifyNoInteractions(shipClassificationExpiry);
    }

    @Test
    void completeKeepsShipInServiceIfAnotherCruiseIsUnderway() {
        givenCompletableCruise();
        when(cruiseRepository.existsByShip_ShipIdAndStatusAndCruiseIdNot(
                shipId, CruiseStatus.IN_PROGRESS, cruiseId)).thenReturn(true);

        assertEquals(CruiseStatus.COMPLETED, cruiseService.complete(cruiseId).getStatus());
        assertEquals(ShipStatus.IN_SERVICE, testShip.getStatus());
        verifyNoInteractions(shipClassificationExpiry);
    }

    @Test
    void completeLastCruiseDelegatesExpiredShipToNotificationAndMaintenanceFlow() {
        givenCompletableCruise();
        setClassificationExpiry(testShip, LocalDate.now(PortTimeZoneHelper.SHIP_TIME_ZONE).minusDays(1));

        cruiseService.complete(cruiseId);

        verify(shipClassificationExpiry).applyExpiry(testShip, false);
    }

    @Test
    void completeDoesNotReactivateSuspendedShip() {
        givenCompletableCruise();
        testShip.setStatus(ShipStatus.SUSPENDED);

        assertEquals(CruiseStatus.COMPLETED, cruiseService.complete(cruiseId).getStatus());
        assertEquals(ShipStatus.SUSPENDED, testShip.getStatus());
        verifyNoInteractions(shipClassificationExpiry);
    }

    @Test
    void cancelLocksCruiseAndRejectsInProgressWithoutChangingShip() {
        testCruise.setStatus(CruiseStatus.IN_PROGRESS);
        testCruise.setShip(testShip);
        testShip.setStatus(ShipStatus.IN_SERVICE);
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));

        BusinessException error = assertThrows(
                BusinessException.class, () -> cruiseService.cancel(cruiseId, "Weather"));

        assertEquals("CANNOT_CANCEL_IN_PROGRESS", error.getCode());
        assertEquals(ShipStatus.IN_SERVICE, testShip.getStatus());
        verifyNoInteractions(shipRepository);
    }

    private void givenCompletableCruise() {
        testCruise.setStatus(CruiseStatus.IN_PROGRESS);
        testCruise.setShip(testShip);
        testCruise.setReturnDatetime(Instant.now().minusSeconds(60));
        testShip.setStatus(ShipStatus.IN_SERVICE);
        givenLockedCruiseAndShip();
        when(cruiseRepository.save(testCruise)).thenReturn(testCruise);
    }

    private void givenLockedCruiseAndShip() {
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(testShip));
    }

    private static void setClassificationExpiry(Ship ship, LocalDate expiry) {
        ship.setOperationalProfile(new ShipOperationalProfile(
                null, "9074729", null, null, null, LocalDate.of(2020,1,1), "VN", "TEST-01",
                "Registry", LocalDate.of(2020,2,1), expiry, null, null, null));
    }

    @Test
    @DisplayName("Gán tàu thất bại khi tàu không ở trạng thái ACTIVE")
    void assignShip_shipNotActive_throwsException() {
        testShip.setStatus(ShipStatus.MAINTENANCE);
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(testShip));

        BusinessException ex =
                assertThrows(
                        BusinessException.class, () -> cruiseService.assignShip(cruiseId, shipId));
        assertEquals("SHIP_IN_MAINTENANCE", ex.getCode());
    }

    @Test
    @DisplayName("Kiểm tra sẵn sàng vận hành: Không sẵn sàng khi chưa có hải trình đã phê duyệt")
    void validateOperationalReadiness_missingApprovedItinerary_notReady() {
        testCruise.setShip(testShip);
        when(cruiseRepository.findById(cruiseId)).thenReturn(Optional.of(testCruise));
        when(deckRepository.countByShipShipId(shipId)).thenReturn(5L);
        when(cabinRepository.countByShipShipId(shipId)).thenReturn(50L);
        when(itineraryRepository.findByCruiseCruiseId(cruiseId))
                .thenReturn(Optional.empty()); // No itinerary

        CruiseReadinessResponse response = cruiseService.validateOperationalReadiness(cruiseId);

        assertFalse(response.isReady());
        assertFalse(response.getIssues().isEmpty());
    }

    @Test
    @DisplayName("Luồng phát hành trực tiếp /publish đã ngừng sử dụng và trả về LEGACY_PUBLISH_DISABLED")
    void publishCruise_whenReady_success() {
        testCruise.setShip(testShip);
        when(cruiseRepository.findById(cruiseId)).thenReturn(Optional.of(testCruise));

        BusinessException error = assertThrows(BusinessException.class, () -> cruiseService.publish(cruiseId));

        assertEquals(HttpStatus.GONE, error.getStatus());
        assertEquals("LEGACY_PUBLISH_DISABLED", error.getCode());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    void createFromSeaDaySourcePreservesExplicitDeparturePortAndSourcePortOverridesClientInput() {
        UUID versionId = UUID.randomUUID();
        Trip trip = new Trip();
        trip.setTripId(UUID.randomUUID());
        trip.setTripCode("TR-SEA");
        trip.setStatus(TripStatus.READY);
        trip.setDurationDays(2);
        trip.setPlannedScope("DOMESTIC");

        TripScheduleVersion version = new TripScheduleVersion();
        version.setVersionId(versionId);
        version.setTrip(trip);
        version.setVersionNumber(1);
        version.setRevision(2L);
        version.setStatus(TripScheduleVersionStatus.PUBLISHED);

        depPort.setCountryCode("VN");
        retPort.setCountryCode("VN");
        when(tripScheduleVersionRepository.findById(versionId)).thenReturn(Optional.of(version));
        when(portRepository.findById(depPort.getPortId())).thenReturn(Optional.of(depPort));
        when(portRepository.findById(retPort.getPortId())).thenReturn(Optional.of(retPort));
        when(businessCodeGenerator.next("CR")).thenReturn("CR-SEA-01", "CR-PORT-02");
        when(cruiseRepository.save(any(Cruise.class))).thenAnswer(inv -> {
            Cruise c = inv.getArgument(0);
            if (c.getCruiseId() == null) c.setCruiseId(UUID.randomUUID());
            return c;
        });

        // Case 1: SEA_DAY source has null departurePortId -> client's chosen depPort is preserved
        Instant dep = Instant.now().plus(10, ChronoUnit.DAYS);
        Instant ret = dep.plus(24, ChronoUnit.HOURS);
        when(scheduleMaterializationService.previewSchedule(versionId, dep))
                .thenReturn(CruiseSchedulePreviewResponse.builder()
                        .departureDatetime(dep).returnDatetime(ret)
                        .departurePortId(null).returnPortId(retPort.getPortId())
                        .portCallWindowStatus("PASS").build());
        CruiseCreateRequest seaReq = new CruiseCreateRequest();
        seaReq.setCruiseName("Sea Day Departure");
        seaReq.setSourceVersionId(versionId);
        seaReq.setExpectedSourceVersionRevision(2L);
        seaReq.setDepartureDatetime(dep);
        seaReq.setDeparturePortId(depPort.getPortId());
        seaReq.setExpectedPassengerCount(20);

        CruiseResponse seaSaved = cruiseService.create(seaReq);
        assertEquals(depPort.getPortId(), seaSaved.getDeparturePortId());

        // Case 2: Source defines departurePortId -> overrides client input
        Port sourcePort = new Port();
        sourcePort.setPortId(UUID.randomUUID());
        sourcePort.setPortName("Source Port");
        sourcePort.setStatus(PortStatus.ACTIVE);
        sourcePort.setCountryCode("VN");
        when(portRepository.findById(sourcePort.getPortId())).thenReturn(Optional.of(sourcePort));
        when(scheduleMaterializationService.previewSchedule(versionId, dep))
                .thenReturn(CruiseSchedulePreviewResponse.builder()
                        .departureDatetime(dep).returnDatetime(ret)
                        .departurePortId(sourcePort.getPortId()).returnPortId(retPort.getPortId())
                        .portCallWindowStatus("PASS").build());
        CruiseCreateRequest portReq = new CruiseCreateRequest();
        portReq.setCruiseName("Source Port Override");
        portReq.setSourceVersionId(versionId);
        portReq.setExpectedSourceVersionRevision(2L);
        portReq.setDepartureDatetime(dep);
        portReq.setDeparturePortId(depPort.getPortId());
        portReq.setExpectedPassengerCount(20);

        CruiseResponse portSaved = cruiseService.create(portReq);
        assertEquals(sourcePort.getPortId(), portSaved.getDeparturePortId());
    }

    @Test
    void updateDraftRejectsShipReassignmentBypass() {
        testCruise.setShip(testShip);
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(bookingRepository.countByCruiseCruiseId(cruiseId)).thenReturn(0L);

        var req = new com.casms.ship.dto.request.CruiseUpdateDraftRequest();
        req.setShipId(UUID.randomUUID());

        BusinessException ex = assertThrows(BusinessException.class, () -> cruiseService.updateDraft(cruiseId, req));
        assertEquals("SHIP_ASSIGNMENT_ENDPOINT_REQUIRED", ex.getCode());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    void shipAssignmentMutationsEnforceDownstreamImpactGuardAndActorAuthorization() {
        CruiseShipAssignmentPolicy policy = mock(CruiseShipAssignmentPolicy.class);
        ReflectionTestUtils.setField(cruiseService, "shipAssignmentPolicy", policy);
        setClassificationExpiry(testShip, LocalDate.now(PortTimeZoneHelper.SHIP_TIME_ZONE).plusYears(1));
        testCruise.setShip(testShip);
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        doThrow(new BusinessException(HttpStatus.CONFLICT, "SHIP_CHANGE_IMPACT_BLOCKED", "Blocked"))
                .when(policy).requireSafeDownstream(cruiseId, null, "UNASSIGN");

        BusinessException unassignError = assertThrows(
                BusinessException.class, () -> cruiseService.unassignShip(cruiseId, UUID.randomUUID()));
        assertEquals("SHIP_CHANGE_IMPACT_BLOCKED", unassignError.getCode());
        verify(cruiseRepository, never()).save(any());

        UUID unauthorizedActor = UUID.randomUUID();
        doThrow(new BusinessException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Forbidden"))
                .when(policy).requireActor(unauthorizedActor, "CHANGE");
        var changeRequest = new CruiseChangeImpactRequest();
        changeRequest.setNewShipId(UUID.randomUUID());
        BusinessException applyError = assertThrows(
                BusinessException.class,
                () -> cruiseService.applyChange(cruiseId, changeRequest, unauthorizedActor));
        assertEquals("ACCESS_DENIED", applyError.getCode());
    }

    @Test
    void updateDraftPreservesValidCustomWindowsAndRevalidatesPortWindowsOnShift() {
        PortWindowEvaluator evaluator = mock(PortWindowEvaluator.class);
        ReflectionTestUtils.setField(cruiseService, "portWindowEvaluator", evaluator);
        Instant oldDep = Instant.now().plus(20, ChronoUnit.DAYS);
        Instant oldRet = oldDep.plus(3, ChronoUnit.DAYS);
        testCruise.setDepartureDatetime(oldDep);
        testCruise.setReturnDatetime(oldRet);
        Instant bookingOpen = oldDep.minus(10, ChronoUnit.DAYS);
        Instant bookingClose = oldDep.minus(5, ChronoUnit.DAYS);
        Instant guidanceOpen = oldDep.minus(4, ChronoUnit.DAYS);
        Instant guidanceClose = oldDep.minus(1, ChronoUnit.DAYS);
        testCruise.setBookingOpensAt(bookingOpen);
        testCruise.setBookingClosesAt(bookingClose);
        testCruise.setGuidanceOpensAt(guidanceOpen);
        testCruise.setGuidanceClosesAt(guidanceClose);

        var request = new com.casms.ship.dto.request.CruiseUpdateDraftRequest();
        request.setDepartureDatetime(oldDep.plus(2, ChronoUnit.DAYS));
        request.setReturnDatetime(oldRet.plus(2, ChronoUnit.DAYS));
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(bookingRepository.countByCruiseCruiseId(cruiseId)).thenReturn(0L);
        when(cruiseRepository.save(any(Cruise.class))).thenAnswer(i -> i.getArgument(0));

        cruiseService.updateDraft(cruiseId, request);

        assertEquals(bookingOpen, testCruise.getBookingOpensAt());
        assertEquals(bookingClose, testCruise.getBookingClosesAt());
        assertEquals(guidanceOpen, testCruise.getGuidanceOpensAt());
        assertEquals(guidanceClose, testCruise.getGuidanceClosesAt());
        verify(evaluator).requireCruise(cruiseId);
        verify(cruisePreparationService).invalidateSignoffs(eq(cruiseId), anyString());
        verify(cruiseAuditService).recordEvent(
                eq(testCruise), eq("DRAFT_SCHEDULE_SHIFT"), anyString(), isNull(),
                eq("CRM"), eq("CRUISE_UPDATE_DRAFT"), eq("WHOLE_CRUISE"),
                anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void updateDraftRejectsShiftWhenConfiguredWindowsBecomeInvalidForNewDeparture() {
        Instant oldDep = Instant.now().plus(20, ChronoUnit.DAYS);
        Instant oldRet = oldDep.plus(3, ChronoUnit.DAYS);
        testCruise.setDepartureDatetime(oldDep);
        testCruise.setReturnDatetime(oldRet);
        testCruise.setBookingOpensAt(oldDep.minus(10, ChronoUnit.DAYS));
        testCruise.setBookingClosesAt(oldDep.minus(1, ChronoUnit.DAYS));
        testCruise.setGuidanceOpensAt(oldDep.minus(20, ChronoUnit.HOURS));
        testCruise.setGuidanceClosesAt(oldDep.minus(2, ChronoUnit.HOURS));

        var request = new com.casms.ship.dto.request.CruiseUpdateDraftRequest();
        request.setDepartureDatetime(oldDep.minus(3, ChronoUnit.DAYS));
        request.setReturnDatetime(oldRet.minus(3, ChronoUnit.DAYS));
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(testCruise));
        when(bookingRepository.countByCruiseCruiseId(cruiseId)).thenReturn(0L);

        BusinessException error = assertThrows(
                BusinessException.class, () -> cruiseService.updateDraft(cruiseId, request));

        assertEquals("WINDOWS_INVALID_FOR_NEW_DEPARTURE", error.getCode());
        verify(cruiseRepository, never()).save(any());
    }
}
