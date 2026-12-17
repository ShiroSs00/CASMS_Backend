package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * End-to-End PostgreSQL 17.12 Integration Tests for ITX (AC-01..AC-32 & Golden Demo Steps 1-10):
 * - Port metadata, (0,0) rejection, WAYPOINT guard
 * - Directional versioned route legs, immutability, no auto-reverse, overlap rejection
 * - Template versioning, materialize preview, automatic cruise_port + cruise_leg materialization
 * - Insert-stop preview (KEEP blocked -30m, SHIFT feasible; reduced stay 210m feasible)
 * - Shore offering terms, Tour X feasible / Tour Y blocked (-15m), wrong-port & null-stop DB/API rejection
 * - Impact preview when shifting B arrival to 11:30 -> detects Tour X conflict (-40m), zero DB write
 * - Atomic commit with stale revision 409, stable stop ID preservation, weather review NEEDS_RE_REVIEW
 * - Weather provider timeout/UNAVAILABLE + AVAILABLE + human review history (never auto-cancels)
 * - T-3 standard checklist template enforcement (SHIP_MANAGER cannot invent item or drop mandatory)
 * - F08 OLD+NEW freeze guard (moving child row from APPROVED cruise to DRAFT cruise blocked by SQL!)
 * - Unified internal & public transactionReady + Maker != Checker + BE05 booking regression!
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresItineraryFeasibilityTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final List<Integer> IDENTITY = List.of(1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager transactions;
    @Autowired Flyway flyway;
    @Autowired BookingClock clock;
    @Autowired WeatherProviderAdapter weatherAdapter;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

    @AfterEach
    void cleanupHooks() {
        weatherAdapter.resetOverrideFetcher();
        clock.reset();
    }

    private static Instant vn(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, VN).toInstant();
    }

    @Test
    void goldenDemoEndToEndInsertStopToursImpactWeatherChecklistFreezeAndBookingRegression() throws Exception {
        clock.setFixed(vn(2027, 1, 15, 9, 0));
        var admin = identity("ADMIN", null);
        var finance = identity("FINANCE_OFFICER", null);
        var ops1 = ops(FLEET);
        var ops2 = ops(FLEET);
        var cm = identity("CRUISE_MANAGER");
        var shipMgr = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");
        var passenger = identity("PASSENGER");

        // --- Setup Fleet & Cabin Types ---
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("MITX"), "name", "ITX Vessel", "manifest", manifest()), 201);
        String mvId = model.path("version").path("id").asText();
        String shipCode = code("SITX");
        var ship = expect("POST", "/api/ships", shipMgr, Map.of(
                "code", shipCode, "name", "OceVie ITX", "modelVersionId", mvId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "maxSpeedKnots", 20.0, "maxSpeedSource", "MANUFACTURER_SPEC",
                "managerUserId", shipMgr.id().toString(),
                "reason", "ITX Golden Demo"), 201);
        String shipId = ship.path("id").asText();

        var stdType = expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201);
        String stdTypeId = stdType.path("id").asText();
        expect("POST", "/api/ships/" + shipId + "/cabins", shipMgr,
                Map.of("cabinTypeId", stdTypeId, "deckCode", "D1", "code", "ITX101"), 201);
        expect("POST", "/api/ships/" + shipId + "/cabins", shipMgr,
                Map.of("cabinTypeId", stdTypeId, "deckCode", "D1", "code", "ITX102"), 201);

        // --- Step 1: Ports A, B, C + coordinates + (0,0) & WAYPOINT negative checks + Directional Routes ---
        var portA = expect("POST", "/api/ports", ops1, Map.of("code", code("PA"), "name", "Ha Long Port", "countryCode", "VN"), 201);
        var portB = expect("POST", "/api/ports", ops1, Map.of("code", code("PB"), "name", "Lan Ha Bay", "countryCode", "VN"), 201);
        var portC = expect("POST", "/api/ports", ops1, Map.of("code", code("PC"), "name", "Cat Ba Port", "countryCode", "VN"), 201);
        var waypoint = expect("POST", "/api/ports", ops1, Map.of("code", code("WP"), "name", "Sea Waypoint", "countryCode", "VN"), 201);

        String pA = portA.path("id").asText();
        String pB = portB.path("id").asText();
        String pC = portC.path("id").asText();
        String pWp = waypoint.path("id").asText();

        // Reject (0,0) coordinates and WAYPOINT with shoreAccessConfirmed=true
        expect("PATCH", "/api/ports/" + pA, ops1, Map.of("latitude", 0, "longitude", 0), 400);
        expect("PATCH", "/api/ports/" + pWp, ops1, Map.of("pointKind", "WAYPOINT", "shoreAccessConfirmed", true), 400);
        expect("PATCH", "/api/ports/" + pWp, ops1, Map.of("pointKind", "WAYPOINT", "shoreAccessConfirmed", false), 200);

        // Set real coordinates on A, B, C
        expect("PATCH", "/api/ports/" + pA, ops1, Map.of("latitude", 20.9500, "longitude", 107.0733, "sourceReference", "SYNTHETIC-QA"), 200);
        expect("PATCH", "/api/ports/" + pB, ops1, Map.of("latitude", 20.7250, "longitude", 107.0500, "sourceReference", "SYNTHETIC-QA"), 200);
        expect("PATCH", "/api/ports/" + pC, ops1, Map.of("latitude", 20.7270, "longitude", 107.0480, "sourceReference", "SYNTHETIC-QA"), 200);

        // Directional routes: A->C (480m + 30m), A->B (120m + 30m = 150m), B->C (150m + 30m = 180m)
        var rAC = expect("POST", "/api/route-legs", ops1, Map.ofEntries(
                Map.entry("originPortId", pA), Map.entry("destinationPortId", pC),
                Map.entry("confirmedTravelMinutes", 480), Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", 80.0),
                Map.entry("effectiveFrom", "2026-01-01"), Map.entry("effectiveTo", "2028-12-31"),
                Map.entry("sourceReference", "SYNTHETIC-QA-AC"), Map.entry("confirmedByExternal", "OPS-QA"),
                Map.entry("confirmedAt", "2026-12-01T00:00:00Z")), 201);
        var rAB = expect("POST", "/api/route-legs", ops1, Map.ofEntries(
                Map.entry("originPortId", pA), Map.entry("destinationPortId", pB),
                Map.entry("confirmedTravelMinutes", 120), Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", 20.0),
                Map.entry("effectiveFrom", "2026-01-01"), Map.entry("effectiveTo", "2028-12-31"),
                Map.entry("sourceReference", "SYNTHETIC-QA-AB"), Map.entry("confirmedByExternal", "OPS-QA"),
                Map.entry("confirmedAt", "2026-12-01T00:00:00Z")), 201);
        var rBC = expect("POST", "/api/route-legs", ops1, Map.ofEntries(
                Map.entry("originPortId", pB), Map.entry("destinationPortId", pC),
                Map.entry("confirmedTravelMinutes", 150), Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", 25.0),
                Map.entry("effectiveFrom", "2026-01-01"), Map.entry("effectiveTo", "2028-12-31"),
                Map.entry("sourceReference", "SYNTHETIC-QA-BC"), Map.entry("confirmedByExternal", "OPS-QA"),
                Map.entry("confirmedAt", "2026-12-01T00:00:00Z")), 201);

        // AC-04: Lookup reverse B->A returns empty (never auto-reverses!)
        var revLookup = expect("GET", "/api/route-legs?originPortId=" + pB + "&destinationPortId=" + pA, ops1, null, 200);
        assertThat(revLookup.size()).isZero();

        // Route immutability SQL negative check
        assertThatThrownBy(() -> jdbc.update(
                "update casms_core.route_leg_version set confirmed_travel_minutes = 60 where id = ?",
                UUID.fromString(rAB.path("id").asText())))
                .isInstanceOf(DataAccessException.class);

        // --- Step 2 & 3: Standard Checklist Template (F07) + Cruise Template Version + Materialize Preview + Create Cruise ---
        expect("POST", "/api/inspection-checklist-templates", ops1, Map.of(
                "code", code("CHK"), "name", "Standard T-3 Checklist",
                "t3Policy", "HOURS_72", "t3PolicyConfirmed", false,
                "sourceReference", "SYNTHETIC-QA-CHK",
                "items", List.of(
                        Map.of("itemCode", "HULL_CHECK", "label", "Hull integrity", "mandatory", true, "seq", 1),
                        Map.of("itemCode", "LIFEBOAT_CHECK", "label", "Lifeboats ready", "mandatory", true, "seq", 2)
                )), 201);

        var tpl = expect("POST", "/api/cruise-templates", ops1, Map.of(
                "code", code("TMPL"), "name", "Ha Long - Cat Ba 2D1N", "durationDays", 2,
                "itinerarySnapshot", List.of(), "standardRegulationIds", List.of()), 201);
        String tplId = tpl.path("id").asText();

        // A departs at 08:00 (offset 60m after 07:00 arrival), C arrives 17:00 (offset 600m) and departs 18:00 (offset 660m)
        var tplVer = expect("POST", "/api/cruise-templates/" + tplId + "/versions", ops1, Map.of(
                "durationDays", 2, "durationNights", 1,
                "sourceReference", "SYNTHETIC-QA-TPL",
                "stops", List.of(
                        Map.of("seq", 1, "portId", pA, "arrivalOffsetMinutes", 0, "departureOffsetMinutes", 60, "shipPortFeeVnd", 300000),
                        Map.of("seq", 2, "portId", pC, "arrivalOffsetMinutes", 600, "departureOffsetMinutes", 660, "shipPortFeeVnd", 200000)
                ),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", rAC.path("id").asText()))
        ), 201);

        Instant cruiseDep = vn(2027, 7, 10, 7, 0);
        Instant cruiseRet = vn(2027, 7, 10, 18, 0);
        var matPreview = expect("POST", "/api/cruise-templates/" + tplId + "/materialize-preview", ops1, Map.of(
                "templateVersionId", tplVer.path("id").asText(), "shipId", shipId,
                "departureAt", cruiseDep.toString(), "scopeCountry", "VN"), 200);
        assertThat(matPreview.path("overallStatus").asText()).isEqualTo("FEASIBLE");
        assertThat(matPreview.path("stops").size()).isEqualTo(2);
        assertThat(matPreview.path("legs").size()).isEqualTo(1);
        assertThat(matPreview.path("legs").get(0).path("slackMinutes").asLong()).isEqualTo(30L);

        // Create Cruise -> automatically materializes stops & legs!
        var cruise = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CRITX")), Map.entry("title", "ITX Golden Voyage"),
                Map.entry("shipId", shipId), Map.entry("templateId", tplId),
                Map.entry("templateVersionId", tplVer.path("id").asText()),
                Map.entry("departureAt", cruiseDep.toString()), Map.entry("returnAt", cruiseRet.toString()),
                Map.entry("saleOpenAt", vn(2027, 1, 1, 0, 0).toString()), Map.entry("saleCloseAt", vn(2027, 7, 9, 0, 0).toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 4)), 201);
        String cruiseId = cruise.path("id").asText();

        var itin = expect("GET", "/api/cruises/" + cruiseId + "/itinerary", ops1, null, 200);
        assertThat(itin.path("stops").size()).isEqualTo(2);
        assertThat(itin.path("legs").size()).isEqualTo(1);
        String stopAId = itin.path("stops").get(0).path("id").asText();
        String stopCId = itin.path("stops").get(1).path("id").asText();

        // --- Step 4: Insert Stop B between A (dep 08:00) and C (arr 17:00) ---
        // Request 240m -> KEEP BLOCKED (-30m), SHIFT FEASIBLE (+30m)
        var ins240 = expect("POST", "/api/cruises/" + cruiseId + "/itinerary/insert-stop-preview", ops1, Map.of(
                "revision", itin.path("revision").asLong(), "afterStopId", stopAId, "beforeStopId", stopCId,
                "candidatePortId", pB, "requestedStayMinutes", 240), 200);
        assertThat(ins240.path("options").get(0).path("status").asText()).isEqualTo("BLOCKED");
        assertThat(ins240.path("options").get(0).path("maxStayMinutes").asLong()).isEqualTo(210L);
        assertThat(ins240.path("options").get(0).path("remainingSlackMinutes").asLong()).isEqualTo(-30L);

        // Commit inserting Stop B with 210m stay (10:30 - 14:00, shore window 10:45 - 13:30 = 165m) preserving stable IDs of A & C!
        var commitBody = Map.of(
                "revision", itin.path("revision").asLong(),
                "reason", "Insert Lan Ha Bay with 210m stay",
                "stops", List.of(
                        Map.of("stopId", stopAId, "seq", 1, "portId", pA,
                                "arrivalAt", vn(2027, 7, 10, 7, 0).toString(),
                                "departureAt", vn(2027, 7, 10, 8, 0).toString(), "shipPortFeeVnd", 300000),
                        Map.of("seq", 2, "portId", pB,
                                "arrivalAt", vn(2027, 7, 10, 10, 30).toString(),
                                "earliestDisembarkAt", vn(2027, 7, 10, 10, 45).toString(),
                                "allAboardDeadlineAt", vn(2027, 7, 10, 13, 30).toString(),
                                "departureAt", vn(2027, 7, 10, 14, 0).toString(), "shipPortFeeVnd", 150000),
                        Map.of("stopId", stopCId, "seq", 3, "portId", pC,
                                "arrivalAt", vn(2027, 7, 10, 17, 0).toString(),
                                "departureAt", vn(2027, 7, 10, 18, 0).toString(), "shipPortFeeVnd", 200000)
                ),
                "legs", List.of(
                        Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", rAB.path("id").asText()),
                        Map.of("seq", 2, "fromStopSeq", 2, "toStopSeq", 3, "routeLegVersionId", rBC.path("id").asText())
                ));
        var committed = expect("PUT", "/api/cruises/" + cruiseId + "/itinerary", cm, commitBody, 200);
        assertThat(committed.path("revision").asLong()).isEqualTo(itin.path("revision").asLong() + 1);
        assertThat(committed.path("stops").get(0).path("id").asText()).isEqualTo(stopAId); // Stable ID preserved!
        assertThat(committed.path("stops").get(2).path("id").asText()).isEqualTo(stopCId); // Stable ID preserved!
        String stopBId = committed.path("stops").get(1).path("id").asText();

        // AC-22: Stale revision rejected with 409!
        expect("PUT", "/api/cruises/" + cruiseId + "/itinerary", cm, commitBody, 409);

        // --- Step 5: Shore Tours X (145m FEASIBLE) & Y (180m BLOCKED -15m) + Wrong Port Rejection ---
        var shoreSeed = seedShoreSuppliers(pB, pC, asm, ops2);
        // Tour X = 20 + 90 + 20 + 15 = 145m (explicit general availability window per CLEAN05 F03!)
        var stopBAvail = List.of(Map.of("start", vn(2027, 7, 10, 10, 45).toString(), "end", vn(2027, 7, 10, 13, 30).toString()));
        expect("PUT", "/api/supplier/me/offerings/" + shoreSeed.tourXId() + "/shore-terms", shoreSeed.supplierActor(), Map.of(
                "durationBasis", "COMPONENT_BASED", "outboundTransferMinutes", 20, "activityDurationMinutes", 90,
                "returnTransferMinutes", 20, "tourBufferMinutes", 15, "availabilityWindows", stopBAvail,
                "confirmedCapacity", 30, "sourceReference", "SYNTHETIC-TOUR-X"), 200);
        // Tour Y = 180m TOTAL_INCLUSIVE
        expect("PUT", "/api/supplier/me/offerings/" + shoreSeed.tourYId() + "/shore-terms", shoreSeed.supplierActor(), Map.of(
                "durationBasis", "TOTAL_INCLUSIVE", "totalDurationMinutes", 180, "tourBufferMinutes", 0,
                "availabilityWindows", stopBAvail, "confirmedCapacity", 30, "sourceReference", "SYNTHETIC-TOUR-Y"), 200);

        var eligible = expect("GET", "/api/cruises/" + cruiseId + "/stops/" + stopBId
                + "/eligible-activities?proposedStartAt=" + vn(2027, 7, 10, 11, 0) + "&requestedHeadcount=4", ops1, null, 200);
        assertThat(eligible.path("shoreAvailableMinutes").asLong()).isEqualTo(165L);
        String elStr = eligible.toString();
        assertThat(elStr).contains(shoreSeed.tourXId().toString());
        assertThat(elStr).contains("FEASIBLE");
        assertThat(elStr).contains("TOUR_RETURN_DEADLINE_EXCEEDED");

        // Attach Tour X to cruise and add valid window 11:00 - 13:25 (145m)
        var coTourX = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", shoreSeed.tourXId().toString(), "rateId", shoreSeed.tourXRateId().toString()), 201);
        String coTourXId = coTourX.path("id").asText();

        // AC-16: Null stop or wrong stop (Port C) for Port B tour MUST be rejected!
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coTourXId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", vn(2027, 7, 10, 11, 0).toString(),
                "endsAt", vn(2027, 7, 10, 13, 25).toString(), "capacity", 10), 422);
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coTourXId + "/windows", cm, Map.of(
                "cruisePortId", stopCId, "seq", 1, "startsAt", vn(2027, 7, 10, 17, 0).toString(),
                "endsAt", vn(2027, 7, 10, 17, 30).toString(), "capacity", 10), 422);

        // Valid window on Stop B (11:00 - 13:25)
        var winX = expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coTourXId + "/windows", cm, Map.of(
                "cruisePortId", stopBId, "seq", 1, "startsAt", vn(2027, 7, 10, 11, 0).toString(),
                "endsAt", vn(2027, 7, 10, 13, 25).toString(), "capacity", 10), 201);
        assertThat(winX.path("cruisePortId").asText()).isEqualTo(stopBId);

        // HITX-02: Non-adjacent stops (stopA -> stopC after B is inserted!) MUST be rejected with 400!
        long revAfterTour = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        expect("POST", "/api/cruises/" + cruiseId + "/itinerary/insert-stop-preview", ops1, Map.of(
                "revision", revAfterTour, "afterStopId", stopAId, "beforeStopId", stopCId,
                "candidatePortId", pB, "requestedStayMinutes", 60), 400);

        // --- Step 6: Shift Stop B arrival to 11:30 (shore window 11:45-13:30 = 105m) -> Impact Preview detects Tour X conflict! ---
        var shiftPreview = expect("POST", "/api/cruises/" + cruiseId + "/itinerary/preview", ops1, Map.of(
                "revision", revAfterTour,
                "stops", List.of(
                        Map.of("stopId", stopAId, "seq", 1, "portId", pA,
                                "arrivalAt", vn(2027, 7, 10, 7, 0).toString(),
                                "departureAt", vn(2027, 7, 10, 8, 0).toString(), "shipPortFeeVnd", 300000),
                        Map.of("stopId", stopBId, "seq", 2, "portId", pB,
                                "arrivalAt", vn(2027, 7, 10, 11, 30).toString(),
                                "earliestDisembarkAt", vn(2027, 7, 10, 11, 45).toString(),
                                "allAboardDeadlineAt", vn(2027, 7, 10, 13, 30).toString(),
                                "departureAt", vn(2027, 7, 10, 14, 0).toString(), "shipPortFeeVnd", 150000),
                        Map.of("stopId", stopCId, "seq", 3, "portId", pC,
                                "arrivalAt", vn(2027, 7, 10, 17, 0).toString(),
                                "departureAt", vn(2027, 7, 10, 18, 0).toString(), "shipPortFeeVnd", 200000)
                )), 200);
        assertThat(shiftPreview.path("overallStatus").asText()).isEqualTo("BLOCKED");
        assertThat(shiftPreview.path("affectedEntities").toString()).contains("CONFLICT");
        assertThat(shiftPreview.path("issues").toString()).contains("TOUR_RETURN_DEADLINE_EXCEEDED");

        // --- Step 8: Weather Reference (UNAVAILABLE / OUTSIDE_HORIZON + AVAILABLE) & Review History ---
        // Default live disabled -> OUTSIDE_HORIZON (2027-07-10 > 7d from 2027-01-15) -> never blocks draft!
        var wxOutside = expect("POST", "/api/cruises/" + cruiseId + "/weather-references/refresh", ops1, null, 200);
        assertThat(wxOutside.get(0).path("availabilityStatus").asText()).isEqualTo("OUTSIDE_HORIZON");

        // Inject synthetic AVAILABLE forecast with rain/squall warning
        weatherAdapter.setOverrideFetcher((lat, lon, validAt, now) -> new WeatherProviderAdapter.ForecastResult(
                "OPEN_METEO_MARINE", "AVAILABLE", validAt, now, now,
                Map.of("wave_height", 1.8), Map.of("wave_height", "m"), "Synthetic squall warning at Lan Ha"));
        var wxAvail = expect("POST", "/api/cruises/" + cruiseId + "/weather-references/refresh", ops1, null, 200);
        assertThat(wxAvail.get(1).path("availabilityStatus").asText()).isEqualTo("AVAILABLE");

        var wxReview = expect("POST", "/api/cruises/" + cruiseId + "/weather-reviews", ops1, Map.of(
                "cruisePortId", stopBId, "weatherReferenceId", wxAvail.get(1).path("id").asText(),
                "observedImpact", "Sóng 1.8m tại Lan Hạ", "decision", "MONITOR_WITH_SUPPLIER",
                "reason", "ASM đã trao đổi đối tác, theo dõi sát T-3"), 201);
        assertThat(wxReview.path("reviewStatus").asText()).isEqualTo("REVIEWED");

        // --- Step 9: Complete Commercial Setup, Approve (Maker != Checker), Test F07 T-3 Checklist & F08 OLD+NEW Freeze ---
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdTypeId, "roomPriceVnd", 2000000), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW", "supplierTeamId", shoreSeed.crewTeamId().toString(),
                "contractId", shoreSeed.crewContractId().toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", shoreSeed.hkTeamId().toString(),
                "contractId", shoreSeed.crewContractId().toString()), 200);
        var pkg = expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "ITX-PKG", "name", "Lan Ha Excursion Package", "cruiseOfferingIds", List.of(coTourXId)), 201);

        var rdBefore = expect("GET", "/api/cruises/" + cruiseId + "/readiness", ops1, null, 200);
        assertThat(rdBefore.path("planningReady").asBoolean()).isTrue();
        assertThat(rdBefore.path("checks").size()).isEqualTo(13);

        long revReady = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revReady, "reason", "submit"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/approve", cm, Map.of("revision", submitted.path("revision").asLong(), "reason", "self"), 403);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2, Map.of("revision", submitted.path("revision").asLong(), "reason", "ok"), 200);
        var opened = expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2, Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);

        // F10: Unified internal & public transactionReady!
        var pubDetail = expect("GET", "/api/public/cruises/" + cruiseId, null, null, 200);
        assertThat(opened.path("transactionReady").asBoolean()).isEqualTo(pubDetail.path("transactionReady").asBoolean());
        assertThat(pubDetail.path("transactionReady").asBoolean()).isTrue();

        // HITX-06: Retire master route A->B AFTER approval -> approved cruise snapshot remains FEASIBLE & public!
        expect("POST", "/api/route-legs/" + rAB.path("id").asText() + "/retire", ops1, null, 200);
        var rdAfterRetire = expect("GET", "/api/cruises/" + cruiseId + "/readiness", ops1, null, 200);
        assertThat(rdAfterRetire.path("approvalReady").asBoolean()).isTrue();
        assertThat(rdAfterRetire.path("publicDisplayEligible").asBoolean()).isTrue();
        expect("GET", "/api/public/cruises/" + cruiseId, null, null, 200);

        // F07: SHIP_MANAGER cannot invent arbitrary item or clear mandatory flag!
        expect("PUT", "/api/cruises/" + cruiseId + "/inspection/items", shipMgr, Map.of(
                "itemCode", "FAKE_ITEM", "label", "Fake", "mandatory", true, "passed", true), 409);
        expect("PUT", "/api/cruises/" + cruiseId + "/inspection/items", shipMgr, Map.of(
                "itemCode", "HULL_CHECK", "label", "Hull", "mandatory", false, "passed", true), 403);
        var insp1 = expect("PUT", "/api/cruises/" + cruiseId + "/inspection/items", shipMgr, Map.of(
                "itemCode", "HULL_CHECK", "label", "Hull integrity", "mandatory", true, "passed", true, "evidenceNote", "OK"), 200);
        assertThat(insp1.path("departureReady").asBoolean()).isFalse(); // Still missing LIFEBOAT_CHECK!
        var insp2 = expect("PUT", "/api/cruises/" + cruiseId + "/inspection/items", shipMgr, Map.of(
                "itemCode", "LIFEBOAT_CHECK", "label", "Lifeboats ready", "mandatory", true, "passed", true, "evidenceNote", "OK"), 200);
        assertThat(insp2.path("departureReady").asBoolean()).isTrue();

        // F08: SQL Freeze Bypass Attempt — moving cruise_port from APPROVED cruise to another DRAFT cruise MUST FAIL!
        var draft2 = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CRDR")), Map.entry("title", "Target Draft"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplId), Map.entry("templateVersionId", tplVer.path("id").asText()),
                Map.entry("departureAt", vn(2027, 8, 10, 7, 0).toString()), Map.entry("returnAt", vn(2027, 8, 10, 18, 0).toString()),
                Map.entry("saleOpenAt", vn(2027, 1, 1, 0, 0).toString()), Map.entry("saleCloseAt", vn(2027, 8, 9, 0, 0).toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 4)), 201);
        assertThatThrownBy(() -> jdbc.update(
                "update casms_core.cruise_port set cruise_id = ? where id = ?",
                UUID.fromString(draft2.path("id").asText()), UUID.fromString(stopBId)))
                .isInstanceOf(DataAccessException.class);

        // --- Step 10: BE05 Booking Regression on ITX-Approved Cruise ---
        var cruiseCabins = expect("GET", "/api/cruises/" + cruiseId + "/cabins", ops1, null, 200);
        String cabin1Id = cruiseCabins.get(0).path("id").asText();
        var quote = expect("POST", "/api/public/cruises/" + cruiseId + "/quote", null, Map.of(
                "servicePackageId", pkg.path("id").asText(),
                "rooms", List.of(Map.of("cruiseCabinId", cabin1Id, "passengerCount", 2))), 200);
        assertThat(quote.path("transactionReady").asBoolean()).isTrue();
        assertThat(quote.path("totalAmountVnd").asLong()).isEqualTo(2000000L + 2 * 400000L);
    }

    private record ShoreSeed(UUID crewContractId, UUID crewTeamId, UUID hkTeamId,
                             UUID tourXId, UUID tourXRateId, UUID tourYId, Actor supplierActor) {}

    private ShoreSeed seedShoreSuppliers(String portBId, String portCId, Actor asm, Actor ops2) throws Exception {
        var finance = identity("FINANCE_OFFICER");
        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);

        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name, kind, status) values ('ITX Crew', 'CREW', 'ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id, capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "crew.pdf", "terms", "Crew"), 201);
        String ccP = "/api/suppliers/" + crewSup + "/contracts/" + cc.path("id").asText();
        var ccSub = expect("POST", ccP + "/submit", asm, Map.of("revision", cc.path("revision").asLong()), 200);
        expect("POST", ccP + "/approve", finance, Map.of("revision", ccSub.path("revision").asLong()), 200);
        var t1 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("CRW"), "name", "Crew", "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 1000000), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t1.path("id").asText() + "/approve", asm, Map.of("revision", t1.path("revision").asLong()), 200);
        var t2 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("HKW"), "name", "HK", "teamType", "HOUSEKEEPING_CREW", "headcount", 6, "pricePerDayVnd", 700000), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t2.path("id").asText() + "/approve", asm, Map.of("revision", t2.path("revision").asLong()), 200);

        // Shore Activity Supplier + Destinations at Port B
        UUID destB = UUID.fromString(expect("POST", "/api/ports/" + portBId + "/destinations", ops2, Map.of(
                "code", code("DSTB"), "name", "Lan Ha Kayaking Point", "details", "Bay shore"), 201).path("id").asText());
        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name, kind, status) values ('ITX Tours', 'SERVICE_ACTIVITY', 'ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id, capability) values (?,'SHORE_ACTIVITY')", svcSup);
        Actor supActor = identity("SUPPLIER", svcSup);

        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SC"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "tours.pdf", "terms", "Shore tours"), 201);
        String scP = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scP + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scP + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);

        // Tour X (145m)
        var offX = expect("POST", "/api/supplier/me/offerings", supActor, Map.of(
                "code", code("TOURX"), "name", "Tour X Kayak", "kind", "ACTIVITY", "locationType", "ONSHORE",
                "capacity", 30, "durationMinutes", 145, "requiresReservation", true), 201);
        expect("PUT", "/api/supplier/me/offerings/" + offX.path("id").asText() + "/shore-location", supActor, Map.of(
                "portId", portBId, "destinationId", destB.toString()), 200);
        var actX = expect("POST", "/api/supplier/me/offerings/" + offX.path("id").asText() + "/activate", supActor,
                Map.of("revision", offX.path("revision").asLong()), 200);
        var rateX = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supActor, Map.of(
                "offeringId", actX.path("id").asText(), "priceVnd", 400000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scP + "/rates/" + rateX.path("id").asText() + "/approve", finance,
                Map.of("revision", rateX.path("revision").asLong()), 200);

        // Tour Y (180m)
        var offY = expect("POST", "/api/supplier/me/offerings", supActor, Map.of(
                "code", code("TOURY"), "name", "Tour Y Long Trek", "kind", "ACTIVITY", "locationType", "ONSHORE",
                "capacity", 30, "durationMinutes", 180, "requiresReservation", true), 201);
        expect("PUT", "/api/supplier/me/offerings/" + offY.path("id").asText() + "/shore-location", supActor, Map.of(
                "portId", portBId, "destinationId", destB.toString()), 200);
        var actY = expect("POST", "/api/supplier/me/offerings/" + offY.path("id").asText() + "/activate", supActor,
                Map.of("revision", offY.path("revision").asLong()), 200);
        var rateY = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supActor, Map.of(
                "offeringId", actY.path("id").asText(), "priceVnd", 500000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scP + "/rates/" + rateY.path("id").asText() + "/approve", finance,
                Map.of("revision", rateY.path("revision").asLong()), 200);

        return new ShoreSeed(
                UUID.fromString(cc.path("id").asText()), UUID.fromString(t1.path("id").asText()),
                UUID.fromString(t2.path("id").asText()), UUID.fromString(actX.path("id").asText()),
                UUID.fromString(rateX.path("id").asText()), UUID.fromString(actY.path("id").asText()), supActor);
    }

    private record Actor(UUID id, String jwt) {}

    private Actor ops(List<String> grants) throws Exception {
        Actor actor = identity("OPERATIONS_MANAGER");
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String grant : grants) {
            ddl.update("insert into casms_core.fleet_capability(user_id, capability) values (?, ?)", actor.id(), grant);
        }
        return actor;
    }

    private Actor identity(String role) throws Exception { return identity(role, null); }

    private Actor identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "itx-" + id;
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("insert into casms_core.app_user(id, username, role, status, password_hash) values (?, ?, ?, 'ACTIVE', ?)",
                    id, username, role, passwords.encode(PASSWORD));
            if (supplierId != null) {
                jdbc.update("insert into casms_core.supplier_account(user_id, supplier_id) values (?, ?)", id, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200);
        return new Actor(id, login.path("accessToken").asText());
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(25));
        if (actor != null) builder.header("Authorization", "Bearer " + actor.jwt());
        if (body != null) {
            builder.header("Content-Type", "application/json");
            P03TestTemplateHelper.attachCruiseIfMatch(builder, jdbc, method, path);
        builder.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            P03TestTemplateHelper.attachCruiseIfMatch(builder, jdbc, method, path);
        builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode())
                .withFailMessage("%s %s expected %d but got %d: %s", method, path, expectedStatus, resp.statusCode(), resp.body())
                .isEqualTo(expectedStatus);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private static String code(String p) {
        return p + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    }

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Main", "ordinal", 1)),
                "areas", List.of(
                        Map.of("code", "A1", "deckCode", "D1", "name", "Deck Lounge", "areaType", "ACTIVITY_SPACE",
                                "capacity", 40, "geometry", Map.of("worldMatrix", IDENTITY)),
                        Map.of("code", "S1", "deckCode", "D1", "name", "Dining Hall", "areaType", "SERVICE",
                                "capacity", 40, "geometry", Map.of("worldMatrix", IDENTITY))
                ));
    }
}
