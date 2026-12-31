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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresClean07OfflineOperationsTest {
    private static final String PASSWORD = "StrongPass!2027-C07";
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
    @Autowired PassengerNotificationTransport transport;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @BeforeEach
    void init() {
        transport.setTestMemoryMode(true);
        transport.clearCaptured();
    }

    @AfterEach
    void cleanup() {
        clock.reset();
        transport.clearCaptured();
        transport.setTestMemoryMode(false);
    }

    @Test
    void goldenLongVoyageSnapshotPostVoyageSyncClosurePassengerAndFinance() throws Exception {
        // 5-day (120h > 72h!) voyage: 2027-07-10 02:00Z -> 2027-07-15 02:00Z
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupFiveDayVoyageWithTwoPosDevices();

        // Book & confirm passenger A via SePay
        String phoneA = "097100" + String.format("%04d", Math.abs(UUID.randomUUID().hashCode()) % 10000);
        var regA = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", phoneA, "password", PASSWORD, "fullName", "Voyager C07",
                "dateOfBirth", "1990-01-10", "nationality", "VN", "personalEmail", "c07@example.test"), 201);
        Actor paxA = new Actor(UUID.fromString(regA.path("userId").asText()),
                expect("POST", "/api/auth/login", null, Map.of("username", phoneA, "password", PASSWORD), 200).path("accessToken").asText());

        var booking = expectWithHeader("POST", "/api/bookings", paxA, Map.of("Idempotency-Key", "c07-" + UUID.randomUUID()), Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "bookerContactEmail", "c07@example.test",
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin().toString(), "passengers", List.of(
                        Map.of("fullName", "Voyager C07", "dateOfBirth", "1990-01-10", "nationality", "VN", "contactPhone", phoneA))))), 201);
        UUID bookingId = UUID.fromString(booking.path("id").asText());
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null, Map.of("Authorization", "Apikey " + SEPAY_KEY), Map.of(
                "id", sepayId, "gateway", "MBBank", "transferType", "in", "transferAmount", booking.path("totalAmountVnd").asLong(),
                "content", "Pay " + booking.path("paymentReference").asText(), "accountNumber", TEST_ACCT,
                "transactionDate", "2027-05-01 12:10:00", "referenceCode", "FT-C07-" + sepayId, "currency", "VND"), 200);
        UUID paxRecordId = jdbc.queryForObject("SELECT id FROM casms_core.booking_passenger WHERE booking_id = ?", UUID.class, bookingId);

        // Start cruise, provision fresh departure POS tokens (720h), check in passenger, issue QR (expires returnAt + 12h = 2027-07-15T14:00:00Z)
        clock.setFixed(Instant.parse("2027-07-10T02:00:00Z"));
        String pos1Tok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        String pos2Tok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos2Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        long revClose = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops(), null, 200).path("revision").asLong();
        var closedSale = expect("POST", "/api/cruises/" + fx.cruiseId() + "/sale/close", fx.ops(),
                Map.of("revision", revClose, "reason", "close sale"), 200);
        jdbc.update("UPDATE casms_core.ship_inspection SET status = 'READY' WHERE cruise_id = ?", fx.cruiseId());
        var started = expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops(),
                Map.of("revision", closedSale.path("revision").asLong(), "note", "depart"), 200);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + paxRecordId + "/check-in", fx.staff(), Map.of("note", "boarded"), 201);
        String qrToken = expect("POST", "/api/bookings/" + bookingId + "/passengers/" + paxRecordId + "/qr", paxA, null, 201)
                .path("qrToken").asText();

        // A. Offline preparation for 5-day voyage (> 72h TTL: 140 hours!)
        assertThat(sendRaw("POST", "/api/offline/sessions", paxA, Map.of(), Map.of("cruiseId", fx.cruiseId().toString())).statusCode())
                .isEqualTo(403);
        var sess1 = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("cruiseId", fx.cruiseId().toString(), "ttlHours", 140), 201);
        String sess1Token = sess1.path("sessionToken").asText();
        UUID snap1Id = UUID.fromString(sess1.path("snapshotId").asText());
        assertThat(sess1.path("snapshotVersion").asLong()).isEqualTo(1L);

        // Retrieve signed immutable operational snapshot (verify zero plaintext QR / password / cost leakage!)
        var snapResp = sendRaw("GET", "/api/offline/snapshots/current", null,
                Map.of("X-Pos-Device-Token", pos1Tok, "X-Offline-Session-Token", sess1Token), null);
        assertThat(snapResp.statusCode()).isEqualTo(200);
        assertThat(snapResp.body()).doesNotContain(qrToken);
        assertThat(snapResp.body()).doesNotContain(PASSWORD);
        JsonNode snapJson = json.readTree(snapResp.body());
        assertThat(snapJson.path("snapshotId").asText()).isEqualTo(snap1Id.toString());
        assertThat(snapJson.path("serverSignature").asText()).hasSize(88);
        assertThat(snapJson.path("payloadJson").path("passengers").size()).isEqualTo(1);
        // Verify immutability trigger on offline_operational_snapshot
        assertThatThrownBy(() -> jdbc.update("UPDATE casms_core.offline_operational_snapshot SET snapshot_version = 99 WHERE id = ?", snap1Id))
                .isInstanceOf(Exception.class);

        // Prepare POS2 as a second expected source (will produce zero events -> must explicitly acknowledge!)
        var sess2 = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", pos2Tok),
                Map.of("cruiseId", fx.cruiseId().toString(), "ttlHours", 140), 201);
        String sess2Token = sess2.path("sessionToken").asText();

        // Passenger workspace during IN_PROGRESS shows IN_PROGRESS_SYNC_INCOMPLETE
        var detailInProg = expect("GET", "/api/passenger/me/trips/" + bookingId, paxA, null, 200);
        assertThat(detailInProg.path("usageHistory").path("syncCompleteness").asText()).isEqualTo("IN_PROGRESS_SYNC_INCOMPLETE");

        // Complete cruise at day 5 (2027-07-15T02:00:00Z)
        clock.setFixed(Instant.parse("2027-07-15T02:00:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/complete", fx.ops(),
                Map.of("revision", started.path("revision").asLong(), "note", "returned"), 200);

        // B & D. Reconnect 2 days AFTER completion (2027-07-17T02:00:00Z):
        // QR is EXPIRED at upload time (expired 2027-07-15T14:00:00Z), yet valid at occurrence (2027-07-12T10:00:00Z)!
        clock.setFixed(Instant.parse("2027-07-17T02:00:00Z"));
        UUID validEvId = UUID.randomUUID();
        UUID outOfWinEvId = UUID.randomUUID();
        UUID badQtyEvId = UUID.randomUUID();
        var batch = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Token, "events", List.of(
                        Map.of("clientEventId", validEvId.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-12T10:00:00Z", "cruiseOfferingId", fx.onboardCoId().toString(),
                                "qrToken", qrToken, "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))),
                        Map.of("clientEventId", outOfWinEvId.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-15T06:00:00Z", "cruiseOfferingId", fx.onboardCoId().toString(),
                                "qrToken", qrToken, "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))),
                        Map.of("clientEventId", badQtyEvId.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-07-12T11:00:00Z", "cruiseOfferingId", fx.onboardCoId().toString(),
                                "qrToken", qrToken, "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", -3))))), 200);
        assertThat(batch.path("accepted").asInt()).isEqualTo(1);
        assertThat(batch.path("needsReview").asInt()).isEqualTo(1);
        assertThat(batch.path("rejected").asInt()).isEqualTo(1);

        // F. Passenger workspace reflects newly accepted usage & honest UNDER_RECONCILIATION completeness
        var detailRecon = expect("GET", "/api/passenger/me/trips/" + bookingId, paxA, null, 200);
        assertThat(detailRecon.path("usageHistory").path("validUsageCount").asInt()).isEqualTo(1);
        assertThat(detailRecon.path("usageHistory").path("syncCompleteness").asText()).isEqualTo("UNDER_RECONCILIATION");

        // E & G. Sync closure & finance settlement MUST be blocked before review resolution & source reconciliation!
        var statusBefore = expect("GET", "/api/cruises/" + fx.cruiseId() + "/sync-status", fx.ops(), null, 200);
        assertThat(statusBefore.path("syncStatus").asText()).isEqualTo("REVIEW_REQUIRED");
        assertThat(statusBefore.path("eligibleToClose").asBoolean()).isFalse();
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close", fx.ops(), Map.of(), Map.of("note", "too early")).statusCode())
                .isEqualTo(409);

        var finReadyBefore = expect("GET", "/api/internal/finance/cruises/" + fx.cruiseId() + "/settlement-readiness", fx.finance(), null, 200);
        assertThat(finReadyBefore.path("ready").asBoolean()).isFalse();
        assertThat(finReadyBefore.path("blockingIssues").toString()).contains("VOYAGE_SYNC_NOT_CLOSED", "MISSING_EXPECTED_OFFLINE_SOURCES", "OPEN_OFFLINE_REVIEWS");

        // ASM lists & resolves the NEEDS_REVIEW item (verifying zero raw QR token in review response!)
        var reviewsResp = sendRaw("GET", "/api/cruises/" + fx.cruiseId() + "/offline-reviews", fx.asm(), Map.of(), null);
        assertThat(reviewsResp.statusCode()).isEqualTo(200);
        assertThat(reviewsResp.body()).doesNotContain(qrToken);
        UUID reviewId = UUID.fromString(json.readTree(reviewsResp.body()).get(0).path("reviewId").asText());
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/offline-reviews/" + reviewId + "/resolve", fx.asm(),
                Map.of("action", "REJECT_CLOSE", "note", "Timestamp after disembarkation"), 200);

        // POS1 manifest with missing event rejected (409)
        assertThat(sendRaw("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Token, "declaredEventCount", 1, "declaredEventIds", List.of(UUID.randomUUID().toString()))).statusCode())
                .isEqualTo(409);

        // POS1 acknowledges exact manifest (idempotent on duplicate)
        var ack1 = expectWithHeader("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Token, "declaredEventCount", 3,
                        "declaredEventIds", List.of(validEvId.toString(), outOfWinEvId.toString(), badQtyEvId.toString())), 200);
        assertThat(ack1.path("sourceStatus").asText()).isEqualTo("RECONCILED");
        // Still blocked because POS2 hasn't acknowledged zero-event manifest!
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close", fx.ops(), Map.of(), Map.of("note", "pos2 missing")).statusCode())
                .isEqualTo(409);

        // POS2 submits valid zero-event acknowledgment -> READY_TO_CLOSE
        var ack2 = expectWithHeader("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", pos2Tok),
                Map.of("sessionToken", sess2Token, "declaredEventCount", 0, "declaredEventIds", List.of()), 200);
        assertThat(ack2.path("cruiseSyncStatus").asText()).isEqualTo("READY_TO_CLOSE");

        // OPS closes voyage data synchronization -> CLOSED!
        var closedSync = expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close", fx.ops(), Map.of("note", "All POS reconciled"), 200);
        assertThat(closedSync.path("syncStatus").asText()).isEqualTo("CLOSED");

        // Uploads after CLOSED are strictly rejected (409)
        assertThat(sendRaw("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Token, "events", List.of())).statusCode()).isEqualTo(409);

        // F. Passenger workspace now shows SYNCHRONIZED_AND_CLOSED!
        var detailClosed = expect("GET", "/api/passenger/me/trips/" + bookingId, paxA, null, 200);
        assertThat(detailClosed.path("usageHistory").path("syncCompleteness").asText()).isEqualTo("SYNCHRONIZED_AND_CLOSED");

        // E. Audited reopen BEFORE finance finalization succeeds, then close again
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/reopen", fx.ops(), Map.of("reason", "Pre-finance audit check"), 200);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close", fx.ops(), Map.of("note", "Re-closed after check"), 200);

        // G. Verify mandatory actual costs -> settlement-readiness PASS -> generate -> finalize -> reopen BLOCKED (409)!
        submitAndVerifyAllMandatoryCosts(fx);
        var finReadyAfter = expect("GET", "/api/internal/finance/cruises/" + fx.cruiseId() + "/settlement-readiness", fx.finance(), null, 200);
        assertThat(finReadyAfter.path("ready").asBoolean()).isTrue();
        var settlements = expect("POST", "/api/internal/finance/cruises/" + fx.cruiseId() + "/settlements/generate", fx.finance(), null, 201);
        assertThat(settlements.size()).isGreaterThanOrEqualTo(1);
        UUID stlId = UUID.fromString(settlements.get(0).path("id").asText());
        long stlRev = settlements.get(0).path("revision").asLong();
        expect("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", fx.finance(),
                Map.of("revision", stlRev, "dueDate", clock.instant().atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate().plusDays(15).toString()), 200);
        // Reopen after finance finalization MUST be rejected (409)
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/reopen", fx.ops(), Map.of(),
                Map.of("reason", "Cannot mutate finalized")).statusCode()).isEqualTo(409);
    }

    @Test
    void idempotencyCrossDeviceOnlineReplayActionRbacAndSourceDiagnostics() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupFiveDayVoyageWithTwoPosDevices();

        String phoneA = "097200" + String.format("%04d", Math.abs(UUID.randomUUID().hashCode()) % 10000);
        var regA = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", phoneA, "password", PASSWORD, "fullName", "Replay Guest",
                "dateOfBirth", "1991-02-20", "nationality", "VN", "personalEmail", "c07r@example.test"), 201);
        Actor paxA = new Actor(UUID.fromString(regA.path("userId").asText()),
                expect("POST", "/api/auth/login", null, Map.of("username", phoneA, "password", PASSWORD), 200).path("accessToken").asText());

        var booking = expectWithHeader("POST", "/api/bookings", paxA, Map.of("Idempotency-Key", "c07r-" + UUID.randomUUID()), Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "bookerContactEmail", "c07r@example.test",
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin().toString(), "passengers", List.of(
                        Map.of("fullName", "Replay Guest", "dateOfBirth", "1991-02-20", "nationality", "VN", "contactPhone", phoneA))))), 201);
        UUID bookingId = UUID.fromString(booking.path("id").asText());
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null, Map.of("Authorization", "Apikey " + SEPAY_KEY), Map.of(
                "id", sepayId, "gateway", "MBBank", "transferType", "in", "transferAmount", booking.path("totalAmountVnd").asLong(),
                "content", "Pay " + booking.path("paymentReference").asText(), "accountNumber", TEST_ACCT,
                "transactionDate", "2027-05-01 12:15:00", "referenceCode", "FT-C07R-" + sepayId, "currency", "VND"), 200);
        UUID paxRecordId = jdbc.queryForObject("SELECT id FROM casms_core.booking_passenger WHERE booking_id = ?", UUID.class, bookingId);

        clock.setFixed(Instant.parse("2027-07-10T02:00:00Z"));
        String pos1Tok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        String pos2Tok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos2Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        long revClose = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops(), null, 200).path("revision").asLong();
        var closedSale = expect("POST", "/api/cruises/" + fx.cruiseId() + "/sale/close", fx.ops(),
                Map.of("revision", revClose, "reason", "close"), 200);
        jdbc.update("UPDATE casms_core.ship_inspection SET status = 'READY' WHERE cruise_id = ?", fx.cruiseId());
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops(),
                Map.of("revision", closedSale.path("revision").asLong(), "note", "depart"), 200);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + paxRecordId + "/check-in", fx.staff(), Map.of("note", "ok"), 201);
        String qrToken = expect("POST", "/api/bookings/" + bookingId + "/passengers/" + paxRecordId + "/qr", paxA, null, 201)
                .path("qrToken").asText();

        String sess1Tok = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("cruiseId", fx.cruiseId().toString()), 201).path("sessionToken").asText();
        String sess2Tok = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", pos2Tok),
                Map.of("cruiseId", fx.cruiseId().toString()), 201).path("sessionToken").asText();

        // 1. Online usage -> cross-device online replay rejected (403) + offline replay from POS1 is DUPLICATE (zero duplicate rows!)
        clock.setFixed(Instant.parse("2027-07-11T10:00:00Z"));
        UUID onlineEvId = UUID.randomUUID();
        var onlineUse = expectWithHeader("POST", "/api/pos/service-usage", null, Map.of("X-Pos-Device-Token", pos1Tok), Map.of(
                "clientEventId", onlineEvId.toString(), "cruiseId", fx.cruiseId().toString(),
                "cruiseOfferingId", fx.onboardCoId().toString(), "qrToken", qrToken,
                "occurredAt", "2027-07-11T10:00:00Z",
                "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))), 201);
        // Cross-device online replay -> 403!
        assertThat(sendRaw("POST", "/api/pos/service-usage", null, Map.of("X-Pos-Device-Token", pos2Tok), Map.of(
                "clientEventId", onlineEvId.toString(), "cruiseId", fx.cruiseId().toString(),
                "cruiseOfferingId", fx.onboardCoId().toString(), "qrToken", qrToken,
                "occurredAt", "2027-07-11T10:00:00Z",
                "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1)))).statusCode()).isEqualTo(403);
        // Online-to-offline replay by POS1 -> DUPLICATE with originalOutcome ACCEPTED!
        var replayOnline = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "events", List.of(Map.of(
                        "clientEventId", onlineEvId.toString(), "eventType", "SERVICE_USAGE",
                        "occurredAt", "2027-07-11T10:00:00Z", "cruiseOfferingId", fx.onboardCoId().toString(),
                        "qrToken", qrToken, "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))))), 200);
        assertThat(replayOnline.path("duplicate").asInt()).isEqualTo(1);
        assertThat(replayOnline.path("results").get(0).path("originalOutcome").asText()).isEqualTo("ACCEPTED");
        assertThat(replayOnline.path("results").get(0).path("createdId").asText()).isEqualTo(onlineUse.path("id").asText());

        // 2. Concurrent identical offline uploads -> exactly 1 committed service_usage_event!
        clock.setFixed(Instant.parse("2027-07-11T11:05:00Z"));
        UUID concEvId = UUID.randomUUID();
        Map<String, Object> concBody = Map.of("sessionToken", sess1Tok, "events", List.of(Map.of(
                "clientEventId", concEvId.toString(), "eventType", "SERVICE_USAGE",
                "occurredAt", "2027-07-11T11:00:00Z", "cruiseOfferingId", fx.onboardCoId().toString(),
                "qrToken", qrToken, "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1)))));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var f1 = CompletableFuture.supplyAsync(() -> sendRaw("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok), concBody), pool);
            var f2 = CompletableFuture.supplyAsync(() -> sendRaw("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok), concBody), pool);
            assertThat(f1.get().statusCode()).isEqualTo(200);
            assertThat(f2.get().statusCode()).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.service_usage_event WHERE client_event_id = ?", Long.class, concEvId))
                .isEqualTo(1L);

        // 3. Altered payload retry -> REJECTED (IDEMPOTENCY_PAYLOAD_CONFLICT); Cross-device replay -> REJECTED (CROSS_SOURCE_REPLAY_REJECTED)!
        var conflictRetry = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "events", List.of(Map.of(
                        "clientEventId", concEvId.toString(), "eventType", "SERVICE_USAGE",
                        "occurredAt", "2027-07-11T11:00:00Z", "cruiseOfferingId", fx.onboardCoId().toString(),
                        "qrToken", qrToken, "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 2))))), 200);
        assertThat(conflictRetry.path("results").get(0).path("reasonCode").asText()).isEqualTo("IDEMPOTENCY_PAYLOAD_CONFLICT");

        var crossDevRetry = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos2Tok),
                Map.of("sessionToken", sess2Tok, "events", List.of(Map.of(
                        "clientEventId", concEvId.toString(), "eventType", "SERVICE_USAGE",
                        "occurredAt", "2027-07-11T11:00:00Z", "cruiseOfferingId", fx.onboardCoId().toString(),
                        "qrToken", qrToken, "items", List.of(Map.of("productId", fx.productId().toString(), "quantity", 1))))), 200);
        assertThat(crossDevRetry.path("results").get(0).path("reasonCode").asText()).isEqualTo("CROSS_SOURCE_REPLAY_REJECTED");

        // 4. Action-specific RBAC (C07-F09): ASM offline session cannot execute CHECK_IN!
        String asmSessTok = expect("POST", "/api/offline/sessions", fx.asm(),
                Map.of("cruiseId", fx.cruiseId().toString()), 201).path("sessionToken").asText();
        var asmCheckIn = expect("POST", "/api/offline/sync-batch", fx.asm(), Map.of(
                "sessionToken", asmSessTok, "events", List.of(Map.of(
                        "clientEventId", UUID.randomUUID().toString(), "eventType", "CHECK_IN",
                        "occurredAt", "2027-07-11T12:00:00Z", "bookingPassengerId", paxRecordId.toString()))), 200);
        assertThat(asmCheckIn.path("results").get(0).path("reasonCode").asText()).isEqualTo("UNAUTHORIZED_EVENT_TYPE");

        // 5. Missing/damaged POS diagnostic by SHIP_MANAGER does NOT mark RECONCILED!
        var syncSt = expect("GET", "/api/cruises/" + fx.cruiseId() + "/sync-status", fx.sm(), null, 200);
        UUID pos2SourceId = UUID.fromString(syncSt.path("sources").get(1).path("sourceId").asText());
        var diag = expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/sources/" + pos2SourceId + "/diagnostic", fx.sm(),
                Map.of("note", "POS2 water damage reported"), 200);
        assertThat(diag.path("sourceStatus").asText()).isEqualTo("MISSING_DIAGNOSTIC");
    }

    // ---- Fixture Builder ----

    private record VoyageFixture(
            UUID cruiseId, UUID packageId, UUID stdCabin, UUID shipId,
            UUID onboardCoId, UUID productId, UUID pos1Id, UUID pos2Id,
            Actor ops, Actor sm, Actor asm, Actor staff, Actor finance) {}

    private VoyageFixture setupFiveDayVoyageWithTwoPosDevices() throws Exception {
        Actor admin = identity("ADMIN");
        Actor ops1 = ops(FLEET);
        Actor ops2 = ops(FLEET);
        Actor sm = identity("SHIP_MANAGER");
        Actor cm = identity("CRUISE_MANAGER");
        Actor asm = identity("ACTIVITY_SERVICE_MANAGER");
        Actor staff = identity("STAFF_MANAGER");
        Actor finance = identity("FINANCE_OFFICER");

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M07"), "name", "C07 Vessel", "manifest", manifest()), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String sCode = code("S07");
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship C07", "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "C07"), 201).path("id").asText());

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "C101"), 201);

        UUID areaId = jdbc.queryForObject("""
                SELECT sa.id FROM casms_core.ship_area sa
                JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                WHERE sa.ship_id = ? AND ma.code = 'LOUNGE'
                """, UUID.class, shipId);

        // Register 2 POS devices & place both in LOUNGE (credentials provisioned at departure time!)
        UUID pos1Id = registerAndPlacePos(sm, shipId, areaId, "POS1");
        UUID pos2Id = registerAndPlacePos(sm, shipId, areaId, "POS2");

        Instant dep = Instant.parse("2027-07-10T02:00:00Z");
        Instant ret = Instant.parse("2027-07-15T02:00:00Z");
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("C07")), Map.entry("title", "Clean-07 5-Day Voyage"), Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", "2027-01-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-06-20T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 2)), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("P07"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 3000000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops2, Map.of("managerUserId", staff.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1), vt = LocalDate.of(2028, 12, 31), signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('C07 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC07"), "validFrom", vf.toString(), "validTo", vt.toString(),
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
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of("teamRole", "SHIP_CREW", "supplierTeamId", t1.path("id").asText(), "contractId", cc.path("id").asText()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of("teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", t2.path("id").asText(), "contractId", cc.path("id").asText()), 200);

        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('C07 Svc','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_SERVICE')", svcSup);
        Actor supActor = identity("SUPPLIER", svcSup);
        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SC07"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);
        var off = expect("POST", "/api/supplier/me/offerings", supActor, Map.of(
                "code", code("BUF"), "name", "Ocean Buffet", "kind", "SERVICE", "locationType", "ONBOARD",
                "capacity", 20, "durationMinutes", 90, "requiresReservation", false), 201);
        var offAct = expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate",
                supActor, Map.of("revision", off.path("revision").asLong()), 200);
        UUID offId = UUID.fromString(offAct.path("id").asText());
        var rate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supActor, Map.of(
                "offeringId", offId.toString(), "priceVnd", 1500000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rate.path("id").asText() + "/approve", finance, Map.of("revision", rate.path("revision").asLong()), 200);

        var prod = expect("POST", "/api/supplier/me/products", supActor, Map.of("code", code("PRD"), "name", "Seafood Plate", "unit", "PORTION"), 201);
        UUID prodId = UUID.fromString(prod.path("id").asText());
        var menu = expect("POST", "/api/supplier/me/menus", supActor, Map.of(
                "offeringId", offId.toString(), "name", "Buffet Menu", "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        UUID menuId = UUID.fromString(menu.path("id").asText());
        var mItems = expect("PUT", "/api/supplier/me/menus/" + menuId + "/items", supActor, Map.of(
                "revision", menu.path("revision").asLong(),
                "items", List.of(Map.of("productId", prodId.toString(), "displayName", "Seafood Plate",
                        "portionDescription", "1 plate", "sortOrder", 1, "enabled", true))), 200);
        expect("POST", "/api/supplier/me/menus/" + menuId + "/publish", supActor, Map.of("revision", mItems.path("revision").asLong()), 200);

        var pl = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", offId.toString(), "modelVersionId", verId.toString(),
                "shipAreaId", areaId.toString(), "operatingConditions", "Dining"), 201);
        var co = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", offId.toString(), "rateId", rate.path("id").asText(),
                "placementId", pl.path("id").asText(), "menuId", menuId.toString()), 201);
        UUID coId = UUID.fromString(co.path("id").asText());
        var pkg = expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "C07-PKG", "name", "All Inclusive", "cruiseOfferingIds", List.of(coId.toString())), 201);

        // Add mandatory FUEL operating cost (SHIP_CREW_RENTAL, HOUSEKEEPING_RENTAL, SHIP_PORT_FEE are auto-derived)
        expect("POST", "/api/cruises/" + cruiseId + "/costs", cm, Map.of(
                "costGroup", "OPERATION", "costType", "FUEL", "description", "Fuel est", "estimatedVnd", 1000000L), 201);

        long revSub = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2, Map.of("revision", submitted.path("revision").asLong(), "reason", "ok"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2, Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);

        UUID stdCab = jdbc.queryForObject("SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_code = 'C101'", UUID.class, cruiseId);
        return new VoyageFixture(cruiseId, UUID.fromString(pkg.path("id").asText()), stdCab, shipId,
                coId, prodId, pos1Id, pos2Id, ops2, sm, asm, staff, finance);
    }

    private UUID registerAndPlacePos(Actor sm, UUID shipId, UUID areaId, String prefix) throws Exception {
        var dev = expect("POST", "/api/ships/" + shipId + "/pos-devices", sm, Map.of(
                "code", code(prefix), "serialNumber", code("SN"), "deviceType", "HANDHELD", "deviceModel", "C07-POS"), 201);
        UUID devId = UUID.fromString(dev.path("id").asText());
        expect("POST", "/api/ships/" + shipId + "/pos-devices/" + devId + "/placements", sm, Map.of(
                "shipAreaId", areaId.toString(), "revision", dev.path("revision").asLong()), 201);
        return devId;
    }

    private void submitAndVerifyAllMandatoryCosts(VoyageFixture fx) throws Exception {
        var costs = jdbc.queryForList("SELECT id, estimated_vnd, revision FROM casms_core.cruise_cost WHERE cruise_id = ?", fx.cruiseId());
        for (var c : costs) {
            UUID costId = (UUID) c.get("id");
            long est = ((Number) c.get("estimated_vnd")).longValue();
            long rev = ((Number) c.get("revision")).longValue();
            var submitted = expect("POST", "/api/cruises/" + fx.cruiseId() + "/costs/" + costId + "/submit-actual", fx.ops(),
                    Map.of("actualVnd", est, "evidenceRef", "INV-C07-" + costId.toString().substring(0, 6), "revision", rev), 200);
            expect("POST", "/api/cruises/" + fx.cruiseId() + "/costs/" + costId + "/verify", fx.finance(),
                    Map.of("revision", submitted.path("revision").asLong(), "note", "Verified"), 200);
        }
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
        String username = "c07-" + id;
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
                "decks", List.of(Map.of("code", "D1", "name", "Main Deck", "ordinal", 1)),
                "areas", List.of(Map.of("code", "LOUNGE", "deckCode", "D1", "name", "Ocean Lounge",
                        "areaType", "SERVICE", "capacity", 40, "geometry", Map.of("worldMatrix", IDENTITY))));
    }
}
