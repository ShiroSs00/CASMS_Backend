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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresClean06FinanceSettlementTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    private record Actor(UUID id, String role, String token, UUID supplierId) {}

    private static String suf() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    private Actor seedUser(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String u = "c06_" + role.toLowerCase() + "_" + id.toString().substring(0, 6);
        String pw = "Pass1234!";
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, status, role)
                    VALUES (?, ?, ?, 'ACTIVE', ?)
                    """, id, u, encoder.encode(pw), role);
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        JsonNode login = expect("POST", "/api/auth/login", null, Map.of("username", u, "password", pw), 200);
        return new Actor(id, role, login.path("accessToken").asText(), supplierId);
    }

    private HttpResponse<String> raw(String method, String path, Actor actor, Object body) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null) req.header("Authorization", "Bearer " + actor.token());
        P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        HttpRequest.BodyPublisher pub = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        return http.send(req.method(method, pub).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        var r = raw(method, path, actor, body);
        assertThat(r.statusCode()).withFailMessage("%s %s -> %d: %s", method, path, r.statusCode(), r.body()).isEqualTo(expected);
        return r.body() == null || r.body().isBlank() ? json.createObjectNode() : json.readTree(r.body());
    }

    private UUID createActiveSupplier(Actor asm, String kind, List<String> caps) throws Exception {
        JsonNode sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "C06SUP-" + suf(), "name", "C06 Sup " + suf(), "kind", kind), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        long rev = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", caps, "revision", sup.path("revision").asLong()), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + id + "/activate", asm, Map.of("revision", rev), 200);
        return id;
    }

    private UUID createApprovedContract(Actor asm, Actor fin, UUID supId, LocalDate from, LocalDate to) throws Exception {
        JsonNode c = expect("POST", "/api/suppliers/" + supId + "/contracts", asm, Map.of(
                "code", "C06K-" + suf(), "validFrom", from.toString(), "validTo", to.toString(),
                "signedOn", LocalDate.now(VN).toString(), "documentRef", "DOC-C06", "terms", "Standard"), 201);
        UUID cid = UUID.fromString(c.path("id").asText());
        long rev = expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/submit", asm,
                Map.of("revision", c.path("revision").asLong()), 200).path("revision").asLong();
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + cid + "/approve", fin,
                Map.of("revision", rev), 200);
        return cid;
    }

    private record GoldenSeed(Actor ops, Actor fin1, Actor fin2, Actor cm, Actor asm,
                              Actor commSupActor, Actor otherSupActor,
                              UUID cruiseId, UUID shipId, UUID commSupId, UUID crewSupId,
                              UUID bookingId, UUID bankTxId, UUID unmatchedReconId, UUID overpaidReconId,
                              List<UUID> costIds, LocalDate depDate) {}

    /**
     * CLEAN06-11 Golden Financial Fixture:
     * 30 rooms x 3,000,000 = 90,000,000 room revenue
     * 60 pax x 1,900,000 (20% comm) = 114,000,000 package gross | 22,800,000 comm | 91,200,000 commercial payable
     * Confirmed booking value = 204,000,000 | Company revenue = 112,800,000
     * Management cost = 20,000,000 (12M SHIP_CREW + 8M HOUSEKEEPING)
     * Operating cost = 45,000,000 (35M FUEL + 10M SHIP_PORT_FEE)
     * Actual profit = 112,800,000 - 65,000,000 = 47,800,000 VND!
     */
    private GoldenSeed seedGoldenCruise(LocalDate depDate, String cruiseStatus) throws Exception {
        Actor admin = seedUser("ADMIN", null);
        Actor ops = seedUser("OPERATIONS_MANAGER", null);
        Actor fin1 = seedUser("FINANCE_OFFICER", null);
        Actor fin2 = seedUser("FINANCE_OFFICER", null);
        Actor sm = seedUser("SHIP_MANAGER", null);
        Actor cm = seedUser("CRUISE_MANAGER", null);
        Actor asm = seedUser("ACTIVITY_SERVICE_MANAGER", null);
        Actor paxUser = seedUser("PASSENGER", null);

        String s = suf();
        UUID ctId = UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "GCT" + s, "name", "Golden Cabin " + s, "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());

        Map<String, Object> geom = Map.of(
                "worldMatrix", List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1),
                "boundsMin", List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                "boundsMax", List.of(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN));
        Map<String, Object> manifest = Map.ofEntries(
                Map.entry("schemaVersion", 1), Map.entry("manufacturer", "C06 Yards"),
                Map.entry("lengthMeters", 120), Map.entry("beamMeters", 24),
                Map.entry("grossTonnage", 15000), Map.entry("capacity", 80),
                Map.entry("coordinateSystem", "MODEL_LOCAL"), Map.entry("coordinateUnit", "METER"),
                Map.entry("modelUnitsPerMeter", 1),
                Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
                Map.entry("areas", List.of(
                        Map.of("code", "SVC-1", "deckCode", "D1", "name", "Lounge", "areaType", "SERVICE", "capacity", 80, "geometry", geom))),
                Map.entry("cabins", List.of()));
        UUID mvId = UUID.fromString(expect("POST", "/api/ship-models", admin, Map.of(
                "code", "C06M-" + s, "name", "C06 Model " + s, "manifest", manifest), 201).path("version").path("id").asText());
        String shipCode = "C06S-" + s;
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", shipCode, "name", "C06 Vessel " + s, "modelVersionId", mvId.toString(),
                "registrationNumber", shipCode, "registrationCountry", "VN", "operatingCapacity", 80), 201).path("id").asText());
        for (int i = 1; i <= 30; i++) {
            expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                    "cabinTypeId", ctId.toString(), "deckCode", "D1", "code", "G" + String.format("%03d", i) + "-" + s), 201);
        }

        var tpl = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        Instant dep = depDate.atTime(10, 0).atZone(VN).toInstant();
        Instant ret = dep.plusSeconds(4 * 3600);
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", "C06G-" + s), Map.entry("title", "Golden Cruise " + s),
                Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tpl.templateId().toString()), Map.entry("templateVersionId", tpl.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", dep.minusSeconds(10 * 86400).toString()),
                Map.entry("saleCloseAt", dep.minusSeconds(86400).toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 60)), 201).path("id").asText());

        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", ctId.toString(), "roomPriceVnd", 3_000_000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm,
                Map.of("managerUserId", asm.id().toString(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);

        // Commercial supplier (1,900,000 VND/pax, 20% comm -> 380,000 comm, 1,520,000 payable)
        UUID commSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        UUID otherSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        Actor commSupActor = seedUser("SUPPLIER", commSupId);
        Actor otherSupActor = seedUser("SUPPLIER", otherSupId);
        UUID commContract = createApprovedContract(asm, fin1, commSupId, depDate.minusDays(5), depDate.plusMonths(3));
        UUID offId = UUID.fromString(expect("POST", "/api/supplier/me/offerings", commSupActor, Map.of(
                "code", "GOFF-" + s, "name", "Golden Dining", "kind", "SERVICE",
                "locationType", "ONBOARD", "capacity", 80, "durationMinutes", 60, "requiresReservation", false), 201).path("id").asText());
        expect("POST", "/api/supplier/me/offerings/" + offId + "/activate", commSupActor, Map.of("revision", 0), 200);
        JsonNode rateNode = expect("POST", "/api/supplier/me/contracts/" + commContract + "/rates", commSupActor, Map.of(
                "offeringId", offId.toString(), "priceVnd", 1_900_000L, "commissionRate", new BigDecimal("0.20000"),
                "effectiveFrom", depDate.minusDays(5).toString(), "effectiveTo", depDate.plusMonths(3).toString()), 201);
        UUID rateId = UUID.fromString(rateNode.path("id").asText());
        expect("POST", "/api/suppliers/" + commSupId + "/contracts/" + commContract + "/rates/" + rateId + "/approve",
                fin1, Map.of("revision", rateNode.path("revision").asLong()), 200);
        UUID coId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", asm, Map.of(
                "offeringId", offId.toString(), "rateId", rateId.toString(), "coverageMode", "FULL_VOYAGE"), 201).path("id").asText());
        UUID pkgId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/packages", asm, Map.of(
                "code", "GPKG-" + s, "name", "Golden Package", "cruiseOfferingIds", List.of(coId.toString())), 201).path("id").asText());

        // Crew supplier (12M SHIP_CREW + 8M HOUSEKEEPING = 20M)
        UUID crewSupId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW", "HOUSEKEEPING_CREW"));
        Actor crewSupActor = seedUser("SUPPLIER", crewSupId);
        UUID crewContract = createApprovedContract(asm, fin1, crewSupId, depDate.minusDays(5), depDate.plusMonths(3));
        JsonNode t1 = expect("POST", "/api/supplier/me/teams", crewSupActor, Map.of(
                "contractId", crewContract.toString(), "teamType", "SHIP_CREW",
                "code", "GCRW-" + s, "name", "Golden Crew", "headcount", 15, "pricePerDayVnd", 12_000_000L), 201);
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + t1.path("id").asText() + "/approve",
                asm, Map.of("revision", t1.path("revision").asLong()), 200);
        JsonNode t2 = expect("POST", "/api/supplier/me/teams", crewSupActor, Map.of(
                "contractId", crewContract.toString(), "teamType", "HOUSEKEEPING_CREW",
                "code", "GHK-" + s, "name", "Golden HK", "headcount", 10, "pricePerDayVnd", 8_000_000L), 201);
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + t2.path("id").asText() + "/approve",
                asm, Map.of("revision", t2.path("revision").asLong()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW", "supplierTeamId", t1.path("id").asText(), "contractId", crewContract.toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", t2.path("id").asText(), "contractId", crewContract.toString()), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/costs", cm, Map.of(
                "costGroup", "OPERATION", "costType", "FUEL", "description", "Marine Fuel", "estimatedVnd", 35_000_000L), 201);

        // Submit -> Approve -> transition to target status (skip submit/approve when testing DRAFT)
        if (!"DRAFT".equals(cruiseStatus)) {
            long rev = expect("GET", "/api/cruises/" + cruiseId, cm, null, 200).path("revision").asLong();
            rev = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", rev), 200).path("revision").asLong();
            expect("POST", "/api/cruises/" + cruiseId + "/approve", ops, Map.of("revision", rev), 200);
        }

        // Seed confirmed golden booking (30 rooms x 3M = 90M; 60 pax x 1.9M = 114M; total = 204M) + verified_bank_transaction
        UUID bookingId = UUID.randomUUID();
        UUID peId = UUID.randomUUID();
        UUID bankTxId = UUID.randomUUID();
        UUID unmatchedPeId = UUID.randomUUID();
        UUID unmatchedReconId = UUID.randomUUID();
        UUID overpaidPeId = UUID.randomUUID();
        UUID overpaidReconId = UUID.randomUUID();

        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.booking(id, booking_code, cruise_id, booker_user_id, service_package_id,
                        passenger_count, room_total_vnd, package_total_vnd, total_amount_vnd,
                        booking_status, payment_status, hold_expires_at, payment_reference, confirmed_at)
                    VALUES (?, ?, ?, ?, ?, 60, 90000000, 114000000, 204000000, 'CONFIRMED', 'PAID',
                        now() + interval '15 minutes', ?, now())
                    """, bookingId, "GBK-" + s, cruiseId, paxUser.id(), pkgId, "PAYREF-" + s);
            var ccRows = jdbc.queryForList("SELECT id, cabin_code FROM casms_core.cruise_cabin WHERE cruise_id = ? ORDER BY cabin_code", cruiseId);
            for (var ccr : ccRows) {
                jdbc.update("""
                        INSERT INTO casms_core.booking_room(booking_id, cruise_id, cruise_cabin_id, cabin_type_id,
                            cabin_code_snapshot, cabin_type_name_snapshot, min_occupancy_snapshot, max_occupancy_snapshot,
                            room_price_snapshot_vnd, allocation_status)
                        VALUES (?, ?, ?, ?, ?, 'Golden Cabin', 1, 2, 3000000, 'CONFIRMED')
                        """, bookingId, cruiseId, ccr.get("id"), ctId, ccr.get("cabin_code"));
            }
            jdbc.update("""
                    INSERT INTO casms_core.booking_package_snapshot(booking_id, cruise_id, service_package_id,
                        package_code_snapshot, package_name_snapshot,
                        unit_price_snapshot_vnd, commission_unit_snapshot_vnd, supplier_payable_unit_snapshot_vnd,
                        passenger_count, package_total_vnd)
                    VALUES (?, ?, ?, ?, 'Golden Package', 1900000, 380000, 1520000, 60, 114000000)
                    """, bookingId, cruiseId, pkgId, "GPKG-" + s);
            jdbc.update("""
                    INSERT INTO casms_core.booking_offering_snapshot(booking_id, cruise_id, cruise_offering_id,
                        supplier_id, contract_id, rate_id, offering_name_snapshot,
                        unit_price_vnd, commission_rate, commission_unit_vnd, supplier_payable_unit_vnd,
                        allocated_passengers, gross_total_vnd, commission_total_vnd, supplier_payable_total_vnd)
                    VALUES (?, ?, ?, ?, ?, ?, 'Golden Dining',
                        1900000, 0.20000, 380000, 1520000,
                        60, 114000000, 22800000, 91200000)
                    """, bookingId, cruiseId, coId, commSupId, commContract, rateId);
            jdbc.update("""
                    INSERT INTO casms_core.payment_provider_event(id, provider, provider_event_id, bank_reference_code,
                        transfer_type, receiving_account, amount_vnd, matched_booking_id, processing_status, transaction_at)
                    VALUES (?, 'SEPAY', ?, ?, 'in', '1234567890', 204000000, ?, 'MATCHED_CONFIRMED', now())
                    """, peId, "SEPAY-G-" + s, "FT-G-" + s, bookingId);
            jdbc.update("""
                    INSERT INTO casms_core.verified_bank_transaction(id, provider_event_id, booking_id, bank_reference_code, amount_vnd, verified_at)
                    VALUES (?, ?, ?, ?, 204000000, now())
                    """, bankTxId, peId, bookingId, "FT-G-" + s);
            // Duplicate provider event (must NOT double-count receipts!)
            jdbc.update("""
                    INSERT INTO casms_core.payment_provider_event(id, provider, provider_event_id,
                        transfer_type, receiving_account, amount_vnd, matched_booking_id, processing_status, transaction_at)
                    VALUES (?, 'SEPAY', ?, 'in', '1234567890', 204000000, ?, 'DUPLICATE', now())
                    """, UUID.randomUUID(), "SEPAY-DUP-" + s, bookingId);
            // Unmatched receipt (5,000,000 VND, no bookingId)
            jdbc.update("""
                    INSERT INTO casms_core.payment_provider_event(id, provider, provider_event_id, bank_reference_code,
                        transfer_type, receiving_account, amount_vnd, processing_status, transaction_at)
                    VALUES (?, 'SEPAY', ?, ?, 'in', '1234567890', 5000000, 'UNMATCHED', now())
                    """, unmatchedPeId, "SEPAY-UNM-" + s, "FT-UNM-" + s);
            jdbc.update("""
                    INSERT INTO casms_core.payment_reconciliation(id, provider_event_id, exception_type,
                        received_amount_vnd, expected_amount_vnd, status)
                    VALUES (?, ?, 'UNMATCHED', 5000000, NULL, 'RESOLVED')
                    """, unmatchedReconId, unmatchedPeId);
            // Overpaid receipt (20,000,000 received vs 18,000,000 expected -> excess = 2,000,000 VND only!)
            jdbc.update("""
                    INSERT INTO casms_core.payment_provider_event(id, provider, provider_event_id, bank_reference_code,
                        transfer_type, receiving_account, amount_vnd, processing_status, transaction_at)
                    VALUES (?, 'SEPAY', ?, ?, 'in', '1234567890', 20000000, 'AMOUNT_MISMATCH', now())
                    """, overpaidPeId, "SEPAY-OVP-" + s, "FT-OVP-" + s);
            jdbc.update("""
                    INSERT INTO casms_core.payment_reconciliation(id, provider_event_id, exception_type,
                        received_amount_vnd, expected_amount_vnd, status)
                    VALUES (?, ?, 'OVERPAID', 20000000, 18000000, 'RESOLVED')
                    """, overpaidReconId, overpaidPeId);
            if (!"APPROVED".equals(cruiseStatus) && !"DRAFT".equals(cruiseStatus)) {
                jdbc.update("UPDATE casms_core.cruise SET status = ? WHERE id = ?", cruiseStatus, cruiseId);
            }
        });

        List<UUID> costIds = jdbc.queryForList("SELECT id FROM casms_core.cruise_cost WHERE cruise_id = ? ORDER BY cost_type", UUID.class, cruiseId);
        return new GoldenSeed(ops, fin1, fin2, cm, asm, commSupActor, otherSupActor,
                cruiseId, shipId, commSupId, crewSupId, bookingId, bankTxId, unmatchedReconId, overpaidReconId, costIds, depDate);
    }

    private void verifyAllGoldenCosts(GoldenSeed g) throws Exception {
        var rows = jdbc.queryForList("SELECT id, cost_type FROM casms_core.cruise_cost WHERE cruise_id = ?", g.cruiseId());
        for (var r : rows) {
            UUID costId = (UUID) r.get("id");
            String ct = r.get("cost_type").toString();
            long actual = switch (ct) {
                case "SHIP_CREW_RENTAL" -> 12_000_000L;
                case "HOUSEKEEPING_RENTAL" -> 8_000_000L;
                case "FUEL" -> 35_000_000L;
                case "SHIP_PORT_FEE" -> 10_000_000L;
                default -> 0L;
            };
            JsonNode sub = expect("POST", "/api/cruises/" + g.cruiseId() + "/costs/" + costId + "/submit-actual",
                    g.ops(), Map.of("actualVnd", actual, "evidenceRef", "INV-" + ct), 200);
            expect("POST", "/api/cruises/" + g.cruiseId() + "/costs/" + costId + "/verify",
                    g.fin1(), Map.of("revision", sub.path("revision").asLong(), "note", "Verified"), 200);
        }
        // R01: Explicitly confirm zero-source voyage & close voyage synchronization before finance settlement
        expect("POST", "/api/cruises/" + g.cruiseId() + "/sync/confirm-zero-sources",
                g.ops(), Map.of("note", "No onboard POS devices assigned to golden finance cruise"), 200);
        expect("POST", "/api/cruises/" + g.cruiseId() + "/sync/close",
                g.ops(), Map.of("note", "Golden finance cruise sync closed"), 200);
    }

    @Test
    void goldenFinancialAcceptanceAndFullSettlementLifecycle() throws Exception {
        GoldenSeed g = seedGoldenCruise(LocalDate.now(VN).plusDays(20), "COMPLETED");

        // 1. Before verifying actual costs: realizedProfitVnd is NULL, settlement readiness = false, generate = 409
        JsonNode dashBefore = expect("GET", "/api/internal/finance/dashboard?cruiseId=" + g.cruiseId(), g.fin1(), null, 200);
        assertThat(dashBefore.path("realizedProfitVnd").isNull()).isTrue();
        assertThat(dashBefore.path("incompleteCruiseCount").asInt()).isEqualTo(1);
        JsonNode readyBefore = expect("GET", "/api/internal/finance/cruises/" + g.cruiseId() + "/settlement-readiness", g.fin1(), null, 200);
        assertThat(readyBefore.path("ready").asBoolean()).isFalse();
        assertThat(raw("POST", "/api/internal/finance/cruises/" + g.cruiseId() + "/settlements/generate", g.fin1(), null).statusCode())
                .isEqualTo(409);

        // 2. Submit & verify all 4 mandatory actual costs (20M mgmt + 45M ops = 65M)
        verifyAllGoldenCosts(g);
        JsonNode costQueue = expect("GET", "/api/internal/finance/costs?cruiseId=" + g.cruiseId() + "&verificationStatus=VERIFIED",
                g.fin1(), null, 200);
        assertThat(costQueue.size()).isEqualTo(4);
        JsonNode hist = expect("GET", "/api/cruises/" + g.cruiseId() + "/costs/" + g.costIds().getFirst() + "/history",
                g.fin1(), null, 200);
        assertThat(hist.size()).isEqualTo(2); // ACTUAL_SUBMITTED + VERIFIED

        // 3. Verify EXACT Golden Financial Equations on Dashboard!
        JsonNode dash = expect("GET", "/api/internal/finance/dashboard?cruiseId=" + g.cruiseId(), g.fin1(), null, 200);
        assertThat(dash.path("confirmedBookings").asInt()).isEqualTo(1);
        assertThat(dash.path("paidPassengers").asInt()).isEqualTo(60);
        assertThat(dash.path("soldCabins").asInt()).isEqualTo(30);
        assertThat(dash.path("roomRevenueVnd").asLong()).isEqualTo(90_000_000L);
        assertThat(dash.path("packageGrossVnd").asLong()).isEqualTo(114_000_000L);
        assertThat(dash.path("companyCommissionVnd").asLong()).isEqualTo(22_800_000L);
        assertThat(dash.path("commercialSupplierPayableVnd").asLong()).isEqualTo(91_200_000L);
        assertThat(dash.path("confirmedBookingValueVnd").asLong()).isEqualTo(204_000_000L);
        assertThat(dash.path("verifiedReceiptsVnd").asLong()).isEqualTo(204_000_000L);
        assertThat(dash.path("matchedReceiptsVnd").asLong()).isEqualTo(204_000_000L);
        assertThat(dash.path("companyRevenueVnd").asLong()).isEqualTo(112_800_000L);
        assertThat(dash.path("crewSupplierPayableVnd").asLong()).isEqualTo(20_000_000L);
        assertThat(dash.path("verifiedManagementCostVnd").asLong()).isEqualTo(20_000_000L);
        assertThat(dash.path("verifiedOperatingCostVnd").asLong()).isEqualTo(45_000_000L);
        assertThat(dash.path("realizedProfitVnd").asLong()).isEqualTo(47_800_000L);
        assertThat(dash.path("completedRealizedProfitSubtotalVnd").asLong()).isEqualTo(47_800_000L);
        assertThat(dash.path("completeCruiseCount").asInt()).isEqualTo(1);

        // 4. Verify Bank Transactions & Reconciliation Detail workspace (masked account, OVERPAID excess only!)
        JsonNode txList = expect("GET", "/api/internal/finance/bank-transactions?cruiseId=" + g.cruiseId(), g.fin1(), null, 200);
        assertThat(txList.size()).isEqualTo(1);
        assertThat(txList.get(0).path("maskedAccount").asText()).isEqualTo("******7890");
        assertThat(txList.get(0).path("amountVnd").asLong()).isEqualTo(204_000_000L);
        JsonNode txDetail = expect("GET", "/api/internal/finance/bank-transactions/" + g.bankTxId(), g.fin1(), null, 200);
        assertThat(txDetail.path("id").asText()).isEqualTo(g.bankTxId().toString());
        JsonNode ovpDetail = expect("GET", "/api/internal/finance/reconciliations/" + g.overpaidReconId(), g.fin1(), null, 200);
        // BE-W2-01: Without a verified_bank_transaction for the booking, full received cash (20,000,000 VND) is unallocated
        assertThat(ovpDetail.path("unallocatedAmountVnd").asLong()).isEqualTo(20_000_000L);

        // 5. Settlement Generation -> Pre-finalize Adjustment -> Finalize -> Reject Post-finalize Adjustment!
        JsonNode readyAfter = expect("GET", "/api/internal/finance/cruises/" + g.cruiseId() + "/settlement-readiness", g.fin1(), null, 200);
        assertThat(readyAfter.path("ready").asBoolean()).isTrue();
        JsonNode settlements = expect("POST", "/api/internal/finance/cruises/" + g.cruiseId() + "/settlements/generate", g.fin1(), null, 201);
        assertThat(settlements.size()).isEqualTo(2);
        JsonNode commStl = settlements.get(0).path("settlementType").asText().equals("COMMERCIAL") ? settlements.get(0) : settlements.get(1);
        JsonNode crewStl = settlements.get(0).path("settlementType").asText().equals("CREW_RENTAL") ? settlements.get(0) : settlements.get(1);
        assertThat(commStl.path("payableAmountVnd").asLong()).isEqualTo(91_200_000L);
        assertThat(crewStl.path("payableAmountVnd").asLong()).isEqualTo(20_000_000L);
        assertThat(crewStl.path("commissionAmountVnd").asLong()).isZero();

        UUID commStlId = UUID.fromString(commStl.path("id").asText());
        long rev = commStl.path("revision").asLong();
        JsonNode adjOk = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/adjustments", g.fin1(),
                Map.of("revision", rev, "amountVnd", -1_200_000L, "reason", "Service credit agreed"), 201);
        assertThat(adjOk.path("approvedAmountVnd").asLong()).isEqualTo(90_000_000L);
        rev = adjOk.path("revision").asLong();

        JsonNode finStl = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/finalize", g.fin1(),
                Map.of("revision", rev, "dueDate", LocalDate.now(VN).plusDays(15).toString()), 200);
        assertThat(finStl.path("status").asText()).isEqualTo("FINALIZED");
        rev = finStl.path("revision").asLong();

        // C06-F07: Post-finalize adjustment MUST be rejected (409) AND V31 DB trigger blocks direct SQL update!
        assertThat(raw("POST", "/api/internal/finance/settlements/" + commStlId + "/adjustments", g.fin1(),
                Map.of("revision", rev, "amountVnd", -500_000L, "reason", "Illegal post-finalize")).statusCode()).isEqualTo(409);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.supplier_settlement SET approved_amount_vnd = 1, adjustment_amount_vnd = -91199999 WHERE id = ?",
                commStlId)).isInstanceOf(Exception.class);

        // 6. C06-F06: Payment recording, future date rejection, overpayment rejection, strict payload idempotency!
        LocalDate today = LocalDate.now(VN);
        UUID payKey = UUID.randomUUID();
        assertThat(raw("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", g.fin1(), Map.of(
                "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 10_000_000L,
                "paymentDate", today.plusDays(1).toString(), "evidenceRef", "FUTURE-TX")).statusCode()).isEqualTo(400);

        JsonNode p1 = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", g.fin1(), Map.of(
                "clientPaymentId", payKey.toString(), "amountVnd", 40_000_000L,
                "paymentDate", today.toString(), "evidenceRef", "BANK-TR-001"), 201);
        assertThat(p1.path("paidAmountVnd").asLong()).isEqualTo(40_000_000L);
        assertThat(p1.path("outstandingAmountVnd").asLong()).isEqualTo(50_000_000L);
        assertThat(p1.path("paymentProgressStatus").asText()).isEqualTo("PARTIALLY_PAID");

        // Exact identical replay -> idempotent success, no duplicate row
        JsonNode p1Replay = expect("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", g.fin1(), Map.of(
                "clientPaymentId", payKey.toString(), "amountVnd", 40_000_000L,
                "paymentDate", today.toString(), "evidenceRef", "BANK-TR-001"), 201);
        assertThat(p1Replay.path("paidAmountVnd").asLong()).isEqualTo(40_000_000L);
        assertThat(p1Replay.path("payments").size()).isEqualTo(1);

        // Same clientPaymentId with DIFFERENT amount -> 409 CONFLICT!
        assertThat(raw("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", g.fin1(), Map.of(
                "clientPaymentId", payKey.toString(), "amountVnd", 45_000_000L,
                "paymentDate", today.toString(), "evidenceRef", "BANK-TR-001")).statusCode()).isEqualTo(409);

        // Overpayment (40M + 55M > 90M) -> 409 CONFLICT!
        assertThat(raw("POST", "/api/internal/finance/settlements/" + commStlId + "/payments", g.fin1(), Map.of(
                "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 55_000_000L,
                "paymentDate", today.toString(), "evidenceRef", "BANK-TR-OVR")).statusCode()).isEqualTo(409);

        // 7. Supplier tenant isolation & filtered payables page
        assertThat(raw("GET", "/api/internal/finance/suppliers/" + g.commSupId() + "/statement", g.otherSupActor(), null).statusCode())
                .isEqualTo(404);
        assertThat(raw("GET", "/api/internal/finance/settlements/" + commStlId, g.otherSupActor(), null).statusCode())
                .isEqualTo(404);
        JsonNode ownStmt = expect("GET", "/api/internal/finance/suppliers/" + g.commSupId() + "/statement", g.commSupActor(), null, 200);
        assertThat(ownStmt.path("commercialPayableVnd").asLong()).isEqualTo(91_200_000L);
        assertThat(ownStmt.path("approvedSettlementVnd").asLong()).isEqualTo(90_000_000L);
        assertThat(ownStmt.path("paidVnd").asLong()).isEqualTo(40_000_000L);

        JsonNode payables = expect("GET", "/api/internal/finance/supplier-payables?supplierKind=SERVICE_ACTIVITY&settlementStatus=FINALIZED",
                g.fin1(), null, 200);
        assertThat(payables.path("items").size()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void dateBasisValidationAndInclusiveDateBoundaries() throws Exception {
        LocalDate depDay = LocalDate.now(VN).plusDays(25);
        GoldenSeed g = seedGoldenCruise(depDay, "COMPLETED");
        verifyAllGoldenCosts(g);

        // Unsupported dateBasis -> 400 (never silent fallback!)
        assertThat(raw("GET", "/api/internal/finance/dashboard?dateBasis=BOGUS_BASIS", g.fin1(), null).statusCode()).isEqualTo(400);
        // Invalid range from > to -> 400
        assertThat(raw("GET", "/api/internal/finance/dashboard?from=" + depDay.plusDays(1) + "&to=" + depDay, g.fin1(), null).statusCode())
                .isEqualTo(400);
        // Inclusive single-day [depDay, depDay] MUST include cruise departing at 10:00 VN on depDay!
        JsonNode sameDay = expect("GET", "/api/internal/finance/dashboard?cruiseId=" + g.cruiseId()
                + "&from=" + depDay + "&to=" + depDay + "&dateBasis=PLANNED_DEPARTURE", g.fin1(), null, 200);
        assertThat(sameDay.path("confirmedBookings").asInt()).isEqualTo(1);
        assertThat(sameDay.path("realizedProfitVnd").asLong()).isEqualTo(47_800_000L);
        // PAYMENT_RECEIVED basis on today MUST include today's verified bank tx
        LocalDate today = LocalDate.now(VN);
        JsonNode payBasis = expect("GET", "/api/internal/finance/dashboard?cruiseId=" + g.cruiseId()
                + "&from=" + today + "&to=" + today + "&dateBasis=PAYMENT_RECEIVED", g.fin1(), null, 200);
        assertThat(payBasis.path("verifiedReceiptsVnd").asLong()).isEqualTo(204_000_000L);
    }

    @Test
    void actualCostLifecycleGuardsAndDraftRejection() throws Exception {
        GoldenSeed g = seedGoldenCruise(LocalDate.now(VN).plusDays(28), "DRAFT");
        UUID costId = g.costIds().getFirst();

        // C06-F11: Cannot submit actual cost on DRAFT cruise (409)
        assertThat(raw("POST", "/api/cruises/" + g.cruiseId() + "/costs/" + costId + "/submit-actual",
                g.ops(), Map.of("actualVnd", 10_000_000L, "evidenceRef", "DRAFT-INV")).statusCode()).isEqualTo(409);

        // Move to COMPLETED -> submit -> overwrite without revision rejected (409) -> overwrite with exact revision succeeds
        jdbc.update("UPDATE casms_core.cruise SET status = 'COMPLETED' WHERE id = ?", g.cruiseId());
        JsonNode sub1 = expect("POST", "/api/cruises/" + g.cruiseId() + "/costs/" + costId + "/submit-actual",
                g.ops(), Map.of("actualVnd", 11_000_000L, "evidenceRef", "INV-1"), 200);
        assertThat(raw("POST", "/api/cruises/" + g.cruiseId() + "/costs/" + costId + "/submit-actual",
                g.ops(), Map.of("actualVnd", 12_000_000L, "evidenceRef", "INV-2")).statusCode()).isEqualTo(409);
        JsonNode sub2 = expect("POST", "/api/cruises/" + g.cruiseId() + "/costs/" + costId + "/submit-actual",
                g.ops(), Map.of("actualVnd", 12_000_000L, "evidenceRef", "INV-2", "revision", sub1.path("revision").asLong()), 200);
        expect("POST", "/api/cruises/" + g.cruiseId() + "/costs/" + costId + "/verify",
                g.fin1(), Map.of("revision", sub2.path("revision").asLong()), 200);

        // V31 DB immutability guards on VERIFIED cruise_cost and append-only cruise_cost_history
        assertThatThrownBy(() -> jdbc.update("UPDATE casms_core.cruise_cost SET actual_vnd = 999 WHERE id = ?", costId))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM casms_core.cruise_cost_history WHERE cruise_cost_id = ?", costId))
                .isInstanceOf(Exception.class);
    }

    @Test
    void concurrentSettlementGenerationAndPaymentBounds() throws Exception {
        GoldenSeed g = seedGoldenCruise(LocalDate.now(VN).plusDays(32), "COMPLETED");
        verifyAllGoldenCosts(g);

        // 1. Two concurrent Finance Officers generating settlements on the same cruise -> zero duplicates!
        CountDownLatch genGate = new CountDownLatch(1);
        CompletableFuture<Integer> gen1 = CompletableFuture.supplyAsync(() -> {
            await(genGate);
            try { return raw("POST", "/api/internal/finance/cruises/" + g.cruiseId() + "/settlements/generate", g.fin1(), null).statusCode(); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
        CompletableFuture<Integer> gen2 = CompletableFuture.supplyAsync(() -> {
            await(genGate);
            try { return raw("POST", "/api/internal/finance/cruises/" + g.cruiseId() + "/settlements/generate", g.fin2(), null).statusCode(); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
        genGate.countDown();
        assertThat(List.of(gen1.join(), gen2.join())).containsOnly(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.supplier_settlement WHERE cruise_id = ?",
                Integer.class, g.cruiseId())).isEqualTo(2);

        // 2. Finalize crew settlement (20,000,000), then fire 2 concurrent 15,000,000 payments -> 1 wins (201), 1 fails (409)!
        UUID crewStlId = jdbc.queryForObject(
                "SELECT id FROM casms_core.supplier_settlement WHERE cruise_id = ? AND settlement_type = 'CREW_RENTAL'",
                UUID.class, g.cruiseId());
        long rev = jdbc.queryForObject("SELECT revision FROM casms_core.supplier_settlement WHERE id = ?", Long.class, crewStlId);
        expect("POST", "/api/internal/finance/settlements/" + crewStlId + "/finalize", g.fin1(),
                Map.of("revision", rev, "dueDate", LocalDate.now(VN).plusDays(15).toString()), 200);

        LocalDate today = LocalDate.now(VN);
        CountDownLatch payGate = new CountDownLatch(1);
        CompletableFuture<Integer> pA = CompletableFuture.supplyAsync(() -> {
            await(payGate);
            try {
                return raw("POST", "/api/internal/finance/settlements/" + crewStlId + "/payments", g.fin1(), Map.of(
                        "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 15_000_000L,
                        "paymentDate", today.toString(), "evidenceRef", "RACE-A")).statusCode();
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        CompletableFuture<Integer> pB = CompletableFuture.supplyAsync(() -> {
            await(payGate);
            try {
                return raw("POST", "/api/internal/finance/settlements/" + crewStlId + "/payments", g.fin2(), Map.of(
                        "clientPaymentId", UUID.randomUUID().toString(), "amountVnd", 15_000_000L,
                        "paymentDate", today.toString(), "evidenceRef", "RACE-B")).statusCode();
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        payGate.countDown();
        assertThat(List.of(pA.join(), pB.join())).containsExactlyInAnyOrder(201, 409);
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(amount_vnd), 0) FROM casms_core.supplier_settlement_payment WHERE settlement_id = ?",
                Long.class, crewStlId)).isEqualTo(15_000_000L);
    }

    private static void await(CountDownLatch latch) {
        try { latch.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
