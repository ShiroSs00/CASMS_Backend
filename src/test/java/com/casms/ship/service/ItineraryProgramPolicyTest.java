package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.HashMap;

class ItineraryProgramPolicyTest {
    private final ItineraryProgramPolicy policy = new ItineraryProgramPolicy(mock(JdbcTemplate.class));
    private final Instant arrival = Instant.parse("2030-02-01T08:00:00Z");
    private final Instant departure = Instant.parse("2030-02-01T18:00:00Z");

    @Test void allowsInclusiveCruiseBoundsAndRejectsMissingInvertedOrOutsideTimes() {
        assertDoesNotThrow(() -> ItineraryProgramPolicy.requireWindow(arrival, departure, arrival, departure, "WINDOW"));
        assertCode("WINDOW", () -> ItineraryProgramPolicy.requireWindow(null, departure, arrival, departure, "WINDOW"));
        assertCode("WINDOW", () -> ItineraryProgramPolicy.requireWindow(departure, arrival, arrival, departure, "WINDOW"));
        assertCode("WINDOW", () -> ItineraryProgramPolicy.requireWindow(arrival.minusSeconds(1), departure, arrival, departure, "WINDOW"));
        assertCode("WINDOW", () -> ItineraryProgramPolicy.requireWindow(arrival, departure.plusSeconds(1), arrival, departure, "WINDOW"));
    }

    @Test void shoreWindowAccountsForTenderAndRequiresReturnBeforeAllAboard() {
        var stop = Map.<String,Object>of("planned_arrival", arrival, "planned_departure", departure,
                "all_aboard_time", departure.minusSeconds(3600), "tender_transfer_minutes", 30);
        var cruise = Map.<String,Object>of("departure_datetime", arrival.minusSeconds(3600),
                "return_datetime", departure.plusSeconds(3600));
        assertDoesNotThrow(() -> policy.validateExcursionTimes(stop, arrival.plusSeconds(1800), departure.minusSeconds(3601), cruise));
        assertCode("EXCURSION_OUTSIDE_PORT_CALL", () -> policy.validateExcursionTimes(stop, arrival.plusSeconds(1799), departure.minusSeconds(3601), cruise));
        assertCode("EXCURSION_OUTSIDE_PORT_CALL", () -> policy.validateExcursionTimes(stop, arrival.plusSeconds(1800), departure.minusSeconds(3600), cruise));
        var shortCruise = Map.<String,Object>of("departure_datetime", arrival.plusSeconds(7200), "return_datetime", departure.plusSeconds(1));
        assertCode("EXCURSION_OUTSIDE_CRUISE", () -> policy.validateExcursionTimes(stop, arrival.plusSeconds(1800), departure.minusSeconds(3601), shortCruise));
    }

    @Test void requiresExplicitCapacityPriceCurrencyAndLocation() {
        assertDoesNotThrow(() -> ItineraryProgramPolicy.requireDetails(20, BigDecimal.ZERO, "USD", "Open deck"));
        assertCode("PROGRAM_DETAILS_REQUIRED", () -> ItineraryProgramPolicy.requireDetails(null, BigDecimal.ZERO, "USD", "Deck"));
        assertCode("PROGRAM_DETAILS_REQUIRED", () -> ItineraryProgramPolicy.requireDetails(0, BigDecimal.ZERO, "USD", "Deck"));
        assertCode("PROGRAM_DETAILS_REQUIRED", () -> ItineraryProgramPolicy.requireDetails(20, null, "USD", "Deck"));
        assertCode("PROGRAM_DETAILS_REQUIRED", () -> ItineraryProgramPolicy.requireDetails(20, BigDecimal.ONE.negate(), "USD", "Deck"));
        assertDoesNotThrow(() -> ItineraryProgramPolicy.requireDetails(20, BigDecimal.ZERO, "VND", "Deck"));
        assertCode("PROGRAM_DETAILS_REQUIRED", () -> ItineraryProgramPolicy.requireDetails(20, BigDecimal.ZERO, "USD", "  "));
    }

