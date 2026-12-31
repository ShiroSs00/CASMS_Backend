package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BE-FINAL-02 Release Readiness & Connected Golden Voyage Verification Suite.
 * Covers:
 * - Targeted remediation tests for BEF01-P0-03, BEF01-P1-02, BEF01-P2-01..05
 * - Single connected 6-step Golden Voyage E2E lifecycle reusing one disposable dataset
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresBeFinal02ReleaseReadinessTest {
    private static final String PASSWORD = "StrongPass!2027-BF02";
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
    // 1. BEF01-P0-03 (Bootstrap Guards), BEF01-P1-02 (Key Rotation), BEF01-P2-05 (CORS)
    // =========================================================================
    @Test
    void remediation_bootstrapCorsAndSigningKeyRotation() throws Exception {
        // --- BEF01-P0-03: Profile-aware DB bootstrap URL & TLS guards ---
        // Default/test profile rejects non-loopback host
        assertThatThrownBy(() -> IsolatedFlywayConfiguration.validateConfiguredUrls(
                "jdbc:postgresql://pg17.internal.example:5432/casms_be01a_test",
                "", "", "casms_be01a_test", false, false, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("loopback");

        // Wrong database name (not casms_be01a_*) rejected in all profiles
        assertThatThrownBy(() -> IsolatedFlywayConfiguration.validateConfiguredUrls(
                "jdbc:postgresql://127.0.0.1:5432/postgres",
                "", "", "postgres", false, false, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("casms_be01a_");

        // Mismatched runtime vs migration URL rejected
        assertThatThrownBy(() -> IsolatedFlywayConfiguration.validateConfiguredUrls(
                "jdbc:postgresql://127.0.0.1:5432/casms_be01a_a",
                "jdbc:postgresql://127.0.0.1:5432/casms_be01a_b",
                "", "casms_be01a_a", false, false, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("same database");

        // Production remote JDBC without sslmode=verify-full|verify-ca MUST fail closed
        assertThatThrownBy(() -> IsolatedFlywayConfiguration.validateConfiguredUrls(
                "jdbc:postgresql://pg17.prod.internal:5432/casms_be01a_prod?sslmode=require",
                "", "", "casms_be01a_prod", true, true, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("verify-full");

        // Production remote JDBC with sslmode=verify-full succeeds URL validation
        var parsedProd = IsolatedFlywayConfiguration.validateConfiguredUrls(
                "jdbc:postgresql://pg17.prod.internal:5432/casms_be01a_prod?sslmode=verify-full&sslrootcert=/etc/ca.crt",
                "jdbc:postgresql://pg17.prod.internal:5432/casms_be01a_prod?sslmode=verify-full&sslrootcert=/etc/ca.crt",
                "", "casms_be01a_prod", true, true, false);
        assertThat(parsedProd.host()).isEqualTo("pg17.prod.internal");
        assertThat(parsedProd.database()).isEqualTo("casms_be01a_prod");

        // Staging container-local Docker network allowed ONLY when explicitly opted in
        var parsedStaging = IsolatedFlywayConfiguration.validateConfiguredUrls(
                "jdbc:postgresql://casms-clean-core-db:5432/casms_be01a_staging",
                "", "", "casms_be01a_staging", false, true, true);
        assertThat(parsedStaging.host()).isEqualTo("casms-clean-core-db");

        // --- BEF01-P1-02: Ed25519 Signing Key Lifecycle & Rotation ---
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
        KeyPair kpA = kpg.generateKeyPair();
        KeyPair kpB = kpg.generateKeyPair();
        String privA = Base64.getEncoder().encodeToString(kpA.getPrivate().getEncoded());
        String pubA = Base64.getEncoder().encodeToString(kpA.getPublic().getEncoded());
        String privB = Base64.getEncoder().encodeToString(kpB.getPrivate().getEncoded());
        String pubB = Base64.getEncoder().encodeToString(kpB.getPublic().getEncoded());

        MockEnvironment prodEnv = new MockEnvironment().withProperty("dummy", "1");
        prodEnv.setActiveProfiles("prod");
        MockEnvironment stagingEnv = new MockEnvironment();
        stagingEnv.setActiveProfiles("staging");

        // Missing keys in prod & staging -> fail closed
        assertThatThrownBy(() -> new SnapshotSigningKeyProvider(prodEnv, "k1", "", "", ""))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Fail-closed");
        assertThatThrownBy(() -> new SnapshotSigningKeyProvider(stagingEnv, "k1", "", "", ""))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Fail-closed");

        // Mismatched private/public keypair -> fail closed
        assertThatThrownBy(() -> new SnapshotSigningKeyProvider(prodEnv, "k-bad", privA, pubB, ""))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("do not match");

        // Active key A signs envelope -> restart with same key A verifies
        var providerA = new SnapshotSigningKeyProvider(prodEnv, "casms-ed25519-2026-q3", privA, pubA, "");
        String envelopeA = "snap-1|cruise-1|payload-hash|casms-ed25519-2026-q3";
        String sigA = providerA.sign(envelopeA);
        var restartedA = new SnapshotSigningKeyProvider(prodEnv, "casms-ed25519-2026-q3", privA, pubA, "");
        assertThat(restartedA.verify("casms-ed25519-2026-q3", envelopeA, sigA)).isTrue();

        // Rotate to active key B while keeping key A in retired trusted public keys!
        var rotatedB = new SnapshotSigningKeyProvider(
                prodEnv, "casms-ed25519-2026-q4", privB, pubB, "casms-ed25519-2026-q3=" + pubA);
        assertThat(rotatedB.isEphemeralDevelopmentKey()).isFalse();
        assertThat(rotatedB.verify("casms-ed25519-2026-q3", envelopeA, sigA)).isTrue();
        String envelopeB = "snap-2|cruise-1|payload-hash|casms-ed25519-2026-q4";
        String sigB = rotatedB.sign(envelopeB);
        assertThat(rotatedB.verify("casms-ed25519-2026-q4", envelopeB, sigB)).isTrue();
        // Unknown signing_key_id MUST fail closed!
        assertThat(rotatedB.verify("casms-ed25519-unknown", envelopeA, sigA)).isFalse();
        assertThat(rotatedB.trustedKeys()).hasSize(2);
        assertThat(rotatedB.trustedKeys().get(0).keyId()).isEqualTo("casms-ed25519-2026-q4");
        assertThat(rotatedB.trustedKeys().get(0).active()).isTrue();
        assertThat(rotatedB.trustedKeys().get(1).keyId()).isEqualTo("casms-ed25519-2026-q3");
        assertThat(rotatedB.trustedKeys().get(1).active()).isFalse();

        // --- BEF01-P2-05: CORS Explicit Allow-List & Preflight Enforcement ---
        assertThatThrownBy(() -> CoreSecurity.resolveAllowedOrigins("", true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Fail-closed");
        assertThatThrownBy(() -> CoreSecurity.resolveAllowedOrigins("*", true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("wildcard");
        assertThatThrownBy(() -> CoreSecurity.resolveAllowedOrigins("http://adminocevie.vercel.app", true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("non-HTTPS");
        assertThat(CoreSecurity.resolveAllowedOrigins("https://adminocevie.vercel.app,https://ocevie.vercel.app", true))
                .containsExactly("https://adminocevie.vercel.app", "https://ocevie.vercel.app");

        // Live HTTP preflight tests
        var adminPreflight = sendRaw("OPTIONS", "/api/public/cruises", null, Map.of(
                "Origin", "https://adminocevie.vercel.app",
                "Access-Control-Request-Method", "GET",
                "Access-Control-Request-Headers", "Authorization,If-Match,X-Pos-Device-Token"), null);
        assertThat(adminPreflight.statusCode()).isEqualTo(200);
        assertThat(adminPreflight.headers().firstValue("Access-Control-Allow-Origin"))
                .contains("https://adminocevie.vercel.app");

        var publicPreflight = sendRaw("OPTIONS", "/api/public/cruises", null, Map.of(
                "Origin", "https://ocevie.vercel.app",
                "Access-Control-Request-Method", "GET"), null);
        assertThat(publicPreflight.statusCode()).isEqualTo(200);
        assertThat(publicPreflight.headers().firstValue("Access-Control-Allow-Origin"))
                .contains("https://ocevie.vercel.app");

        var evilPreflight = sendRaw("OPTIONS", "/api/public/cruises", null, Map.of(
                "Origin", "https://evil.attacker.example",
                "Access-Control-Request-Method", "GET"), null);
        assertThat(evilPreflight.statusCode()).isEqualTo(403);

        // Request without Origin header (Mobile / server-to-server) succeeds
        var noOrigin = sendRaw("GET", "/api/public/cruises", null, Map.of(), null);
        assertThat(noOrigin.statusCode()).isEqualTo(200);
    }

    // =========================================================================
    // 2. BEF01-P2-02 (Clock Relocation), BEF01-P2-03 (Strict Menu), BEF01-P2-04 (Zero-Source Guard)
    // =========================================================================
    @Test
    void remediation_offlineClockStrictSnapshotMenuAndZeroSourceGuard() throws Exception {
        // --- Seed voyage with POS in Area A (LOUNGE) using controlled BookingClock ---
        clock.setFixed(Instant.parse("2027-09-01T00:00:00Z"));
        VoyageFixture fx = seedVoyage(true);
        var pax = createPaidCheckedInPassenger(fx, "Le Thi Hoa", "0912333444");

        // Issue POS credential & start voyage at 2027-09-10T02:00:00Z
        clock.setFixed(Instant.parse("2027-09-10T02:00:00Z"));
        String posTok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        long rev = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops(), null, 200).path("revision").asLong();
        var started = expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops(),
                Map.of("revision", rev, "note", "depart BF02"), 200);

        // Verify zero-source guard rejects when expected sources exist (BEF01-P2-04)
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/confirm-zero-sources",
                fx.ops(), Map.of(), Map.of("note", "must fail")).statusCode()).isEqualTo(409);
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/confirm-zero-sources",
                fx.staff(), Map.of(), Map.of("note", "forbidden")).statusCode()).isEqualTo(403);

        // Create offline session & snapshot while POS is in Area A (LOUNGE)
        var sess = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", posTok),
                Map.of("cruiseId", fx.cruiseId().toString()), 201);
        String sessTok = sess.path("sessionToken").asText();
        UUID snapId = UUID.fromString(sess.path("snapshotId").asText());

        // Verify GET /api/offline/snapshots/public-key exposes backward-compatible fields + trustedKeys
        var pk = expectWithHeader("GET", "/api/offline/snapshots/public-key", null,
                Map.of("X-Pos-Device-Token", posTok), null, 200);
        assertThat(pk.path("keyId").asText()).isNotBlank();
        assertThat(pk.path("trustedKeys").isArray()).isTrue();
        assertThat(pk.path("trustedKeys").size()).isGreaterThanOrEqualTo(1);

        // BEF01-P2-03: Enable a product in the live menu AFTER snapshot issuance (was disabled when snapshot was built)!
        UUID newProdId = fx.disabledProdId();
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        ddl.update("ALTER TABLE casms_core.supplier_menu_item DISABLE TRIGGER USER");
        try {
            ddl.update("UPDATE casms_core.supplier_menu_item SET enabled = true WHERE menu_id = ? AND product_id = ?",
                    fx.menuId(), newProdId);
        } finally {
            ddl.update("ALTER TABLE casms_core.supplier_menu_item ENABLE TRIGGER USER");
        }

        // BEF01-P2-02: Advance clock to 2027-09-10T08:00:00Z and move POS from Area A (LOUNGE) -> Area B (YOGA)!
        Instant moveTime = Instant.parse("2027-09-10T08:00:00Z");
        clock.setFixed(moveTime);
        long devRev = expect("GET", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id(), fx.sm(), null, 200)
                .path("revision").asLong();
        var moved = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/placements",
                fx.sm(), Map.of("shipAreaId", fx.yogaAreaId().toString(), "revision", devRev), 201);
        assertThat(Instant.parse(moved.path("placedAt").asText())).isEqualTo(moveTime);

        // Complete cruise at 2027-09-12T10:00:00Z
        clock.setFixed(Instant.parse("2027-09-12T10:00:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/complete", fx.ops(),
                Map.of("revision", started.path("revision").asLong(), "note", "done"), 200);

        // Upload 3 delayed events after the move:
        // (1) Valid event at 04:00:00Z (when POS WAS in Area A!) -> ACCEPTED!
        // (2) Invalid location event at 09:00:00Z (when POS was already moved to Area B!) -> NEEDS_REVIEW!
        // (3) Post-snapshot live menu product at 04:30:00Z -> NEEDS_REVIEW (PRODUCT_NOT_IN_SNAPSHOT)!
        UUID evValidAreaA = UUID.randomUUID();
        UUID evWrongAreaB = UUID.randomUUID();
        UUID evPostSnapProd = UUID.randomUUID();
        var batch = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", posTok),
                Map.of("sessionToken", sessTok, "events", List.of(
                        Map.of("clientEventId", evValidAreaA.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-09-10T04:00:00Z",
                                "cruiseOfferingId", fx.barCoId().toString(), "qrToken", pax.qrToken(),
                                "items", List.of(Map.of("productId", fx.prodId().toString(), "quantity", 1))),
                        Map.of("clientEventId", evWrongAreaB.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-09-10T09:00:00Z",
                                "cruiseOfferingId", fx.barCoId().toString(), "qrToken", pax.qrToken(),
                                "items", List.of(Map.of("productId", fx.prodId().toString(), "quantity", 1))),
                        Map.of("clientEventId", evPostSnapProd.toString(), "eventType", "SERVICE_USAGE",
                                "occurredAt", "2027-09-10T04:30:00Z",
                                "cruiseOfferingId", fx.barCoId().toString(), "qrToken", pax.qrToken(),
                                "items", List.of(Map.of("productId", newProdId.toString(), "quantity", 1)))
                )), 200);
        assertThat(batch.path("accepted").asInt()).isEqualTo(1);
        assertThat(batch.path("needsReview").asInt()).isEqualTo(2);
        assertThat(batch.path("results").get(0).path("status").asText()).isEqualTo("ACCEPTED");
        assertThat(batch.path("results").get(1).path("status").asText()).isEqualTo("NEEDS_REVIEW");
        assertThat(batch.path("results").get(2).path("status").asText()).isEqualTo("NEEDS_REVIEW");
        assertThat(batch.path("results").get(2).path("reasonCode").asText()).isEqualTo("PRODUCT_NOT_IN_SNAPSHOT");

        // Verify APPROVE_REPROCESS CANNOT bypass strict snapshot menu rule!
        var reviews = expect("GET", "/api/cruises/" + fx.cruiseId() + "/offline-reviews?status=NEEDS_REVIEW", fx.ops(), null, 200);
        UUID postSnapReviewId = null;
        for (JsonNode r : reviews) {
            if ("PRODUCT_NOT_IN_SNAPSHOT".equals(r.path("reasonCode").asText())) {
                postSnapReviewId = UUID.fromString(r.path("reviewId").asText());
            }
        }
        assertThat(postSnapReviewId).isNotNull();
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/offline-reviews/" + postSnapReviewId + "/resolve",
                fx.ops(), Map.of(), Map.of("action", "APPROVE_REPROCESS", "note", "try bypass")).statusCode())
                .isIn(409, 422);

        // --- BEF01-P2-04: Zero-source idempotent retry & CLOSED immutability guard ---
        clock.setFixed(Instant.parse("2027-07-01T00:00:00Z"));
        VoyageFixture zeroFx = seedVoyage(false);
        clock.setFixed(Instant.parse("2027-09-10T02:00:00Z"));
        long zRev = expect("GET", "/api/cruises/" + zeroFx.cruiseId(), zeroFx.ops(), null, 200).path("revision").asLong();
        var zStarted = expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/start", zeroFx.ops(),
                Map.of("revision", zRev, "note", "start zero"), 200);
        clock.setFixed(Instant.parse("2027-09-12T10:00:00Z"));
        expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/complete", zeroFx.ops(),
                Map.of("revision", zStarted.path("revision").asLong(), "note", "done zero"), 200);

        var c1 = expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/sync/confirm-zero-sources",
                zeroFx.ops(), Map.of("note", "Original verified zero-source note"), 200);
        assertThat(c1.path("sourceInventoryStatus").asText()).isEqualTo("VERIFIED_ZERO_SOURCES");
        // Safe idempotent retry before CLOSED preserves original note
        var c2 = expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/sync/confirm-zero-sources",
                zeroFx.ops(), Map.of("note", "Second retry note must not overwrite"), 200);
        assertThat(c2.path("sourceInventoryStatus").asText()).isEqualTo("VERIFIED_ZERO_SOURCES");
        String storedNote = jdbc.queryForObject(
                "SELECT inventory_note FROM casms_core.cruise_sync_state WHERE cruise_id = ?", String.class, zeroFx.cruiseId());
        assertThat(storedNote).isEqualTo("Original verified zero-source note");

        // Close synchronization -> subsequent confirmZeroSources MUST fail closed (409)!
        expect("POST", "/api/cruises/" + zeroFx.cruiseId() + "/sync/close",
                zeroFx.ops(), Map.of("note", "Closed zero voyage"), 200);
        assertThat(sendRaw("POST", "/api/cruises/" + zeroFx.cruiseId() + "/sync/confirm-zero-sources",
                zeroFx.ops(), Map.of(), Map.of("note", "after close must fail")).statusCode()).isEqualTo(409);
    }

    // =========================================================================
    // 3. PHASE E — SINGLE CONNECTED 6-STEP GOLDEN VOYAGE END-TO-END LIFECYCLE
    // =========================================================================
    @Test
    void goldenVoyageEndToEndConnectedLifecycle() throws Exception {
        // --- STEP 1 & 2: Master Data + Cruise Preparation + Public Catalog ---
        clock.setFixed(Instant.parse("2027-06-01T00:00:00Z"));
        VoyageFixture fx = seedVoyage(true);

        // Verify voyage is live in Public Catalog
        var pubList = expect("GET", "/api/public/cruises", null, null, 200);
        assertThat(pubList.toString()).contains(fx.cruiseId().toString());
        var pubDetail = expect("GET", "/api/public/cruises/" + fx.cruiseId(), null, null, 200);
        assertThat(pubDetail.path("id").asText()).isEqualTo(fx.cruiseId().toString());

        // --- STEP 3: Real Quote -> Booking (1 Adult + 1 Child) -> SePay Payment -> Provisioning -> Passenger Workspace ---
        var quote = expect("POST", "/api/public/cruises/" + fx.cruiseId() + "/quote", null, Map.of(
                "servicePackageId", fx.pkgId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.cruiseCabinId().toString(), "passengerCount", 2))), 200);
        long quotedTotal = quote.path("totalAmountVnd").asLong();
        assertThat(quotedTotal).isGreaterThan(0L);

        String buyerPhone = "0987" + String.format("%06d", Math.abs(UUID.randomUUID().hashCode()) % 1_000_000);
        var buyerReg = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", buyerPhone, "password", PASSWORD, "fullName", "Tran Minh Quan"), 201);
        String buyerJwt = expect("POST", "/api/auth/login", null, Map.of(
                "username", buyerPhone, "password", PASSWORD), 200).path("accessToken").asText();
        Actor adultActor = new Actor(UUID.fromString(buyerReg.path("userId").asText()), buyerJwt);

        var booking = expect("POST", "/api/bookings", adultActor, Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.pkgId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.cruiseCabinId().toString(), "passengers", List.of(
                        Map.of("fullName", "Tran Minh Quan", "dateOfBirth", "1990-05-15",
                                "nationality", "VN", "contactPhone", buyerPhone),
                        Map.of("fullName", "Tran Be Bi", "dateOfBirth", "2019-06-01",
                                "nationality", "VN"))))), 201);
        UUID bookingId = UUID.fromString(booking.path("id").asText());
        String payRef = booking.path("paymentReference").asText();
        assertThat(booking.path("totalAmountVnd").asLong()).isEqualTo(quotedTotal);

        // Confirm payment via safe SePay test fixture webhook
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L) + 10_000L;
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey test-sepay-fixture-key"),
                Map.of("id", sepayId, "gateway", "MBBank", "transferType", "in",
                        "transferAmount", quotedTotal, "content", "Pay " + payRef,
                        "accountNumber", "0000000001", "transactionDate", "2027-06-01 10:00:00",
                        "referenceCode", "FT-BF02-" + sepayId, "currency", "VND"), 200);

        // Verify booking CONFIRMED + PAID, adult linked to account, child has NO account
        var confirmed = expect("GET", "/api/bookings/" + bookingId, adultActor, null, 200);
        assertThat(confirmed.path("bookingStatus").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.path("paymentStatus").asText()).isEqualTo("PAID");
        var ents = expect("GET", "/api/bookings/" + bookingId + "/entitlements", adultActor, null, 200);
        assertThat(ents.size()).isGreaterThanOrEqualTo(2);

        UUID adultPaxId = jdbc.queryForObject(
                "SELECT id FROM casms_core.booking_passenger WHERE booking_id = ? AND full_name = 'Tran Minh Quan'",
                UUID.class, bookingId);
        UUID childPaxId = jdbc.queryForObject(
                "SELECT id FROM casms_core.booking_passenger WHERE booking_id = ? AND full_name = 'Tran Be Bi'",
                UUID.class, bookingId);
        UUID adultUserId = jdbc.queryForObject(
                "SELECT linked_user_id FROM casms_core.booking_passenger_account_link WHERE booking_passenger_id = ?",
                UUID.class, adultPaxId);
        UUID childUserId = jdbc.queryForObject(
                "SELECT linked_user_id FROM casms_core.booking_passenger_account_link WHERE booking_passenger_id = ?",
                UUID.class, childPaxId);
        UUID childManagerId = jdbc.queryForObject(
                "SELECT managed_by_booker_id FROM casms_core.booking_passenger_account_link WHERE booking_passenger_id = ?",
                UUID.class, childPaxId);
        assertThat(adultUserId).isEqualTo(adultActor.id());
        assertThat(childUserId).isNull(); // Children do NOT receive personal accounts!
        assertThat(childManagerId).isEqualTo(adultActor.id());

        var paxHome = expect("GET", "/api/passenger/me/home", adultActor, null, 200);
        assertThat(paxHome.toString()).contains(fx.cruiseId().toString());
        var paxTrip = expect("GET", "/api/passenger/me/trips/" + bookingId, adultActor, null, 200);
        assertThat(paxTrip.toString()).contains("Tran Be Bi");

        // Authorization check: unrelated passenger cannot view this trip
        Actor stranger = identity("PASSENGER", null);
        assertThat(sendRaw("GET", "/api/passenger/me/trips/" + bookingId, stranger, Map.of(), null).statusCode())
                .isIn(403, 404);

        // --- STEP 4: Departure, Check-In, POS Snapshot, Online Attendance & Offline Capture ---
        clock.setFixed(Instant.parse("2027-09-10T01:30:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + adultPaxId + "/check-in",
                fx.staff(), Map.of("note", "Boarded"), 201);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + childPaxId + "/check-in",
                fx.staff(), Map.of("note", "Boarded child"), 201);
        String adultQr = expect("POST", "/api/bookings/" + bookingId + "/passengers/" + adultPaxId + "/qr",
                adultActor, null, 201).path("qrToken").asText();
        assertThat(adultQr).isNotBlank();

        clock.setFixed(Instant.parse("2027-09-10T02:00:00Z"));
        String posTok = expect("POST", "/api/ships/" + fx.shipId() + "/pos-devices/" + fx.pos1Id() + "/credentials",
                fx.sm(), Map.of("ttlHours", 720), 201).path("deviceToken").asText();
        long rev = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops(), null, 200).path("revision").asLong();
        var started = expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops(),
                Map.of("revision", rev, "note", "Golden departure"), 200);

        // Verify expected source inventory frozen at departure
        var syncAtStart = expect("GET", "/api/cruises/" + fx.cruiseId() + "/sync-status", fx.ops(), null, 200);
        assertThat(syncAtStart.path("expectedSourceCount").asInt()).isEqualTo(1);
        assertThat(syncAtStart.path("sourceInventoryStatus").asText()).isEqualTo("FROZEN");

        // Prepare authorized POS offline session & snapshot
        var sess = expectWithHeader("POST", "/api/offline/sessions", null, Map.of("X-Pos-Device-Token", posTok),
                Map.of("cruiseId", fx.cruiseId().toString()), 201);
        String sessTok = sess.path("sessionToken").asText();
        UUID snapId = UUID.fromString(sess.path("snapshotId").asText());

        // Record online activity attendance at 2027-09-11T08:30:00Z
        clock.setFixed(Instant.parse("2027-09-11T08:30:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/attendance", fx.staff(), Map.of(
                "clientEventId", UUID.randomUUID().toString(),
                "cruiseOfferingId", fx.actCoId().toString(),
                "offeringWindowId", fx.actWinId().toString(),
                "qrToken", adultQr,
                "occurredAt", "2027-09-11T08:30:00Z"), 201);

        // --- STEP 5: Completion, Delayed Sync, Duplicate Retry, Review Resolution, Manifest Ack & Closure ---
        clock.setFixed(Instant.parse("2027-09-12T10:00:00Z"));
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/complete", fx.ops(),
                Map.of("revision", started.path("revision").asLong(), "note", "Golden return"), 200);

        // Missing-source blocker prevents closing BEFORE POS acknowledges manifest!
        assertThat(sendRaw("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close",
                fx.ops(), Map.of(), Map.of("note", "too early")).statusCode()).isEqualTo(409);

        // Delayed offline upload: 1 valid usage + 1 duplicate retry
        clock.setFixed(Instant.parse("2027-09-13T09:00:00Z"));
        UUID evUsage1 = UUID.randomUUID();
        Map<String, Object> usageEv = Map.of(
                "clientEventId", evUsage1.toString(), "eventType", "SERVICE_USAGE",
                "occurredAt", "2027-09-11T05:00:00Z",
                "cruiseOfferingId", fx.barCoId().toString(), "qrToken", adultQr,
                "items", List.of(Map.of("productId", fx.prodId().toString(), "quantity", 2)));
        var batch1 = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", posTok),
                Map.of("sessionToken", sessTok, "events", List.of(usageEv, usageEv)), 200);
        assertThat(batch1.path("accepted").asInt()).isEqualTo(1);
        assertThat(batch1.path("duplicate").asInt()).isEqualTo(1);

        // Simulate one legitimate post-grace delayed event -> NEEDS_REVIEW -> OPS resolves via APPROVE_REPROCESS
        clock.setFixed(Instant.parse("2027-09-25T10:00:00Z")); // beyond 7-day grace
        UUID evLate = UUID.randomUUID();
        var batchLate = expectWithHeader("POST", "/api/offline/sync-batch", null, Map.of("X-Pos-Device-Token", posTok),
                Map.of("sessionToken", sessTok, "events", List.of(Map.of(
                        "clientEventId", evLate.toString(), "eventType", "SERVICE_USAGE",
                        "occurredAt", "2027-09-11T06:00:00Z",
                        "cruiseOfferingId", fx.barCoId().toString(), "qrToken", adultQr,
                        "items", List.of(Map.of("productId", fx.prodId().toString(), "quantity", 1))))), 200);
        assertThat(batchLate.path("needsReview").asInt()).isEqualTo(1);

        var pendingReviews = expect("GET", "/api/cruises/" + fx.cruiseId() + "/offline-reviews?status=NEEDS_REVIEW", fx.ops(), null, 200);
        assertThat(pendingReviews.size()).isEqualTo(1);
        UUID reviewId = UUID.fromString(pendingReviews.get(0).path("reviewId").asText());
        var resolved = expect("POST", "/api/cruises/" + fx.cruiseId() + "/offline-reviews/" + reviewId + "/resolve",
                fx.ops(), Map.of("action", "APPROVE_REPROCESS", "note", "Verified delayed shipboard upload"), 200);
        assertThat(resolved.path("resolutionStatus").asText()).isEqualTo("APPROVED_REPROCESSED");

        // Acknowledge exact manifest for POS1 -> close synchronization
        expectWithHeader("POST", "/api/offline/sources/acknowledge", null, Map.of("X-Pos-Device-Token", posTok),
                Map.of("sessionToken", sessTok, "declaredEventCount", 2,
                        "declaredEventIds", List.of(evUsage1.toString(), evLate.toString())), 200);
        var closed = expect("POST", "/api/cruises/" + fx.cruiseId() + "/sync/close",
                fx.ops(), Map.of("note", "All sources reconciled"), 200);
        assertThat(closed.path("syncStatus").asText()).isEqualTo("CLOSED");

        // Verify Passenger Workspace reflects synced usage & attendance history
        var paxTripFinal = expect("GET", "/api/passenger/me/trips/" + bookingId, adultActor, null, 200);
        assertThat(paxTripFinal.path("usageHistory").path("validUsageCount").asInt()).isEqualTo(2);
        assertThat(paxTripFinal.path("usageHistory").path("attendanceCount").asInt()).isEqualTo(1);

        // --- STEP 6: Finance Actual Costs -> Verify -> Settlement Readiness -> Generate -> Finalize -> Payment -> Reporting ---
        var allCosts = jdbc.queryForList(
                "SELECT id, estimated_vnd, revision FROM casms_core.cruise_cost WHERE cruise_id = ?", fx.cruiseId());
        for (var cRow : allCosts) {
            UUID costId = (UUID) cRow.get("id");
            long estVnd = ((Number) cRow.get("estimated_vnd")).longValue();
            long costRev = ((Number) cRow.get("revision")).longValue();
            var costSub = expect("POST", "/api/cruises/" + fx.cruiseId() + "/costs/" + costId + "/submit-actual", fx.ops(), Map.of(
                    "actualVnd", Math.max(100000L, estVnd - 50000L), "evidenceRef", "INV-BF02-" + costId.toString().substring(0, 6),
                    "note", "Actual invoice", "revision", costRev), 200);
            expect("POST", "/api/cruises/" + fx.cruiseId() + "/costs/" + costId + "/verify",
                    fx.finance(), Map.of("revision", costSub.path("revision").asLong(), "note", "Verified invoice"), 200);
        }

        var readiness = expect("GET", "/api/internal/finance/cruises/" + fx.cruiseId() + "/settlement-readiness",
                fx.finance(), null, 200);
        assertThat(readiness.path("ready").asBoolean()).as("readiness: %s", readiness).isTrue();

        var settlements = expect("POST", "/api/internal/finance/cruises/" + fx.cruiseId() + "/settlements/generate",
                fx.finance(), Map.of(), 201);
        assertThat(settlements.size()).isGreaterThanOrEqualTo(2);
        UUID firstStlId = UUID.fromString(settlements.get(0).path("id").asText());
        long stlRev = settlements.get(0).path("revision").asLong();
        long netPayable = settlements.get(0).path("payableAmountVnd").asLong();
        assertThat(netPayable).isEqualTo(3200000L);

        var finalized = expect("POST", "/api/internal/finance/settlements/" + firstStlId + "/finalize",
                fx.finance(), Map.of("revision", stlRev, "dueDate", "2028-01-15"), 200);
        assertThat(finalized.path("status").asText()).isEqualTo("FINALIZED");

        var paid = expect("POST", "/api/internal/finance/settlements/" + firstStlId + "/payments",
                fx.finance(), Map.of("clientPaymentId", UUID.randomUUID().toString(),
                        "amountVnd", netPayable, "paymentDate", "2027-09-25",
                        "evidenceRef", "PAY-BF02-001", "note", "Disposable payment evidence"), 201);
        assertThat(paid.path("paidAmountVnd").asLong()).isEqualTo(netPayable);
        assertThat(paid.path("status").asText()).isEqualTo("PAID");

        var finDash = expect("GET", "/api/internal/finance/dashboard", fx.finance(), null, 200);
        assertThat(finDash.toString()).isNotBlank();
        var supDash = expect("GET", "/api/supplier/me/analytics", fx.supActor(), null, 200);
        assertThat(supDash.toString()).isNotBlank();
    }

    // =========================================================================
    // Test Fixture & HTTP Helpers
    // =========================================================================
    private record Actor(UUID id, String token) {}
    private record PaxFixture(UUID bookingId, UUID passengerId, String qrToken) {}
    private record VoyageFixture(
            Actor ops, Actor admin, Actor sm, Actor cm, Actor asm, Actor staff, Actor finance,
            Actor supActor, UUID svcSupId, UUID shipId, UUID barAreaId, UUID yogaAreaId, UUID pos1Id,
            UUID cruiseId, UUID cruiseCabinId, UUID pkgId, UUID barCoId, UUID menuId, UUID prodId,
            UUID disabledProdId, UUID actCoId, UUID actWinId) {}

    private VoyageFixture seedVoyage(boolean withPos) throws Exception {
        Actor admin = identity("ADMIN", null), ops1 = ops(FLEET),
                ops2 = ops(FLEET), sm = identity("SHIP_MANAGER", null),
                cm = identity("CRUISE_MANAGER", null), asm = identity("ACTIVITY_SERVICE_MANAGER", null),
                staff = identity("STAFF_MANAGER", null), finance = identity("FINANCE_OFFICER", null);
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("MBF"), "name", "BF02 Vessel", "manifest", shipManifest()), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String sCode = code("SBF");
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship BF02", "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "BF02"), 201).path("id").asText());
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
        UUID pos1Id = withPos ? createAndPlacePos(shipId, barAreaId, sm, "BF02P1") : null;

        Instant dep = Instant.parse("2027-09-10T02:00:00Z");
        Instant ret = Instant.parse("2027-09-12T10:00:00Z");
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CRBF")), Map.entry("title", "BE-FINAL-02 Golden Voyage"), Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", "2027-01-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-09-05T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 2)), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("PBF"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 3000000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops2, Map.of("managerUserId", staff.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1), vt = LocalDate.of(2028, 12, 31), signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BF02 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CCBF"), "validFrom", vf.toString(), "validTo", vt.toString(),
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

        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BF02 Svc','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_SERVICE'),(?,'ONBOARD_ACTIVITY')", svcSup, svcSup);
        Actor supActor = identity("SUPPLIER", svcSup);
        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SCBF"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);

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
        var disabledProd = expect("POST", "/api/supplier/me/products", supActor, Map.of("code", code("DIS"), "name", "Post-Snapshot Cocktail", "unit", "GLASS"), 201);
        UUID disabledProdId = UUID.fromString(disabledProd.path("id").asText());
        var menu = expect("POST", "/api/supplier/me/menus", supActor, Map.of(
                "offeringId", barOffId.toString(), "name", "Bar Menu", "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        UUID menuId = UUID.fromString(menu.path("id").asText());
        var mItems = expect("PUT", "/api/supplier/me/menus/" + menuId + "/items", supActor, Map.of(
                "revision", menu.path("revision").asLong(),
                "items", List.of(
                        Map.of("productId", prodId.toString(), "displayName", "Mojito",
                                "portionDescription", "250ml", "sortOrder", 1, "enabled", true),
                        Map.of("productId", disabledProdId.toString(), "displayName", "Post-Snapshot Cocktail",
                                "portionDescription", "250ml", "sortOrder", 2, "enabled", false))), 200);
        expect("POST", "/api/supplier/me/menus/" + menuId + "/publish", supActor, Map.of("revision", mItems.path("revision").asLong()), 200);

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
                "seq", 1, "startsAt", "2027-09-11T08:00:00Z", "endsAt", "2027-09-11T10:00:00Z", "capacity", 20), 201).path("id").asText());

        UUID pkgId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "BF02-PKG", "name", "All Inclusive", "cruiseOfferingIds", List.of(barCoId.toString(), actCoId.toString())), 201).path("id").asText());
        expect("POST", "/api/cruises/" + cruiseId + "/costs", cm, Map.of(
                "costGroup", "OPERATION", "costType", "FUEL", "description", "Fuel est", "estimatedVnd", 1000000L), 201);

        long revSub = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2, Map.of("revision", submitted.path("revision").asLong(), "reason", "ok"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2, Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);
        jdbc.update("UPDATE casms_core.ship_inspection SET status = 'READY' WHERE cruise_id = ?", cruiseId);

        UUID cruiseCabinId = jdbc.queryForObject("SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_code = 'C101'", UUID.class, cruiseId);
        return new VoyageFixture(ops2, admin, sm, cm, asm, staff, finance, supActor, svcSup,
                shipId, barAreaId, yogaAreaId, pos1Id, cruiseId, cruiseCabinId, pkgId, barCoId, menuId, prodId,
                disabledProdId, actCoId, actWinId);
    }

    private PaxFixture createPaidCheckedInPassenger(VoyageFixture fx, String fullName, String phone) throws Exception {
        clock.setFixed(Instant.parse("2027-07-20T05:00:00Z"));
        String uniquePhone = phone.substring(0, 6) + String.format("%04d", Math.abs(UUID.randomUUID().hashCode()) % 10000);
        var reg = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", uniquePhone, "password", PASSWORD, "fullName", fullName), 201);
        var paxLogin = expect("POST", "/api/auth/login", null, Map.of(
                "username", uniquePhone, "password", PASSWORD), 200);
        Actor paxActor = new Actor(UUID.fromString(reg.path("userId").asText()), paxLogin.path("accessToken").asText());

        var b = expect("POST", "/api/bookings", paxActor, Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.pkgId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.cruiseCabinId().toString(), "passengers", List.of(
                        Map.of("fullName", fullName, "dateOfBirth", "1992-01-10",
                                "nationality", "VN", "contactPhone", uniquePhone))))), 201);
        UUID bookingId = UUID.fromString(b.path("id").asText());
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L) + 10_000L;
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey test-sepay-fixture-key"),
                Map.of("id", sepayId, "gateway", "MBBank", "transferType", "in",
                        "transferAmount", b.path("totalAmountVnd").asLong(),
                        "content", "Pay " + b.path("paymentReference").asText(),
                        "accountNumber", "0000000001", "transactionDate", "2027-07-20 12:05:00",
                        "referenceCode", "FT-BF02-" + sepayId, "currency", "VND"), 200);
        UUID paxId = jdbc.queryForObject("SELECT id FROM casms_core.booking_passenger WHERE booking_id = ?", UUID.class, bookingId);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/passengers/" + paxId + "/check-in",
                fx.staff(), Map.of("note", "Checked in"), 201);
        String qr = expect("POST", "/api/bookings/" + bookingId + "/passengers/" + paxId + "/qr",
                paxActor, null, 201).path("qrToken").asText();
        return new PaxFixture(bookingId, paxId, qr);
    }

    private UUID createAndPlacePos(UUID shipId, UUID areaId, Actor sm, String prefix) throws Exception {
        var dev = expect("POST", "/api/ships/" + shipId + "/pos-devices", sm, Map.of(
                "code", code(prefix), "serialNumber", code("SN" + prefix), "deviceType", "TABLET_POS", "deviceModel", "iPad"), 201);
        UUID devId = UUID.fromString(dev.path("id").asText());
        expect("POST", "/api/ships/" + shipId + "/pos-devices/" + devId + "/placements", sm,
                Map.of("shipAreaId", areaId.toString(), "revision", dev.path("revision").asLong()), 201);
        return devId;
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

    private Actor ops(List<String> grants) throws Exception {
        Actor actor = identity("OPERATIONS_MANAGER", null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String g : grants) {
            ddl.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?)", actor.id(), g);
        }
        return actor;
    }

    private Actor identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String u = "bf02-" + id;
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

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) throws Exception {
        return expectWithHeader(method, path, actor, Map.of(), body, expectedStatus);
    }

    private JsonNode expectWithHeader(String method, String path, Actor actor, Map<String, String> headers,
            Object body, int expectedStatus) throws Exception {
        var resp = sendRaw(method, path, actor, headers, body);
        assertThat(resp.statusCode()).as("%s %s -> body: %s", method, path, resp.body()).isEqualTo(expectedStatus);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private HttpResponse<String> sendRaw(String method, String path, Actor actor, Map<String, String> extraHeaders,
            Object body) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + path));
        if (actor != null && actor.token() != null) {
            req.header("Authorization", "Bearer " + actor.token());
        }
        for (var e : extraHeaders.entrySet()) {
            req.header(e.getKey(), e.getValue());
        }
        if (extraHeaders.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) {
            P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        }
        if (body != null) {
            req.header("Content-Type", "application/json");
            req.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            req.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
