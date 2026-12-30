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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
class PostgresClean021ResidualHardeningTest {
    private static final String PASSWORD = "Clean021#Password2026!";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager txManager;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void r01AndR04DraftReadinessSubmitApproveBlockedWhenSupplierContractRateOfferingOrTeamInvalid() throws Exception {
        var f = setupReadyCruiseFixture();

        // Baseline: cruise is planningReady = true before any invalidation
        var ready0 = expect("GET", "/api/cruises/" + f.cruiseId + "/readiness", f.cm, null, 200);
        assertThat(ready0.path("planningReady").asBoolean()).isTrue();

        // 1. Retire commercial rate -> readiness reports RATE_NOT_APPROVED, submit blocked (422), cruise stays DRAFT, config preserved
        long rateRev = jdbc.queryForObject("SELECT revision FROM casms_core.contract_offering WHERE id = ?", Long.class, f.rateId);
        expect("POST", "/api/suppliers/" + f.svcSupId + "/contracts/" + f.svcContractId + "/rates/" + f.rateId + "/retire",
                f.finance, Map.of("revision", rateRev), 200);
        var readyAfterRateRetire = expect("GET", "/api/cruises/" + f.cruiseId + "/readiness", f.cm, null, 200);
        assertThat(readyAfterRateRetire.path("planningReady").asBoolean()).isFalse();
        assertThat(blockerCodes(readyAfterRateRetire)).contains("RATE_NOT_APPROVED");
        expect("POST", "/api/cruises/" + f.cruiseId + "/submit", f.cm, Map.of("revision", cruiseRevision(f.cruiseId), "reason", "try"), 422);
        assertThat(cruiseStatus(f.cruiseId)).isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise_offering WHERE cruise_id = ?", Integer.class, f.cruiseId))
                .isEqualTo(1);

        // 2. Retire offering -> readiness ALSO reports OFFERING_RETIRED
        expect("POST", "/api/supplier/me/offerings/" + f.offeringId + "/retire", f.svcUser, Map.of("revision", 1), 200);
        var readyAfterOffRetire = expect("GET", "/api/cruises/" + f.cruiseId + "/readiness", f.cm, null, 200);
        assertThat(blockerCodes(readyAfterOffRetire)).contains("OFFERING_RETIRED", "RATE_NOT_APPROVED");

        // 3. Retire SHIP_CREW team & terminate crew contract on DRAFT cruise -> readiness reports TEAM_NOT_APPROVED & TEAM_CONTRACT_NOT_ACTIVE
        expect("POST", "/api/suppliers/" + f.crewSupId + "/teams/" + f.shipCrewId + "/retire", f.asm, Map.of("revision", 1), 200);
        expect("POST", "/api/suppliers/" + f.crewSupId + "/contracts/" + f.crewContractId + "/terminate", f.finance, Map.of("revision", 2), 200);
        var readyAfterTeamTerm = expect("GET", "/api/cruises/" + f.cruiseId + "/readiness", f.cm, null, 200);
        assertThat(readyAfterTeamTerm.path("planningReady").asBoolean()).isFalse();
        assertThat(blockerCodes(readyAfterTeamTerm)).contains("TEAM_NOT_APPROVED", "TEAM_CONTRACT_NOT_ACTIVE");
        // Verify cruise_team rows are NOT silently deleted
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise_team WHERE cruise_id = ?", Integer.class, f.cruiseId))
                .isEqualTo(2);

        // 4. Test PENDING_APPROVAL -> approve() blocked (422) when contract terminated after submit
        var f2 = setupReadyCruiseFixture();
        var sub = expect("POST", "/api/cruises/" + f2.cruiseId + "/submit", f2.cm, Map.of("revision", cruiseRevision(f2.cruiseId), "reason", "ready"), 200);
        long subRev = sub.path("revision").asLong();
        assertThat(cruiseStatus(f2.cruiseId)).isEqualTo("PENDING_APPROVAL");

        expect("POST", "/api/suppliers/" + f2.crewSupId + "/contracts/" + f2.crewContractId + "/terminate",
                f2.finance, Map.of("revision", 2), 200);
        var pendingRd = expect("GET", "/api/cruises/" + f2.cruiseId + "/readiness", f2.ops, null, 200);
        assertThat(pendingRd.path("approvalReady").asBoolean()).isFalse();
        assertThat(blockerCodes(pendingRd)).contains("TEAM_CONTRACT_NOT_ACTIVE");

        expect("POST", "/api/cruises/" + f2.cruiseId + "/approve", f2.ops, Map.of("revision", subRev, "reason", "try approve"), 422);
        assertThat(cruiseStatus(f2.cruiseId)).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void r02TeamSupersessionGuardBlocksProposedSuccessorAndAllowsApprovedSuccessorPreservingSnapshot() throws Exception {
        var f = setupReadyCruiseFixture();
        var sub = expect("POST", "/api/cruises/" + f.cruiseId + "/submit", f.cm, Map.of("revision", cruiseRevision(f.cruiseId), "reason", "ready"), 200);
        expect("POST", "/api/cruises/" + f.cruiseId + "/approve", f.ops,
                Map.of("revision", sub.path("revision").asLong(), "reason", "approved"), 200);
        assertThat(cruiseStatus(f.cruiseId)).isEqualTo("APPROVED");

        // Propose v2 successor (stays PROPOSED)
        var v2 = expect("POST", "/api/suppliers/" + f.crewSupId + "/teams", f.asm, Map.of(
                "contractId", f.crewContractId, "code", f.shipCrewCode, "name", "Deck Crew V2",
                "teamType", "SHIP_CREW", "headcount", 22, "pricePerDayVnd", 7000000,
                "previousTeamId", f.shipCrewId), 201);
        UUID v2Id = UUID.fromString(v2.path("id").asText());

        // R02 & R04 #7: Direct SQL retirement of v1 while v2 is ONLY PROPOSED MUST FAIL at commit time!
        assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(tx ->
                jdbc.update("UPDATE casms_core.supplier_team SET status = 'RETIRED', updated_by = ? WHERE id = ?",
                        f.asm.id(), f.shipCrewId)))
                .isInstanceOf(DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.supplier_team WHERE id = ?", String.class, f.shipCrewId))
                .isEqualTo("APPROVED");

        // Manual HTTP retire of v1 ALSO blocked (409 OPERATIONAL_BLOCKER)
        var manualRetireErr = expect("POST", "/api/suppliers/" + f.crewSupId + "/teams/" + f.shipCrewId + "/retire",
                f.asm, Map.of("revision", 1), 409);
        assertThat(manualRetireErr.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");

        // R04 #8: Approving v2 successor succeeds (200), retires v1, approves v2, and preserves APPROVED cruise snapshot!
        expect("POST", "/api/suppliers/" + f.crewSupId + "/teams/" + v2Id + "/approve", f.asm, Map.of("revision", 0), 200);
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.supplier_team WHERE id = ?", String.class, f.shipCrewId))
                .isEqualTo("RETIRED");
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.supplier_team WHERE id = ?", String.class, v2Id))
                .isEqualTo("APPROVED");

        var snap = jdbc.queryForMap("""
                SELECT supplier_team_id, headcount_info, day_rate_vnd, total_cost_vnd, frozen
                FROM casms_core.cruise_team WHERE cruise_id = ? AND team_role = 'SHIP_CREW'
                """, f.cruiseId);
        assertThat(snap.get("supplier_team_id")).isEqualTo(f.shipCrewId);
        assertThat(((Number) snap.get("headcount_info")).intValue()).isEqualTo(18);
        assertThat(((Number) snap.get("day_rate_vnd")).longValue()).isEqualTo(5_000_000L);
        assertThat(((Number) snap.get("total_cost_vnd")).longValue()).isEqualTo(15_000_000L);
        assertThat(snap.get("frozen")).isEqualTo(Boolean.TRUE);
    }

    @Test
    void r04ConcurrencyTerminateVsApproveAndRetireVsApprovePreserveInvariantsWithoutDeadlock() throws Exception {
        // Case A: Concurrent terminate(crewContract) vs approve(cruise)
        var f1 = setupReadyCruiseFixture();
        var sub1 = expect("POST", "/api/cruises/" + f1.cruiseId + "/submit", f1.cm, Map.of("revision", cruiseRevision(f1.cruiseId), "reason", "race1"), 200);
        long rev1 = sub1.path("revision").asLong();

        var pool = Executors.newFixedThreadPool(2);
        try {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            var fApprove = CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return rawStatus("POST", "/api/cruises/" + f1.cruiseId + "/approve",
                            f1.ops, Map.of("revision", rev1, "reason", "concurrent approve"));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            var fTerminate = CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return rawStatus("POST", "/api/suppliers/" + f1.crewSupId + "/contracts/" + f1.crewContractId + "/terminate",
                            f1.finance, Map.of("revision", 2));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            int approveCode = fApprove.get(15, TimeUnit.SECONDS);
            int termCode = fTerminate.get(15, TimeUnit.SECONDS);

            String cStatus = cruiseStatus(f1.cruiseId);
            String kStatus = jdbc.queryForObject("SELECT status FROM casms_core.supplier_contract WHERE id = ?",
                    String.class, f1.crewContractId);
            // Strictly one wins; invariant (APPROVED && TERMINATED) NEVER holds!
            assertThat("APPROVED".equals(cStatus) && "TERMINATED".equals(kStatus)).isFalse();
            if ("APPROVED".equals(cStatus)) {
                assertThat(approveCode).isEqualTo(200);
                assertThat(termCode).isEqualTo(409);
                assertThat(kStatus).isEqualTo("ACTIVE");
            } else {
                assertThat(termCode).isEqualTo(200);
                assertThat(approveCode).isEqualTo(422);
                assertThat(cStatus).isEqualTo("PENDING_APPROVAL");
                assertThat(kStatus).isEqualTo("TERMINATED");
                var rd = expect("GET", "/api/cruises/" + f1.cruiseId + "/readiness", f1.ops, null, 200);
                assertThat(rd.path("approvalReady").asBoolean()).isFalse();
            }

            // Case B: Concurrent retire(rate) vs approve(cruise)
            var f2 = setupReadyCruiseFixture();
            var sub2 = expect("POST", "/api/cruises/" + f2.cruiseId + "/submit", f2.cm, Map.of("revision", cruiseRevision(f2.cruiseId), "reason", "race2"), 200);
            long rev2 = sub2.path("revision").asLong();

            var ready2 = new CountDownLatch(2);
            var start2 = new CountDownLatch(1);
            var fApprove2 = CompletableFuture.supplyAsync(() -> {
                ready2.countDown();
                try {
                    start2.await(5, TimeUnit.SECONDS);
                    return rawStatus("POST", "/api/cruises/" + f2.cruiseId + "/approve",
                            f2.ops, Map.of("revision", rev2, "reason", "concurrent approve 2"));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            var fRetireRate = CompletableFuture.supplyAsync(() -> {
                ready2.countDown();
                try {
                    start2.await(5, TimeUnit.SECONDS);
                    return rawStatus("POST", "/api/suppliers/" + f2.svcSupId + "/contracts/" + f2.svcContractId + "/rates/" + f2.rateId + "/retire",
                            f2.finance, Map.of("revision", 1));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            ready2.await(5, TimeUnit.SECONDS);
            start2.countDown();
            int approveCode2 = fApprove2.get(15, TimeUnit.SECONDS);
            int retireCode2 = fRetireRate.get(15, TimeUnit.SECONDS);

            String cStatus2 = cruiseStatus(f2.cruiseId);
            String rStatus2 = jdbc.queryForObject("SELECT status FROM casms_core.contract_offering WHERE id = ?",
                    String.class, f2.rateId);
            assertThat("APPROVED".equals(cStatus2) && "RETIRED".equals(rStatus2)).isFalse();
            if ("APPROVED".equals(cStatus2)) {
                assertThat(approveCode2).isEqualTo(200);
                assertThat(retireCode2).isEqualTo(409);
                assertThat(rStatus2).isEqualTo("APPROVED");
            } else {
                assertThat(retireCode2).isEqualTo(200);
                assertThat(approveCode2).isEqualTo(422);
                assertThat(cStatus2).isEqualTo("PENDING_APPROVAL");
                assertThat(rStatus2).isEqualTo("RETIRED");
                var rd2 = expect("GET", "/api/cruises/" + f2.cruiseId + "/readiness", f2.ops, null, 200);
                assertThat(rd2.path("approvalReady").asBoolean()).isFalse();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private record Fixture(Actor asm, Actor finance, Actor ops, Actor cm, Actor svcUser,
                           UUID svcSupId, UUID svcContractId, UUID offeringId, UUID rateId,
                           UUID crewSupId, UUID crewContractId, UUID shipCrewId, String shipCrewCode,
                           UUID hkCrewId, UUID cruiseId) {}

    private Fixture setupReadyCruiseFixture() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        var ops = seedOps();
        var cm = seedUser(HumanRole.CRUISE_MANAGER, null);
        var shipMgr = seedUser(HumanRole.SHIP_MANAGER, null);

        LocalDate today = LocalDate.now(CatalogTime.BUSINESS_ZONE);
        LocalDate depDate = today.plusDays(60);
        LocalDate retDate = today.plusDays(62); // 3 billable days

        // Ship model + ship + cabin type + ship cabin
        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 50,
                        "geometry", Map.of("worldMatrix", IDENTITY))));
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", "M21-" + suffix().toUpperCase(), "name", "Model " + suffix(), "manifest", manifest), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String shipCode = "S21-" + suffix().toUpperCase();
        var ship = expect("POST", "/api/ships", shipMgr, Map.of(
                "code", shipCode, "name", "Ship " + suffix(), "modelVersionId", verId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());

        var ct = expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "DLX-" + suffix().toUpperCase(), "name", "Deluxe",
                "minOccupancy", 1, "maxOccupancy", 4), 201);
        UUID ctId = UUID.fromString(ct.path("id").asText());
        for (int i = 1; i <= 10; i++) {
            expect("POST", "/api/ships/" + shipId + "/cabins", shipMgr, Map.of(
                    "cabinTypeId", ctId, "deckCode", "D1", "code", "C" + i + "-" + suffix().toUpperCase()), 201);
        }

        // Single home port (no multi-stop leg graph needed; clean 1-stop voyage matching BE07 golden fixture)
        UUID p1Id = UUID.randomUUID();
        jdbc.update("INSERT INTO casms_core.port(id, code, name, country_code, created_by) VALUES (?, ?, ?, 'VN', ?)",
                p1Id, "P1-" + suffix().toUpperCase(), "Ha Long", ops.id());

        // Suppliers, contracts, offering, rate, crew teams
        UUID svcSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var svcUser = seedUser(HumanRole.SUPPLIER, svcSupId);
        var off = expect("POST", "/api/supplier/me/offerings", svcUser, Map.of(
                "code", "OF-" + suffix().toUpperCase(), "name", "Gala Dinner",
                "kind", "SERVICE", "locationType", "ONBOARD",
                "capacity", 50, "durationMinutes", 90, "requiresReservation", true), 201);
        UUID offId = UUID.fromString(off.path("id").asText());
        expect("POST", "/api/supplier/me/offerings/" + offId + "/activate", svcUser, Map.of("revision", 0), 200);
        UUID svcContractId = createApprovedContract(asm, finance, svcSupId, today.minusDays(5), today.plusDays(200));
        UUID rateId = createApprovedRate(svcUser, finance, svcSupId, svcContractId, offId,
                new BigDecimal("1000000"), new BigDecimal("0.20"), today.minusDays(5), today.plusDays(200));

        UUID crewSupId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW", "HOUSEKEEPING_CREW"));
        UUID crewContractId = createApprovedContract(asm, finance, crewSupId, today.minusDays(5), today.plusDays(200));
        String shipCrewCode = "SC-" + suffix().toUpperCase();
        var sc = expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm, Map.of(
                "contractId", crewContractId, "code", shipCrewCode, "name", "Deck Crew V1",
                "teamType", "SHIP_CREW", "headcount", 18, "pricePerDayVnd", 5000000), 201);
        UUID shipCrewId = UUID.fromString(sc.path("id").asText());
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + shipCrewId + "/approve", asm, Map.of("revision", 0), 200);

        var hk = expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm, Map.of(
                "contractId", crewContractId, "code", "HK-" + suffix().toUpperCase(), "name", "HK Crew V1",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 12, "pricePerDayVnd", 3000000), 201);
        UUID hkCrewId = UUID.fromString(hk.path("id").asText());
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + hkCrewId + "/approve", asm, Map.of("revision", 0), 200);

        // Create DRAFT cruise and configure all required sections so planningReady = true
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        var cruise = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", "CR21-" + suffix().toUpperCase()), Map.entry("title", "Clean021 Cruise"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", depDate + "T01:00:00Z"), Map.entry("returnAt", retDate + "T10:00:00Z"),
                Map.entry("saleOpenAt", depDate.minusDays(20) + "T00:00:00Z"), Map.entry("saleCloseAt", depDate.minusDays(1) + "T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201);
        UUID cruiseId = UUID.fromString(cruise.path("id").asText());

        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm,
                Map.of("managerUserId", asm.id(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", ctId, "roomPriceVnd", 8000000), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", p1Id, "arrivalAt", depDate + "T01:00:00Z",
                        "departureAt", retDate + "T10:00:00Z", "shipPortFeeVnd", 1000000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm,
                Map.of("teamRole", "SHIP_CREW", "supplierTeamId", shipCrewId, "contractId", crewContractId), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm,
                Map.of("teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", hkCrewId, "contractId", crewContractId), 200);
        var co = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm,
                Map.of("offeringId", offId, "rateId", rateId), 201);
        UUID coId = UUID.fromString(co.path("id").asText());
        expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "PKG-" + suffix().toUpperCase(), "name", "Standard Pkg",
                "cruiseOfferingIds", List.of(coId)), 201);

        return new Fixture(asm, finance, ops, cm, svcUser, svcSupId, svcContractId, offId, rateId,
                crewSupId, crewContractId, shipCrewId, shipCrewCode, hkCrewId, cruiseId);
    }

