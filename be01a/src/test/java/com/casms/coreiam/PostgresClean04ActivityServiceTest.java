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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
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
 * CLEAN-04 Residual Activity, Service & Supplier Workspace Test Suite:
 * D01/D06 Concurrency & Precondition Headers, Commercial Isolation & SHIP_INCLUDED Lifecycle,
 * Offering Placement Lifecycle (V29), Trip-Specific Shore Confirmation (D04/V29),
 * and Supplier vs ASM Dashboard Parity.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresClean04ActivityServiceTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper json;

    private final HttpClient client = HttpClient.newHttpClient();
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Test
    void d01AndD06ConcurrentPlanningMutationsAndPreconditionHeaders() throws Exception {
        var fx = baseFixture();
        LocalDate d0 = LocalDate.now(VN).plusDays(80);
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplateForPort(jdbc, fx.ops.id(), fx.port1);

        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "C04CC-" + suf()), Map.entry("title", "C04 Concurrency"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", d0.atTime(8, 0).atZone(VN).toInstant().toString()),
                Map.entry("returnAt", d0.plusDays(2).atTime(18, 0).atZone(VN).toInstant().toString()),
                Map.entry("saleOpenAt", LocalDate.now(VN).minusDays(1).atTime(0, 0).atZone(VN).toInstant().toString()),
                Map.entry("saleCloseAt", d0.minusDays(1).atTime(0, 0).atZone(VN).toInstant().toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 201).path("id").asText());

        // D01: Verify X-Cruise-Revision & ETag headers returned on planning mutations + malformed/stale If-Match
        var res1 = send("POST", "/api/cruises/" + cruiseId + "/costs", fx.cm, Map.of(),
                Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Init Fuel", "estimatedVnd", 1_000_000L));
        assertThat(res1.statusCode()).isEqualTo(201);
        String revHeader = res1.headers().firstValue("X-Cruise-Revision").orElse("");
        assertThat(revHeader).isNotBlank();
        long revAfterCost = Long.parseLong(revHeader);
        assertThat(res1.headers().firstValue("ETag").orElse("")).isEqualTo("\"" + revAfterCost + "\"");

        // Malformed If-Match -> 400; Stale If-Match -> 409
        assertThat(send("POST", "/api/cruises/" + cruiseId + "/costs", fx.cm, Map.of("If-Match", "not-a-number"),
                Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Bad", "estimatedVnd", 100L)).statusCode()).isEqualTo(400);
        assertThat(send("POST", "/api/cruises/" + cruiseId + "/costs", fx.cm, Map.of("If-Match", "\"" + (revAfterCost - 1) + "\""),
                Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Stale", "estimatedVnd", 100L)).statusCode()).isEqualTo(409);

        // D06: True concurrency — two simultaneous HTTP writers sharing the exact same If-Match revision -> 1 wins (201), 1 fails (409)!
        CountDownLatch gate = new CountDownLatch(1);
        Map<String, String> sameIfMatch = Map.of("If-Match", "\"" + revAfterCost + "\"");
        CompletableFuture<Integer> w1 = CompletableFuture.supplyAsync(() -> {
            await(gate);
            return send("POST", "/api/cruises/" + cruiseId + "/costs", fx.cm, sameIfMatch,
                    Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Race 1", "estimatedVnd", 500_000L)).statusCode();
        });
        CompletableFuture<Integer> w2 = CompletableFuture.supplyAsync(() -> {
            await(gate);
            return send("POST", "/api/cruises/" + cruiseId + "/costs", fx.cm, sameIfMatch,
                    Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Race 2", "estimatedVnd", 600_000L)).statusCode();
        });
        gate.countDown();
        assertThat(List.of(w1.join(), w2.join())).containsExactlyInAnyOrder(201, 409);

        // D06: Concurrent ASM edit vs CM submit from same revision -> serialized cleanly (never both silently succeed on stale state)
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", fx.cm, Map.of(
                "managerUserId", fx.asm.id().toString(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);
        long revBeforeRace = expect("GET", "/api/cruises/" + cruiseId, fx.cm, null, 200).path("revision").asLong();
        CountDownLatch gate2 = new CountDownLatch(1);
        CompletableFuture<Integer> asmEdit = CompletableFuture.supplyAsync(() -> {
            await(gate2);
            return send("POST", "/api/cruises/" + cruiseId + "/costs", fx.cm, Map.of("If-Match", "\"" + revBeforeRace + "\""),
                    Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Concurrent Edit", "estimatedVnd", 200_000L)).statusCode();
        });
        CompletableFuture<Integer> cmSubmit = CompletableFuture.supplyAsync(() -> {
            await(gate2);
            return send("POST", "/api/cruises/" + cruiseId + "/submit", fx.cm, Map.of(),
                    Map.of("revision", revBeforeRace)).statusCode();
        });
        gate2.countDown();
        int editCode = asmEdit.join();
        int submitCode = cmSubmit.join();
        assertThat(editCode).isIn(201, 409);
        assertThat(submitCode).isIn(409, 422); // Either blocked by readiness (422) or stale revision (409)
    }

    @Test
    void clean0403And04CommercialIsolationAndShipIncludedLifecycle() {
        var fx = baseFixture();
        // Supplier A vs Supplier B tenant isolation
        UUID supA = createServiceSupplier(fx.asm, List.of("ONBOARD_SERVICE"));
        UUID supB = createServiceSupplier(fx.asm, List.of("ONBOARD_SERVICE"));
        var userA = actor("c04_sa_" + suf(), HumanRole.SUPPLIER, supA);
        var userB = actor("c04_sb_" + suf(), HumanRole.SUPPLIER, supB);
        UUID offA = createActiveSupplierOffering(userA, "ONBOARD", "SERVICE", 10, null, null);
        expect("GET", "/api/supplier/me/offerings/" + offA, userB, null, 404);
        expect("POST", "/api/supplier/me/offerings/" + offA + "/retire", userB, Map.of("revision", 1), 404);

        // CLEAN04-04: SHIP_INCLUDED full lifecycle including new GET /api/internal/ship-activities/{id} detail!
        JsonNode created = expect("POST", "/api/internal/ship-activities", fx.asm, Map.of(
                "code", "SHACT-" + suf(), "name", "Morning Tai Chi", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 15, "durationMinutes", 45, "requiresReservation", false), 201);
        UUID shipActId = UUID.fromString(created.path("id").asText());
        assertThat(expect("GET", "/api/internal/ship-activities/" + shipActId, fx.cm, null, 200)
                .path("source_type").asText()).isEqualTo("SHIP_INCLUDED");
        JsonNode edited = expect("PATCH", "/api/internal/ship-activities/" + shipActId, fx.asm, Map.of(
                "name", "Sunrise Tai Chi", "kind", "ACTIVITY", "locationType", "ONBOARD",
                "capacity", 16, "durationMinutes", 45, "requiresReservation", false,
                "revision", created.path("revision").asLong()), 200);
        JsonNode activated = expect("POST", "/api/internal/ship-activities/" + shipActId + "/activate", fx.asm,
                Map.of("revision", edited.path("revision").asLong()), 200);
        assertThat(activated.path("status").asText()).isEqualTo("ACTIVE");

        // Place on ACTIVITY_SPACE & attach to cruise without supplier or rate -> price = 0 VND!
        UUID plId = UUID.fromString(expect("POST", "/api/ships/" + fx.shipId + "/offering-placements", fx.asm, Map.of(
                "offeringId", shipActId.toString(), "modelVersionId", fx.modelVerId.toString(),
                "shipAreaId", fx.actAreaId.toString()), 201).path("id").asText());
        LocalDate d0 = LocalDate.now(VN).plusDays(95);
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplateForPort(jdbc, fx.ops.id(), fx.port1);
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "C04SI-" + suf()), Map.entry("title", "C04 Ship Included"),
                Map.entry("shipId", fx.shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", d0.atTime(8, 0).atZone(VN).toInstant().toString()),
                Map.entry("returnAt", d0.plusDays(2).atTime(18, 0).atZone(VN).toInstant().toString()),
                Map.entry("saleOpenAt", LocalDate.now(VN).minusDays(1).atTime(0, 0).atZone(VN).toInstant().toString()),
                Map.entry("saleCloseAt", d0.minusDays(1).atTime(0, 0).atZone(VN).toInstant().toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 8)), 201).path("id").asText());
        JsonNode co = expect("POST", "/api/cruises/" + cruiseId + "/offerings", fx.cm, Map.of(
                "offeringId", shipActId.toString(), "placementId", plId.toString()), 201);
        assertThat(co.path("sourceKind").asText()).isEqualTo("SHIP_INCLUDED");
        assertThat(co.path("pricePerPassengerVnd").asLong()).isZero();
        assertThat(co.path("supplierId").isNull()).isTrue();
    }

    @Test
    void clean0405OfferingPlacementLifecycleAndDependencies() {
        var fx = baseFixture();
        UUID supId = createServiceSupplier(fx.asm, List.of("ONBOARD_SERVICE"));
        var supUser = actor("c04_pl_" + suf(), HumanRole.SUPPLIER, supId);
        UUID offId = createActiveSupplierOffering(supUser, "ONBOARD", "SERVICE", 15, null, null);

        // 1. Create placement & verify duplicate active placement rejected (409)
        UUID plId = UUID.fromString(expect("POST", "/api/ships/" + fx.shipId + "/offering-placements", fx.asm, Map.of(
                "offeringId", offId.toString(), "modelVersionId", fx.modelVerId.toString(),
                "shipAreaId", fx.svcAreaId.toString(), "operatingConditions", "Initial"), 201).path("id").asText());
        expect("POST", "/api/ships/" + fx.shipId + "/offering-placements", fx.asm, Map.of(
                "offeringId", offId.toString(), "modelVersionId", fx.modelVerId.toString(),
                "shipAreaId", fx.svcAreaId.toString()), 409);

        // 2. Detail & PATCH operatingConditions (bumps revision 0 -> 1)
        JsonNode detail = expect("GET", "/api/ships/" + fx.shipId + "/offering-placements/" + plId, fx.sm, null, 200);
        assertThat(detail.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(detail.path("revision").asLong()).isZero();
        JsonNode updated = expect("PATCH", "/api/ships/" + fx.shipId + "/offering-placements/" + plId, fx.asm, Map.of(
                "operatingConditions", "Evening seating only", "revision", 0), 200);
        assertThat(updated.path("revision").asLong()).isEqualTo(1L);
        assertThat(updated.path("operatingConditions").asText()).isEqualTo("Evening seating only");
        // SHIP_MANAGER cannot mutate offering placement (ASM responsibility!)
        expect("PATCH", "/api/ships/" + fx.shipId + "/offering-placements/" + plId, fx.sm, Map.of(
                "operatingConditions", "Unauthorized", "revision", 1), 403);

        // 3. Retire placement -> status RETIRED, allowing a new ACTIVE replacement placement on the same area!
        JsonNode retired = expect("POST", "/api/ships/" + fx.shipId + "/offering-placements/" + plId + "/retire", fx.asm,
                Map.of("revision", 1), 200);
        assertThat(retired.path("status").asText()).isEqualTo("RETIRED");
        UUID replacementId = UUID.fromString(expect("POST", "/api/ships/" + fx.shipId + "/offering-placements", fx.asm, Map.of(
                "offeringId", offId.toString(), "modelVersionId", fx.modelVerId.toString(),
                "shipAreaId", fx.svcAreaId.toString(), "operatingConditions", "Replacement"), 201).path("id").asText());
        assertThat(replacementId).isNotEqualTo(plId);

        // 4. Delete unreferenced replacement placement -> 204!
        expect("DELETE", "/api/ships/" + fx.shipId + "/offering-placements/" + replacementId, fx.asm, null, 204);
    }

    @Test
    void clean0406TripSpecificShoreConfirmationD04() {
        var fx = baseFixture();
        LocalDate d0 = LocalDate.now(VN).plusDays(115);
        Instant dep = d0.atTime(8, 0).atZone(VN).toInstant();
        Instant ret = d0.plusDays(2).atTime(18, 0).atZone(VN).toInstant();
        UUID legVerId = createRouteLeg(fx.ops, fx.port1, fx.port2, fx.modelVerId, d0.minusDays(5), d0.plusDays(15));
        UUID tplId = UUID.fromString(expect("POST", "/api/cruise-templates", fx.ops, Map.of(
                "code", "C04T-" + suf(), "name", "C04 Tpl", "durationDays", 3), 201).path("id").asText());
        UUID tplVerId = UUID.fromString(expect("POST", "/api/cruise-templates/" + tplId + "/versions", fx.ops, Map.of(
                "durationDays", 3, "durationNights", 2,
                "stops", List.of(
                        Map.of("seq", 1, "portId", fx.port1.toString(), "arrivalOffsetMinutes", 0, "departureOffsetMinutes", 2040,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30, "shipPortFeeVnd", 1_000_000L),
                        Map.of("seq", 2, "portId", fx.port2.toString(), "arrivalOffsetMinutes", 2220, "departureOffsetMinutes", 3480,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30, "shipPortFeeVnd", 1_000_000L)),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", legVerId.toString()))), 201)
                .path("id").asText());

        JsonNode cruise = expect("POST", "/api/cruises", fx.cm, Map.ofEntries(
                Map.entry("code", "C04SH-" + suf()), Map.entry("title", "C04 Shore Confirm"),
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
        var supUser = actor("c04_sc_" + suf(), HumanRole.SUPPLIER, supId);
        UUID otherSup = createServiceSupplier(fx.asm, List.of("SHORE_ACTIVITY"));
        var otherSupUser = actor("c04_sc2_" + suf(), HumanRole.SUPPLIER, otherSup);
        UUID contractId = createApprovedContract(fx.asm, fx.fin, supId, d0.minusDays(5), d0.plusMonths(6));
        UUID shoreOff = createActiveSupplierOffering(supUser, "ONSHORE", "ACTIVITY", 15, fx.port1, fx.dest1);
        UUID rateId = createApprovedRate(supUser, fx.fin, supId, contractId, shoreOff, 350_000L, new BigDecimal("0.15000"),
                d0.plusDays(1), d0.plusDays(1));

        // Terms with EMPTY availabilityWindows & tripSpecificConfirmed = false!
        expect("PUT", "/api/supplier/me/offerings/" + shoreOff + "/shore-terms", supUser, Map.of(
                "durationBasis", "TOTAL_INCLUSIVE", "totalDurationMinutes", 120, "tourBufferMinutes", 15,
                "confirmedCapacity", 15, "availabilityWindows", List.of(), "tripSpecificConfirmed", false), 200);
        UUID coId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", fx.asm, Map.of(
                "offeringId", shoreOff.toString(), "rateId", rateId.toString(), "coverageMode", "SCHEDULED_WINDOWS"), 201).path("id").asText());

        // 1. Without trip confirmation -> rejected 422!
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", fx.asm, Map.of(
                "cruisePortId", stop1Id.toString(), "seq", 1,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(11, 30).atZone(VN).toInstant().toString(), "capacity", 10), 422);

        // 2. Other supplier cannot confirm Supplier A's offering (403)!
        expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", otherSupUser, Map.of(
                "cruisePortId", stop1Id.toString(), "offeringId", shoreOff.toString(),
                "confirmedStartsAt", d0.plusDays(1).atTime(8, 30).atZone(VN).toInstant().toString(),
                "confirmedEndsAt", d0.plusDays(1).atTime(12, 0).atZone(VN).toInstant().toString(),
                "confirmedCapacity", 12, "sourceReference", "FORGED"), 403);

        // 3. Owning supplier creates trip-specific confirmation for [08:30..12:00], cap 12 -> window inside succeeds (201), outside fails (422)!
        expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", supUser, Map.of(
                "cruisePortId", stop1Id.toString(), "offeringId", shoreOff.toString(),
                "confirmedStartsAt", d0.plusDays(1).atTime(8, 30).atZone(VN).toInstant().toString(),
                "confirmedEndsAt", d0.plusDays(1).atTime(12, 0).atZone(VN).toInstant().toString(),
                "confirmedCapacity", 12, "sourceReference", "EMAIL-CONF-01"), 201);
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/shore-confirmations", fx.asm, null, 200).size()).isEqualTo(1);

        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", fx.asm, Map.of(
                "cruisePortId", stop1Id.toString(), "seq", 1,
                "startsAt", d0.plusDays(1).atTime(9, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(11, 30).atZone(VN).toInstant().toString(), "capacity", 10), 201);
        // Outside confirmed interval [08:30..12:00] -> rejected 422!
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", fx.asm, Map.of(
                "cruisePortId", stop1Id.toString(), "seq", 2,
                "startsAt", d0.plusDays(1).atTime(13, 0).atZone(VN).toInstant().toString(),
                "endsAt", d0.plusDays(1).atTime(15, 30).atZone(VN).toInstant().toString(), "capacity", 10), 422);
    }

    @Test
    void clean0407And08SupplierAndAsmDashboardsParity() {
        var fx = baseFixture();
        UUID supId = createServiceSupplier(fx.asm, List.of("ONBOARD_SERVICE"));
        var supUser = actor("c04_db_" + suf(), HumanRole.SUPPLIER, supId);
        createActiveSupplierOffering(supUser, "ONBOARD", "SERVICE", 15, null, null);

        // Supplier own dashboard & analytics vs ASM drill-down parity
        JsonNode ownBasic = expect("GET", "/api/supplier/me/dashboard", supUser, null, 200);
        assertThat(ownBasic.path("offeringCount").asLong()).isEqualTo(1L);
        JsonNode ownAnalytics = expect("GET", "/api/supplier/me/analytics", supUser, null, 200);
        JsonNode asmDrilldown = expect("GET", "/api/internal/suppliers/" + supId + "/dashboard", fx.asm, null, 200);
        assertThat(asmDrilldown.path("supplierId").asText()).isEqualTo(ownAnalytics.path("supplierId").asText());
        assertThat(asmDrilldown.path("activeOfferings").asLong()).isEqualTo(ownAnalytics.path("activeOfferings").asLong());
        assertThat(asmDrilldown.path("commercialGrossVnd").asLong()).isEqualTo(ownAnalytics.path("commercialGrossVnd").asLong());
        assertThat(asmDrilldown.path("utilizationPercent").isNull()).isTrue(); // Zero denominator -> null!

        // RBAC: ASM can read aggregate; SUPPLIER & ADMIN cannot read ASM aggregate dashboard (403)!
        expect("GET", "/api/internal/supplier-dashboards", fx.asm, null, 200);
        expect("GET", "/api/internal/supplier-dashboards", supUser, null, 403);
        expect("GET", "/api/internal/supplier-dashboards", fx.admin, null, 403);
    }

    // --- Helpers ---

    private record Actor(UUID id, String token) {}
    private record BaseFixture(Actor admin, Actor ops, Actor fin, Actor sm, Actor cm, Actor asm,
                               UUID modelVerId, UUID shipId, UUID svcAreaId, UUID actAreaId,
                               UUID port1, UUID port2, UUID dest1) {}

    private BaseFixture baseFixture() {
        var admin = actor("c04_adm_" + suf(), HumanRole.ADMIN, null);
        var ops = actor("c04_ops_" + suf(), HumanRole.OPERATIONS_MANAGER, null);
        var fin = actor("c04_fin_" + suf(), HumanRole.FINANCE_OFFICER, null);
        var sm = actor("c04_sm_" + suf(), HumanRole.SHIP_MANAGER, null);
        var cm = actor("c04_cm_" + suf(), HumanRole.CRUISE_MANAGER, null);
        var asm = actor("c04_asm_" + suf(), HumanRole.ACTIVITY_SERVICE_MANAGER, null);

        Map<String, Object> geom = Map.of(
                "worldMatrix", List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1),
                "boundsMin", List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                "boundsMax", List.of(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN));
        Map<String, Object> manifest = Map.ofEntries(
                Map.entry("schemaVersion", 1), Map.entry("manufacturer", "C04 Yards"),
                Map.entry("lengthMeters", 120), Map.entry("beamMeters", 24),
                Map.entry("grossTonnage", 15000), Map.entry("capacity", 80),
                Map.entry("coordinateSystem", "MODEL_LOCAL"), Map.entry("coordinateUnit", "METER"),
                Map.entry("modelUnitsPerMeter", 1),
                Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
                Map.entry("areas", List.of(
                        Map.of("code", "SVC-1", "deckCode", "D1", "name", "Service Lounge", "areaType", "SERVICE", "capacity", 20, "geometry", geom),
                        Map.of("code", "ACT-1", "deckCode", "D1", "name", "Sun Deck", "areaType", "ACTIVITY_SPACE", "capacity", 30, "geometry", geom))),
                Map.entry("cabins", List.of()));
        UUID modelVerId = UUID.fromString(expect("POST", "/api/ship-models", admin, Map.of(
                "code", "C04M-" + suf(), "name", "C04 Model", "manifest", manifest), 201).path("version").path("id").asText());

        String shipCode = "C04SH-" + suf();
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", shipCode, "name", "C04 Vessel", "modelVersionId", modelVerId.toString(),
                "registrationNumber", shipCode, "registrationCountry", "VN", "operatingCapacity", 60,
                "maxSpeedKnots", 20.0, "maxSpeedSource", "MANUFACTURER_SPEC"), 201).path("id").asText());

        UUID svcAreaId = null, actAreaId = null;
        for (JsonNode a : expect("GET", "/api/ships/" + shipId + "/areas", asm, null, 200).path("items")) {
            if ("SVC-1".equals(a.path("code").asText())) svcAreaId = UUID.fromString(a.path("id").asText());
            if ("ACT-1".equals(a.path("code").asText())) actAreaId = UUID.fromString(a.path("id").asText());
        }

        UUID port1 = UUID.fromString(expect("POST", "/api/ports", ops, Map.of(
                "code", "C04A-" + suf(), "name", "Ha Long", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + port1, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.950000"), "longitude", new BigDecimal("107.070000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Port Auth"), 200);
        UUID port2 = UUID.fromString(expect("POST", "/api/ports", ops, Map.of(
                "code", "C04B-" + suf(), "name", "Cat Ba", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + port2, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.720000"), "longitude", new BigDecimal("107.050000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Port Auth"), 200);
        UUID dest1 = UUID.fromString(expect("POST", "/api/ports/" + port1 + "/destinations", ops, Map.of(
                "code", "C04D-" + suf(), "name", "Sung Sot", "details", "Cave"), 201).path("id").asText());

        return new BaseFixture(admin, ops, fin, sm, cm, asm, modelVerId, shipId, svcAreaId, actAreaId, port1, port2, dest1);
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
                "code", "C04SUP-" + suf(), "name", "C04 Sup", "kind", "SERVICE_ACTIVITY"), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        long rev = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", caps, "revision", sup.path("revision").asLong()), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + id + "/activate", asm, Map.of("revision", rev), 200);
        return id;
    }

    private UUID createApprovedContract(Actor asm, Actor fin, UUID supId, LocalDate from, LocalDate to) {
        JsonNode c = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "C04K-" + suf(), "validFrom", from.toString(), "validTo", to.toString(),
                "signedOn", LocalDate.now(VN).toString(), "documentRef", "DOC-C04", "terms", "Standard"), 201);
        UUID cid = UUID.fromString(c.path("id").asText());
        long rev = expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/submit", asm,
                Map.of("revision", c.path("revision").asLong()), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/approve", fin, Map.of("revision", rev), 200);
        return cid;
    }

    private UUID createActiveSupplierOffering(Actor supUser, String locType, String kind, int cap, UUID portId, UUID destId) {
        UUID offId = UUID.fromString(expect("POST", "/api/supplier/me/offerings", supUser, Map.of(
                "code", "C04O-" + suf(), "name", "Off " + locType, "kind", kind,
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

    private HttpResponse<String> send(String method, String path, Actor actor, Map<String, String> headers, Object body) {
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
            return client.send(req.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) {
        try {
            HttpResponse<String> res = send(method, path, actor, Map.of(), body);
            assertThat(res.statusCode()).as("%s %s -> %s", method, path, res.body()).isEqualTo(expectedStatus);
            if (res.body() == null || res.body().isBlank()) return json.createObjectNode();
            return json.readTree(res.body());
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private static void await(CountDownLatch latch) {
        try { latch.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private String suf() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
