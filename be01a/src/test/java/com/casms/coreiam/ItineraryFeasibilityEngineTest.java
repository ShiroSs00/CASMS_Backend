package com.casms.coreiam;

import static com.casms.coreiam.ItineraryFeasibilityEngine.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Pure deterministic unit tests for ItineraryFeasibilityEngine covering AC-01..AC-08, AC-11..AC-15.
 * Synthetic test fixtures only — NOT operational maritime route confirmations.
 */
class ItineraryFeasibilityEngineTest {

    private static Instant vn(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, VN_ZONE).toInstant();
    }

    private static RouteSpec route(UUID from, UUID to, int travelMin, int bufMin, LocalDate effFrom, LocalDate effTo) {
        return new RouteSpec(UUID.randomUUID(), from, to, null, null, 1,
                travelMin, bufMin, effFrom, effTo, "CONFIRMED", "SYNTHETIC-QA-REF", "OPS-QA");
    }

    @Test
    void ac01_02_03_04_05_legFeasibilityBoundariesDirectionalityAndOvernight() {
        UUID portA = UUID.randomUUID();
        UUID portB = UUID.randomUUID();
        UUID stopA = UUID.randomUUID();
        UUID stopB = UUID.randomUUID();
        UUID ship = UUID.randomUUID();
        UUID modelVer = UUID.randomUUID();
        RouteSpec rAB = route(portA, portB, 120, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31));

        // AC-01: Exact boundary 08:00 + 150m = 10:30 -> FEASIBLE, slack = 0
        var evExact = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 10, 30), rAB, ship, modelVer);
        assertThat(evExact.status()).isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(evExact.slackMinutes()).isZero();
        assertThat(evExact.planningEarliestArrivalAt()).isEqualTo(vn(2026, 12, 20, 10, 30));

        // AC-02: 1 minute short (10:29) -> BLOCKED, slack = -1, LEG_TIME_INSUFFICIENT
        var evShort = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 10, 29), rAB, ship, modelVer);
        assertThat(evShort.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(evShort.slackMinutes()).isEqualTo(-1L);
        assertThat(evShort.issues()).extracting(FeasibilityIssue::code).contains("LEG_TIME_INSUFFICIENT");

        // Extra 30m (11:00) -> FEASIBLE, slack = +30
        var evExtra = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 11, 0), rAB, ship, modelVer);
        assertThat(evExtra.status()).isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(evExtra.slackMinutes()).isEqualTo(30L);

        // AC-03: Missing route -> UNKNOWN (never duration=0)
        var evMissing = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 11, 0), null, ship, modelVer);
        assertThat(evMissing.status()).isEqualTo(FeasibilityStatus.UNKNOWN);
        assertThat(evMissing.requiredSailingMinutes()).isNull();
        assertThat(evMissing.issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_CONFIRMED");

        // AC-03: Expired route -> BLOCKED (ROUTE_NOT_APPLICABLE)
        RouteSpec expired = route(portA, portB, 120, 30, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31));
        var evExpired = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 11, 0), expired, ship, modelVer);
        assertThat(evExpired.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(evExpired.issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_APPLICABLE");

        // AC-04: Reverse direction B->A cannot reuse A->B route!
        var evReverse = evaluateLeg(null, 1, stopB, stopA, portB, portA,
                vn(2026, 12, 20, 14, 0), vn(2026, 12, 20, 17, 0), rAB, ship, modelVer);
        assertThat(evReverse.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(evReverse.issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_APPLICABLE");

        // AC-05: Overnight leg 23:30 + 150m = 02:00 next day -> FEASIBLE, slack = 0
        var evOvernight = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 23, 30), vn(2026, 12, 21, 2, 0), rAB, ship, modelVer);
        assertThat(evOvernight.status()).isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(evOvernight.slackMinutes()).isZero();
        assertThat(evOvernight.planningEarliestArrivalAt()).isEqualTo(vn(2026, 12, 21, 2, 0));
    }

    @Test
    void ac06_07_insertStopGoldenFixtureAndMissingRouteRejection() {
        UUID portA = UUID.randomUUID();
        UUID portB = UUID.randomUUID();
        UUID portC = UUID.randomUUID();
        UUID stopA = UUID.randomUUID();
        UUID stopC = UUID.randomUUID();
        UUID ship = UUID.randomUUID();
        UUID mv = UUID.randomUUID();
        RouteSpec rAB = route(portA, portB, 120, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31)); // 150m
        RouteSpec rBC = route(portB, portC, 150, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31)); // 180m

        // AC-06: A dep 08:00, C arr 17:00 -> B earliest 10:30, latest dep 14:00, maxStay = 210m.
        // Request 240m -> KEEP BLOCKED (-30m), SHIFT FEASIBLE (+30m shift)
        var opts240 = evaluateInsertStop(stopA, vn(2026, 12, 20, 8, 0), stopC, vn(2026, 12, 20, 17, 0),
                portB, "PORT", "ACTIVE", "VN", "VN", 240, rAB, rBC, ship, mv,
                vn(2026, 12, 20, 18, 0), List.of());
        assertThat(opts240).hasSize(2);
        var keep = opts240.get(0);
        assertThat(keep.mode()).isEqualTo(InsertMode.KEEP_DOWNSTREAM_SCHEDULE);
        assertThat(keep.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(keep.candidateEarliestArrivalAt()).isEqualTo(vn(2026, 12, 20, 10, 30));
        assertThat(keep.candidateLatestDepartureAt()).isEqualTo(vn(2026, 12, 20, 14, 0));
        assertThat(keep.maxStayMinutes()).isEqualTo(210L);
        assertThat(keep.remainingSlackMinutes()).isEqualTo(-30L);
        assertThat(keep.issues()).extracting(FeasibilityIssue::code).contains("STOP_STAY_EXCEEDS_AVAILABLE_TIME");

        var shift = opts240.get(1);
        assertThat(shift.mode()).isEqualTo(InsertMode.SHIFT_DOWNSTREAM_SCHEDULE);
        assertThat(shift.status()).isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(shift.downstreamShiftMinutes()).isEqualTo(30L);

        // Request 210m -> KEEP FEASIBLE (slack 0)
        var opts210 = evaluateInsertStop(stopA, vn(2026, 12, 20, 8, 0), stopC, vn(2026, 12, 20, 17, 0),
                portB, "PORT", "ACTIVE", "VN", "VN", 210, rAB, rBC, ship, mv,
                vn(2026, 12, 20, 18, 0), List.of());
        assertThat(opts210.get(0).status()).isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(opts210.get(0).remainingSlackMinutes()).isZero();

        // AC-07: Missing B->C route or WAYPOINT -> BLOCKED
        var missingBC = evaluateInsertStop(stopA, vn(2026, 12, 20, 8, 0), stopC, vn(2026, 12, 20, 17, 0),
                portB, "PORT", "ACTIVE", "VN", "VN", 120, rAB, null, ship, mv,
                vn(2026, 12, 20, 18, 0), List.of());
        assertThat(missingBC.get(0).status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(missingBC.get(0).issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_CONFIRMED");

        var waypointB = evaluateInsertStop(stopA, vn(2026, 12, 20, 8, 0), stopC, vn(2026, 12, 20, 17, 0),
                portB, "WAYPOINT", "ACTIVE", "VN", "VN", 120, rAB, rBC, ship, mv,
                vn(2026, 12, 20, 18, 0), List.of());
        assertThat(waypointB.get(0).status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(waypointB.get(0).issues()).extracting(FeasibilityIssue::code).contains("STOP_NOT_ELIGIBLE");
    }

    @Test
    void ac11_12_13_14_15_shoreWindowTourBoundariesInclusiveAndDisjointWindows() {
        UUID portB = UUID.randomUUID();
        UUID stopB = UUID.randomUUID();

        // AC-11: arrival 08:00, disembark 08:30, all-aboard 12:00, dep 13:00 -> stay 300m, shore 210m
        var sw11 = evaluateShoreWindow(stopB, vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 8, 30),
                vn(2026, 12, 20, 12, 0), vn(2026, 12, 20, 13, 0), true);
        assertThat(sw11.portStayMinutes()).isEqualTo(300L);
        assertThat(sw11.shoreAvailableMinutes()).isEqualTo(210L);

        // Golden fixture shore window: B arr 10:30, disembark 10:45, all-aboard 13:30, dep 14:00 -> 165m
        var swB = evaluateShoreWindow(stopB, vn(2026, 12, 20, 10, 30), vn(2026, 12, 20, 10, 45),
                vn(2026, 12, 20, 13, 30), vn(2026, 12, 20, 14, 0), true);
        assertThat(swB.shoreAvailableMinutes()).isEqualTo(165L);

        // AC-12: Tour X = 20 + 90 + 20 + 15 = 145m. Latest start 11:05 -> 11:05 PASS, 11:06 BLOCKED!
        TourTermsSpec tourX = new TourTermsSpec(UUID.randomUUID(), portB, DurationBasis.COMPONENT_BASED,
                20, 90, 20, 15, null, 40, List.of());
        var xOk = evaluateTourEligibility(portB, swB, tourX, vn(2026, 12, 20, 11, 5), 20);
        assertThat(xOk.status()).isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(xOk.requiredTourMinutes()).isEqualTo(145);
        assertThat(xOk.latestStartAt()).isEqualTo(vn(2026, 12, 20, 11, 5));

        var xLate = evaluateTourEligibility(portB, swB, tourX, vn(2026, 12, 20, 11, 6), 20);
        assertThat(xLate.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(xLate.issues()).extracting(FeasibilityIssue::code).contains("TOUR_RETURN_DEADLINE_EXCEEDED");

        // AC-13: Tour Y = 180m > 165m -> BLOCKED, delta = -15
        TourTermsSpec tourY = new TourTermsSpec(UUID.randomUUID(), portB, DurationBasis.TOTAL_INCLUSIVE,
                null, null, null, 0, 180, 40, List.of());
        var yRes = evaluateTourEligibility(portB, swB, tourY, null, 20);
        assertThat(yRes.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(yRes.slackMinutes()).isEqualTo(-15L);

        // AC-14: TOTAL_INCLUSIVE 130m + 15m buffer = 145m (does NOT double-add outbound/return transfer!)
        TourTermsSpec inclusiveTour = new TourTermsSpec(UUID.randomUUID(), portB, DurationBasis.TOTAL_INCLUSIVE,
                20, 90, 20, 15, 130, 40, List.of());
        var incRes = evaluateTourEligibility(portB, swB, inclusiveTour, vn(2026, 12, 20, 11, 5), 20);
        assertThat(incRes.requiredTourMinutes()).isEqualTo(145);
        assertThat(incRes.status()).isEqualTo(FeasibilityStatus.FEASIBLE);

        // AC-15: Two disjoint supplier windows (10:45-12:00 = 75m and 12:15-13:30 = 75m) cannot be bridged for a 100m tour!
        TourTermsSpec disjointTour = new TourTermsSpec(UUID.randomUUID(), portB, DurationBasis.TOTAL_INCLUSIVE,
                null, null, null, 0, 100, 40,
                List.of(new TimeRange(vn(2026, 12, 20, 10, 45), vn(2026, 12, 20, 12, 0)),
                        new TimeRange(vn(2026, 12, 20, 12, 15), vn(2026, 12, 20, 13, 30))));
        var disjRes = evaluateTourEligibility(portB, swB, disjointTour, null, 20);
        assertThat(disjRes.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(disjRes.slackMinutes()).isEqualTo(-25L);
    }
}
