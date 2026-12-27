package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresDashboardP0HandoffTest {
    private static final String PASSWORD = "DashP0Test#Password2026!";
    private static final List<Integer> IDENTITY = List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager transactions;
    @Autowired BookingClock clock;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void p01_p02_operationsWindowOverlapBoundariesEnrichmentAndSaleControlAsIs() throws Exception {
        clock.setFixed(Instant.parse("2026-12-27T03:00:00Z"));
        var admin = identity("ADMIN");
        var ops = ops();
        var sm = identity("SHIP_MANAGER");
        var cm = identity("CRUISE_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");
        var staff = identity("STAFF_MANAGER");
        var finance = identity("FINANCE_OFFICER");

        // Provision 2 ships: Hai Van (shipA) and Lam Hai (shipB)
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("MD0"), "name", "Dashboard Model", "manifest", manifest()), 201);
        String verId = model.path("version").path("id").asText();
        String shipA = createShip(sm, verId, "Hai Van");
        String shipB = createShip(sm, verId, "Lam Hai");

        // Create port + template
        String portCode = code("PT0");
        String portId = expect("POST", "/api/ports", ops,
                Map.of("code", portCode, "name", "Port " + portCode, "country", "VN"), 201).path("id").asText();
        String tplId = expect("POST", "/api/itinerary-templates", cm, Map.of(
                "code", code("TP0"), "name", "Dash Template", "scopeCountry", "VN",
                "durationDays", 3,
                "stops", List.of(Map.of("seq", 1, "portId", portId, "dayNumber", 1,
                        "arrivalOffsetHours", 2, "departureOffsetHours", 4))), 201).path("id").asText();
        expect("POST", "/api/itinerary-templates/" + tplId + "/publish", cm, Map.of(), 200);

        // 1) Multi-day cruise OV-261 on shipA: 26/12 09:00 VN (02:00Z) -> 28/12 11:00 VN (04:00Z)
        UUID cMulti = createCruise(cm, shipA, tplId, "2026-12-26T02:00:00Z", "2026-12-28T04:00:00Z", "2026-12-01T00:00:00Z", "2026-12-28T00:00:00Z");
        // 2) Boundary cruise ending exact 27/12 00:00 VN (2026-12-26T17:00:00Z) -> MUST BE EXCLUDED
        UUID cEndsAtStart = createCruise(cm, shipA, tplId, "2026-12-25T17:00:00Z", "2026-12-26T17:00:00Z", "2026-12-01T00:00:00Z", "2026-12-26T16:00:00Z");
        // 3) Boundary cruise starting exact 28/12 00:00 VN (2026-12-27T17:00:00Z) -> MUST BE EXCLUDED
        UUID cStartsAtEnd = createCruise(cm, shipB, tplId, "2026-12-27T17:00:00Z", "2026-12-28T17:00:00Z", "2026-12-01T00:00:00Z", "2026-12-28T00:00:00Z");

        // Assign ASM + Staff on cMulti so we verify enriched display names
        expect("PUT", "/api/cruises/" + cMulti + "/manager", ops,
                Map.of("assignmentType", "ACTIVITY_SERVICE_MANAGER", "userId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cMulti + "/manager", ops,
                Map.of("assignmentType", "STAFF_MANAGER", "userId", staff.id().toString()), 200);

        // Legacy from/to for 2026-12-27 does NOT include cMulti (departed 26/12)
        var legacy = expect("GET", "/api/dashboards/operations?from=2026-12-27&to=2026-12-27", ops, null, 200);
        assertThat(legacy.path("meta").path("dateBasis").asText()).isEqualTo("PLANNED_DEPARTURE");
        assertThat(cruiseIds(legacy)).doesNotContain(cMulti.toString());

        // New window overlap for 27/12 VN [2026-12-26T17:00:00Z, 2026-12-27T17:00:00Z)
        var win = expect("GET", "/api/dashboards/operations?windowFrom=2026-12-26T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z", ops, null, 200);
        assertThat(win.path("meta").path("dateBasis").asText()).isEqualTo("SCHEDULE_WINDOW_OVERLAP");
        assertThat(win.path("meta").path("metricSemantics").asText()).isEqualTo("OVERLAPPING_SCHEDULE_WINDOW");
        List<String> winIds = cruiseIds(win);
        assertThat(winIds).contains(cMulti.toString());
        assertThat(Collections.frequency(winIds, cMulti.toString())).isEqualTo(1);
        assertThat(winIds).doesNotContain(cEndsAtStart.toString());
        assertThat(winIds).doesNotContain(cStartsAtEnd.toString());

        // Verify P0-2 enriched fields on cMulti
        JsonNode cMultiNode = findCruise(win, cMulti.toString());
        assertThat(cMultiNode.path("shipName").asText()).contains("Hai Van");
        assertThat(cMultiNode.path("planningOwnerName").asText()).isEqualTo(cm.username());
        assertThat(cMultiNode.path("asmName").asText()).isEqualTo(asm.username());
        assertThat(cMultiNode.path("staffManagerName").asText()).isEqualTo(staff.username());
        assertThat(cMultiNode.path("saleState").asText()).isEqualTo("NOT_YET_OPEN");
        assertThat(cMultiNode.path("transactionReady").asBoolean()).isFalse();
        assertThat(cMultiNode.path("transactionNotReadyReason").asText()).isEqualTo("CRUISE_NOT_APPROVED");

        // Filtering by shipB excludes cMulti from list & counts
        var winShipB = expect("GET", "/api/dashboards/operations?windowFrom=2026-12-26T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z&shipId=" + shipB, ops, null, 200);
        assertThat(cruiseIds(winShipB)).doesNotContain(cMulti.toString());

        // Invalid window params -> 400
        expect("GET", "/api/dashboards/operations?windowFrom=2026-12-26T17:00:00Z", ops, null, 400);
        expect("GET", "/api/dashboards/operations?windowToExclusive=2026-12-27T17:00:00Z", ops, null, 400);
        expect("GET", "/api/dashboards/operations?windowFrom=2026-12-27T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z", ops, null, 400);
        expect("GET", "/api/dashboards/operations?windowFrom=2026-12-28T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z", ops, null, 400);
        expect("GET", "/api/dashboards/operations?from=2026-12-27&windowFrom=2026-12-26T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z", ops, null, 400);

        // RBAC: non-OPS roles rejected with 403
        expect("GET", "/api/dashboards/operations?windowFrom=2026-12-26T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z", finance, null, 403);
        expect("GET", "/api/dashboards/operations?windowFrom=2026-12-26T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z", cm, null, 403);
    }

    @Test
    void p03_financeReconciliationsDrillDownMatchesDashboardTotalAcrossPages() throws Exception {
        clock.setFixed(Instant.parse("2026-12-27T03:00:00Z"));
        var finance = identity("FINANCE_OFFICER");
        var ops = ops();

        // Seed 3 payment_reconciliation rows inside 2026-12-21..2026-12-26 VN:
        // 1) UNMATCHED 2,000,000 -> contributes 2,000,000 to unallocatedReceiptsVnd
        // 2) OVERPAID received 1,500,000 vs expected 1,000,000 -> contributes 500,000 to unallocatedReceiptsVnd & overpaymentExcessVnd
        // 3) UNDERPAID received 600,000 vs expected 1,000,000 -> contributes 0 to unallocatedReceiptsVnd, 400,000 to underpaidAmountVnd
        Timestamp ts1 = Timestamp.from(Instant.parse("2026-12-22T05:00:00Z"));
        Timestamp ts2 = Timestamp.from(Instant.parse("2026-12-23T05:00:00Z"));
        Timestamp ts3 = Timestamp.from(Instant.parse("2026-12-24T05:00:00Z"));
        seedReconciliation("UNMATCHED", 2_000_000L, null, ts1);
        seedReconciliation("OVERPAID", 1_500_000L, 1_000_000L, ts2);
        seedReconciliation("UNDERPAID", 600_000L, 1_000_000L, ts3);

        var dash = expect("GET", "/api/internal/finance/dashboard?from=2026-12-21&to=2026-12-26", finance, null, 200);
        long dashUnalloc = dash.path("unallocatedReceiptsVnd").asLong();
        long dashOverpay = dash.path("overpaymentExcessVnd").asLong();
        long dashUnderpay = dash.path("underpaidAmountVnd").asLong();
        assertThat(dashUnalloc).isGreaterThanOrEqualTo(2_500_000L);
        assertThat(dashOverpay).isGreaterThanOrEqualTo(500_000L);
        assertThat(dashUnderpay).isGreaterThanOrEqualTo(400_000L);

        // Paginate with size=1 across all pages -> sum of contributionVnd MUST equal financeDashboard.unallocatedReceiptsVnd!
        long summedContrib = 0L;
        int page = 0;
        long totalElements = -1;
        while (true) {
            var res = expect("GET",
                    "/api/internal/finance/reconciliations?metric=unallocatedReceiptsVnd&from=2026-12-21&to=2026-12-26&page=" + page + "&size=1",
                    finance, null, 200);
            if (totalElements < 0) {
                totalElements = res.path("totalElements").asLong();
                assertThat(res.path("totalContributionVnd").asLong()).isEqualTo(dashUnalloc);
                assertThat(res.path("appliedScope").asText()).isEqualTo("SYSTEM_WIDE_BY_RECONCILIATION_CREATED_AT");
            }
            JsonNode items = res.path("items");
            if (items.isEmpty()) break;
            for (JsonNode it : items) {
                assertThat(it.path("exceptionType").asText()).isNotEqualTo("UNDERPAID");
                summedContrib += it.path("contributionVnd").asLong();
            }
            page++;
            if (page >= totalElements) break;
        }
        assertThat(summedContrib).isEqualTo(dashUnalloc);

        // Verify underpaidAmountVnd & overpaymentExcessVnd match dashboard 1-to-1
        var overRes = expect("GET", "/api/internal/finance/reconciliations?metric=overpaymentExcessVnd&from=2026-12-21&to=2026-12-26", finance, null, 200);
        assertThat(overRes.path("totalContributionVnd").asLong()).isEqualTo(dashOverpay);
        var underRes = expect("GET", "/api/internal/finance/reconciliations?metric=underpaidAmountVnd&from=2026-12-21&to=2026-12-26", finance, null, 200);
        assertThat(underRes.path("totalContributionVnd").asLong()).isEqualTo(dashUnderpay);

        // RBAC: non-FINANCE rejected with 403
        expect("GET", "/api/internal/finance/reconciliations?metric=unallocatedReceiptsVnd", ops, null, 403);
    }

    private void seedReconciliation(String exType, long received, Long expected, Timestamp createdAt) {
        UUID evId = UUID.randomUUID();
        UUID recId = UUID.randomUUID();
        String extId = "SEPAY-DASH-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO casms_core.payment_provider_event(
                    id, provider, provider_event_id, bank_reference_code, receiving_account,
                    amount_vnd, currency, transfer_content, transaction_at, raw_payload, received_at)
                VALUES (?, 'SEPAY', ?, ?, '0000000001', ?, 'VND', 'DASH TEST', ?, '{}'::jsonb, ?)
                """, evId, extId, extId, received, createdAt, createdAt);
        jdbc.update("""
                INSERT INTO casms_core.payment_reconciliation(
                    id, provider_event_id, booking_id, exception_type, received_amount_vnd,
                    expected_amount_vnd, refund_required, status, created_at)
                VALUES (?, ?, NULL, ?, ?, ?, true, 'OPEN', ?)
                """, recId, evId, exType, received, expected, createdAt);
    }

    private String createShip(Identity sm, String verId, String namePrefix) throws Exception {
        String sCode = code("SD");
        return expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", namePrefix + " " + sCode, "modelVersionId", verId,
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 100, "serviceSpeedKnots", 16), 201).path("id").asText();
    }

    private UUID createCruise(Identity cm, String shipId, String tplId,
                              String dep, String ret, String saleOpen, String saleClose) throws Exception {
        String cCode = code("OV");
        var res = expect("POST", "/api/cruises", cm, Map.of(
                "code", cCode, "title", "Cruise " + cCode, "shipId", shipId, "templateId", tplId,
                "departureAt", dep, "returnAt", ret, "saleOpenAt", saleOpen, "saleCloseAt", saleClose,
                "maxPassengers", 80), 201);
        return UUID.fromString(res.path("id").asText());
    }

    private static List<String> cruiseIds(JsonNode resp) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : resp.path("cruises")) out.add(n.path("cruiseId").asText());
        return out;
    }

    private static JsonNode findCruise(JsonNode resp, String id) {
        for (JsonNode n : resp.path("cruises")) {
            if (id.equals(n.path("cruiseId").asText())) return n;
        }
        throw new AssertionError("Cruise not found: " + id);
    }

    private Map<String, Object> manifest() {
        return Map.of(
                "schemaVersion", "1.0", "coordinateSystem", "GLTF_RIGHT_HANDED_Y_UP", "unit", "METER",
                "bounds", Map.of("min", List.of(-10, 0, -5), "max", List.of(10, 8, 5)),
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "deckOrder", 1, "sceneNode", "Deck_1")),
                "areas", List.of(Map.of("code", "A1", "name", "Main Hall", "deckCode", "D1", "areaType", "LOUNGE",
                        "sceneNode", "Area_1", "capacity", 100, "transformMatrix", IDENTITY)),
                "referenceCabins", List.of(Map.of("code", "C101", "deckCode", "D1", "cabinTypeCode", "STD",
                        "sceneNode", "Cabin_101", "transformMatrix", IDENTITY)));
    }

    private record Identity(UUID id, String username, String token) {}

    private Identity ops() throws Exception {
        return identity("OPERATIONS_MANAGER", FLEET);
    }

    private Identity identity(String role) throws Exception {
        return identity(role, List.of());
    }

    private Identity identity(String role, List<String> caps) throws Exception {
        UUID id = UUID.randomUUID();
        String u = role.toLowerCase(Locale.ROOT) + "." + id.toString().substring(0, 8);
        String hash = passwords.encode(PASSWORD);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """, id, u, hash, role);
            for (String cap : caps) {
                jdbc.update("""
                        INSERT INTO casms_core.fleet_capability(user_id, capability, granted_by)
                        VALUES (?, ?, ?)
                        """, id, cap, id);
            }
        });
        String token = expect("POST", "/api/auth/login", null, Map.of("username", u, "password", PASSWORD), 200)
                .path("accessToken").asText();
        return new Identity(id, u, token);
    }

    private JsonNode expect(String method, String path, Identity id, Object body, int expectedStatus) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (id != null) b.header("Authorization", "Bearer " + id.token());
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as(method + " " + path + " -> " + resp.body()).isEqualTo(expectedStatus);
        return resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private static String code(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    }
}
