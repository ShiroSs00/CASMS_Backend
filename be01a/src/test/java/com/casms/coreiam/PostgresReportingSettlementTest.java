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
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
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
class PostgresReportingSettlementTest {
    private static final String PASSWORD = "Be07Test#Password2026!";
    private static final String SEPAY_KEY = "test-sepay-fixture-key";
    private static final String TEST_ACCT = "0000000001";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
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
    void be07FinanceAndSupplierGoldenCasesCostVerificationSettlementAndNineRoleDashboards() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var admin = identity("ADMIN", null);
        var cm = identity("CRUISE_MANAGER", null);
        var otherCm = identity("CRUISE_MANAGER", null);
        var ops1 = ops();
        var ops2 = ops();
        var sm = identity("SHIP_MANAGER", null);
        var asm = identity("ACTIVITY_SERVICE_MANAGER", null);
        var staff = identity("STAFF_MANAGER", null);
        var finance = identity("FINANCE_OFFICER", null);
        var passenger = identity("PASSENGER", null);

        // 1. Provision Ship + 2 Cabin Types: 20 STD @ 2.5M (50M) + 10 STE @ 4.0M (40M) = 90M Room Revenue
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M7"), "name", "BE07 Vessel", "manifest", manifest()), 201);
        String verId = model.path("version").path("id").asText();
        String sCode = code("S7");
        String shipId = expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship BE07 " + sCode, "modelVersionId", verId,
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 80, "managerUserId", sm.id().toString(), "reason", "BE07"), 201).path("id").asText();

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        UUID steType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STE"), "name", "Suite", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        for (int i = 1; i <= 20; i++) {
            expect("POST", "/api/ships/" + shipId + "/cabins", sm,
                    Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", String.format("S%02d", i)), 201);
        }
        for (int i = 1; i <= 10; i++) {
            expect("POST", "/api/ships/" + shipId + "/cabins", sm,
                    Map.of("cabinTypeId", steType.toString(), "deckCode", "D1", "code", String.format("T%02d", i)), 201);
        }

        UUID areaId = jdbc.queryForObject("select id from casms_core.ship_area where ship_id = ? limit 1",
                UUID.class, UUID.fromString(shipId));
        var dev = expect("POST", "/api/ships/" + shipId + "/pos-devices", sm, Map.of(
                "code", code("POS7"), "serialNumber", code("SER7"), "deviceType", "TERMINAL"), 201);
        String devId = dev.path("id").asText();
        expect("POST", "/api/ships/" + shipId + "/pos-devices/" + devId + "/placements", sm, Map.of(
                "shipAreaId", areaId.toString(), "revision", dev.path("revision").asLong()), 201);

        // 2. Cruise created by CRUISE_MANAGER: 2-day voyage -> billable_days = 2 (Crew 6M/d=12M + HK 4M/d=8M -> 20M Mgmt Cost!)
        Instant dep = Instant.parse("2027-07-10T02:00:00Z");
        Instant ret = Instant.parse("2027-07-11T04:00:00Z");
        Instant open = Instant.parse("2027-01-01T00:00:00Z");
        Instant close = Instant.parse("2027-06-15T00:00:00Z");
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR7")), Map.entry("title", "BE07 Golden Voyage"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 60)), 201).path("id").asText());

        // Port fee = 15,000,000 + Fuel = 30,000,000 -> Operating Cost = 45,000,000!
        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("P7"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 15000000L)), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/costs", cm, Map.of(
                "costGroup", "OPERATION", "costType", "FUEL", "description", "Marine Fuel", "estimatedVnd", 30000000L), 201);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 2500000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", steType.toString(), "roomPriceVnd", 4000000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);

        // Crew supplier: 6M/day * 2 = 12M + 4M/day * 2 = 8M -> Total Crew Rental = 20,000,000 VND
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BE07 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC7"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "c.pdf", "terms", "t"), 201);
        String ccPath = "/api/suppliers/" + crewSup + "/contracts/" + cc.path("id").asText();
        var ccSub = expect("POST", ccPath + "/submit", asm, Map.of("revision", cc.path("revision").asLong()), 200);
        expect("POST", ccPath + "/approve", finance, Map.of("revision", ccSub.path("revision").asLong()), 200);
        var t1 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("T1"), "name", "Crew",
                "teamType", "SHIP_CREW", "headcount", 12, "pricePerDayVnd", 6000000L), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t1.path("id").asText() + "/approve", asm, Map.of("revision", t1.path("revision").asLong()), 200);
        var t2 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("T2"), "name", "HK",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 8, "pricePerDayVnd", 4000000L), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t2.path("id").asText() + "/approve", asm, Map.of("revision", t2.path("revision").asLong()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW", "supplierTeamId", t1.path("id").asText(), "contractId", cc.path("id").asText()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", t2.path("id").asText(), "contractId", cc.path("id").asText()), 200);

        // Supplier A (Dining 300k @ 20% -> 18M gross, 3.6M comm, 14.4M payable)
        UUID supAId = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BE07 Dining A','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", supAId);
        var supA = identity("SUPPLIER", supAId);
        UUID prodA = UUID.fromString(expect("POST", "/api/supplier/me/products", supA, Map.of(
                "code", code("PR7"), "name", "Buffet Dish", "unit", "PORTION"), 201).path("id").asText());
        var scA = expect("POST", "/api/suppliers/" + supAId + "/contracts", asm, Map.of(
                "code", code("SCA"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "a.pdf", "terms", "t"), 201);
        String scAPath = "/api/suppliers/" + supAId + "/contracts/" + scA.path("id").asText();
        var scASub = expect("POST", scAPath + "/submit", asm, Map.of("revision", scA.path("revision").asLong()), 200);
        expect("POST", scAPath + "/approve", finance, Map.of("revision", scASub.path("revision").asLong()), 200);
        var offA = expect("POST", "/api/supplier/me/offerings", supA, Map.of(
                "code", code("OFA"), "name", "Dining Buffet", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 80, "durationMinutes", 90, "requiresReservation", true), 201);
        var offAAct = expect("POST", "/api/supplier/me/offerings/" + offA.path("id").asText() + "/activate", supA, Map.of("revision", offA.path("revision").asLong()), 200);
        var rateA = expect("POST", "/api/supplier/me/contracts/" + scA.path("id").asText() + "/rates", supA, Map.of(
                "offeringId", offAAct.path("id").asText(), "priceVnd", 300000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scAPath + "/rates/" + rateA.path("id").asText() + "/approve", finance, Map.of("revision", rateA.path("revision").asLong()), 200);
        var plcA = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", offAAct.path("id").asText(), "modelVersionId", verId, "shipAreaId", areaId.toString()), 201);
        UUID coAId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", offAAct.path("id").asText(), "placementId", plcA.path("id").asText(),
                "rateId", rateA.path("id").asText()), 201).path("id").asText());
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coAId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", "2027-07-10T04:00:00Z", "endsAt", "2027-07-10T06:00:00Z", "capacity", 80), 201);

        // Supplier B (Spa & Gala 1.6M @ 20% -> 96M gross, 19.2M comm, 76.8M payable; Package = 1.9M/pax -> 114M gross!)
        UUID supBId = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BE07 Gala B','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", supBId);
        var supB = identity("SUPPLIER", supBId);
        var scB = expect("POST", "/api/suppliers/" + supBId + "/contracts", asm, Map.of(
                "code", code("SCB"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "b.pdf", "terms", "t"), 201);
        String scBPath = "/api/suppliers/" + supBId + "/contracts/" + scB.path("id").asText();
        var scBSub = expect("POST", scBPath + "/submit", asm, Map.of("revision", scB.path("revision").asLong()), 200);
        expect("POST", scBPath + "/approve", finance, Map.of("revision", scBSub.path("revision").asLong()), 200);
        var offB = expect("POST", "/api/supplier/me/offerings", supB, Map.of(
                "code", code("OFB"), "name", "Gala Experience", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 80, "durationMinutes", 90, "requiresReservation", true), 201);
        var offBAct = expect("POST", "/api/supplier/me/offerings/" + offB.path("id").asText() + "/activate", supB, Map.of("revision", offB.path("revision").asLong()), 200);
        var rateB = expect("POST", "/api/supplier/me/contracts/" + scB.path("id").asText() + "/rates", supB, Map.of(
                "offeringId", offBAct.path("id").asText(), "priceVnd", 1600000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scBPath + "/rates/" + rateB.path("id").asText() + "/approve", finance, Map.of("revision", rateB.path("revision").asLong()), 200);
        var plcB = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", offBAct.path("id").asText(), "modelVersionId", verId, "shipAreaId", areaId.toString()), 201);
        UUID coBId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", offBAct.path("id").asText(), "placementId", plcB.path("id").asText(),
                "rateId", rateB.path("id").asText()), 201).path("id").asText());
        UUID winBId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coBId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", "2027-07-10T07:00:00Z", "endsAt", "2027-07-10T09:00:00Z", "capacity", 80), 201).path("id").asText());

        UUID pkgId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "GOLDEN-PKG", "name", "Golden Package",
                "cruiseOfferingIds", List.of(coAId.toString(), coBId.toString())), 201).path("id").asText());

        long revSub = expect("GET", "/api/cruises/" + cruiseId, cm, null, 200).path("revision").asLong();
        var sub = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var app = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2, Map.of("revision", sub.path("revision").asLong(), "reason", "ok"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2, Map.of("revision", app.path("revision").asLong(), "reason", "open"), 200);

        // Zero-denominator semantics before any booking: utilizationPercent == null!
        var supAZero = expect("GET", "/api/supplier/me/analytics", supA, null, 200);
        assertThat(supAZero.path("distinctEligiblePassengers").asInt()).isZero();
        assertThat(supAZero.path("utilizationPercent").isNull()).isTrue();
        assertThat(supAZero.path("avgQuantityPerServedPassenger").isNull()).isTrue();

        // 3. Book all 30 cabins (60 pax) -> 90M room + 114M pkg = 204,000,000 VND receipts!
        var cabins = expect("GET", "/api/cruises/" + cruiseId + "/cabins", ops1, null, 200);
        List<Map<String, Object>> roomReqs = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            roomReqs.add(Map.of("cruiseCabinId", cabins.get(i).path("id").asText(),
                    "passengers", List.of(pax("G-" + i + "-1"), pax("G-" + i + "-2"))));
        }
        var booking = expect("POST", "/api/bookings", passenger, Map.of(
                "cruiseId", cruiseId.toString(), "servicePackageId", pkgId.toString(), "rooms", roomReqs), 201);
        String bookingId = booking.path("id").asText();
        assertThat(booking.path("totalAmountVnd").asLong()).isEqualTo(204000000L);
        long whId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", whId, "accountNumber", TEST_ACCT, "content", booking.path("paymentReference").asText(),
                        "transferType", "in", "transferAmount", 204000000L,
                        "referenceCode", "FT-BE07-" + whId, "currency", "VND"), 200);

        // 4. Start cruise, check-in 54 pax via STAFF_MANAGER, record 54 * 9 = 486 qty on Supplier A + attendance on Supplier B
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops1,
                Map.of("managerUserId", staff.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);
        passInspection(cruiseId, sm);
        clock.setFixed(Instant.parse("2027-07-10T02:05:00Z"));
        String devTok = expect("POST", "/api/ships/" + shipId + "/pos-devices/" + devId + "/credentials",
                sm, Map.of("ttlHours", 72), 201).path("deviceToken").asText();
        long revStart = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var started = expect("POST", "/api/cruises/" + cruiseId + "/start", ops1, Map.of("revision", revStart, "note", "go"), 200);
        String devSessTok = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", devTok),
                Map.of("cruiseId", cruiseId.toString()), 201).path("sessionToken").asText();
        clock.setFixed(Instant.parse("2027-07-10T07:35:00Z"));

        List<String> usageEventIds = new ArrayList<>();
        var paxList = expect("GET", "/api/bookings/" + bookingId, passenger, null, 200).path("passengers");
        for (int i = 0; i < 54; i++) {
            String pid = paxList.get(i).path("id").asText();
            expect("POST", "/api/cruises/" + cruiseId + "/passengers/" + pid + "/check-in", staff, Map.of(), 201);
            String qr = expect("POST", "/api/bookings/" + bookingId + "/passengers/" + pid + "/qr", staff, null, 201).path("qrToken").asText();
            String usageEvId = UUID.randomUUID().toString();
            usageEventIds.add(usageEvId);
            expectWithHeader("POST", "/api/pos/service-usage", null, Map.of("X-Pos-Device-Token", devTok),
                    Map.of("clientEventId", usageEvId, "cruiseId", cruiseId.toString(),
                            "cruiseOfferingId", coAId.toString(), "qrToken", qr,
                            "occurredAt", "2027-07-10T03:00:00Z",
                            "items", List.of(Map.of("productId", prodA.toString(), "quantity", 9))), 201);
            if (i < 10) {
                expect("POST", "/api/cruises/" + cruiseId + "/attendance", asm, Map.of(
                        "clientEventId", UUID.randomUUID().toString(), "cruiseOfferingId", coBId.toString(),
                        "offeringWindowId", winBId.toString(), "qrToken", qr,
                        "occurredAt", "2027-07-10T07:30:00Z"), 201);
            }
        }

        // 5. Verify Supplier A vs ASM Dashboard 100% Parity (Golden Case XX.B!)
        var supADash = expect("GET", "/api/supplier/me/analytics", supA, null, 200);
        var asmSupADash = expect("GET", "/api/internal/suppliers/" + supAId + "/dashboard", asm, null, 200);
        assertThat(supADash.path("distinctEligiblePassengers").asInt()).isEqualTo(60);
        assertThat(supADash.path("distinctServedPassengers").asInt()).isEqualTo(54);
        assertThat(supADash.path("utilizationPercent").decimalValue()).isEqualByComparingTo("90.00");
        assertThat(supADash.path("totalProductQuantity").asLong()).isEqualTo(486L);
        assertThat(supADash.path("avgQuantityPerServedPassenger").decimalValue()).isEqualByComparingTo("9.00");
        assertThat(supADash.path("commercialGrossVnd").asLong()).isEqualTo(18000000L);
        assertThat(supADash.path("commercialCommissionVnd").asLong()).isEqualTo(3600000L);
        assertThat(supADash.path("commercialPayableVnd").asLong()).isEqualTo(14400000L);
        assertThat(asmSupADash.path("distinctServedPassengers").asInt()).isEqualTo(54);
        assertThat(asmSupADash.path("commercialPayableVnd").asLong()).isEqualTo(14400000L);

        // Supplier B attendance-only check: 10 attended, 0 product qty (no fake qty=1!)
        var supBDash = expect("GET", "/api/supplier/me/analytics", supB, null, 200);
        assertThat(supBDash.path("distinctAttendedPassengers").asInt()).isEqualTo(10);
        assertThat(supBDash.path("onboardAttendanceEvents").asInt()).isEqualTo(10);
        assertThat(supBDash.path("totalProductQuantity").asLong()).isZero();

        // 6. Complete cruise & run Actual Cost Verification Workflow (OPS submits -> Finance returns -> OPS resubmits -> Finance verifies)
        // BE-15 regression: while cruise is IN_PROGRESS, status=COMPLETED filter must return 0 across cabin/supplier/matchedReceipts!
        var finMismatch = expect("GET", "/api/internal/finance/dashboard?cruiseId=" + cruiseId + "&status=COMPLETED", finance, null, 200);
        assertThat(finMismatch.path("confirmedBookings").asInt()).isZero();
        assertThat(finMismatch.path("revenueByCruise").size()).isZero();
        assertThat(finMismatch.path("revenueByCabinType").size()).isZero();
        assertThat(finMismatch.path("commissionBySupplier").size()).isZero();
        assertThat(finMismatch.path("matchedReceiptsVnd").asLong()).isZero();
        assertThat(finMismatch.path("scopes").path("cabinAndCommission").path("scope").asText()).isEqualTo("FILTERED_CRUISE_COHORT");

        clock.setFixed(Instant.parse("2027-07-11T04:10:00Z"));
        expect("POST", "/api/cruises/" + cruiseId + "/complete", ops1,
                Map.of("revision", started.path("revision").asLong(), "note", "Completed"), 200);

        // Before cost verification: realizedProfitVnd == null & settlement generation blocked (409)!
        var finBefore = expect("GET", "/api/internal/finance/dashboard?cruiseId=" + cruiseId, finance, null, 200);
        assertThat(finBefore.path("realizedProfitVnd").isNull()).isTrue();
        expect("POST", "/api/internal/finance/cruises/" + cruiseId + "/settlements/generate", finance, null, 409);

        var costRows = jdbc.queryForList("select id, estimated_vnd from casms_core.cruise_cost where cruise_id = ? order by cost_type", cruiseId);
        assertThat(costRows).hasSize(4); // SHIP_CREW_RENTAL, HOUSEKEEPING_RENTAL, FUEL, SHIP_PORT_FEE
        boolean testedReturn = false;
        for (var c : costRows) {
            UUID cid = (UUID) c.get("id");
            long est = ((Number) c.get("estimated_vnd")).longValue();
            var submitted = expect("POST", "/api/cruises/" + cruiseId + "/costs/" + cid + "/submit-actual", ops1,
                    Map.of("actualVnd", est, "evidenceRef", "INV-" + cid.toString().substring(0, 6)), 200);
            // OPS cannot self-verify (403)
            expect("POST", "/api/cruises/" + cruiseId + "/costs/" + cid + "/verify", ops1,
                    Map.of("revision", submitted.path("revision").asLong(), "note", "self"), 403);
            if (!testedReturn) {
                testedReturn = true;
                var retCost = expect("POST", "/api/cruises/" + cruiseId + "/costs/" + cid + "/return", finance,
                        Map.of("revision", submitted.path("revision").asLong(), "reason", "Clarify receipt"), 200);
                assertThat(retCost.path("verificationStatus").asText()).isEqualTo("RETURNED");
                submitted = expect("POST", "/api/cruises/" + cruiseId + "/costs/" + cid + "/submit-actual", ops1,
                        Map.of("actualVnd", est, "evidenceRef", "INV-UPDATED"), 200);
                // BE-14 regression: PUT .../actual MUST be blocked (409) once cost is SUBMITTED (cannot alter amount behind old evidence!)
                expect("PUT", "/api/cruises/" + cruiseId + "/costs/" + cid + "/actual", ops1,
                        Map.of("actualVnd", est + 1), 409);
            }
            var verified = expect("POST", "/api/cruises/" + cruiseId + "/costs/" + cid + "/verify", finance,
                    Map.of("revision", submitted.path("revision").asLong(), "note", "Verified"), 200);
            assertThat(verified.path("verificationStatus").asText()).isEqualTo("VERIFIED");
            // BE-14 regression: PUT .../actual MUST also be blocked (409) once VERIFIED
            expect("PUT", "/api/cruises/" + cruiseId + "/costs/" + cid + "/actual", ops1,
                    Map.of("actualVnd", est + 2), 409);
        }

        // 7. Verify Finance Golden Case XX.A (EXACT numbers!)
        var finGolden = expect("GET", "/api/internal/finance/dashboard?cruiseId=" + cruiseId, finance, null, 200);
        assertThat(finGolden.path("confirmedBookings").asInt()).isEqualTo(1);
        assertThat(finGolden.path("paidPassengers").asInt()).isEqualTo(60);
        assertThat(finGolden.path("soldCabins").asInt()).isEqualTo(30);
        assertThat(finGolden.path("roomRevenueVnd").asLong()).isEqualTo(90000000L);
        assertThat(finGolden.path("packageGrossVnd").asLong()).isEqualTo(114000000L);
        assertThat(finGolden.path("companyCommissionVnd").asLong()).isEqualTo(22800000L);
        assertThat(finGolden.path("commercialSupplierPayableVnd").asLong()).isEqualTo(91200000L);
        assertThat(finGolden.path("verifiedReceiptsVnd").asLong()).isEqualTo(204000000L);
        assertThat(finGolden.path("companyRevenueVnd").asLong()).isEqualTo(112800000L);
        assertThat(finGolden.path("verifiedManagementCostVnd").asLong()).isEqualTo(20000000L);
        assertThat(finGolden.path("verifiedOperatingCostVnd").asLong()).isEqualTo(45000000L);
        assertThat(finGolden.path("realizedProfitVnd").asLong()).isEqualTo(47800000L);

        // R01/R02: Reconcile exact 54-event POS manifest and close voyage operational sync before settlement
        expectWithHeader("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", devTok),
                Map.of("sessionToken", devSessTok, "declaredEventCount", usageEventIds.size(), "declaredEventIds", usageEventIds), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sync/close", ops1, Map.of("note", "All POS sources reconciled"), 200);

        // 8. Supplier Settlement Lifecycle (Commercial + Crew separated, idempotent, finalize, SQL immutability, payment evidence)
        var settlements = expect("POST", "/api/internal/finance/cruises/" + cruiseId + "/settlements/generate", finance, null, 201);
        assertThat(settlements.size()).isEqualTo(3); // Sup A (COMMERCIAL), Sup B (COMMERCIAL), Crew (CREW_RENTAL)
        // Idempotent retry returns exact same 3 settlements
        var settlementsRetry = expect("POST", "/api/internal/finance/cruises/" + cruiseId + "/settlements/generate", finance, null, 201);
        assertThat(settlementsRetry.size()).isEqualTo(3);

        JsonNode supASettlement = null;
        for (JsonNode s : settlements) {
            if (supAId.toString().equals(s.path("supplierId").asText())) supASettlement = s;
        }
        assertThat(supASettlement).isNotNull();
        assertThat(supASettlement.path("payableAmountVnd").asLong()).isEqualTo(14400000L);
        String stlId = supASettlement.path("id").asText();

        var finalized = expect("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", finance,
                Map.of("revision", supASettlement.path("revision").asLong(), "dueDate", "2027-07-31"), 200);
        assertThat(finalized.path("status").asText()).isEqualTo("FINALIZED");

        // SQL Immutability Guard on finalized settlement
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.supplier_settlement SET payable_amount_vnd = 1 WHERE id = ?", UUID.fromString(stlId)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM casms_core.supplier_settlement WHERE id = ?", UUID.fromString(stlId)))
                .isInstanceOf(DataAccessException.class);

        // Payment without evidenceRef -> 400; Overpayment -> 409; Partial -> PARTIALLY_PAID; Full -> PAID
        String payDay = LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toString();
        expect("POST", "/api/internal/finance/settlements/" + stlId + "/payments", finance,
                Map.of("clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 1000000L,
                        "paymentDate", payDay, "evidenceRef", "  "), 400);
        expect("POST", "/api/internal/finance/settlements/" + stlId + "/payments", finance,
                Map.of("clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 99999999L,
                        "paymentDate", payDay, "evidenceRef", "BANK-OVER"), 409);
        UUID pay1Id = UUID.randomUUID();
        var pay1 = expect("POST", "/api/internal/finance/settlements/" + stlId + "/payments", finance,
                Map.of("clientPaymentId", pay1Id.toString(), "amountVnd", 10000000L,
                        "paymentDate", payDay, "evidenceRef", "BANK-001"), 201);
        assertThat(pay1.path("paymentProgressStatus").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(pay1.path("outstandingAmountVnd").asLong()).isEqualTo(4400000L);
        // Idempotent retry on same clientPaymentId
        var pay1Dup = expect("POST", "/api/internal/finance/settlements/" + stlId + "/payments", finance,
                Map.of("clientPaymentId", pay1Id.toString(), "amountVnd", 10000000L,
                        "paymentDate", payDay, "evidenceRef", "BANK-001"), 201);
        assertThat(pay1Dup.path("paidAmountVnd").asLong()).isEqualTo(10000000L);
        // Remaining 4.4M -> PAID
        var pay2 = expect("POST", "/api/internal/finance/settlements/" + stlId + "/payments", finance,
                Map.of("clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 4400000L,
                        "paymentDate", payDay, "evidenceRef", "BANK-002"), 201);
        assertThat(pay2.path("status").asText()).isEqualTo("PAID");
        assertThat(pay2.path("outstandingAmountVnd").asLong()).isZero();

        // 9. Verify All 9 Role Dashboards & Strict Isolation
        assertThat(expect("GET", "/api/dashboards/admin", admin, null, 200).path("accountsByRole").size()).isEqualTo(9);
        assertThat(expect("GET", "/api/dashboards/cruise-manager", cm, null, 200).path("completedCount").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(expect("GET", "/api/dashboards/cruise-manager", otherCm, null, 200).path("cruises").size()).isZero();
        assertThat(expect("GET", "/api/dashboards/operations", ops1, null, 200).path("completedCount").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(expect("GET", "/api/dashboards/ship-manager", sm, null, 200).path("managedShipCount").asInt()).isEqualTo(1);
        assertThat(expect("GET", "/api/dashboards/staff-manager", staff, null, 200).path("totalCheckedInPassengers").asInt()).isEqualTo(54);
        assertThat(expect("GET", "/api/passenger/me/workspace", passenger, null, 200).path("completedTripsCount").asInt()).isEqualTo(1);
        assertThat(expect("GET", "/api/internal/finance/suppliers/" + supAId + "/statement", finance, null, 200).path("paidVnd").asLong()).isEqualTo(14400000L);
        assertThat(expect("GET", "/api/internal/finance/suppliers/" + supAId + "/statement", supA, null, 200).path("paidVnd").asLong()).isEqualTo(14400000L);
        assertThat(expect("GET", "/api/internal/finance/supplier-payables?page=0&size=2", finance, null, 200).path("totalAccruedPayableVnd").asLong()).isGreaterThanOrEqualTo(111200000L);

        // Cross-role & cross-tenant isolation checks
        expect("GET", "/api/internal/finance/suppliers/" + supBId + "/statement", supA, null, 404);
        expect("GET", "/api/internal/finance/dashboard", ops1, null, 403);
        expect("GET", "/api/internal/finance/dashboard", admin, null, 403);
        expect("GET", "/api/internal/finance/dashboard", staff, null, 403);
        expect("GET", "/api/internal/finance/dashboard", sm, null, 403);
        expect("GET", "/api/internal/supplier-dashboards", finance, null, 403);
        expect("GET", "/api/dashboards/admin", ops1, null, 403);
    }

    // --- Helpers ---
    private record Actor(UUID id, String username, String token) {}

    private Actor identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = role.toLowerCase(Locale.ROOT) + "_" + id.toString().substring(0, 8);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("INSERT INTO casms_core.app_user(id, username, password_hash, role, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    id, username, passwords.encode(PASSWORD), role);
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        String tok = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200)
                .path("accessToken").asText();
        return new Actor(id, username, tok);
    }

    private Actor ops() throws Exception {
        var a = identity("OPERATIONS_MANAGER", null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String cap : FLEET) {
            ddl.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    a.id(), cap);
        }
        return a;
    }

    private void passInspection(UUID cruiseId, Actor sm) throws Exception {
        var cur = expect("GET", "/api/cruises/" + cruiseId + "/inspection", sm, null, 200);
        if (cur.path("items").isArray() && !cur.path("items").isEmpty()) {
            for (JsonNode it : cur.path("items")) {
                expect("PUT", "/api/cruises/" + cruiseId + "/inspection/items", sm, Map.of(
                        "itemCode", it.path("itemCode").asText(), "label", it.path("label").asText(),
                        "mandatory", it.path("mandatory").asBoolean(), "passed", true), 200);
            }
        } else {
            expect("PUT", "/api/cruises/" + cruiseId + "/inspection/items", sm, Map.of(
                    "itemCode", "SAFETY_OK", "label", "Safety OK", "mandatory", true, "passed", true), 200);
        }
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        return expectWithHeader(method, path, actor, Map.of(), body, expected);
    }

    private JsonNode expectWithHeader(String method, String path, Actor actor, Map<String, String> headers,
                                      Object body, int expected) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null) b.header("Authorization", "Bearer " + actor.token());
        headers.forEach(b::header);
        if (headers.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode())
                .withFailMessage("%s %s expected %d but got %d: %s", method, path, expected, r.statusCode(), r.body())
                .isEqualTo(expected);
        return (r.body() == null || r.body().isBlank()) ? json.createObjectNode() : json.readTree(r.body());
    }

    private static Map<String, Object> pax(String name) {
        return Map.of("fullName", name, "dateOfBirth", "1990-01-01", "nationality", "VN",
                "identityDocumentType", "CCCD", "identityDocumentNumber", "079090" + Math.abs(name.hashCode() % 100000),
                "contactPhone", "0901234567");
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 120,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 100,
                        "geometry", Map.of("worldMatrix", IDENTITY))));
    }
}
