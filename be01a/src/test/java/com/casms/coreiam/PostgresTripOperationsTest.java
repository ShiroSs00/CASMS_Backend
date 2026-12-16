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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
class PostgresTripOperationsTest {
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

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void golden60PassengerAcceptanceCaseUsageMetricsReversalAndSettlementHandoff() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        // 30 cabins * 2 pax = 60 eligible pax; commercial offering 300,000 VND @ 20% comm -> 18M gross, 3.6M comm, 14.4M payable
        var fx = setupTripFixture(30, 60, 300000L);
        var booker = identity("PASSENGER");

        // Verify missing STAFF_MANAGER does NOT hide or block public sale (sellable=true before booking!)
        var pubBeforeStaff = expect("GET", "/api/public/cruises/" + fx.cruiseId(), null, null, 200);
        assertThat(pubBeforeStaff.path("sellable").asBoolean()).isTrue();

        // Book all 30 cabins (60 pax) in 1 multi-room booking & confirm via SePay test fixture
        List<Map<String, Object>> roomReqs = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            roomReqs.add(Map.of("cruiseCabinId", fx.cabinIds().get(i).toString(),
                    "passengers", List.of(pax("Guest-" + i + "-A"), pax("Guest-" + i + "-B"))));
        }
        var booking = expect("POST", "/api/bookings", booker, Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "rooms", roomReqs), 201);
        String bookingId = booking.path("id").asText();
        long totalVnd = booking.path("totalAmountVnd").asLong();
        String payRef = booking.path("paymentReference").asText();

        long whId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", whId, "accountNumber", TEST_ACCT, "content", payRef,
                        "transferType", "in", "transferAmount", totalVnd,
                        "referenceCode", "FT-G60-" + whId, "currency", "VND"), 200);

        // Verify missing STAFF_MANAGER blocks departure readiness!
        passInspection(fx.cruiseId(), fx.sm());
        var rdMissingStaff = expect("GET", "/api/cruises/" + fx.cruiseId() + "/departure-readiness", fx.ops1(), null, 200);
        assertThat(rdMissingStaff.path("ready").asBoolean()).isFalse();
        assertThat(rdMissingStaff.path("blockers").toString()).contains("CRUISE_STAFF_MANAGER_MISSING");

        // Assign STAFF_MANAGER via OPS -> departure readiness becomes READY; STAFF_MANAGER cannot start cruise (403)
        expect("PUT", "/api/cruises/" + fx.cruiseId() + "/manager", fx.ops1(),
                Map.of("managerUserId", fx.staff().id().toString(), "assignmentType", "STAFF_MANAGER"), 200);
        clock.setFixed(Instant.parse("2027-07-10T02:05:00Z"));
        // Rotate POS device credential on departure day (old May-1 credential has expired -> 401!)
        String activeDeviceToken = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.deviceId() + "/credentials",
                fx.sm(), Map.of("ttlHours", 72), 201).path("deviceToken").asText();
        var detailBeforeStart = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops1(), null, 200);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.staff(),
                Map.of("revision", detailBeforeStart.path("revision").asLong(), "note", "Illegal Staff Start"), 403);
        var started = expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops1(),
                Map.of("revision", detailBeforeStart.path("revision").asLong(), "note", "Departing"), 200);
        assertThat(started.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(started.path("saleControl").asText()).isEqualTo("CLOSED");
        assertThat(started.path("actualDepartureAt").isNull()).isFalse();

        // BE06-B: Assigned STAFF_MANAGER records actual stop event; unassigned STAFF_MANAGER rejected (403)
        String firstStopId = detailBeforeStart.path("ports").get(0).path("id").asText();
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/stops/" + firstStopId + "/actual-events", fx.otherStaff(),
                Map.of("eventType", "ACTUAL_ARRIVAL", "actualAt", "2027-07-10T02:10:00Z", "operationalNote", "Unassigned"), 403);
        var actEv = expect("POST", "/api/cruises/" + fx.cruiseId() + "/stops/" + firstStopId + "/actual-events", fx.staff(),
                Map.of("eventType", "ACTUAL_ARRIVAL", "actualAt", "2027-07-10T02:10:00Z", "operationalNote", "Docked +10m"), 201);
        assertThat(actEv.path("deviatesFromPlan").asBoolean()).isTrue();
        assertThat(expect("GET", "/api/cruises/" + fx.cruiseId() + "/actual-itinerary", fx.staff(), null, 200).size()).isEqualTo(1);

        // R05: FINANCE_OFFICER gets masked passenger DOB (null), cannot check-in (403)
        var finBooking = expect("GET", "/api/bookings/" + bookingId, fx.finance(), null, 200);
        assertThat(finBooking.path("passengers").get(0).path("dateOfBirth").isNull()).isTrue();
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + finBooking.path("passengers").get(0).path("id").asText() + "/check-in",
                fx.finance(), Map.of("note", "Illegal"), 403);

        // Check-in by assigned STAFF_MANAGER & issue QR & record POS service usage for 54 of 60 passengers (9 qty each -> 486 total qty!)
        var confirmedBooking = expect("GET", "/api/bookings/" + bookingId, booker, null, 200);
        JsonNode paxList = confirmedBooking.path("passengers");
        assertThat(paxList.size()).isEqualTo(60);

        clock.setFixed(Instant.parse("2027-07-10T03:05:00Z"));
        String lastUsageId = null;
        for (int i = 0; i < 54; i++) {
            String pid = paxList.get(i).path("id").asText();
            expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + pid + "/check-in", fx.staff(), Map.of("note", "OK"), 201);
            var qr = expect("POST", "/api/bookings/" + bookingId + "/passengers/" + pid + "/qr", booker, null, 201);
            var usage = expectWithHeader("POST", "/api/pos/service-usage", null,
                    Map.of("X-Pos-Device-Token", activeDeviceToken),
                    Map.of("clientEventId", UUID.randomUUID().toString(),
                            "cruiseId", fx.cruiseId().toString(),
                            "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                            "qrToken", qr.path("qrToken").asText(),
                            "occurredAt", "2027-07-10T03:00:00Z",
                            "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 9))), 201);
            lastUsageId = usage.path("id").asText();
        }

        // Verify Golden Section XIII Usage & Financial Metrics via FINANCE_OFFICER (exact!)
        var metrics = expect("GET", "/api/cruises/" + fx.cruiseId() + "/usage-metrics", fx.finance(), null, 200);
        JsonNode commMetric = null;
        for (JsonNode m : metrics) {
            if (fx.commCruiseOfferingId().toString().equals(m.path("cruiseOfferingId").asText())) commMetric = m;
        }
        assertThat(commMetric).isNotNull();
        assertThat(commMetric.path("eligiblePassengers").asInt()).isEqualTo(60);
        assertThat(commMetric.path("distinctServedPassengers").asInt()).isEqualTo(54);
        assertThat(commMetric.path("utilizationPercent").decimalValue()).isEqualByComparingTo("90.00");
        assertThat(commMetric.path("totalProductQuantity").asLong()).isEqualTo(486L);
        assertThat(commMetric.path("avgQuantityPerServedPassenger").decimalValue()).isEqualByComparingTo("9.00");
        assertThat(commMetric.path("contractGrossVnd").asLong()).isEqualTo(18000000L);
        assertThat(commMetric.path("companyCommissionVnd").asLong()).isEqualTo(3600000L);
        assertThat(commMetric.path("supplierPayableVnd").asLong()).isEqualTo(14400000L);

        // Reverse 1 usage event -> served=53, qty=477, financial snapshot UNCHANGED!
        expectWithHeader("POST", "/api/pos/service-usage/" + lastUsageId + "/reverse", null,
                Map.of("X-Pos-Device-Token", activeDeviceToken),
                Map.of("clientReversalId", UUID.randomUUID().toString(), "reason", "Mis-scan"), 201);
        var afterRev = expect("GET", "/api/cruises/" + fx.cruiseId() + "/usage-metrics", fx.supplierA(), null, 200);
        assertThat(afterRev.size()).isEqualTo(1);
        assertThat(afterRev.get(0).path("distinctServedPassengers").asInt()).isEqualTo(53);
        assertThat(afterRev.get(0).path("totalProductQuantity").asLong()).isEqualTo(477L);
        assertThat(afterRev.get(0).path("supplierPayableVnd").asLong()).isEqualTo(14400000L);

        // Settlement handoff before actual costs -> actualCostsComplete=false, actualProfitVnd=null!
        var handoffIncomplete = expect("GET", "/api/cruises/" + fx.cruiseId() + "/settlement-handoff", fx.ops1(), null, 200);
        assertThat(handoffIncomplete.path("actualCostsComplete").asBoolean()).isFalse();
        assertThat(handoffIncomplete.path("actualTotalCostVnd").isNull()).isTrue();
        assertThat(handoffIncomplete.path("actualProfitVnd").isNull()).isTrue();

        // Populate all actual costs & complete cruise -> actualProfitVnd computed, settlementStatus=PENDING_BE07!
        var costIds = jdbc.queryForList("select id, estimated_vnd from casms_core.cruise_cost where cruise_id = ?", fx.cruiseId());
        for (var c : costIds) {
            expect("PUT", "/api/cruises/" + fx.cruiseId() + "/costs/" + c.get("id") + "/actual", fx.ops1(),
                    Map.of("actualVnd", ((Number) c.get("estimated_vnd")).longValue()), 200);
        }
        clock.setFixed(Instant.parse("2027-07-11T04:10:00Z"));
        var completed = expect("POST", "/api/cruises/" + fx.cruiseId() + "/complete", fx.ops1(),
                Map.of("revision", started.path("revision").asLong(), "note", "Voyage completed"), 200);
        assertThat(completed.path("status").asText()).isEqualTo("COMPLETED");

        var handoffDone = expect("GET", "/api/cruises/" + fx.cruiseId() + "/settlement-handoff", fx.finance(), null, 200);
        assertThat(handoffDone.path("actualCostsComplete").asBoolean()).isTrue();
        assertThat(handoffDone.path("actualTotalCostVnd").isNull()).isFalse();
        assertThat(handoffDone.path("actualProfitVnd").isNull()).isFalse();
        assertThat(handoffDone.path("settlementStatus").asText()).isEqualTo("PENDING_BE07");

        // R01: SQL guard forbids mutating immutable history fields or hard-deleting cruise_manager rows!
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.cruise_manager SET manager_user_id = ? WHERE cruise_id = ? AND assignment_type = 'STAFF_MANAGER'",
                fx.otherStaff().id(), fx.cruiseId()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM casms_core.cruise_manager WHERE cruise_id = ?", fx.cruiseId()))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void lifecycleGuardsDeviceSecurityAttendanceAndOfflineSync() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupTripFixture(2, 4, 300000L);
        var booker = identity("PASSENGER");

        // 1. Start blocked when T-3 inspection NOT ready (422)
        var d0 = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops1(), null, 200);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops1(),
                Map.of("revision", d0.path("revision").asLong(), "note", "too early"), 422);

        // Book 1 cabin (2 pax) & confirm payment
        var b = expect("POST", "/api/bookings", booker, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.cabinIds().get(0).toString(),
                        "passengers", List.of(pax("Alice"), pax("Bob"))))), 201);
        String bId = b.path("id").asText();
        long whId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", whId, "accountNumber", TEST_ACCT, "content", b.path("paymentReference").asText(),
                        "transferType", "in", "transferAmount", b.path("totalAmountVnd").asLong(),
                        "referenceCode", "FT-L-" + whId, "currency", "VND"), 200);

        // Pass T-3 inspection (template-aware!), assign STAFF_MANAGER & start cruise
        expect("PUT", "/api/cruises/" + fx.cruiseId() + "/manager", fx.ops1(),
                Map.of("managerUserId", fx.staff().id().toString(), "assignmentType", "STAFF_MANAGER"), 200);
        passInspection(fx.cruiseId(), fx.sm());
        clock.setFixed(Instant.parse("2027-07-10T02:05:00Z"));
        String activeToken = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.deviceId() + "/credentials",
                fx.sm(), Map.of("ttlHours", 72), 201).path("deviceToken").asText();
        var started = expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops1(),
                Map.of("revision", d0.path("revision").asLong(), "note", "Go"), 200);
        // Start twice blocked (409)
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops1(),
                Map.of("revision", started.path("revision").asLong(), "note", "again"), 409);

        var detail = expect("GET", "/api/bookings/" + bId, booker, null, 200);
        String p1 = detail.path("passengers").get(0).path("id").asText();
        String p2 = detail.path("passengers").get(1).path("id").asText();

        var qr1 = expect("POST", "/api/bookings/" + bId + "/passengers/" + p1 + "/qr", booker, null, 201);
        var qr2 = expect("POST", "/api/bookings/" + bId + "/passengers/" + p2 + "/qr", booker, null, 201);

        // 2. Expired May-1 device token rejected (401); Human JWT cannot impersonate POS device (403)!
        expectWithHeader("POST", "/api/pos/service-usage", null,
                Map.of("X-Pos-Device-Token", fx.deviceToken()),
                Map.of("clientEventId", UUID.randomUUID().toString(), "cruiseId", fx.cruiseId().toString(),
                        "cruiseOfferingId", fx.commCruiseOfferingId().toString(), "qrToken", qr1.path("qrToken").asText(),
                        "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))), 401);
        expectWithHeader("POST", "/api/pos/service-usage", fx.ops1(),
                Map.of("X-Pos-Device-Token", activeToken),
                Map.of("clientEventId", UUID.randomUUID().toString(), "cruiseId", fx.cruiseId().toString(),
                        "cruiseOfferingId", fx.commCruiseOfferingId().toString(), "qrToken", qr1.path("qrToken").asText(),
                        "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))), 403);

        // Unchecked-in passenger rejected (409)!
        expectWithHeader("POST", "/api/pos/service-usage", null,
                Map.of("X-Pos-Device-Token", activeToken),
                Map.of("clientEventId", UUID.randomUUID().toString(), "cruiseId", fx.cruiseId().toString(),
                        "cruiseOfferingId", fx.commCruiseOfferingId().toString(), "qrToken", qr1.path("qrToken").asText(),
                        "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))), 409);

        // Check-in p1 by assigned STAFF_MANAGER & verify duplicate check-in rejected (409); unassigned STAFF_MANAGER rejected (403)
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + p1 + "/check-in", fx.otherStaff(), Map.of(), 403);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + p1 + "/check-in", fx.staff(), Map.of(), 201);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + p1 + "/check-in", fx.staff(), Map.of(), 409);

        // 3. Activity attendance inside window (201), duplicate in same window (409), outside window (422)
        clock.setFixed(Instant.parse("2027-07-10T04:35:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/attendance", fx.asm(), Map.of(
                "clientEventId", UUID.randomUUID().toString(),
                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                "offeringWindowId", fx.windowId().toString(),
                "qrToken", qr1.path("qrToken").asText(),
                "occurredAt", "2027-07-10T04:30:00Z"), 201);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/attendance", fx.asm(), Map.of(
                "clientEventId", UUID.randomUUID().toString(),
                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                "offeringWindowId", fx.windowId().toString(),
                "qrToken", qr1.path("qrToken").asText(),
                "occurredAt", "2027-07-10T04:35:00Z"), 409);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/attendance", fx.asm(), Map.of(
                "clientEventId", UUID.randomUUID().toString(),
                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                "offeringWindowId", fx.windowId().toString(),
                "qrToken", qr1.path("qrToken").asText(),
                "occurredAt", "2027-07-10T23:00:00Z"), 422);

        // 4. Offline session (48h TTL covering 2-day voyage) & mixed batch sync (ACCEPTED + REJECTED + DUPLICATE + CONFLICT + NEEDS_REVIEW after complete!)
        var offSess = expectWithHeader("POST", "/api/offline/sessions", null,
                Map.of("X-Pos-Device-Token", activeToken),
                Map.of("cruiseId", fx.cruiseId().toString(), "ttlHours", 48), 201);
        String sessToken = offSess.path("sessionToken").asText();

        clock.setFixed(Instant.parse("2027-07-10T04:40:00Z"));
        UUID evOk = UUID.randomUUID();
        UUID evBad = UUID.randomUUID();
        var batch1 = expectWithHeader("POST", "/api/offline/sync-batch", null,
                Map.of("X-Pos-Device-Token", activeToken),
                Map.of("sessionToken", sessToken, "events", List.of(
                        Map.of("clientEventId", evOk.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-10T04:36:00Z",
                                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                                "qrToken", qr1.path("qrToken").asText(),
                                "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 2))),
                        Map.of("clientEventId", evBad.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-10T04:37:00Z",
                                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                                "qrToken", qr2.path("qrToken").asText(), // p2 NOT checked in -> REJECTED!
                                "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))))), 200);
        assertThat(batch1.path("accepted").asInt()).isEqualTo(1);
        assertThat(batch1.path("rejected").asInt()).isEqualTo(1);

        // Replay same evOk -> DUPLICATE; tamper same evOk -> REJECTED conflict!
        var batchDup = expectWithHeader("POST", "/api/offline/sync-batch", null,
                Map.of("X-Pos-Device-Token", activeToken),
                Map.of("sessionToken", sessToken, "events", List.of(
                        Map.of("clientEventId", evOk.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-10T04:36:00Z",
                                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                                "qrToken", qr1.path("qrToken").asText(),
                                "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 2))))), 200);
        assertThat(batchDup.path("duplicate").asInt()).isEqualTo(1);

        var batchConflict = expectWithHeader("POST", "/api/offline/sync-batch", null,
                Map.of("X-Pos-Device-Token", activeToken),
                Map.of("sessionToken", sessToken, "events", List.of(
                        Map.of("clientEventId", evOk.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-10T03:30:00Z",
                                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                                "qrToken", qr1.path("qrToken").asText(),
                                "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 99))))), 200);
        assertThat(batchConflict.path("rejected").asInt()).isEqualTo(1);

        // 5. Revoked QR rejected (401), SQL composite FK pos_placement_ref_key negative test!
        expect("POST", "/api/bookings/" + bId + "/passengers/" + p1 + "/qr/revoke", fx.ops1(), null, 204);
        expectWithHeader("POST", "/api/pos/service-usage", null,
                Map.of("X-Pos-Device-Token", activeToken),
                Map.of("clientEventId", UUID.randomUUID().toString(), "cruiseId", fx.cruiseId().toString(),
                        "cruiseOfferingId", fx.commCruiseOfferingId().toString(), "qrToken", qr1.path("qrToken").asText(),
                        "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))), 401);

        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.service_usage_event(
                client_event_id, cruise_id, booking_id, booking_passenger_id, entitlement_id,
                cruise_offering_id, device_id, pos_placement_id, ship_id, occurred_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
            """, UUID.randomUUID(), fx.cruiseId(), UUID.fromString(bId), UUID.fromString(p1),
                UUID.randomUUID(), fx.commCruiseOfferingId(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class);

        // R06: Human offline session for STAFF_MANAGER is revoked immediately upon reassignment (403)!
        String staffOffTok = expect("POST", "/api/offline/sessions", fx.staff(),
                Map.of("cruiseId", fx.cruiseId().toString(), "ttlHours", 24), 201).path("sessionToken").asText();
        expect("PUT", "/api/cruises/" + fx.cruiseId() + "/manager", fx.ops1(),
                Map.of("managerUserId", fx.otherStaff().id().toString(), "assignmentType", "STAFF_MANAGER"), 200);
        expect("POST", "/api/offline/sync-batch", fx.staff(), Map.of(
                "sessionToken", staffOffTok,
                "events", List.of(Map.of("clientEventId", UUID.randomUUID().toString(),
                        "eventType", "CHECK_IN", "occurredAt", "2027-07-10T03:50:00Z",
                        "bookingPassengerId", p2))), 403);

        // 6. CLEAN-07: Re-issue valid QR for p1 before completion -> valid in-voyage event uploaded after COMPLETED is ACCEPTED;
        //    event using revoked qr1 (revoked before occurrence) enters NEEDS_REVIEW!
        var qr1Fresh = expect("POST", "/api/bookings/" + bId + "/passengers/" + p1 + "/qr", booker, null, 201);
        clock.setFixed(Instant.parse("2027-07-11T04:10:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/complete", fx.ops1(),
                Map.of("revision", started.path("revision").asLong(), "note", "Done"), 200);
        var postVoyageSync = expectWithHeader("POST", "/api/offline/sync-batch", null,
                Map.of("X-Pos-Device-Token", activeToken),
                Map.of("sessionToken", sessToken, "events", List.of(
                        Map.of("clientEventId", UUID.randomUUID().toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-10T04:45:00Z",
                                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                                "qrToken", qr1Fresh.path("qrToken").asText(),
                                "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))),
                        Map.of("clientEventId", UUID.randomUUID().toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-10T04:46:00Z",
                                "cruiseOfferingId", fx.commCruiseOfferingId().toString(),
                                "qrToken", qr1.path("qrToken").asText(),
                                "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))))), 200);
        assertThat(postVoyageSync.path("accepted").asInt()).isEqualTo(1);
        assertThat(postVoyageSync.path("needsReview").asInt()).isEqualTo(1);
        var handoff = expect("GET", "/api/cruises/" + fx.cruiseId() + "/settlement-handoff", fx.ops1(), null, 200);
        assertThat(handoff.path("openOfflineReviewCount").asInt()).isEqualTo(1);
    }

    // --- Fixture Helper ---

    private record TripFixture(UUID cruiseId, String shipId, String deviceId, UUID packageId, UUID commCruiseOfferingId,
                               UUID windowId, UUID productId, List<UUID> cabinIds, String deviceToken,
                               Actor cm, Actor ops1, Actor ops2, Actor sm, Actor asm,
                               Actor staff, Actor otherStaff, Actor finance, Actor supplierA) {}

    private TripFixture setupTripFixture(int cabinCount, int maxPax, long offPrice) throws Exception {
        var cm = identity("CRUISE_MANAGER");
        var admin = identity("ADMIN", null);
        var ops1 = ops(FLEET);
        var ops2 = ops(FLEET);
        var sm = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");
        var staff = identity("STAFF_MANAGER");
        var otherStaff = identity("STAFF_MANAGER");
        var finance = identity("FINANCE_OFFICER");

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M6"), "name", "BE06 Vessel", "manifest", manifest()), 201);
        String verId = model.path("version").path("id").asText();
        String sCode = code("S6");
        String shipId = expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship BE06", "modelVersionId", verId,
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 80, "managerUserId", sm.id().toString(), "reason", "BE06"), 201).path("id").asText();

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        for (int i = 1; i <= cabinCount; i++) {
            expect("POST", "/api/ships/" + shipId + "/cabins", sm,
                    Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", String.format("C%03d", i)), 201);
        }

        // Provision POS device & place it in ROOM area + provision device credential!
        UUID areaId = jdbc.queryForObject(
                "select id from casms_core.ship_area where ship_id = ? limit 1", UUID.class, UUID.fromString(shipId));
        var dev = expect("POST", "/api/ships/" + shipId + "/pos-devices", sm, Map.of(
                "code", code("POS"), "serialNumber", code("SER"), "deviceType", "TERMINAL"), 201);
        String devId = dev.path("id").asText();
        expect("POST", "/api/ships/" + shipId + "/pos-devices/" + devId + "/placements", sm, Map.of(
                "shipAreaId", areaId.toString(), "revision", dev.path("revision").asLong()), 201);
        var cred = expect("POST", "/api/ships/" + shipId + "/pos-devices/" + devId + "/credentials", sm,
                Map.of("ttlHours", 720), 201);
        String deviceToken = cred.path("deviceToken").asText();

        Instant dep = Instant.parse("2027-07-10T02:00:00Z");
        Instant ret = Instant.parse("2027-07-11T04:00:00Z");
        Instant open = Instant.parse("2027-01-01T00:00:00Z");
        Instant close = Instant.parse("2027-06-15T00:00:00Z");

        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR6")), Map.entry("title", "BE06 Voyage"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", maxPax)), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("P6"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 2000000), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BE06 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC6"), "validFrom", vf.toString(), "validTo", vt.toString(),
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

        UUID svcSupA = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BE06 Dining','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", svcSupA);
        Actor supplierA = identity("SUPPLIER", svcSupA);

        var prod = expect("POST", "/api/supplier/me/products", supplierA, Map.of(
                "code", code("PRD"), "name", "Seafood Platter", "unit", "PORTION"), 201);
        UUID productId = UUID.fromString(prod.path("id").asText());

        var sc = expect("POST", "/api/suppliers/" + svcSupA + "/contracts", asm, Map.of(
                "code", code("SC6"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSupA + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);
        var off = expect("POST", "/api/supplier/me/offerings", supplierA, Map.of(
                "code", code("OF6"), "name", "Seafood Buffet", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 80, "durationMinutes", 90, "requiresReservation", true), 201);
        var offAct = expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate", supplierA, Map.of("revision", off.path("revision").asLong()), 200);
        var rate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supplierA, Map.of(
                "offeringId", offAct.path("id").asText(), "priceVnd", offPrice,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rate.path("id").asText() + "/approve", finance, Map.of("revision", rate.path("revision").asLong()), 200);

        var placement = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", offAct.path("id").asText(), "modelVersionId", verId, "shipAreaId", areaId.toString()), 201);
        var co = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", offAct.path("id").asText(), "placementId", placement.path("id").asText(),
                "rateId", rate.path("id").asText()), 201);
        UUID coId = UUID.fromString(co.path("id").asText());
        var win = expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", "2027-07-10T04:00:00Z", "endsAt", "2027-07-10T06:00:00Z", "capacity", 80), 201);

        var pkg = expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "BUFFET-PKG", "name", "Buffet Package", "cruiseOfferingIds", List.of(coId.toString())), 201);

        long revSub = expect("GET", "/api/cruises/" + cruiseId, cm, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2,
                Map.of("revision", submitted.path("revision").asLong(), "reason", "approved"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2,
                Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);

        var cabins = expect("GET", "/api/cruises/" + cruiseId + "/cabins", ops1, null, 200);
        List<UUID> cabIds = new ArrayList<>();
        for (JsonNode c : cabins) cabIds.add(UUID.fromString(c.path("id").asText()));
        return new TripFixture(cruiseId, shipId, devId, UUID.fromString(pkg.path("id").asText()), coId,
                UUID.fromString(win.path("id").asText()), productId, cabIds, deviceToken,
                cm, ops1, ops2, sm, asm, staff, otherStaff, finance, supplierA);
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

    private static Map<String, Object> pax(String name) {
        return Map.of("fullName", name, "dateOfBirth", "1995-05-15", "nationality", "VN");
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
        String username = "be06-" + id;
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
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(25));
        if (actor != null) b.header("Authorization", "Bearer " + actor.jwt());
        headers.forEach(b::header);
        if (headers.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        var resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("%s %s expected %d got %d: %s", method, path, expected, resp.statusCode(), resp.body()).isEqualTo(expected);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    }

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                "areas", List.of(Map.of("code", "ROOM", "deckCode", "D1", "name", "ROOM",
                        "areaType", "ACTIVITY_SPACE", "capacity", 80, "geometry", Map.of("worldMatrix", IDENTITY))));
    }
}
