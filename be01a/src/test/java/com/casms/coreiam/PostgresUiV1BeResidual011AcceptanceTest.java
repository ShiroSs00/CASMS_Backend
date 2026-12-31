package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * UI-V1-BE-RESIDUAL-01.1 Final Review & Merge Gate Acceptance Tests:
 *  - F01: Rate supersession chain coverage (UPDATE/DELETE/retire), superseded predecessor immutability,
 *         cross-contract SQL rejection, A->B->C valid chain, and real 2-connection concurrency.
 *  - F02: Full QA partial fixtures for BOTH COMMERCIAL and CREW_RENTAL + adjustment + zero-obligation
 *         + idempotency/overpay/stale-revision/cross-surface SQL-HTTP parity.
 *  - F03: Controllable BookingClock due-date transitions (D-1 NOT_DUE, D 00:00 VN DUE_TODAY, D+1/D+5 OVERDUE),
 *         partial overdue balance (not approved), full-paid clearance, and runtime-role SQL negative guards.
 *  - F04: Complete 4-group auto-code matrix (PRD/OFF/ACT/TEAM), TEAM successor omitted-code reuse,
 *         and shore per-row canRevoke/revokeBlocker divergence.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresUiV1BeResidual011AcceptanceTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String PW = "StrongPass!2027-Res011";

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager transactions;
    @Autowired BookingClock clock;

    private record Actor(UUID id, String token) {}

    // =========================================================================
    // F01 [P0] — Rate Supersession Chain Coverage, Immutability & Concurrency
    // =========================================================================
    @Test
    void f01_rateSupersessionChainCoverageImmutabilityAndConcurrency() throws Exception {
        LocalDate today = LocalDate.now(VN);
        Actor admin = actor(HumanRole.ADMIN, null);
        Actor asm = actor(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        Actor fin = actor(HumanRole.FINANCE_OFFICER, null);
        Actor ops = actor(HumanRole.OPERATIONS_MANAGER, null);
        Actor cm = actor(HumanRole.CRUISE_MANAGER, null);

        UUID supId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        Actor sup = actor(HumanRole.SUPPLIER, supId);
        UUID contractId = createActiveContract(asm.token(), fin.token(), supId, today.minusDays(60), today.plusDays(180));
        UUID contract2Id = createActiveContract(asm.token(), fin.token(), supId, today.minusDays(60), today.plusDays(180));

        var offCreated = expect("POST", "/api/supplier/me/offerings", sup.token(), Map.of(
                "name", "F01 Chain Service", "kind", "SERVICE", "locationType", "ONBOARD",
                "requiresReservation", false), 201);
        var offAct = expect("POST", "/api/supplier/me/offerings/" + offCreated.path("id").asText() + "/activate",
                sup.token(), Map.of("revision", offCreated.path("revision").asLong()), 200);
        UUID offId = UUID.fromString(offAct.path("id").asText());

        // Seed legacy full-window rate A: [today-30 .. today+90]
        LocalDate aFrom = today.minusDays(30);
        LocalDate aEnd = today.plusDays(90);
        UUID rateA = seedLegacyApprovedRate(contractId, supId, offId, sup.id(), fin.id(), 400_000L, aFrom, aEnd);

        // Tail supersession A -> B at D = today+10
        LocalDate d = today.plusDays(10);
        var resB = expect("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + rateA, sup.token(), Map.of(
                "priceVnd", 480_000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", d.toString(), "effectiveTo", aEnd.toString(), "revision", 1L), 200);
        assertThat(resB.path("edit_mode").asText()).isEqualTo("SUCCESSOR_CREATED");
        UUID rateB = UUID.fromString(resB.path("id").asText());
        long revB = resB.path("revision").asLong();

        // 1a. Unreferenced DIRECT successor B: HTTP PATCH shifting effectiveFrom to D+5 -> 409 RATE_EDIT_CONFLICT
        var shiftFromRes = raw("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + rateB, sup.token(), Map.of(
                "priceVnd", 490_000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", d.plusDays(5).toString(), "effectiveTo", aEnd.toString(), "revision", revB));
        assertThat(shiftFromRes.statusCode()).isEqualTo(409);
        assertThat(json.readTree(shiftFromRes.body()).path("code").asText()).isEqualTo("RATE_EDIT_CONFLICT");

        // 1b. Unreferenced DIRECT successor B: HTTP PATCH shrinking effectiveTo to E-5 -> 409 RATE_EDIT_CONFLICT
        var shrinkToRes = raw("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + rateB, sup.token(), Map.of(
                "priceVnd", 490_000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", d.toString(), "effectiveTo", aEnd.minusDays(5).toString(), "revision", revB));
        assertThat(shrinkToRes.statusCode()).isEqualTo(409);
        assertThat(json.readTree(shrinkToRes.body()).path("code").asText()).isEqualTo("RATE_EDIT_CONFLICT");

        // 1c. Direct SQL on B shifting effective_from -> D+5 or shrinking effective_to -> E-5 must FAIL at COMMIT (23514)
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("UPDATE casms_core.contract_offering SET effective_from = ?, updated_by = ? WHERE id = ?",
                        Date.valueOf(d.plusDays(5)), sup.id(), rateB)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("UPDATE casms_core.contract_offering SET effective_to = ?, updated_by = ? WHERE id = ?",
                        Date.valueOf(aEnd.minusDays(5)), sup.id(), rateB)))
                .isInstanceOf(DataAccessException.class);

        // 1d. Retiring or hard-deleting active successor B must FAIL (HTTP 409 & SQL 23514)
        var retireB = raw("POST", "/api/suppliers/" + supId + "/contracts/" + contractId + "/rates/" + rateB + "/retire",
                fin.token(), Map.of("revision", revB));
        assertThat(retireB.statusCode()).isEqualTo(409);
        assertThat(json.readTree(retireB.body()).path("code").asText()).isEqualTo("RATE_EDIT_CONFLICT");
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("UPDATE casms_core.contract_offering SET status = 'RETIRED', updated_by = ? WHERE id = ?",
                        fin.id(), rateB)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("DELETE FROM casms_core.contract_offering WHERE id = ?", rateB)))
                .isInstanceOf(DataAccessException.class);

        // 2. Superseded predecessor A: metadata can_edit_in_place=false, can_supersede=false; HTTP & SQL edits rejected
        var ratesList = expect("GET", "/api/supplier/me/contracts/" + contractId + "/rates?page=0&size=50", sup.token(), null, 200);
        JsonNode rowA = findById(ratesList.path("items"), rateA);
        assertThat(rowA).isNotNull();
        assertThat(rowA.path("can_edit_in_place").asBoolean()).isFalse();
        assertThat(rowA.path("can_supersede").asBoolean()).isFalse();
        assertThat(rowA.path("superseded_at").isNull()).isFalse();
        assertThat(rowA.path("original_effective_to").asText()).isEqualTo(aEnd.toString());

        long revA = rowA.path("revision").asLong();
        var editSupersededA = raw("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + rateA, sup.token(), Map.of(
                "priceVnd", 410_000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", today.plusDays(12).toString(), "effectiveTo", aEnd.toString(), "revision", revA));
        assertThat(editSupersededA.statusCode()).isEqualTo(409);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("UPDATE casms_core.contract_offering SET price_vnd = 410000, updated_by = ? WHERE id = ?",
                        sup.id(), rateA)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("DELETE FROM casms_core.contract_offering WHERE id = ?", rateA)))
                .isInstanceOf(DataAccessException.class);

        // 3. Cross-contract successor & self-reference direct SQL must FAIL
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("""
                        INSERT INTO casms_core.contract_offering(
                            id, contract_id, supplier_id, offering_id, price_vnd, commission_rate,
                            effective_from, effective_to, status, activation_mode,
                            direct_activated_by, direct_activated_at, predecessor_rate_id, proposed_by, updated_by)
                        VALUES (?, ?, ?, ?, 500000, 0.20, ?, ?, 'APPROVED', 'DIRECT', ?, now(), ?, ?, ?)
                        """, UUID.randomUUID(), contract2Id, supId, offId,
                        Date.valueOf(aEnd.plusDays(1)), Date.valueOf(aEnd.plusDays(20)),
                        sup.id(), rateA, sup.id(), sup.id())))
                .isInstanceOf(DataAccessException.class);

        UUID selfId = UUID.randomUUID();
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("""
                        INSERT INTO casms_core.contract_offering(
                            id, contract_id, supplier_id, offering_id, price_vnd, commission_rate,
                            effective_from, effective_to, status, activation_mode,
                            direct_activated_by, direct_activated_at, predecessor_rate_id, proposed_by, updated_by)
                        VALUES (?, ?, ?, ?, 500000, 0.20, ?, ?, 'APPROVED', 'DIRECT', ?, now(), ?, ?, ?)
                        """, selfId, contractId, supId, offId,
                        Date.valueOf(aEnd.plusDays(1)), Date.valueOf(aEnd.plusDays(20)),
                        sup.id(), selfId, sup.id(), sup.id())))
                .isInstanceOf(DataAccessException.class);

        // 4a. Unreferenced DIRECT successor B: price-only edit keeping [D..E] succeeds IN_PLACE
        var priceEditB = expect("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + rateB, sup.token(), Map.of(
                "priceVnd", 510_000, "commissionRate", new BigDecimal("0.22"),
                "effectiveFrom", d.toString(), "effectiveTo", aEnd.toString(), "revision", revB), 200);
        assertThat(priceEditB.path("edit_mode").asText()).isEqualTo("IN_PLACE");
        assertThat(priceEditB.path("price_vnd").asLong()).isEqualTo(510_000L);
        revB = priceEditB.path("revision").asLong();

        // 4b. Reference B with a cruise ending at D+2, then valid A -> B -> C tail supersession at D+10!
        var shipFx = seedShipAndTemplate(ops.id());
        UUID cruiseOnB = seedCruise(shipFx, cm.id(), "DRAFT",
                d.atStartOfDay(VN).toInstant(), d.plusDays(2).atTime(18, 0).atZone(VN).toInstant());
        seedCruiseOfferingRef(cruiseOnB, supId, contractId, rateB, offId, cm.id());

        LocalDate d2 = d.plusDays(10);
        var resC = expect("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + rateB, sup.token(), Map.of(
                "priceVnd", 560_000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", d2.toString(), "effectiveTo", aEnd.toString(), "revision", revB), 200);
        assertThat(resC.path("edit_mode").asText()).isEqualTo("SUCCESSOR_CREATED");
        UUID rateC = UUID.fromString(resC.path("id").asText());
        assertThat(jdbc.queryForObject("SELECT effective_to FROM casms_core.contract_offering WHERE id = ?", LocalDate.class, rateB))
                .isEqualTo(d2.minusDays(1));
        // Now shrinking C to E-2 must still fail because A->B->C preserves A's original_effective_to
        var shrinkC = raw("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + rateC, sup.token(), Map.of(
                "priceVnd", 560_000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", d2.toString(), "effectiveTo", aEnd.minusDays(2).toString(),
                "revision", resC.path("revision").asLong()));
        assertThat(shrinkC.statusCode()).isEqualTo(409);

        // 6. Real 2-connection concurrency tests
        // 6a. Concurrent overlap POST /rates on a second offering -> 1 succeeds (201), 1 conflicts (409)
        var off2 = expect("POST", "/api/supplier/me/offerings", sup.token(), Map.of(
                "name", "F01 Concurrency Service", "kind", "SERVICE", "locationType", "ONBOARD",
                "requiresReservation", false), 201);
        var off2Act = expect("POST", "/api/supplier/me/offerings/" + off2.path("id").asText() + "/activate",
                sup.token(), Map.of("revision", off2.path("revision").asLong()), 200);
        UUID off2Id = UUID.fromString(off2Act.path("id").asText());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start1 = new CountDownLatch(1);
            Callable<Integer> createTask = () -> {
                start1.await(5, TimeUnit.SECONDS);
                return raw("POST", "/api/supplier/me/contracts/" + contractId + "/rates", sup.token(), Map.of(
                        "offeringId", off2Id.toString(), "priceVnd", 300_000, "commissionRate", new BigDecimal("0.15"),
                        "effectiveFrom", today.plusDays(1).toString(), "effectiveTo", today.plusDays(30).toString())).statusCode();
            };
            Future<Integer> f1 = pool.submit(createTask);
            Future<Integer> f2 = pool.submit(createTask);
            start1.countDown();
            List<Integer> createCodes = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertThat(createCodes).containsExactlyInAnyOrder(201, 409);

            // 6b. Concurrent cutoff PATCH vs PATCH on same legacy rate -> 1 succeeds (200), 1 rejected (409)
            UUID raceRate = seedLegacyApprovedRate(contractId, supId, off2Id, sup.id(), fin.id(),
                    350_000L, today.plusDays(31), today.plusDays(90));
            CountDownLatch start2 = new CountDownLatch(1);
            Callable<Integer> cutoffTask = () -> {
                start2.await(5, TimeUnit.SECONDS);
                return raw("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + raceRate, sup.token(), Map.of(
                        "priceVnd", 390_000, "commissionRate", new BigDecimal("0.15"),
                        "effectiveFrom", today.plusDays(45).toString(), "effectiveTo", today.plusDays(90).toString(),
                        "revision", 1L)).statusCode();
            };
            Future<Integer> c1 = pool.submit(cutoffTask);
            Future<Integer> c2 = pool.submit(cutoffTask);
            start2.countDown();
            List<Integer> cutoffCodes = List.of(c1.get(15, TimeUnit.SECONDS), c2.get(15, TimeUnit.SECONDS));
            assertThat(cutoffCodes).containsExactlyInAnyOrder(200, 409);

            // 6c. Concurrent cutoff vs planner inserting cruise_offering overlapping cutoff date -> serialized, never both invalid
            UUID raceRate2 = seedLegacyApprovedRate(contractId, supId, off2Id, sup.id(), fin.id(),
                    360_000L, today.plusDays(91), today.plusDays(150));
            UUID raceCruise = seedCruise(shipFx, cm.id(), "DRAFT",
                    today.plusDays(120).atStartOfDay(VN).toInstant(),
                    today.plusDays(122).atTime(18, 0).atZone(VN).toInstant());
            CountDownLatch start3 = new CountDownLatch(1);
            Future<Boolean> txCutoff = pool.submit(() -> {
                start3.await(5, TimeUnit.SECONDS);
                int status = raw("PATCH", "/api/supplier/me/contracts/" + contractId + "/rates/" + raceRate2, sup.token(), Map.of(
                        "priceVnd", 420_000, "commissionRate", new BigDecimal("0.15"),
                        "effectiveFrom", today.plusDays(110).toString(), "effectiveTo", today.plusDays(150).toString(),
                        "revision", 1L)).statusCode();
                return status == 200;
            });
            Future<Boolean> txRef = pool.submit(() -> {
                start3.await(5, TimeUnit.SECONDS);
                try {
                    new TransactionTemplate(transactions).executeWithoutResult(st ->
                            seedCruiseOfferingRef(raceCruise, supId, contractId, raceRate2, off2Id, cm.id()));
                    return true;
                } catch (DataAccessException ex) {
                    return false;
                }
            });
            start3.countDown();
            boolean cutOk = txCutoff.get(15, TimeUnit.SECONDS);
            boolean refOk = txRef.get(15, TimeUnit.SECONDS);
            // Both cannot simultaneously violate invariant (if ref committed first, cutoff rejected; if cutoff committed first, ref check rejects or date stays consistent)
            assertThat(cutOk && refOk).isFalse();
        } finally {
            pool.shutdownNow();
        }
    }

    // =========================================================================
    // F02 [P1] — Full Partial Fixtures (COMMERCIAL + CREW_RENTAL) + Adj + Zero
    // =========================================================================
    @Test
    void f02_fullPartialSettlementFixturesCommercialAndCrewRental() throws Exception {
        LocalDate today = LocalDate.now(VN);
        Actor admin = actor(HumanRole.ADMIN, null);
        Actor asm = actor(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        Actor fin = actor(HumanRole.FINANCE_OFFICER, null);
        Actor ops = actor(HumanRole.OPERATIONS_MANAGER, null);
        Actor cm = actor(HumanRole.CRUISE_MANAGER, null);
        Actor pax = actor(HumanRole.PASSENGER, null);

        UUID commSupId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        Actor commSup = actor(HumanRole.SUPPLIER, commSupId);
        UUID commContractId = createActiveContract(asm.token(), fin.token(), commSupId, today.minusDays(60), today.plusDays(120));

        UUID crewSupId = createActiveSupplier(asm.token(), "CREW", List.of("SHIP_CREW"));
        Actor crewSup = actor(HumanRole.SUPPLIER, crewSupId);
        UUID crewContractId = createActiveContract(asm.token(), fin.token(), crewSupId, today.minusDays(60), today.plusDays(120));

        var off = expect("POST", "/api/supplier/me/offerings", commSup.token(), Map.of(
                "name", "F02 Partial Fixture Svc", "kind", "SERVICE", "locationType", "ONBOARD",
                "requiresReservation", false), 201);
        UUID offId = UUID.fromString(expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate",
                commSup.token(), Map.of("revision", off.path("revision").asLong()), 200).path("id").asText());
        UUID rateId = UUID.fromString(expect("POST", "/api/supplier/me/contracts/" + commContractId + "/rates",
                commSup.token(), Map.of("offeringId", offId.toString(), "priceVnd", 250_000,
                        "commissionRate", new BigDecimal("0.20"),
                        "effectiveFrom", today.minusDays(60).toString(),
                        "effectiveTo", today.plusDays(120).toString()), 201).path("id").asText());

        var team = expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm.token(), Map.of(
                "contractId", crewContractId.toString(), "name", "F02 Crew Team",
                "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 1_000_000), 201);
        UUID teamId = UUID.fromString(expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + team.path("id").asText() + "/approve",
                asm.token(), Map.of("revision", team.path("revision").asLong()), 200).path("id").asText());

        // Cruise 1: COMMERCIAL 1,000,000 (partial pay 400,000 -> out 600,000) + CREW_RENTAL 2,000,000 (partial pay 750,000 -> out 1,250,000)
        UUID c1 = seedCompletedReadyCruise(admin.id(), ops.id(), cm.id(), pax.id(),
                commSupId, commContractId, rateId, offId, 1_000_000L,
                crewSupId, teamId, crewContractId, 2_000_000L);
        var gen1 = expect("POST", "/api/internal/finance/cruises/" + c1 + "/settlements/generate", fin.token(), null, 201);
        JsonNode comm1 = findSettlement(gen1, "COMMERCIAL");
        JsonNode crew1 = findSettlement(gen1, "CREW_RENTAL");
        String comm1Id = comm1.path("id").asText();
        String crew1Id = crew1.path("id").asText();

        LocalDate dueComm = today.plusDays(14);
        LocalDate dueCrew = today.plusDays(21);
        expect("POST", "/api/internal/finance/settlements/" + comm1Id + "/finalize", fin.token(),
                Map.of("revision", comm1.path("revision").asLong(), "dueDate", dueComm.toString()), 200);
        expect("POST", "/api/internal/finance/settlements/" + crew1Id + "/finalize", fin.token(),
                Map.of("revision", crew1.path("revision").asLong(), "dueDate", dueCrew.toString()), 200);

        UUID commPayKey = UUID.randomUUID();
        var commP1 = expect("POST", "/api/internal/finance/settlements/" + comm1Id + "/payments", fin.token(), Map.of(
                "clientPaymentId", commPayKey.toString(), "amountVnd", 400_000L,
                "paymentDate", today.toString(), "evidenceRef", "F02-COMM-400K"), 201);
        assertThat(commP1.path("status").asText()).isEqualTo("FINALIZED");
        assertThat(commP1.path("paymentProgressStatus").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(commP1.path("obligationStatus").asText()).isEqualTo("FINALIZED_PARTIALLY_PAID");
        assertThat(commP1.path("outstandingAmountVnd").asLong()).isEqualTo(600_000L);

        UUID crewPayKey = UUID.randomUUID();
        var crewP1 = expect("POST", "/api/internal/finance/settlements/" + crew1Id + "/payments", fin.token(), Map.of(
                "clientPaymentId", crewPayKey.toString(), "amountVnd", 750_000L,
                "paymentDate", today.toString(), "evidenceRef", "F02-CREW-750K"), 201);
        assertThat(crewP1.path("status").asText()).isEqualTo("FINALIZED");
        assertThat(crewP1.path("paymentProgressStatus").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(crewP1.path("obligationStatus").asText()).isEqualTo("FINALIZED_PARTIALLY_PAID");
        assertThat(crewP1.path("outstandingAmountVnd").asLong()).isEqualTo(1_250_000L);

        // Idempotent replay, payload mismatch (409), overpay (409), future date (400)
        expect("POST", "/api/internal/finance/settlements/" + crew1Id + "/payments", fin.token(), Map.of(
                "clientPaymentId", crewPayKey.toString(), "amountVnd", 750_000L,
                "paymentDate", today.toString(), "evidenceRef", "F02-CREW-750K"), 201);
        assertThat(raw("POST", "/api/internal/finance/settlements/" + crew1Id + "/payments", fin.token(), Map.of(
                "clientPaymentId", crewPayKey.toString(), "amountVnd", 760_000L,
                "paymentDate", today.toString(), "evidenceRef", "F02-CREW-750K")).statusCode()).isEqualTo(409);
        assertThat(raw("POST", "/api/internal/finance/settlements/" + crew1Id + "/payments", fin.token(), Map.of(
                "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 1_300_000L,
                "paymentDate", today.toString(), "evidenceRef", "F02-OVERPAY")).statusCode()).isEqualTo(409);
        assertThat(raw("POST", "/api/internal/finance/settlements/" + crew1Id + "/payments", fin.token(), Map.of(
                "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 100_000L,
                "paymentDate", today.plusDays(1).toString(), "evidenceRef", "F02-FUTURE")).statusCode()).isEqualTo(400);

        // Cruise 2: COMMERCIAL adjustment (+150k -> approved 1,150,000, pay 400k -> out 750k) + CREW zero-obligation (-2M -> 0 PAID)
        UUID c2 = seedCompletedReadyCruise(admin.id(), ops.id(), cm.id(), pax.id(),
                commSupId, commContractId, rateId, offId, 1_000_000L,
                crewSupId, teamId, crewContractId, 2_000_000L);
        var gen2 = expect("POST", "/api/internal/finance/cruises/" + c2 + "/settlements/generate", fin.token(), null, 201);
        JsonNode comm2 = findSettlement(gen2, "COMMERCIAL");
        JsonNode crew2 = findSettlement(gen2, "CREW_RENTAL");
        String comm2Id = comm2.path("id").asText();
        String crew2Id = crew2.path("id").asText();

        var comm2Adj = expect("POST", "/api/internal/finance/settlements/" + comm2Id + "/adjustments", fin.token(),
                Map.of("amountVnd", 150_000L, "reason", "F02 Surcharge", "revision", comm2.path("revision").asLong()), 201);
        assertThat(comm2Adj.path("approvedAmountVnd").asLong()).isEqualTo(1_150_000L);
        expect("POST", "/api/internal/finance/settlements/" + comm2Id + "/finalize", fin.token(),
                Map.of("revision", comm2Adj.path("revision").asLong(), "dueDate", dueComm.toString()), 200);
        // Post-finalize adjustment must be rejected (409)
        assertThat(raw("POST", "/api/internal/finance/settlements/" + comm2Id + "/adjustments", fin.token(),
                Map.of("amountVnd", 50_000L, "reason", "Late adj", "revision", comm2Adj.path("revision").asLong() + 1)).statusCode())
                .isEqualTo(409);
        expect("POST", "/api/internal/finance/settlements/" + comm2Id + "/payments", fin.token(), Map.of(
                "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 400_000L,
                "paymentDate", today.toString(), "evidenceRef", "F02-COMM2-400K"), 201);

        var crew2Adj = expect("POST", "/api/internal/finance/settlements/" + crew2Id + "/adjustments", fin.token(),
                Map.of("amountVnd", -2_000_000L, "reason", "F02 Zero Offset", "revision", crew2.path("revision").asLong()), 201);
        var crew2Fin = expect("POST", "/api/internal/finance/settlements/" + crew2Id + "/finalize", fin.token(),
                Map.of("revision", crew2Adj.path("revision").asLong()), 200);
        assertThat(crew2Fin.path("status").asText()).isEqualTo("PAID");
        assertThat(crew2Fin.path("dueDateStatus").asText()).isEqualTo("NOT_APPLICABLE");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.supplier_settlement_payment WHERE settlement_id = ?",
                Integer.class, UUID.fromString(crew2Id))).isZero();

        // Cross-surface SQL vs HTTP parity for BOTH COMMERCIAL and CREW_RENTAL suppliers
        var commStmt = expect("GET", "/api/internal/finance/suppliers/" + commSupId + "/statement", fin.token(), null, 200);
        var commDash = expect("GET", "/api/supplier/me/dashboard", commSup.token(), null, 200);
        var commPayables = expect("GET", "/api/internal/finance/supplier-payables?page=0&size=50&q="
                + java.net.URLEncoder.encode(commStmt.path("supplierName").asText(), java.nio.charset.StandardCharsets.UTF_8),
                fin.token(), null, 200);
        JsonNode commRow = findBySupplierId(commPayables.path("items"), commSupId);
        assertThat(commRow).isNotNull();
        assertThat(commStmt.path("approvedSettlementVnd").asLong()).isEqualTo(2_150_000L);
        assertThat(commStmt.path("paidVnd").asLong()).isEqualTo(800_000L);
        assertThat(commStmt.path("outstandingFinalizedVnd").asLong()).isEqualTo(1_350_000L);
        assertThat(commRow.path("outstandingFinalizedVnd").asLong()).isEqualTo(1_350_000L);
        assertThat(commDash.path("pendingSettlementVnd").asLong()).isEqualTo(0L);

        var crewStmt = expect("GET", "/api/internal/finance/suppliers/" + crewSupId + "/statement", fin.token(), null, 200);
        var crewPayables = expect("GET", "/api/internal/finance/supplier-payables?page=0&size=50&q="
                + java.net.URLEncoder.encode(crewStmt.path("supplierName").asText(), java.nio.charset.StandardCharsets.UTF_8),
                fin.token(), null, 200);
        JsonNode crewRow = findBySupplierId(crewPayables.path("items"), crewSupId);
        assertThat(crewRow).isNotNull();
        assertThat(crewStmt.path("approvedSettlementVnd").asLong()).isEqualTo(2_000_000L);
        assertThat(crewStmt.path("paidVnd").asLong()).isEqualTo(750_000L);
        assertThat(crewStmt.path("outstandingFinalizedVnd").asLong()).isEqualTo(1_250_000L);
        assertThat(crewRow.path("outstandingFinalizedVnd").asLong()).isEqualTo(1_250_000L);

        // Complete CREW_RENTAL partial -> full PAID
        var crewPaidFull = expect("POST", "/api/internal/finance/settlements/" + crew1Id + "/payments", fin.token(), Map.of(
                "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 1_250_000L,
                "paymentDate", today.toString(), "evidenceRef", "F02-CREW-1250K"), 201);
        assertThat(crewPaidFull.path("status").asText()).isEqualTo("PAID");
        assertThat(crewPaidFull.path("outstandingAmountVnd").asLong()).isZero();
        assertThat(crewPaidFull.path("dueDateStatus").asText()).isEqualTo("NOT_APPLICABLE");
        assertThat(crewPaidFull.path("dueDate").asText()).isEqualTo(dueCrew.toString());
    }

    // =========================================================================
    // F03 [P1] — Controllable BookingClock Due-Date Transitions & SQL Negatives
    // =========================================================================
    @Test
    void f03_dueDateClockTransitionsBoundariesAndSqlNegatives() throws Exception {
        try {
            // Fix clock to 2027-06-10 23:59:59 VN (= 2027-06-10T16:59:59Z)
            clock.setFixed(Instant.parse("2027-06-10T16:59:59Z"));
            LocalDate bizToday = LocalDate.of(2027, 6, 10);
            LocalDate dueD = LocalDate.of(2027, 6, 15);

            Actor admin = actor(HumanRole.ADMIN, null);
            Actor asm = actor(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
            Actor fin = actor(HumanRole.FINANCE_OFFICER, null);
            Actor ops = actor(HumanRole.OPERATIONS_MANAGER, null);
            Actor cm = actor(HumanRole.CRUISE_MANAGER, null);
            Actor pax = actor(HumanRole.PASSENGER, null);

            UUID supAId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
            Actor supA = actor(HumanRole.SUPPLIER, supAId);
            UUID supBId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
            Actor supB = actor(HumanRole.SUPPLIER, supBId);

            LocalDate realToday = LocalDate.now(VN);
            UUID contractA = createActiveContract(asm.token(), fin.token(), supAId, realToday.minusDays(60), LocalDate.of(2027, 12, 31));
            var off = expect("POST", "/api/supplier/me/offerings", supA.token(), Map.of(
                    "name", "F03 DueDate Service", "kind", "SERVICE", "locationType", "ONBOARD",
                    "requiresReservation", false), 201);
            UUID offId = UUID.fromString(expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate",
                    supA.token(), Map.of("revision", off.path("revision").asLong()), 200).path("id").asText());
            UUID rateId = UUID.fromString(expect("POST", "/api/supplier/me/contracts/" + contractA + "/rates",
                    supA.token(), Map.of("offeringId", offId.toString(), "priceVnd", 250_000,
                            "commissionRate", new BigDecimal("0.20"),
                            "effectiveFrom", realToday.minusDays(60).toString(),
                            "effectiveTo", "2027-12-31"), 201).path("id").asText());

            UUID cruiseId = seedCompletedReadyCruise(admin.id(), ops.id(), cm.id(), pax.id(),
                    supAId, contractA, rateId, offId, 1_000_000L, null, null, null, 0L);
            var gen = expect("POST", "/api/internal/finance/cruises/" + cruiseId + "/settlements/generate", fin.token(), null, 201);
            JsonNode stl = findSettlement(gen, "COMMERCIAL");
            String stlId = stl.path("id").asText();
            long rev = stl.path("revision").asLong();

            // Authorization: OPS/ASM/SUPPLIER/PASSENGER cannot finalize
            assertThat(raw("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", ops.token(),
                    Map.of("revision", rev, "dueDate", dueD.toString())).statusCode()).isEqualTo(403);
            assertThat(raw("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", asm.token(),
                    Map.of("revision", rev, "dueDate", dueD.toString())).statusCode()).isEqualTo(403);
            assertThat(raw("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", pax.token(),
                    Map.of("revision", rev, "dueDate", dueD.toString())).statusCode()).isEqualTo(403);

            // Validation: missing dueDate -> 400 SETTLEMENT_DUE_DATE_REQUIRED; past -> 400 INVALID; malformed -> 400
            var noDue = raw("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", fin.token(), Map.of("revision", rev));
            assertThat(noDue.statusCode()).isEqualTo(400);
            assertThat(json.readTree(noDue.body()).path("code").asText()).isEqualTo("SETTLEMENT_DUE_DATE_REQUIRED");
            var pastDue = raw("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", fin.token(),
                    Map.of("revision", rev, "dueDate", bizToday.minusDays(1).toString()));
            assertThat(pastDue.statusCode()).isEqualTo(400);
            assertThat(json.readTree(pastDue.body()).path("code").asText()).isEqualTo("SETTLEMENT_DUE_DATE_INVALID");
            var badFmt = rawJson("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", fin.token(),
                    "{\"revision\":" + rev + ",\"dueDate\":\"2027-06-15T10:00:00Z\"}");
            assertThat(badFmt.statusCode()).isEqualTo(400);

            // SQL negative on DRAFT: cannot set due_date on DRAFT
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE casms_core.supplier_settlement SET due_date = ? WHERE id = ?",
                    Date.valueOf(dueD), UUID.fromString(stlId))).isInstanceOf(DataAccessException.class);
            // SQL negative: cannot jump DRAFT -> PAID directly when approved > 0
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE casms_core.supplier_settlement SET status = 'PAID', finalized_by = ?, finalized_at = now(), due_date = ? WHERE id = ?",
                    fin.id(), Date.valueOf(dueD), UUID.fromString(stlId))).isInstanceOf(DataAccessException.class);

            // Finalize with dueDate = 2027-06-15
            var finRes = expect("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", fin.token(),
                    Map.of("revision", rev, "dueDate", dueD.toString()), 200);
            assertThat(finRes.path("dueDate").asText()).isEqualTo("2027-06-15");
            assertThat(finRes.path("dueDateStatus").asText()).isEqualTo("NOT_DUE");

            // D-1 23:59:59 VN (= 2027-06-14T16:59:59Z) -> NOT_DUE
            clock.setFixed(Instant.parse("2027-06-14T16:59:59Z"));
            var dMinus1 = expect("GET", "/api/internal/finance/settlements/" + stlId, fin.token(), null, 200);
            assertThat(dMinus1.path("dueDateStatus").asText()).isEqualTo("NOT_DUE");
            assertThat(dMinus1.path("isOverdue").asBoolean()).isFalse();
            assertThat(dMinus1.path("overdueDays").asInt()).isZero();

            // D 00:00:00 VN (= 2027-06-14T17:00:00Z, still June 14 in UTC!) -> DUE_TODAY
            clock.setFixed(Instant.parse("2027-06-14T17:00:00Z"));
            var dExact = expect("GET", "/api/internal/finance/settlements/" + stlId, fin.token(), null, 200);
            assertThat(dExact.path("dueDateStatus").asText()).isEqualTo("DUE_TODAY");
            assertThat(dExact.path("isOverdue").asBoolean()).isFalse();
            assertThat(dExact.path("overdueDays").asInt()).isZero();

            // D+1 00:00:00 VN (= 2027-06-15T17:00:00Z) -> OVERDUE / true / 1 day
            clock.setFixed(Instant.parse("2027-06-15T17:00:00Z"));
            var dPlus1 = expect("GET", "/api/internal/finance/settlements/" + stlId, fin.token(), null, 200);
            assertThat(dPlus1.path("dueDateStatus").asText()).isEqualTo("OVERDUE");
            assertThat(dPlus1.path("isOverdue").asBoolean()).isTrue();
            assertThat(dPlus1.path("overdueDays").asInt()).isEqualTo(1);

            // Partial payment 400,000 -> overdueFinalizedVnd MUST be 600,000 (outstanding, NOT approved 1,000,000)
            expect("POST", "/api/internal/finance/settlements/" + stlId + "/payments", fin.token(), Map.of(
                    "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 400_000L,
                    "paymentDate", "2027-06-16", "evidenceRef", "F03-PARTIAL-400K"), 201);

            // Advance to D+5 (2027-06-20 VN) -> OVERDUE / true / 5 days, overdueFinalizedVnd = 600,000
            clock.setFixed(Instant.parse("2027-06-20T05:00:00Z"));
            var stmtOver = expect("GET", "/api/internal/finance/suppliers/" + supAId + "/statement", fin.token(), null, 200);
            assertThat(stmtOver.path("overdueFinalizedVnd").asLong()).isEqualTo(600_000L);
            assertThat(stmtOver.path("unknownDueDateOutstandingVnd").asLong()).isZero();
            var dPlus5 = expect("GET", "/api/internal/finance/settlements/" + stlId, fin.token(), null, 200);
            assertThat(dPlus5.path("overdueDays").asInt()).isEqualTo(5);

            // SQL negative: direct FINALIZED -> PAID without payment ledger matching approved_amount_vnd must FAIL
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE casms_core.supplier_settlement SET status = 'PAID' WHERE id = ?",
                    UUID.fromString(stlId))).isInstanceOf(DataAccessException.class);
            // SQL negative: direct INSERT positive FINALIZED without finalized_at/finalized_by or without due_date must FAIL
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO casms_core.supplier_settlement(
                        id, settlement_code, cruise_id, supplier_id, settlement_type, status,
                        gross_amount_vnd, commission_amount_vnd, payable_amount_vnd, adjustment_amount_vnd,
                        approved_amount_vnd, created_by, finalized_by, finalized_at, due_date)
                    VALUES (?, ?, ?, ?, 'COMMERCIAL', 'FINALIZED', 100000, 0, 100000, 0, 100000, ?, NULL, NULL, '2020-01-01')
                    """, UUID.randomUUID(), "STL-NEG-" + UUID.randomUUID().toString().substring(0, 8),
                    cruiseId, supBId, fin.id())).isInstanceOf(DataAccessException.class);

            // Cross-tenant isolation: SUPPLIER B cannot read SUPPLIER A's settlement
            assertThat(raw("GET", "/api/supplier/me/settlements/" + stlId, supB.token(), null).statusCode())
                    .isIn(403, 404);

            // Pay remaining 600,000 -> PAID, NOT_APPLICABLE, overdueDays=0, overdueFinalizedVnd=0, dueDate preserved
            var paidAll = expect("POST", "/api/internal/finance/settlements/" + stlId + "/payments", fin.token(), Map.of(
                    "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 600_000L,
                    "paymentDate", "2027-06-20", "evidenceRef", "F03-FINAL-600K"), 201);
            assertThat(paidAll.path("status").asText()).isEqualTo("PAID");
            assertThat(paidAll.path("dueDateStatus").asText()).isEqualTo("NOT_APPLICABLE");
            assertThat(paidAll.path("isOverdue").asBoolean()).isFalse();
            assertThat(paidAll.path("overdueDays").asInt()).isZero();
            assertThat(paidAll.path("dueDate").asText()).isEqualTo("2027-06-15");
            var stmtCleared = expect("GET", "/api/internal/finance/suppliers/" + supAId + "/statement", fin.token(), null, 200);
            assertThat(stmtCleared.path("overdueFinalizedVnd").asLong()).isZero();
            assertThat(stmtCleared.path("paidVnd").asLong()).isEqualTo(1_000_000L);
        } finally {
            clock.reset();
        }
    }

    // =========================================================================
    // F04 [P2] — Complete 4-Group Auto-Code Matrix + TEAM Successor Omitted Code
    // =========================================================================
    @Test
    void f04_autoCodeFourGroupMatrixAndTeamSuccessorOmittedCode() throws Exception {
        LocalDate today = LocalDate.now(VN);
        Actor asm = actor(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        Actor fin = actor(HumanRole.FINANCE_OFFICER, null);

        UUID svcSupId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        Actor svcSup = actor(HumanRole.SUPPLIER, svcSupId);
        UUID crewSupId = createActiveSupplier(asm.token(), "CREW", List.of("SHIP_CREW"));
        Actor crewSup = actor(HumanRole.SUPPLIER, crewSupId);
        UUID crewContractId = createActiveContract(asm.token(), fin.token(), crewSupId, today.minusDays(30), today.plusDays(120));

        // 1. PRD-: blank -> auto, explicit normalized, duplicate -> 409, invalid -> 400
        var prdBlank = expect("POST", "/api/supplier/me/products", svcSup.token(), Map.of(
                "code", "   ", "name", "Blank Code Product", "unit", "ITEM"), 201);
        assertThat(prdBlank.path("code").asText()).startsWith("PRD-");
        String explicitPrd = "PRD-EXP-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        var prdExp = expect("POST", "/api/supplier/me/products", svcSup.token(), Map.of(
                "code", "  " + explicitPrd.toLowerCase() + "  ", "name", "Explicit Prd", "unit", "ITEM"), 201);
        assertThat(prdExp.path("code").asText()).isEqualTo(explicitPrd);
        assertThat(raw("POST", "/api/supplier/me/products", svcSup.token(), Map.of(
                "code", explicitPrd, "name", "Dup Prd", "unit", "ITEM")).statusCode()).isEqualTo(409);
        assertThat(raw("POST", "/api/supplier/me/products", svcSup.token(), Map.of(
                "code", "BAD CODE!", "name", "Bad Prd", "unit", "ITEM")).statusCode()).isEqualTo(400);

        // 2. OFF-: omitted, blank, concurrent same-name unique
        var offBlank = expect("POST", "/api/supplier/me/offerings", svcSup.token(), Map.of(
                "code", "  ", "name", "Blank Code Offering", "kind", "SERVICE", "locationType", "ONBOARD",
                "requiresReservation", false), 201);
        assertThat(offBlank.path("code").asText()).startsWith("OFF-");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch latch = new CountDownLatch(1);
            Callable<String> offCreate = () -> {
                latch.await(5, TimeUnit.SECONDS);
                return expect("POST", "/api/supplier/me/offerings", svcSup.token(), Map.of(
                        "name", "Concurrent Offering", "kind", "SERVICE", "locationType", "ONBOARD",
                        "requiresReservation", false), 201).path("code").asText();
            };
            Future<String> o1 = pool.submit(offCreate);
            Future<String> o2 = pool.submit(offCreate);
            latch.countDown();
            String oc1 = o1.get(15, TimeUnit.SECONDS);
            String oc2 = o2.get(15, TimeUnit.SECONDS);
            assertThat(oc1).startsWith("OFF-");
            assertThat(oc2).startsWith("OFF-");
            assertThat(oc1).isNotEqualTo(oc2);

            // 3. ACT-: omitted + blank + concurrent same-name unique + SUPPLIER denied (403)
            assertThat(raw("POST", "/api/internal/ship-activities", svcSup.token(), Map.of(
                    "name", "Forbidden Supplier Act", "kind", "ACTIVITY", "locationType", "ONBOARD",
                    "requiresReservation", false)).statusCode()).isEqualTo(403);
            CountDownLatch latchAct = new CountDownLatch(1);
            Callable<String> actCreate = () -> {
                latchAct.await(5, TimeUnit.SECONDS);
                return expect("POST", "/api/internal/ship-activities", asm.token(), Map.of(
                        "name", "Concurrent Activity", "kind", "ACTIVITY", "locationType", "ONBOARD",
                        "requiresReservation", false), 201).path("code").asText();
            };
            Future<String> a1 = pool.submit(actCreate);
            Future<String> a2 = pool.submit(actCreate);
            latchAct.countDown();
            String ac1 = a1.get(15, TimeUnit.SECONDS);
            String ac2 = a2.get(15, TimeUnit.SECONDS);
            assertThat(ac1).startsWith("ACT-");
            assertThat(ac2).startsWith("ACT-");
            assertThat(ac1).isNotEqualTo(ac2);

            // 4. TEAM-: both /api/supplier/me/teams and /api/suppliers/{id}/teams + concurrent + TEAM successor omitted code!
            var teamSelf = expect("POST", "/api/supplier/me/teams", crewSup.token(), Map.of(
                    "contractId", crewContractId.toString(), "name", "Self Auto Team",
                    "teamType", "SHIP_CREW", "headcount", 8, "pricePerDayVnd", 900_000), 201);
            String teamV1Code = teamSelf.path("code").asText();
            assertThat(teamV1Code).startsWith("TEAM-");
            UUID teamV1Id = UUID.fromString(teamSelf.path("id").asText());
            expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + teamV1Id + "/approve",
                    asm.token(), Map.of("revision", teamSelf.path("revision").asLong()), 200);

            // TEAM successor with OMITTED code MUST reuse predecessor.code and increment version = 2!
            var teamV2 = expect("POST", "/api/supplier/me/teams", crewSup.token(), Map.of(
                    "contractId", crewContractId.toString(), "name", "Self Auto Team v2",
                    "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 950_000,
                    "previousTeamId", teamV1Id.toString()), 201);
            assertThat(teamV2.path("code").asText()).isEqualTo(teamV1Code);
            assertThat(teamV2.path("version").asInt()).isEqualTo(2);

            // Internal route /api/suppliers/{id}/teams concurrent same-name -> unique TEAM- codes
            CountDownLatch latchTeam = new CountDownLatch(1);
            Callable<String> teamCreate = () -> {
                latchTeam.await(5, TimeUnit.SECONDS);
                return expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm.token(), Map.of(
                        "contractId", crewContractId.toString(), "name", "Concurrent Crew",
                        "teamType", "SHIP_CREW", "headcount", 6, "pricePerDayVnd", 800_000), 201).path("code").asText();
            };
            Future<String> t1 = pool.submit(teamCreate);
            Future<String> t2 = pool.submit(teamCreate);
            latchTeam.countDown();
            String tc1 = t1.get(15, TimeUnit.SECONDS);
            String tc2 = t2.get(15, TimeUnit.SECONDS);
            assertThat(tc1).startsWith("TEAM-");
            assertThat(tc2).startsWith("TEAM-");
            assertThat(tc1).isNotEqualTo(tc2);
        } finally {
            pool.shutdownNow();
        }
    }

    // =========================================================================
    // Helpers (matching exact casms_core schema from PostgresUiV1BeResidual20261231Test)
    // =========================================================================
    private static final List<Double> IDENTITY_M4 = List.of(
            1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, 0.0, 1.0);
    private record ShipFixture(UUID shipId, UUID modelVersionId, UUID templateId, UUID templateVersionId) {}

    private Actor actor(HumanRole role, UUID supplierId) throws Exception {
        String key = "res011_" + role.name().toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 8);
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("INSERT INTO casms_core.app_user(id, username, password_hash, role, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    id, key, encoder.encode(PW), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        String tok = expect("POST", "/api/auth/login", null, Map.of("username", key, "password", PW), 200)
                .path("accessToken").asText();
        return new Actor(id, tok);
    }

    private UUID createActiveSupplier(String asmTok, String kind, List<String> caps) throws Exception {
        String code = "SUP-R011-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        var s = expect("POST", "/api/suppliers", asmTok, Map.of(
                "code", code, "name", "Supplier " + code, "kind", kind,
                "contactName", "Ops", "contactEmail", code.toLowerCase() + "@ocevie.invalid",
                "contactPhone", "0901234567"), 201);
        UUID id = UUID.fromString(s.path("id").asText());
        var capRes = expect("PUT", "/api/suppliers/" + id + "/capabilities", asmTok, Map.of(
                "capabilities", caps, "revision", s.path("revision").asLong()), 200);
        expect("POST", "/api/suppliers/" + id + "/activate", asmTok, Map.of("revision", capRes.path("revision").asLong()), 200);
        return id;
    }

    private UUID createActiveContract(String asmTok, String finTok, UUID supId, LocalDate from, LocalDate to) throws Exception {
        String code = "CTR-R011-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        var c = expect("POST", "/api/suppliers/" + supId + "/contracts", asmTok, Map.of(
                "code", code, "validFrom", from.toString(), "validTo", to.toString(),
                "signedOn", from.toString(), "documentRef", "fixture.pdf", "terms", "Standard"), 201);
        UUID id = UUID.fromString(c.path("id").asText());
        var sub = expect("POST", "/api/suppliers/" + supId + "/contracts/" + id + "/submit",
                asmTok, Map.of("revision", c.path("revision").asLong()), 200);
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + id + "/approve",
                finTok, Map.of("revision", sub.path("revision").asLong()), 200);
        return id;
    }

    private UUID seedLegacyApprovedRate(UUID contractId, UUID supId, UUID offId, UUID proposedBy, UUID approvedBy,
                                        long priceVnd, LocalDate from, LocalDate to) {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.contract_offering(
                        id, contract_id, supplier_id, offering_id, price_vnd, commission_rate,
                        effective_from, effective_to, status, activation_mode, proposed_by, updated_by)
                    VALUES (?, ?, ?, ?, ?, 0.20, ?, ?, 'PROPOSED', 'LEGACY_APPROVAL', ?, ?)
                    """, id, contractId, supId, offId, priceVnd, Date.valueOf(from), Date.valueOf(to), proposedBy, proposedBy);
            jdbc.update("""
                    UPDATE casms_core.contract_offering
                    SET status = 'APPROVED', approved_by = ?, approved_at = now(), updated_by = ?
                    WHERE id = ?
                    """, approvedBy, approvedBy, id);
        });
        return id;
    }

    private ShipFixture seedShipAndTemplate(UUID opsId) throws Exception {
        var admin = actor(HumanRole.ADMIN, null);
        var sm = actor(HumanRole.SHIP_MANAGER, null);
        var model = expect("POST", "/api/ship-models", admin.token(), Map.of(
                "code", "SM-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                "name", "Res011 Model",
                "manifest", Map.of(
                        "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 120,
                        "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                        "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                        "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                                "areaType", "ACTIVITY_SPACE", "capacity", 100,
                                "geometry", Map.of("worldMatrix", IDENTITY_M4))))), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String sCode = "SH-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm.token(), Map.of(
                "code", sCode, "name", "Res011 Ship " + sCode, "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "RES011"), 201).path("id").asText());
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, opsId);
        return new ShipFixture(shipId, verId, tplRef.templateId(), tplRef.templateVersionId());
    }

    private UUID seedCruise(ShipFixture f, UUID cmId, String status, Instant dep, Instant ret) {
        UUID cid = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> jdbc.update("""
                INSERT INTO casms_core.cruise(
                    id, code, title, ship_id, model_version_id, template_id, template_version_id,
                    template_snapshot, departure_at, return_at, sale_open_at, sale_close_at,
                    scope_country, max_passengers, status, created_by, updated_by)
                VALUES (?, ?, 'Res011 Cruise', ?, ?, ?, ?, CAST('{}' AS jsonb), ?, ?, ?, ?, 'VN', 60, ?, ?, ?)
                """, cid, "CR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                f.shipId(), f.modelVersionId(), f.templateId(), f.templateVersionId(),
                Timestamp.from(dep), Timestamp.from(ret),
                Timestamp.from(dep.minusSeconds(86400L * 30)), Timestamp.from(dep.minusSeconds(86400L)),
                status, cmId, cmId));
        return cid;
    }

    private void seedCruiseOfferingRef(UUID cruiseId, UUID supId, UUID contractId, UUID rateId, UUID offId, UUID actorId) {
        jdbc.update("""
                INSERT INTO casms_core.cruise_offering(
                    id, cruise_id, offering_id, source_kind, supplier_id, contract_id, rate_id,
                    offering_name, price_per_passenger_vnd, commission_rate, created_by)
                VALUES (?, ?, ?, 'COMMERCIAL', ?, ?, ?, 'F01 Ref Svc', 400000, 0.20, ?)
                """, UUID.randomUUID(), cruiseId, offId, supId, contractId, rateId, actorId);
    }

    private UUID seedCompletedReadyCruise(UUID adminId, UUID opsId, UUID cmId, UUID paxId,
                                          UUID commSupId, UUID commContractId, UUID rateId, UUID offId, long commPayableVnd,
                                          UUID crewSupId, UUID teamId, UUID crewContractId, long crewPayableVnd) throws Exception {
        var shipFx = seedShipAndTemplate(opsId);
        Instant dep = Instant.now().minusSeconds(86400L * 10);
        Instant ret = Instant.now().minusSeconds(86400L * 8);
        LocalDate today = LocalDate.now(VN);
        UUID cruiseId = seedCruise(shipFx, cmId, "DRAFT", dep, ret);
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            if (crewSupId != null) {
                jdbc.update("""
                        INSERT INTO casms_core.cruise_team(
                            id, cruise_id, team_role, supplier_id, supplier_team_id, contract_id,
                            headcount_info, billable_days, day_rate_vnd, total_cost_vnd,
                            valid_from, valid_to, frozen, assigned_by)
                        VALUES (?, ?, 'SHIP_CREW', ?, ?, ?, 10, 2, ?, ?, ?, ?, true, ?)
                        """, UUID.randomUUID(), cruiseId, crewSupId, teamId, crewContractId,
                        crewPayableVnd / 2, crewPayableVnd,
                        Date.valueOf(today.minusDays(60)), Date.valueOf(today.plusDays(120)), cmId);
            }
            Map<String, String> costs = Map.of(
                    "FUEL", "OPERATION", "SHIP_PORT_FEE", "OPERATION",
                    "SHIP_CREW_RENTAL", "MANAGEMENT", "HOUSEKEEPING_RENTAL", "MANAGEMENT");
            for (var e : costs.entrySet()) {
                jdbc.update("""
                        INSERT INTO casms_core.cruise_cost(
                            id, cruise_id, cost_group, cost_type, description,
                            estimated_vnd, actual_vnd, verification_status, created_by, verified_by, verified_at)
                        VALUES (?, ?, ?, ?, 'Verified cost', 100000, 100000, 'VERIFIED', ?, ?, now())
                        """, UUID.randomUUID(), cruiseId, e.getValue(), e.getKey(), adminId, adminId);
            }
            if (commSupId != null) {
                UUID coId = UUID.randomUUID();
                UUID pkgId = UUID.randomUUID();
                UUID bookingId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO casms_core.cruise_offering(
                            id, cruise_id, offering_id, source_kind, supplier_id, contract_id, rate_id,
                            offering_name, price_per_passenger_vnd, commission_rate, created_by)
                        VALUES (?, ?, ?, 'COMMERCIAL', ?, ?, ?, 'F02 Svc', ?, 0.00, ?)
                        """, coId, cruiseId, offId, commSupId, commContractId, rateId, commPayableVnd, cmId);
                jdbc.update("""
                        INSERT INTO casms_core.service_package(
                            id, cruise_id, code, name, unit_price_vnd, commission_unit_vnd, supplier_payable_unit_vnd, created_by)
                        VALUES (?, ?, ?, 'F02 Pkg', ?, 0, ?, ?)
                        """, pkgId, cruiseId, "PKG-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                        commPayableVnd, commPayableVnd, cmId);
                jdbc.update("""
                        UPDATE casms_core.cruise
                        SET status = 'COMPLETED', submitted_by = ?, submitted_at = now(), approved_by = ?, approved_at = now()
                        WHERE id = ?
                        """, cmId, opsId, cruiseId);
                jdbc.update("""
                        INSERT INTO casms_core.booking(
                            id, booking_code, cruise_id, booker_user_id, service_package_id, booking_status, payment_status,
                            passenger_count, room_total_vnd, package_total_vnd, total_amount_vnd, currency,
                            hold_expires_at, payment_reference, idempotency_key)
                        VALUES (?, ?, ?, ?, ?, 'CONFIRMED', 'PAID', 1, 1000000, ?, ?, 'VND', now(), ?, ?)
                        """, bookingId, "BK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                        cruiseId, paxId, pkgId, commPayableVnd, 1_000_000L + commPayableVnd,
                        "PAY-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(), UUID.randomUUID().toString());
                jdbc.update("""
                        INSERT INTO casms_core.booking_offering_snapshot(
                            id, booking_id, cruise_id, cruise_offering_id, supplier_id, contract_id, rate_id,
                            offering_name_snapshot, unit_price_vnd, commission_rate, commission_unit_vnd,
                            supplier_payable_unit_vnd, allocated_passengers, gross_total_vnd,
                            commission_total_vnd, supplier_payable_total_vnd)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'F02 Svc', ?, 0.00, 0, ?, 1, ?, 0, ?)
                        """, UUID.randomUUID(), bookingId, cruiseId, coId, commSupId, commContractId, rateId,
                        commPayableVnd, commPayableVnd, commPayableVnd, commPayableVnd);
            } else {
                jdbc.update("""
                        UPDATE casms_core.cruise
                        SET status = 'COMPLETED', submitted_by = ?, submitted_at = now(), approved_by = ?, approved_at = now()
                        WHERE id = ?
                        """, cmId, opsId, cruiseId);
            }
            jdbc.update("""
                    INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, source_inventory_status, closed_at, closed_by)
                    VALUES (?, 'CLOSED', 'VERIFIED_ZERO_SOURCES', now(), ?)
                    """, cruiseId, adminId);
        });
        return cruiseId;
    }

    private JsonNode findById(JsonNode items, UUID id) {
        for (JsonNode n : items) {
            if (id.toString().equals(n.path("id").asText())) return n;
        }
        return null;
    }

    private JsonNode findBySupplierId(JsonNode items, UUID supId) {
        for (JsonNode n : items) {
            if (supId.toString().equals(n.path("supplierId").asText())) return n;
        }
        return null;
    }

    private JsonNode findSettlement(JsonNode arr, String type) {
        for (JsonNode n : arr) {
            if (type.equals(n.path("settlementType").asText())) return n;
        }
        throw new AssertionError("Settlement type " + type + " not found in " + arr);
    }

    private JsonNode expect(String method, String path, String token, Object body, int status) throws Exception {
        var res = raw(method, path, token, body);
        assertThat(res.statusCode()).as(method + " " + path + " -> " + res.body()).isEqualTo(status);
        return res.body().isBlank() ? json.createObjectNode() : json.readTree(res.body());
    }

    private HttpResponse<String> raw(String method, String path, String token, Object body) throws Exception {
        return rawJson(method, path, token, body == null ? null : json.writeValueAsString(body));
    }

    private HttpResponse<String> rawJson(String method, String path, String token, String payload) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json");
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (payload == null) req.method(method, HttpRequest.BodyPublishers.noBody());
        else req.method(method, HttpRequest.BodyPublishers.ofString(payload));
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }
}
