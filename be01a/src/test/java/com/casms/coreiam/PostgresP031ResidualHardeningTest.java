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
 * P03.1 Residual Hardening & Acceptance Closure Suite (R01–R08).
 * Independent runtime verification without mutating baseline tests or production systems.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "coreiam.sepay.enabled=true",
                "coreiam.sepay.api-key=test-sepay-p031-key",
                "coreiam.sepay.account-number=0000000310"
        }
)
class PostgresP031ResidualHardeningTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String SEPAY_KEY = "test-sepay-p031-key";
    private static final String SEPAY_ACCT = "0000000310";

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper json;

    private final HttpClient client = HttpClient.newHttpClient();
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Test
    void r01AndR02Cf09TourEligibilityAndItineraryImpact() {
        var fx = baseFixture();
        // 4-day cruise: d0 (Day 1) .. d0+3 (Day 4); Stop 1 covers Day 1 08:00 .. Day 2 18:00
        LocalDate d0 = LocalDate.now(VN).plusDays(90);
        Instant dep = d0.atTime(8, 0).atZone(VN).toInstant();
        Instant ret = d0.plusDays(3).atTime(18, 0).atZone(VN).toInstant();
        Instant saleOpen = LocalDate.now(VN).minusDays(1).atTime(0, 0).atZone(VN).toInstant();
        Instant saleClose = d0.minusDays(1).atTime(0, 0).atZone(VN).toInstant();

        // Leg between port1 and port2 covering d0..d0+10
        UUID legVerId = createRouteLeg(fx.ops, fx.port1, fx.port2, fx.modelVerId, d0.minusDays(5), d0.plusDays(15));
        // Template 4D3N: Stop1 [0..2040m] (Day1 08:00 -> Day2 18:00), Stop2 [2220..4920m] (Day2 21:00 -> Day4 18:00)
        UUID tplId = createTemplate(fx.ops, 4);
        UUID tplVerId = create2StopTemplateVersion(fx.ops, tplId, 4, 3, fx.port1, fx.port2, legVerId, 2040, 2220, 4920);

        JsonNode cruise = expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "R01CR-" + suf()), Map.entry("title", "R01 CF-09 Voyage"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplId.toString()), Map.entry("templateVersionId", tplVerId.toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 201);
        UUID cruiseId = UUID.fromString(cruise.path("id").asText());
        UUID stop1Id = UUID.fromString(cruise.path("ports").get(0).path("id").asText());
        UUID stop2Id = UUID.fromString(cruise.path("ports").get(1).path("id").asText());
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", fx.cm, Map.of(
                "managerUserId", fx.asm.id().toString(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);

        // Supplier with long-term contract (>3 months) and rate covering ONLY Day 2 (d0+1)!
        UUID supId = createServiceSupplier(fx.asm, List.of("SHORE_ACTIVITY"));
        var supUser = actor("r01_sup_" + suf(), HumanRole.SUPPLIER, supId);
        UUID contractId = createApprovedContract(fx.asm, fx.fin, supId, d0.minusDays(5), d0.plusMonths(6));
        UUID shoreOff = createActiveSupplierOffering(supUser, "ONSHORE", "ACTIVITY", 20, fx.port1, fx.dest1);
        UUID day2Rate = createApprovedRate(supUser, fx.fin, supId, contractId, shoreOff, 400_000L, new BigDecimal("0.15000"),
                d0.plusDays(1), d0.plusDays(1)); // ONLY Day 2!

        expect("PUT", "/api/supplier/me/offerings/" + shoreOff + "/shore-terms", supUser, Map.of(
                "durationBasis", "COMPONENT_BASED", "outboundTransferMinutes", 30, "activityDurationMinutes", 90,
                "returnTransferMinutes", 30, "tourBufferMinutes", 15, "confirmedCapacity", 15,
                "availabilityWindows", List.of(Map.of(
                        "start", d0.plusDays(1).atTime(8, 0).atZone(VN).toInstant().toString(),
                        "end", d0.plusDays(1).atTime(17, 0).atZone(VN).toInstant().toString())),
                "effectiveFrom", d0.minusDays(1).toString(), "effectiveTo", d0.plusDays(10).toString(),
                "tripSpecificConfirmed", true), 200);

        // R01 Golden Test: Tour appears in eligible-activities as FEASIBLE with candidateRateId & placementId!
        JsonNode elig = expect("GET", "/api/cruises/" + cruiseId + "/stops/" + stop1Id + "/eligible-activities",
                fx.asm, null, 200);
        JsonNode found = null;
        for (JsonNode item : elig.path("activities")) {
            if (shoreOff.toString().equals(item.path("offeringId").asText())) {
                found = item;
                break;
            }
        }
        assertThat(found).isNotNull();
        assertThat(found.path("status").asText()).isEqualTo("FEASIBLE");
        assertThat(found.path("candidateRateId").asText()).isEqualTo(day2Rate.toString());
        assertThat(found.path("placementId").asText()).isNotBlank();
        assertThat(found.path("feasibleIntervalStart").asText()).isNotBlank();

        // Attach with SCHEDULED_WINDOWS and schedule on Day 2 (09:00..12:00 = 180m >= 165m)
        UUID coId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", fx.asm, Map.of(
                "offeringId", shoreOff.toString(), "placementId", found.path("placementId").asText(),
                "rateId", day2Rate.toString(), "coverageMode", "SCHEDULED_WINDOWS"), 201).path("id").asText());
        UUID tourWinId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", fx.asm, Map.of(
                "cruisePortId", stop1Id.toString(), "seq", 1,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(12, 0).atZone(VN).toInstant().toString(), "capacity", 10), 201).path("id").asText());

        // FE-F04: Commercial write role & assignment parity + phantom GET window detail check!
        var unassignedAsm = actor("f04_asm2_" + suf(), HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        // Assigned CM can also perform commercial planning mutation (authorizeCruiseCommercialWrite allows assigned CM + ASM)
        expect("PATCH", "/api/cruises/" + cruiseId + "/windows/" + tourWinId, fx.cm, Map.of("capacity", 9), 200);
        // Unassigned ASM, OPS and Finance are rejected 403!
        expect("PATCH", "/api/cruises/" + cruiseId + "/windows/" + tourWinId, unassignedAsm, Map.of("capacity", 8), 403);
        expect("PATCH", "/api/cruises/" + cruiseId + "/windows/" + tourWinId, fx.ops, Map.of("capacity", 8), 403);
        expect("PATCH", "/api/cruises/" + cruiseId + "/windows/" + tourWinId, fx.fin, Map.of("capacity", 8), 403);
        // R09.1: Phantom GET /api/cruises/{id}/windows/{windowId} does NOT exist (405 Method Not Allowed); FE uses GET /windows!
        expect("GET", "/api/cruises/" + cruiseId + "/windows/" + tourWinId, fx.cm, null, 405);
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/windows", fx.cm, null, 200).toString()).contains(tourWinId.toString());

        // R02 + FE-F02 Golden Test: Extend cruise returnAt by +1 day (d0+4) WITHOUT changing Day 2 tour -> NO false RATE_OUT_OF_RANGE!
        long rev = expect("GET", "/api/cruises/" + cruiseId, fx.cm, null, 200).path("revision").asLong();
        Instant extRet = d0.plusDays(4).atTime(18, 0).atZone(VN).toInstant();
        List<Map<String, Object>> extStops = List.of(
                Map.of("stopId", stop1Id.toString(), "seq", 1, "portId", fx.port1.toString(),
                        "arrivalAt", dep.toString(),
                        "earliestDisembarkAt", dep.plusSeconds(1800).toString(),
                        "allAboardDeadlineAt", d0.plusDays(1).atTime(17, 30).atZone(VN).toInstant().toString(),
                        "departureAt", d0.plusDays(1).atTime(18, 0).atZone(VN).toInstant().toString(),
                        "shipPortFeeVnd", 1_000_000L),
                Map.of("stopId", stop2Id.toString(), "seq", 2, "portId", fx.port2.toString(),
                        "arrivalAt", d0.plusDays(1).atTime(21, 0).atZone(VN).toInstant().toString(),
                        "earliestDisembarkAt", d0.plusDays(1).atTime(21, 30).atZone(VN).toInstant().toString(),
                        "allAboardDeadlineAt", extRet.minusSeconds(1800).toString(),
                        "departureAt", extRet.toString(),
                        "shipPortFeeVnd", 1_000_000L));
        List<Map<String, Object>> extLegs = List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", legVerId.toString()));
        JsonNode preview = expect("POST", "/api/cruises/" + cruiseId + "/itinerary/preview", fx.cm, Map.of(
                "revision", rev, "newDepartureAt", dep.toString(), "newReturnAt", extRet.toString(),
                "stops", extStops, "legs", extLegs), 200);
        assertThat(preview.path("overallStatus").asText()).isEqualTo("FEASIBLE");
        assertThat(preview.path("issues").toString()).doesNotContain("RATE_OUT_OF_RANGE");

        // FE-F02: Remap shore window to stop2 (wrong port: Cat Ba instead of Ha Long) -> BLOCKED with TOUR_LOCATION_MISMATCH!
        JsonNode badRemap = expect("POST", "/api/cruises/" + cruiseId + "/itinerary/preview", fx.cm, Map.of(
                "revision", rev, "newDepartureAt", dep.toString(), "newReturnAt", extRet.toString(),
                "stops", extStops, "legs", extLegs,
                "remapOfferingWindowToStopId", Map.of(tourWinId.toString(), stop2Id.toString())), 200);
        assertThat(badRemap.path("overallStatus").asText()).isEqualTo("BLOCKED");
        assertThat(badRemap.path("issues").toString()).contains("TOUR_LOCATION_MISMATCH");

        // FE-F02: Confirmed REMOVE of window produces REMOVED_BY_REQUEST and NO false ORPHANED/RATE blockers!
        JsonNode confirmedRemove = expect("POST", "/api/cruises/" + cruiseId + "/itinerary/preview", fx.cm, Map.of(
                "revision", rev, "newDepartureAt", dep.toString(), "newReturnAt", extRet.toString(),
                "stops", extStops, "legs", extLegs,
                "removeOfferingWindowIds", List.of(tourWinId.toString())), 200);
        assertThat(confirmedRemove.path("overallStatus").asText()).isEqualTo("FEASIBLE");
        assertThat(confirmedRemove.path("affectedEntities").toString()).contains("REMOVED_BY_REQUEST");
    }

    @Test
    void r03OfferingUpdateIntegrityAndMultiPackageReprice() {
        var fx = baseFixture();
        LocalDate d0 = LocalDate.now(VN).plusDays(110);
        Instant dep = d0.atTime(8, 0).atZone(VN).toInstant();
        Instant ret = d0.plusDays(2).atTime(18, 0).atZone(VN).toInstant();
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplateForPort(jdbc, fx.ops.id(), fx.port1);

        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "R03CR-" + suf()), Map.entry("title", "R03 Offering Integrity"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", LocalDate.now(VN).minusDays(1).atTime(0, 0).atZone(VN).toInstant().toString()),
                Map.entry("saleCloseAt", d0.minusDays(1).atTime(0, 0).atZone(VN).toInstant().toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 201).path("id").asText());
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", fx.cm, Map.of(
                "managerUserId", fx.asm.id().toString(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);

        UUID supId = createServiceSupplier(fx.asm, List.of("ONBOARD_SERVICE"));
        var supUser = actor("r03_sup_" + suf(), HumanRole.SUPPLIER, supId);
        UUID contractId = createApprovedContract(fx.asm, fx.fin, supId, d0.minusDays(5), d0.plusMonths(6));
        UUID off1 = createActiveSupplierOffering(supUser, "ONBOARD", "SERVICE", 20, null, null);
        UUID plArea1 = UUID.fromString(expect("POST", "/api/ships/" + fx.shipId + "/offering-placements", fx.asm, Map.of(
                "offeringId", off1.toString(), "modelVersionId", fx.modelVerId.toString(), "shipAreaId", fx.area1Id.toString()), 201).path("id").asText());
        UUID plArea2 = UUID.fromString(expect("POST", "/api/ships/" + fx.shipId + "/offering-placements", fx.asm, Map.of(
                "offeringId", off1.toString(), "modelVersionId", fx.modelVerId.toString(), "shipAreaId", fx.area2Id.toString()), 201).path("id").asText());

        // Disjoint non-overlapping rates (respecting V3 rate_guard):
        // Rate 1 covers Day 1 (500k); Rate 2 covers Day 2 (750k)
        UUID rate1 = createApprovedRate(supUser, fx.fin, supId, contractId, off1, 500_000L, new BigDecimal("0.20000"), d0, d0);
        UUID rate2 = createApprovedRate(supUser, fx.fin, supId, contractId, off1, 750_000L, new BigDecimal("0.20000"), d0.plusDays(1), d0.plusDays(1));

        UUID co1 = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", fx.asm, Map.of(
                "offeringId", off1.toString(), "placementId", plArea1.toString(),
                "rateId", rate1.toString(), "coverageMode", "SCHEDULED_WINDOWS"), 201).path("id").asText());
        UUID winDay1 = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co1 + "/windows", fx.asm, Map.of(
                "seq", 1, "startsAt", d0.atTime(10, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.atTime(12, 0).atZone(VN).toInstant().toString(), "capacity", 10), 201).path("id").asText());

        // Offering belongs to TWO packages!
        UUID pkgA = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/packages", fx.asm, Map.of(
                "code", "PKGA", "name", "Pkg A", "cruiseOfferingIds", List.of(co1.toString())), 201).path("id").asText());
        UUID pkgB = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/packages", fx.asm, Map.of(
                "code", "PKGB", "name", "Pkg B", "cruiseOfferingIds", List.of(co1.toString())), 201).path("id").asText());

        // 1. Update to rate2 (Day 2 only) while winDay1 (Day 1) still exists -> 409 CONFLICT with structured blocker, rolled back!
        JsonNode errRate = expect("PATCH", "/api/cruises/" + cruiseId + "/offerings/" + co1, fx.asm,
                Map.of("rateId", rate2.toString()), 409);
        assertThat(errRate.toString()).contains(winDay1.toString());
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/packages/" + pkgA, fx.cm, null, 200).path("unitPriceVnd").asLong()).isEqualTo(500_000L);

        // 2. Remove conflicting Day 1 window, then update to rate2 -> BOTH packages reprice to 750,000 atomically!
        expect("DELETE", "/api/cruises/" + cruiseId + "/windows/" + winDay1, fx.asm, null, 204);
        expect("PATCH", "/api/cruises/" + cruiseId + "/offerings/" + co1, fx.asm, Map.of("rateId", rate2.toString()), 200);
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/packages/" + pkgA, fx.cm, null, 200).path("unitPriceVnd").asLong()).isEqualTo(750_000L);
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/packages/" + pkgB, fx.cm, null, 200).path("unitPriceVnd").asLong()).isEqualTo(750_000L);

        // 3. Schedule Day 2 window & AREA maintenance on area2 overlapping Day 2 -> moving placement to area2 rejected 409!
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co1 + "/windows", fx.asm, Map.of(
                "seq", 1, "startsAt", d0.plusDays(1).atTime(10, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(12, 0).atZone(VN).toInstant().toString(), "capacity", 10), 201);
        expect("POST", "/api/ships/" + fx.shipId + "/maintenance-blocks", fx.sm, Map.of(
                "scopeType", "AREA", "shipAreaId", fx.area2Id.toString(),
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(13, 0).atZone(VN).toInstant().toString(),
                "reason", "Area 2 maintenance"), 201);
        JsonNode errArea = expect("PATCH", "/api/cruises/" + cruiseId + "/offerings/" + co1, fx.asm,
                Map.of("placementId", plArea2.toString()), 409);
        assertThat(errArea.toString()).contains("AREA_MAINTENANCE_CONFLICT");
    }

    @Test
    void r04TemplateVersionIntegrityAndMaterializationRollback() {
        var fx = baseFixture();
        LocalDate d0 = LocalDate.now(VN).plusDays(130);
        Instant dep = d0.atTime(8, 0).atZone(VN).toInstant();
        Instant ret = d0.plusDays(2).atTime(18, 0).atZone(VN).toInstant();
        Instant saleOpen = LocalDate.now(VN).minusDays(1).atTime(0, 0).atZone(VN).toInstant();
        Instant saleClose = d0.minusDays(1).atTime(0, 0).atZone(VN).toInstant();
        UUID legVerId = createRouteLeg(fx.ops, fx.port1, fx.port2, fx.modelVerId, d0.minusDays(5), d0.plusDays(15));

        UUID tplA = createTemplate(fx.ops, 3);
        UUID verA1 = create2StopTemplateVersion(fx.ops, tplA, 3, 2, fx.port1, fx.port2, legVerId, 2040, 2220, 3480);
        UUID tplB = createTemplate(fx.ops, 3);
        UUID verB1 = create2StopTemplateVersion(fx.ops, tplB, 3, 2, fx.port1, fx.port2, legVerId, 2040, 2220, 3480);

        // 1. Template A + Version of Template B -> 422 on both preview and create!
        expect("POST", "/api/cruise-templates/" + tplA + "/materialize-preview", fx.cm, Map.of(
                "templateVersionId", verB1.toString(), "shipId", fx.shipId.toString(),
                "departureAt", dep.toString(), "scopeCountry", "VN"), 422);
        expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "R04X-" + suf()), Map.entry("title", "Cross Tpl"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplA.toString()), Map.entry("templateVersionId", verB1.toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 422);

        // 2. Preview V1, then create V2 on tplA -> Create with V1 STILL binds V1 (does NOT switch to V2)!
        expect("POST", "/api/cruise-templates/" + tplA + "/materialize-preview", fx.cm, Map.of(
                "templateVersionId", verA1.toString(), "shipId", fx.shipId.toString(),
                "departureAt", dep.toString(), "scopeCountry", "VN"), 200);
        UUID verA2 = create2StopTemplateVersion(fx.ops, tplA, 3, 2, fx.port1, fx.port2, legVerId, 2040, 2220, 3480);
        assertThat(verA2).isNotEqualTo(verA1);

        // 3. returnAt mismatch on 2-stop template -> 422 + full rollback (0 cruise rows inserted)!
        String badCode = "R04RET-" + suf();
        expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", badCode), Map.entry("title", "Bad ReturnAt"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplA.toString()), Map.entry("templateVersionId", verA1.toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.plusSeconds(3600).toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 422);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise WHERE code = ?", Integer.class, badCode)).isZero();

        // 4. Create with V1 & exact returnAt succeeds and stays pinned to V1!
        JsonNode created = expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "R04OK-" + suf()), Map.entry("title", "Pinned V1"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplA.toString()), Map.entry("templateVersionId", verA1.toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 201);
        assertThat(created.path("templateVersionId").asText()).isEqualTo(verA1.toString());

        // 5. Ship maintenance block prevents creating another cruise overlapping maintenance (409)!
        expect("POST", "/api/ships/" + fx.shipId + "/maintenance-blocks", fx.sm, Map.of(
                "scopeType", "SHIP", "startsAt", dep.plusSeconds(86400 * 10L).toString(),
                "endsAt", dep.plusSeconds(86400 * 15L).toString(), "reason", "Dry dock"), 201);
        expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "R04MNT-" + suf()), Map.entry("title", "Maint Conflict"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplA.toString()), Map.entry("templateVersionId", verA1.toString()),
                Map.entry("departureAt", dep.plusSeconds(86400 * 11L).toString()),
                Map.entry("returnAt", ret.plusSeconds(86400 * 11L).toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 409);
    }

    @Test
    void r05ShoreTermsFullDurationAndExpiry() {
        var fx = baseFixture();
        LocalDate d0 = LocalDate.now(VN).plusDays(150);
        Instant dep = d0.atTime(8, 0).atZone(VN).toInstant();
        Instant ret = d0.plusDays(2).atTime(18, 0).atZone(VN).toInstant();
        UUID legVerId = createRouteLeg(fx.ops, fx.port1, fx.port2, fx.modelVerId, d0.minusDays(5), d0.plusDays(15));
        UUID tplId = createTemplate(fx.ops, 3);
        UUID tplVerId = create2StopTemplateVersion(fx.ops, tplId, 3, 2, fx.port1, fx.port2, legVerId, 2040, 2220, 3480);

        JsonNode cruise = expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "R05CR-" + suf()), Map.entry("title", "R05 Shore Terms"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplId.toString()), Map.entry("templateVersionId", tplVerId.toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", LocalDate.now(VN).minusDays(1).atTime(0, 0).atZone(VN).toInstant().toString()),
                Map.entry("saleCloseAt", d0.minusDays(1).atTime(0, 0).atZone(VN).toInstant().toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 201);
        UUID cruiseId = UUID.fromString(cruise.path("id").asText());
        UUID stop1Id = UUID.fromString(cruise.path("ports").get(0).path("id").asText());
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", fx.cm, Map.of(
                "managerUserId", fx.asm.id().toString(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);

        UUID supId = createServiceSupplier(fx.asm, List.of("SHORE_ACTIVITY"));
        var supUser = actor("r05_sup_" + suf(), HumanRole.SUPPLIER, supId);
        UUID contractId = createApprovedContract(fx.asm, fx.fin, supId, d0.minusDays(5), d0.plusMonths(6));
        UUID shoreOff = createActiveSupplierOffering(supUser, "ONSHORE", "ACTIVITY", 15, fx.port1, fx.dest1);
        UUID rateId = createApprovedRate(supUser, fx.fin, supId, contractId, shoreOff, 300_000L, new BigDecimal("0.15000"),
                d0.plusDays(1), d0.plusDays(1));
        UUID coId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", fx.asm, Map.of(
                "offeringId", shoreOff.toString(), "rateId", rateId.toString(), "coverageMode", "SCHEDULED_WINDOWS"), 201).path("id").asText());

        // Required duration: 30 + 90 + 30 + 15 = 165 minutes
        expect("PUT", "/api/supplier/me/offerings/" + shoreOff + "/shore-terms", supUser, Map.of(
                "durationBasis", "COMPONENT_BASED", "outboundTransferMinutes", 30, "activityDurationMinutes", 90,
                "returnTransferMinutes", 30, "tourBufferMinutes", 15, "confirmedCapacity", 15,
                "availabilityWindows", List.of(Map.of(
                        "start", d0.plusDays(1).atTime(8, 0).atZone(VN).toInstant().toString(),
                        "end", d0.plusDays(1).atTime(17, 0).atZone(VN).toInstant().toString())),
                "effectiveFrom", d0.minusDays(1).toString(), "effectiveTo", d0.plusDays(10).toString(),
                "tripSpecificConfirmed", true), 200);

        // 1. 60-minute window (< 165m required) -> REJECTED 422!
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", fx.asm, Map.of(
                "cruisePortId", stop1Id.toString(), "seq", 1,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(10, 0).atZone(VN).toInstant().toString(), "capacity", 10), 422);

        // 2. 165-minute window (09:00..11:45) -> ACCEPTED 201!
        UUID winOk = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", fx.asm, Map.of(
                "cruisePortId", stop1Id.toString(), "seq", 1,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(11, 45).atZone(VN).toInstant().toString(), "capacity", 10), 201).path("id").asText());
        expect("DELETE", "/api/cruises/" + cruiseId + "/windows/" + winOk, fx.asm, null, 204);

        // 3. Expired shore terms (effectiveTo = d0) -> REJECTED 422!
        expect("PUT", "/api/supplier/me/offerings/" + shoreOff + "/shore-terms", supUser, Map.of(
                "durationBasis", "COMPONENT_BASED", "outboundTransferMinutes", 30, "activityDurationMinutes", 90,
                "returnTransferMinutes", 30, "tourBufferMinutes", 15, "confirmedCapacity", 15,
                "availabilityWindows", List.of(Map.of(
                        "start", d0.plusDays(1).atTime(8, 0).atZone(VN).toInstant().toString(),
                        "end", d0.plusDays(1).atTime(17, 0).atZone(VN).toInstant().toString())),
                "effectiveFrom", d0.minusDays(5).toString(), "effectiveTo", d0.toString(),
                "tripSpecificConfirmed", true), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", fx.asm, Map.of(
                "cruisePortId", stop1Id.toString(), "seq", 2,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(11, 45).atZone(VN).toInstant().toString(), "capacity", 10), 422);
    }

    @Test
    void r06AggregateRevisionAndR08GoldenE2EWithSepayWebhook() {
        var fx = baseFixture();
        var otherCm = actor("r08_cm2_" + suf(), HumanRole.CRUISE_MANAGER, null);
        var passenger = actor("r08_pax_" + suf(), HumanRole.PASSENGER, null);

        LocalDate d0 = LocalDate.now(VN).plusDays(170);
        Instant dep = d0.atTime(8, 0).atZone(VN).toInstant();
        Instant ret = d0.plusDays(2).atTime(18, 0).atZone(VN).toInstant();
        Instant saleOpen = LocalDate.now(VN).minusDays(1).atTime(0, 0).atZone(VN).toInstant();
        Instant saleClose = d0.minusDays(1).atTime(0, 0).atZone(VN).toInstant();
        UUID legVerId = createRouteLeg(fx.ops, fx.port1, fx.port2, fx.modelVerId, d0.minusDays(5), d0.plusDays(15));
        UUID tplId = createTemplate(fx.ops, 3);
        UUID tplVerId = create2StopTemplateVersion(fx.ops, tplId, 3, 2, fx.port1, fx.port2, legVerId, 2040, 2220, 3480);

        JsonNode cruise = expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "R08CR-" + suf()), Map.entry("title", "R08 Golden E2E"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplId.toString()), Map.entry("templateVersionId", tplVerId.toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 201);
        UUID cruiseId = UUID.fromString(cruise.path("id").asText());
        UUID stop1Id = UUID.fromString(cruise.path("ports").get(0).path("id").asText());

        // Cross-cruise RBAC: unassigned CM gets 403
        expect("GET", "/api/cruises/" + cruiseId, otherCm, null, 403);

        // Assign ASM, cabin prices, crew teams
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", fx.cm, Map.of(
                "managerUserId", fx.asm.id().toString(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", fx.cm, Map.of(
                "cabinTypeId", fx.stdType.toString(), "roomPriceVnd", 3_000_000L), 200);
        assignCrewTeam(fx.asm, fx.fin, fx.cm, cruiseId, "SHIP_CREW", d0.minusDays(5), d0.plusMonths(6), 1_000_000L);
        assignCrewTeam(fx.asm, fx.fin, fx.cm, cruiseId, "HOUSEKEEPING_CREW", d0.minusDays(5), d0.plusMonths(6), 500_000L);

        // Snapshot CM revision BEFORE ASM edits program!
        long revBeforeAsm = expect("GET", "/api/cruises/" + cruiseId, fx.cm, null, 200).path("revision").asLong();

        // Separate ASM logs in, reads cruise, adds Day-2-only shore tour + package!
        assertThat(expect("GET", "/api/cruises/" + cruiseId, fx.asm, null, 200).path("id").asText()).isEqualTo(cruiseId.toString());
        UUID supId = createServiceSupplier(fx.asm, List.of("SHORE_ACTIVITY"));
        var supUser = actor("r08_sup_" + suf(), HumanRole.SUPPLIER, supId);
        UUID contractId = createApprovedContract(fx.asm, fx.fin, supId, d0.minusDays(5), d0.plusMonths(6));
        UUID shoreOff = createActiveSupplierOffering(supUser, "ONSHORE", "ACTIVITY", 15, fx.port1, fx.dest1);
        UUID rateId = createApprovedRate(supUser, fx.fin, supId, contractId, shoreOff, 500_000L, new BigDecimal("0.15000"),
                d0.plusDays(1), d0.plusDays(1));
        expect("PUT", "/api/supplier/me/offerings/" + shoreOff + "/shore-terms", supUser, Map.of(
                "durationBasis", "TOTAL_INCLUSIVE", "totalDurationMinutes", 120, "tourBufferMinutes", 15, "confirmedCapacity", 15,
                "availabilityWindows", List.of(Map.of(
                        "start", d0.plusDays(1).atTime(8, 0).atZone(VN).toInstant().toString(),
                        "end", d0.plusDays(1).atTime(17, 0).atZone(VN).toInstant().toString())),
                "effectiveFrom", d0.minusDays(1).toString(), "effectiveTo", d0.plusDays(10).toString(),
                "tripSpecificConfirmed", true), 200);
        UUID coId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", fx.asm, Map.of(
                "offeringId", shoreOff.toString(), "rateId", rateId.toString(), "coverageMode", "SCHEDULED_WINDOWS"), 201).path("id").asText());
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", fx.asm, Map.of(
                "cruisePortId", stop1Id.toString(), "seq", 1,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(11, 30).atZone(VN).toInstant().toString(), "capacity", 10), 201);
        UUID pkgId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/packages", fx.asm, Map.of(
                "code", "R08PKG", "name", "Golden Tour Pkg", "cruiseOfferingIds", List.of(coId.toString())), 201).path("id").asText());

        // R06: ASM mutations bumped cruise.revision -> CM submit with stale revBeforeAsm MUST fail 409!
        expect("POST", "/api/cruises/" + cruiseId + "/submit", fx.cm, Map.of("revision", revBeforeAsm), 409);

        // R06: Stale If-Match on cost create rejected 409; fresh If-Match succeeds 201!
        long freshRev = expect("GET", "/api/cruises/" + cruiseId, fx.cm, null, 200).path("revision").asLong();
        assertThat(freshRev).isGreaterThan(revBeforeAsm);
        expectWithHeaders("POST", "/api/cruises/" + cruiseId + "/costs", fx.cm, Map.of("If-Match", "\"" + revBeforeAsm + "\""),
                Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Stale", "estimatedVnd", 1_000_000L), 409);
        UUID costId = UUID.fromString(expectWithHeaders("POST", "/api/cruises/" + cruiseId + "/costs", fx.cm,
                Map.of("If-Match", "\"" + freshRev + "\""),
                Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Fresh Diesel", "estimatedVnd", 2_000_000L), 201)
                .path("id").asText());

        // CM submits -> OPS returns with reason -> CM fixes & resubmits -> OPS approves & opens sale
        long submitRev = expect("GET", "/api/cruises/" + cruiseId, fx.cm, null, 200).path("revision").asLong();
        JsonNode sub = expect("POST", "/api/cruises/" + cruiseId + "/submit", fx.cm, Map.of("revision", submitRev), 200);
        JsonNode retNode = expect("POST", "/api/cruises/" + cruiseId + "/reject", fx.ops,
                Map.of("revision", sub.path("revision").asLong(), "reason", "Adjust fuel cost"), 200);
        assertThat(retNode.path("latestReviewEvent").path("reason").asText()).isEqualTo("Adjust fuel cost");

        expect("PATCH", "/api/cruises/" + cruiseId + "/costs/" + costId, fx.cm, Map.of("estimatedVnd", 2_500_000L), 200);
        long rev2 = expect("GET", "/api/cruises/" + cruiseId, fx.cm, null, 200).path("revision").asLong();
        JsonNode sub2 = expect("POST", "/api/cruises/" + cruiseId + "/submit", fx.cm, Map.of("revision", rev2), 200);
        JsonNode appr = expect("POST", "/api/cruises/" + cruiseId + "/approve", fx.ops,
                Map.of("revision", sub2.path("revision").asLong(), "reason", "LGTM"), 200);
        assertThat(appr.path("status").asText()).isEqualTo("APPROVED");

        // Approved snapshot freeze: PATCH offering & DELETE cost rejected 409!
        expect("PATCH", "/api/cruises/" + cruiseId + "/offerings/" + coId, fx.asm, Map.of("coverageMode", "FULL_VOYAGE"), 409);
        expect("DELETE", "/api/cruises/" + cruiseId + "/costs/" + costId, fx.cm, null, 409);

        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", fx.ops,
                Map.of("revision", appr.path("revision").asLong()), 200);

        // Passenger creates booking (3,000,000 room + 500,000 pkg = 3,500,000) & SePay test webhook confirms!
        JsonNode cabins = expect("GET", "/api/cruises/" + cruiseId + "/cabins", fx.ops, null, 200);
        String cabinId = cabins.get(0).path("id").asText();
        JsonNode booking = expect("POST", "/api/bookings", passenger, Map.of(
                "cruiseId", cruiseId.toString(),
                "servicePackageId", pkgId.toString(),
                "rooms", List.of(Map.of(
                        "cruiseCabinId", cabinId,
                        "passengers", List.of(Map.of("fullName", "Le Thi R08", "dateOfBirth", "1994-03-20", "nationality", "VN"))))), 201);
        UUID bookingId = UUID.fromString(booking.path("id").asText());
        String payRef = booking.path("paymentReference").asText();
        assertThat(booking.path("totalAmountVnd").asLong()).isEqualTo(3_500_000L);

        long txId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        JsonNode wh = expectWithHeaders("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", txId, "accountNumber", SEPAY_ACCT, "content", "CASMS " + payRef,
                        "transferType", "in", "transferAmount", 3_500_000L, "referenceCode", "FT-R08-" + txId, "currency", "VND"), 200);
        assertThat(wh.path("processingStatus").asText()).isEqualTo("MATCHED_CONFIRMED");

        // Verify confirmed booking, immutable price snapshot & passenger entitlement!
        JsonNode confirmed = expect("GET", "/api/bookings/" + bookingId, passenger, null, 200);
        assertThat(confirmed.path("bookingStatus").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.path("totalAmountVnd").asLong()).isEqualTo(3_500_000L);
        int entitlements = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.passenger_entitlement WHERE booking_id = ?", Integer.class, bookingId);
        assertThat(entitlements).isGreaterThanOrEqualTo(1);
    }

    // --- Shared Helpers ---

    private record Actor(UUID id, String token) {}
    private record BaseFixture(Actor admin, Actor ops, Actor fin, Actor sm, Actor cm, Actor asm,
                               UUID modelVerId, UUID shipId, UUID area1Id, UUID area2Id, UUID stdType,
                               UUID port1, UUID port2, UUID dest1) {}

    private BaseFixture baseFixture() {
        var admin = actor("p31_adm_" + suf(), HumanRole.ADMIN, null);
        var ops = actor("p31_ops_" + suf(), HumanRole.OPERATIONS_MANAGER, null);
        var fin = actor("p31_fin_" + suf(), HumanRole.FINANCE_OFFICER, null);
        var sm = actor("p31_sm_" + suf(), HumanRole.SHIP_MANAGER, null);
        var cm = actor("p31_cm_" + suf(), HumanRole.CRUISE_MANAGER, null);
        var asm = actor("p31_asm_" + suf(), HumanRole.ACTIVITY_SERVICE_MANAGER, null);

        Map<String, Object> geom = Map.of(
                "worldMatrix", List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1),
                "boundsMin", List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                "boundsMax", List.of(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN));
        Map<String, Object> manifest = Map.ofEntries(
                Map.entry("schemaVersion", 1), Map.entry("manufacturer", "P031 Yards"),
                Map.entry("lengthMeters", 120), Map.entry("beamMeters", 24),
                Map.entry("grossTonnage", 15000), Map.entry("capacity", 80),
                Map.entry("coordinateSystem", "MODEL_LOCAL"), Map.entry("coordinateUnit", "METER"),
                Map.entry("modelUnitsPerMeter", 1),
                Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
                Map.entry("areas", List.of(
                        Map.of("code", "AREA-1", "deckCode", "D1", "name", "Lounge 1", "areaType", "SERVICE", "capacity", 20, "geometry", geom),
                        Map.of("code", "AREA-2", "deckCode", "D1", "name", "Lounge 2", "areaType", "SERVICE", "capacity", 20, "geometry", geom))),
                Map.entry("cabins", List.of()));
        UUID modelVerId = UUID.fromString(expect("POST", "/api/ship-models", admin, Map.of(
                "code", "P31M-" + suf(), "name", "P031 Model", "manifest", manifest), 201).path("version").path("id").asText());

        String shipCode = "P31SH-" + suf();
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", shipCode, "name", "P031 Vessel", "modelVersionId", modelVerId.toString(),
                "registrationNumber", shipCode, "registrationCountry", "VN", "operatingCapacity", 60,
                "maxSpeedKnots", 20.0, "maxSpeedSource", "MANUFACTURER_SPEC"), 201).path("id").asText());

        UUID area1Id = null, area2Id = null;
        for (JsonNode a : expect("GET", "/api/ships/" + shipId + "/areas", asm, null, 200).path("items")) {
            if ("AREA-1".equals(a.path("code").asText())) area1Id = UUID.fromString(a.path("id").asText());
            if ("AREA-2".equals(a.path("code").asText())) area2Id = UUID.fromString(a.path("id").asText());
        }

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "P31STD-" + suf(), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        for (int i = 1; i <= 4; i++) {
            expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                    "cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "C31-" + i), 201);
        }

        UUID port1 = UUID.fromString(expect("POST", "/api/ports", ops, Map.of(
                "code", "P31A-" + suf(), "name", "Ha Long", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + port1, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.950000"), "longitude", new BigDecimal("107.070000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Port Auth"), 200);
        UUID port2 = UUID.fromString(expect("POST", "/api/ports", ops, Map.of(
                "code", "P31B-" + suf(), "name", "Cat Ba", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + port2, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.720000"), "longitude", new BigDecimal("107.050000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Port Auth"), 200);
        UUID dest1 = UUID.fromString(expect("POST", "/api/ports/" + port1 + "/destinations", ops, Map.of(
                "code", "D31-" + suf(), "name", "Sung Sot", "details", "Cave"), 201).path("id").asText());

        return new BaseFixture(admin, ops, fin, sm, cm, asm, modelVerId, shipId, area1Id, area2Id, stdType, port1, port2, dest1);
    }

    private UUID createRouteLeg(Actor ops, UUID p1, UUID p2, UUID modelVerId, LocalDate from, LocalDate to) {
        return UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", p1.toString()), Map.entry("destinationPortId", p2.toString()),
                Map.entry("shipModelVersionId", modelVerId.toString()),
                Map.entry("confirmedTravelMinutes", 120), Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", new BigDecimal("18.5")),
                Map.entry("effectiveFrom", from.toString()), Map.entry("effectiveTo", to.toString()),
                Map.entry("sourceReference", "VN-CHART"), Map.entry("confirmedByExternal", "Bureau"),
                Map.entry("confirmedAt", Instant.now().toString())), 201).path("id").asText());
    }

    private UUID createTemplate(Actor ops, int days) {
        return UUID.fromString(expect("POST", "/api/cruise-templates", ops, Map.of(
                "code", "P31T-" + suf(), "name", "P031 Tpl", "durationDays", days), 201).path("id").asText());
    }

    private UUID create2StopTemplateVersion(Actor ops, UUID tplId, int days, int nights,
                                            UUID p1, UUID p2, UUID legVerId, int s1DepOff, int s2ArrOff, int s2DepOff) {
        return UUID.fromString(expect("POST", "/api/cruise-templates/" + tplId + "/versions", ops, Map.of(
                "durationDays", days, "durationNights", nights,
                "stops", List.of(
                        Map.of("seq", 1, "portId", p1.toString(), "arrivalOffsetMinutes", 0, "departureOffsetMinutes", s1DepOff,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30, "shipPortFeeVnd", 1_000_000L),
                        Map.of("seq", 2, "portId", p2.toString(), "arrivalOffsetMinutes", s2ArrOff, "departureOffsetMinutes", s2DepOff,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30, "shipPortFeeVnd", 1_000_000L)),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", legVerId.toString()))), 201)
                .path("id").asText());
    }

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

    private UUID createServiceSupplier(Actor asm, List<String> caps) {
        JsonNode sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "P31SUP-" + suf(), "name", "P031 Sup", "kind", "SERVICE_ACTIVITY"), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        long rev = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", caps, "revision", sup.path("revision").asLong()), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + id + "/activate", asm, Map.of("revision", rev), 200);
        return id;
    }

    private UUID createApprovedContract(Actor asm, Actor fin, UUID supId, LocalDate from, LocalDate to) {
        JsonNode c = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "P31K-" + suf(), "validFrom", from.toString(), "validTo", to.toString(),
                "signedOn", LocalDate.now(VN).toString(), "documentRef", "DOC-P31", "terms", "Standard"), 201);
        UUID cid = UUID.fromString(c.path("id").asText());
        long rev = expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/submit", asm,
                Map.of("revision", c.path("revision").asLong()), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/approve", fin, Map.of("revision", rev), 200);
        return cid;
    }

    private UUID createActiveSupplierOffering(Actor supUser, String locType, String kind, int cap, UUID portId, UUID destId) {
        UUID offId = UUID.fromString(expect("POST", "/api/supplier/me/offerings", supUser, Map.of(
                "code", "P31O-" + suf(), "name", "Off " + locType, "kind", kind,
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

    private void assignCrewTeam(Actor asm, Actor fin, Actor cm, UUID cruiseId,
                                String teamType, LocalDate from, LocalDate to, long dayRate) {
        JsonNode sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "P31CRW-" + suf(), "name", "Crew " + teamType, "kind", "CREW"), 201);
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
        return expectWithHeaders(method, path, actor, Map.of(), body, expectedStatus);
    }

    private JsonNode expectWithHeaders(String method, String path, Actor actor, Map<String, String> headers,
                                       Object body, int expectedStatus) {
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .header("Content-Type", "application/json");
            if (actor != null) req.header("Authorization", "Bearer " + actor.token());
            headers.forEach(req::header);
        if (headers.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
            HttpRequest.BodyPublisher pub = body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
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
