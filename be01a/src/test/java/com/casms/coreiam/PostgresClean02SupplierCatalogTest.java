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
class PostgresClean02SupplierCatalogTest {
    private static final String PASSWORD = "Clean02#Password2026!";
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
    void a01ToA09AndA24AndA29DomainEnumsCapabilitiesLifecycleTenantIsolationAndNoHr() throws Exception {
        // A01 & A02: Canonical SupplierKind (2) and TeamType (2)
        assertThat(CatalogInput.SupplierKind.values()).containsExactlyInAnyOrder(
                CatalogInput.SupplierKind.SERVICE_ACTIVITY, CatalogInput.SupplierKind.CREW);
        assertThat(CatalogInput.TeamType.values()).containsExactlyInAnyOrder(
                CatalogInput.TeamType.SHIP_CREW, CatalogInput.TeamType.HOUSEKEEPING_CREW);
        assertThat(CatalogInput.Capability.values()).containsExactlyInAnyOrder(
                CatalogInput.Capability.ONBOARD_SERVICE, CatalogInput.Capability.ONBOARD_ACTIVITY,
                CatalogInput.Capability.SHORE_ACTIVITY, CatalogInput.Capability.SHIP_CREW,
                CatalogInput.Capability.HOUSEKEEPING_CREW);

        // A29: Zero supplier employee/roster/payroll tables exist in casms_core
        Integer hrTables = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'casms_core'
                  AND (table_name LIKE '%employee%' OR table_name LIKE '%roster%' OR table_name LIKE '%payroll%')
                """, Integer.class);
        assertThat(hrTables).isZero();

        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var ops = seedOps();
        var cm = seedUser(HumanRole.CRUISE_MANAGER, null);
        var shipMgr = seedUser(HumanRole.SHIP_MANAGER, null);
        var passenger = seedUser(HumanRole.PASSENGER, null);

        // A03 & A04 & A07: Supplier DRAFT -> capability -> ACTIVE -> reject incompatible capability & kind change
        var svcSup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "SVC-" + suffix().toUpperCase(), "name", "Svc Sup " + suffix(),
                "kind", "SERVICE_ACTIVITY", "contactName", "Alice",
                "contactEmail", "alice@example.com", "contactPhone", "0901000001"), 201);
        UUID svcId = UUID.fromString(svcSup.path("id").asText());
        assertThat(svcSup.path("status").asText()).isEqualTo("DRAFT");

        // Cannot activate without capability
        expect("POST", "/api/suppliers/" + svcId + "/activate", asm, Map.of("revision", 0), 409);
        // A04: SERVICE_ACTIVITY rejects SHIP_CREW capability
        expect("PUT", "/api/suppliers/" + svcId + "/capabilities", asm,
                Map.of("capabilities", List.of("SHIP_CREW"), "revision", 0), 409);

        // A03: Assign ONBOARD_SERVICE & activate
        var caps = expect("PUT", "/api/suppliers/" + svcId + "/capabilities", asm,
                Map.of("capabilities", List.of("ONBOARD_SERVICE", "SHORE_ACTIVITY"), "revision", 0), 200);
        long rev = caps.path("revision").asLong();
        var activeSup = expect("POST", "/api/suppliers/" + svcId + "/activate", asm, Map.of("revision", rev), 200);
        assertThat(activeSup.path("status").asText()).isEqualTo("ACTIVE");
        rev = activeSup.path("revision").asLong();

        // A06: Cannot change SupplierKind when capabilities exist
        expect("PATCH", "/api/suppliers/" + svcId, asm, Map.of(
                "name", "Changed", "kind", "CREW", "contactName", "Alice",
                "contactEmail", "alice@example.com", "contactPhone", "0901000001", "revision", rev), 409);

        // Create second supplier (CREW) & verify incompatible capability rejected
        var crewSup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "CRW-" + suffix().toUpperCase(), "name", "Crew Sup " + suffix(), "kind", "CREW"), 201);
        UUID crewId = UUID.fromString(crewSup.path("id").asText());
        expect("PUT", "/api/suppliers/" + crewId + "/capabilities", asm,
                Map.of("capabilities", List.of("ONBOARD_SERVICE"), "revision", 0), 409);
        var crewCaps = expect("PUT", "/api/suppliers/" + crewId + "/capabilities", asm,
                Map.of("capabilities", List.of("SHIP_CREW", "HOUSEKEEPING_CREW"), "revision", 0), 200);
        expect("POST", "/api/suppliers/" + crewId + "/activate", asm,
                Map.of("revision", crewCaps.path("revision").asLong()), 200);

        // Create supplier users for A & B
        var supUserA = seedUser(HumanRole.SUPPLIER, svcId);
        var supUserB = seedUser(HumanRole.SUPPLIER, crewId);

        // A05: Create offering under ONBOARD_SERVICE -> cannot remove ONBOARD_SERVICE capability while in use
        var off = expect("POST", "/api/supplier/me/offerings", supUserA, Map.of(
                "code", "OFF-" + suffix().toUpperCase(), "name", "Spa Package",
                "kind", "SERVICE", "locationType", "ONBOARD",
                "capacity", 30, "durationMinutes", 60, "requiresReservation", true), 201);
        UUID offId = UUID.fromString(off.path("id").asText());
        expect("PUT", "/api/suppliers/" + svcId + "/capabilities", asm,
                Map.of("capabilities", List.of("SHORE_ACTIVITY"), "revision", rev), 409);

        // A08: Supplier B cannot read or mutate Supplier A's profile or offering
        expect("GET", "/api/suppliers/" + svcId, supUserB, null, 404);
        expect("GET", "/api/supplier/me/offerings/" + offId, supUserB, null, 404);

        // A09: Supplier cannot approve own contract or commercial rate
        LocalDate today = LocalDate.now(CatalogTime.BUSINESS_ZONE);
        var contract = expect("POST", "/api/suppliers/" + svcId + "/contracts", asm, Map.of(
                "code", "K-" + suffix().toUpperCase(),
                "validFrom", today.minusDays(5).toString(),
                "validTo", today.plusMonths(6).toString(),
                "signedOn", today.minusDays(5).toString(),
                "documentRef", "DOC-1", "terms", "Standard terms"), 201);
        UUID contractId = UUID.fromString(contract.path("id").asText());
        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/approve", supUserA,
                Map.of("revision", 0), 403);

        // A24: Projection & commercial confidentiality across roles
        var cmSup = expect("GET", "/api/suppliers/" + svcId, cm, null, 200);
        assertThat(cmSup.has("contact_email")).isFalse();
        assertThat(cmSup.path("capabilities").size()).isEqualTo(2);
        var cmOfferings = expect("GET", "/api/suppliers/" + svcId + "/offerings", cm, null, 200);
        assertThat(cmOfferings.path("items").get(0).path("capacity").asInt()).isEqualTo(30);

        // SHIP_MANAGER sees CREW supplier (no contact PII), cannot see SERVICE_ACTIVITY supplier (404), cannot see contracts (403)
        expect("GET", "/api/suppliers/" + crewId, shipMgr, null, 200);
        expect("GET", "/api/suppliers/" + svcId, shipMgr, null, 404);
        expect("GET", "/api/suppliers/" + crewId + "/contracts", shipMgr, null, 403);
        // PASSENGER denied internal supplier/contracts/rates
        expect("GET", "/api/suppliers/" + svcId, passenger, null, 403);
        expect("GET", "/api/suppliers/" + svcId + "/contracts", passenger, null, 403);
        // Hard-delete of supplier blocked at SQL
        assertThatThrownBy(() -> jdbc.update("DELETE FROM casms_core.supplier WHERE id = ?", svcId))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void a10ToA19DateAwareEligibilityCrewPackagesSnapshotsAndOperationalBlockers() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        var ops = seedOps();
        var cm = seedUser(HumanRole.CRUISE_MANAGER, null);
        var shipMgr = seedUser(HumanRole.SHIP_MANAGER, null);

        LocalDate today = LocalDate.now(CatalogTime.BUSINESS_ZONE);
        // Future cruise window: today + 180d to today + 182d (3 billable days)
        LocalDate futureStart = today.plusDays(180);
        LocalDate futureEnd = today.plusDays(182);

        // Setup SERVICE_ACTIVITY supplier + TWO contracts:
        // K_NEAR: valid today-5 .. today+120 (eligible TODAY, NOT eligible for futureStart..futureEnd -> A14)
        // K_FUTURE: valid today+150 .. today+300 (NOT eligible TODAY, ELIGIBLE for futureStart..futureEnd -> A13)
        UUID svcId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var svcUser = seedUser(HumanRole.SUPPLIER, svcId);
        var off = expect("POST", "/api/supplier/me/offerings", svcUser, Map.of(
                "code", "OFF-" + suffix().toUpperCase(), "name", "Fine Dining",
                "kind", "SERVICE", "locationType", "ONBOARD",
                "capacity", 50, "durationMinutes", 90, "requiresReservation", true), 201);
        UUID offId = UUID.fromString(off.path("id").asText());
        expect("POST", "/api/supplier/me/offerings/" + offId + "/activate", svcUser, Map.of("revision", 0), 200);

        UUID kNearId = createApprovedContract(asm, finance, svcId, today.minusDays(5), today.plusDays(120));
        UUID kFutureId = createApprovedContract(asm, finance, svcId, today.plusDays(150), today.plusDays(300));

        // Propose & approve rate under K_NEAR and K_FUTURE
        UUID rateNearId = createApprovedRate(svcUser, finance, svcId, kNearId, offId,
                new BigDecimal("1000000"), new BigDecimal("0.20"), today.minusDays(5), today.plusDays(120));
        UUID rateFutureId = createApprovedRate(svcUser, finance, svcId, kFutureId, offId,
                new BigDecimal("1200000"), new BigDecimal("0.20"), today.plusDays(150), today.plusDays(300));

        // A13 & A14: Planning-window eligibility query distinguishes TODAY vs FUTURE cruise window!
        var contractsPlan = expect("GET",
                "/api/suppliers/" + svcId + "/contracts?useFrom=" + futureStart + "&useTo=" + futureEnd,
                cm, null, 200);
        JsonNode nearNode = findById(contractsPlan.path("items"), kNearId);
        JsonNode futureNode = findById(contractsPlan.path("items"), kFutureId);
        assertThat(nearNode.path("eligible").asBoolean()).isTrue();
        assertThat(nearNode.path("planning_eligible").asBoolean()).isFalse();
        assertThat(nearNode.path("planning_blocker_reason").asText()).isEqualTo("CONTRACT_DATE_OUT_OF_RANGE");

        assertThat(futureNode.path("eligible").asBoolean()).isFalse();
        assertThat(futureNode.path("planning_eligible").asBoolean()).isTrue();
        assertThat(futureNode.path("planning_blocker_reason").isNull()).isTrue();

        // planningEligibleOnly=true returns ONLY K_FUTURE
        var filteredContracts = expect("GET",
                "/api/suppliers/" + svcId + "/contracts?useFrom=" + futureStart + "&useTo=" + futureEnd + "&planningEligibleOnly=true",
                cm, null, 200);
        assertThat(filteredContracts.path("total").asLong()).isEqualTo(1L);
        assertThat(filteredContracts.path("items").get(0).path("id").asText()).isEqualTo(kFutureId.toString());

        // Same date-aware planning check on rates (A11, A13, A14)
        var nearRates = expect("GET",
                "/api/suppliers/" + svcId + "/contracts/" + kNearId + "/rates?useFrom=" + futureStart + "&useTo=" + futureEnd,
                cm, null, 200);
        assertThat(nearRates.path("items").get(0).path("eligible").asBoolean()).isTrue();
        assertThat(nearRates.path("items").get(0).path("planning_eligible").asBoolean()).isFalse();

        var futureRates = expect("GET",
                "/api/suppliers/" + svcId + "/contracts/" + kFutureId + "/rates?useFrom=" + futureStart + "&useTo=" + futureEnd,
                cm, null, 200);
        assertThat(futureRates.path("items").get(0).path("eligible").asBoolean()).isFalse();
        assertThat(futureRates.path("items").get(0).path("planning_eligible").asBoolean()).isTrue();

        // Setup CREW supplier + contract covering today..futureEnd+30 + SHIP_CREW & HOUSEKEEPING_CREW teams
        UUID crewId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW", "HOUSEKEEPING_CREW"));
        UUID kCrewId = createApprovedContract(asm, finance, crewId, today.minusDays(5), today.plusDays(250));
        var shipCrewV1 = expect("POST", "/api/suppliers/" + crewId + "/teams", asm, Map.of(
                "contractId", kCrewId, "code", "SC-" + suffix().toUpperCase(), "name", "Deck Crew V1",
                "teamType", "SHIP_CREW", "headcount", 18, "pricePerDayVnd", 5000000), 201);
        UUID shipCrewV1Id = UUID.fromString(shipCrewV1.path("id").asText());
        expect("POST", "/api/suppliers/" + crewId + "/teams/" + shipCrewV1Id + "/approve", asm, Map.of("revision", 0), 200);

        var hkCrew = expect("POST", "/api/suppliers/" + crewId + "/teams", asm, Map.of(
                "contractId", kCrewId, "code", "HK-" + suffix().toUpperCase(), "name", "Housekeeping V1",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 12, "pricePerDayVnd", 3000000), 201);
        UUID hkCrewId = UUID.fromString(hkCrew.path("id").asText());
        expect("POST", "/api/suppliers/" + crewId + "/teams/" + hkCrewId + "/approve", asm, Map.of("revision", 0), 200);

        // Verify crew team planning eligibility query
        var teamsPlan = expect("GET",
                "/api/suppliers/" + crewId + "/teams?useFrom=" + futureStart + "&useTo=" + futureEnd + "&planningEligibleOnly=true",
                cm, null, 200);
        assertThat(teamsPlan.path("total").asLong()).isEqualTo(2L);

        // Provision ship & create DRAFT cruise for futureStart..futureEnd (3 billable days)
        UUID shipId = provisionShip(admin, shipMgr);
        UUID cruiseId = createDraftCruise(cm, shipId, futureStart, futureEnd);

        // A12 & A14: Attaching K_NEAR rate (valid today, expired before futureStart) to future cruise MUST FAIL (409)
        expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm,
                Map.of("offeringId", offId, "rateId", rateNearId), 409);

        // A13: Attaching K_FUTURE rate (not valid today, valid for futureStart..futureEnd) SUCCEEDS (201)
        expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm,
                Map.of("offeringId", offId, "rateId", rateFutureId), 201);

        // A15: Reject wrong TeamType (HOUSEKEEPING_CREW assigned as SHIP_CREW -> 409)
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm,
                Map.of("teamRole", "SHIP_CREW", "supplierTeamId", hkCrewId, "contractId", kCrewId), 409);

        // A16 & A17: Assign SHIP_CREW v1 -> headcount=18, dayRate=5,000,000, billableDays=3, totalCost=15,000,000
        var assignedTeam = expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm,
                Map.of("teamRole", "SHIP_CREW", "supplierTeamId", shipCrewV1Id, "contractId", kCrewId), 200);
        assertThat(assignedTeam.path("headcountInfo").asInt()).isEqualTo(18);
        assertThat(assignedTeam.path("billableDays").asInt()).isEqualTo(3);
        assertThat(assignedTeam.path("dayRateVnd").asLong()).isEqualTo(5_000_000L);
        assertThat(assignedTeam.path("totalCostVnd").asLong()).isEqualTo(15_000_000L);

        // Mark cruise APPROVED to test A18 (new version does not mutate snapshot) & A19 (committed blockers)
        jdbc.update("UPDATE casms_core.cruise SET status = 'APPROVED', submitted_by = ?, approved_by = ? WHERE id = ?",
                cm.id(), ops.id(), cruiseId);

        // A19: Manual terminate/retire of committed contract, rate, offering, or crew team blocked with 409 OPERATIONAL_BLOCKER
        var termErr = expect("POST", "/api/suppliers/" + svcId + "/contracts/" + kFutureId + "/terminate",
                finance, Map.of("revision", 2), 409);
        assertThat(termErr.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");
        assertThat(termErr.path("blockers").get(0).path("entityId").asText()).isEqualTo(cruiseId.toString());

        long rateFutureRev = jdbc.queryForObject("SELECT revision FROM casms_core.contract_offering WHERE id = ?", Long.class, rateFutureId);
        var rateRetireErr = expect("POST", "/api/suppliers/" + svcId + "/contracts/" + kFutureId + "/rates/" + rateFutureId + "/retire",
                finance, Map.of("revision", rateFutureRev), 409);
        assertThat(rateRetireErr.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");

        var offRetireErr = expect("POST", "/api/supplier/me/offerings/" + offId + "/retire",
                svcUser, Map.of("revision", 1), 409);
        assertThat(offRetireErr.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");

        var teamRetireErr = expect("POST", "/api/suppliers/" + crewId + "/teams/" + shipCrewV1Id + "/retire",
                asm, Map.of("revision", 1), 409);
        assertThat(teamRetireErr.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");

        // A18: Approving a NEW version (v2, price 6,500,000, headcount 20) succeeds & retires v1 in catalog
        // WITHOUT mutating the APPROVED cruise's immutable snapshot (still 5,000,000 * 3 = 15,000,000, headcount 18)!
        var shipCrewV2 = expect("POST", "/api/suppliers/" + crewId + "/teams", asm, Map.of(
                "contractId", kCrewId, "code", shipCrewV1.path("code").asText(), "name", "Deck Crew V2",
                "teamType", "SHIP_CREW", "headcount", 20, "pricePerDayVnd", 6500000,
                "previousTeamId", shipCrewV1Id), 201);
        UUID shipCrewV2Id = UUID.fromString(shipCrewV2.path("id").asText());
        expect("POST", "/api/suppliers/" + crewId + "/teams/" + shipCrewV2Id + "/approve", asm, Map.of("revision", 0), 200);

        var snapRow = jdbc.queryForMap("SELECT supplier_team_id, headcount_info, day_rate_vnd, total_cost_vnd FROM casms_core.cruise_team WHERE cruise_id = ? AND team_role = 'SHIP_CREW'", cruiseId);
        assertThat(snapRow.get("supplier_team_id")).isEqualTo(shipCrewV1Id);
        assertThat(((Number) snapRow.get("headcount_info")).intValue()).isEqualTo(18);
        assertThat(((Number) snapRow.get("day_rate_vnd")).longValue()).isEqualTo(5_000_000L);
        assertThat(((Number) snapRow.get("total_cost_vnd")).longValue()).isEqualTo(15_000_000L);

        // Once cruise is COMPLETED, historical dependency does NOT block retiring offering/rate/contract
        jdbc.update("UPDATE casms_core.cruise SET status = 'COMPLETED' WHERE id = ?", cruiseId);
        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + kFutureId + "/rates/" + rateFutureId + "/retire",
                finance, Map.of("revision", rateFutureRev), 200);
        expect("POST", "/api/supplier/me/offerings/" + offId + "/retire",
                svcUser, Map.of("revision", 1), 200);
    }

    @Test
    void a20ToA23AndA25IamIntegrationRollbackSessionInvalidationAndConcurrency() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        var ops = seedOps();
        var cm = seedUser(HumanRole.CRUISE_MANAGER, null);
        var shipMgr = seedUser(HumanRole.SHIP_MANAGER, null);

        // Create ACTIVE supplier with an ACTIVE user (having pending reset token) + a PENDING invited user + an ACTIVE contract
        UUID supId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var activeSupUser = seedUser(HumanRole.SUPPLIER, supId);
        String oldJwt = activeSupUser.token();
        var pendingInv = expect("POST", "/api/admin/users", admin,
                Map.of("username", "sup_pend_" + suffix(), "role", "SUPPLIER", "supplierId", supId), 201);
        UUID pendingUserId = UUID.fromString(pendingInv.path("userId").asText());
        String pendingToken = pendingInv.path("token").asText();

        var resetInv = expect("POST", "/api/admin/users/" + activeSupUser.id() + "/reset", admin, null, 200);
        String resetToken = resetInv.path("token").asText();

        LocalDate today = LocalDate.now(CatalogTime.BUSINESS_ZONE);
        UUID activeContractId = createApprovedContract(asm, finance, supId, today.minusDays(2), today.plusDays(180));

        // A21: Deactivate supplier while ACTIVE contract exists -> blocked (409), ENTIRE transaction rolls back!
        // Users stay ACTIVE/PENDING and tokens stay intact!
        long supRev = jdbc.queryForObject("SELECT revision FROM casms_core.supplier WHERE id = ?", Long.class, supId);
        expect("POST", "/api/suppliers/" + supId + "/deactivate", asm, Map.of("revision", supRev), 409);
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?", String.class, activeSupUser.id()))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?", String.class, pendingUserId))
                .isEqualTo("PENDING");
        expect("GET", "/api/auth/me", activeSupUser, null, 200);

        // Terminate contract so supplier can now be cleanly deactivated
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + activeContractId + "/terminate",
                finance, Map.of("revision", 2), 200);

        // A20 & A22: Deactivate supplier -> disables ACTIVE & PENDING users, revokes tokens, invalidates old JWT immediately
        var deactivated = expect("POST", "/api/suppliers/" + supId + "/deactivate", asm, Map.of("revision", supRev), 200);
        assertThat(deactivated.path("status").asText()).isEqualTo("INACTIVE");
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?", String.class, activeSupUser.id()))
                .isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?", String.class, pendingUserId))
                .isEqualTo("DISABLED");
        expect("GET", "/api/auth/me", new Actor(activeSupUser.id(), activeSupUser.username(), oldJwt), null, 401);
        expect("POST", "/api/auth/activate", null, Map.of("token", pendingToken, "password", PASSWORD), 400);
        expect("POST", "/api/auth/activate", null, Map.of("token", resetToken, "password", PASSWORD), 400);

        // A23: Reactivate supplier does NOT auto-enable disabled users and does NOT restore old JWT!
        long inactiveRev = deactivated.path("revision").asLong();
        var reactivated = expect("POST", "/api/suppliers/" + supId + "/activate", asm, Map.of("revision", inactiveRev), 200);
        assertThat(reactivated.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?", String.class, activeSupUser.id()))
                .isEqualTo("DISABLED");
        expect("GET", "/api/auth/me", new Actor(activeSupUser.id(), activeSupUser.username(), oldJwt), null, 401);
        expect("POST", "/api/auth/login", null, Map.of("username", activeSupUser.username(), "password", PASSWORD), 401);

        // ADMIN explicitly enables user -> new login succeeds, old JWT STILL rejected (401)
        expect("POST", "/api/admin/users/" + activeSupUser.id() + "/enable", admin, null, 200);
        expect("GET", "/api/auth/me", new Actor(activeSupUser.id(), activeSupUser.username(), oldJwt), null, 401);
        String freshJwt = login(activeSupUser.username(), PASSWORD);
        expect("GET", "/api/auth/me", new Actor(activeSupUser.id(), activeSupUser.username(), freshJwt), null, 200);

        // A25: Concurrent contract terminate vs attach team to DRAFT cruise (serialized by identity_write_lock)
        UUID crewId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW"));
        UUID kRaceId = createApprovedContract(asm, finance, crewId, today.minusDays(2), today.plusDays(200));
        var team = expect("POST", "/api/suppliers/" + crewId + "/teams", asm, Map.of(
                "contractId", kRaceId, "code", "RC-" + suffix().toUpperCase(), "name", "Race Crew",
                "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 4000000), 201);
        UUID teamId = UUID.fromString(team.path("id").asText());
        expect("POST", "/api/suppliers/" + crewId + "/teams/" + teamId + "/approve", asm, Map.of("revision", 0), 200);

        UUID shipId = provisionShip(admin, shipMgr);
        UUID cruiseId = createDraftCruise(cm, shipId, today.plusDays(30), today.plusDays(32));

        var pool = Executors.newFixedThreadPool(2);
        try {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            var fTerminate = CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return rawStatus("POST", "/api/suppliers/" + crewId + "/contracts/" + kRaceId + "/terminate",
                            finance, Map.of("revision", 2));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            var fAttach = CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return rawStatus("PUT", "/api/cruises/" + cruiseId + "/teams", cm,
                            Map.of("teamRole", "SHIP_CREW", "supplierTeamId", teamId, "contractId", kRaceId));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            int termCode = fTerminate.get(10, TimeUnit.SECONDS);
            int attachCode = fAttach.get(10, TimeUnit.SECONDS);
            // Either attach won first (200) then terminate succeeded on DRAFT (200), OR terminate won first (200) and attach failed (409)
            assertThat(termCode).isEqualTo(200);
            assertThat(Set.of(200, 409)).contains(attachCode);
        } finally {
            pool.shutdownNow();
        }
    }

    private record Actor(UUID id, String username, String token) {}

    private UUID createActiveSupplier(Actor asm, String kind, List<String> capabilities) throws Exception {
        var sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "SP-" + suffix().toUpperCase(), "name", "Supplier " + suffix(), "kind", kind), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        var capRes = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", capabilities, "revision", 0), 200);
        expect("POST", "/api/suppliers/" + id + "/activate", asm,
                Map.of("revision", capRes.path("revision").asLong()), 200);
        return id;
    }

    private UUID createApprovedContract(Actor asm, Actor ops, UUID supId, LocalDate from, LocalDate to) throws Exception {
        var c = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "CT-" + suffix().toUpperCase(),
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

    private UUID provisionShip(Actor admin, Actor shipMgr) throws Exception {
        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 50,
                        "geometry", Map.of("worldMatrix", IDENTITY))));
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", "M2-" + suffix().toUpperCase(), "name", "Clean02 Model " + suffix(), "manifest", manifest), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String shipCode = "S2-" + suffix().toUpperCase();
        var ship = expect("POST", "/api/ships", shipMgr, Map.of(
                "code", shipCode, "name", "Clean02 Ship " + suffix(), "modelVersionId", verId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80), 201);
        return UUID.fromString(ship.path("id").asText());
    }

    private UUID createDraftCruise(Actor cm, UUID shipId, LocalDate depDate, LocalDate retDate) throws Exception {
        String dep = depDate + "T01:00:00Z";
        String ret = retDate + "T10:00:00Z";
        String saleOpen = depDate.minusDays(20) + "T00:00:00Z";
        String saleClose = depDate.minusDays(1) + "T00:00:00Z";
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc);
        var cruise = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", "C2-" + suffix().toUpperCase()), Map.entry("title", "Clean02 Cruise " + suffix()), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep), Map.entry("returnAt", ret),
                Map.entry("saleOpenAt", saleOpen), Map.entry("saleCloseAt", saleClose),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 30)), 201);
        return UUID.fromString(cruise.path("id").asText());
    }

    private Actor seedUser(HumanRole role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "c02_" + role.name().toLowerCase() + "_" + suffix();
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

    private JsonNode findById(JsonNode items, UUID id) {
        for (JsonNode n : items) {
            if (id.toString().equals(n.path("id").asText())) return n;
        }
        throw new AssertionError("Missing item " + id);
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
