package com.casms.ship.service;

import com.casms.activity.repository.OnboardActivityRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.controller.CruiseController;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.*;
import com.casms.staffing.StaffingWorkflowService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CruiseEconomicsForecastAuditTest {

    private CruiseRepository cruiseRepository;
    private JdbcTemplate jdbc;
    private CruisePreparationService service;

    @BeforeEach
    void setUp() {
        cruiseRepository = mock(CruiseRepository.class);
        jdbc = mock(JdbcTemplate.class);
        service = new CruisePreparationService(
                cruiseRepository,
                mock(CruisePreparationSectionRepository.class),
                mock(CruiseStaffRepository.class),
                mock(StaffingWorkflowService.class),
                mock(DeckRepository.class),
                mock(CabinRepository.class),
                mock(ShoreExcursionRepository.class),
                mock(OnboardActivityRepository.class),
                mock(UserRepository.class),
                jdbc,
                new ObjectMapper(),
                mock(ItineraryProgramPolicy.class));
    }

    @Test
    @DisplayName("Group A: Mixed single & double cabins compute exact real capacity (not MAX(capacity)*rooms) and enforce minimum_occupancy")
    void groupA_mixedSingleDoubleCapacityAndMinOccupancy() {
        // 10 AVAILABLE cabins of INTERIOR: 4 single (cap=1, minOcc=1) + 6 double (cap=2, minOcc=1)
        // True max capacity for 10 rooms = 10 + min(10, 6) = 16 (NOT 10 * 2 = 20!)
        var limits = Map.of(
                "INTERIOR", new CruisePreparationService.CabinTypeForecastLimit("INTERIOR", 12, 10, 6, 10),
                "SUITE", new CruisePreparationService.CabinTypeForecastLimit("SUITE", 5, 4, 4, 1) // 3 suites require min_occ=2!
        );

        // 17 passengers in 10 INTERIOR rooms -> EXCEEDS real capacity 16 (would have passed under old MAX(cap)*rooms=20 bug!)
        var eval17 = service.evaluateRoomMix(Map.of("INTERIOR", 10), limits, 17);
        assertFalse(eval17.valid());
        assertEquals(16, eval17.totalMaxCapacity());
        assertTrue(eval17.blockers().contains("FORECAST_CAPACITY_INSUFFICIENT"));

        // 16 passengers in 10 INTERIOR rooms -> VALID, derivedAvgOccupancy = 1.60, suggestedPackageCount = 10
        var eval16 = service.evaluateRoomMix(Map.of("INTERIOR", 10), limits, 16);
        assertTrue(eval16.valid());
        assertEquals(new BigDecimal("1.60"), eval16.derivedAvgOccupancy());
        assertEquals(10, eval16.suggestedPackageCount());

        // 11 INTERIOR rooms -> exceeds available=10 (2 are MAINTENANCE/OUT_OF_SERVICE out of 12 physical)
        var evalOverAvail = service.evaluateRoomMix(Map.of("INTERIOR", 11), limits, 16);
        assertFalse(evalOverAvail.valid());
        assertTrue(evalOverAvail.blockers().contains("FORECAST_ROOMS_EXCEED_AVAILABLE:INTERIOR"));

        // 4 SUITE rooms: minOcc1Rooms=1 -> 3 suites require min_occ=2 -> totalMinOccupancy = 4 + (4 - 1) = 7
        var evalBelowMin = service.evaluateRoomMix(Map.of("SUITE", 4), limits, 6);
        assertFalse(evalBelowMin.valid());
        assertEquals(7, evalBelowMin.totalMinOccupancy());
        assertTrue(evalBelowMin.blockers().contains("FORECAST_BELOW_MINIMUM_OCCUPANCY"));

        // Negative room count & unknown cabin type & duplicate normalized keys
        Map<String, Integer> badMap = new LinkedHashMap<>();
        badMap.put("balcony", 5);
        badMap.put("BALCONY", 3);
        badMap.put("PENTHOUSE", 1);
        badMap.put("INTERIOR", -2);
        var evalBad = service.evaluateRoomMix(badMap, limits, 10);
        assertFalse(evalBad.valid());
        assertTrue(evalBad.blockers().contains("FORECAST_CABIN_TYPE_DUPLICATE:BALCONY"));
        assertTrue(evalBad.blockers().contains("FORECAST_CABIN_TYPE_INVALID:PENTHOUSE"));
        assertTrue(evalBad.blockers().contains("FORECAST_ROOM_COUNT_INVALID:INTERIOR"));
    }

    @Test
    @DisplayName("Group B: 600 guests with 350 rooms -> derived occupancy 1.71 & default 350 packages; shrinking to 300 flags rooms > passengers")
    void groupB_600Guests350RoomsAndScaleDownTo300() {
        var limits = Map.of(
                "INTERIOR", new CruisePreparationService.CabinTypeForecastLimit("INTERIOR", 200, 200, 200, 200),
                "BALCONY", new CruisePreparationService.CabinTypeForecastLimit("BALCONY", 200, 200, 200, 200)
        );
        Map<String, Integer> mix350 = Map.of("INTERIOR", 200, "BALCONY", 150);

        // 600 guests, 350 rooms -> valid, maxCap=700, derivedAvgOccupancy = 600/350 = 1.71, suggestedPackageCount = 350
        var eval600 = service.evaluateRoomMix(mix350, limits, 600);
        assertTrue(eval600.valid());
        assertEquals(350, eval600.totalPlannedRooms());
        assertEquals(700, eval600.totalMaxCapacity());
        assertEquals(new BigDecimal("1.71"), eval600.derivedAvgOccupancy());
        assertEquals(350, eval600.suggestedPackageCount());

        // Scale down to 300 guests while 350 rooms still saved -> flags FORECAST_ROOMS_EXCEED_PASSENGERS
        var eval300 = service.evaluateRoomMix(mix350, limits, 300);
        assertFalse(eval300.valid());
        assertTrue(eval300.blockers().contains("FORECAST_ROOMS_EXCEED_PASSENGERS"));
        assertNull(eval300.suggestedPackageCount());

        // Empty room mix -> FORECAST_ROOM_MIX_REQUIRED (never COMPLETE)
        var evalEmpty = service.evaluateRoomMix(Map.of(), limits, 300);
        assertFalse(evalEmpty.valid());
        assertEquals(List.of("FORECAST_ROOM_MIX_REQUIRED"), evalEmpty.blockers());
    }

    @Test
    @DisplayName("Group C & E: saveForecastAssumption rejects invalid room/package/amount/revision/RBAC before writing DB")
    void groupCE_saveForecastAssumptionRejectsInvalidInputs() {
        UUID cruiseId = UUID.randomUUID();
        UUID coordId = UUID.randomUUID();
        User coord = new User();
        coord.setUserId(coordId);

        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setStatus(CruiseStatus.DRAFT);
        cruise.setRevision(3L);
        cruise.setExpectedPassengerCount(300);
        cruise.setPreparationCoordinator(coord);

        CasmsPrincipal crmActor = mock(CasmsPrincipal.class);
        when(crmActor.getUserId()).thenReturn(coordId);
        when(crmActor.hasRole(Role.CRUISE_MANAGER)).thenReturn(true);
        when(crmActor.hasAuthority("CRUISE_PREPARATION_SUBMIT")).thenReturn(true);

        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        // planReview -> DRAFT, readForecastAssumption -> revision 0
        when(jdbc.query(contains("CruisePlanReview"), any(org.springframework.jdbc.core.RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of());
        when(jdbc.query(contains("CruiseEconomicsAssumption"), any(org.springframework.jdbc.core.RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of());
        when(jdbc.query(contains("TourPackage"), any(org.springframework.jdbc.core.RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of());

        // 1. Stale revision -> 409 STALE_REVISION
        var staleInput = new CruisePreparationService.ForecastAssumption(
                5L, 100, null, BigDecimal.ZERO, "Note");
        BusinessException exStale = assertThrows(BusinessException.class,
                () -> service.saveForecastAssumption(cruiseId, staleInput, crmActor));
        assertEquals(HttpStatus.CONFLICT, exStale.getStatus());
        assertEquals("STALE_REVISION", exStale.getCode());

        // 2. Package count > expectedPassengerCount (350 > 300) -> 422 FORECAST_PACKAGE_COUNT_INVALID
        var pkgOver = new CruisePreparationService.ForecastAssumption(
                0L, 100, null, BigDecimal.ZERO, "Note", null, 350, BigDecimal.valueOf(500000), null);
        BusinessException exPkgOver = assertThrows(BusinessException.class,
                () -> service.saveForecastAssumption(cruiseId, pkgOver, crmActor));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exPkgOver.getStatus());
        assertEquals("FORECAST_PACKAGE_COUNT_INVALID", exPkgOver.getCode());

        // 3. Package count > 0 with no bundle price & no manual price -> 422 FORECAST_PACKAGE_PRICE_REQUIRED
        var pkgNoPrice = new CruisePreparationService.ForecastAssumption(
                0L, 100, null, BigDecimal.ZERO, "Note", null, 50, null, null);
        BusinessException exNoPrice = assertThrows(BusinessException.class,
                () -> service.saveForecastAssumption(cruiseId, pkgNoPrice, crmActor));
        assertEquals("FORECAST_PACKAGE_PRICE_REQUIRED", exNoPrice.getCode());

        // 4. Multiple bundles without explicit price -> 422 FORECAST_MULTI_PACKAGE_PRICE_REQUIRED (never average!)
        when(jdbc.query(contains("TourPackage"), any(org.springframework.jdbc.core.RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of(
                        new CruisePreparationService.PackagePriceOption(UUID.randomUUID(), "PK-1", "Pack 1", BigDecimal.valueOf(500000), "ACTIVE"),
                        new CruisePreparationService.PackagePriceOption(UUID.randomUUID(), "PK-2", "Pack 2", BigDecimal.valueOf(900000), "ACTIVE")));
        BusinessException exMulti = assertThrows(BusinessException.class,
                () -> service.saveForecastAssumption(cruiseId, pkgNoPrice, crmActor));
        assertEquals("FORECAST_MULTI_PACKAGE_PRICE_REQUIRED", exMulti.getCode());

        // 5. minimumOperationalPassengers <= 0 -> 422 FORECAST_MINIMUM_PASSENGERS_INVALID
        var badMin = new CruisePreparationService.ForecastAssumption(
                0L, 0, null, BigDecimal.ZERO, "Note");
        BusinessException exMin = assertThrows(BusinessException.class,
                () -> service.saveForecastAssumption(cruiseId, badMin, crmActor));
        assertEquals("FORECAST_MINIMUM_PASSENGERS_INVALID", exMin.getCode());

        // 6. Unauthorized CRM (different coordinator) -> 403 PREPARATION_BUDGET_EDIT_FORBIDDEN
        CasmsPrincipal otherCrm = mock(CasmsPrincipal.class);
        when(otherCrm.getUserId()).thenReturn(UUID.randomUUID());
        when(otherCrm.hasRole(Role.CRUISE_MANAGER)).thenReturn(true);
        when(otherCrm.hasAuthority("CRUISE_PREPARATION_SUBMIT")).thenReturn(true);
        BusinessException exForbid = assertThrows(BusinessException.class,
                () -> service.saveForecastAssumption(cruiseId, new CruisePreparationService.ForecastAssumption(0L, 100, null, BigDecimal.ZERO, "Note"), otherCrm));
        assertEquals(HttpStatus.FORBIDDEN, exForbid.getStatus());
        assertEquals("PREPARATION_BUDGET_EDIT_FORBIDDEN", exForbid.getCode());

        // Confirm NO invalid row was ever written to DB!
        verify(jdbc, never()).update(contains("INSERT INTO \"CruiseEconomicsAssumption\""), any(Object[].class));
    }

    @Test
    @DisplayName("Group E: GET /cruise/{cruiseId}/inventory-summary allows CRM without CABIN_READ")
    void groupE_inventorySummaryDoesNotRequireCabinRead() throws Exception {
        Method m = CruiseController.class.getMethod("getInventorySummary", UUID.class, Authentication.class);
        PreAuthorize pa = m.getAnnotation(PreAuthorize.class);
        assertNotNull(pa);
        assertFalse(pa.value().contains("CABIN_READ"), "inventory-summary must NOT require CABIN_READ");
        assertTrue(pa.value().contains("CRUISE_PREPARATION_SUBMIT"), "inventory-summary must allow CRM preparation authority");
    }
}
