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
 * Pure deterministic unit tests for ItineraryFeasibilityEngine covering AC-01..AC-15 & HITX-01/02/05.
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

        var evExact = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 10, 30), rAB, ship, modelVer);
        assertThat(evExact.status()).isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(evExact.slackMinutes()).isZero();
        assertThat(evExact.planningEarliestArrivalAt()).isEqualTo(vn(2026, 12, 20, 10, 30));

        var evShort = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 10, 29), rAB, ship, modelVer);
        assertThat(evShort.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(evShort.slackMinutes()).isEqualTo(-1L);
        assertThat(evShort.issues()).extracting(FeasibilityIssue::code).contains("LEG_TIME_INSUFFICIENT");

        var evMissing = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 11, 0), null, ship, modelVer);
        assertThat(evMissing.status()).isEqualTo(FeasibilityStatus.UNKNOWN);
        assertThat(evMissing.requiredSailingMinutes()).isNull();
        assertThat(evMissing.issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_CONFIRMED");

        RouteSpec expired = route(portA, portB, 120, 30, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31));
        var evExpired = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 11, 0), expired, ship, modelVer);
        assertThat(evExpired.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(evExpired.issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_APPLICABLE");

        var evReverse = evaluateLeg(null, 1, stopB, stopA, portB, portA,
                vn(2026, 12, 20, 14, 0), vn(2026, 12, 20, 17, 0), rAB, ship, modelVer);
        assertThat(evReverse.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(evReverse.issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_APPLICABLE");

        var evOvernight = evaluateLeg(null, 1, stopA, stopB, portA, portB,
                vn(2026, 12, 20, 23, 30), vn(2026, 12, 21, 2, 0), rAB, ship, modelVer);
        assertThat(evOvernight.status()).isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(evOvernight.slackMinutes()).isZero();
        assertThat(evOvernight.planningEarliestArrivalAt()).isEqualTo(vn(2026, 12, 21, 2, 0));
    }

    @Test
    void ac06_07_hitx02_insertStopGoldenFixtureAndWrongEndpointRejection() {
        UUID portA = UUID.randomUUID();
        UUID portB = UUID.randomUUID();
        UUID portC = UUID.randomUUID();
        UUID portX = UUID.randomUUID();
        UUID stopA = UUID.randomUUID();
        UUID stopC = UUID.randomUUID();
        UUID ship = UUID.randomUUID();
        UUID mv = UUID.randomUUID();
        RouteSpec rAB = route(portA, portB, 120, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31));
        RouteSpec rBC = route(portB, portC, 150, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31));

        var opts240 = evaluateInsertStop(stopA, portA, vn(2026, 12, 20, 8, 0), stopC, portC, vn(2026, 12, 20, 17, 0),
                portB, "PORT", "ACTIVE", "VN", "VN", 240, rAB, rBC, ship, mv,
                vn(2026, 12, 20, 18, 0), List.of(), List.of());
        assertThat(opts240).hasSize(2);
        var keep = opts240.get(0);
        assertThat(keep.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(keep.maxStayMinutes()).isEqualTo(210L);
        assertThat(keep.remainingSlackMinutes()).isEqualTo(-30L);
        assertThat(keep.issues()).extracting(FeasibilityIssue::code).contains("STOP_STAY_EXCEEDS_AVAILABLE_TIME");

        // HITX-02: Passing a route with mismatched endpoints (portX -> portB) MUST be rejected as ROUTE_NOT_APPLICABLE!
        RouteSpec wrongRouteAB = route(portX, portB, 120, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31));
        var wrongOpts = evaluateInsertStop(stopA, portA, vn(2026, 12, 20, 8, 0), stopC, portC, vn(2026, 12, 20, 17, 0),
                portB, "PORT", "ACTIVE", "VN", "VN", 180, wrongRouteAB, rBC, ship, mv,
                vn(2026, 12, 20, 18, 0), List.of(), List.of());
        assertThat(wrongOpts.get(0).status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(wrongOpts.get(0).issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_APPLICABLE");

        var missingBC = evaluateInsertStop(stopA, portA, vn(2026, 12, 20, 8, 0), stopC, portC, vn(2026, 12, 20, 17, 0),
                portB, "PORT", "ACTIVE", "VN", "VN", 120, rAB, null, ship, mv,
                vn(2026, 12, 20, 18, 0), List.of(), List.of());
        assertThat(missingBC.get(0).status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(missingBC.get(0).issues()).extracting(FeasibilityIssue::code).contains("ROUTE_NOT_CONFIRMED");
    }

    @Test
    void ac11_12_13_14_15_hitx05_shoreWindowTourBoundariesAndStrictSupplierAvailability() {
        UUID portB = UUID.randomUUID();
        UUID stopB = UUID.randomUUID();

        var sw11 = evaluateShoreWindow(stopB, vn(2026, 12, 20, 8, 0), vn(2026, 12, 20, 8, 30),
                vn(2026, 12, 20, 12, 0), vn(2026, 12, 20, 13, 0), true);
        assertThat(sw11.portStayMinutes()).isEqualTo(300L);
        assertThat(sw11.shoreAvailableMinutes()).isEqualTo(210L);

        var swB = evaluateShoreWindow(stopB, vn(2026, 12, 20, 10, 30), vn(2026, 12, 20, 10, 45),
                vn(2026, 12, 20, 13, 30), vn(2026, 12, 20, 14, 0), true);

        // HITX-05: Empty availability AND tripSpecificConfirmed=false -> UNKNOWN (NEVER FEASIBLE!)
        TourTermsSpec unconfirmedTour = new TourTermsSpec(UUID.randomUUID(), portB, DurationBasis.COMPONENT_BASED,
                20, 90, 20, 15, null, 40, List.of(), false);
        var unconfRes = evaluateTourEligibility(portB, swB, unconfirmedTour, vn(2026, 12, 20, 11, 0), 20);
        assertThat(unconfRes.status()).isEqualTo(FeasibilityStatus.UNKNOWN);
        assertThat(unconfRes.issues()).extracting(FeasibilityIssue::code).contains("SUPPLIER_AVAILABILITY_UNCONFIRMED");

        // Confirmed trip-specific Tour X -> 11:05 PASS, 11:06 BLOCKED
        TourTermsSpec tourX = new TourTermsSpec(UUID.randomUUID(), portB, DurationBasis.COMPONENT_BASED,
                20, 90, 20, 15, null, 40, List.of(), true);
        assertThat(evaluateTourEligibility(portB, swB, tourX, vn(2026, 12, 20, 11, 5), 20).status())
                .isEqualTo(FeasibilityStatus.FEASIBLE);
        assertThat(evaluateTourEligibility(portB, swB, tourX, vn(2026, 12, 20, 11, 6), 20).status())
                .isEqualTo(FeasibilityStatus.BLOCKED);

        // Tour Y 180m > 165m -> BLOCKED (-15m)
        TourTermsSpec tourY = new TourTermsSpec(UUID.randomUUID(), portB, DurationBasis.TOTAL_INCLUSIVE,
                null, null, null, 0, 180, 40, List.of(), true);
        var yRes = evaluateTourEligibility(portB, swB, tourY, null, 20);
        assertThat(yRes.status()).isEqualTo(FeasibilityStatus.BLOCKED);
        assertThat(yRes.slackMinutes()).isEqualTo(-15L);

        // AC-15: Disjoint windows never bridged
        TourTermsSpec disjointTour = new TourTermsSpec(UUID.randomUUID(), portB, DurationBasis.TOTAL_INCLUSIVE,
                null, null, null, 0, 100, 40,
                List.of(new TimeRange(vn(2026, 12, 20, 10, 45), vn(2026, 12, 20, 12, 0)),
                        new TimeRange(vn(2026, 12, 20, 12, 15), vn(2026, 12, 20, 13, 30))), false);
        assertThat(evaluateTourEligibility(portB, swB, disjointTour, null, 20).status())
                .isEqualTo(FeasibilityStatus.BLOCKED);
    }

    @Test
    void hitx01_completeItineraryGraphDetectsMissingDisconnectedTimeMismatchAndAllowsRoundTrip() {
        UUID cruiseId = UUID.randomUUID();
        UUID ship = UUID.randomUUID();
        UUID mv = UUID.randomUUID();
        UUID pA = UUID.randomUUID(), pB = UUID.randomUUID(), pC = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();

        StopNode n1 = new StopNode(s1, 1, pA, "PA", "VN", "ACTIVE", "PORT", vn(2027, 7, 10, 7, 0), vn(2027, 7, 10, 8, 0));
        StopNode n2 = new StopNode(s2, 2, pB, "PB", "VN", "ACTIVE", "PORT", vn(2027, 7, 10, 10, 30), vn(2027, 7, 10, 14, 0));
        StopNode n3 = new StopNode(s3, 3, pC, "PC", "VN", "ACTIVE", "PORT", vn(2027, 7, 10, 17, 0), vn(2027, 7, 10, 18, 0));
        Instant dep = vn(2027, 7, 10, 7, 0);
        Instant ret = vn(2027, 7, 10, 18, 0);

        // 3 stops with 0 legs -> ITINERARY_LEG_MISSING
        var zeroLegs = evaluateItineraryGraph(cruiseId, List.of(n1, n2, n3), List.of(), "VN", dep, ret);
        assertThat(zeroLegs).extracting(FeasibilityIssue::code).contains("ITINERARY_LEG_MISSING");

        // 3 stops with 1 leg -> ITINERARY_LEG_MISSING
        RouteSpec rAB = route(pA, pB, 120, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31));
        LegEvaluation l1 = evaluateLeg(UUID.randomUUID(), 1, s1, s2, pA, pB, n1.departureAt(), n2.arrivalAt(), rAB, ship, mv);
        var oneLeg = evaluateItineraryGraph(cruiseId, List.of(n1, n2, n3), List.of(l1), "VN", dep, ret);
        assertThat(oneLeg).extracting(FeasibilityIssue::code).contains("ITINERARY_LEG_MISSING");

        // 3 stops with wrong adjacency (s1->s3 instead of s2->s3) -> MISSING + DISCONNECTED
        RouteSpec rAC = route(pA, pC, 480, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31));
        LegEvaluation badAdj = evaluateLeg(UUID.randomUUID(), 2, s1, s3, pA, pC, n1.departureAt(), n3.arrivalAt(), rAC, ship, mv);
        var wrongAdj = evaluateItineraryGraph(cruiseId, List.of(n1, n2, n3), List.of(l1, badAdj), "VN", dep, ret);
        assertThat(wrongAdj).extracting(FeasibilityIssue::code)
                .contains("ITINERARY_LEG_MISSING", "ITINERARY_LEG_DISCONNECTED");

        // Round-trip A -> B -> A with distinct stop IDs s1, s2, s3Return -> 0 issues!
        UUID s3Ret = UUID.randomUUID();
        StopNode n3Ret = new StopNode(s3Ret, 3, pA, "PA", "VN", "ACTIVE", "PORT", vn(2027, 7, 10, 17, 0), vn(2027, 7, 10, 18, 0));
        RouteSpec rBA = route(pB, pA, 150, 30, LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31));
        LegEvaluation l2Ret = evaluateLeg(UUID.randomUUID(), 2, s2, s3Ret, pB, pA, n2.departureAt(), n3Ret.arrivalAt(), rBA, ship, mv);
        var roundTrip = evaluateItineraryGraph(cruiseId, List.of(n1, n2, n3Ret), List.of(l1, l2Ret), "VN", dep, ret);
        assertThat(roundTrip).isEmpty();
    }
}