    @Test void rejectsTourDestinationNotPlannedForThePortCall() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(), any()))
                .thenReturn(false);
        ItineraryProgramPolicy destinationPolicy = new ItineraryProgramPolicy(jdbc);

        BusinessException error = assertThrows(BusinessException.class,
                () -> destinationPolicy.requireDestination(UUID.randomUUID(), UUID.randomUUID()));

        assertEquals("EXCURSION_DESTINATION_NOT_PLANNED", error.getCode());
    }

    private Map<String,Object> finalStop(int availableMinutes) {
        return Map.of("planned_arrival", arrival, "planned_departure", departure,
                "disembarkation_planned_arrival", arrival,
                "disembarkation_starts_at", arrival.plusSeconds(availableMinutes * 60L),
                "disembarkation_minutes", 30);
    }

    @Test void finalPortRequiresExplicitPlanInsteadOfUsingScheduledEnd() {
        assertCode("DISEMBARKATION_PLAN_REQUIRED", () -> policy.requireFinalPortTourWindow(
                Map.of("planned_arrival", arrival, "planned_departure", departure),
                Map.of("return_datetime", departure)));
    }

    @Test void finalPortMinimumWindowRejects119AndAllows120And121() {
        var cruise = Map.<String,Object>of("return_datetime", departure);
        assertCode("SHORE_EXCURSION_FINAL_PORT_WINDOW_TOO_SHORT",
                () -> policy.requireFinalPortTourWindow(finalStop(119), cruise));
        assertEquals(arrival.plusSeconds(120 * 60L), policy.requireFinalPortTourWindow(finalStop(120), cruise));
        assertEquals(arrival.plusSeconds(121 * 60L), policy.requireFinalPortTourWindow(finalStop(121), cruise));
    }

    @Test void finalPortAtDifferentScheduledEndStillRequiresPlanByRouteIdentity() {
        var jdbc = mock(JdbcTemplate.class);
        UUID stopId = UUID.randomUUID(), cruiseId = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(stopId), eq(cruiseId))).thenReturn(true);
        var scopedPolicy = new ItineraryProgramPolicy(jdbc);
        assertCode("DISEMBARKATION_PLAN_REQUIRED", () -> scopedPolicy.requireFinalPortTourWindow(
                Map.of("cruise_stop_id", stopId, "planned_arrival", arrival, "planned_departure", departure),
                Map.of("cruise_id", cruiseId, "return_datetime", departure.plusSeconds(3600))));
    }

    @Test void changedArrivalInvalidatesCapturedPlanAndNonFinalStopDoesNotNeedPlan() {
        var stale = new HashMap<>(finalStop(120));
        stale.put("planned_arrival", arrival.plusSeconds(60));
        assertCode("DISEMBARKATION_PLAN_REQUIRED", () -> policy.requireFinalPortTourWindow(stale,
                Map.of("return_datetime", departure)));
        assertNull(policy.requireFinalPortTourWindow(
                Map.of("planned_arrival", arrival, "planned_departure", departure),
                Map.of("return_datetime", departure.plusSeconds(3600))));
    }

    @Test void finalPortWindowSupportsOvernightAndRetainsRemainingTourValidation() {
        Instant lateArrival = Instant.parse("2030-02-01T23:00:00Z");
        Instant starts = Instant.parse("2030-02-02T01:00:00Z");
        Instant ending = Instant.parse("2030-02-02T02:00:00Z");
        var stop = Map.<String,Object>of("planned_arrival", lateArrival, "planned_departure", ending,
                "disembarkation_planned_arrival", lateArrival, "disembarkation_starts_at", starts,
                "disembarkation_minutes", 30);
        var cruise = Map.<String,Object>of("departure_datetime", lateArrival.minusSeconds(3600), "return_datetime", ending);
        assertEquals(starts, policy.requireFinalPortTourWindow(stop, cruise));
        assertCode("EXCURSION_DISEMBARKATION_OVERLAP", () -> policy.validateExcursionTimes(
                stop, lateArrival.plusSeconds(60), starts.plusSeconds(1), cruise));
    }

    @Test void activitySpaceAllowsAttendancePosAndBlocksServicePosOrUnclassifiedPos() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ItineraryProgramPolicy areaPolicy = new ItineraryProgramPolicy(jdbc);
        UUID areaId = UUID.randomUUID(), cruiseId = UUID.randomUUID(), deckId = UUID.randomUUID(),
                shipId = UUID.randomUUID(), modelId = UUID.randomUUID();

        Map<String, Object> attendancePosArea = new HashMap<>();
        attendancePosArea.put("area_usage", "ACTIVITY_SPACE");
        attendancePosArea.put("model_status", "READY");
        attendancePosArea.put("object_type", "FACILITY");
        attendancePosArea.put("cabin_id", null);
        attendancePosArea.put("ship_model_id", modelId);
        attendancePosArea.put("deck_id", deckId);
        attendancePosArea.put("ship_id", shipId);
        attendancePosArea.put("service_assigned", false);
        attendancePosArea.put("service_pos_assigned", false);
        attendancePosArea.put("pos_assigned", true);
        attendancePosArea.put("service_staff_assigned", false);
        attendancePosArea.put("staff_assigned", true);
        when(jdbc.queryForList(contains("service_pos_assigned"), eq(areaId), eq(cruiseId)))
                .thenReturn(java.util.List.of(attendancePosArea));
        assertEquals(deckId, areaPolicy.prepareActivityArea(areaId, cruiseId));

        Map<String, Object> servicePosArea = new HashMap<>(attendancePosArea);
        servicePosArea.put("service_pos_assigned", true);
        when(jdbc.queryForList(contains("service_pos_assigned"), eq(areaId), eq(cruiseId)))
                .thenReturn(java.util.List.of(servicePosArea));
        assertCode("ACTIVITY_AREA_RESOURCE_CONFLICT", () -> areaPolicy.prepareActivityArea(areaId, cruiseId));

        Map<String, Object> serviceStaffArea = new HashMap<>(attendancePosArea);
        serviceStaffArea.put("service_staff_assigned", true);
        when(jdbc.queryForList(contains("service_pos_assigned"), eq(areaId), eq(cruiseId)))
                .thenReturn(java.util.List.of(serviceStaffArea));
        assertCode("ACTIVITY_AREA_RESOURCE_CONFLICT", () -> areaPolicy.prepareActivityArea(areaId, cruiseId));

        Map<String, Object> otherWithPos = new HashMap<>(attendancePosArea);
        otherWithPos.put("area_usage", "OTHER");
        when(jdbc.queryForList(contains("service_pos_assigned"), eq(areaId), eq(cruiseId)))
                .thenReturn(java.util.List.of(otherWithPos));
        assertCode("ACTIVITY_AREA_INCOMPATIBLE", () -> areaPolicy.prepareActivityArea(areaId, cruiseId));

        Map<String, Object> cleanOther = new HashMap<>(otherWithPos);
        cleanOther.put("pos_assigned", false);
        cleanOther.put("staff_assigned", false);
        when(jdbc.queryForList(contains("service_pos_assigned"), eq(areaId), eq(cruiseId)))
                .thenReturn(java.util.List.of(cleanOther));
        assertCode("ACTIVITY_AREA_INCOMPATIBLE", () -> areaPolicy.prepareActivityArea(areaId, cruiseId));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        var draft = new HashMap<>(attendancePosArea); draft.put("model_status", "DRAFT");
        when(jdbc.queryForList(contains("service_pos_assigned"), eq(areaId), eq(cruiseId))).thenReturn(List.of(draft));
        assertCode("ACTIVITY_AREA_MODEL_NOT_READY", () -> areaPolicy.prepareActivityArea(areaId, cruiseId));
        when(jdbc.queryForList(contains("service_pos_assigned"), eq(areaId), eq(cruiseId))).thenReturn(List.of());
        assertCode("ACTIVITY_AREA_MODEL_MISMATCH", () -> areaPolicy.prepareActivityArea(areaId, cruiseId));

    }

    private void assertCode(String code, Executable action) {
        assertEquals(code, assertThrows(BusinessException.class, action).getCode());
    }
}
