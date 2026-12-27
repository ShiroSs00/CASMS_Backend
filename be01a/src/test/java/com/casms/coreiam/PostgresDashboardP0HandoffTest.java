package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.flywaydb.core.Flyway;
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
    @Autowired Flyway flyway;
    @Autowired BookingClock clock;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void p01_p02_operationsWindowOverlapBoundariesEnrichmentAndSaleControlAsIs() throws Exception {
        clock.setFixed(Instant.parse("2026-12-20T00:00:00Z"));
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

        // Provision 40 Standard cabins on shipA (capacity 80) before creating cMulti so cMulti can be approved & opened for sale
        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        for (int i = 1; i <= 40; i++) {
            expect("POST", "/api/ships/" + shipA + "/cabins", sm,
                    Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", String.format("A%02d", i)), 201);
        }
        UUID areaA = jdbc.queryForObject("SELECT id FROM casms_core.ship_area WHERE ship_id = ? LIMIT 1",
                UUID.class, UUID.fromString(shipA));

        // Seed published itinerary template via canonical test helper
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());

        // 1) Multi-day cruise OV-261 on shipA: 26/12 09:00 VN (02:00Z) -> 28/12 11:00 VN (04:00Z)
        UUID cMulti = createCruise(cm, shipA, tplRef.templateId(), tplRef.templateVersionId(), "2026-12-26T02:00:00Z", "2026-12-28T04:00:00Z", "2026-12-01T00:00:00Z", "2026-12-24T00:00:00Z");
        // 2) Boundary cruise on shipB ending exact 27/12 00:00 VN (2026-12-26T17:00:00Z) -> MUST BE EXCLUDED
        UUID cEndsAtStart = createCruise(cm, shipB, tplRef.templateId(), tplRef.templateVersionId(), "2026-12-25T17:00:00Z", "2026-12-26T17:00:00Z", "2026-12-01T00:00:00Z", "2026-12-24T00:00:00Z");
        // 3) Boundary cruise on shipB starting exact 28/12 00:00 VN (2026-12-27T17:00:00Z) -> MUST BE EXCLUDED
        UUID cStartsAtEnd = createCruise(cm, shipB, tplRef.templateId(), tplRef.templateVersionId(), "2026-12-27T17:00:00Z", "2026-12-28T17:00:00Z", "2026-12-01T00:00:00Z", "2026-12-24T00:00:00Z");

        // Assign ASM (by CM) + Staff (by OPS) on cMulti so we verify enriched display names
        expect("PUT", "/api/cruises/" + cMulti + "/manager", cm,
                Map.of("managerUserId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cMulti + "/manager", ops,
                Map.of("assignmentType", "STAFF_MANAGER", "managerUserId", staff.id().toString()), 200);

        clock.setFixed(Instant.parse("2026-12-27T03:00:00Z"));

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

        // Verify P0-2 enriched fields on cMulti & parity with GET /api/cruises/{id}/readiness
        JsonNode cMultiNode = findCruise(win, cMulti.toString());
        JsonNode readiness = expect("GET", "/api/cruises/" + cMulti + "/readiness", ops, null, 200);
        assertThat(cMultiNode.path("shipName").asText()).contains("Hai Van");
        assertThat(cMultiNode.path("planningOwnerName").asText()).isEqualTo(cm.username());
        assertThat(cMultiNode.path("asmName").asText()).isEqualTo(asm.username());
        assertThat(cMultiNode.path("staffManagerName").asText()).isEqualTo(staff.username());
        assertThat(cMultiNode.path("saleState").asText()).isEqualTo(readiness.path("saleState").asText());
        assertThat(cMultiNode.path("sellable").asBoolean()).isEqualTo(readiness.path("sellable").asBoolean());
        assertThat(cMultiNode.path("transactionReady").asBoolean()).isEqualTo(readiness.path("transactionReady").asBoolean());
        assertThat(cMultiNode.path("transactionNotReadyReason").asText()).isEqualTo("CRUISE_NOT_APPROVED");

        // Filtering by planningOwnerId + empty window
        var winOwner = expect("GET", "/api/dashboards/operations?windowFrom=2026-12-26T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z&planningOwnerId=" + cm.id(), ops, null, 200);
        assertThat(cruiseIds(winOwner)).contains(cMulti.toString());
        var winEmpty = expect("GET", "/api/dashboards/operations?windowFrom=2025-01-01T00:00:00Z&windowToExclusive=2025-01-02T00:00:00Z", ops, null, 200);
        assertThat(cruiseIds(winEmpty)).isEmpty();

        // Complete planning & formally approve cMulti so we test real /sale/open AS-IS behavior & readiness parity
        clock.setFixed(Instant.parse("2026-12-20T00:00:00Z"));
        UUID portId = UUID.randomUUID();
        jdbc.update("INSERT INTO casms_core.port(id,code,name,country_code,created_by) VALUES (?,?,?,?,?)",
                portId, code("PD"), "Ha Long", "VN", ops.id());
        expect("PUT", "/api/cruises/" + cMulti + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", "2026-12-26T02:00:00Z",
                        "departureAt", "2026-12-28T04:00:00Z", "shipPortFeeVnd", 10_000_000L)), 200);
        expect("PUT", "/api/cruises/" + cMulti + "/cabin-prices", cm,
                Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 2_500_000L), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2027, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("INSERT INTO casms_core.supplier(name,kind,status) VALUES ('DashP0 Crew','CREW','ACTIVE') RETURNING id", UUID.class);
        jdbc.update("INSERT INTO casms_core.supplier_capability(supplier_id,capability) VALUES (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CCD"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "c.pdf", "terms", "t"), 201);
        String ccPath = "/api/suppliers/" + crewSup + "/contracts/" + cc.path("id").asText();
        var ccSub = expect("POST", ccPath + "/submit", asm, Map.of("revision", cc.path("revision").asLong()), 200);
        expect("POST", ccPath + "/approve", finance, Map.of("revision", ccSub.path("revision").asLong()), 200);
        var t1 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("TD1"), "name", "Crew",
                "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 5_000_000L), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t1.path("id").asText() + "/approve", asm, Map.of("revision", t1.path("revision").asLong()), 200);
        var t2 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("TD2"), "name", "HK",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 8, "pricePerDayVnd", 3_000_000L), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t2.path("id").asText() + "/approve", asm, Map.of("revision", t2.path("revision").asLong()), 200);
        expect("PUT", "/api/cruises/" + cMulti + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW", "supplierTeamId", t1.path("id").asText(), "contractId", cc.path("id").asText()), 200);
        expect("PUT", "/api/cruises/" + cMulti + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", t2.path("id").asText(), "contractId", cc.path("id").asText()), 200);

        UUID supAId = jdbc.queryForObject("INSERT INTO casms_core.supplier(name,kind,status) VALUES ('DashP0 Dining','SERVICE_ACTIVITY','ACTIVE') RETURNING id", UUID.class);
        jdbc.update("INSERT INTO casms_core.supplier_capability(supplier_id,capability) VALUES (?,'ONBOARD_ACTIVITY')", supAId);
        var supA = identity("SUPPLIER", supAId);
        var scA = expect("POST", "/api/suppliers/" + supAId + "/contracts", asm, Map.of(
                "code", code("SCD"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "a.pdf", "terms", "t"), 201);
        String scAPath = "/api/suppliers/" + supAId + "/contracts/" + scA.path("id").asText();
        var scASub = expect("POST", scAPath + "/submit", asm, Map.of("revision", scA.path("revision").asLong()), 200);
        expect("POST", scAPath + "/approve", finance, Map.of("revision", scASub.path("revision").asLong()), 200);
        var offA = expect("POST", "/api/supplier/me/offerings", supA, Map.of(
                "code", code("OFD"), "name", "Dining Buffet", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 80, "durationMinutes", 90, "requiresReservation", true), 201);
        var offAAct = expect("POST", "/api/supplier/me/offerings/" + offA.path("id").asText() + "/activate", supA, Map.of("revision", offA.path("revision").asLong()), 200);
        var rateA = expect("POST", "/api/supplier/me/contracts/" + scA.path("id").asText() + "/rates", supA, Map.of(
                "offeringId", offAAct.path("id").asText(), "priceVnd", 300_000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scAPath + "/rates/" + rateA.path("id").asText() + "/approve", finance, Map.of("revision", rateA.path("revision").asLong()), 200);
        var plcA = expect("POST", "/api/ships/" + shipA + "/offering-placements", asm, Map.of(
                "offeringId", offAAct.path("id").asText(), "modelVersionId", verId, "shipAreaId", areaA.toString()), 201);
        UUID coAId = UUID.fromString(expect("POST", "/api/cruises/" + cMulti + "/offerings", cm, Map.of(
                "offeringId", offAAct.path("id").asText(), "placementId", plcA.path("id").asText(),
                "rateId", rateA.path("id").asText()), 201).path("id").asText());
        expect("POST", "/api/cruises/" + cMulti + "/offerings/" + coAId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", "2026-12-26T04:00:00Z", "endsAt", "2026-12-26T06:00:00Z", "capacity", 80), 201);
        expect("POST", "/api/cruises/" + cMulti + "/packages", cm, Map.of(
                "code", code("PKD"), "name", "Dash Package", "cruiseOfferingIds", List.of(coAId.toString())), 201);

        long revSub = expect("GET", "/api/cruises/" + cMulti, cm, null, 200).path("revision").asLong();
        var sub = expect("POST", "/api/cruises/" + cMulti + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var app = expect("POST", "/api/cruises/" + cMulti + "/approve", ops, Map.of("revision", sub.path("revision").asLong(), "reason", "ok"), 200);

        // 1) Open from NOT_OPEN -> 200; dashboard & /readiness agree on saleState=OPEN, sellable=true, transactionReady=true!
        var opened1 = expect("POST", "/api/cruises/" + cMulti + "/sale/open", ops,
                Map.of("revision", app.path("revision").asLong(), "reason", "open from NOT_OPEN"), 200);
        assertThat(opened1.path("saleControl").asText()).isEqualTo("OPEN");
        JsonNode dashOpen = findCruise(
                expect("GET", "/api/dashboards/operations?windowFrom=2026-12-26T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z", ops, null, 200),
                cMulti.toString());
        JsonNode readyOpen = expect("GET", "/api/cruises/" + cMulti + "/readiness", ops, null, 200);
        assertThat(dashOpen.path("saleState").asText()).isEqualTo("OPEN").isEqualTo(readyOpen.path("saleState").asText());
        assertThat(dashOpen.path("sellable").asBoolean()).isTrue().isEqualTo(readyOpen.path("sellable").asBoolean());
        assertThat(dashOpen.path("transactionReady").asBoolean()).isEqualTo(readyOpen.path("transactionReady").asBoolean());

        // 2) Suspend -> Open -> 200
        var suspended = expect("POST", "/api/cruises/" + cMulti + "/sale/suspend", ops,
                Map.of("revision", opened1.path("revision").asLong(), "reason", "suspend"), 200);
        var reopenedFromSuspended = expect("POST", "/api/cruises/" + cMulti + "/sale/open", ops,
                Map.of("revision", suspended.path("revision").asLong(), "reason", "reopen from SUSPENDED"), 200);
        assertThat(reopenedFromSuspended.path("saleControl").asText()).isEqualTo("OPEN");

        // 3) Close -> Open -> 200 (AS-IS behavior)
        var closed = expect("POST", "/api/cruises/" + cMulti + "/sale/close", ops,
                Map.of("revision", reopenedFromSuspended.path("revision").asLong(), "reason", "close"), 200);
        var reopenedFromClosed = expect("POST", "/api/cruises/" + cMulti + "/sale/open", ops,
                Map.of("revision", closed.path("revision").asLong(), "reason", "AS-IS reopen from CLOSED"), 200);
        assertThat(reopenedFromClosed.path("saleControl").asText()).isEqualTo("OPEN");

        // 4) Advance clock past saleCloseAt (2026-12-24): AS-IS /sale/open still returns 200, while dashboard & readiness agree on saleState=CLOSED
        clock.setFixed(Instant.parse("2026-12-27T03:00:00Z"));
        var closed2 = expect("POST", "/api/cruises/" + cMulti + "/sale/close", ops,
                Map.of("revision", reopenedFromClosed.path("revision").asLong(), "reason", "close before after-close test"), 200);
        var openAfterClose = expect("POST", "/api/cruises/" + cMulti + "/sale/open", ops,
                Map.of("revision", closed2.path("revision").asLong(), "reason", "AS-IS open after saleCloseAt"), 200);
        assertThat(openAfterClose.path("saleControl").asText()).isEqualTo("OPEN");
        JsonNode dashAfterClose = findCruise(
                expect("GET", "/api/dashboards/operations?windowFrom=2026-12-26T17:00:00Z&windowToExclusive=2026-12-27T17:00:00Z", ops, null, 200),
                cMulti.toString());
        JsonNode readyAfterClose = expect("GET", "/api/cruises/" + cMulti + "/readiness", ops, null, 200);
        assertThat(dashAfterClose.path("saleState").asText()).isEqualTo("CLOSED").isEqualTo(readyAfterClose.path("saleState").asText());
        assertThat(dashAfterClose.path("sellable").asBoolean()).isFalse().isEqualTo(readyAfterClose.path("sellable").asBoolean());
        assertThat(dashAfterClose.path("transactionReady").asBoolean()).isFalse().isEqualTo(readyAfterClose.path("transactionReady").asBoolean());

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
        var opsNoCap = identity("OPERATIONS_MANAGER");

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

        // Verify underpaidAmountVnd, overpaymentExcessVnd, ALL, empty page, and cruiseId scope
        var overRes = expect("GET", "/api/internal/finance/reconciliations?metric=overpaymentExcessVnd&from=2026-12-21&to=2026-12-26", finance, null, 200);
        assertThat(overRes.path("totalContributionVnd").asLong()).isEqualTo(dashOverpay);
        var underRes = expect("GET", "/api/internal/finance/reconciliations?metric=underpaidAmountVnd&from=2026-12-21&to=2026-12-26", finance, null, 200);
        assertThat(underRes.path("totalContributionVnd").asLong()).isEqualTo(dashUnderpay);
        var allRes = expect("GET", "/api/internal/finance/reconciliations?metric=ALL&from=2026-12-21&to=2026-12-26", finance, null, 200);
        assertThat(allRes.path("totalElements").asLong()).isGreaterThanOrEqualTo(3L);
        var emptyRes = expect("GET", "/api/internal/finance/reconciliations?metric=unallocatedReceiptsVnd&from=2025-01-01&to=2025-01-02", finance, null, 200);
        assertThat(emptyRes.path("totalElements").asLong()).isZero();
        assertThat(emptyRes.path("items")).isEmpty();
        UUID randomCruise = UUID.randomUUID();
        var cruiseScoped = expect("GET", "/api/internal/finance/reconciliations?metric=unallocatedReceiptsVnd&cruiseId=" + randomCruise, finance, null, 200);
        assertThat(cruiseScoped.path("appliedScope").asText()).isEqualTo("CRUISE_SCOPED_BY_RECONCILIATION_CREATED_AT");
        assertThat(cruiseScoped.path("totalElements").asLong()).isZero();

        // RBAC: non-FINANCE rejected with 403
        expect("GET", "/api/internal/finance/reconciliations?metric=unallocatedReceiptsVnd", opsNoCap, null, 403);
    }

    private void seedReconciliation(String exType, long received, Long expected, Timestamp createdAt) {
        UUID evId = UUID.randomUUID();
        UUID recId = UUID.randomUUID();
        String extId = "SEPAY-DASH-" + UUID.randomUUID().toString().substring(0, 8);
        String procStatus = "UNMATCHED".equals(exType) ? "UNMATCHED" : "AMOUNT_MISMATCH";
        jdbc.update("""
                INSERT INTO casms_core.payment_provider_event(
                    id, provider, provider_event_id, bank_reference_code,
                    transfer_type, receiving_account, amount_vnd, matched_booking_id, processing_status, transaction_at)
                VALUES (?, 'SEPAY', ?, ?, 'in', '0000000001', ?, NULL, ?, ?)
                """, evId, extId, extId, received, procStatus, createdAt);
        jdbc.update("""
                INSERT INTO casms_core.payment_reconciliation(
                    id, provider_event_id, exception_type, received_amount_vnd,
                    expected_amount_vnd, status, created_at)
                VALUES (?, ?, ?, ?, ?, 'OPEN', ?)
                """, recId, evId, exType, received, expected, createdAt);
    }

    private String createShip(Identity sm, String verId, String namePrefix) throws Exception {
        String sCode = code("SD");
        return expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", namePrefix + " " + sCode, "modelVersionId", verId,
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 100, "managerUserId", sm.id().toString(), "reason", "DashP0"), 201).path("id").asText();
    }

    private UUID createCruise(Identity cm, String shipId, UUID templateId, UUID templateVersionId,
                              String dep, String ret, String saleOpen, String saleClose) throws Exception {
        String cCode = code("OV");
        var res = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", cCode), Map.entry("title", "Cruise " + cCode), Map.entry("shipId", shipId),
                Map.entry("templateId", templateId.toString()),
                Map.entry("templateVersionId", templateVersionId.toString()),
                Map.entry("departureAt", dep), Map.entry("returnAt", ret),
                Map.entry("saleOpenAt", saleOpen), Map.entry("saleCloseAt", saleClose),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 80)), 201);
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

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 120,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 100,
                        "geometry", Map.of("worldMatrix", IDENTITY))));
    }

    private record Identity(UUID id, String username, String token) {}

    private Identity ops() throws Exception {
        var a = identity("OPERATIONS_MANAGER");
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String cap : FLEET) {
            ddl.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    a.id(), cap);
        }
        return a;
    }

    private Identity identity(String role) throws Exception {
        return identity(role, null);
    }

    private Identity identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String u = role.toLowerCase(Locale.ROOT) + "." + id.toString().substring(0, 8);
        String hash = passwords.encode(PASSWORD);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """, id, u, hash, role);
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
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
        P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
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
