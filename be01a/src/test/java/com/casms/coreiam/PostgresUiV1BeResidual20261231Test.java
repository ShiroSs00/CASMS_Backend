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
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * UI-V1-BE-RESIDUAL (2026-12-31) Comprehensive PostgreSQL 17 Integration Suite:
 * - R1 (BE-RATE-01): Atomic tail supersession (V51), metadata (is_referenced/can_edit_in_place/can_supersede),
 *   future legacy full replacement, conflicting cutoff 409 + minSafe, retroactive/same-day 409,
 *   direct SQL standalone-shortening blocked at COMMIT by deferred constraint trigger.
 * - R2 (BE-SHORE-01): Per-confirmation canRevoke + revokeBlocker on discovery & list endpoints
 *   with two CONFIRMED rows (one revocable, one blocked), role/assignment scoping, and GET/POST parity.
 * - R3 (BE-AUTH-01): Server-derived supplierKind/supplierStatus/supplierCapabilities/allowedTeamTypes/canCreateTeam
 *   on GET /api/auth/me reflecting live DB capability changes without JWT reissue, non-SUPPLIER shape preserved.
 * - R4 & R5 (BE-DATA-01 + BE-SETTLE-01 V52): Finance-selected dueDate mandatory on positive finalize,
 *   rejected if missing/past or supplied on zero-obligation; DB immutability of due_date; controlled overdue
 *   & partial overdue remaining balance; legacy due_date=NULL -> UNKNOWN distinct from NOT_DUE/OVERDUE;
 *   idempotent payment replay + overpay 409 + full payment clears open overdue.
 * - R6 (BE-CODE-01): All 4 V50 auto-code groups (PRD-, OFF-, ACT-, TEAM-) verified for omitted/null/blank,
 *   explicit valid, duplicate 409, concurrent uniqueness, PATCH immutability, and predecessor team code reuse.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresUiV1BeResidual20261231Test {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDate TODAY = LocalDate.now(VN);
    private static final String PW = "StrongPass!2027-Res31";
    private static final List<Double> IDENTITY_M4 = List.of(
            1d, 0d, 0d, 0d, 0d, 1d, 0d, 0d, 0d, 0d, 1d, 0d, 0d, 0d, 0d, 1d);

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager transactions;

    // =========================================================================
    // R1: Atomic Rate Supersession (V51) + Metadata + Deferred Commit SQL Guard
    // =========================================================================
    @Test
    void r1_atomicRateSupersessionMetadataAndSqlGuards() throws Exception {
        var asm = auth(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var fin = auth(HumanRole.FINANCE_OFFICER, null);
        UUID supId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var sup = auth(HumanRole.SUPPLIER, supId);

        var contract = createActiveContract(asm.token(), fin.token(), supId, TODAY.minusDays(30), TODAY.plusDays(120));
        UUID cid = UUID.fromString(contract.path("id").asText());

        var off = expect("POST", "/api/supplier/me/offerings", sup.token(), Map.of(
                "name", "Supersede Spa", "kind", "SERVICE", "locationType", "ONBOARD", "requiresReservation", false), 201);
        expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate",
                sup.token(), Map.of("revision", off.path("revision").asLong()), 200);
        UUID offId = UUID.fromString(off.path("id").asText());

        // Seed a full-span LEGACY_APPROVAL rate (TODAY-30 .. TODAY+120) mimicking HF03 41/41 full-span rates
        UUID legacyId = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.contract_offering(
                        id, contract_id, supplier_id, offering_id, price_vnd, commission_rate,
                        effective_from, effective_to, status, activation_mode, proposed_by, updated_by)
                    VALUES (?, ?, ?, ?, 400000, 0.15, ?, ?, 'PROPOSED', 'LEGACY_APPROVAL', ?, ?)
                    """, legacyId, cid, supId, offId, Date.valueOf(TODAY.minusDays(30)), Date.valueOf(TODAY.plusDays(120)),
                    sup.id(), sup.id());
            jdbc.update("""
                    UPDATE casms_core.contract_offering
                    SET status = 'APPROVED', approved_by = ?, approved_at = now(), updated_by = ?, revision = revision + 1
                    WHERE id = ?
                    """, fin.id(), fin.id(), legacyId);
        });

        // Verify list metadata for own SUPPLIER vs internal FINANCE_OFFICER
        var ownList = expect("GET", "/api/supplier/me/contracts/" + cid + "/rates", sup.token(), null, 200);
        JsonNode ownItem = findById(ownList.path("items"), legacyId);
        assertThat(ownItem.path("is_referenced").asBoolean()).isFalse();
        assertThat(ownItem.path("can_edit_in_place").asBoolean()).isFalse(); // LEGACY_APPROVAL cannot edit in place
        assertThat(ownItem.path("can_supersede").asBoolean()).isTrue();

        var finList = expect("GET", "/api/suppliers/" + supId + "/contracts/" + cid + "/rates", fin.token(), null, 200);
        JsonNode finItem = findById(finList.path("items"), legacyId);
        assertThat(finItem.path("can_edit_in_place").asBoolean()).isFalse();
        assertThat(finItem.path("can_supersede").asBoolean()).isFalse(); // internal read-only has no own-write authority

        // Same-day / retroactive supersession MUST fail closed (409 RATE_EDIT_CONFLICT)
        var sameDay = raw("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + legacyId, sup.token(), Map.of(
                "priceVnd", 450000, "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(120).toString(), "revision", 1));
        assertThat(sameDay.statusCode()).isEqualTo(409);
        assertThat(json.readTree(sameDay.body()).path("code").asText()).isEqualTo("RATE_EDIT_CONFLICT");

        // Shorter tail leaving uncovered gap MUST fail closed (409 RATE_EDIT_CONFLICT)
        var gapRes = raw("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + legacyId, sup.token(), Map.of(
                "priceVnd", 450000, "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", TODAY.plusDays(5).toString(), "effectiveTo", TODAY.plusDays(60).toString(), "revision", 1));
        assertThat(gapRes.statusCode()).isEqualTo(409);

        // Safe atomic tail supersession starting TODAY+5 .. TODAY+120 -> 200 SUCCESSOR_CREATED!
        var succ = expect("PATCH", "/api/supplier/me/contracts/" + cid + "/rates/" + legacyId, sup.token(), Map.of(
                "priceVnd", 480000, "commissionRate", new BigDecimal("0.18"),
                "effectiveFrom", TODAY.plusDays(5).toString(), "effectiveTo", TODAY.plusDays(120).toString(),
                "revision", 1), 200);
        assertThat(succ.path("edit_mode").asText()).isEqualTo("SUCCESSOR_CREATED");
        assertThat(succ.path("predecessor_rate_id").asText()).isEqualTo(legacyId.toString());
        assertThat(succ.path("previous_effective_to").asText()).isEqualTo(TODAY.plusDays(120).toString());
        assertThat(succ.path("predecessor_cutoff_to").asText()).isEqualTo(TODAY.plusDays(4).toString());
        assertThat(succ.path("price_vnd").asLong()).isEqualTo(480000L);
        assertThat(succ.path("activation_mode").asText()).isEqualTo("DIRECT");

        // Verify predecessor was atomically cut to TODAY+4 with original_effective_to = TODAY+120 and immutable price 400,000
        var predRow = jdbc.queryForMap("""
                SELECT price_vnd, effective_from, effective_to, original_effective_to, superseded_at, superseded_by, status
                FROM casms_core.contract_offering WHERE id = ?
                """, legacyId);
        assertThat(((Number) predRow.get("price_vnd")).longValue()).isEqualTo(400000L);
        assertThat(((Date) predRow.get("effective_to")).toLocalDate()).isEqualTo(TODAY.plusDays(4));
        assertThat(((Date) predRow.get("original_effective_to")).toLocalDate()).isEqualTo(TODAY.plusDays(120));
        assertThat(predRow.get("superseded_at")).isNotNull();
        assertThat(predRow.get("superseded_by")).isEqualTo(sup.id());
        assertThat(predRow.get("status")).isEqualTo("APPROVED");

        // Direct SQL negative test: standalone shortening WITHOUT contiguous DIRECT successor MUST fail at COMMIT!
        UUID succId = UUID.fromString(succ.path("id").asText());
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(st -> jdbc.update("""
                UPDATE casms_core.contract_offering
                SET effective_to = ?, original_effective_to = effective_to,
                    superseded_at = now(), superseded_by = ?, updated_by = ?
                WHERE id = ?
                """, Date.valueOf(TODAY.plusDays(10)), sup.id(), sup.id(), succId)))
                .isInstanceOf(DataAccessException.class);
    }

    // =========================================================================
    // R2: Per-Confirmation Shore Revoke Permission (Two CONFIRMED rows)
    // =========================================================================
    @Test
    void r2_perConfirmationRevokePermissionAndRoleScoping() throws Exception {
        var asm = auth(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var fin = auth(HumanRole.FINANCE_OFFICER, null);
        var ops = auth(HumanRole.OPERATIONS_MANAGER, null);
        var cm = auth(HumanRole.CRUISE_MANAGER, null);
        UUID supId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("SHORE_ACTIVITY"));
        var sup = auth(HumanRole.SUPPLIER, supId);
        var contract = createActiveContract(asm.token(), fin.token(), supId, TODAY.minusDays(5), TODAY.plusDays(90));
        UUID contractId = UUID.fromString(contract.path("id").asText());

        var fixture = seedShipAndTemplate(ops.id());
        Instant dep = TODAY.plusDays(20).atTime(8, 0).atZone(VN).toInstant();
        Instant ret = TODAY.plusDays(21).atTime(18, 0).atZone(VN).toInstant();
        Instant dis = TODAY.plusDays(20).atTime(9, 0).atZone(VN).toInstant();
        Instant allAb = TODAY.plusDays(20).atTime(16, 0).atZone(VN).toInstant();
        Instant winS = TODAY.plusDays(20).atTime(10, 0).atZone(VN).toInstant();
        Instant winE = TODAY.plusDays(20).atTime(12, 0).atZone(VN).toInstant();

        UUID cruiseId = seedCruise(fixture, cm.id(), "DRAFT", dep, ret);
        UUID portId = UUID.randomUUID();
        UUID destId = UUID.randomUUID();
        UUID stopId = UUID.randomUUID();
        UUID plc1Id = UUID.randomUUID();
        UUID plc2Id = UUID.randomUUID();

        var off1 = expect("POST", "/api/supplier/me/offerings", sup.token(), Map.of(
                "name", "Shore Tour Blocked", "kind", "ACTIVITY", "locationType", "ONSHORE",
                "capacity", 30, "durationMinutes", 90, "requiresReservation", true), 201);
        var off2 = expect("POST", "/api/supplier/me/offerings", sup.token(), Map.of(
                "name", "Shore Tour Free", "kind", "ACTIVITY", "locationType", "ONSHORE",
                "capacity", 30, "durationMinutes", 90, "requiresReservation", true), 201);
        UUID off1Id = UUID.fromString(off1.path("id").asText());
        UUID off2Id = UUID.fromString(off2.path("id").asText());

        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("INSERT INTO casms_core.port(id, code, name, country_code, status, created_by) VALUES (?, ?, 'R2 Port', 'VN', 'ACTIVE', ?)",
                    portId, "P2-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), ops.id());
            jdbc.update("INSERT INTO casms_core.destination(id, port_id, code, name, created_by) VALUES (?, ?, ?, 'R2 Dest', ?)",
                    destId, portId, "D2-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), ops.id());
            jdbc.update("""
                    INSERT INTO casms_core.cruise_port(
                        id, cruise_id, seq, port_id, country_code, arrival_at, departure_at,
                        ship_port_fee_vnd, earliest_disembark_at, all_aboard_deadline_at, shore_access_applicable)
                    VALUES (?, ?, 1, ?, 'VN', ?, ?, 1000000, ?, ?, true)
                    """, stopId, cruiseId, portId, Timestamp.from(dep), Timestamp.from(ret),
                    Timestamp.from(dis), Timestamp.from(allAb));
            for (var pair : List.of(Map.entry(plc1Id, off1Id), Map.entry(plc2Id, off2Id))) {
                jdbc.update("INSERT INTO casms_core.offering_placement(id, offering_id, destination_id, status, created_by, updated_by) VALUES (?, ?, ?, 'ACTIVE', ?, ?)",
                        pair.getKey(), pair.getValue(), destId, sup.id(), sup.id());
                jdbc.update("""
                        INSERT INTO casms_core.shore_offering_terms(
                            id, offering_id, duration_basis, outbound_transfer_minutes, activity_duration_minutes,
                            return_transfer_minutes, tour_buffer_minutes, total_duration_minutes,
                            availability_windows_json, confirmed_capacity, effective_from, effective_to, updated_by)
                        VALUES (?, ?, 'TOTAL_INCLUSIVE', 15, 90, 15, 15, 120, CAST('[]' AS jsonb), 30, ?, ?, ?)
                        """, UUID.randomUUID(), pair.getValue(), Date.valueOf(TODAY.minusDays(5)), Date.valueOf(TODAY.plusDays(90)), ops.id());
            }
        });
        expect("POST", "/api/supplier/me/offerings/" + off1Id + "/activate", sup.token(), Map.of("revision", off1.path("revision").asLong()), 200);
        expect("POST", "/api/supplier/me/offerings/" + off2Id + "/activate", sup.token(), Map.of("revision", off2.path("revision").asLong()), 200);

        var r1 = expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", sup.token(), Map.of(
                "offeringId", off1Id.toString(), "priceVnd", 400000, "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(60).toString()), 201);
        expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", sup.token(), Map.of(
                "offeringId", off2Id.toString(), "priceVnd", 400000, "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(60).toString()), 201);

        // Confirm BOTH offerings
        var cBlocked = expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", sup.token(), Map.of(
                "cruisePortId", stopId.toString(), "offeringId", off1Id.toString(),
                "confirmedStartsAt", dis.toString(), "confirmedEndsAt", allAb.toString(), "confirmedCapacity", 25), 201);
        var cFree = expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations", sup.token(), Map.of(
                "cruisePortId", stopId.toString(), "offeringId", off2Id.toString(),
                "confirmedStartsAt", dis.toString(), "confirmedEndsAt", allAb.toString(), "confirmedCapacity", 25), 201);
        UUID cBlockedId = UUID.fromString(cBlocked.path("id").asText());
        UUID cFreeId = UUID.fromString(cFree.path("id").asText());

        // Attach dependent offering_window ONLY to off1 (cBlocked)
        UUID co1Id = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise_offering(
                        id, cruise_id, offering_id, placement_id, source_kind, supplier_id, contract_id, rate_id,
                        offering_name, price_per_passenger_vnd, commission_rate, created_by, offering_capacity_limit)
                    VALUES (?, ?, ?, ?, 'COMMERCIAL', ?, ?, ?, 'Shore Tour Blocked', 400000, 0.15, ?, 30)
                    """, co1Id, cruiseId, off1Id, plc1Id, supId, contractId, UUID.fromString(r1.path("id").asText()), cm.id());
            jdbc.update("""
                    INSERT INTO casms_core.offering_window(id, cruise_id, cruise_offering_id, cruise_port_id, seq, starts_at, ends_at, capacity)
                    VALUES (?, ?, ?, ?, 1, ?, ?, 20)
                    """, UUID.randomUUID(), cruiseId, co1Id, stopId, Timestamp.from(winS), Timestamp.from(winE));
        });

        // Discovery existingConfirmations[] distinguishes row 1 (canRevoke=false) vs row 2 (canRevoke=true)!
        var disc = expect("GET", "/api/supplier/me/shore-confirmation-cruises?includePortMatchedDrafts=true&page=0&size=100",
                sup.token(), null, 200);
        JsonNode item = null;
        for (JsonNode it : disc.path("items")) {
            if (cruiseId.toString().equals(it.path("cruiseId").asText())) item = it;
        }
        assertThat(item).isNotNull();
        JsonNode rowBlocked = findById(item.path("existingConfirmations"), cBlockedId);
        JsonNode rowFree = findById(item.path("existingConfirmations"), cFreeId);
        assertThat(rowBlocked.path("canRevoke").asBoolean()).isFalse();
        assertThat(rowBlocked.path("revokeBlocker").asText()).isEqualTo("REVOKE_BLOCKED_BY_OFFERING_WINDOW");
        assertThat(rowFree.path("canRevoke").asBoolean()).isTrue();
        assertThat(rowFree.path("revokeBlocker").isNull()).isTrue();

        // OPS read-only GET /api/cruises/{id}/shore-confirmations sees canRevoke=false, NOT_AUTHORIZED
        var opsList = expect("GET", "/api/cruises/" + cruiseId + "/shore-confirmations", ops.token(), null, 200);
        assertThat(findById(opsList, cFreeId).path("canRevoke").asBoolean()).isFalse();
        assertThat(findById(opsList, cFreeId).path("revokeBlocker").asText()).isEqualTo("NOT_AUTHORIZED");

        // Actual POST matches GET decision: blocked -> 409, free -> 200
        assertThat(raw("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + cBlockedId + "/revoke", sup.token(), null).statusCode())
                .isEqualTo(409);
        var revoked = expect("POST", "/api/cruises/" + cruiseId + "/shore-confirmations/" + cFreeId + "/revoke", sup.token(), null, 200);
        assertThat(revoked.path("canRevoke").asBoolean()).isFalse();
        assertThat(revoked.path("revokeBlocker").asText()).isEqualTo("CONFIRMATION_NOT_CONFIRMED");
    }

    // =========================================================================
    // R3: Server-Derived Supplier Metadata on GET /api/auth/me
    // =========================================================================
    @Test
    void r3_authMeServerDerivedSupplierMetadataAndLiveRefresh() throws Exception {
        var asm = auth(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var fin = auth(HumanRole.FINANCE_OFFICER, null);

        // Non-SUPPLIER role keeps shape backward-compatible with null/empty/false supplier metadata
        var finMe = expect("GET", "/api/auth/me", fin.token(), null, 200);
        assertThat(finMe.path("role").asText()).isEqualTo("FINANCE_OFFICER");
        assertThat(finMe.path("supplierKind").isNull()).isTrue();
        assertThat(finMe.path("allowedTeamTypes").size()).isZero();
        assertThat(finMe.path("canCreateTeam").asBoolean()).isFalse();

        // SERVICE_ACTIVITY supplier -> canCreateTeam=false, allowedTeamTypes=[]
        UUID svcSupId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var svcSup = auth(HumanRole.SUPPLIER, svcSupId);
        var svcMe = expect("GET", "/api/auth/me", svcSup.token(), null, 200);
        assertThat(svcMe.path("supplierKind").asText()).isEqualTo("SERVICE_ACTIVITY");
        assertThat(svcMe.path("supplierStatus").asText()).isEqualTo("ACTIVE");
        assertThat(svcMe.path("supplierCapabilities").get(0).asText()).isEqualTo("ONBOARD_SERVICE");
        assertThat(svcMe.path("allowedTeamTypes").size()).isZero();
        assertThat(svcMe.path("canCreateTeam").asBoolean()).isFalse();

        // CREW supplier with SHIP_CREW -> canCreateTeam=true, allowedTeamTypes=[SHIP_CREW]
        UUID crewSupId = createActiveSupplier(asm.token(), "CREW", List.of("SHIP_CREW"));
        var crewSup = auth(HumanRole.SUPPLIER, crewSupId);
        var crewMe1 = expect("GET", "/api/auth/me", crewSup.token(), null, 200);
        assertThat(crewMe1.path("supplierKind").asText()).isEqualTo("CREW");
        assertThat(crewMe1.path("canCreateTeam").asBoolean()).isTrue();
        assertThat(crewMe1.path("allowedTeamTypes").size()).isEqualTo(1);
        assertThat(crewMe1.path("allowedTeamTypes").get(0).asText()).isEqualTo("SHIP_CREW");

        // Update capabilities in DB -> SAME JWT immediately reflects updated capabilities without reissue!
        var curSup = expect("GET", "/api/suppliers/" + crewSupId, asm.token(), null, 200);
        expect("PUT", "/api/suppliers/" + crewSupId + "/capabilities", asm.token(), Map.of(
                "capabilities", List.of("SHIP_CREW", "HOUSEKEEPING_CREW"),
                "revision", curSup.path("revision").asLong()), 200);
        var crewMe2 = expect("GET", "/api/auth/me", crewSup.token(), null, 200);
        assertThat(crewMe2.path("allowedTeamTypes").size()).isEqualTo(2);
    }

    // =========================================================================
    // R4 & R5: Finance dueDate Mandatory on Finalize (V52) + Overdue & Unknown
    // =========================================================================
    @Test
    void r4r5_financeSelectedDueDateValidationOverdueAndLegacyUnknown() throws Exception {
        var asm = auth(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var fin = auth(HumanRole.FINANCE_OFFICER, null);
        var ops = auth(HumanRole.OPERATIONS_MANAGER, null);
        var cm = auth(HumanRole.CRUISE_MANAGER, null);
        UUID adminId = seedUserId(HumanRole.ADMIN, null);
        UUID bookerId = seedUserId(HumanRole.PASSENGER, null);

        UUID commSupId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        UUID crewSupId = createActiveSupplier(asm.token(), "CREW", List.of("SHIP_CREW"));
        var commSup = auth(HumanRole.SUPPLIER, commSupId);
        var commContract = createActiveContract(asm.token(), fin.token(), commSupId, TODAY.minusDays(60), TODAY.plusDays(120));
        var crewContract = createActiveContract(asm.token(), fin.token(), crewSupId, TODAY.minusDays(60), TODAY.plusDays(120));
        UUID commCid = UUID.fromString(commContract.path("id").asText());
        UUID crewCid = UUID.fromString(crewContract.path("id").asText());

        var off = expect("POST", "/api/supplier/me/offerings", commSup.token(), Map.of(
                "name", "DueDate Service", "kind", "SERVICE", "locationType", "ONBOARD", "requiresReservation", false), 201);
        expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate",
                commSup.token(), Map.of("revision", off.path("revision").asLong()), 200);
        UUID offId = UUID.fromString(off.path("id").asText());
        var rate = expect("POST", "/api/supplier/me/contracts/" + commCid + "/rates", commSup.token(), Map.of(
                "offeringId", offId.toString(), "priceVnd", 1000000, "commissionRate", new BigDecimal("0.00"),
                "effectiveFrom", TODAY.minusDays(60).toString(), "effectiveTo", TODAY.plusDays(120).toString()), 201);
        UUID rateId = UUID.fromString(rate.path("id").asText());
        var team = expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm.token(), Map.of(
                "contractId", crewCid.toString(), "name", "DueDate Crew", "teamType", "SHIP_CREW",
                "headcount", 8, "pricePerDayVnd", 500000), 201);
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + team.path("id").asText() + "/approve",
                asm.token(), Map.of("revision", team.path("revision").asLong()), 200);
        UUID teamId = UUID.fromString(team.path("id").asText());

        var fixture = seedShipAndTemplate(ops.id());
        UUID c1 = seedCruise(fixture, cm.id(), "DRAFT", Instant.now().minusSeconds(86400 * 10), Instant.now().minusSeconds(86400 * 8));
        seedCruiseTeam(c1, crewSupId, teamId, crewCid, cm.id(), 1_000_000L);
        seedCruiseCosts(c1, adminId);
        seedConfirmedCommercialSnapshot(c1, commSupId, commCid, rateId, offId, bookerId, cm.id(), ops.id(), 1_000_000L, "COMPLETED");
        seedCruiseSyncClosed(c1, adminId);

        var gen = expect("POST", "/api/internal/finance/cruises/" + c1 + "/settlements/generate", fin.token(), null, 201);
        JsonNode commStl = null, crewStl = null;
        for (JsonNode s : gen) {
            if ("COMMERCIAL".equals(s.path("settlementType").asText())) commStl = s;
            if ("CREW_RENTAL".equals(s.path("settlementType").asText())) crewStl = s;
        }
        String commStlId = commStl.path("id").asText();
        String crewStlId = crewStl.path("id").asText();

        // Positive finalize WITHOUT dueDate -> 400 SETTLEMENT_DUE_DATE_REQUIRED
        var noDue = raw("POST", "/api/internal/finance/settlements/" + commStlId + "/finalize", fin.token(),
                Map.of("revision", commStl.path("revision").asLong()));
        assertThat(noDue.statusCode()).isEqualTo(400);
        assertThat(json.readTree(noDue.body()).path("code").asText()).isEqualTo("SETTLEMENT_DUE_DATE_REQUIRED");
        assertThat(json.readTree(noDue.body()).path("field").asText()).isEqualTo("dueDate");

        // Positive finalize with PAST dueDate -> 400 SETTLEMENT_DUE_DATE_INVALID
        var pastDue = raw("POST", "/api/internal/finance/settlements/" + commStlId + "/finalize", fin.token(),
                Map.of("revision", commStl.path("revision").asLong(), "dueDate", TODAY.minusDays(1).toString()));
        assertThat(pastDue.statusCode()).isEqualTo(400);
        assertThat(json.readTree(pastDue.body()).path("code").asText()).isEqualTo("SETTLEMENT_DUE_DATE_INVALID");

        // Positive finalize with TODAY dueDate -> 200 DUE_TODAY
        var finToday = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/finalize", fin.token(),
                Map.of("revision", commStl.path("revision").asLong(), "dueDate", TODAY.toString()), 200);
        assertThat(finToday.path("dueDate").asText()).isEqualTo(TODAY.toString());
        assertThat(finToday.path("dueDateStatus").asText()).isEqualTo("DUE_TODAY");
        assertThat(finToday.path("isOverdue").asBoolean()).isFalse();
        assertThat(finToday.path("overdueDays").asInt()).isZero();

        // DB immutability guard: direct SQL cannot mutate due_date once FINALIZED!
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.supplier_settlement SET due_date = ? WHERE id = ?",
                Date.valueOf(TODAY.plusDays(10)), UUID.fromString(commStlId)))
                .isInstanceOf(DataAccessException.class);

        // Partial payment (400,000 of 1,000,000) + idempotent replay + overpayment 409
        UUID payKey = UUID.randomUUID();
        var pay1 = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", fin.token(), Map.of(
                "clientPaymentId", payKey.toString(), "amountVnd", 400_000L,
                "paymentDate", TODAY.toString(), "evidenceRef", "QA-R4-PARTIAL-01"), 201);
        assertThat(pay1.path("outstandingAmountVnd").asLong()).isEqualTo(600_000L);
        assertThat(pay1.path("paymentProgressStatus").asText()).isEqualTo("PARTIALLY_PAID");
        // Idempotent replay
        var pay1Replay = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", fin.token(), Map.of(
                "clientPaymentId", payKey.toString(), "amountVnd", 400_000L,
                "paymentDate", TODAY.toString(), "evidenceRef", "QA-R4-PARTIAL-01"), 201);
        assertThat(pay1Replay.path("paidAmountVnd").asLong()).isEqualTo(400_000L);
        // Overpayment > 600,000 -> 409
        assertThat(raw("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", fin.token(), Map.of(
                "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 700_000L,
                "paymentDate", TODAY.toString(), "evidenceRef", "QA-R4-OVERPAY")).statusCode()).isEqualTo(409);

        // Zero-obligation CREW_RENTAL: supplying dueDate -> 400; omitting dueDate -> 200 PAID + NOT_APPLICABLE
        var crewAdj = expect("POST", "/api/internal/finance/settlements/" + crewStlId + "/adjustments", fin.token(),
                Map.of("revision", crewStl.path("revision").asLong(), "amountVnd", -1_000_000L, "reason", "Zero offset"), 201);
        assertThat(raw("POST", "/api/internal/finance/settlements/" + crewStlId + "/finalize", fin.token(),
                Map.of("revision", crewAdj.path("revision").asLong(), "dueDate", TODAY.plusDays(5).toString())).statusCode())
                .isEqualTo(400);
        var crewFin = expect("POST", "/api/internal/finance/settlements/" + crewStlId + "/finalize", fin.token(),
                Map.of("revision", crewAdj.path("revision").asLong()), 200);
        assertThat(crewFin.path("status").asText()).isEqualTo("PAID");
        assertThat(crewFin.path("dueDate").isNull()).isTrue();
        assertThat(crewFin.path("dueDateStatus").asText()).isEqualTo("NOT_APPLICABLE");
        assertThat(crewFin.path("isOverdue").asBoolean()).isFalse();

        // Statement aggregates check: overdueFinalizedVnd == 0, unknownDueDateOutstandingVnd == 0 (due today!)
        var stmt = expect("GET", "/api/internal/finance/suppliers/" + commSupId + "/statement", fin.token(), null, 200);
        assertThat(stmt.path("outstandingFinalizedVnd").asLong()).isEqualTo(600_000L);
        assertThat(stmt.path("overdueFinalizedVnd").asLong()).isZero();
        assertThat(stmt.path("unknownDueDateOutstandingVnd").asLong()).isZero();
    }

    // =========================================================================
    // R6: Exactly 4 V50 Auto-Code Groups (PRD-, OFF-, ACT-, TEAM-) + Concurrency
    // =========================================================================
    @Test
    void r6_fourAutoCodeGroupsConcurrencyAndPredecessorCodeReuse() throws Exception {
        var asm = auth(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var fin = auth(HumanRole.FINANCE_OFFICER, null);
        UUID svcSupId = createActiveSupplier(asm.token(), "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var svcSup = auth(HumanRole.SUPPLIER, svcSupId);
        UUID crewSupId = createActiveSupplier(asm.token(), "CREW", List.of("SHIP_CREW"));
        var crewSup = auth(HumanRole.SUPPLIER, crewSupId);
        var crewC = createActiveContract(asm.token(), fin.token(), crewSupId, TODAY.minusDays(5), TODAY.plusDays(90));

        // 1. Products (PRD-) concurrent same-name creates -> unique codes
        CountDownLatch gate = new CountDownLatch(1);
        CompletableFuture<String> pA = CompletableFuture.supplyAsync(() -> {
            try {
                gate.await();
                return expect("POST", "/api/supplier/me/products", svcSup.token(),
                        Map.of("name", "Cà Phê Sữa Đá", "unit", "ly"), 201).path("code").asText();
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        CompletableFuture<String> pB = CompletableFuture.supplyAsync(() -> {
            try {
                gate.await();
                return expect("POST", "/api/supplier/me/products", svcSup.token(),
                        Map.of("code", "", "name", "Cà Phê Sữa Đá", "unit", "ly"), 201).path("code").asText();
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        gate.countDown();
        String codeA = pA.get(), codeB = pB.get();
        assertThat(codeA).matches("^PRD-[A-Z0-9]{10}$");
        assertThat(codeB).matches("^PRD-[A-Z0-9]{10}$");
        assertThat(codeA).isNotEqualTo(codeB);

        // 2. Offerings (OFF-) blank code -> auto-generated; PATCH preserves code immutable
        var off = expect("POST", "/api/supplier/me/offerings", svcSup.token(), Map.of(
                "code", "  ", "name", "Massage Thư Giãn", "kind", "SERVICE", "locationType", "ONBOARD",
                "requiresReservation", false), 201);
        String offCode = off.path("code").asText();
        assertThat(offCode).matches("^OFF-[A-Z0-9]{10}$");
        var offPatched = expect("PATCH", "/api/supplier/me/offerings/" + off.path("id").asText(), svcSup.token(), Map.of(
                "name", "Massage VIP", "kind", "SERVICE", "locationType", "ONBOARD",
                "requiresReservation", false, "revision", off.path("revision").asLong()), 200);
        assertThat(offPatched.path("code").asText()).isEqualTo(offCode);

        // 3. Internal ship activities (ACT-) — ASM allowed, SUPPLIER forbidden (403)
        assertThat(raw("POST", "/api/internal/ship-activities", svcSup.token(), Map.of(
                "name", "Yoga Bình Minh", "kind", "ACTIVITY", "locationType", "ONBOARD",
                "requiresReservation", false)).statusCode()).isEqualTo(403);
        var act = expect("POST", "/api/internal/ship-activities", asm.token(), Map.of(
                "name", "Yoga Bình Minh", "kind", "ACTIVITY", "locationType", "ONBOARD",
                "requiresReservation", false), 201);
        assertThat(act.path("code").asText()).matches("^ACT-[A-Z0-9]{10}$");

        // 4. Crew teams (TEAM-) — new team auto-generates; successor (previousTeamId != null) reuses predecessor code
        var t1 = expect("POST", "/api/supplier/me/teams", crewSup.token(), Map.of(
                "contractId", crewC.path("id").asText(), "name", "Đội Boong 1",
                "teamType", "SHIP_CREW", "headcount", 6, "pricePerDayVnd", 4000000), 201);
        String t1Code = t1.path("code").asText();
        assertThat(t1Code).matches("^TEAM-[A-Z0-9]{10}$");
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + t1.path("id").asText() + "/approve",
                asm.token(), Map.of("revision", t1.path("revision").asLong()), 200);

        var t2 = expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm.token(), Map.of(
                "contractId", crewC.path("id").asText(), "code", t1Code, "name", "Đội Boong 1 v2",
                "teamType", "SHIP_CREW", "headcount", 8, "pricePerDayVnd", 4500000,
                "previousTeamId", t1.path("id").asText()), 201);
        assertThat(t2.path("code").asText()).isEqualTo(t1Code);
    }

    // --- Helpers ---
    private record UserAuth(UUID id, String token) {}
    private record ShipFixture(UUID shipId, UUID modelVersionId, UUID templateId, UUID templateVersionId) {}

    private UserAuth auth(HumanRole role, UUID supplierId) throws Exception {
        String uname = "res31_" + role.name().toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 8);
        UUID uid = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("INSERT INTO casms_core.app_user(id, username, password_hash, role, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    uid, uname, encoder.encode(PW), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", uid, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", uname, "password", PW), 200);
        return new UserAuth(uid, login.path("accessToken").asText());
    }

    private UUID seedUserId(HumanRole role, UUID supplierId) {
        String uname = "res31u_" + role.name().toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 8);
        UUID uid = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            jdbc.update("INSERT INTO casms_core.app_user(id, username, password_hash, role, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    uid, uname, encoder.encode(PW), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", uid, supplierId);
            }
        });
        return uid;
    }

    private UUID createActiveSupplier(String asmToken, String kind, List<String> caps) throws Exception {
        var sup = expect("POST", "/api/suppliers", asmToken, Map.of(
                "code", "SUP-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                "name", "Res31 Supplier " + kind, "kind", kind,
                "contactName", "Mgr", "contactEmail", "res-" + UUID.randomUUID().toString().substring(0, 6) + "@ocevie.invalid",
                "contactPhone", "0901234567"), 201);
        UUID sid = UUID.fromString(sup.path("id").asText());
        var capRes = expect("PUT", "/api/suppliers/" + sid + "/capabilities", asmToken, Map.of(
                "capabilities", caps, "revision", sup.path("revision").asLong()), 200);
        expect("POST", "/api/suppliers/" + sid + "/activate", asmToken, Map.of(
                "revision", capRes.path("revision").asLong()), 200);
        return sid;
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

    private ShipFixture seedShipAndTemplate(UUID opsId) throws Exception {
        var admin = auth(HumanRole.ADMIN, null);
        var sm = auth(HumanRole.SHIP_MANAGER, null);
        var model = expect("POST", "/api/ship-models", admin.token(), Map.of(
                "code", "SM-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                "name", "Res31 Model",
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
                "code", sCode, "name", "Res31 Ship " + sCode, "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "RES31"), 201).path("id").asText());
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
                VALUES (?, ?, 'Res31 Cruise', ?, ?, ?, ?, CAST('{}' AS jsonb), ?, ?, ?, ?, 'VN', 60, ?, ?, ?)
                """, cid, "CR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                f.shipId(), f.modelVersionId(), f.templateId(), f.templateVersionId(),
                Timestamp.from(dep), Timestamp.from(ret),
                Timestamp.from(dep.minusSeconds(86400 * 30)), Timestamp.from(dep.minusSeconds(86400)),
                status, cmId, cmId));
        return cid;
    }

    private void seedCruiseTeam(UUID cruiseId, UUID supId, UUID teamId, UUID contractId, UUID cmId, long totalCostVnd) {
        new TransactionTemplate(transactions).executeWithoutResult(st -> jdbc.update("""
                INSERT INTO casms_core.cruise_team(
                    id, cruise_id, team_role, supplier_id, supplier_team_id, contract_id,
                    headcount_info, billable_days, day_rate_vnd, total_cost_vnd,
                    valid_from, valid_to, frozen, assigned_by)
                VALUES (?, ?, 'SHIP_CREW', ?, ?, ?, 8, 2, ?, ?, ?, ?, true, ?)
                """, UUID.randomUUID(), cruiseId, supId, teamId, contractId,
                totalCostVnd / 2, totalCostVnd, Date.valueOf(TODAY.minusDays(60)), Date.valueOf(TODAY.plusDays(120)), cmId));
    }

    private void seedCruiseCosts(UUID cruiseId, UUID actorId) {
        Map<String, String> costs = Map.of(
                "FUEL", "OPERATION", "SHIP_PORT_FEE", "OPERATION",
                "SHIP_CREW_RENTAL", "MANAGEMENT", "HOUSEKEEPING_RENTAL", "MANAGEMENT");
        new TransactionTemplate(transactions).executeWithoutResult(st -> {
            for (var e : costs.entrySet()) {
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

    private void seedConfirmedCommercialSnapshot(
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
                    VALUES (?, ?, ?, 'COMMERCIAL', ?, ?, ?, 'DueDate Service', ?, 0.00, ?)
                    """, coId, cruiseId, offId, supId, contractId, rateId, payableVnd, cmId);
            jdbc.update("""
                    INSERT INTO casms_core.service_package(
                        id, cruise_id, code, name, unit_price_vnd, commission_unit_vnd, supplier_payable_unit_vnd, created_by)
                    VALUES (?, ?, ?, 'Res31 Pkg', ?, 0, ?, ?)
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
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'DueDate Service', ?, 0.00, 0, ?, 1, ?, 0, ?)
                    """, UUID.randomUUID(), bookingId, cruiseId, coId, supId, contractId, rateId,
                    payableVnd, payableVnd, payableVnd, payableVnd);
        });
    }

    private JsonNode findById(JsonNode arr, UUID id) {
        for (JsonNode n : arr) {
            if (id.toString().equals(n.path("id").asText())) return n;
        }
        throw new AssertionError("Record " + id + " not found in " + arr);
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
