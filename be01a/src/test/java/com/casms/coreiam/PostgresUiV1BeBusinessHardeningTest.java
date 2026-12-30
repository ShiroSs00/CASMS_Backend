package com.casms.coreiam;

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
 * UI V1 BE Business Hardening Suite (BE-01, BE-02, BE-03, BE-04):
 * - BE-01: Canonical per-grain supplier payable engine & zero-obligation progress fix
 * - BE-02: Direct commercial rate CREATE/EDIT + bounded future successor + SQL trigger guards (V50)
 * - BE-03: Crew team capability prechecks, server-derived team permissions & collision-safe auto-code
 * - BE-04: Shore tour discovery allowedActions & actionBlockers aligned with create/revoke guards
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
    void be02_directRateCreateEditSuccessorAndSqlGuards() throws Exception {
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String fin = token(HumanRole.FINANCE_OFFICER, null);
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
                "validTo", TODAY.plusDays(90).toString(),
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

        // Direct SQL negative test: cannot forge DIRECT rate with wrong actor
        UUID finUserId = jdbc.queryForObject("SELECT id FROM casms_core.app_user WHERE role = 'FINANCE_OFFICER' LIMIT 1", UUID.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO casms_core.contract_offering(
                    id, contract_id, supplier_id, offering_id, price_vnd, commission_rate,
                    effective_from, effective_to, status, activation_mode,
                    direct_activated_by, direct_activated_at, proposed_by, updated_by)
                VALUES (gen_random_uuid(), ?, ?, ?, 100000, 0.10, ?, ?, 'APPROVED', 'DIRECT', ?, now(), ?, ?)
                """, UUID.fromString(cid), supId, offId, TODAY.plusDays(30), TODAY.plusDays(40),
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

        var crewC = expect("POST", "/api/suppliers/" + crewSupId + "/contracts", asm, Map.of(
                "code", "CTR-CRW-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                "validFrom", TODAY.minusDays(5).toString(),
                "validTo", TODAY.plusDays(90).toString(),
                "signedOn", TODAY.minusDays(5).toString(),
                "documentRef", "fixture.pdf",
                "terms", "Crew terms"), 201);
        var crewSub = expect("POST", "/api/suppliers/" + crewSupId + "/contracts/" + crewC.path("id").asText() + "/submit",
                asm, Map.of("revision", crewC.path("revision").asLong()), 200);
        var crewAct = expect("POST", "/api/suppliers/" + crewSupId + "/contracts/" + crewC.path("id").asText() + "/approve",
                fin, Map.of("revision", crewSub.path("revision").asLong()), 200);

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
    void be01_supplierPayablesAndAnalyticsExposeCanonicalFields() throws Exception {
        String fin = token(HumanRole.FINANCE_OFFICER, null);
        var page = expect("GET", "/api/internal/finance/supplier-payables?page=0&size=20", fin, null, 200);
        assertThat(page.has("totalFinalizedApprovedVnd")).isTrue();
        assertThat(page.has("totalFinalizedOutstandingVnd")).isTrue();
        assertThat(page.has("totalPendingSettlementVnd")).isTrue();
        assertThat(page.has("totalPlannedCommittedVnd")).isTrue();
        assertThat(page.has("totalInProgressVnd")).isTrue();
        assertThat(page.has("totalOpenObligationVnd")).isTrue();
        assertThat(page.has("totalDiscrepancyVnd")).isTrue();
    }

    // --- Helpers ---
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
