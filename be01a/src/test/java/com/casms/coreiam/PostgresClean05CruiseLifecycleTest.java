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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresClean05CruiseLifecycleTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired ObjectMapper json;
    @Autowired CoreTokens tokens;
    private final HttpClient http = HttpClient.newHttpClient();
    private final org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder =
            new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder();

    private record Actor(UUID id, String role, String token, UUID supplierId) {}
    private record ShipFixture(UUID shipId, UUID modelVersionId, UUID cabinTypeId, UUID cabinId, Actor shipManager) {}

    private static String suf() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    private Actor seedUser(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String u = "c05_" + role.toLowerCase() + "_" + id.toString().substring(0, 6);
        String pw = "Pass1234!";
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, status, role)
                    VALUES (?, ?, ?, 'ACTIVE', ?)
                    """, id, u, encoder.encode(pw), role);
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        JsonNode login = expect("POST", "/api/auth/login", null, Map.of("username", u, "password", pw), Map.of(), 200);
        return new Actor(id, role, login.path("accessToken").asText(), supplierId);
    }

    private HttpResponse<String> raw(String method, String path, Actor actor, Object body, Map<String, String> headers) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null) req.header("Authorization", "Bearer " + actor.token());
        headers.forEach(req::header);
        HttpRequest.BodyPublisher pub = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        return http.send(req.method(method, pub).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, Map<String, String> headers, int expected) throws Exception {
        var r = raw(method, path, actor, body, headers);
        assertThat(r.statusCode()).withFailMessage("%s %s -> %d: %s", method, path, r.statusCode(), r.body()).isEqualTo(expected);
        return r.body() == null || r.body().isBlank() ? json.createObjectNode() : json.readTree(r.body());
    }

    private UUID createCabinType(Actor admin, int minOcc, int maxOcc) throws Exception {
        String s = suf();
        return UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "CT" + s, "name", "Cabin " + s, "minOccupancy", minOcc, "maxOccupancy", maxOcc
        ), Map.of(), 201).path("id").asText());
    }

    private ShipFixture createShip(Actor admin, Actor sm, int operatingCap, UUID cabinTypeId) throws Exception {
        String s = suf();
        Map<String, Object> geom = Map.of(
                "worldMatrix", List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1),
                "boundsMin", List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                "boundsMax", List.of(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN));
        Map<String, Object> manifest = Map.ofEntries(
                Map.entry("schemaVersion", 1),
                Map.entry("manufacturer", "C05 Yards"),
                Map.entry("lengthMeters", 120),
                Map.entry("beamMeters", 24),
                Map.entry("grossTonnage", 15000),
                Map.entry("capacity", 80),
                Map.entry("coordinateSystem", "MODEL_LOCAL"),
                Map.entry("coordinateUnit", "METER"),
                Map.entry("modelUnitsPerMeter", 1),
                Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
                Map.entry("areas", List.of(
                        Map.of("code", "SVC-1", "deckCode", "D1", "name", "Lounge", "areaType", "SERVICE", "capacity", 20, "geometry", geom),
                        Map.of("code", "ACT-1", "deckCode", "D1", "name", "Deck", "areaType", "ACTIVITY_SPACE", "capacity", 30, "geometry", geom))),
                Map.entry("cabins", List.of()));
        UUID mvId = UUID.fromString(expect("POST", "/api/ship-models", admin, Map.of(
                "code", "C05M-" + s, "name", "C05 Model " + s, "manifest", manifest
        ), Map.of(), 201).path("version").path("id").asText());

        String shipCode = "C05S-" + s;
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", shipCode, "name", "C05 Vessel " + s, "modelVersionId", mvId.toString(),
                "registrationNumber", shipCode, "registrationCountry", "VN", "operatingCapacity", operatingCap
        ), Map.of(), 201).path("id").asText());

        UUID cabinId = UUID.fromString(expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                "cabinTypeId", cabinTypeId.toString(), "deckCode", "D1", "code", "C101-" + s
        ), Map.of(), 201).path("id").asText());
        return new ShipFixture(shipId, mvId, cabinTypeId, cabinId, sm);
    }

    private JsonNode createCruise(Actor cm, ShipFixture ship, P03TestTemplateHelper.TemplateRef tpl, Instant dep, Instant ret) throws Exception {
        String code = "C05-" + suf();
        return expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code),
                Map.entry("title", "Cruise " + code),
                Map.entry("shipId", ship.shipId().toString()),
                Map.entry("templateId", tpl.templateId().toString()),
                Map.entry("templateVersionId", tpl.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()),
                Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", dep.minus(10, ChronoUnit.DAYS).toString()),
                Map.entry("saleCloseAt", dep.minus(1, ChronoUnit.DAYS).toString()),
                Map.entry("scopeCountry", "VN"),
                Map.entry("maxPassengers", 2)
        ), Map.of(), 201);
    }

    private UUID createActiveSupplier(Actor asm, String kind, List<String> caps) throws Exception {
        JsonNode sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "C05SUP-" + suf(), "name", "C05 Sup", "kind", kind), Map.of(), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        long rev = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", caps, "revision", sup.path("revision").asLong()), Map.of(), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + id + "/activate", asm, Map.of("revision", rev), Map.of(), 200);
        return id;
    }

    private UUID createApprovedContract(Actor asm, Actor fin, UUID supId, LocalDate from, LocalDate to) throws Exception {
        JsonNode c = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "C05K-" + suf(), "validFrom", from.toString(), "validTo", to.toString(),
                "signedOn", LocalDate.now(VN).toString(), "documentRef", "DOC-C05", "terms", "Standard"), Map.of(), 201);
        UUID cid = UUID.fromString(c.path("id").asText());
        long rev = expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/submit", asm,
                Map.of("revision", c.path("revision").asLong()), Map.of(), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/approve", fin,
                Map.of("revision", rev), Map.of(), 200);
        return cid;
    }

    @Test
    void f01AndF02MandatoryPreconditionAndRevisionIntegrity() throws Exception {
        Actor admin = seedUser("ADMIN", null);
        Actor ops = seedUser("OPERATIONS_MANAGER", null);
        Actor sm = seedUser("SHIP_MANAGER", null);
        Actor cm = seedUser("CRUISE_MANAGER", null);
        Actor otherCm = seedUser("CRUISE_MANAGER", null);
        UUID ctId = createCabinType(admin, 1, 4);
        ShipFixture ship = createShip(admin, sm, 20, ctId);
        var tpl = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        Instant dep = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(4, ChronoUnit.HOURS);

        JsonNode created = createCruise(cm, ship, tpl, dep, ret);
        UUID cruiseId = UUID.fromString(created.get("id").asText());
        long rev = created.get("revision").asLong();

        // 1. Missing If-Match -> 428 PRECONDITION_REQUIRED, NO revision header leaked
        var missing = raw("PATCH", "/api/cruises/" + cruiseId, cm, Map.of("title", "No Precondition"), Map.of());
        assertThat(missing.statusCode()).isEqualTo(428);
        assertThat(missing.headers().firstValue("X-Cruise-Revision")).isEmpty();
        assertThat(missing.headers().firstValue("ETag")).isEmpty();

        // 2. Malformed If-Match -> 400 BAD_REQUEST, NO revision header leaked
        var malformed = raw("PATCH", "/api/cruises/" + cruiseId, cm, Map.of("title", "Bad Rev"),
                Map.of("If-Match", "\"not-a-number\""));
        assertThat(malformed.statusCode()).isEqualTo(400);
        assertThat(malformed.headers().firstValue("X-Cruise-Revision")).isEmpty();

        // 3. Stale If-Match -> 409 CONFLICT, NO revision header leaked
        var stale = raw("PATCH", "/api/cruises/" + cruiseId, cm, Map.of("title", "Stale Rev"),
                Map.of("If-Match", "\"" + (rev + 99) + "\""));
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(stale.headers().firstValue("X-Cruise-Revision")).isEmpty();

        // 4. Unauthorized actor -> 403 FORBIDDEN, NO revision header leaked
        var unauth = raw("PATCH", "/api/cruises/" + cruiseId, otherCm, Map.of("title", "Hack"),
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(unauth.statusCode()).isEqualTo(403);
        assertThat(unauth.headers().firstValue("X-Cruise-Revision")).isEmpty();
        assertThat(unauth.headers().firstValue("ETag")).isEmpty();

        // 5. Read-only POST /economics -> 200 OK, does NOT emit mutated X-Cruise-Revision
        var econ = raw("POST", "/api/cruises/" + cruiseId + "/economics", cm, Map.of(), Map.of());
        assertThat(econ.statusCode()).isEqualTo(200);
        assertThat(econ.headers().firstValue("X-Cruise-Revision")).isEmpty();

        // 6. Valid If-Match -> 200 OK with X-Cruise-Revision & ETag matching response body
        var okPatch = raw("PATCH", "/api/cruises/" + cruiseId, cm, Map.of("title", "Updated Title"),
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(okPatch.statusCode()).isEqualTo(200);
        long rev2 = json.readTree(okPatch.body()).get("revision").asLong();
        assertThat(rev2).isGreaterThan(rev);
        assertThat(okPatch.headers().firstValue("X-Cruise-Revision")).contains(String.valueOf(rev2));
        assertThat(okPatch.headers().firstValue("ETag")).contains("\"" + rev2 + "\"");

        // 7. Set cabin price then DELETE (204 No Content) -> 204 MUST emit X-Cruise-Revision & ETag
        var putPrice = raw("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", ctId.toString(), "roomPriceVnd", 3500000L),
                Map.of("If-Match", "\"" + rev2 + "\""));
        assertThat(putPrice.statusCode()).isEqualTo(200);
        long rev3 = Long.parseLong(putPrice.headers().firstValue("X-Cruise-Revision").orElseThrow());
        assertThat(rev3).isGreaterThan(rev2);

        var delPrice = raw("DELETE", "/api/cruises/" + cruiseId + "/cabin-prices/" + ctId, cm, null,
                Map.of("If-Match", "\"" + rev3 + "\""));
        assertThat(delPrice.statusCode()).isEqualTo(204);
        long rev4 = Long.parseLong(delPrice.headers().firstValue("X-Cruise-Revision").orElseThrow());
        assertThat(rev4).isGreaterThan(rev3);
        assertThat(delPrice.headers().firstValue("ETag")).contains("\"" + rev4 + "\"");

        // 8. CORS preflight exposes X-Cruise-Revision & ETag and permits If-Match
        var corsReq = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/cruises/" + cruiseId))
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "PATCH")
                .header("Access-Control-Request-Headers", "Authorization, Content-Type, If-Match")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();
        var corsResp = http.send(corsReq, HttpResponse.BodyHandlers.ofString());
        assertThat(corsResp.statusCode()).isEqualTo(200);
        assertThat(corsResp.headers().firstValue("Access-Control-Expose-Headers").orElse(""))
                .contains("X-Cruise-Revision").contains("ETag");
    }

    @Test
    void f03F04F05UnifiedShoreEligibilityAndConfirmationLifecycle() throws Exception {
        Actor admin = seedUser("ADMIN", null);
        Actor ops = seedUser("OPERATIONS_MANAGER", null);
        Actor fin = seedUser("FINANCE_OFFICER", null);
        Actor sm = seedUser("SHIP_MANAGER", null);
        Actor cm = seedUser("CRUISE_MANAGER", null);
        Actor asm = seedUser("ACTIVITY_SERVICE_MANAGER", null);

        UUID supId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("SHORE_ACTIVITY"));
        UUID otherSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("SHORE_ACTIVITY"));
        Actor supActor = seedUser("SUPPLIER", supId);
        Actor otherSupActor = seedUser("SUPPLIER", otherSupId);

        UUID ctId = createCabinType(admin, 1, 4);
        ShipFixture ship = createShip(admin, sm, 20, ctId);
        var tpl = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        Instant dep = Instant.now().plus(35, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(4, ChronoUnit.HOURS);

        JsonNode created = createCruise(cm, ship, tpl, dep, ret);
        UUID cruiseId = UUID.fromString(created.get("id").asText());
        long rev = created.get("revision").asLong();

        // Assign ASM
        var asmRes = raw("PUT", "/api/cruises/" + cruiseId + "/manager", cm,
                Map.of("managerUserId", asm.id().toString(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"),
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(asmRes.statusCode()).isEqualTo(200);
        rev = Long.parseLong(asmRes.headers().firstValue("X-Cruise-Revision").orElseThrow());

        UUID stopId = jdbc.queryForObject("SELECT id FROM casms_core.cruise_port WHERE cruise_id = ? LIMIT 1", UUID.class, cruiseId);
        UUID destId = UUID.fromString(expect("POST", "/api/ports/" + tpl.portId() + "/destinations", ops, Map.of(
                "code", "C05D-" + suf(), "name", "Dest Shore", "details", "Bay"), Map.of(), 201).path("id").asText());

        // Create ONSHORE ACTIVITY offering via supplier API
        JsonNode offNode = expect("POST", "/api/supplier/me/offerings", supActor, Map.of(
                "code", "SHORE-" + suf(), "name", "Shore Tour", "kind", "ACTIVITY",
                "locationType", "ONSHORE", "capacity", 20, "durationMinutes", 60, "requiresReservation", true
        ), Map.of(), 201);
        UUID offId = UUID.fromString(offNode.path("id").asText());
        UUID plId = UUID.fromString(expect("PUT", "/api/supplier/me/offerings/" + offId + "/shore-location", supActor, Map.of(
                "portId", tpl.portId().toString(), "destinationId", destId.toString(), "operatingConditions", "Weather ok"
        ), Map.of(), 200).path("id").asText());
        expect("POST", "/api/supplier/me/offerings/" + offId + "/activate", supActor,
                Map.of("revision", offNode.path("revision").asLong()), Map.of(), 200);

        LocalDate dFrom = dep.atZone(VN).toLocalDate().minusDays(2);
        LocalDate dTo = dep.atZone(VN).toLocalDate().plusMonths(3);
        UUID contractId = createApprovedContract(asm, fin, supId, dFrom, dTo);
        JsonNode rateNode = expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", supActor, Map.of(
                "offeringId", offId.toString(), "priceVnd", 1200000L, "commissionRate", new BigDecimal("0.15000"),
                "effectiveFrom", dFrom.toString(), "effectiveTo", dTo.toString()
        ), Map.of(), 201);
        UUID rateId = UUID.fromString(rateNode.path("id").asText());
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + contractId + "/rates/" + rateId + "/approve",
                fin, Map.of("revision", rateNode.path("revision").asLong()), Map.of(), 200);

        // Legacy trip_specific_confirmed = TRUE with EMPTY availability_windows_json — MUST NOT bypass!
        expect("PUT", "/api/supplier/me/offerings/" + offId + "/shore-terms", supActor, Map.of(
                "durationBasis", "TOTAL_INCLUSIVE", "totalDurationMinutes", 60, "tourBufferMinutes", 0,
                "availabilityWindows", List.of(), "tripSpecificConfirmed", true, "confirmedCapacity", 15
        ), Map.of(), 200);

        // Attach offering to cruise
        var addOff = raw("POST", "/api/cruises/" + cruiseId + "/offerings", asm, Map.of(
                "offeringId", offId.toString(), "placementId", plId.toString(),
                "rateId", rateId.toString(), "coverageMode", "SCHEDULED_WINDOWS"
        ), Map.of("If-Match", "\"" + rev + "\""));
        assertThat(addOff.statusCode()).withFailMessage(addOff.body()).isEqualTo(201);
        UUID coId = UUID.fromString(json.readTree(addOff.body()).get("id").asText());
        rev = Long.parseLong(addOff.headers().firstValue("X-Cruise-Revision").orElseThrow());

        Instant winStart = dep.plus(45, ChronoUnit.MINUTES);
        Instant winEnd = dep.plus(135, ChronoUnit.MINUTES);

        // F03: Discovery MUST return UNKNOWN (not FEASIBLE), and window creation MUST fail (422)
        var discBefore = raw("GET", "/api/cruises/" + cruiseId + "/stops/" + stopId + "/eligible-activities", asm, null, Map.of());
        assertThat(discBefore.statusCode()).isEqualTo(200);
        JsonNode itemBefore = findByOfferingId(json.readTree(discBefore.body()).get("activities"), offId);
        assertThat(itemBefore).isNotNull();
        assertThat(itemBefore.get("status").asText()).isEqualTo("UNKNOWN");

        var winFail = raw("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", asm, Map.of(
                "cruisePortId", stopId.toString(), "seq", 1,
                "startsAt", winStart.toString(), "endsAt", winEnd.toString(), "capacity", 10
        ), Map.of("If-Match", "\"" + rev + "\""));
        assertThat(winFail.statusCode()).isEqualTo(422);

        // F05: Cross-supplier rejected (403); ASM without sourceReference rejected (400); out-of-shore-window rejected (422)
        assertThat(raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", otherSupActor, Map.of(
                "cruisePortId", stopId.toString(), "offeringId", offId.toString(),
                "confirmedStartsAt", winStart.toString(), "confirmedEndsAt", winEnd.toString(), "confirmedCapacity", 12
        ), Map.of()).statusCode()).isEqualTo(403);

        assertThat(raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", asm, Map.of(
                "cruisePortId", stopId.toString(), "offeringId", offId.toString(),
                "confirmedStartsAt", winStart.toString(), "confirmedEndsAt", winEnd.toString(), "confirmedCapacity", 12
        ), Map.of()).statusCode()).isEqualTo(400);

        assertThat(raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", supActor, Map.of(
                "cruisePortId", stopId.toString(), "offeringId", offId.toString(),
                "confirmedStartsAt", dep.minus(1, ChronoUnit.HOURS).toString(),
                "confirmedEndsAt", dep.plus(1, ChronoUnit.HOURS).toString(), "confirmedCapacity", 12
        ), Map.of()).statusCode()).isEqualTo(422);

        // Valid confirmation by owning SUPPLIER -> 201 + bumps cruise revision
        var confOk = raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", supActor, Map.of(
                "cruisePortId", stopId.toString(), "offeringId", offId.toString(),
                "confirmedStartsAt", winStart.toString(), "confirmedEndsAt", winEnd.toString(),
                "confirmedCapacity", 12, "sourceReference", "EMAIL-CONF-2026"
        ), Map.of());
        assertThat(confOk.statusCode()).withFailMessage(confOk.body()).isEqualTo(201);
        UUID confId = UUID.fromString(json.readTree(confOk.body()).get("id").asText());
        rev = Long.parseLong(confOk.headers().firstValue("X-Cruise-Revision").orElseThrow());

        // F04: Now discovery returns FEASIBLE AND window creation returns 201!
        var discAfter = raw("GET", "/api/cruises/" + cruiseId + "/stops/" + stopId + "/eligible-activities", asm, null, Map.of());
        assertThat(discAfter.statusCode()).isEqualTo(200);
        JsonNode itemAfter = findByOfferingId(json.readTree(discAfter.body()).get("activities"), offId);
        assertThat(itemAfter).isNotNull();
        assertThat(itemAfter.get("status").asText()).isEqualTo("FEASIBLE");

        var winOk = raw("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", asm, Map.of(
                "cruisePortId", stopId.toString(), "seq", 1,
                "startsAt", winStart.toString(), "endsAt", winEnd.toString(), "capacity", 10
        ), Map.of("If-Match", "\"" + rev + "\""));
        assertThat(winOk.statusCode()).withFailMessage(winOk.body()).isEqualTo(201);
        UUID winId = UUID.fromString(json.readTree(winOk.body()).get("id").asText());
        rev = Long.parseLong(winOk.headers().firstValue("X-Cruise-Revision").orElseThrow());

        // F05: Revoking confirmation while window depends on it -> 409 CONFLICT
        assertThat(raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + confId + "/revoke",
                supActor, null, Map.of()).statusCode()).isEqualTo(409);

        // Delete window first, then revoke succeeds
        var delWin = raw("DELETE", "/api/cruises/" + cruiseId + "/windows/" + winId, asm, null,
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(delWin.statusCode()).isEqualTo(204);
        var revokeOk = raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + confId + "/revoke",
                supActor, null, Map.of());
        assertThat(revokeOk.statusCode()).isEqualTo(200);
        assertThat(json.readTree(revokeOk.body()).get("status").asText()).isEqualTo("REVOKED");
    }

    @Test
    void clean05TemplateLifecycleAndImmutability() throws Exception {
        Actor admin = seedUser("ADMIN", null);
        Actor ops = seedUser("OPERATIONS_MANAGER", null);
        Actor sm = seedUser("SHIP_MANAGER", null);
        Actor cm = seedUser("CRUISE_MANAGER", null);
        UUID ctId = createCabinType(admin, 1, 4);
        ShipFixture ship = createShip(admin, sm, 20, ctId);
        var tpl = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());

        var listRes = raw("GET", "/api/cruise-templates?status=ACTIVE&q=Template", cm, null, Map.of());
        assertThat(listRes.statusCode()).isEqualTo(200);
        assertThat(json.readTree(listRes.body()).size()).isGreaterThanOrEqualTo(1);

        var getTpl = raw("GET", "/api/cruise-templates/" + tpl.templateId(), cm, null, Map.of());
        long tplRev = json.readTree(getTpl.body()).get("revision").asLong();
        assertThat(raw("PATCH", "/api/cruise-templates/" + tpl.templateId(), cm,
                Map.of("name", "Renamed", "revision", tplRev + 5), Map.of()).statusCode()).isEqualTo(409);

        var okPatch = raw("PATCH", "/api/cruise-templates/" + tpl.templateId(), cm,
                Map.of("name", "Renamed Template", "durationDays", 4, "revision", tplRev), Map.of());
        assertThat(okPatch.statusCode()).isEqualTo(200);
        assertThat(json.readTree(okPatch.body()).get("name").asText()).isEqualTo("Renamed Template");

        Instant dep = Instant.now().plus(40, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(4, ChronoUnit.HOURS);
        JsonNode cruise = createCruise(cm, ship, tpl, dep, ret);
        UUID cruiseId = UUID.fromString(cruise.get("id").asText());

        // DB guard prevents substituting template_version_id on existing cruise
        assertThatThrownBy(() -> jdbc.update("UPDATE casms_core.cruise SET template_version_id = ? WHERE id = ?",
                UUID.randomUUID(), cruiseId)).isInstanceOf(Exception.class);

        var retVer = raw("POST", "/api/cruise-templates/" + tpl.templateId() + "/versions/" + tpl.templateVersionId() + "/retire",
                cm, null, Map.of());
        assertThat(retVer.statusCode()).isEqualTo(200);
        assertThat(json.readTree(retVer.body()).get("status").asText()).isEqualTo("RETIRED");

        var newFail = raw("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", "C05-RET-" + suf()),
                Map.entry("title", "Blocked"),
                Map.entry("shipId", ship.shipId().toString()),
                Map.entry("templateId", tpl.templateId().toString()),
                Map.entry("templateVersionId", tpl.templateVersionId().toString()),
                Map.entry("departureAt", dep.plus(5, ChronoUnit.DAYS).toString()),
                Map.entry("returnAt", ret.plus(5, ChronoUnit.DAYS).toString()),
                Map.entry("saleOpenAt", dep.toString()),
                Map.entry("saleCloseAt", dep.plus(4, ChronoUnit.DAYS).toString()),
                Map.entry("scopeCountry", "VN"),
                Map.entry("maxPassengers", 2)
        ), Map.of());
        assertThat(newFail.statusCode()).isEqualTo(409);

        var retTpl = raw("POST", "/api/cruise-templates/" + tpl.templateId() + "/retire", cm, null, Map.of());
        assertThat(retTpl.statusCode()).isEqualTo(200);
        assertThat(json.readTree(retTpl.body()).get("status").asText()).isEqualTo("RETIRED");
    }

    @Test
    void clean05PricingTeamRegulationsAndDraftCancel() throws Exception {
        Actor admin = seedUser("ADMIN", null);
        Actor ops = seedUser("OPERATIONS_MANAGER", null);
        Actor fin = seedUser("FINANCE_OFFICER", null);
        Actor sm = seedUser("SHIP_MANAGER", null);
        Actor cm = seedUser("CRUISE_MANAGER", null);
        Actor otherCm = seedUser("CRUISE_MANAGER", null);
        Actor asm = seedUser("ACTIVITY_SERVICE_MANAGER", null);
        UUID ctId = createCabinType(admin, 1, 4);
        UUID unusedCtId = createCabinType(admin, 1, 2);
        ShipFixture ship = createShip(admin, sm, 20, ctId);
        var tpl = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        Instant dep = Instant.now().plus(45, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(4, ChronoUnit.HOURS);

        JsonNode created = createCruise(cm, ship, tpl, dep, ret);
        UUID cruiseId = UUID.fromString(created.get("id").asText());
        long rev = created.get("revision").asLong();

        // CLEAN05-05: Reject cabin price for cabin type NOT in cruise inventory (422)
        assertThat(raw("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", unusedCtId.toString(), "roomPriceVnd", 2000000L),
                Map.of("If-Match", "\"" + rev + "\"")).statusCode()).isEqualTo(422);

        // Assign then DELETE SHIP_CREW team -> derived MANAGEMENT cost removed atomically
        UUID crewSup = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW"));
        Actor crewSupActor = seedUser("SUPPLIER", crewSup);
        LocalDate dFrom = dep.atZone(VN).toLocalDate().minusDays(2);
        LocalDate dTo = dep.atZone(VN).toLocalDate().plusMonths(3);
        UUID crewContract = createApprovedContract(asm, fin, crewSup, dFrom, dTo);
        JsonNode teamNode = expect("POST", "/api/supplier/me/teams", crewSupActor, Map.of(
                "contractId", crewContract.toString(),
                "teamType", "SHIP_CREW", "code", "CTM-" + suf(), "name", "Crew Team",
                "headcount", 10, "pricePerDayVnd", 5000000L
        ), Map.of(), 201);
        UUID crewTeam = UUID.fromString(teamNode.path("id").asText());
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + crewTeam + "/approve",
                asm, Map.of("revision", teamNode.path("revision").asLong()), Map.of(), 200);

        var putTeam = raw("PUT", "/api/cruises/" + cruiseId + "/teams", cm,
                Map.of("teamRole", "SHIP_CREW", "supplierTeamId", crewTeam.toString(), "contractId", crewContract.toString()),
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(putTeam.statusCode()).isEqualTo(200);
        rev = Long.parseLong(putTeam.headers().firstValue("X-Cruise-Revision").orElseThrow());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise_cost WHERE cruise_id = ? AND derived_source = 'TEAM:SHIP_CREW'",
                Integer.class, cruiseId)).isEqualTo(1);

        var delTeam = raw("DELETE", "/api/cruises/" + cruiseId + "/teams/SHIP_CREW", cm, null,
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(delTeam.statusCode()).isEqualTo(204);
        rev = Long.parseLong(delTeam.headers().firstValue("X-Cruise-Revision").orElseThrow());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise_cost WHERE cruise_id = ? AND derived_source = 'TEAM:SHIP_CREW'",
                Integer.class, cruiseId)).isZero();

        // CLEAN05-06: List cruise regulation snapshots
        assertThat(raw("GET", "/api/cruises/" + cruiseId + "/regulations", cm, null, Map.of()).statusCode()).isEqualTo(200);

        // CLEAN05-03: Unassigned CM cannot cancel; assigned CM CAN cancel own DRAFT cruise
        assertThat(raw("POST", "/api/cruises/" + cruiseId + "/cancel", otherCm,
                Map.of("revision", rev, "reason", "Not mine"), Map.of()).statusCode()).isEqualTo(403);

        var okCancel = raw("POST", "/api/cruises/" + cruiseId + "/cancel", cm,
                Map.of("revision", rev, "reason", "Draft cancelled by owner"), Map.of());
        assertThat(okCancel.statusCode()).isEqualTo(200);
        assertThat(json.readTree(okCancel.body()).get("status").asText()).isEqualTo("CANCELLED");
    }

    @Test
    void clean05ShipReplacementAndCabinReconcile() throws Exception {
        Actor admin = seedUser("ADMIN", null);
        Actor ops = seedUser("OPERATIONS_MANAGER", null);
        Actor sm1 = seedUser("SHIP_MANAGER", null);
        Actor sm2 = seedUser("SHIP_MANAGER", null);
        Actor cm = seedUser("CRUISE_MANAGER", null);
        UUID ct1 = createCabinType(admin, 1, 4);
        UUID ct2 = createCabinType(admin, 1, 6);
        ShipFixture ship1 = createShip(admin, sm1, 20, ct1);
        ShipFixture ship2 = createShip(admin, sm2, 30, ct2);
        var tpl = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        Instant dep = Instant.now().plus(50, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(4, ChronoUnit.HOURS);

        JsonNode created = createCruise(cm, ship1, tpl, dep, ret);
        UUID cruiseId = UUID.fromString(created.get("id").asText());
        long rev = created.get("revision").asLong();

        var p1 = raw("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", ct1.toString(), "roomPriceVnd", 4000000L),
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(p1.statusCode()).isEqualTo(200);
        rev = Long.parseLong(p1.headers().firstValue("X-Cruise-Revision").orElseThrow());

        var prevRes = raw("POST", "/api/cruises/" + cruiseId + "/ship-replacement/preview", cm,
                Map.of("candidateShipId", ship2.shipId().toString()), Map.of());
        assertThat(prevRes.statusCode()).isEqualTo(200);
        JsonNode prev = json.readTree(prevRes.body());
        assertThat(prev.get("shipAvailable").asBoolean()).isTrue();
        assertThat(prev.get("availableCabinCount").asInt()).isEqualTo(1);
        assertThat(prev.get("usableCabinCapacity").asInt()).isEqualTo(6);
        assertThat(prev.get("affectedCabinTypeIds").size()).isEqualTo(1);
        assertThat(prevRes.headers().firstValue("X-Cruise-Revision")).isEmpty();

        var replRes = raw("POST", "/api/cruises/" + cruiseId + "/ship-replacement", cm,
                Map.of("candidateShipId", ship2.shipId().toString(), "confirmInvalidateResources", true),
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(replRes.statusCode()).withFailMessage(replRes.body()).isEqualTo(200);
        JsonNode replaced = json.readTree(replRes.body());
        assertThat(replaced.get("shipId").asText()).isEqualTo(ship2.shipId().toString());
        rev = replaced.get("revision").asLong();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise_cabin_price WHERE cruise_id = ? AND cabin_type_id = ?",
                Integer.class, cruiseId, ct1)).isZero();
        assertThat(jdbc.queryForObject("SELECT ship_id FROM casms_core.ship_inspection WHERE cruise_id = ?",
                UUID.class, cruiseId)).isEqualTo(ship2.shipId());

        // Add second active cabin on ship2 via API and reconcile -> addedCount == 1
        expect("POST", "/api/ships/" + ship2.shipId() + "/cabins", sm2, Map.of(
                "cabinTypeId", ct2.toString(), "deckCode", "D1", "code", "C102-REC"
        ), Map.of(), 201);
        var recRes = raw("POST", "/api/cruises/" + cruiseId + "/cabins/reconcile", cm, null,
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(recRes.statusCode()).isEqualTo(200);
        JsonNode rec = json.readTree(recRes.body());
        assertThat(rec.get("beforeCabinCount").asInt()).isEqualTo(1);
        assertThat(rec.get("afterCabinCount").asInt()).isEqualTo(2);
        assertThat(rec.get("addedCount").asInt()).isEqualTo(1);
        assertThat(rec.get("usableCabinCapacity").asInt()).isEqualTo(12);
    }

    @Test
    void clean05CruiseManagerAndOpsDashboards() throws Exception {
        Actor admin = seedUser("ADMIN", null);
        Actor ops = seedUser("OPERATIONS_MANAGER", null);
        Actor sm = seedUser("SHIP_MANAGER", null);
        Actor cm = seedUser("CRUISE_MANAGER", null);
        Actor otherCm = seedUser("CRUISE_MANAGER", null);
        UUID ctId = createCabinType(admin, 1, 4);
        ShipFixture ship = createShip(admin, sm, 20, ctId);
        var tpl = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        Instant dep = Instant.now().plus(55, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(4, ChronoUnit.HOURS);

        JsonNode created = createCruise(cm, ship, tpl, dep, ret);
        UUID cruiseId = UUID.fromString(created.get("id").asText());
        long rev = created.get("revision").asLong();

        var otherDash = raw("GET", "/api/dashboards/cruise-manager", otherCm, null, Map.of());
        assertThat(otherDash.statusCode()).isEqualTo(200);
        assertThat(json.readTree(otherDash.body()).get("cruises").size()).isZero();

        var ownDash1 = raw("GET", "/api/dashboards/cruise-manager", cm, null, Map.of());
        assertThat(ownDash1.statusCode()).isEqualTo(200);
        JsonNode d1 = json.readTree(ownDash1.body());
        assertThat(d1.get("draftCount").asInt()).isEqualTo(1);
        assertThat(d1.get("upcomingDepartureCount").asInt()).isEqualTo(1);
        JsonNode item1 = d1.get("cruises").get(0);
        assertThat(item1.get("missingPricing").asBoolean()).isTrue();
        assertThat(item1.get("estimatedRoomRevenueVnd").isNull()).isTrue();

        var pRes = raw("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", ctId.toString(), "roomPriceVnd", 5000000L),
                Map.of("If-Match", "\"" + rev + "\""));
        assertThat(pRes.statusCode()).isEqualTo(200);

        var ownDash2 = raw("GET", "/api/dashboards/cruise-manager", cm, null, Map.of());
        JsonNode item2 = json.readTree(ownDash2.body()).get("cruises").get(0);
        assertThat(item2.get("missingPricing").asBoolean()).isFalse();
        assertThat(item2.get("estimatedRoomRevenueVnd").asLong()).isEqualTo(5000000L);

        var opsDash = raw("GET", "/api/dashboards/operations?status=DRAFT&shipId=" + ship.shipId()
                + "&planningOwnerId=" + cm.id() + "&blockerCategory=TEAMS", ops, null, Map.of());
        assertThat(opsDash.statusCode()).isEqualTo(200);
        JsonNode od = json.readTree(opsDash.body());
        assertThat(od.get("cruises").size()).isEqualTo(1);
        assertThat(od.get("cruises").get(0).get("cruiseId").asText()).isEqualTo(cruiseId.toString());
        assertThat(od.get("cruises").get(0).get("planningOwnerId").asText()).isEqualTo(cm.id().toString());
    }

    private JsonNode findByOfferingId(JsonNode items, UUID offeringId) {
        if (items == null) return null;
        for (JsonNode n : items) {
            if (offeringId.toString().equals(n.get("offeringId").asText())) return n;
        }
        return null;
    }
}
