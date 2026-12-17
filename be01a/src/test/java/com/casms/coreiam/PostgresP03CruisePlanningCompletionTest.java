package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * P03-08: End-to-End Acceptance Suite covering CF-09 (FULL_VOYAGE vs SCHEDULED_WINDOWS),
 * Mandatory Template Version (ITX-OQ04), Resource Lookups & Cross-Role Collaboration,
 * Program CRUD + Sweep-Line Shared Area + Area Maintenance + Shore Terms,
 * Package Repricing & Manual vs Derived Cost CRUD, Maker-Checker Return Reason Persistence,
 * Public WebBooking Catalogue & Passenger Self-Booking Regression.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresP03CruisePlanningCompletionTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper json;
    private final HttpClient client = HttpClient.newHttpClient();
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Test
    void p03GoldenFlowEndToEndAndAllBusinessInvariants() {
        var admin = actor("p03_adm_" + suf(), HumanRole.ADMIN, null);
        var ops = actor("p03_ops_" + suf(), HumanRole.OPERATIONS_MANAGER, null);
        var fin = actor("p03_fin_" + suf(), HumanRole.FINANCE_OFFICER, null);
        var sm = actor("p03_sm_" + suf(), HumanRole.SHIP_MANAGER, null);
        var cm = actor("p03_cm_" + suf(), HumanRole.CRUISE_MANAGER, null);
        var asm = actor("p03_asm_" + suf(), HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var passenger = actor("p03_pax_" + suf(), HumanRole.PASSENGER, null);

        // 1. Model, Ship, Cabins, Ports & Destinations
        UUID modelVerId = createModelWithSharedAndExclusiveAreas(admin);
        String shipCode = "P03SH-" + suf();
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", shipCode, "name", "P03 Studio Vessel", "modelVersionId", modelVerId.toString(),
                "registrationNumber", shipCode, "registrationCountry", "VN", "operatingCapacity", 60,
                "maxSpeedKnots", 20.0, "maxSpeedSource", "MANUFACTURER_SPEC"), 201)
                .path("id").asText());

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "P03STD-" + suf(), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201)
                .path("id").asText());
        for (int i = 1; i <= 4; i++) {
            expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                    "cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "P3C" + i), 201);
        }

        UUID portId = UUID.fromString(expect("POST", "/api/ports", ops, Map.of(
                "code", "P3P-" + suf(), "name", "Ha Long Port", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + portId, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.950000"), "longitude", new BigDecimal("107.070000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Ha Long Port Auth"), 200);
        UUID port2Id = UUID.fromString(expect("POST", "/api/ports", ops, Map.of(
                "code", "P3P2-" + suf(), "name", "Cat Ba Port", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + port2Id, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.720000"), "longitude", new BigDecimal("107.050000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Cat Ba Port Auth"), 200);
        UUID destId = UUID.fromString(expect("POST", "/api/ports/" + portId + "/destinations", ops, Map.of(
                "code", "P3D-" + suf(), "name", "Sung Sot Cave", "details", "Cave tour"), 201).path("id").asText());

        LocalDate d0 = LocalDate.now(VN).plusDays(60);
        Instant dep = d0.atTime(8, 0).atZone(VN).toInstant();
        Instant ret = d0.plusDays(2).atTime(18, 0).atZone(VN).toInstant();
        Instant saleOpen = LocalDate.now(VN).minusDays(1).atTime(0, 0).atZone(VN).toInstant();
        Instant saleClose = d0.minusDays(1).atTime(0, 0).atZone(VN).toInstant();

        UUID legVerId = UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", portId.toString()), Map.entry("destinationPortId", port2Id.toString()),
                Map.entry("shipModelVersionId", modelVerId.toString()),
                Map.entry("confirmedTravelMinutes", 120), Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", new BigDecimal("18.5")),
                Map.entry("effectiveFrom", d0.minusDays(10).toString()), Map.entry("effectiveTo", d0.plusDays(30).toString()),
                Map.entry("sourceReference", "VN-CHART-01"),
                Map.entry("confirmedByExternal", "Maritime Bureau"),
                Map.entry("confirmedAt", Instant.now().toString())), 201).path("id").asText());

        // P03-03: CRUISE_MANAGER can read ports and destinations!
        assertThat(expect("GET", "/api/ports?q=Ha%20Long%20Port&size=100", cm, null, 200).path("items").toString())
                .contains(portId.toString());
        assertThat(expect("GET", "/api/ports/" + portId + "/destinations", cm, null, 200).path("items").toString())
                .contains(destId.toString());

        // 2. P03-02: Create template + explicit 2-stop version, verify read endpoints & mandatory templateVersionId
        UUID tplId = UUID.fromString(expect("POST", "/api/cruise-templates", ops, Map.of(
                "code", "P3TPL-" + suf(), "name", "3D2N Bay Studio", "durationDays", 3), 201).path("id").asText());
        // Stop 1: Day 1 08:00 -> Day 2 18:00 (offset 0..2040m, covers all of Day 2 for shore tour);
        // Leg 1: 18:00..21:00 (180m >= 150m required); Stop 2: Day 2 21:00 -> Day 3 18:00 (2220..3480m)
        UUID tplVerId = UUID.fromString(expect("POST", "/api/cruise-templates/" + tplId + "/versions", ops, Map.of(
                "durationDays", 3, "durationNights", 2,
                "stops", List.of(
                        Map.of("seq", 1, "portId", portId.toString(),
                                "arrivalOffsetMinutes", 0, "departureOffsetMinutes", 2040,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30, "shipPortFeeVnd", 1_000_000L),
                        Map.of("seq", 2, "portId", port2Id.toString(),
                                "arrivalOffsetMinutes", 2220, "departureOffsetMinutes", 3480,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30, "shipPortFeeVnd", 1_000_000L)),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", legVerId.toString()))), 201)
                .path("id").asText());

        assertThat(expect("GET", "/api/cruise-templates/" + tplId, cm, null, 200).path("id").asText()).isEqualTo(tplId.toString());
        assertThat(expect("GET", "/api/cruise-templates/" + tplId + "/versions", cm, null, 200).size()).isEqualTo(1);
        assertThat(expect("GET", "/api/cruise-templates/" + tplId + "/versions/" + tplVerId, cm, null, 200)
                .path("id").asText()).isEqualTo(tplVerId.toString());

        // Missing templateId / templateVersionId rejected (400)!
        expect("POST", "/api/cruises", cm, Map.of(
                "code", "P3NO-" + suf(), "title", "No Template", "shipId", shipId.toString(),
                "departureAt", dep.toString(), "returnAt", ret.toString(),
                "saleOpenAt", saleOpen.toString(), "saleCloseAt", saleClose.toString(),
                "scopeCountry", "VN", "maxPassengers", 6), 400);

        // Create cruise with explicit templateId + templateVersionId -> itinerary materialized atomically!
        JsonNode cruise = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", "P3CR-" + suf()), Map.entry("title", "P03 Golden Voyage"),
                Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplId.toString()), Map.entry("templateVersionId", tplVerId.toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 6)), 201);
        UUID cruiseId = UUID.fromString(cruise.path("id").asText());
        assertThat(cruise.path("templateVersionId").asText()).isEqualTo(tplVerId.toString());
        assertThat(cruise.path("ports").size()).isEqualTo(2);
        UUID stopId = UUID.fromString(cruise.path("ports").get(0).path("id").asText());

        // 3. Cabin pricing, Rental Teams (SHIP_CREW & HOUSEKEEPING_CREW), Assign ASM
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of(
                "cabinTypeId", stdType.toString(), "roomPriceVnd", 4_000_000L), 200);
        assignCrewTeam(admin, asm, fin, cm, cruiseId, "SHIP_CREW", d0.minusDays(5), d0.plusMonths(6), 1_000_000L);
        assignCrewTeam(admin, asm, fin, cm, cruiseId, "HOUSEKEEPING_CREW", d0.minusDays(5), d0.plusMonths(6), 500_000L);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of(
                "managerUserId", asm.id().toString(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);

        // 4. P03-01 (CF-09) + P03-04: Supplier with 1-day rate on Day 2 (does NOT cover full 3-day voyage!)
        //    + Shared area sweep-line test + Area maintenance check + Offering/Window/Package CRUD & Repricing
        JsonNode areas = expect("GET", "/api/ships/" + shipId + "/areas", asm, null, 200).path("items");
        UUID sharedAreaId = null;
        long sharedAreaRev = 0;
        for (JsonNode a : areas) {
            if ("AREA-SHARED".equals(a.path("code").asText())) {
                sharedAreaId = UUID.fromString(a.path("id").asText());
                sharedAreaRev = a.path("revision").asLong();
            }
        }
        assertThat(sharedAreaId).isNotNull();
        // Configure AREA-SHARED as non-exclusive (shared) with operatingCapacity = 20
        expect("PATCH", "/api/ships/" + shipId + "/areas/" + sharedAreaId, sm, Map.of(
                "operatingCapacity", 20, "exclusiveOccupancy", false, "status", "ACTIVE", "revision", sharedAreaRev), 200);

        // Setup commercial onboard service supplier with 2 rates: Rate1 (Day 2 only = 500k), Rate2 (Day 2 only = 700k)
        UUID supId = createServiceSupplier(admin, asm, List.of("ONBOARD_SERVICE", "SHORE_ACTIVITY"));
        var supUser = actor("p03_sup_" + suf(), HumanRole.SUPPLIER, supId);
        UUID contractId = createApprovedContract(asm, fin, supId, d0.plusDays(1), d0.plusMonths(6)); // Starts Day 2 (misses Day 1)!

        UUID off1 = createActiveSupplierOffering(supUser, "ONBOARD", "SERVICE", 20, null, null);
        UUID pl1 = UUID.fromString(expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", off1.toString(), "modelVersionId", modelVerId.toString(), "shipAreaId", sharedAreaId.toString()), 201)
                .path("id").asText());
        UUID rate1 = createApprovedRate(supUser, fin, supId, contractId, off1, 500_000L, new BigDecimal("0.20000"),
                d0.plusDays(1), d0.plusDays(1));

        // FULL_VOYAGE fails with 409 because contract/rate only cover Day 2, NOT Day 1..Day 3!
        expect("POST", "/api/cruises/" + cruiseId + "/offerings", asm, Map.of(
                "offeringId", off1.toString(), "placementId", pl1.toString(),
                "rateId", rate1.toString(), "coverageMode", "FULL_VOYAGE"), 409);

        // SCHEDULED_WINDOWS succeeds in DRAFT!
        UUID co1 = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", asm, Map.of(
                "offeringId", off1.toString(), "placementId", pl1.toString(),
                "rateId", rate1.toString(), "coverageMode", "SCHEDULED_WINDOWS"), 201).path("id").asText());

        // Readiness flags OFFERING_WINDOWS_REQUIRED while SCHEDULED_WINDOWS offering has 0 windows!
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/readiness", cm, null, 200)
                .path("blockers").toString()).contains("OFFERING_WINDOWS_REQUIRED");

        // Window on Day 1 (outside Day 2 rate) is rejected (422)!
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co1 + "/windows", asm, Map.of(
                "seq", 1, "startsAt", d0.atTime(10, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.atTime(12, 0).atZone(VN).toInstant().toString(), "capacity", 10), 422);

        // Sweep-line shared area capacity test (area cap = 20):
        // W1 [10:00, 12:00) cap 12, W2 [12:00, 14:00) cap 12 (disjoint)
        // Candidate [11:00, 13:00) cap 9 -> peak concurrent = 12+9 = 21 > 20 -> rejected (422)
        // Candidate W3 [11:00, 13:00) cap 8 -> peak concurrent = max(12+8, 12+8) = 20 <= 20 -> PASSES (201) (naive sum 32 would fail!)
        UUID w1 = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co1 + "/windows", asm, Map.of(
                "seq", 1, "startsAt", d0.plusDays(1).atTime(10, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(12, 0).atZone(VN).toInstant().toString(), "capacity", 12), 201).path("id").asText());
        UUID w2 = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co1 + "/windows", asm, Map.of(
                "seq", 2, "startsAt", d0.plusDays(1).atTime(12, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(14, 0).atZone(VN).toInstant().toString(), "capacity", 12), 201).path("id").asText());
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co1 + "/windows", asm, Map.of(
                "seq", 3, "startsAt", d0.plusDays(1).atTime(11, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(13, 0).atZone(VN).toInstant().toString(), "capacity", 9), 422);
        UUID w3 = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co1 + "/windows", asm, Map.of(
                "seq", 3, "startsAt", d0.plusDays(1).atTime(11, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(13, 0).atZone(VN).toInstant().toString(), "capacity", 8), 201).path("id").asText());

        // Update W3 (PATCH) without self-overlap error -> capacity 6 succeeds!
        expect("PATCH", "/api/cruises/" + cruiseId + "/windows/" + w3, asm, Map.of("capacity", 6), 200);
        // Delete W2 and W3 cleanly
        expect("DELETE", "/api/cruises/" + cruiseId + "/windows/" + w2, asm, null, 204);
        expect("DELETE", "/api/cruises/" + cruiseId + "/windows/" + w3, asm, null, 204);
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/windows", cm, null, 200).size()).isEqualTo(1);

        // Area maintenance block prevents scheduling overlapping window on that area (422)
        UUID areaMaintId = UUID.fromString(expect("POST", "/api/ships/" + shipId + "/maintenance-blocks", sm, Map.of(
                "scopeType", "AREA", "shipAreaId", sharedAreaId.toString(),
                "startsAt", d0.plusDays(1).atTime(15, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(17, 0).atZone(VN).toInstant().toString(),
                "reason", "Sound system check"), 201).path("id").asText());
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co1 + "/windows", asm, Map.of(
                "seq", 4, "startsAt", d0.plusDays(1).atTime(15, 30).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(16, 30).atZone(VN).toInstant().toString(), "capacity", 5), 422);
        expect("POST", "/api/ships/" + shipId + "/maintenance-blocks/" + areaMaintId + "/cancel", sm, null, 200);

        // P03-04: ONSHORE offering without shore_offering_terms is blocked (SHORE_TERMS_MISSING)
        UUID shoreOff = createActiveSupplierOffering(supUser, "ONSHORE", "ACTIVITY", 15, portId, destId);
        UUID shoreRate = createApprovedRate(supUser, fin, supId, contractId, shoreOff, 300_000L, new BigDecimal("0.15000"),
                d0.plusDays(1), d0.plusDays(1));
        UUID shoreCo = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", asm, Map.of(
                "offeringId", shoreOff.toString(), "rateId", shoreRate.toString(), "coverageMode", "SCHEDULED_WINDOWS"), 201)
                .path("id").asText());
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + shoreCo + "/windows", asm, Map.of(
                "cruisePortId", stopId.toString(), "seq", 1,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(12, 0).atZone(VN).toInstant().toString(), "capacity", 10), 422);
        // Upsert shore terms -> readable via GET /api/offerings/{id}/shore-terms -> window succeeds!
        expect("PUT", "/api/supplier/me/offerings/" + shoreOff + "/shore-terms", supUser, Map.of(
                "durationBasis", "COMPONENT_BASED", "outboundTransferMinutes", 30, "activityDurationMinutes", 90,
                "returnTransferMinutes", 30, "tourBufferMinutes", 15, "confirmedCapacity", 15,
                "availabilityWindows", List.of(Map.of(
                        "start", d0.plusDays(1).atTime(8, 0).atZone(VN).toInstant().toString(),
                        "end", d0.plusDays(1).atTime(17, 0).atZone(VN).toInstant().toString())),
                "tripSpecificConfirmed", true), 200);
        JsonNode termsView = expect("GET", "/api/offerings/" + shoreOff + "/shore-terms", cm, null, 200);
        assertThat(termsView.path("activityDurationMinutes").asInt()).isEqualTo(90);
        assertThat(termsView.path("confirmedCapacity").asInt()).isEqualTo(15);
        UUID shoreWin = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + shoreCo + "/windows", asm, Map.of(
                "cruisePortId", stopId.toString(), "seq", 1,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(12, 0).atZone(VN).toInstant().toString(), "capacity", 10), 201).path("id").asText());
        assertThat(shoreWin).isNotNull();

        // 5. P03-06: Service Package CRUD, Rate Repricing & Manual vs Derived Cost CRUD
        UUID pkgId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/packages", asm, Map.of(
                "code", "PKG1", "name", "Bay Experience", "cruiseOfferingIds", List.of(co1.toString())), 201)
                .path("id").asText());
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/packages/" + pkgId, cm, null, 200)
                .path("unitPriceVnd").asLong()).isEqualTo(500_000L);

        // Cannot delete offering while referenced by package or window (409, no silent cascade!)
        expect("DELETE", "/api/cruises/" + cruiseId + "/offerings/" + co1, asm, null, 409);

        // Update package to include both co1 + shoreCo -> unitPriceVnd = 500k + 300k = 800k!
        JsonNode updPkg = expect("PATCH", "/api/cruises/" + cruiseId + "/packages/" + pkgId, asm, Map.of(
                "name", "Bay Experience Plus", "cruiseOfferingIds", List.of(co1.toString(), shoreCo.toString())), 200);
        assertThat(updPkg.path("unitPriceVnd").asLong()).isEqualTo(800_000L);

        // Manual operation cost CRUD vs Derived cost immutability
        UUID fuelCostId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/costs", cm, Map.of(
                "costGroup", "OPERATION", "costType", "FUEL", "description", "Diesel", "estimatedVnd", 3_000_000L), 201)
                .path("id").asText());
        assertThat(expect("PATCH", "/api/cruises/" + cruiseId + "/costs/" + fuelCostId, cm, Map.of(
                "description", "Marine Diesel", "estimatedVnd", 3_500_000L), 200).path("estimatedVnd").asLong())
                .isEqualTo(3_500_000L);
        JsonNode allCosts = expect("GET", "/api/cruises/" + cruiseId + "/costs", cm, null, 200);
        UUID derivedCostId = null;
        for (JsonNode c : allCosts) {
            if (!"MANUAL".equals(c.path("derivedSource").asText())) {
                derivedCostId = UUID.fromString(c.path("id").asText());
                break;
            }
        }
        assertThat(derivedCostId).isNotNull();
        expect("PATCH", "/api/cruises/" + cruiseId + "/costs/" + derivedCostId, cm, Map.of("estimatedVnd", 1L), 409);
        expect("DELETE", "/api/cruises/" + cruiseId + "/costs/" + derivedCostId, cm, null, 409);

        // 6. P03-07: Submit -> OPS Return with reason (persisted!) -> CM reads reason -> Resubmit -> OPS Approve -> Open Sale
        long rev = expect("GET", "/api/cruises/" + cruiseId, cm, null, 200).path("revision").asLong();
        JsonNode submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", rev), 200);
        rev = submitted.path("revision").asLong();

        // OPS return without reason rejected (400)
        expect("POST", "/api/cruises/" + cruiseId + "/reject", ops, Map.of("revision", rev, "reason", "  "), 400);

        // OPS returns with explicit reason -> persisted in cruise_review_event & readable by CM!
        String returnMsg = "Please update fuel estimate before approval";
        JsonNode returned = expect("POST", "/api/cruises/" + cruiseId + "/reject", ops,
                Map.of("revision", rev, "reason", returnMsg), 200);
        assertThat(returned.path("status").asText()).isEqualTo("DRAFT");
        assertThat(returned.path("latestReviewEvent").path("decision").asText()).isEqualTo("RETURNED");
        assertThat(returned.path("latestReviewEvent").path("reason").asText()).isEqualTo(returnMsg);

        JsonNode history = expect("GET", "/api/cruises/" + cruiseId + "/review-history", cm, null, 200);
        assertThat(history.size()).isEqualTo(2);
        assertThat(history.get(0).path("decision").asText()).isEqualTo("RETURNED");
        assertThat(history.get(0).path("reason").asText()).isEqualTo(returnMsg);

        // CM fixes fuel cost (bumps cruise aggregate revision via V28!), stale rev rejected 409, fresh rev resubmits!
        expect("PATCH", "/api/cruises/" + cruiseId + "/costs/" + fuelCostId, cm, Map.of("estimatedVnd", 3_800_000L), 200);
        long staleRev = returned.path("revision").asLong();
        expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", staleRev), 409);
        rev = expect("GET", "/api/cruises/" + cruiseId, cm, null, 200).path("revision").asLong();
        assertThat(rev).isGreaterThan(staleRev);
        JsonNode resub = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", rev), 200);
        JsonNode approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops,
                Map.of("revision", resub.path("revision").asLong(), "reason", "Approved"), 200);
        assertThat(approved.path("status").asText()).isEqualTo("APPROVED");
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/review-history", ops, null, 200).size()).isEqualTo(4);

        JsonNode opened = expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops,
                Map.of("revision", approved.path("revision").asLong()), 200);
        assertThat(opened.path("sellable").asBoolean()).isTrue();
        assertThat(opened.path("publicDisplayEligible").asBoolean()).isTrue();

        // 7. Public WebBooking Catalogue + Passenger Self-Booking Regression
        JsonNode pubDetail = expect("GET", "/api/public/cruises/" + cruiseId, null, null, 200);
        assertThat(pubDetail.path("sellable").asBoolean()).isTrue();
        assertThat(pubDetail.path("packages").get(0).path("unitPriceVnd").asLong()).isEqualTo(800_000L);
        assertThat(pubDetail.path("cabinTypes").get(0).path("roomPriceVnd").asLong()).isEqualTo(4_000_000L);

        JsonNode cruiseCabins = expect("GET", "/api/cruises/" + cruiseId + "/cabins", ops, null, 200);
        String firstCabinId = cruiseCabins.get(0).path("id").asText();
        JsonNode booking = expect("POST", "/api/bookings", passenger, Map.of(
                "cruiseId", cruiseId.toString(),
                "servicePackageId", pkgId.toString(),
                "rooms", List.of(Map.of(
                        "cruiseCabinId", firstCabinId,
                        "passengers", List.of(Map.of("fullName", "Nguyen Van P03", "dateOfBirth", "1995-05-15", "nationality", "VN"))))), 201);
        assertThat(booking.path("totalAmountVnd").asLong()).isEqualTo(4_800_000L); // 4,000,000 room + 800,000 pkg!
    }

    // --- Helpers ---

    private record Actor(UUID id, String token) {}

    private Actor actor(String username, HumanRole role, UUID supplierId) {
        String pw = "Pass1234!";
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO casms_core.app_user(id, username, password_hash, status, role) VALUES (?, ?, ?, 'ACTIVE', ?)",
                    id, username, encoder.encode(pw), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        JsonNode login = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", pw), 200);
        return new Actor(id, login.path("accessToken").asText());
    }

    private UUID createModelWithSharedAndExclusiveAreas(Actor admin) {
        Map<String, Object> geom = Map.of(
                "worldMatrix", List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1),
                "boundsMin", List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                "boundsMax", List.of(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN));
        Map<String, Object> manifest = Map.ofEntries(
                Map.entry("schemaVersion", 1), Map.entry("manufacturer", "P03 Yards"),
                Map.entry("lengthMeters", 120), Map.entry("beamMeters", 24),
                Map.entry("grossTonnage", 15000), Map.entry("capacity", 80),
                Map.entry("coordinateSystem", "MODEL_LOCAL"), Map.entry("coordinateUnit", "METER"),
                Map.entry("modelUnitsPerMeter", 1),
                Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
                Map.entry("areas", List.of(
                        Map.of("code", "AREA-SHARED", "deckCode", "D1", "name", "Shared Lounge",
                                "areaType", "SERVICE", "capacity", 20, "geometry", geom))),
                Map.entry("cabins", List.of()));
        JsonNode model = expect("POST", "/api/ship-models", admin, Map.of(
                "code", "P3M-" + suf(), "name", "P03 Model", "manifest", manifest), 201);
        return UUID.fromString(model.path("version").path("id").asText());
    }

    private UUID createServiceSupplier(Actor admin, Actor asm, List<String> caps) {
        JsonNode sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "P3SUP-" + suf(), "name", "P03 Supplier", "kind", "SERVICE_ACTIVITY"), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        long rev = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", caps, "revision", sup.path("revision").asLong()), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + id + "/activate", asm, Map.of("revision", rev), 200);
        return id;
    }

    private UUID createApprovedContract(Actor asm, Actor fin, UUID supId, LocalDate from, LocalDate to) {
        JsonNode c = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "P3K-" + suf(), "validFrom", from.toString(), "validTo", to.toString(),
                "signedOn", LocalDate.now(VN).toString(), "documentRef", "DOC-P03", "terms", "Standard terms"), 201);
        UUID cid = UUID.fromString(c.path("id").asText());
        long rev = c.path("revision").asLong();
        rev = expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/submit", asm, Map.of("revision", rev), 200)
                .path("revision").asLong();
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/approve", fin, Map.of("revision", rev), 200);
        return cid;
    }

    private UUID createActiveSupplierOffering(Actor supUser, String locType, String kind, int cap, UUID portId, UUID destId) {
        UUID offId = UUID.fromString(expect("POST", "/api/supplier/me/offerings", supUser, Map.of(
                "code", "P3O-" + suf(), "name", "Offering " + locType, "kind", kind,
                "locationType", locType, "capacity", cap, "durationMinutes", 60, "requiresReservation", false), 201)
                .path("id").asText());
        if ("ONSHORE".equals(locType)) {
            expect("PUT", "/api/supplier/me/offerings/" + offId + "/shore-location", supUser, Map.of(
                    "portId", portId.toString(), "destinationId", destId.toString(), "operatingConditions", "Daylight"), 200);
        }
        expect("POST", "/api/supplier/me/offerings/" + offId + "/activate", supUser, Map.of("revision", 0), 200);
        return offId;
    }

    private UUID createApprovedRate(Actor supUser, Actor fin, UUID supId, UUID contractId, UUID offId,
                                    long price, BigDecimal comm, LocalDate from, LocalDate to) {
        JsonNode r = expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", supUser, Map.of(
                "offeringId", offId.toString(), "priceVnd", price, "commissionRate", comm,
                "effectiveFrom", from.toString(), "effectiveTo", to.toString()), 201);
        UUID rateId = UUID.fromString(r.path("id").asText());
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + contractId + "/rates/" + rateId + "/approve", fin,
                Map.of("revision", r.path("revision").asLong()), 200);
        return rateId;
    }

    private void assignCrewTeam(Actor admin, Actor asm, Actor fin, Actor cm, UUID cruiseId,
                                String teamType, LocalDate from, LocalDate to, long dayRate) {
        JsonNode sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "P3CRW-" + suf(), "name", "Crew " + teamType, "kind", "CREW"), 201);
        UUID supId = UUID.fromString(sup.path("id").asText());
        long sRev = expect("PUT", "/api/suppliers/" + supId + "/capabilities", asm,
                Map.of("capabilities", List.of(teamType), "revision", sup.path("revision").asLong()), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + supId + "/activate", asm, Map.of("revision", sRev), 200);
        UUID contractId = createApprovedContract(asm, fin, supId, from, to);
        JsonNode team = expect("POST", "/api/suppliers/" + supId + "/teams", asm, Map.of(
                "contractId", contractId.toString(), "code", "TM-" + suf(), "name", teamType + " Pkg",
                "teamType", teamType, "headcount", 10, "contactName", "Lead", "pricePerDayVnd", dayRate), 201);
        UUID teamId = UUID.fromString(team.path("id").asText());
        expect("POST", "/api/suppliers/" + supId + "/teams/" + teamId + "/approve", asm,
                Map.of("revision", team.path("revision").asLong()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", teamType, "supplierTeamId", teamId.toString(), "contractId", contractId.toString()), 200);
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) {
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .header("Content-Type", "application/json");
            if (actor != null) req.header("Authorization", "Bearer " + actor.token());
            HttpRequest.BodyPublisher pub = body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
            P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        req.method(method, pub);
            HttpResponse<String> res = client.send(req.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(res.statusCode())
                    .as("%s %s -> %s", method, path, res.body())
                    .isEqualTo(expectedStatus);
            if (res.body() == null || res.body().isBlank()) return json.createObjectNode();
            return json.readTree(res.body());
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private String suf() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
