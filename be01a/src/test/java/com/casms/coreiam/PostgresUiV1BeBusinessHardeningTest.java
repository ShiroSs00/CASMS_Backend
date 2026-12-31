package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * UI V1 BE Business Hardening Suite (BE-01..BE-04 + R01..R05):
 * - R01/R02/R03: Canonical per-grain supplier payable engine (exact VND amounts, no COMMERCIAL double-count,
 *   canonical readiness reuse, positive/negative adjustments, partial payment, zero obligation, dual settlement types)
 * - R05: Direct commercial rate CREATE/EDIT + referenced & legacy bounded future successor + immutability + SQL guards
 * - BE-03: Crew team capability prechecks, server-derived team permissions & collision-safe auto-code
 * - R04: Shore tour discovery CAN_CONFIRM/CAN_REVOKE aligned with general availability, alternative confirmation & capacity
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresUiV1BeBusinessHardeningTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final LocalDate TODAY = LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final String PW = "StrongPass!2027-UiV1";

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void be01_canonicalPayableAmountsAdjustmentsPartialZeroAndDualGrain() throws Exception {
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String fin = token(HumanRole.FINANCE_OFFICER, null);
        UUID adminId = seedUserId(HumanRole.ADMIN, null);
        UUID opsId = seedUserId(HumanRole.OPERATIONS_MANAGER, null);
        UUID cmId = seedUserId(HumanRole.CRUISE_MANAGER, null);

        // Two suppliers on the SAME cruise C1: COMMERCIAL (commSupId) + CREW_RENTAL (crewSupId)
        UUID supId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        UUID crewSupId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW"));
        String supTok = token(HumanRole.SUPPLIER, supId);
        String crewSupTok = token(HumanRole.SUPPLIER, crewSupId);
        UUID supUserId = jdbc.queryForObject(
                "SELECT user_id FROM casms_core.supplier_account WHERE supplier_id = ? LIMIT 1", UUID.class, supId);

        var contract = createActiveContract(asm, fin, supId, TODAY.minusDays(60), TODAY.plusDays(120));
        UUID contractId = UUID.fromString(contract.path("id").asText());
        var crewContract = createActiveContract(asm, fin, crewSupId, TODAY.minusDays(60), TODAY.plusDays(120));
        UUID crewContractId = UUID.fromString(crewContract.path("id").asText());

        // Seed minimal ship + model + template + offering + rate + team via real APIs
        var fixture = seedShipAndTemplate(adminId, opsId);
        var offCreated = expect("POST", "/api/supplier/me/offerings", supTok, Map.of(
                "name", "Dual Grain Service", "kind", "SERVICE", "locationType", "ONBOARD",
                "requiresReservation", false), 201);
        var offAct = expect("POST", "/api/supplier/me/offerings/" + offCreated.path("id").asText() + "/activate",
                supTok, Map.of("revision", offCreated.path("revision").asLong()), 200);
        UUID offId = UUID.fromString(offAct.path("id").asText());
        var rateCreated = expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", supTok, Map.of(
                "offeringId", offId.toString(), "priceVnd", 250000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", TODAY.minusDays(60).toString(), "effectiveTo", TODAY.plusDays(120).toString()), 201);
        UUID rateId = UUID.fromString(rateCreated.path("id").asText());
        var teamCreated = expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm, Map.of(
                "contractId", crewContractId.toString(), "name", "Dual Grain Crew",
                "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 1000000), 201);
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + teamCreated.path("id").asText() + "/approve",
                asm, Map.of("revision", teamCreated.path("revision").asLong()), 200);
        UUID teamId = UUID.fromString(teamCreated.path("id").asText());
        UUID bookerId = seedUserId(HumanRole.PASSENGER, null);

        // Cruise C1 (COMPLETED, fully ready): COMMERCIAL 1,000,000 (supId) + CREW_RENTAL 2,000,000 (crewSupId) on SAME cruise!
        UUID c1 = seedCruise(fixture, cmId, "DRAFT", Instant.now().minusSeconds(86400 * 10), Instant.now().minusSeconds(86400 * 8));
        seedCruiseTeam(c1, crewSupId, teamId, crewContractId, cmId, 2_000_000L);
        seedCruiseCosts(c1, adminId, Map.of(
                "FUEL", "OPERATION", "SHIP_PORT_FEE", "OPERATION",
                "SHIP_CREW_RENTAL", "MANAGEMENT", "HOUSEKEEPING_RENTAL", "MANAGEMENT"));
        seedConfirmedCommercialSnapshot(c1, supId, contractId, rateId, offId, bookerId, cmId, opsId, 1_000_000L, "COMPLETED");
        seedCruiseSyncClosed(c1, adminId);

        // Cruise C2 (APPROVED): COMMERCIAL 500,000 (planned commitment)
        UUID c2 = seedCruise(fixture, cmId, "DRAFT", Instant.now().plusSeconds(86400 * 10), Instant.now().plusSeconds(86400 * 12));
        seedConfirmedCommercialSnapshot(c2, supId, contractId, rateId, offId, bookerId, cmId, opsId, 500_000L, "APPROVED");

        // Cruise C3 (COMPLETED, NOT ready: has unreconciled offline source -> R02 AWAITING_SYNC, and only PORT_FEE cost -> missing FUEL)
        UUID c3 = seedCruise(fixture, cmId, "DRAFT", Instant.now().minusSeconds(86400 * 6), Instant.now().minusSeconds(86400 * 4));
        seedCruiseCosts(c3, adminId, Map.of("SHIP_PORT_FEE", "OPERATION"));
        seedConfirmedCommercialSnapshot(c3, supId, contractId, rateId, offId, bookerId, cmId, opsId, 750_000L, "COMPLETED");
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, source_inventory_status)
                    VALUES (?, 'CLOSED', 'FROZEN')
                    """, c3);
            jdbc.update("""
                    INSERT INTO casms_core.cruise_sync_source(id, cruise_id, source_type, actor_user_id, source_status, origin_kind)
                    VALUES (?, ?, 'HUMAN', ?, 'EXPECTED', 'PREPARATION_FROZEN')
                    """, UUID.randomUUID(), c3, adminId);
        });

        // R02 check #1: C3 has unreconciled expected offline source -> AWAITING_SYNC with MISSING_EXPECTED_OFFLINE_SOURCES
        var preStmt = expect("GET", "/api/internal/finance/suppliers/" + supId + "/statement", fin, null, 200);
        JsonNode c3Grain1 = findGrain(preStmt.path("obligationBreakdown"), c3, "COMMERCIAL");
        assertThat(c3Grain1.path("obligationStatus").asText()).isEqualTo("AWAITING_SYNC");
        assertThat(c3Grain1.path("readinessBlocker").asText()).startsWith("MISSING_EXPECTED_OFFLINE_SOURCES:");

        // R02 check #2: Reconcile C3 source (PORT_FEE already verified, FUEL missing) -> REVIEW_BLOCKED with MISSING_MANDATORY_COST
        new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("UPDATE casms_core.cruise_sync_source SET source_status = 'RECONCILED' WHERE cruise_id = ?", c3));
        var preStmt2 = expect("GET", "/api/internal/finance/suppliers/" + supId + "/statement", fin, null, 200);
        JsonNode c3Grain2 = findGrain(preStmt2.path("obligationBreakdown"), c3, "COMMERCIAL");
        assertThat(c3Grain2.path("obligationStatus").asText()).isEqualTo("REVIEW_BLOCKED");
        assertThat(c3Grain2.path("readinessBlocker").asText()).startsWith("MISSING_MANDATORY_COST:");

        // Generate real settlements on C1 -> 2 settlements (COMMERCIAL 1,000,000 & CREW_RENTAL 2,000,000)
        var generated = expect("POST", "/api/internal/finance/cruises/" + c1 + "/settlements/generate", fin, null, 201);
        assertThat(generated.size()).isEqualTo(2);
        JsonNode commStl = null, crewStl = null;
        for (JsonNode s : generated) {
            if ("COMMERCIAL".equals(s.path("settlementType").asText())) commStl = s;
            if ("CREW_RENTAL".equals(s.path("settlementType").asText())) crewStl = s;
        }
        assertThat(commStl).isNotNull();
        assertThat(crewStl).isNotNull();
        String commStlId = commStl.path("id").asText();
        String crewStlId = crewStl.path("id").asText();

        // Positive (+200k) and negative (-50k) adjustments on COMMERCIAL -> approved = 1,150,000
        var commAdj1 = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/adjustments", fin,
                Map.of("amountVnd", 200_000L, "reason", "Bonus service", "revision", commStl.path("revision").asLong()), 201);
        var commAdj2 = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/adjustments", fin,
                Map.of("amountVnd", -50_000L, "reason", "Minor deduction", "revision", commAdj1.path("revision").asLong()), 201);
        var commFin = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/finalize", fin,
                Map.of("revision", commAdj2.path("revision").asLong(), "dueDate", TODAY.plusDays(15).toString()), 200);
        assertThat(commFin.path("approvedAmountVnd").asLong()).isEqualTo(1_150_000L);
        assertThat(commFin.path("canRecordPayment").asBoolean()).isTrue();

        // Partial payment 400,000 -> outstanding 750,000
        var commPaid = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", fin,
                Map.of("clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 400_000L,
                        "paymentDate", TODAY.toString(), "evidenceRef", "BANK-R03-01"), 201);
        assertThat(commPaid.path("paymentProgressStatus").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(commPaid.path("obligationStatus").asText()).isEqualTo("FINALIZED_PARTIALLY_PAID");
        assertThat(commPaid.path("outstandingAmountVnd").asLong()).isEqualTo(750_000L);

        // Zero-obligation CREW_RENTAL settlement (-2,000,000 adjustment -> approved = 0 -> PAID / ZERO_OBLIGATION)
        var crewAdj = expect("POST", "/api/internal/finance/settlements/" + crewStlId + "/adjustments", fin,
                Map.of("amountVnd", -2_000_000L, "reason", "Full offset", "revision", crewStl.path("revision").asLong()), 201);
        var crewFin = expect("POST", "/api/internal/finance/settlements/" + crewStlId + "/finalize", fin,
                Map.of("revision", crewAdj.path("revision").asLong()), 200);
        assertThat(crewFin.path("status").asText()).isEqualTo("PAID");
        assertThat(crewFin.path("approvedAmountVnd").asLong()).isZero();
        assertThat(crewFin.path("paymentProgressStatus").asText()).isEqualTo("PAID");
        assertThat(crewFin.path("obligationStatus").asText()).isEqualTo("ZERO_OBLIGATION");
        assertThat(crewFin.path("canRecordPayment").asBoolean()).isFalse();

        // Verify exact canonical VND parity across Statement, Supplier Analytics, and Supplier Payables (ZERO double counting!)
        var stmt = expect("GET", "/api/internal/finance/suppliers/" + supId + "/statement", fin, null, 200);
        var analytics = expect("GET", "/api/supplier/me/analytics", supTok, null, 200);
        var payablesPage = expect("GET", "/api/internal/finance/supplier-payables?page=0&size=100&q="
                + java.net.URLEncoder.encode(stmt.path("supplierName").asText(), java.nio.charset.StandardCharsets.UTF_8), fin, null, 200);
        JsonNode payableRow = null;
        for (JsonNode row : payablesPage.path("items")) {
            if (supId.toString().equals(row.path("supplierId").asText())) payableRow = row;
        }
        assertThat(payableRow).isNotNull();

        assertThat(stmt.path("approvedSettlementVnd").asLong()).isEqualTo(1_150_000L);
        assertThat(stmt.path("paidVnd").asLong()).isEqualTo(400_000L);
        assertThat(payableRow.path("approvedSettlementVnd").asLong()).isEqualTo(1_150_000L);
        assertThat(payableRow.path("paidVnd").asLong()).isEqualTo(400_000L);
        assertThat(analytics.path("finalizedApprovedVnd").asLong()).isEqualTo(1_150_000L);
        assertThat(analytics.path("settledPaidVnd").asLong()).isEqualTo(400_000L);

        for (JsonNode view : List.of(stmt, analytics, payableRow)) {
            assertThat(view.path("outstandingFinalizedVnd").asLong()).isEqualTo(750_000L);
            assertThat(view.path("plannedCommittedVnd").asLong()).isEqualTo(500_000L);
            assertThat(view.path("pendingSettlementVnd").asLong()).isEqualTo(750_000L);
            assertThat(view.path("totalOpenObligationVnd").asLong()).isEqualTo(2_000_000L);
            assertThat(view.path("adjustmentVnd").asLong()).isEqualTo(150_000L);
            assertThat(view.path("discrepancyVnd").asLong()).isZero();
        }

        // Exactly 3 grains for COMMERCIAL supplier (no duplicate COMMERCIAL_OFFERING vs COMMERCIAL!)
        assertThat(stmt.path("obligationBreakdown").size()).isEqualTo(3);
        for (JsonNode g : stmt.path("obligationBreakdown")) {
            assertThat(g.path("settlementType").asText()).isEqualTo("COMMERCIAL");
        }
        assertThat(findGrain(stmt.path("obligationBreakdown"), c1, "COMMERCIAL").path("obligationStatus").asText())
                .isEqualTo("FINALIZED_PARTIALLY_PAID");
        assertThat(findGrain(stmt.path("obligationBreakdown"), c2, "COMMERCIAL").path("obligationStatus").asText())
                .isEqualTo("PLANNED_COMMITMENT");

        // Verify CREW_RENTAL zero-obligation supplier parity across Statement & Analytics!
        var crewStmt = expect("GET", "/api/internal/finance/suppliers/" + crewSupId + "/statement", fin, null, 200);
        var crewAnalytics = expect("GET", "/api/supplier/me/analytics", crewSupTok, null, 200);
        assertThat(crewStmt.path("approvedSettlementVnd").asLong()).isZero();
        assertThat(crewStmt.path("paidVnd").asLong()).isZero();
        assertThat(crewAnalytics.path("finalizedApprovedVnd").asLong()).isZero();
        assertThat(crewAnalytics.path("settledPaidVnd").asLong()).isZero();
        for (JsonNode view : List.of(crewStmt, crewAnalytics)) {
            assertThat(view.path("outstandingFinalizedVnd").asLong()).isZero();
            assertThat(view.path("totalOpenObligationVnd").asLong()).isZero();
            assertThat(view.path("adjustmentVnd").asLong()).isEqualTo(-2_000_000L);
        }
        assertThat(findGrain(crewStmt.path("obligationBreakdown"), c1, "CREW_RENTAL").path("obligationStatus").asText())
                .isEqualTo("ZERO_OBLIGATION");
    }

    @Test
    void be02_directRateCreateEditSuccessorAndSqlGuards() throws Exception {
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String fin = token(HumanRole.FINANCE_OFFICER, null);
        UUID adminId = seedUserId(HumanRole.ADMIN, null);
        UUID supId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        String sup = token(HumanRole.SUPPLIER, supId);
        UUID supUserId = jdbc.queryForObject(
                "SELECT user_id FROM casms_core.supplier_account WHERE supplier_id = ? LIMIT 1", UUID.class, supId);

        // Create & activate offering (with auto-code!)
        var off = expect("POST", "/api/supplier/me/offerings", sup, Map.of(
                "name", "Direct Rate Spa Service", "kind", "SERVICE", "locationType", "ONBOARD",
                "requiresReservation", false), 201);
        assertThat(off.path("code").asText()).startsWith("OFF-");
        var actOff = expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate",
                sup, Map.of("revision", off.path("revision").asLong()), 200);
        UUID offId = UUID.fromString(actOff.path("id").asText());

        // DRAFT contract MUST reject direct rate creation with 409 CONTRACT_NOT_ACTIVE
        var draftC = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "CTR-DR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                "validFrom", TODAY.minusDays(5).toString(),
                "validTo", TODAY.plusDays(120).toString(),
                "signedOn", TODAY.minusDays(5).toString(),
                "documentRef", "fixture.pdf",
                "terms", "Standard"), 201);
        var draftRes = raw("POST", "/api/supplier/me/contracts/" + draftC.path("id").asText() + "/rates", sup, Map.of(
                "offeringId", offId.toString(), "priceVnd", 500000, "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(20).toString()));
        assertThat(draftRes.statusCode()).isEqualTo(409);

        // Approve contract -> ACTIVE
        var subC = expect("POST", "/api/suppliers/" + supId + "/contracts/" + draftC.path("id").asText() + "/submit",
                asm, Map.of("revision", draftC.path("revision").asLong()), 200);
        var actC = expect("POST", "/api/suppliers/" + supId + "/contracts/" + draftC.path("id").asText() + "/approve",
                fin, Map.of("revision", subC.path("revision").asLong()), 200);
        String cid = actC.path("id").asText();
        UUID contractId = UUID.fromString(cid);

        // Direct rate CREATE -> 201, immediately APPROVED + DIRECT with ZERO Finance call!
        var created = expect("POST", "/api/supplier/me/contracts/" + cid + "/rates", sup, Map.of(
                "offeringId", offId.toString(), "priceVnd", 500000, "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(20).toString()), 201);
        assertThat(created.path("status").asText()).isEqualTo("APPROVED");
        assertThat(created.path("activation_mode").asText()).isEqualTo("DIRECT");
        assertThat(created.path("approved_by").isNull()).isTrue();
        assertThat(created.path("direct_activated_by").asText()).isEqualTo(supUserId.toString());
        assertThat(created.path("eligible").asBoolean()).isTrue();

        // Overlapping direct rate CREATE -> 409 RATE_DATE_OVERLAP
        var overlapRes = raw("POST", "/api/supplier/me/contracts/" + cid + "/rates", sup, Map.of(
                "offeringId", offId.toString(), "priceVnd", 550000, "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", TODAY.plusDays(10).toString(), "effectiveTo", TODAY.plusDays(30).toString()));
        assertThat(overlapRes.statusCode()).isEqualTo(409);

        // Unreferenced DIRECT rate PATCH -> 200 IN_PLACE
        var edited = expect("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + created.path("id").asText(), sup, Map.of(
                "priceVnd", 520000, "commissionRate", new BigDecimal("0.18"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(25).toString(),
                "revision", created.path("revision").asLong()), 200);
        assertThat(edited.path("edit_mode").asText()).isEqualTo("IN_PLACE");
        assertThat(edited.path("price_vnd").asLong()).isEqualTo(520000L);
        assertThat(edited.path("revision").asLong()).isGreaterThan(created.path("revision").asLong());

        // Stale revision PATCH -> 409
        var staleRes = raw("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + created.path("id").asText(), sup, Map.of(
                "priceVnd", 530000, "commissionRate", new BigDecimal("0.18"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(25).toString(),
                "revision", created.path("revision").asLong()));
        assertThat(staleRes.statusCode()).isEqualTo(409);

        // R05: Reference rate in APPROVED cruise + CONFIRMED booking snapshot + FINALIZED settlement
        UUID rateId = UUID.fromString(edited.path("id").asText());
        UUID opsId = seedUserId(HumanRole.OPERATIONS_MANAGER, null);
        UUID cmId = seedUserId(HumanRole.CRUISE_MANAGER, null);
        var fixture = seedShipAndTemplate(adminId, opsId);
        UUID bookerId = seedUserId(HumanRole.PASSENGER, null);
        UUID refCruiseId = seedCruise(fixture, cmId, "DRAFT", Instant.now().plusSeconds(86400 * 5), Instant.now().plusSeconds(86400 * 7));
        UUID refBookingId = seedConfirmedCommercialSnapshot(refCruiseId, supId, contractId, rateId, offId, bookerId, cmId, opsId, 426_400L, "APPROVED");
        UUID histStlId = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> jdbc.update("""
                INSERT INTO casms_core.supplier_settlement(
                    id, settlement_code, cruise_id, supplier_id, settlement_type, status,
                    gross_amount_vnd, commission_amount_vnd,
                    payable_amount_vnd, adjustment_amount_vnd, approved_amount_vnd, created_by, finalized_by, finalized_at, due_date)
                VALUES (?, ?, ?, ?, 'COMMERCIAL', 'FINALIZED', 520000, 93600, 426400, 0, 426400, ?, ?, now(), ?)
                """, histStlId, "STL-R05-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                refCruiseId, supId, adminId, adminId, Date.valueOf(TODAY.plusDays(15))));

        // Conflicting cutoff PATCH on referenced rate (effectiveFrom TODAY+6 cuts through cruise returning TODAY+7) -> 409 RATE_EDIT_CONFLICT with blockers
        var refOverlap = raw("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + rateId, sup, Map.of(
                "priceVnd", 650000, "commissionRate", new BigDecimal("0.18"),
                "effectiveFrom", TODAY.plusDays(6).toString(), "effectiveTo", TODAY.plusDays(40).toString(),
                "revision", edited.path("revision").asLong()));
        assertThat(refOverlap.statusCode()).isEqualTo(409);
        assertThat(json.readTree(refOverlap.body()).path("code").asText()).isEqualTo("RATE_EDIT_CONFLICT");
        assertThat(json.readTree(refOverlap.body()).path("blockers").size()).isGreaterThan(0);

        // Stale revision on referenced rate -> 409
        var refStale = raw("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + rateId, sup, Map.of(
                "priceVnd", 650000, "commissionRate", new BigDecimal("0.18"),
                "effectiveFrom", TODAY.plusDays(26).toString(), "effectiveTo", TODAY.plusDays(50).toString(),
                "revision", 0));
        assertThat(refStale.statusCode()).isEqualTo(409);

        // Valid non-overlapping future PATCH on referenced rate -> 200 SUCCESSOR_CREATED
        var succ = expect("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + rateId, sup, Map.of(
                "priceVnd", 650000, "commissionRate", new BigDecimal("0.16"),
                "effectiveFrom", TODAY.plusDays(26).toString(), "effectiveTo", TODAY.plusDays(50).toString(),
                "revision", edited.path("revision").asLong()), 200);
        assertThat(succ.path("edit_mode").asText()).isEqualTo("SUCCESSOR_CREATED");
        assertThat(succ.path("predecessor_rate_id").asText()).isEqualTo(rateId.toString());
        assertThat(succ.path("activation_mode").asText()).isEqualTo("DIRECT");
        assertThat(succ.path("status").asText()).isEqualTo("APPROVED");
        assertThat(succ.path("price_vnd").asLong()).isEqualTo(650000L);
        assertThat(succ.path("id").asText()).isNotEqualTo(rateId.toString());

        // Historical immutability: old rate, cruise_offering, booking snapshot, and settlement untouched!
        assertThat(jdbc.queryForObject("SELECT price_vnd FROM casms_core.contract_offering WHERE id = ?", Long.class, rateId))
                .isEqualTo(520000L);
        assertThat(jdbc.queryForObject("SELECT supplier_payable_total_vnd FROM casms_core.booking_offering_snapshot WHERE booking_id = ?", Long.class, refBookingId))
                .isEqualTo(426_400L);
        assertThat(jdbc.queryForObject("SELECT approved_amount_vnd FROM casms_core.supplier_settlement WHERE id = ?", Long.class, histStlId))
                .isEqualTo(426_400L);

        // R05: Legacy (LEGACY_APPROVAL) rate also creates bounded future successor instead of mutating in place
        UUID finUserId = seedUserId(HumanRole.FINANCE_OFFICER, null);
        UUID legacyRateId = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.contract_offering(
                        id, contract_id, supplier_id, offering_id, price_vnd, commission_rate,
                        effective_from, effective_to, status, activation_mode,
                        proposed_by, updated_by)
                    VALUES (?, ?, ?, ?, 600000, 0.15, ?, ?, 'PROPOSED', 'LEGACY_APPROVAL', ?, ?)
                    """, legacyRateId, contractId, supId, offId,
                    Date.valueOf(TODAY.plusDays(51)), Date.valueOf(TODAY.plusDays(70)),
                    supUserId, supUserId);
            jdbc.update("""
                    UPDATE casms_core.contract_offering
                    SET status = 'APPROVED', approved_by = ?, approved_at = now(), updated_by = ?, revision = revision + 1
                    WHERE id = ?
                    """, finUserId, finUserId, legacyRateId);
        });
        var legacySucc = expect("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + legacyRateId, sup, Map.of(
                "priceVnd", 700000, "commissionRate", new BigDecimal("0.14"),
                "effectiveFrom", TODAY.plusDays(71).toString(), "effectiveTo", TODAY.plusDays(95).toString(),
                "revision", 1), 200);
        assertThat(legacySucc.path("edit_mode").asText()).isEqualTo("SUCCESSOR_CREATED");
        assertThat(legacySucc.path("predecessor_rate_id").asText()).isEqualTo(legacyRateId.toString());
        assertThat(jdbc.queryForObject("SELECT price_vnd FROM casms_core.contract_offering WHERE id = ?", Long.class, legacyRateId))
                .isEqualTo(600000L);

        // Direct SQL negative test: cannot forge DIRECT rate with wrong actor
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO casms_core.contract_offering(
                    id, contract_id, supplier_id, offering_id, price_vnd, commission_rate,
                    effective_from, effective_to, status, activation_mode,
                    direct_activated_by, direct_activated_at, proposed_by, updated_by)
                VALUES (gen_random_uuid(), ?, ?, ?, 100000, 0.10, ?, ?, 'APPROVED', 'DIRECT', ?, now(), ?, ?)
                """, contractId, supId, offId, Date.valueOf(TODAY.plusDays(96)), Date.valueOf(TODAY.plusDays(110)),
                finUserId, finUserId, finUserId))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void be03_teamCapabilityPrechecksAndAutoCodeGeneration() throws Exception {
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String fin = token(HumanRole.FINANCE_OFFICER, null);

        // SERVICE_ACTIVITY supplier -> can_create_team=false, allowed_team_types=[], POST /teams -> 409
        UUID svcSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        String svcSup = token(HumanRole.SUPPLIER, svcSupId);
        var svcProfile = expect("GET", "/api/suppliers/" + svcSupId, svcSup, null, 200);
        assertThat(svcProfile.path("can_create_team").asBoolean()).isFalse();
        assertThat(svcProfile.path("allowed_team_types").size()).isZero();

        // Auto-code on products (omitted & blank code, Unicode names, collision-safe, PATCH immutable)
        var p1 = expect("POST", "/api/supplier/me/products", svcSup, Map.of(
                "name", "Phở Bò Đặc Biệt", "unit", "tô"), 201);
        var p2 = expect("POST", "/api/supplier/me/products", svcSup, Map.of(
                "code", "   ", "name", "Phở Bò Đặc Biệt", "unit", "tô"), 201);
        assertThat(p1.path("code").asText()).matches("^PRD-[A-Z0-9]{10}$");
        assertThat(p2.path("code").asText()).matches("^PRD-[A-Z0-9]{10}$");
        assertThat(p1.path("code").asText()).isNotEqualTo(p2.path("code").asText());

        // Explicit valid code backward compatible & duplicate -> 409; PATCH preserves code immutable
        var pExp = expect("POST", "/api/supplier/me/products", svcSup, Map.of(
                "code", "CUSTOM-PRD-01", "name", "Bánh Mì", "unit", "ổ"), 201);
        assertThat(pExp.path("code").asText()).isEqualTo("CUSTOM-PRD-01");
        assertThat(raw("POST", "/api/supplier/me/products", svcSup, Map.of(
                "code", "CUSTOM-PRD-01", "name", "Bánh Mì 2", "unit", "ổ")).statusCode()).isEqualTo(409);
        var pPatched = expect("PATCH", "/api/supplier/me/products/" + pExp.path("id").asText(), svcSup, Map.of(
                "name", "Bánh Mì Nóng", "unit", "ổ", "revision", pExp.path("revision").asLong()), 200);
        assertThat(pPatched.path("code").asText()).isEqualTo("CUSTOM-PRD-01");

        // CREW supplier with SHIP_CREW only -> allowed_team_types=[SHIP_CREW], HOUSEKEEPING_CREW rejected with 409
        UUID crewSupId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW"));
        String crewSup = token(HumanRole.SUPPLIER, crewSupId);
        var crewProfile = expect("GET", "/api/suppliers/" + crewSupId, crewSup, null, 200);
        assertThat(crewProfile.path("can_create_team").asBoolean()).isTrue();
        assertThat(crewProfile.path("allowed_team_types").get(0).asText()).isEqualTo("SHIP_CREW");

        var crewAct = createActiveContract(asm, fin, crewSupId, TODAY.minusDays(5), TODAY.plusDays(90));

        // Wrong capability -> 409 TEAM_CAPABILITY_REQUIRED
        var badCap = raw("POST", "/api/supplier/me/teams", crewSup, Map.of(
                "contractId", crewAct.path("id").asText(), "name", "HK Team",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 4, "pricePerDayVnd", 2000000));
        assertThat(badCap.statusCode()).isEqualTo(409);

        // Valid capability with omitted code -> 201 with auto-generated TEAM-... code
        var team = expect("POST", "/api/supplier/me/teams", crewSup, Map.of(
                "contractId", crewAct.path("id").asText(), "name", "Đội Thủy Thủ A",
                "teamType", "SHIP_CREW", "headcount", 6, "pricePerDayVnd", 5000000), 201);
        assertThat(team.path("code").asText()).matches("^TEAM-[A-Z0-9]{10}$");
    }

    @Test
    void be04_shoreConfirmationDiscoveryAlignedWithCreateAndRevoke() throws Exception {
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String fin = token(HumanRole.FINANCE_OFFICER, null);
        UUID adminId = seedUserId(HumanRole.ADMIN, null);
        UUID opsId = seedUserId(HumanRole.OPERATIONS_MANAGER, null);
        UUID cmId = seedUserId(HumanRole.CRUISE_MANAGER, null);

        UUID shoreSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("SHORE_ACTIVITY"));
        String shoreSup = token(HumanRole.SUPPLIER, shoreSupId);
        UUID supUserId = jdbc.queryForObject(
                "SELECT user_id FROM casms_core.supplier_account WHERE supplier_id = ? LIMIT 1", UUID.class, shoreSupId);
        var contract = createActiveContract(asm, fin, shoreSupId, TODAY.minusDays(5), TODAY.plusDays(90));
        UUID contractId = UUID.fromString(contract.path("id").asText());

        var fixture = seedShipAndTemplate(adminId, opsId);
        Instant dep = TODAY.plusDays(15).atTime(8, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        Instant ret = TODAY.plusDays(16).atTime(18, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        Instant disembark = TODAY.plusDays(15).atTime(9, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        Instant allAboard = TODAY.plusDays(15).atTime(16, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        Instant winStart = TODAY.plusDays(15).atTime(10, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        Instant winEnd = TODAY.plusDays(15).atTime(13, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();

        UUID cruiseId = seedCruise(fixture, seedUserId(HumanRole.CRUISE_MANAGER, null), "DRAFT", dep, ret);
        UUID portId = UUID.randomUUID();
        UUID destId = UUID.randomUUID();
        UUID stopId = UUID.randomUUID();
        UUID plcId = UUID.randomUUID();

        var shoreOffCreated = expect("POST", "/api/supplier/me/offerings", shoreSup, Map.of(
                "name", "Kayak Shore Tour", "kind", "ACTIVITY", "locationType", "ONSHORE",
                "capacity", 30, "durationMinutes", 120, "requiresReservation", true), 201);
        UUID offId = UUID.fromString(shoreOffCreated.path("id").asText());

        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("INSERT INTO casms_core.port(id, code, name, country_code, status, created_by) VALUES (?, ?, 'Shore Port', 'VN', 'ACTIVE', ?)",
                    portId, "PT-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), opsId);
            jdbc.update("INSERT INTO casms_core.destination(id, port_id, code, name, created_by) VALUES (?, ?, ?, 'Shore Dest', ?)",
                    destId, portId, "DS-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), opsId);
            jdbc.update("""
                    INSERT INTO casms_core.cruise_port(
                        id, cruise_id, seq, port_id, country_code, arrival_at, departure_at,
                        ship_port_fee_vnd, earliest_disembark_at, all_aboard_deadline_at, shore_access_applicable)
                    VALUES (?, ?, 1, ?, 'VN', ?, ?, 1000000, ?, ?, true)
                    """, stopId, cruiseId, portId, Timestamp.from(dep), Timestamp.from(ret),
                    Timestamp.from(disembark), Timestamp.from(allAboard));
            jdbc.update("""
                    INSERT INTO casms_core.offering_placement(id, offering_id, destination_id, status, created_by, updated_by)
                    VALUES (?, ?, ?, 'ACTIVE', ?, ?)
                    """, plcId, offId, destId, supUserId, supUserId);
            jdbc.update("""
                    INSERT INTO casms_core.shore_offering_terms(
                        id, offering_id, duration_basis, outbound_transfer_minutes, activity_duration_minutes,
                        return_transfer_minutes, tour_buffer_minutes, total_duration_minutes,
                        availability_windows_json, confirmed_capacity, effective_from, effective_to, updated_by)
                    VALUES (?, ?, 'TOTAL_INCLUSIVE', 15, 120, 15, 15, 150, CAST('[]' AS jsonb), 30, ?, ?, ?)
                    """, UUID.randomUUID(), offId, Date.valueOf(TODAY.minusDays(5)), Date.valueOf(TODAY.plusDays(90)), adminId);
        });
        expect("POST", "/api/supplier/me/offerings/" + offId + "/activate",
                shoreSup, Map.of("revision", shoreOffCreated.path("revision").asLong()), 200);

        // 1. Without covering APPROVED rate -> NO CAN_CONFIRM, blocker NO_COVERING_APPROVED_RATE
        JsonNode item1 = findDiscoveryCruise(shoreSup, cruiseId);
        assertThat(jsonStrings(item1.path("allowedActions"))).doesNotContain("CAN_CONFIRM");
        assertThat(jsonStrings(item1.path("actionBlockers"))).contains("NO_COVERING_APPROVED_RATE");

        // 2. Create direct APPROVED rate covering stop date -> CAN_CONFIRM appears & POST succeeds
        var rate = expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", shoreSup, Map.of(
                "offeringId", offId.toString(), "priceVnd", 450000, "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(60).toString()), 201);
        UUID rateId = UUID.fromString(rate.path("id").asText());

        JsonNode item2 = findDiscoveryCruise(shoreSup, cruiseId);
        assertThat(jsonStrings(item2.path("allowedActions"))).contains("CAN_CONFIRM");

        var conf1 = expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", shoreSup, Map.of(
                "cruisePortId", stopId.toString(), "offeringId", offId.toString(),
                "confirmedStartsAt", disembark.toString(), "confirmedEndsAt", allAboard.toString(),
                "confirmedCapacity", 25), 201);
        UUID conf1Id = UUID.fromString(conf1.path("id").asText());

        // 3. No dependent offering_window -> CAN_REVOKE advertised
        assertThat(jsonStrings(findDiscoveryCruise(shoreSup, cruiseId).path("allowedActions"))).contains("CAN_REVOKE");

        // 4. Attach dependent offering_window (capacity 20) -> CAN_REVOKE removed, blocker shown, revoke returns 409
        UUID coId = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise_offering(
                        id, cruise_id, offering_id, placement_id, source_kind, supplier_id, contract_id, rate_id,
                        offering_name, price_per_passenger_vnd, commission_rate, created_by, offering_capacity_limit)
                    VALUES (?, ?, ?, ?, 'COMMERCIAL', ?, ?, ?, 'Kayak Shore Tour', 450000, 0.15, ?, 30)
                    """, coId, cruiseId, offId, plcId, shoreSupId, contractId, rateId, adminId);
            jdbc.update("""
                    INSERT INTO casms_core.offering_window(id, cruise_id, cruise_offering_id, cruise_port_id, seq, starts_at, ends_at, capacity)
                    VALUES (?, ?, ?, ?, 1, ?, ?, 20)
                    """, UUID.randomUUID(), cruiseId, coId, stopId, Timestamp.from(winStart), Timestamp.from(winEnd));
        });
        JsonNode item4 = findDiscoveryCruise(shoreSup, cruiseId);
        assertThat(jsonStrings(item4.path("allowedActions"))).doesNotContain("CAN_REVOKE");
        assertThat(jsonStrings(item4.path("actionBlockers"))).contains("REVOKE_BLOCKED_BY_OFFERING_WINDOW");
        assertThat(raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + conf1Id + "/revoke", shoreSup, null).statusCode())
                .isEqualTo(409);

        // 5. Alternative confirmation with INSUFFICIENT capacity (10 < 20) -> conf1 STILL blocked (cannot revoke conf1, though alt can be revoked!)
        var confLow = expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", shoreSup, Map.of(
                "cruisePortId", stopId.toString(), "offeringId", offId.toString(),
                "confirmedStartsAt", winStart.toString(), "confirmedEndsAt", winEnd.toString(),
                "confirmedCapacity", 10), 201);
        assertThat(raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + conf1Id + "/revoke", shoreSup, null).statusCode())
                .isEqualTo(409);
        // Clean up confLow so we can verify sufficient alternative next
        expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + confLow.path("id").asText() + "/revoke", shoreSup, null, 200);

        // 6. Alternative confirmation with SUFFICIENT capacity (22 >= 20) -> CAN_REVOKE true & revoking conf1 succeeds (200)
        var confOk = expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", shoreSup, Map.of(
                "cruisePortId", stopId.toString(), "offeringId", offId.toString(),
                "confirmedStartsAt", winStart.toString(), "confirmedEndsAt", winEnd.toString(),
                "confirmedCapacity", 22), 201);
        UUID confOkId = UUID.fromString(confOk.path("id").asText());
        assertThat(jsonStrings(findDiscoveryCruise(shoreSup, cruiseId).path("allowedActions"))).contains("CAN_REVOKE");
        expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + conf1Id + "/revoke", shoreSup, null, 200);

        // Now confOk is the sole confirmation -> CAN_REVOKE blocked again!
        assertThat(jsonStrings(findDiscoveryCruise(shoreSup, cruiseId).path("allowedActions"))).doesNotContain("CAN_REVOKE");

        // 7. General availability covering [winStart, winEnd] with confirmed_capacity >= 20 -> CAN_REVOKE true & revoking confOk succeeds!
        String availJson = "[{\"start\":\"" + disembark + "\",\"end\":\"" + allAboard + "\"}]";
        new TransactionTemplate(transactions).executeWithoutResult(st ->
                jdbc.update("UPDATE casms_core.shore_offering_terms SET availability_windows_json = CAST(? AS jsonb), confirmed_capacity = 25 WHERE offering_id = ?",
                        availJson, offId));
        assertThat(jsonStrings(findDiscoveryCruise(shoreSup, cruiseId).path("allowedActions"))).contains("CAN_REVOKE");
        expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + confOkId + "/revoke", shoreSup, null, 200);
    }

    // --- Helpers ---
    private record ShipFixture(UUID shipId, UUID modelVersionId, UUID templateId, UUID templateVersionId) {}

    private static final List<Double> IDENTITY_M4 = List.of(
            1d, 0d, 0d, 0d, 0d, 1d, 0d, 0d, 0d, 0d, 1d, 0d, 0d, 0d, 0d, 1d);

    private record UserAuth(UUID id, String token) {}

    private UserAuth auth(HumanRole role, UUID supplierId) throws Exception {
        String uname = "uiv1_" + role.name().toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 8);
        UUID uid = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """, uid, uname, encoder.encode(PW), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", uid, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", uname, "password", PW), 200);
        return new UserAuth(uid, login.path("accessToken").asText());
    }

    private ShipFixture seedShipAndTemplate(UUID actorId, UUID opsId) throws Exception {
        String adminTok = token(HumanRole.ADMIN, null);
        var sm = auth(HumanRole.SHIP_MANAGER, null);
        var model = expect("POST", "/api/ship-models", adminTok, Map.of(
                "code", "SM-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                "name", "UI V1 Model",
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
                "code", sCode, "name", "UI V1 Ship " + sCode, "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "UI-V1"), 201).path("id").asText());
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, opsId);
        return new ShipFixture(shipId, verId, tplRef.templateId(), tplRef.templateVersionId());
    }

    private UUID seedCruise(ShipFixture f, UUID actorId, String status, Instant dep, Instant ret) {
        UUID cid = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> jdbc.update("""
                INSERT INTO casms_core.cruise(
                    id, code, title, ship_id, model_version_id, template_id, template_version_id,
                    template_snapshot, departure_at, return_at, sale_open_at, sale_close_at,
                    scope_country, max_passengers, status, created_by, updated_by)
                VALUES (?, ?, 'UI V1 Test Cruise', ?, ?, ?, ?, CAST('{}' AS jsonb), ?, ?, ?, ?, 'VN', 60, ?, ?, ?)
                """, cid, "CR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                f.shipId(), f.modelVersionId(), f.templateId(), f.templateVersionId(),
                Timestamp.from(dep), Timestamp.from(ret),
                Timestamp.from(dep.minusSeconds(86400 * 30)), Timestamp.from(dep.minusSeconds(86400)),
                status, actorId, actorId));
        return cid;
    }

    private UUID seedConfirmedCommercialSnapshot(
            UUID cruiseId, UUID supId, UUID contractId, UUID rateId, UUID offId,
            UUID bookerId, UUID cmId, UUID opsId, long payableVnd, String targetCruiseStatus) {
        UUID coId = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise_offering(
                        id, cruise_id, offering_id, source_kind, supplier_id, contract_id, rate_id,
                        offering_name, price_per_passenger_vnd, commission_rate, created_by)
                    VALUES (?, ?, ?, 'COMMERCIAL', ?, ?, ?, 'Dual Grain Service', ?, 0.20, ?)
                    """, coId, cruiseId, offId, supId, contractId, rateId, payableVnd, cmId);
            jdbc.update("""
                    INSERT INTO casms_core.service_package(
                        id, cruise_id, code, name, unit_price_vnd, commission_unit_vnd, supplier_payable_unit_vnd, created_by)
                    VALUES (?, ?, ?, 'UI V1 Pkg', ?, 0, ?, ?)
                    """, pkgId, cruiseId, "PKG-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                    payableVnd, payableVnd, cmId);
            jdbc.update("""
                    UPDATE casms_core.cruise
                    SET status = ?, submitted_by = ?, submitted_at = now(), approved_by = ?, approved_at = now()
                    WHERE id = ?
                    """, targetCruiseStatus, cmId, opsId, cruiseId);
            jdbc.update("""
                    INSERT INTO casms_core.booking(
                        id, booking_code, cruise_id, booker_user_id, service_package_id, booking_status, payment_status,
                        passenger_count, room_total_vnd, package_total_vnd, total_amount_vnd, currency,
                        hold_expires_at, payment_reference, idempotency_key)
                    VALUES (?, ?, ?, ?, ?, 'CONFIRMED', 'PAID', 1, 1000000, ?, ?, 'VND', now(), ?, ?)
                    """, bookingId, "BK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                    cruiseId, bookerId, pkgId, payableVnd, 1_000_000L + payableVnd,
                    "PAY-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(), UUID.randomUUID().toString());
            jdbc.update("""
                    INSERT INTO casms_core.booking_offering_snapshot(
                        id, booking_id, cruise_id, cruise_offering_id, supplier_id, contract_id, rate_id,
                        offering_name_snapshot, unit_price_vnd, commission_rate, commission_unit_vnd,
                        supplier_payable_unit_vnd, allocated_passengers, gross_total_vnd,
                        commission_total_vnd, supplier_payable_total_vnd)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'Dual Grain Service', ?, 0.00, 0, ?, 1, ?, 0, ?)
                    """, UUID.randomUUID(), bookingId, cruiseId, coId, supId, contractId, rateId,
                    payableVnd, payableVnd, payableVnd, payableVnd);
        });
        return bookingId;
    }

    private void seedCruiseTeam(UUID cruiseId, UUID supId, UUID teamId, UUID contractId, UUID actorId, long totalCostVnd) {
        new TransactionTemplate(transactions).executeWithoutResult(st -> jdbc.update("""
                INSERT INTO casms_core.cruise_team(
                    id, cruise_id, team_role, supplier_id, supplier_team_id, contract_id,
                    headcount_info, billable_days, day_rate_vnd, total_cost_vnd,
                    valid_from, valid_to, frozen, assigned_by)
                VALUES (?, ?, 'SHIP_CREW', ?, ?, ?, 10, 2, ?, ?, ?, ?, true, ?)
                """, UUID.randomUUID(), cruiseId, supId, teamId, contractId,
                totalCostVnd / 2, totalCostVnd, Date.valueOf(TODAY.minusDays(60)), Date.valueOf(TODAY.plusDays(120)), actorId));
    }

    private void seedCruiseCosts(UUID cruiseId, UUID actorId, Map<String, String> costTypeToGroup) {
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            for (var e : costTypeToGroup.entrySet()) {
                jdbc.update("""
                        INSERT INTO casms_core.cruise_cost(
                            id, cruise_id, cost_group, cost_type, description,
                            estimated_vnd, actual_vnd, verification_status, created_by, verified_by, verified_at)
                        VALUES (?, ?, ?, ?, 'Verified cost', 100000, 100000, 'VERIFIED', ?, ?, now())
                        """, UUID.randomUUID(), cruiseId, e.getValue(), e.getKey(), actorId, actorId);
            }
        });
    }

    private void seedCruiseSyncClosed(UUID cruiseId, UUID actorId) {
        new TransactionTemplate(transactions).executeWithoutResult(st -> jdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, source_inventory_status, closed_at, closed_by)
                VALUES (?, 'CLOSED', 'VERIFIED_ZERO_SOURCES', now(), ?)
                """, cruiseId, actorId));
    }

    private JsonNode createActiveContract(String asm, String fin, UUID supId, LocalDate from, LocalDate to) throws Exception {
        var c = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "CTR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                "validFrom", from.toString(), "validTo", to.toString(),
                "signedOn", from.toString(), "documentRef", "fixture.pdf", "terms", "Standard"), 201);
        var sub = expect("POST", "/api/suppliers/" + supId + "/contracts/" + c.path("id").asText() + "/submit",
                asm, Map.of("revision", c.path("revision").asLong()), 200);
        return expect("POST", "/api/suppliers/" + supId + "/contracts/" + c.path("id").asText() + "/approve",
                fin, Map.of("revision", sub.path("revision").asLong()), 200);
    }

    private JsonNode findGrain(JsonNode breakdown, UUID cruiseId, String settlementType) {
        for (JsonNode g : breakdown) {
            if (cruiseId.toString().equals(g.path("cruiseId").asText())
                    && settlementType.equals(g.path("settlementType").asText())) {
                return g;
            }
        }
        throw new AssertionError("Grain not found for cruise=" + cruiseId + " type=" + settlementType + " in " + breakdown);
    }

    private JsonNode findDiscoveryCruise(String supToken, UUID cruiseId) throws Exception {
        var page = expect("GET", "/api/supplier/me/shore-confirmation-cruises?includePortMatchedDrafts=true&page=0&size=100",
                supToken, null, 200);
        for (JsonNode item : page.path("items")) {
            if (cruiseId.toString().equals(item.path("cruiseId").asText())) return item;
        }
        throw new AssertionError("Cruise " + cruiseId + " not found in shore-confirmation-cruises: " + page);
    }

    private List<String> jsonStrings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) arr.forEach(n -> out.add(n.asText()));
        return out;
    }

    private UUID createActiveSupplier(String asmToken, String kind, List<String> caps) throws Exception {
        var sup = expect("POST", "/api/suppliers", asmToken, Map.of(
                "code", "SUP-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                "name", "Test Supplier " + kind, "kind", kind,
                "contactName", "Mgr", "contactEmail", "mgr-" + UUID.randomUUID().toString().substring(0, 6) + "@ocevie.invalid",
                "contactPhone", "0901234567"), 201);
        UUID sid = UUID.fromString(sup.path("id").asText());
        var capRes = expect("PUT", "/api/suppliers/" + sid + "/capabilities", asmToken, Map.of(
                "capabilities", caps, "revision", sup.path("revision").asLong()), 200);
        expect("POST", "/api/suppliers/" + sid + "/activate", asmToken, Map.of(
                "revision", capRes.path("revision").asLong()), 200);
        return sid;
    }

    private UUID seedUserId(HumanRole role, UUID supplierId) {
        String uname = "uiv1_" + role.name().toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 8);
        UUID uid = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """, uid, uname, encoder.encode(PW), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", uid, supplierId);
            }
        });
        return uid;
    }

    private String token(HumanRole role, UUID supplierId) throws Exception {
        String uname = "uiv1_" + role.name().toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 8);
        UUID uid = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """, uid, uname, encoder.encode(PW), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", uid, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", uname, "password", PW), 200);
        return login.path("accessToken").asText();
    }

    private HttpResponse<String> raw(String method, String path, String tok, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", "application/json");
        if (tok != null) b.header("Authorization", "Bearer " + tok);
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode expect(String method, String path, String tok, Object body, int status) throws Exception {
        var r = raw(method, path, tok, body);
        assertThat(r.statusCode()).withFailMessage("Expected %s on %s %s, got %s: %s",
                status, method, path, r.statusCode(), r.body()).isEqualTo(status);
        return r.body() == null || r.body().isBlank() ? json.createObjectNode() : json.readTree(r.body());
    }
}