    private List<String> blockerCodes(JsonNode readiness) {
        var list = new ArrayList<String>();
        for (JsonNode b : readiness.path("blockers")) {
            list.add(b.path("code").asText());
        }
        return list;
    }

    private String cruiseStatus(UUID cruiseId) {
        return jdbc.queryForObject("SELECT status FROM casms_core.cruise WHERE id = ?", String.class, cruiseId);
    }

    private long cruiseRevision(UUID cruiseId) {
        return jdbc.queryForObject("SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
    }

    private record Actor(UUID id, String username, String token) {}

    private UUID createActiveSupplier(Actor asm, String kind, List<String> capabilities) throws Exception {
        var sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "SP21-" + suffix().toUpperCase(), "name", "Sup " + suffix(), "kind", kind), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        var capRes = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", capabilities, "revision", 0), 200);
        expect("POST", "/api/suppliers/" + id + "/activate", asm,
                Map.of("revision", capRes.path("revision").asLong()), 200);
        return id;
    }

    private UUID createApprovedContract(Actor asm, Actor ops, UUID supId, LocalDate from, LocalDate to) throws Exception {
        var c = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "CT21-" + suffix().toUpperCase(),
                "validFrom", from.toString(), "validTo", to.toString(),
                "signedOn", from.minusDays(1).toString(),
                "documentRef", "DOC-" + suffix(), "terms", "Contract terms"), 201);
        UUID id = UUID.fromString(c.path("id").asText());
        var sub = expect("POST", "/api/suppliers/" + supId + "/contracts/" + id + "/submit",
                asm, Map.of("revision", 0), 200);
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + id + "/approve",
                ops, Map.of("revision", sub.path("revision").asLong()), 200);
        return id;
    }

    private UUID createApprovedRate(Actor supUser, Actor asm, UUID supId, UUID contractId, UUID offId,
                                    BigDecimal price, BigDecimal comm, LocalDate from, LocalDate to) throws Exception {
        var r = expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", supUser, Map.of(
                "offeringId", offId, "priceVnd", price, "commissionRate", comm,
                "effectiveFrom", from.toString(), "effectiveTo", to.toString()), 201);
        UUID id = UUID.fromString(r.path("id").asText());
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + contractId + "/rates/" + id + "/approve",
                asm, Map.of("revision", 0), 200);
        return id;
    }

    private Actor seedUser(HumanRole role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "c021_" + role.name().toLowerCase() + "_" + suffix();
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """, id, username, passwords.encode(PASSWORD), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        return new Actor(id, username, login(username, PASSWORD));
    }

    private Actor seedOps() throws Exception {
        var ops = seedUser(HumanRole.OPERATIONS_MANAGER, null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String cap : FLEET) {
            ddl.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    ops.id(), cap);
        }
        return ops;
    }

    private String login(String username, String password) throws Exception {
        var res = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", password), 200);
        return res.path("accessToken").asText();
    }

    private int rawStatus(String method, String path, Actor actor, Object body) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null && actor.token() != null) {
            req.header("Authorization", "Bearer " + actor.token());
        }
        HttpRequest.BodyPublisher pub = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        req.method(method, pub);
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null && actor.token() != null) {
            req.header("Authorization", "Bearer " + actor.token());
        }
        HttpRequest.BodyPublisher pub = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        req.method(method, pub);
        HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode())
                .withFailMessage("%s %s expected %d but was %d: %s", method, path, expectedStatus, res.statusCode(), res.body())
                .isEqualTo(expectedStatus);
        return (res.body() == null || res.body().isBlank()) ? json.createObjectNode() : json.readTree(res.body());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
