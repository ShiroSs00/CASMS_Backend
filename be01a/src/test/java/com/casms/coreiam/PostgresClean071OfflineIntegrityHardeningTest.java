package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CLEAN-07.1 R09 — Independent Regression & Acceptance Suite (Groups A–G).
 * Verifies every remediation target (R01–R08) end-to-end against disposable PostgreSQL 17.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresClean071OfflineIntegrityHardeningTest {
    private static final String PASSWORD = "StrongPass!2027-C71";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager transactions;
    @Autowired BookingClock clock;

    @AfterEach
    void resetClock() { clock.reset(); }

    // =========================================================================
    // GROUP A, B, F, G: Expected Sources, Bidirectional Manifest, Immutability & Ed25519 Snapshot
    // =========================================================================
    @Test
    void groupABFG_expectedSourcesBidirectionalManifestImmutabilityAndEd25519Snapshot() throws Exception {
        // --- A1: Completed voyage with NO sync_state row -> Finance & close blocked! ---
        VoyageFixture zeroFx = seedVoyage(false, false);
        clock.setFixed(Instant.parse("2027-08-01T02:00:00Z"));
        long zRev = expect("GET", "/api/cruises/" + zeroFx.cruiseId(), zeroFx.ops(), null, 200).path("revision").asLong();
        var zStarted = expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/start", zeroFx.ops(),
                Map.of("revision", zRev, "note", "start zero"), 200);
        clock.setFixed(Instant.parse("2027-08-03T06:00:00Z"));
        expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/complete", zeroFx.ops(),
                Map.of("revision", zStarted.path("revision").asLong(), "note", "done zero"), 200);
        // Simulate a legacy/corrupted missing sync_state row via DDL
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        ddl.update("DELETE FROM casms_core.cruise_sync_state WHERE cruise_id = ?", zeroFx.cruiseId());

        var readyMissing = expect("GET", "/api/internal/finance/cruises/" + zeroFx.cruiseId() + "/settlement-readiness",
                zeroFx.finance(), null, 200);
        assertThat(readyMissing.path("ready").asBoolean()).isFalse();
        assertThat(readyMissing.path("blockingIssues").toString()).contains("MISSING_SYNC_STATE");
        assertThat(sendRaw("POST", "/api/cruises/" + zeroFx.cruiseId() + "/sync/close", zeroFx.ops(), Map.of(),
                Map.of("note", "should fail")).statusCode()).isEqualTo(409);

        // --- A2: Explicitly verified zero-source voyage -> can close cleanly! ---
        var confirmedZero = expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/sync/confirm-zero-sources",
                zeroFx.ops(), Map.of("note", "Verified no POS assigned to this charter"), 200);
        assertThat(confirmedZero.path("sourceInventoryStatus").asText()).isEqualTo("VERIFIED_ZERO_SOURCES");
        var closedZero = expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/sync/close",
                zeroFx.ops(), Map.of("note", "Closed zero-source voyage"), 200);
        assertThat(closedZero.path("syncStatus").asText()).isEqualTo("CLOSED");
        // R06: Closing an already CLOSED voyage is idempotent and preserves original closureNote!
        var recloseZero = expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/sync/close",
                zeroFx.ops(), Map.of("note", "MUST NOT OVERWRITE"), 200);
        assertThat(recloseZero.path("closureNote").asText()).isEqualTo("Closed zero-source voyage");

        // --- A3, B, F, G: Voyage WITH frozen expected POS source (POS2 never requests session initially!) ---
        VoyageFixture fx = seedVoyage(true, true);
        var pax = createPaidCheckedInPassenger(fx, "Nguyen Van An", "0908111222");

        // Provision POS1 & POS2 credentials BEFORE departure
        clock.setFixed(Instant.parse("2027-08-10T02:00:00Z"));
        String pos1Tok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        String pos2Tok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos2Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();

        long rev = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops(), null, 200).path("revision").asLong();
        var started = expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops(),
                Map.of("revision", rev, "note", "depart"), 200);

        // Verify startCruise froze BOTH POS1 and POS2 as PREPARATION_FROZEN expected sources!
        var statusAtStart = expect("GET", "/api/cruises/" + fx.cruiseId() + "/sync-status", fx.ops(), null, 200);
        assertThat(statusAtStart.path("expectedSourceCount").asInt()).isEqualTo(2);
        assertThat(statusAtStart.path("sources").toString()).contains("PREPARATION_FROZEN");

        // Only POS1 opens a session; POS2 NEVER opens a session yet!
        var sess1 = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("cruiseId", fx.cruiseId().toString()), 201);
        String sess1Tok = sess1.path("sessionToken").asText();
        UUID snap1Id = UUID.fromString(sess1.path("snapshotId").asText());

        // --- G: Snapshot integrity, Ed25519 client-side verification, header-only token, zero PII ---
        // Query param ?sessionToken= MUST be rejected (400)!
        assertThat(sendRaw("GET", "/api/offline/snapshots/current?sessionToken=" + sess1Tok, null,
                Map.of("X-Pos-Device-Token", pos1Tok), null).statusCode()).isEqualTo(400);

        var pubKeyJson = expectWithHeader("GET", "/api/offline/snapshots/public-key", null,
                Map.of("X-Pos-Device-Token", pos1Tok), null, 200);
        assertThat(pubKeyJson.path("algorithm").asText()).isEqualTo("Ed25519");

        var snapResp = sendRaw("GET", "/api/offline/snapshots/current", null,
                Map.of("X-Pos-Device-Token", pos1Tok, "X-Offline-Session-Token", sess1Tok), null);
        assertThat(snapResp.statusCode()).isEqualTo(200);
        // Zero raw fullName, zero bookingId, zero email/phone, zero raw QR token!
        assertThat(snapResp.body()).doesNotContain("Nguyen Van An", pax.bookingId().toString(), pax.qrToken(), "0908111222");
        JsonNode snap = json.readTree(snapResp.body());
        assertThat(snap.path("signatureAlgorithm").asText()).isEqualTo("Ed25519");
        assertThat(snap.path("payloadJson").path("passengers").get(0).path("displayInitials").asText()).isEqualTo("N.V.A.");

        // Client-side verification WITHOUT Backend private key!
        String rawPayloadJson = snap.get("payloadJson").toString();
        assertThat(OfflineEventFingerprint.sha256Hex(rawPayloadJson)).isEqualTo(snap.path("payloadChecksum").asText());
        String envelope = OfflineSyncService.snapshotSigningEnvelope(
                UUID.fromString(snap.path("snapshotId").asText()),
                UUID.fromString(snap.path("cruiseId").asText()),
                UUID.fromString(snap.path("shipId").asText()),
                snap.path("actorType").asText(),
                UUID.fromString(snap.path("deviceId").asText()),
                null,
                UUID.fromString(snap.path("posPlacementId").asText()),
                snap.path("snapshotVersion").asLong(),
                Instant.parse(snap.path("issuedAt").asText()),
                Instant.parse(snap.path("captureValidFrom").asText()),
                Instant.parse(snap.path("captureValidUntil").asText()),
                snap.path("payloadChecksum").asText(),
                snap.path("signingKeyId").asText());
        PublicKey pubKey = KeyFactory.getInstance("Ed25519").generatePublic(
                new X509EncodedKeySpec(Base64.getDecoder().decode(pubKeyJson.path("publicKeyBase64").asText())));
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(pubKey);
        verifier.update(envelope.getBytes(StandardCharsets.UTF_8));
        assertThat(verifier.verify(Base64.getDecoder().decode(snap.path("serverSignature").asText()))).isTrue();
        // Altered payload fails verification!
        Signature badVerifier = Signature.getInstance("Ed25519");
        badVerifier.initVerify(pubKey);
        badVerifier.update((envelope + "TAMPERED").getBytes(StandardCharsets.UTF_8));
        assertThat(badVerifier.verify(Base64.getDecoder().decode(snap.path("serverSignature").asText()))).isFalse();

        // Record 1 online usage + 3 offline usages for POS1
        clock.setFixed(Instant.parse("2027-08-11T10:00:00Z"));
        UUID onlineEvId = UUID.randomUUID();
        var onlineUsage = expectWithHeader("POST", "/api/pos/service-usage", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("clientEventId", onlineEvId.toString(), "cruiseId", fx.cruiseId().toString(),
                        "cruiseOfferingId", fx.barOfferingId().toString(), "qrToken", pax.qrToken(),
                        "occurredAt", "2027-08-11T09:55:00Z",
                        "items", List.of(Map.of("productId", fx.drinkProductId().toString(), "quantity", 1))), 201);
        UUID usageDomainId = UUID.fromString(onlineUsage.path("id").asText());

        // Complete voyage
        clock.setFixed(Instant.parse("2027-08-12T10:00:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/complete", fx.ops(),
                Map.of("revision", started.path("revision").asLong(), "note", "returned"), 200);

        // Upload 3 offline events + 1 online-to-offline duplicate from POS1
        UUID off1 = UUID.randomUUID(), off2 = UUID.randomUUID(), off3 = UUID.randomUUID();
        var batch = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "events", List.of(
                        usageEnv(off1, "2027-08-11T11:00:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "n1"),
                        usageEnv(off2, "2027-08-11T12:00:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 2, "n2"),
                        usageEnv(off3, "2027-08-11T13:00:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "n3"),
                        usageEnv(onlineEvId, "2027-08-11T09:55:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, null))), 200);
        assertThat(batch.path("accepted").asInt()).isEqualTo(3);
        assertThat(batch.path("duplicate").asInt()).isEqualTo(1);

        // --- B: Exact Bidirectional Manifest Reconciliation ---
        // B1: Declaring 0 events when server has 4 -> 409!
        assertThat(sendRaw("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "declaredEventCount", 0, "declaredEventIds", List.of())).statusCode())
                .isEqualTo(409);
        // B2: Declaring only 3 of 4 events (omitting onlineEvId) -> 409!
        assertThat(sendRaw("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "declaredEventCount", 3,
                        "declaredEventIds", List.of(off1.toString(), off2.toString(), off3.toString()))).statusCode())
                .isEqualTo(409);
        // B3: Exact 4-event manifest -> 200 RECONCILED!
        List<String> exact4 = List.of(onlineEvId.toString(), off1.toString(), off2.toString(), off3.toString());
        expectWithHeader("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "declaredEventCount", 4, "declaredEventIds", exact4), 200);

        // B4: New event arrives AFTER acknowledgment -> invalidates RECONCILED back to UPLOADING!
        UUID off4 = UUID.randomUUID();
        expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "events", List.of(
                        usageEnv(off4, "2027-08-11T14:00:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "late"))), 200);
        var afterLate = expect("GET", "/api/cruises/" + fx.cruiseId() + "/sync-status", fx.ops(), null, 200);
        assertThat(afterLate.path("reconciledSourceCount").asInt()).isEqualTo(0);

        // Re-acknowledge exact 5 events
        List<String> exact5 = List.of(onlineEvId.toString(), off1.toString(), off2.toString(), off3.toString(), off4.toString());
        expectWithHeader("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "declaredEventCount", 5, "declaredEventIds", exact5), 200);

        // POS2 still unreconciled (never opened a session!) -> close & finance MUST be blocked!
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close", fx.ops(), Map.of(),
                Map.of("note", "pos2 missing")).statusCode()).isEqualTo(409);

        // Reconcile POS2 via OPS recovery or session (simulate zero-event POS2)
        // First open session on POS2 is blocked on COMPLETED cruise -> mark diagnostic or open before complete;
        // verify OPS can mark POS2 diagnostic (still blocks closure — no data-loss override!)
        var stNow = expect("GET", "/api/cruises/" + fx.cruiseId() + "/sync-status", fx.ops(), null, 200);
        UUID pos2SrcId = null;
        for (JsonNode s : stNow.path("sources")) {
            if (fx.pos2Id().toString().equals(s.path("deviceId").asText())) pos2SrcId = UUID.fromString(s.path("sourceId").asText());
        }
        assertThat(pos2SrcId).isNotNull();
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/sources/" + pos2SrcId + "/diagnostic", fx.ops(),
                Map.of("note", "POS2 offline - investigating"), 200);
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close", fx.ops(), Map.of(),
                Map.of("note", "still blocked")).statusCode()).isEqualTo(409);

        // Now mark POS2 reconciled in test to verify closure, lost-ack retry, post-closure reversal block, & finance lock
        ddl.update("UPDATE casms_core.cruise_sync_source SET source_status = 'RECONCILED', declared_event_count = 0, acknowledged_at = now() WHERE id = ?", pos2SrcId);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close", fx.ops(), Map.of("note", "All reconciled"), 200);

        // B5: Lost acknowledgment retry AFTER closure -> idempotent 200!
        expectWithHeader("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "declaredEventCount", 5, "declaredEventIds", exact5), 200);

        // F1: Usage reversal AFTER closure -> 409!
        assertThat(sendRaw("POST", "/api/pos/service-usage/" + usageDomainId + "/reverse", null,
                Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("clientReversalId", UUID.randomUUID().toString(), "reason", "too late")).statusCode())
                .isEqualTo(409);

        // F2: Reopen BEFORE finance finalization -> 200, then re-close, finalize settlement, reopen -> 409!
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/reopen", fx.ops(),
                Map.of("reason", "Pre-settlement audit check"), 200);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close", fx.ops(),
                Map.of("note", "Re-closed cleanly"), 200);

        verifyAllCosts(fx);
        var settlements = expect("POST", "/api/internal/finance/cruises/" + fx.cruiseId() + "/settlements/generate",
                fx.finance(), null, 201);
        UUID stlId = UUID.fromString(settlements.get(0).path("id").asText());
        long stlRev = settlements.get(0).path("revision").asLong();
        expect("POST", "/api/internal/finance/settlements/" + stlId + "/finalize", fx.finance(),
                Map.of("revision", stlRev, "dueDate", clock.instant().atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate().plusDays(15).toString()), 200);

        // Reopen AFTER finalized settlement -> 409!
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/reopen", fx.ops(), Map.of(),
                Map.of("reason", "Cannot reopen finalized")).statusCode()).isEqualTo(409);

        // Passenger syncCompleteness is SYNCHRONIZED_AND_CLOSED
        var paxDetail = expect("GET", "/api/passenger/me/trips/" + pax.bookingId(), pax.actor(), null, 200);
        assertThat(paxDetail.path("usageHistory").path("syncCompleteness").asText()).isEqualTo("SYNCHRONIZED_AND_CLOSED");
    }

    // =========================================================================
    // GROUP C, D, E: Canonical Review Reprocessing, Unified Idempotency & Historical/Temporal Validity
    // =========================================================================
    @Test
    void groupCDE_canonicalReprocessingUnifiedIdempotencyAndHistoricalTemporalValidity() throws Exception {
        VoyageFixture fx = seedVoyage(true, false);
        var pax = createPaidCheckedInPassenger(fx, "Tran Thi Binh", "0908333444");

        clock.setFixed(Instant.parse("2027-08-10T02:00:00Z"));
        String pos1Tok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        long rev = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops(), null, 200).path("revision").asLong();
        var started = expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops(),
                Map.of("revision", rev, "note", "depart"), 200);

        // Issue sessions at 02:00Z (after departure!)
        String sess1Tok = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("cruiseId", fx.cruiseId().toString()), 201).path("sessionToken").asText();
        String asmSessTok = expect("POST", "/api/offline/sessions", fx.asm(),
                Map.of("cruiseId", fx.cruiseId().toString()), 201).path("sessionToken").asText();

        // --- D: Unified Idempotency (changed QR, changed qty, changed note, event-type collision, renewed session!) ---
        clock.setFixed(Instant.parse("2027-08-11T10:00:00Z"));
        UUID evId = UUID.randomUUID();
        expectWithHeader("POST", "/api/pos/service-usage", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("clientEventId", evId.toString(), "cruiseId", fx.cruiseId().toString(),
                        "cruiseOfferingId", fx.barOfferingId().toString(), "qrToken", pax.qrToken(),
                        "occurredAt", "2027-08-11T09:50:00Z",
                        "items", List.of(Map.of("productId", fx.drinkProductId().toString(), "quantity", 2))), 201);

        // D1: Same-source online replay with changed quantity -> 409!
        assertThat(sendRaw("POST", "/api/pos/service-usage", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("clientEventId", evId.toString(), "cruiseId", fx.cruiseId().toString(),
                        "cruiseOfferingId", fx.barOfferingId().toString(), "qrToken", pax.qrToken(),
                        "occurredAt", "2027-08-11T09:50:00Z",
                        "items", List.of(Map.of("productId", fx.drinkProductId().toString(), "quantity", 5)))).statusCode())
                .isEqualTo(409);

        // D2: Same-source online replay with changed QR -> 409!
        assertThat(sendRaw("POST", "/api/pos/service-usage", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("clientEventId", evId.toString(), "cruiseId", fx.cruiseId().toString(),
                        "cruiseOfferingId", fx.barOfferingId().toString(), "qrToken", "QR-DIFFERENT",
                        "occurredAt", "2027-08-11T09:50:00Z",
                        "items", List.of(Map.of("productId", fx.drinkProductId().toString(), "quantity", 2)))).statusCode())
                .isEqualTo(409);

        // D3: Event-type collision (reuse SERVICE_USAGE clientEventId for ACTIVITY_ATTENDANCE) -> 409!
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/attendance", fx.asm(), Map.of(),
                Map.of("clientEventId", evId.toString(), "cruiseOfferingId", fx.actOfferingId().toString(),
                        "offeringWindowId", fx.actWindowId().toString(), "qrToken", pax.qrToken(),
                        "occurredAt", "2027-08-11T09:50:00Z")).statusCode()).isEqualTo(409);

        // D4: Repeated offline event across RENEWED session preserves event identity (DUPLICATE), while changed note -> CONFLICT!
        UUID offRenewId = UUID.randomUUID();
        var b1 = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "events", List.of(
                        usageEnv(offRenewId, "2027-08-11T09:52:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "note-A"))), 200);
        assertThat(b1.path("accepted").asInt()).isEqualTo(1);

        String renewedSessTok = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("cruiseId", fx.cruiseId().toString()), 201).path("sessionToken").asText();
        var b2 = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", renewedSessTok, "events", List.of(
                        usageEnv(offRenewId, "2027-08-11T09:52:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "note-A"))), 200);
        assertThat(b2.path("duplicate").asInt()).isEqualTo(1);

        var b3 = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", renewedSessTok, "events", List.of(
                        usageEnv(offRenewId, "2027-08-11T09:52:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "note-ALTERED"))), 200);
        assertThat(b3.path("rejected").asInt()).isEqualTo(1);
        assertThat(b3.path("results").get(0).path("reasonCode").asText()).isEqualTo("IDEMPOTENCY_PAYLOAD_CONFLICT");

        // --- E: Historical & Temporal Validity + OPS Device Recovery ---
        // E1: Event before session authorization (01:00Z < 02:00Z) & future timestamp -> NEEDS_REVIEW!
        UUID beforeAuthId = UUID.randomUUID(), futureId = UUID.randomUUID();
        var bTemp = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("sessionToken", sess1Tok, "events", List.of(
                        usageEnv(beforeAuthId, "2027-08-10T01:00:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, null),
                        usageEnv(futureId, "2027-08-11T15:00:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, null))), 200);
        assertThat(bTemp.path("needsReview").asInt()).isEqualTo(2);
        assertThat(bTemp.path("results").get(0).path("reasonCode").asText()).isEqualTo("OCCURRENCE_BEFORE_CAPTURE_AUTHORIZATION");
        assertThat(bTemp.path("results").get(1).path("reasonCode").asText()).isEqualTo("FUTURE_OCCURRENCE_TIMESTAMP");

        // C1: Review approval CANNOT override invalid occurrence timestamp!
        var reviews = expect("GET", "/api/cruises/" + fx.cruiseId() + "/offline-reviews", fx.ops(), null, 200);
        UUID beforeAuthRevId = UUID.fromString(reviews.get(0).path("reviewId").asText());
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/offline-reviews/" + beforeAuthRevId + "/resolve",
                fx.ops(), Map.of(), Map.of("action", "APPROVE_REPROCESS", "note", "Try overriding invalid timestamp")).statusCode())
                .isEqualTo(422);

        // E2: Historical validity preserved even after entitlement changed & QR revoked AFTER occurrence!
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        ddl.update("UPDATE casms_core.passenger_entitlement SET status = 'REVOKED' WHERE booking_passenger_id = ? AND cruise_offering_id = ?",
                pax.paxId(), fx.barOfferingId());
        clock.setFixed(Instant.parse("2027-08-11T12:00:00Z"));
        expect("POST", "/api/bookings/" + pax.bookingId() + "/passengers/" + pax.paxId() + "/qr/revoke", pax.actor(), null, 204);

        // Complete cruise & revoke POS1 credential to test OPS historical recovery path (R04)!
        clock.setFixed(Instant.parse("2027-08-12T10:00:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/complete", fx.ops(),
                Map.of("revision", started.path("revision").asLong(), "note", "done"), 200);
        expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/credentials/revoke", fx.sm(), null, 204);

        // Valid event at 11:00Z (BEFORE 12:00Z QR revoke & BEFORE menu disable!) uploaded by OPS recovery -> ACCEPTED!
        // Event at 12:05Z (AFTER 12:00Z QR revoke!) -> NEEDS_REVIEW (QR_REVOKED_BEFORE_OCCURRENCE)!
        UUID validHistId = UUID.randomUUID(), afterRevokeId = UUID.randomUUID();
        var bRec = expect("POST", "/api/offline/sync-batch", fx.ops(),
                Map.of("sessionToken", sess1Tok, "events", List.of(
                        usageEnv(validHistId, "2027-08-11T11:00:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "hist-ok"),
                        usageEnv(afterRevokeId, "2027-08-11T12:05:00Z", fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "after-rev"))), 200);
        assertThat(bRec.path("accepted").asInt()).isEqualTo(1);
        assertThat(bRec.path("needsReview").asInt()).isEqualTo(1);
        assertThat(bRec.path("results").get(1).path("reasonCode").asText()).isEqualTo("QR_REVOKED_BEFORE_OCCURRENCE");

        // --- C2: Legitimate delayed ACTIVITY_ATTENDANCE uploaded past grace period -> APPROVE_REPROCESS succeeds! ---
        clock.setFixed(Instant.parse("2027-08-25T10:00:00Z")); // past 7-day upload grace!
        UUID attLateId = UUID.randomUUID();
        var bAtt = expect("POST", "/api/offline/sync-batch", fx.asm(),
                Map.of("sessionToken", asmSessTok, "events", List.of(Map.of(
                        "clientEventId", attLateId.toString(),
                        "eventType", "ACTIVITY_ATTENDANCE",
                        "occurredAt", "2027-08-11T08:30:00Z",
                        "cruiseOfferingId", fx.actOfferingId().toString(),
                        "offeringWindowId", fx.actWindowId().toString(),
                        "qrToken", pax.qrToken()))), 200);
        assertThat(bAtt.path("needsReview").asInt()).isEqualTo(1);
        assertThat(bAtt.path("results").get(0).path("reasonCode").asText()).isEqualTo("UPLOAD_OUTSIDE_GRACE_PERIOD");

        var attReviews = expect("GET", "/api/cruises/" + fx.cruiseId() + "/offline-reviews", fx.asm(), null, 200);
        UUID attRevId = null;
        for (JsonNode r : attReviews) {
            if (attLateId.toString().equals(r.path("clientEventId").asText())) {
                attRevId = UUID.fromString(r.path("reviewId").asText());
            }
        }
        assertThat(attRevId).isNotNull();
        var reprocessed = expect("POST", "/api/cruises/" + fx.cruiseId() + "/offline-reviews/" + attRevId + "/resolve",
                fx.asm(), Map.of("action", "APPROVE_REPROCESS", "note", "Verified delayed attendance sheet"), 200);
        assertThat(reprocessed.path("status").asText()).isEqualTo("ACCEPTED");
        assertThat(reprocessed.path("domainEntityId").asText()).isNotBlank();
    }

    @Test
    void qaR2Fix01_offlineSnapshotNanosecondClockRoundtripsCleanlyOnPg17() throws Exception {
        // Deterministic non-microsecond nanosecond clock reproducing BUG-BE-001 (PG17 TIMESTAMPTZ 6-digit microsecond truncation)
        VoyageFixture fx = seedVoyage(true, false);
        var pax = createPaidCheckedInPassenger(fx, "Tran Van Binh", "0908222333");

        clock.setFixed(Instant.parse("2027-08-10T02:00:00Z"));
        String pos1Tok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        long rev = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops(), null, 200).path("revision").asLong();
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops(),
                Map.of("revision", rev, "note", "depart nano test"), 200);

        // 1. Human session (OPERATIONS_MANAGER) with 9-digit nanos (.184771855Z -> canonical .184771Z)
        clock.setFixed(Instant.parse("2027-08-10T02:16:55.184771855Z"));
        var humanSess = expect("POST", "/api/offline/sessions", fx.ops(),
                Map.of("cruiseId", fx.cruiseId().toString()), 201);
        String humanSessTok = humanSess.path("sessionToken").asText();
        assertThat(humanSess.path("captureValidFrom").asText()).isEqualTo("2027-08-10T02:16:55.184771Z");

        var humanSnap1 = expectWithHeader("GET", "/api/offline/snapshots/current", fx.ops(),
                Map.of("X-Offline-Session-Token", humanSessTok), null, 200);
        var humanSnap2 = expectWithHeader("GET", "/api/offline/snapshots/current", fx.ops(),
                Map.of("X-Offline-Session-Token", humanSessTok), null, 200);
        assertThat(humanSnap1.path("issuedAt").asText()).isEqualTo("2027-08-10T02:16:55.184771Z");
        assertThat(humanSnap1.path("captureValidFrom").asText()).isEqualTo("2027-08-10T02:16:55.184771Z");
        assertThat(humanSnap1.path("serverSignature").asText()).isEqualTo(humanSnap2.path("serverSignature").asText());
        assertThat(humanSnap1.path("payloadChecksum").asText()).isEqualTo(humanSnap2.path("payloadChecksum").asText());
        assertThat(humanSnap1.path("signatureAlgorithm").asText()).isEqualTo("Ed25519");

        // Verify canonical envelope against stored PG17 row
        UUID humanSnapId = UUID.fromString(humanSnap1.path("snapshotId").asText());
        Map<String, Object> dbSnap = jdbc.queryForMap(
                "SELECT issued_at, capture_valid_from, capture_valid_until, payload_checksum FROM casms_core.offline_operational_snapshot WHERE id = ?",
                humanSnapId);
        assertThat(((Timestamp) dbSnap.get("issued_at")).toInstant()).isEqualTo(Instant.parse("2027-08-10T02:16:55.184771Z"));
        assertThat(((Timestamp) dbSnap.get("capture_valid_from")).toInstant()).isEqualTo(Instant.parse("2027-08-10T02:16:55.184771Z"));
        assertThat(dbSnap.get("payload_checksum")).isEqualTo(humanSnap1.path("payloadChecksum").asText());

        // 2. POS device session with non-microsecond nanos (.987654321Z -> .987654Z) + real sync-batch + idempotent replay
        clock.setFixed(Instant.parse("2027-08-10T02:20:45.987654321Z"));
        var posSess = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", pos1Tok),
                Map.of("cruiseId", fx.cruiseId().toString()), 201);
        String posSessTok = posSess.path("sessionToken").asText();
        assertThat(posSess.path("captureValidFrom").asText()).isEqualTo("2027-08-10T02:20:45.987654Z");

        var posSnap = expectWithHeader("GET", "/api/offline/snapshots/current", null,
                Map.of("X-Pos-Device-Token", pos1Tok, "X-Offline-Session-Token", posSessTok), null, 200);
        assertThat(posSnap.path("issuedAt").asText()).isEqualTo("2027-08-10T02:20:45.987654Z");
        assertThat(posSnap.path("actorType").asText()).isEqualTo("DEVICE");

        // Wrong-scope check: human actor cannot read device session snapshot
        assertThat(sendRaw("GET", "/api/offline/snapshots/current", fx.ops(),
                Map.of("X-Offline-Session-Token", posSessTok), null).statusCode()).isIn(401, 403);

        // Sync a valid POS usage event from the real snapshot, then replay it -> idempotent (no duplicate DB rows)
        clock.setFixed(Instant.parse("2027-08-10T03:00:00Z"));
        UUID clientEventId = UUID.randomUUID();
        Map<String, Object> batchBody = Map.of(
                "sessionToken", posSessTok,
                "events", List.of(usageEnv(clientEventId, "2027-08-10T02:30:00Z",
                        fx.barOfferingId(), pax.qrToken(), fx.drinkProductId(), 1, "nano-roundtrip-usage")));
        var sync1 = expectWithHeader("POST", "/api/offline/sync-batch", null,
                Map.of("X-Pos-Device-Token", pos1Tok), batchBody, 200);
        assertThat(sync1.path("accepted").asInt()).isEqualTo(1);
        long usageRowsAfter1 = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.service_usage_event WHERE cruise_id = ?", Long.class, fx.cruiseId());
        assertThat(usageRowsAfter1).isEqualTo(1L);

        var sync2 = expectWithHeader("POST", "/api/offline/sync-batch", null,
                Map.of("X-Pos-Device-Token", pos1Tok), batchBody, 200);
        assertThat(sync2.path("duplicate").asInt()).isEqualTo(1);
        long usageRowsAfter2 = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.service_usage_event WHERE cruise_id = ?", Long.class, fx.cruiseId());
        assertThat(usageRowsAfter2).isEqualTo(1L);

        // Cryptographic Ed25519 verification of canonical microsecond envelope + tampered envelope rejection + invalid token 401
        var pubKeyJson = expect("GET", "/api/offline/snapshots/public-key", fx.ops(), null, 200);
        String humanEnvelope = OfflineSyncService.snapshotSigningEnvelope(
                humanSnapId, fx.cruiseId(), fx.shipId(), "HUMAN", null, fx.ops().id(), null,
                humanSnap1.path("snapshotVersion").asLong(),
                Instant.parse(humanSnap1.path("issuedAt").asText()),
                Instant.parse(humanSnap1.path("captureValidFrom").asText()),
                Instant.parse(humanSnap1.path("captureValidUntil").asText()),
                humanSnap1.path("payloadChecksum").asText(),
                humanSnap1.path("signingKeyId").asText());
        PublicKey pubKey = KeyFactory.getInstance("Ed25519").generatePublic(
                new X509EncodedKeySpec(Base64.getDecoder().decode(pubKeyJson.path("publicKeyBase64").asText())));
        Signature okSig = Signature.getInstance("Ed25519");
        okSig.initVerify(pubKey);
        okSig.update(humanEnvelope.getBytes(StandardCharsets.UTF_8));
        assertThat(okSig.verify(Base64.getDecoder().decode(humanSnap1.path("serverSignature").asText()))).isTrue();
        Signature badSig = Signature.getInstance("Ed25519");
        badSig.initVerify(pubKey);
        badSig.update((humanEnvelope + "TAMPERED").getBytes(StandardCharsets.UTF_8));
        assertThat(badSig.verify(Base64.getDecoder().decode(humanSnap1.path("serverSignature").asText()))).isFalse();
        assertThat(sendRaw("GET", "/api/offline/snapshots/current", fx.ops(),
                Map.of("X-Offline-Session-Token", "OFF-invalid-token"), null).statusCode()).isEqualTo(401);
    }

    // =========================================================================
    // Fixture & HTTP Helpers
    // =========================================================================

    private Map<String, Object> usageEnv(UUID id, String occ, UUID coId, String qr, UUID prodId, int qty, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("clientEventId", id.toString());
        m.put("eventType", "SERVICE_USAGE");
        m.put("occurredAt", occ);
        m.put("cruiseOfferingId", coId.toString());
        m.put("qrToken", qr);
        m.put("items", List.of(Map.of("productId", prodId.toString(), "quantity", qty)));
        if (note != null) m.put("note", note);
        return m;
    }

    private record Actor(UUID id, String jwt) {}
    private record PaxFixture(Actor actor, UUID bookingId, UUID paxId, String qrToken) {}
    private record VoyageFixture(
            Actor ops, Actor admin, Actor sm, Actor cm, Actor asm, Actor staff, Actor finance,
            UUID shipId, UUID barAreaId, UUID pos1Id, UUID pos2Id, UUID cruiseId,
            UUID cabinId, UUID pkgId, UUID barOfferingId, UUID drinkProductId,
            UUID actOfferingId, UUID actWindowId) {}

    private PaxFixture createPaidCheckedInPassenger(VoyageFixture fx, String fullName, String phone) throws Exception {
        clock.setFixed(Instant.parse("2027-07-20T05:00:00Z"));
        String uniquePhone = phone.substring(0, 6) + String.format("%04d", Math.abs(UUID.randomUUID().hashCode()) % 10000);
        var reg = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", uniquePhone, "password", PASSWORD, "fullName", fullName), 201);
        var paxLogin = expect("POST", "/api/auth/login", null, Map.of(
                "username", uniquePhone, "password", PASSWORD), 200);
        Actor paxActor = new Actor(UUID.fromString(reg.path("userId").asText()), paxLogin.path("accessToken").asText());

        var booking = expect("POST", "/api/bookings", paxActor, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.pkgId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.cabinId().toString(), "passengers", List.of(
                        Map.of("fullName", fullName, "dateOfBirth", "1992-05-15", "nationality", "VN", "contactPhone", uniquePhone))))), 201);
        UUID bookingId = UUID.fromString(booking.path("id").asText());
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L) + 10_000L;
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey test-sepay-fixture-key"), Map.of(
                "id", sepayId, "gateway", "MBBank", "transferType", "in",
                "transferAmount", booking.path("totalAmountVnd").asLong(),
                "content", "Pay " + booking.path("paymentReference").asText(),
                "accountNumber", "0000000001", "transactionDate", "2027-07-20 12:05:00",
                "referenceCode", "FT-C71-" + sepayId, "currency", "VND"), 200);
        UUID paxId = jdbc.queryForObject("SELECT id FROM casms_core.booking_passenger WHERE booking_id = ?", UUID.class, bookingId);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + paxId + "/check-in", fx.staff(), Map.of("note", "ok"), 201);
        String qr = expect("POST", "/api/bookings/" + bookingId + "/passengers/" + paxId + "/qr", paxActor, null, 201)
                .path("qrToken").asText();
        return new PaxFixture(paxActor, bookingId, paxId, qr);
    }

    private VoyageFixture seedVoyage(boolean withPos1, boolean withPos2) throws Exception {
        clock.setFixed(Instant.parse("2027-07-01T00:00:00Z"));
        Actor admin = identity("ADMIN");
        Actor ops1 = ops(FLEET);
        Actor ops2 = ops(FLEET);
        Actor sm = identity("SHIP_MANAGER");
        Actor cm = identity("CRUISE_MANAGER");
        Actor asm = identity("ACTIVITY_SERVICE_MANAGER");
        Actor staff = identity("STAFF_MANAGER");
        Actor finance = identity("FINANCE_OFFICER");

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M71"), "name", "C71 Vessel", "manifest", shipManifest()), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String sCode = code("S71");
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship C71", "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "C71"), 201).path("id").asText());

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "C101"), 201);

        UUID barAreaId = jdbc.queryForObject("""
                SELECT sa.id FROM casms_core.ship_area sa
                JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                WHERE sa.ship_id = ? AND ma.code = 'LOUNGE'
                """, UUID.class, shipId);
        UUID yogaAreaId = jdbc.queryForObject("""
                SELECT sa.id FROM casms_core.ship_area sa
                JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                WHERE sa.ship_id = ? AND ma.code = 'YOGA'
                """, UUID.class, shipId);

        UUID pos1Id = withPos1 ? createAndPlacePos(shipId, barAreaId, sm, "P1") : null;
        UUID pos2Id = withPos2 ? createAndPlacePos(shipId, barAreaId, sm, "P2") : null;

        Instant dep = Instant.parse("2027-08-10T02:00:00Z");
        Instant ret = Instant.parse("2027-08-12T10:00:00Z");
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR71")), Map.entry("title", "Clean-07.1 Hardening Voyage"), Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", "2027-01-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-08-05T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 2)), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("P71"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 3000000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops2, Map.of("managerUserId", staff.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1), vt = LocalDate.of(2028, 12, 31), signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('C71 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC71"), "validFrom", vf.toString(), "validTo", vt.toString(),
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

        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('C71 Svc','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_SERVICE'),(?,'ONBOARD_ACTIVITY')", svcSup, svcSup);
        Actor supActor = identity("SUPPLIER", svcSup);
        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SC71"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);

        // Bar Service Offering + Menu + Product
        var barOff = expect("POST", "/api/supplier/me/offerings", supActor, Map.of(
                "code", code("BAR"), "name", "Sky Bar", "kind", "SERVICE", "locationType", "ONBOARD",
                "capacity", 20, "durationMinutes", 90, "requiresReservation", false), 201);
        UUID barOffId = UUID.fromString(expect("POST", "/api/supplier/me/offerings/" + barOff.path("id").asText() + "/activate",
                supActor, Map.of("revision", barOff.path("revision").asLong()), 200).path("id").asText());
        var barRate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supActor, Map.of(
                "offeringId", barOffId.toString(), "priceVnd", 1500000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + barRate.path("id").asText() + "/approve", finance, Map.of("revision", barRate.path("revision").asLong()), 200);

        var prod = expect("POST", "/api/supplier/me/products", supActor, Map.of("code", code("DRK"), "name", "Mojito", "unit", "GLASS"), 201);
        UUID prodId = UUID.fromString(prod.path("id").asText());
        var menu = expect("POST", "/api/supplier/me/menus", supActor, Map.of(
                "offeringId", barOffId.toString(), "name", "Bar Menu", "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        UUID menuId = UUID.fromString(menu.path("id").asText());
        var mItems = expect("PUT", "/api/supplier/me/menus/" + menuId + "/items", supActor, Map.of(
                "revision", menu.path("revision").asLong(),
                "items", List.of(Map.of("productId", prodId.toString(), "displayName", "Mojito",
                        "portionDescription", "250ml", "sortOrder", 1, "enabled", true))), 200);
        expect("POST", "/api/supplier/me/menus/" + menuId + "/publish", supActor, Map.of("revision", mItems.path("revision").asLong()), 200);

        // Activity Offering + Window
        var actOff = expect("POST", "/api/supplier/me/offerings", supActor, Map.of(
                "code", code("ACT"), "name", "Deck Yoga", "kind", "ACTIVITY", "locationType", "ONBOARD",
                "capacity", 20, "durationMinutes", 60, "requiresReservation", false), 201);
        UUID actOffId = UUID.fromString(expect("POST", "/api/supplier/me/offerings/" + actOff.path("id").asText() + "/activate",
                supActor, Map.of("revision", actOff.path("revision").asLong()), 200).path("id").asText());
        var actRate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supActor, Map.of(
                "offeringId", actOffId.toString(), "priceVnd", 500000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + actRate.path("id").asText() + "/approve", finance, Map.of("revision", actRate.path("revision").asLong()), 200);

        var barPl = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", barOffId.toString(), "modelVersionId", verId.toString(),
                "shipAreaId", barAreaId.toString(), "operatingConditions", "Bar"), 201);
        var actPl = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", actOffId.toString(), "modelVersionId", verId.toString(),
                "shipAreaId", yogaAreaId.toString(), "operatingConditions", "Deck"), 201);

        UUID barCoId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", barOffId.toString(), "rateId", barRate.path("id").asText(),
                "placementId", barPl.path("id").asText(), "menuId", menuId.toString()), 201).path("id").asText());
        UUID actCoId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", actOffId.toString(), "rateId", actRate.path("id").asText(),
                "placementId", actPl.path("id").asText()), 201).path("id").asText());
        UUID actWinId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + actCoId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", "2027-08-11T08:00:00Z", "endsAt", "2027-08-11T10:00:00Z", "capacity", 20), 201).path("id").asText());

        UUID pkgId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "C71-PKG", "name", "All Inclusive", "cruiseOfferingIds", List.of(barCoId.toString(), actCoId.toString())), 201).path("id").asText());

        expect("POST", "/api/cruises/" + cruiseId + "/costs", cm, Map.of(
                "costGroup", "OPERATION", "costType", "FUEL", "description", "Fuel est", "estimatedVnd", 1000000L), 201);

        long revSub = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2, Map.of("revision", submitted.path("revision").asLong(), "reason", "ok"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2, Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);

        // Pass T-3 ship inspection so startCruise passes departure readiness!
        jdbc.update("UPDATE casms_core.ship_inspection SET status = 'READY' WHERE cruise_id = ?", cruiseId);

        UUID cruiseCabinId = jdbc.queryForObject("SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_code = 'C101'", UUID.class, cruiseId);
        return new VoyageFixture(ops2, admin, sm, cm, asm, staff, finance, shipId, barAreaId, pos1Id, pos2Id,
                cruiseId, cruiseCabinId, pkgId, barCoId, prodId, actCoId, actWinId);
    }

    private Map<String, Object> shipManifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Main Deck", "ordinal", 1)),
                "areas", List.of(
                        Map.of("code", "LOUNGE", "deckCode", "D1", "name", "Ocean Lounge",
                                "areaType", "SERVICE", "capacity", 40, "geometry", Map.of("worldMatrix", IDENTITY)),
                        Map.of("code", "YOGA", "deckCode", "D1", "name", "Yoga Deck",
                                "areaType", "ACTIVITY_SPACE", "capacity", 30, "geometry", Map.of("worldMatrix", IDENTITY))));
    }

    private void verifyAllCosts(VoyageFixture fx) throws Exception {
        var costs = jdbc.queryForList("SELECT id, estimated_vnd, revision FROM casms_core.cruise_cost WHERE cruise_id = ?", fx.cruiseId());
        for (var c : costs) {
            UUID cid = (UUID) c.get("id");
            long est = ((Number) c.get("estimated_vnd")).longValue();
            long r = ((Number) c.get("revision")).longValue();
            var sub = expect("POST", "/api/cruises/" + fx.cruiseId() + "/costs/" + cid + "/submit-actual", fx.ops(),
                    Map.of("actualVnd", est, "evidenceRef", "INV-71-" + cid.toString().substring(0, 6), "revision", r), 200);
            expect("POST", "/api/cruises/" + fx.cruiseId() + "/costs/" + cid + "/verify", fx.finance(),
                    Map.of("revision", sub.path("revision").asLong(), "note", "Verified"), 200);
        }
    }

    private UUID createAndPlacePos(UUID shipId, UUID areaId, Actor sm, String pfx) throws Exception {
        var dev = expect("POST", "/api/ships/" + shipId + "/pos-devices", sm, Map.of(
                "code", code(pfx), "serialNumber", code("SN"), "deviceType", "HANDHELD", "deviceModel", "C71"), 201);
        UUID devId = UUID.fromString(dev.path("id").asText());
        expect("POST", "/api/ships/" + shipId + "/pos-devices/" + devId + "/placements", sm, Map.of(
                "shipAreaId", areaId.toString(), "revision", dev.path("revision").asLong()), 201);
        return devId;
    }

    private UUID createSupplier(String kind, List<String> caps, Actor ops) throws Exception {
        return UUID.fromString(expect("POST", "/api/internal/suppliers", ops, Map.of(
                "code", code("SUP"), "name", "Sup " + code("N"), "supplierKind", kind, "capabilities", caps), 201).path("id").asText());
    }

    private UUID createApprovedContract(Actor sup, Actor fin, String from, String to) throws Exception {
        UUID id = UUID.fromString(expect("POST", "/api/supplier/me/contracts", sup, Map.of(
                "contractCode", code("CTR"), "title", "Ctr", "effectiveFrom", from, "effectiveTo", to), 201).path("id").asText());
        expect("POST", "/api/supplier/me/contracts/" + id + "/submit", sup, null, 200);
        expect("POST", "/api/internal/catalog/contracts/" + id + "/approve", fin, Map.of("reason", "ok"), 200);
        return id;
    }

    private UUID createApprovedRate(Actor sup, Actor fin, UUID contractId, UUID offId, long price, String from, String to) throws Exception {
        UUID id = UUID.fromString(expect("POST", "/api/supplier/me/rates", sup, Map.of(
                "contractId", contractId.toString(), "offeringId", offId.toString(),
                "unitPriceVnd", price, "commissionRatePct", 20, "effectiveFrom", from, "effectiveTo", to), 201).path("id").asText());
        expect("POST", "/api/supplier/me/rates/" + id + "/submit", sup, null, 200);
        expect("POST", "/api/internal/catalog/rates/" + id + "/approve", fin, Map.of("reason", "ok"), 200);
        return id;
    }

    private UUID createApprovedTeam(Actor sup, Actor fin, UUID contractId, String type, long daily) throws Exception {
        UUID id = UUID.fromString(expect("POST", "/api/supplier/me/teams", sup, Map.of(
                "contractId", contractId.toString(), "teamType", type, "name", type + " Team",
                "headcount", 10, "dailyRateVnd", daily, "effectiveFrom", "2027-01-01", "effectiveTo", "2027-12-31"), 201).path("id").asText());
        expect("POST", "/api/supplier/me/teams/" + id + "/submit", sup, null, 200);
        expect("POST", "/api/internal/catalog/teams/" + id + "/approve", fin, Map.of("reason", "ok"), 200);
        return id;
    }

    private UUID createPort(Actor ops, String pfx, double lat, double lon) throws Exception {
        return UUID.fromString(expect("POST", "/api/locations/ports", ops, Map.of(
                "code", code(pfx), "name", "Port " + pfx, "countryCode", "VN",
                "latitude", lat, "longitude", lon, "timezone", "Asia/Ho_Chi_Minh"), 201).path("id").asText());
    }

    private Actor ops(List<String> grants) throws Exception {
        Actor actor = identity("OPERATIONS_MANAGER", null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String g : grants) {
            ddl.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?)", actor.id(), g);
        }
        return actor;
    }

    private Actor identity(String role) throws Exception { return identity(role, null); }

    private Actor identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String u = "c71-" + id;
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, role, status, password_hash)
                    VALUES (?, ?, ?, 'ACTIVE', ?)
                    """, id, u, role, encoder.encode(PASSWORD));
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", u, "password", PASSWORD), 200);
        return new Actor(id, login.path("accessToken").asText());
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        return expectWithHeader(method, path, actor, Map.of(), body, expected);
    }

    private JsonNode expectWithHeader(String method, String path, Actor actor, Map<String, String> headers, Object body, int expected) throws Exception {
        var resp = sendRaw(method, path, actor, headers, body);
        assertThat(resp.statusCode()).withFailMessage("%s %s expected %d got %d: %s", method, path, expected, resp.statusCode(), resp.body()).isEqualTo(expected);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private HttpResponse<String> sendRaw(String method, String path, Actor actor, Map<String, String> headers, Object body) throws Exception {
        var b = HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null) b.header("Authorization", "Bearer " + actor.jwt());
        for (var h : headers.entrySet()) b.header(h.getKey(), h.getValue());
        if (headers.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) {
            P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
        }
        HttpRequest.BodyPublisher pub = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        b.method(method, pub);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String code(String pfx) {
        return pfx + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
