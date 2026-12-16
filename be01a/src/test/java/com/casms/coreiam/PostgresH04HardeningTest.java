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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresH04HardeningTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager transactions;
    @Autowired Flyway flyway;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

    @Test
    void h04CompositeForeignKeysBlockCrossShipCrossCruiseCrossSupplierAndFreezeGuardsBlockSqlBypass() throws Exception {
        var admin = identity("ADMIN", null);
        var ops1 = ops(FLEET);
        var ops2 = ops(FLEET);
        var cm = identity("CRUISE_MANAGER");
        var sm1 = identity("SHIP_MANAGER");
        var sm2 = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("MH4"), "name", "H04 Model", "manifest", manifest()), 201);
        String verId = model.path("version").path("id").asText();
        String s1Code = code("SH1");
        String s2Code = code("SH2");
        UUID shipA = UUID.fromString(expect("POST", "/api/ships", sm1, Map.of(
                "code", s1Code, "name", "Ship A", "modelVersionId", verId,
                "registrationNumber", s1Code, "registrationCountry", "VN",
                "operatingCapacity", 40, "managerUserId", sm1.id().toString(), "reason", "H04"), 201).path("id").asText());
        UUID shipB = UUID.fromString(expect("POST", "/api/ships", sm2, Map.of(
                "code", s2Code, "name", "Ship B", "modelVersionId", verId,
                "registrationNumber", s2Code, "registrationCountry", "VN",
                "operatingCapacity", 40, "managerUserId", sm2.id().toString(), "reason", "H04"), 201).path("id").asText());

        UUID ct1 = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Std", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        UUID ct2 = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("DLX"), "name", "Dlx", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());

        UUID cabA = UUID.fromString(expect("POST", "/api/ships/" + shipA + "/cabins", sm1,
                Map.of("cabinTypeId", ct1.toString(), "deckCode", "D1", "code", "A101"), 201).path("id").asText());
        UUID cabB = UUID.fromString(expect("POST", "/api/ships/" + shipB + "/cabins", sm2,
                Map.of("cabinTypeId", ct1.toString(), "deckCode", "D1", "code", "B101"), 201).path("id").asText());

        Instant dep = Instant.parse("2027-08-10T02:00:00Z");
        Instant ret = Instant.parse("2027-08-11T04:00:00Z");
        Instant open = Instant.parse("2026-01-01T00:00:00Z");
        Instant close = Instant.parse("2027-08-09T00:00:00Z");

        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseA = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CA")), Map.entry("title", "Cruise A"), Map.entry("shipId", shipA.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 2)), 201).path("id").asText());
        UUID cruiseB = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CB")), Map.entry("title", "Cruise B"), Map.entry("shipId", shipB.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 2)), 201).path("id").asText());

        // --- H04-01 Negative SQL checks ---
        // #1 & #3: cruise_cabin referencing Ship B's cabin on Cruise A (Ship A) -> REJECTED!
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.cruise_cabin(cruise_id, ship_id, ship_cabin_id, cabin_type_id, cabin_code, min_occupancy, max_occupancy)
            values (?, ?, ?, ?, 'X1', 1, 2)
            """, cruiseA, shipA, cabB, ct1)).isInstanceOf(DataAccessException.class);

        // #2: cruise_cabin with wrong cabin_type_id (ct2 instead of ct1) -> REJECTED!
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.cruise_cabin(cruise_id, ship_id, ship_cabin_id, cabin_type_id, cabin_code, min_occupancy, max_occupancy)
            values (?, ?, ?, ?, 'X2', 1, 2)
            """, cruiseA, shipA, cabA, ct2)).isInstanceOf(DataAccessException.class);

        // #9: ship_inspection with Cruise A + Ship B -> REJECTED!
        assertThatThrownBy(() -> jdbc.update("""
            update casms_core.ship_inspection set ship_id = ? where cruise_id = ?
            """, shipB, cruiseA)).isInstanceOf(DataAccessException.class);

        // Setup full ready Cruise A and approve it, then test H04-02 SQL bypasses & H04-01 #4/#5/#6
        var port1 = seedPort("VN", ops1.id());
        var portsA = expect("PUT", "/api/cruises/" + cruiseA + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", port1.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 200000)), 200);
        var portsB = expect("PUT", "/api/cruises/" + cruiseB + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", port1.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 200000)), 200);
        UUID portCallB = UUID.fromString(portsB.get(0).path("id").asText());

        var sup = seedSupplier(shipA.toString(), verId, asm, ops2);
        var offA = expect("POST", "/api/cruises/" + cruiseA + "/offerings", cm, Map.of(
                "offeringId", sup.offId().toString(), "rateId", sup.rateId().toString()), 201);
        UUID coA = UUID.fromString(offA.path("id").asText());
        var offB = expect("POST", "/api/cruises/" + cruiseB + "/offerings", cm, Map.of(
                "offeringId", sup.offId().toString(), "rateId", sup.rateId().toString()), 201);
        UUID coB = UUID.fromString(offB.path("id").asText());

        // #5 & #6: offering_window mixing Cruise A's offering with Cruise B's port -> REJECTED!
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.offering_window(cruise_id, cruise_offering_id, cruise_port_id, seq, starts_at, ends_at, capacity)
            values (?, ?, ?, 1, ?, ?, 10)
            """, cruiseA, coA, portCallB, java.sql.Timestamp.from(dep), java.sql.Timestamp.from(ret)))
                .isInstanceOf(DataAccessException.class);

        var pkgA = expect("POST", "/api/cruises/" + cruiseA + "/packages", cm, Map.of(
                "code", "PKGA", "name", "Pkg A", "cruiseOfferingIds", List.of(coA.toString())), 201);
        UUID pkgAId = UUID.fromString(pkgA.path("id").asText());

        // #4: service_package_offering mixing Cruise A's package with Cruise B's offering -> REJECTED!
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.service_package_offering(package_id, cruise_offering_id, cruise_id)
            values (?, ?, ?)
            """, pkgAId, coB, cruiseA)).isInstanceOf(DataAccessException.class);

        // Complete Cruise A & approve it
        expect("PUT", "/api/cruises/" + cruiseA + "/cabin-prices", cm,
                Map.of("cabinTypeId", ct1.toString(), "roomPriceVnd", 2000000), 200);
        expect("PUT", "/api/cruises/" + cruiseA + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseA + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW", "supplierTeamId", sup.crewTeamId().toString(), "contractId", sup.crewContractId().toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseA + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", sup.hkTeamId().toString(), "contractId", sup.crewContractId().toString()), 200);
        long revA = expect("GET", "/api/cruises/" + cruiseA, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseA + "/submit", cm, Map.of("revision", revA, "reason", "submit"), 200);
        expect("POST", "/api/cruises/" + cruiseA + "/approve", ops2,
                Map.of("revision", submitted.path("revision").asLong(), "reason", "approve"), 200);

        // --- H04-02 Freeze Bypass SQL Negative Tests ---
        assertThatThrownBy(() -> jdbc.update("update casms_core.cruise set status = 'DRAFT' where id = ?", cruiseA))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update casms_core.cruise_cabin_price set frozen = false where cruise_id = ?", cruiseA))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update casms_core.cruise_team set day_rate_vnd = 1 where cruise_id = ?", cruiseA))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from casms_core.cruise_port where cruise_id = ?", cruiseA))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update casms_core.cruise_cost set estimated_vnd = 1 where cruise_id = ?", cruiseA))
                .isInstanceOf(DataAccessException.class);
        // Operational actual_vnd update IS allowed without touching estimated_vnd!
        int updatedActual = jdbc.update("update casms_core.cruise_cost set actual_vnd = 210000 where cruise_id = ? and cost_type = 'SHIP_PORT_FEE'", cruiseA);
        assertThat(updatedActual).isEqualTo(1);

        // --- H04-03 Concurrent Overlapping Cruise Submit on Same Ship ---
        Instant dep2 = Instant.parse("2027-09-10T02:00:00Z");
        Instant ret2 = Instant.parse("2027-09-11T04:00:00Z");
        Instant close2 = Instant.parse("2027-09-09T00:00:00Z");
        UUID race1 = setupReadyDraftCruise(cm, ops1, asm, shipA, ct1, port1, sup, dep2, ret2, open, close2);
        UUID race2 = setupReadyDraftCruise(cm, ops1, asm, shipA, ct1, port1, sup, dep2.plusSeconds(3600), ret2.plusSeconds(3600), open, close2);

        long revR1 = expect("GET", "/api/cruises/" + race1, ops1, null, 200).path("revision").asLong();
        long revR2 = expect("GET", "/api/cruises/" + race2, ops1, null, 200).path("revision").asLong();
        var f1 = CompletableFuture.supplyAsync(() -> postStatus("/api/cruises/" + race1 + "/submit", cm, Map.of("revision", revR1, "reason", "r1")));
        var f2 = CompletableFuture.supplyAsync(() -> postStatus("/api/cruises/" + race2 + "/submit", cm, Map.of("revision", revR2, "reason", "r2")));
        List<Integer> outcomes = List.of(f1.join(), f2.join());
        assertThat(outcomes).contains(200);
        assertThat(outcomes.stream().filter(s -> s == 200).count()).isEqualTo(1);
    }

    private UUID setupReadyDraftCruise(Actor cm, Actor ops, Actor asm, UUID shipId, UUID ctId, UUID portId,
                                       SupSeed sup, Instant dep, Instant ret, Instant open, Instant close) throws Exception {
        var tplRace = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        UUID cid = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("RC")), Map.entry("title", "Race Cruise"), Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplRace.templateId().toString()), Map.entry("templateVersionId", tplRace.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 2)), 201).path("id").asText());
        expect("PUT", "/api/cruises/" + cid + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 100000)), 200);
        expect("PUT", "/api/cruises/" + cid + "/cabin-prices", cm,
                Map.of("cabinTypeId", ctId.toString(), "roomPriceVnd", 2000000), 200);
        expect("PUT", "/api/cruises/" + cid + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cid + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW", "supplierTeamId", sup.crewTeamId().toString(), "contractId", sup.crewContractId().toString()), 200);
        expect("PUT", "/api/cruises/" + cid + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", sup.hkTeamId().toString(), "contractId", sup.crewContractId().toString()), 200);
        var co = expect("POST", "/api/cruises/" + cid + "/offerings", cm, Map.of(
                "offeringId", sup.offId().toString(), "rateId", sup.rateId().toString()), 201);
        expect("POST", "/api/cruises/" + cid + "/packages", cm, Map.of(
                "code", "PKGR", "name", "Pkg R", "cruiseOfferingIds", List.of(co.path("id").asText())), 201);
        return cid;
    }

    private record SupSeed(UUID crewContractId, UUID crewTeamId, UUID hkTeamId, UUID offId, UUID rateId) {}

    private SupSeed seedSupplier(String shipId, String verId, Actor asm, Actor opsChecker) throws Exception {
        var finance = identity("FINANCE_OFFICER", null);
        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('H04 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "c.pdf", "terms", "t"), 201);
        String ccPath = "/api/suppliers/" + crewSup + "/contracts/" + cc.path("id").asText();
        var sub = expect("POST", ccPath + "/submit", asm, Map.of("revision", cc.path("revision").asLong()), 200);
        expect("POST", ccPath + "/approve", finance, Map.of("revision", sub.path("revision").asLong()), 200);
        var t1 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("T1"), "name", "Crew",
                "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 1000000), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t1.path("id").asText() + "/approve", asm, Map.of("revision", t1.path("revision").asLong()), 200);
        var t2 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("T2"), "name", "HK",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 6, "pricePerDayVnd", 600000), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t2.path("id").asText() + "/approve", asm, Map.of("revision", t2.path("revision").asLong()), 200);

        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('H04 Svc','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", svcSup);
        Actor supActor = identity("SUPPLIER", svcSup);
        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SC"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);
        var off = expect("POST", "/api/supplier/me/offerings", supActor, Map.of(
                "code", code("OF"), "name", "Activity", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 20, "durationMinutes", 60, "requiresReservation", true), 201);
        var offAct = expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate", supActor, Map.of("revision", off.path("revision").asLong()), 200);
        var rate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supActor, Map.of(
                "offeringId", offAct.path("id").asText(), "priceVnd", 300000,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rate.path("id").asText() + "/approve", finance, Map.of("revision", rate.path("revision").asLong()), 200);
        return new SupSeed(UUID.fromString(cc.path("id").asText()), UUID.fromString(t1.path("id").asText()),
                UUID.fromString(t2.path("id").asText()), UUID.fromString(offAct.path("id").asText()), UUID.fromString(rate.path("id").asText()));
    }

    private UUID seedPort(String countryCode, UUID actorId) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                id, code("P"), "Port", countryCode, actorId);
        return id;
    }

    private record Actor(UUID id, String jwt) {}

    private Actor ops(List<String> grants) throws Exception {
        Actor actor = identity("OPERATIONS_MANAGER", null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String grant : grants) {
            ddl.update("insert into casms_core.fleet_capability(user_id, capability) values (?, ?)", actor.id(), grant);
        }
        return actor;
    }

    private Actor identity(String role) throws Exception { return identity(role, null); }

    private Actor identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "h04-" + id;
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("insert into casms_core.app_user(id,username,role,status,password_hash) values (?,?,?,'ACTIVE',?)",
                    id, username, role, passwords.encode(PASSWORD));
            if (supplierId != null) {
                jdbc.update("insert into casms_core.supplier_account(user_id,supplier_id) values (?,?)", id, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200);
        return new Actor(id, login.path("accessToken").asText());
    }

    private int postStatus(String path, Actor actor, Object body) {
        try {
            var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(25))
                    .header("Authorization", "Bearer " + actor.jwt())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            return client.send(req, HttpResponse.BodyHandlers.ofString()).statusCode();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(25));
        if (actor != null) b.header("Authorization", "Bearer " + actor.jwt());
        if (body != null) {
            b.header("Content-Type", "application/json");
            P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
        b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
        b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        var resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("%s %s expected %d got %d: %s", method, path, expected, resp.statusCode(), resp.body()).isEqualTo(expected);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    }

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                "areas", List.of(Map.of("code", "ROOM", "deckCode", "D1", "name", "ROOM",
                        "areaType", "ACTIVITY_SPACE", "capacity", 35, "geometry", Map.of("worldMatrix", IDENTITY))));
    }
}
