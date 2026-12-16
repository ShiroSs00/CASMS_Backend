package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
class PostgresP04WebBookingTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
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

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void goldenWebBookingFlowBenefitsSnapshotIsolationAndSharedQr() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruiseWithBenefits();
        var paxToken = identity("PASSENGER");
        var otherPaxToken = identity("PASSENGER");
        var finToken = identity("FINANCE_OFFICER");

        // 1. Public catalog search/filter/sort/pagination + price & capacity accuracy (P04-01)
        var list = expect("GET", "/api/public/cruises?q=" + fx.cruiseCode()
                + "&country=VN&originPortCode=" + fx.originPortCode()
                + "&passengers=5&saleState=OPEN&sort=PRICE_ASC&page=0&size=10", null, null, 200);
        assertThat(list.isArray()).isTrue();
        assertThat(list.size()).isEqualTo(1);
        JsonNode summary = list.get(0);
        assertThat(summary.path("id").asText()).isEqualTo(fx.cruiseId().toString());
        assertThat(summary.path("startingRoomPriceVnd").asLong()).isEqualTo(2000000L);
        assertThat(summary.path("startingPackagePriceVnd").asLong()).isEqualTo(1900000L);
        assertThat(summary.path("minimumEstimatedBookingPriceVnd").asLong()).isEqualTo(3900000L);
        assertThat(summary.path("availableCabins").asInt()).isEqualTo(4);
        assertThat(summary.path("remainingPassengerCapacity").asInt()).isEqualTo(10);
        assertThat(summary.path("sellable").asBoolean()).isTrue();
        assertThat(summary.path("transactionReady").asBoolean()).isTrue();
        assertThat(summary.path("publicDisplayEligible").asBoolean()).isTrue();
        assertThat(summary.toString()).doesNotContain("commission", "supplierPayable", "contractId");

        // Invalid date range returns 400
        expect("GET", "/api/public/cruises?departureFrom=2027-08-10&departureTo=2027-08-01", null, null, 400);

        // 2. Public cruise detail + P04-DEP-01 package benefit projection + ship-included + regulations (P04-02, P04-03)
        var detail = expect("GET", "/api/public/cruises/" + fx.cruiseId(), null, null, 200);
        assertThat(detail.path("shipSummary").path("name").asText()).isNotBlank();
        assertThat(detail.path("itinerary").get(0).path("portName").asText()).isEqualTo("Ha Long Bay Port");
        assertThat(detail.path("regulations").size()).isGreaterThanOrEqualTo(1);
        assertThat(detail.path("shipIncludedBenefits").size()).isEqualTo(1);
        assertThat(detail.path("shipIncludedBenefits").get(0).path("benefitCategory").asText()).isEqualTo("SHIP_INCLUDED");
        assertThat(detail.path("packages").size()).isEqualTo(1);
        JsonNode pkg = detail.path("packages").get(0);
        assertThat(pkg.path("benefits").size()).isEqualTo(1);
        JsonNode benefit = pkg.path("benefits").get(0);
        assertThat(benefit.path("benefitCategory").asText()).isEqualTo("ONBOARD_ACTIVITY");
        assertThat(benefit.path("name").asText()).isEqualTo("Sunset Gala Dinner");
        assertThat(benefit.path("description").asText()).isEqualTo("Approved 5-course sea view dinner");
        assertThat(benefit.path("scheduledWindows").size()).isGreaterThanOrEqualTo(1);
        // Zero internal financial/contract leakage
        assertThat(detail.toString()).doesNotContain("commissionRate", "commissionUnitVnd", "supplierPayable", "contractId", "rateId");

        // 3. Master catalog edit AFTER approval MUST NOT alter approved public benefit projection!
        // Verify V32 frozen snapshot columns are persisted on cruise_offering and isolated from master offering table.
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        ddl.execute("ALTER TABLE casms_core.offering DISABLE TRIGGER USER");
        try {
            ddl.update("UPDATE casms_core.offering SET name = 'MUTATED MASTER NAME', description = 'MUTATED MASTER DESC' WHERE id = ?",
                    fx.commercialOfferingMasterId());
        } finally {
            ddl.execute("ALTER TABLE casms_core.offering ENABLE TRIGGER USER");
        }
        var detailAfterMutation = expect("GET", "/api/public/cruises/" + fx.cruiseId(), null, null, 200);
        JsonNode benefitAfter = detailAfterMutation.path("packages").get(0).path("benefits").get(0);
        assertThat(benefitAfter.path("name").asText()).isEqualTo("Sunset Gala Dinner");
        assertThat(benefitAfter.path("description").asText()).isEqualTo("Approved 5-course sea view dinner");

        // 4. Public cabin availability endpoint (P04-04) — read-only, filters work, zero booking PII
        var availAll = expect("GET", "/api/public/cruises/" + fx.cruiseId() + "/available-cabins", null, null, 200);
        assertThat(availAll.path("cabins").size()).isEqualTo(4);
        assertThat(availAll.path("remainingPassengerCapacity").asInt()).isEqualTo(10);
        var availDlx = expect("GET", "/api/public/cruises/" + fx.cruiseId()
                + "/available-cabins?cabinTypeId=" + fx.dlxTypeId() + "&requestedOccupancy=3", null, null, 200);
        assertThat(availDlx.path("cabins").size()).isEqualTo(2);
        assertThat(availDlx.path("cabins").get(0).path("approvedRoomPriceVnd").asLong()).isEqualTo(4200000L);

        // 5. Golden Quote (P04-05): 1 STD 2M + 1 DLX 4.2M = 6.2M; 5 pax * 1.9M = 9.5M; Total = 15.7M; ZERO hold
        var quote = expect("POST", "/api/public/cruises/" + fx.cruiseId() + "/quote", null, Map.of(
                "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(
                        Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengerCount", 2),
                        Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengerCount", 3))), 200);
        assertThat(quote.path("roomTotalVnd").asLong()).isEqualTo(6200000L);
        assertThat(quote.path("packageTotalVnd").asLong()).isEqualTo(9500000L);
        assertThat(quote.path("totalAmountVnd").asLong()).isEqualTo(15700000L);
        // Verify quote did NOT hold cabins
        var availAfterQuote = expect("GET", "/api/public/cruises/" + fx.cruiseId() + "/available-cabins", null, null, 200);
        assertThat(availAfterQuote.path("cabins").size()).isEqualTo(4);

        // 6. Passenger creates booking with Idempotency-Key -> cabins held, allowedActions=[PAY,CANCEL]
        String idemKey = "p04-idem-" + UUID.randomUUID();
        var bookingReq = Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(
                        Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("Le An"), pax("Le Binh"))),
                        Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(pax("Pham Chi"), pax("Pham Dung"), pax("Pham Em")))));
        var booking = expectWithHeader("POST", "/api/bookings", paxToken, Map.of("Idempotency-Key", idemKey), bookingReq, 201);
        String bookingId = booking.path("id").asText();
        String payRef = booking.path("paymentReference").asText();
        assertThat(booking.path("bookingStatus").asText()).isEqualTo("PENDING_PAYMENT");
        assertThat(booking.path("paidAmountVnd").asLong()).isEqualTo(0L);
        assertThat(booking.path("qrIssuanceAvailable").asBoolean()).isFalse();
        assertThat(jsonToList(booking.path("allowedActions"))).containsExactly("PAY", "CANCEL");

        // Available cabins reduced from 4 to 2
        var availAfterHold = expect("GET", "/api/public/cruises/" + fx.cruiseId() + "/available-cabins", null, null, 200);
        assertThat(availAfterHold.path("cabins").size()).isEqualTo(2);
        assertThat(availAfterHold.path("remainingPassengerCapacity").asInt()).isEqualTo(5);

        // 7. SePay authenticated test webhook -> CONFIRMED + PAID + entitlements
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var whPayload = Map.of(
                "id", sepayId, "gateway", "MBBank", "transactionDate", "2027-05-01 12:15:00",
                "accountNumber", TEST_ACCT, "content", "Thanh toan " + payRef,
                "transferType", "in", "transferAmount", 15700000, "referenceCode", "FT-P04-" + sepayId, "currency", "VND");
        var whResp = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY), whPayload, 200);
        assertThat(whResp.path("processingStatus").asText()).isEqualTo("MATCHED_CONFIRMED");

        // 8. Reload booking -> CONFIRMED, PAID, paidAmountVnd=15.7M, entitlements active, allowedActions=[VIEW_ENTITLEMENTS,ISSUE_QR]
        var confirmed = expect("GET", "/api/bookings/" + bookingId, paxToken, null, 200);
        assertThat(confirmed.path("bookingStatus").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.path("paymentStatus").asText()).isEqualTo("PAID");
        assertThat(confirmed.path("paidAmountVnd").asLong()).isEqualTo(15700000L);
        assertThat(confirmed.path("activeEntitlementCount").asInt()).isEqualTo(10); // 5 pax * (1 commercial + 1 ship_included)
        assertThat(confirmed.path("qrIssuanceAvailable").asBoolean()).isTrue();
        assertThat(jsonToList(confirmed.path("allowedActions"))).containsExactly("VIEW_ENTITLEMENTS", "ISSUE_QR");

        // Paid booking cannot be cancelled directly (C06-F12 DECISION_REQUIRED)
        expect("POST", "/api/bookings/" + bookingId + "/cancel", paxToken,
                Map.of("revision", confirmed.path("revision").asLong(), "reason", "Change mind"), 409);

        // 9. Entitlements + Shared QR issuance (P04-10) + RBAC isolation (P04-11)
        var ents = expect("GET", "/api/bookings/" + bookingId + "/entitlements", paxToken, null, 200);
        assertThat(ents.size()).isEqualTo(10);
        String firstPaxId = confirmed.path("passengers").get(0).path("id").asText();
        var qr = expect("POST", "/api/bookings/" + bookingId + "/passengers/" + firstPaxId + "/qr", paxToken, null, 201);
        String rawQrToken = qr.path("qrToken").asText();
        assertThat(rawQrToken).startsWith("QR-");

        // Raw QR token MUST NOT leak into booking detail or booking list
        var reloaded = expect("GET", "/api/bookings/" + bookingId, paxToken, null, 200);
        assertThat(reloaded.toString()).doesNotContain(rawQrToken);
        var myList = expect("GET", "/api/bookings/me?bookingStatus=CONFIRMED&cruisePhase=UPCOMING", paxToken, null, 200);
        assertThat(myList.size()).isEqualTo(1);
        assertThat(myList.toString()).doesNotContain(rawQrToken);

        // Cross-passenger access rejected 403
        expect("GET", "/api/bookings/" + bookingId, otherPaxToken, null, 403);
        expect("POST", "/api/bookings/" + bookingId + "/passengers/" + firstPaxId + "/qr", otherPaxToken, null, 403);

        // 10. Finance dashboard reflects confirmed booking value & verified receipt consistently
        var finSummary = expect("GET", "/api/internal/cruises/" + fx.cruiseId() + "/finance-summary", finToken, null, 200);
        assertThat(finSummary.path("confirmedBookingsCount").asInt()).isEqualTo(1);
        assertThat(finSummary.path("grossCustomerReceiptsVnd").asLong()).isEqualTo(15700000L);
    }

    @Test
    void concurrentSameKeyIdempotencyReplayConflictingPayloadAndUnpaidCancellation() throws Exception {
        clock.setFixed(Instant.parse("2027-05-02T05:00:00Z"));
        var fx = setupOpenCruiseWithBenefits();
        var paxToken = identity("PASSENGER");

        String idemKey = "p04-conc-" + UUID.randomUUID();
        var req = Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("Hoang A")))));

        // 1. Concurrent same-key retry (4 simultaneous threads) -> all 4 return 201 with identical booking ID
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<CompletableFuture<HttpResponse<String>>> futs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futs.add(CompletableFuture.supplyAsync(() -> sendRaw("POST", "/api/bookings", paxToken,
                        Map.of("Idempotency-Key", idemKey), req), pool));
            }
            CompletableFuture.allOf(futs.toArray(new CompletableFuture[0])).join();
            Set<String> returnedIds = new HashSet<>();
            for (var f : futs) {
                var resp = f.get();
                assertThat(resp.statusCode()).isEqualTo(201);
                returnedIds.add(json.readTree(resp.body()).path("id").asText());
            }
            assertThat(returnedIds).hasSize(1);
            String bookingId = returnedIds.iterator().next();

            // 2. Same Idempotency-Key with different passenger payload -> 409 CONFLICT
            var differentPaxReq = Map.of(
                    "cruiseId", fx.cruiseId().toString(),
                    "servicePackageId", fx.packageId().toString(),
                    "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("Different Person")))));
            expectWithHeader("POST", "/api/bookings", paxToken, Map.of("Idempotency-Key", idemKey), differentPaxReq, 409);

            // 3. Booking history & workspace filters
            var pendingList = expect("GET", "/api/bookings/me?bookingStatus=PENDING_PAYMENT&cruisePhase=UPCOMING&page=0&size=5", paxToken, null, 200);
            assertThat(pendingList.size()).isEqualTo(1);
            var ws = expect("GET", "/api/passenger/me/workspace?bookingStatus=PENDING_PAYMENT&cruisePhase=UPCOMING", paxToken, null, 200);
            assertThat(ws.path("bookings").size()).isEqualTo(1);
            assertThat(ws.path("bookings").get(0).path("qrIssuanceAvailable").asBoolean()).isFalse();
            expect("GET", "/api/bookings/me?cruisePhase=BOGUS", paxToken, null, 400);

            // 4. Unpaid booking cancellation releases cabin back to /available-cabins
            var detail = expect("GET", "/api/bookings/" + bookingId, paxToken, null, 200);
            var cancelled = expect("POST", "/api/bookings/" + bookingId + "/cancel", paxToken,
                    Map.of("revision", detail.path("revision").asLong(), "reason", "Cancel before payment"), 200);
            assertThat(cancelled.path("bookingStatus").asText()).isEqualTo("CANCELLED");
            assertThat(jsonToList(cancelled.path("allowedActions"))).isEmpty();

            var availAfterCancel = expect("GET", "/api/public/cruises/" + fx.cruiseId() + "/available-cabins", null, null, 200);
            assertThat(availAfterCancel.path("cabins").size()).isEqualTo(4);
        } finally {
            pool.shutdownNow();
        }
    }

    // --- Fixture Helper ---

    private record Fixture(UUID cruiseId, String cruiseCode, String originPortCode,
                           UUID commercialOfferingMasterId, UUID packageId,
                           UUID stdTypeId, UUID dlxTypeId,
                           UUID stdCabin1, UUID stdCabin2, UUID dlxCabin1, UUID dlxCabin2) {}

    private Fixture setupOpenCruiseWithBenefits() throws Exception {
        var admin = identity("ADMIN", null);
        var finance = identity("FINANCE_OFFICER", null);
        var ops1 = ops(FLEET);
        var ops2 = ops(FLEET);
        var cm = identity("CRUISE_MANAGER");
        var sm = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M4"), "name", "P04 Vessel", "manifest", manifest()), 201);
        String verId = model.path("version").path("id").asText();
        String sCode = code("S4");
        String shipId = expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship P04 Aurora", "modelVersionId", verId,
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "P04"), 201).path("id").asText();

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        UUID dlxType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("DLX"), "name", "Deluxe", "minOccupancy", 1, "maxOccupancy", 3), 201).path("id").asText());

        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "C101"), 201);
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "C102"), 201);
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", dlxType.toString(), "deckCode", "D1", "code", "D201"), 201);
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", dlxType.toString(), "deckCode", "D1", "code", "D202"), 201);

        Instant dep = Instant.parse("2027-07-10T02:00:00Z");
        Instant ret = Instant.parse("2027-07-11T04:00:00Z");
        Instant open = Instant.parse("2027-01-01T00:00:00Z");
        Instant close = Instant.parse("2027-06-15T00:00:00Z");

        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        String cruiseCode = code("P04C");
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", cruiseCode), Map.entry("title", "Ha Long Heritage Voyage"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 10)), 201).path("id").asText());

        // DRAFT cruise MUST return 404 on public detail and available-cabins
        expect("GET", "/api/public/cruises/" + cruiseId, null, null, 404);
        expect("GET", "/api/public/cruises/" + cruiseId + "/available-cabins", null, null, 404);

        UUID portId = UUID.randomUUID();
        String portCode = code("P4");
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, portCode, "Ha Long Bay Port", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);

        UUID regId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.regulation(id, code, version, scope_kind, title, body, status, created_by)
                VALUES (?, ?, 1, 'COMMON', 'Boarding Policy', 'Present valid ID 60m prior to departure.', 'ACTIVE', ?)
                """, regId, code("REG4"), ops1.id());
        jdbc.update("""
                INSERT INTO casms_core.cruise_regulation(id, cruise_id, regulation_id, regulation_code, regulation_version, scope_kind, title, body)
                VALUES (?, ?, ?, 'REG4', 1, 'COMMON', 'Boarding Policy', 'Present valid ID 60m prior to departure.')
                """, UUID.randomUUID(), cruiseId, regId);

        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 2000000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", dlxType.toString(), "roomPriceVnd", 4200000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('P04 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC4"), "validFrom", vf.toString(), "validTo", vt.toString(),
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

        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW", "supplierTeamId", t1.path("id").asText(), "contractId", cc.path("id").asText()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", t2.path("id").asText(), "contractId", cc.path("id").asText()), 200);

        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('P04 Svc','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", svcSup);
        Actor supplierA = identity("SUPPLIER", svcSup);

        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SC4"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);

        var off = expect("POST", "/api/supplier/me/offerings", supplierA, Map.of(
                "code", code("OF4"), "name", "Sunset Gala Dinner",
                "description", "Approved 5-course sea view dinner",
                "kind", "ACTIVITY", "locationType", "ONBOARD",
                "capacity", 20, "durationMinutes", 90, "requiresReservation", true), 201);
        UUID commOffId = UUID.fromString(off.path("id").asText());
        var offAct = expect("POST", "/api/supplier/me/offerings/" + commOffId + "/activate", supplierA,
                Map.of("revision", off.path("revision").asLong()), 200);
        var rate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supplierA, Map.of(
                "offeringId", offAct.path("id").asText(), "priceVnd", 1900000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rate.path("id").asText() + "/approve", finance,
                Map.of("revision", rate.path("revision").asLong()), 200);

        var co = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", offAct.path("id").asText(), "rateId", rate.path("id").asText()), 201);
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + co.path("id").asText() + "/windows", cm, Map.of(
                "seq", 1, "startsAt", "2027-07-10T11:00:00Z", "endsAt", "2027-07-10T13:00:00Z", "capacity", 10), 201);

        // SHIP_INCLUDED free activity
        UUID freeOffId = UUID.randomUUID();
        jdbc.update("""
            insert into casms_core.offering(
                id, supplier_id, source_type, kind, code, name, description, location_type, capacity, requires_reservation,
                status, created_by, updated_by)
            values (?, null, 'SHIP_INCLUDED', 'ACTIVITY', ?, 'Morning Yoga', 'Complimentary sunrise deck yoga', 'ONBOARD', 30, false, 'DRAFT', ?, ?)
            """, freeOffId, code("FR4"), asm.id(), asm.id());
        jdbc.update("update casms_core.offering set status = 'ACTIVE', updated_by = ? where id = ?", asm.id(), freeOffId);
        expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of("offeringId", freeOffId.toString()), 201);

        var pkg = expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "P04-PKG", "name", "Heritage Package", "cruiseOfferingIds", List.of(co.path("id").asText())), 201);

        long revSub = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2,
                Map.of("revision", submitted.path("revision").asLong(), "reason", "approved"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2,
                Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);

        List<UUID> stdCabins = jdbc.queryForList(
                "SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_type_id = ? ORDER BY cabin_code",
                UUID.class, cruiseId, stdType);
        List<UUID> dlxCabins = jdbc.queryForList(
                "SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_type_id = ? ORDER BY cabin_code",
                UUID.class, cruiseId, dlxType);

        return new Fixture(cruiseId, cruiseCode, portCode, commOffId, UUID.fromString(pkg.path("id").asText()),
                stdType, dlxType, stdCabins.get(0), stdCabins.get(1), dlxCabins.get(0), dlxCabins.get(1));
    }

    private static Map<String, Object> pax(String name) {
        return Map.of("fullName", name, "dateOfBirth", "1995-05-15", "nationality", "VN");
    }

    private static List<String> jsonToList(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            arr.forEach(n -> out.add(n.asText()));
        }
        return out;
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
        String username = "p04-" + id;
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

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        return expectWithHeader(method, path, actor, Map.of(), body, expected);
    }

    private JsonNode expectWithHeader(String method, String path, Actor actor, Map<String, String> headers,
                                      Object body, int expected) throws Exception {
        var resp = sendRaw(method, path, actor, headers, body);
        assertThat(resp.statusCode())
                .withFailMessage("%s %s expected %d got %d: %s", method, path, expected, resp.statusCode(), resp.body())
                .isEqualTo(expected);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private HttpResponse<String> sendRaw(String method, String path, Actor actor, Map<String, String> headers, Object body) {
        try {
            var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(25));
            if (actor != null) b.header("Authorization", "Bearer " + actor.jwt());
            headers.forEach(b::header);
            if (headers.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) {
                P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
            }
            if (body != null) {
                b.header("Content-Type", "application/json");
                b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            } else {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                "areas", List.of(Map.of("code", "ROOM", "deckCode", "D1", "name", "ROOM",
                        "areaType", "ACTIVITY_SPACE", "capacity", 35, "geometry", Map.of("worldMatrix", IDENTITY))));
    }
}
