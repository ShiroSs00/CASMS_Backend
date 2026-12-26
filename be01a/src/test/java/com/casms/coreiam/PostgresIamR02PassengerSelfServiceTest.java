package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * IAM-R02: Passenger Self-Service Activation, Durable OTP Delivery, Uniform Rate Limiting,
 * Atomic Single-Transaction Verification, Admin/Generic Bypass Closure, and HTTP Webhook Transport.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresIamR02PassengerSelfServiceTest {
    private static final String PASSWORD = "StrongPass!2027-R02";
    private static final String NEW_PASSWORD = "NewStrongPass!2027-R02";

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired BookingClock clock;
    @Autowired PassengerNotificationTransport transport;
    @Autowired PassengerIdentityService identityService;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @BeforeEach
    void setup() {
        clock.setFixed(Instant.parse("2027-08-01T08:00:00Z"));
        transport.setTestMemoryMode(true);
        transport.clearCaptured();
        identityService.setTestActivationMutationHook(null);
    }

    @AfterEach
    void teardown() {
        identityService.setTestActivationMutationHook(null);
        clock.reset();
        transport.clearCaptured();
        transport.setTestMemoryMode(false);
    }

    @Test
    void t02_t03_selfServiceActivationWorksAfterLongPendingLifetimeAndExpiredInviteWithPhoneVariants() throws Exception {
        String suffix = uniqueDigits(6);
        String phoneLocal = "091" + suffix + "1";
        String phoneE164 = "+8491" + suffix + "1";
        String phoneSpaced = "+84 91" + suffix.substring(0, 3) + " " + suffix.substring(3) + "1";

        UUID paxUserId = seedPendingPassenger(phoneE164, "Self Service Guest", LocalDate.of(1994, 4, 15));
        // Insert an already-expired PASSENGER_AUTO_PROVISION marker to prove activation never depends on 24h invite TTL
        jdbc.update("""
                INSERT INTO casms_core.user_invite(token_hash, user_id, expires_at, invite_purpose)
                VALUES (?, ?, ?, 'PASSENGER_AUTO_PROVISION')
                """, sha256("expired-marker-" + UUID.randomUUID()), paxUserId,
                Timestamp.from(clock.now().minus(Duration.ofDays(30))));

        // Simulate passenger activating 45 days later without any Admin involvement
        clock.setFixed(clock.now().plus(Duration.ofDays(45)));

        // First OTP request via unified /resend endpoint (local format)
        var reqRes = expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phoneLocal), 200);
        assertThat(reqRes.path("accepted").asBoolean()).isTrue();
        assertThat(reqRes.toString()).doesNotContain("otpCode", "password");

        String otp1 = latestOtp(phoneE164, "ACTIVATION_VERIFY");
        assertThat(otp1).matches("\\d{6}");

        // Activate using spaced +84 variant -> 204
        expect("POST", "/api/auth/activate-passenger", null, Map.of(
                "phone", phoneSpaced, "otpCode", otp1, "password", PASSWORD), 204);

        // Verify exact state transition & cleanup
        var row = jdbc.queryForMap("""
                SELECT status, phone_verified, phone_verified_at, password_hash
                FROM casms_core.app_user WHERE id = ?
                """, paxUserId);
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(row.get("phone_verified")).isEqualTo(true);
        assertThat(row.get("phone_verified_at")).isNotNull();
        assertThat(encoder.matches(PASSWORD, (String) row.get("password_hash"))).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.user_invite WHERE user_id = ?",
                Long.class, paxUserId)).isZero();

        // Login succeeds
        String jwt = expect("POST", "/api/auth/login", null, Map.of("username", phoneLocal, "password", PASSWORD), 200)
                .path("accessToken").asText();
        assertThat(jwt).isNotBlank();

        // Replay of consumed OTP rejected (400)
        expect("POST", "/api/auth/activate-passenger", null, Map.of(
                "phone", phoneLocal, "otpCode", otp1, "password", NEW_PASSWORD), 400);

        // Resend activation on already-ACTIVE passenger returns generic 200, sends ZERO OTP, stays ACTIVE
        transport.clearCaptured();
        clock.setFixed(clock.now().plusSeconds(120));
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phoneLocal), 200);
        assertThat(transport.capturedOtps()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?",
                String.class, paxUserId)).isEqualTo("ACTIVE");
    }

    @Test
    void t04_t05_wrongOtpLocksUniformRateLimitUnknownAndKnownAndZeroEnumeration() throws Exception {
        String suffix = uniqueDigits(6);
        String knownPhone = "092" + suffix + "2";
        String knownE164 = "+8492" + suffix + "2";
        String unknownPhone = "099" + suffix + "9";
        String activePhone = "092" + suffix + "3";
        String activeE164 = "+8492" + suffix + "3";
        String disabledPhone = "092" + suffix + "4";
        String disabledE164 = "+8492" + suffix + "4";

        UUID pendingId = seedPendingPassenger(knownE164, "Lock Target", LocalDate.of(1993, 3, 10));
        seedActivePassenger(activeE164, PASSWORD);
        UUID disabledId = seedActivePassenger(disabledE164, PASSWORD);
        jdbc.update("UPDATE casms_core.app_user SET status = 'DISABLED' WHERE id = ?", disabledId);

        // Invalid phone format -> 400
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", "abc-invalid"), 400);

        // Generic response identical across PENDING, UNKNOWN, ACTIVE, DISABLED
        var rKnown = expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", knownPhone), 200);
        var rUnknown = expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", unknownPhone), 200);
        var rActive = expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", activePhone), 200);
        var rDisabled = expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", disabledPhone), 200);

        assertThat(rKnown.path("message").asText())
                .isEqualTo(rUnknown.path("message").asText())
                .isEqualTo(rActive.path("message").asText())
                .isEqualTo(rDisabled.path("message").asText());
        // Only the PENDING passenger received an OTP
        assertThat(transport.capturedOtps()).hasSize(1);
        assertThat(transport.capturedOtps().getFirst().destination()).isEqualTo(knownE164);

        // 60s cooldown applies identically to BOTH unknown and known phones (immediate second call -> 429)
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", unknownPhone), 429);
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", knownPhone), 429);

        // Unknown phone respects 3/15m window identically (1st already done, 2nd & 3rd after cooldown -> 200, 4th -> 429)
        Instant t0 = clock.now();
        clock.setFixed(t0.plusSeconds(61));
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", unknownPhone), 200);
        clock.setFixed(t0.plusSeconds(122));
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", unknownPhone), 200);
        clock.setFixed(t0.plusSeconds(183));
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", unknownPhone), 429);

        // Wrong OTP attempts persist; 5th locks challenge -> 429; resend cannot bypass LOCKED cooldown!
        String wrongOtp = "000000".equals(latestOtp(knownE164, "ACTIVATION_VERIFY")) ? "999999" : "000000";
        for (int i = 1; i <= 4; i++) {
            expect("POST", "/api/auth/activate-passenger", null, Map.of(
                    "phone", knownPhone, "otpCode", wrongOtp, "password", PASSWORD), 400);
            int persisted = jdbc.queryForObject("""
                    SELECT attempt_count FROM casms_core.identity_verification_challenge
                    WHERE user_id = ? AND purpose = 'ACTIVATION_VERIFY' ORDER BY created_at DESC LIMIT 1
                    """, Integer.class, pendingId);
            assertThat(persisted).isEqualTo(i);
        }
        // 5th attempt -> 429 & LOCKED
        expect("POST", "/api/auth/activate-passenger", null, Map.of(
                "phone", knownPhone, "otpCode", wrongOtp, "password", PASSWORD), 429);
        String chStatus = jdbc.queryForObject("""
                SELECT status FROM casms_core.identity_verification_challenge
                WHERE user_id = ? AND purpose = 'ACTIVATION_VERIFY' ORDER BY created_at DESC LIMIT 1
                """, String.class, pendingId);
        assertThat(chStatus).isEqualTo("LOCKED");
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?",
                String.class, pendingId)).isEqualTo("PENDING");

        // Resend during lock window MUST fail with 429 (cannot bypass lock!)
        clock.setFixed(clock.now().plusSeconds(70));
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", knownPhone), 429);
    }

    @Test
    void t06_deliveryFailureNeverKillsPriorActiveCodeAndZeroPlaintextInDb() throws Exception {
        String suffix = uniqueDigits(6);
        String phone = "093" + suffix + "1";
        String phoneE164 = "+8493" + suffix + "1";
        UUID paxId = seedPendingPassenger(phoneE164, "Delivery Resilience", LocalDate.of(1995, 5, 12));

        // 1. First send succeeds -> otp1 is ACTIVE
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phone), 200);
        String otp1 = latestOtp(phoneE164, "ACTIVATION_VERIFY");

        // Verify zero plaintext OTP stored in challenge table
        Long plaintextHits = jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.identity_verification_challenge
                WHERE user_id = ? AND (code_hash LIKE ? OR destination_masked LIKE ? OR COALESCE(delivery_error,'') LIKE ?)
                """, Long.class, paxId, "%" + otp1 + "%", "%" + otp1 + "%", "%" + otp1 + "%");
        assertThat(plaintextHits).isZero();

        // 2. Second send fails due to provider failure -> new row DELIVERY_FAILED, otp1 REMAINS ACTIVE & usable!
        clock.setFixed(clock.now().plusSeconds(65));
        transport.setSimulateOtpFailure(true);
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phone), 200);
        transport.setSimulateOtpFailure(false);

        Long failedCount = jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.identity_verification_challenge
                WHERE user_id = ? AND status = 'DELIVERY_FAILED'
                """, Long.class, paxId);
        Long activeCount = jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.identity_verification_challenge
                WHERE user_id = ? AND status = 'ACTIVE'
                """, Long.class, paxId);
        assertThat(failedCount).isEqualTo(1L);
        assertThat(activeCount).isEqualTo(1L);

        // 3. Stale PENDING_DELIVERY row (> 120s old) is marked DELIVERY_FAILED without breaking otp1
        UUID staleId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.identity_verification_challenge(
                    id, user_id, purpose, channel, destination_masked, code_hash, status, expires_at, created_at)
                VALUES (?, ?, 'ACTIVATION_VERIFY', 'PHONE_OTP', '+84***1', ?, 'PENDING_DELIVERY', ?, ?)
                """, staleId, paxId, sha256("stale"), Timestamp.from(clock.now().plus(Duration.ofMinutes(10))),
                Timestamp.from(clock.now().minusSeconds(300)));
        identityService.retryPendingOutboxAndProvisioning();
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.identity_verification_challenge WHERE id = ?",
                String.class, staleId)).isEqualTo("DELIVERY_FAILED");

        // 4. otp1 STILL activates the passenger cleanly!
        expect("POST", "/api/auth/activate-passenger", null, Map.of(
                "phone", phone, "otpCode", otp1, "password", PASSWORD), 204);
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?",
                String.class, paxId)).isEqualTo("ACTIVE");
    }

    @Test
    void t07_atomicRollbackKeepsOtpUsableAndConcurrentActivationsAllowExactlyOneSuccess() throws Exception {
        String suffix = uniqueDigits(6);
        String phone = "094" + suffix + "1";
        String phoneE164 = "+8494" + suffix + "1";
        UUID paxId = seedPendingPassenger(phoneE164, "Atomic Rollback Guest", LocalDate.of(1996, 6, 15));

        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phone), 200);
        String otp = latestOtp(phoneE164, "ACTIVATION_VERIFY");

        // Inject failure AFTER OTP consumption inside the exact same transaction
        identityService.setTestActivationMutationHook(() -> {
            throw new IllegalStateException("Simulated post-consume DB failure");
        });
        var failedResp = sendRaw("POST", "/api/auth/activate-passenger", null, Map.of(
                "phone", phone, "otpCode", otp, "password", PASSWORD));
        assertThat(failedResp.statusCode()).isGreaterThanOrEqualTo(500);
        identityService.setTestActivationMutationHook(null);

        // Verify rollback: account is STILL PENDING and OTP is STILL ACTIVE (NOT consumed!)
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?",
                String.class, paxId)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("""
                SELECT status FROM casms_core.identity_verification_challenge
                WHERE user_id = ? AND purpose = 'ACTIVATION_VERIFY' ORDER BY created_at DESC LIMIT 1
                """, String.class, paxId)).isEqualTo("ACTIVE");

        // Two concurrent valid activation requests with the exact same OTP -> exactly 1 gets 204, 1 gets 400!
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var f1 = CompletableFuture.supplyAsync(() -> {
                try {
                    return sendRaw("POST", "/api/auth/activate-passenger", null, Map.of(
                            "phone", phone, "otpCode", otp, "password", PASSWORD)).statusCode();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            var f2 = CompletableFuture.supplyAsync(() -> {
                try {
                    return sendRaw("POST", "/api/auth/activate-passenger", null, Map.of(
                            "phone", phone, "otpCode", otp, "password", PASSWORD)).statusCode();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            List<Integer> codes = List.of(f1.join(), f2.join());
            assertThat(codes).containsExactlyInAnyOrder(204, 400);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?",
                String.class, paxId)).isEqualTo("ACTIVE");
    }

    @Test
    void t08_t09_t10_adminInviteResetAndGenericActivateBypassClosedAndDisableRevokesChallenges() throws Exception {
        String adminJwt = seedAndLoginAdmin();
        String suffix = uniqueDigits(6);
        String paxPendingPhone = "+8495" + suffix + "1";
        String paxActivePhone = "+8495" + suffix + "2";
        String paxDisabledPhone = "+8495" + suffix + "3";

        UUID pendingPaxId = seedPendingPassenger(paxPendingPhone, "Pending Pax", LocalDate.of(1992, 2, 2));
        UUID activePaxId = seedActivePassenger(paxActivePhone, PASSWORD);
        UUID disabledPaxId = seedActivePassenger(paxDisabledPhone, PASSWORD);
        jdbc.update("UPDATE casms_core.app_user SET status = 'DISABLED' WHERE id = ?", disabledPaxId);

        // T09.1: ADMIN invite PASSENGER -> 409 PASSENGER_SELF_SERVICE_REQUIRED
        var invErr = expect("POST", "/api/admin/users", adminJwt, Map.of(
                "username", "+8495" + suffix + "9", "role", "PASSENGER", "email", "nobody@example.test"), 409);
        assertThat(invErr.path("code").asText()).isEqualTo("PASSENGER_SELF_SERVICE_REQUIRED");
        assertThat(transport.capturedEmails()).isEmpty();

        // T09.2: ADMIN reset PENDING/ACTIVE/DISABLED PASSENGER -> 409 PASSENGER_SELF_SERVICE_REQUIRED, zero mutation
        for (UUID targetId : List.of(pendingPaxId, activePaxId, disabledPaxId)) {
            long avBefore = jdbc.queryForObject("SELECT auth_version FROM casms_core.app_user WHERE id = ?",
                    Long.class, targetId);
            String pwBefore = jdbc.queryForObject("SELECT password_hash FROM casms_core.app_user WHERE id = ?",
                    String.class, targetId);
            var rstErr = expect("POST", "/api/admin/users/" + targetId + "/reset", adminJwt,
                    Map.of("email", "hijack@example.test"), 409);
            assertThat(rstErr.path("code").asText()).isEqualTo("PASSENGER_SELF_SERVICE_REQUIRED");
            assertThat(jdbc.queryForObject("SELECT auth_version FROM casms_core.app_user WHERE id = ?",
                    Long.class, targetId)).isEqualTo(avBefore);
            assertThat(jdbc.queryForObject("SELECT password_hash FROM casms_core.app_user WHERE id = ?",
                    String.class, targetId)).isEqualTo(pwBefore);
            assertThat(jdbc.queryForObject("SELECT contact_email FROM casms_core.app_user WHERE id = ?",
                    String.class, targetId)).isNull();
        }
        assertThat(transport.capturedEmails()).isEmpty();

        // T09.3: DB trigger blocks minting ADMIN_INVITE for PASSENGER directly in SQL
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO casms_core.user_invite(token_hash, user_id, expires_at, invite_purpose)
                VALUES (?, ?, now() + interval '1 hour', 'ADMIN_INVITE')
                """, sha256("db-guard-test-" + UUID.randomUUID()), pendingPaxId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("PASSENGER_SELF_SERVICE_REQUIRED");

        // T09.4: Generic /api/auth/activate rejects PASSENGER_AUTO_PROVISION with 403 without consuming token
        String legacyToken = "legacy-pax-tok-" + UUID.randomUUID();
        String legacyHash = sha256(legacyToken);
        jdbc.update("""
                INSERT INTO casms_core.user_invite(token_hash, user_id, expires_at, invite_purpose)
                VALUES (?, ?, now() + interval '1 hour', 'PASSENGER_AUTO_PROVISION')
                """, legacyHash, pendingPaxId);
        expect("POST", "/api/auth/activate", null, Map.of("token", legacyToken, "password", PASSWORD), 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.user_invite WHERE token_hash = ?",
                Long.class, legacyHash)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?",
                String.class, pendingPaxId)).isEqualTo("PENDING");

        // T09.5: Internal staff invite + reset still works normally
        String staffUser = "staff_r02_" + suffix;
        var staffInv = expect("POST", "/api/admin/users", adminJwt, Map.of(
                "username", staffUser, "role", "FINANCE_OFFICER", "email", "staff-" + suffix + "@example.test"), 201);
        UUID staffId = UUID.fromString(staffInv.path("userId").asText());
        expect("POST", "/api/admin/users/" + staffId + "/reset", adminJwt, null, 200);

        // T08: Admin cannot enable PENDING passenger (409 ACCOUNT_PENDING_ACTIVATION with self-service message)
        var enPending = expect("POST", "/api/admin/users/" + pendingPaxId + "/enable", adminJwt, null, 409);
        assertThat(enPending.path("code").asText()).isEqualTo("ACCOUNT_PENDING_ACTIVATION");
        assertThat(enPending.path("message").asText()).containsIgnoringCase("self-service");

        // T08: Disable revokes active OTP challenge; pre-disable OTP cannot work even after re-enable
        expect("POST", "/api/auth/forgot-password", null, Map.of("phone", paxActivePhone), 200);
        String preDisableOtp = latestOtp(paxActivePhone, "PASSWORD_RECOVERY");
        expect("POST", "/api/admin/users/" + activePaxId + "/disable", adminJwt, null, 200);
        // Challenge revoked
        assertThat(jdbc.queryForObject("""
                SELECT status FROM casms_core.identity_verification_challenge
                WHERE user_id = ? AND purpose = 'PASSWORD_RECOVERY' ORDER BY created_at DESC LIMIT 1
                """, String.class, activePaxId)).isEqualTo("REVOKED");
        // Cannot reset while DISABLED
        expect("POST", "/api/auth/reset-password", null, Map.of(
                "phone", paxActivePhone, "code", preDisableOtp, "newPassword", NEW_PASSWORD), 400);
        // Re-enable -> pre-disable OTP STILL rejected!
        expect("POST", "/api/admin/users/" + activePaxId + "/enable", adminJwt, null, 200);
        expect("POST", "/api/auth/reset-password", null, Map.of(
                "phone", paxActivePhone, "code", preDisableOtp, "newPassword", NEW_PASSWORD), 400);

        // T10: PASSENGER cannot call admin endpoints (403)
        String paxJwt = expect("POST", "/api/auth/login", null, Map.of("username", paxActivePhone, "password", PASSWORD), 200)
                .path("accessToken").asText();
        expect("POST", "/api/admin/users/" + activePaxId + "/reset", paxJwt, null, 403);
        expect("PUT", "/api/admin/users/" + activePaxId + "/role", paxJwt, Map.of("role", "ADMIN"), 403);
    }

    @Test
    void t11_t12_passwordRecoveryPurposeIsolationAndReservedPhoneTakeoverBlocked() throws Exception {
        String suffix = uniqueDigits(6);
        String activePhone = "096" + suffix + "1";
        String activeE164 = "+8496" + suffix + "1";
        String reservedPhone = "096" + suffix + "2";
        String reservedE164 = "+8496" + suffix + "2";

        UUID activeId = seedActivePassenger(activeE164, PASSWORD);
        seedPendingPassenger(reservedE164, "Reserved Guest", LocalDate.of(1991, 1, 1));

        // T12: Neither /api/auth/register-phone nor /api/auth/register can overwrite reserved PENDING phone
        expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", reservedPhone, "password", PASSWORD, "fullName", "Attacker"), 409);
        expect("POST", "/api/auth/register", null, Map.of(
                "username", reservedPhone, "password", PASSWORD, "role", "PASSENGER"), 409);

        // T11: Recovery OTP cannot be used for /api/auth/activate-passenger; valid reset bumps auth_version & invalidates old JWT
        String oldJwt = expect("POST", "/api/auth/login", null, Map.of("username", activePhone, "password", PASSWORD), 200)
                .path("accessToken").asText();
        expect("GET", "/api/passenger/me/profile", oldJwt, null, 200);

        expect("POST", "/api/auth/forgot-password", null, Map.of("phone", activePhone), 200);
        String recOtp = latestOtp(activeE164, "PASSWORD_RECOVERY");

        // Wrong purpose -> rejected 400
        expect("POST", "/api/auth/activate-passenger", null, Map.of(
                "phone", activePhone, "otpCode", recOtp, "password", NEW_PASSWORD), 400);

        // Valid recovery reset -> 204, stays ACTIVE, old JWT invalidated (401), new password works
        expect("POST", "/api/auth/reset-password", null, Map.of(
                "phone", activePhone, "code", recOtp, "newPassword", NEW_PASSWORD), 204);
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?",
                String.class, activeId)).isEqualTo("ACTIVE");
        expect("GET", "/api/passenger/me/profile", oldJwt, null, 401);
        expect("POST", "/api/auth/login", null, Map.of("username", activePhone, "password", NEW_PASSWORD), 200);
    }

    @Test
    void t13_httpWebhookOtpTransportAdapterSuccessFailureAndFailClosed() throws Exception {
        String suffix = uniqueDigits(6);
        String phone = "097" + suffix + "1";
        String phoneE164 = "+8497" + suffix + "1";
        UUID paxId = seedPendingPassenger(phoneE164, "Webhook OTP Guest", LocalDate.of(1997, 7, 7));

        AtomicInteger serverStatus = new AtomicInteger(200);
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedCode = new AtomicReference<>();
        HttpServer mockGateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockGateway.createContext("/sms/send", exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            try {
                JsonNode n = json.readTree(reqBody);
                capturedCode.set(n.path("code").asText());
            } catch (Exception ignored) {}
            int st = serverStatus.get();
            byte[] resp = (st == 200 ? "{\"messageId\":\"gw-msg-001\"}" : "{\"error\":\"upstream_down\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(st, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockGateway.start();
        try {
            String endpoint = "http://127.0.0.1:" + mockGateway.getAddress().getPort() + "/sms/send";
            transport.setOtpOverrideMode("HTTP_WEBHOOK");
            transport.setOtpHttpOverride(endpoint, "secret-test-key-xyz");

            // 1. Gateway returns 200 -> challenge promoted to ACTIVE with provider_message_id
            expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phone), 200);
            // Poll briefly for bounded async delivery completion
            String providerMsgId = null;
            for (int i = 0; i < 40; i++) {
                var rows = jdbc.queryForList("""
                        SELECT status, provider_message_id FROM casms_core.identity_verification_challenge
                        WHERE user_id = ? AND purpose = 'ACTIVATION_VERIFY' ORDER BY created_at DESC LIMIT 1
                        """, paxId);
                if (!rows.isEmpty() && "ACTIVE".equals(rows.getFirst().get("status"))) {
                    providerMsgId = (String) rows.getFirst().get("provider_message_id");
                    break;
                }
                Thread.sleep(50);
            }
            assertThat(providerMsgId).isEqualTo("gw-msg-001");
            assertThat(capturedAuth.get()).isEqualTo("Bearer secret-test-key-xyz");
            String otpFromStep1 = capturedCode.get();
            assertThat(otpFromStep1).matches("\\d{6}");

            // 2. Gateway returns 502 -> new challenge DELIVERY_FAILED with sanitized error (no API key leak), prior ACTIVE preserved!
            serverStatus.set(502);
            clock.setFixed(clock.now().plusSeconds(65));
            expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phone), 200);
            String delivErr = null;
            for (int i = 0; i < 40; i++) {
                var rows = jdbc.queryForList("""
                        SELECT status, delivery_error FROM casms_core.identity_verification_challenge
                        WHERE user_id = ? AND status = 'DELIVERY_FAILED' ORDER BY created_at DESC LIMIT 1
                        """, paxId);
                if (!rows.isEmpty()) {
                    delivErr = (String) rows.getFirst().get("delivery_error");
                    break;
                }
                Thread.sleep(50);
            }
            assertThat(delivErr).contains("HTTP 502").doesNotContain("secret-test-key-xyz", otpFromStep1, phoneE164);

            // 3. Prior ACTIVE code from step 1 STILL activates passenger!
            expect("POST", "/api/auth/activate-passenger", null, Map.of(
                    "phone", phone, "otpCode", otpFromStep1, "password", PASSWORD), 204);

            // 4. FAIL_CLOSED mode refuses to deliver
            transport.setOtpOverrideMode("FAIL_CLOSED");
            assertThatThrownBy(() -> transport.sendOtp(UUID.randomUUID(), "PHONE_OTP", phoneE164, "ACTIVATION_VERIFY", "123456"))
                    .isInstanceOf(PassengerNotificationTransport.ProviderNotConfiguredException.class)
                    .hasMessageContaining("PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED");
        } finally {
            mockGateway.stop(0);
        }
    }

    // --- Helpers ---

    private UUID seedPendingPassenger(String phoneE164, String fullName, LocalDate dob) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, role, status, normalized_phone, phone_verified)
                VALUES (?, ?, NULL, 'PASSENGER', 'PENDING', ?, false)
                """, id, phoneE164, phoneE164);
        jdbc.update("""
                INSERT INTO casms_core.passenger_profile(user_id, full_name, date_of_birth, nationality)
                VALUES (?, ?, ?, 'VN')
                """, id, fullName, Date.valueOf(dob));
        return id;
    }

    private UUID seedActivePassenger(String phoneE164, String rawPassword) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, role, status, normalized_phone, phone_verified)
                VALUES (?, ?, ?, 'PASSENGER', 'ACTIVE', ?, true)
                """, id, phoneE164, encoder.encode(rawPassword), phoneE164);
        jdbc.update("""
                INSERT INTO casms_core.passenger_profile(user_id, full_name, date_of_birth, nationality)
                VALUES (?, 'Active Passenger', ?, 'VN')
                """, id, Date.valueOf(LocalDate.of(1990, 1, 1)));
        return id;
    }

    private String seedAndLoginAdmin() throws Exception {
        String uname = "admin_r02_" + uniqueDigits(6);
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')
                """, UUID.randomUUID(), uname, encoder.encode(PASSWORD));
        return expect("POST", "/api/auth/login", null, Map.of("username", uname, "password", PASSWORD), 200)
                .path("accessToken").asText();
    }

    private String latestOtp(String phoneE164, String purpose) {
        return transport.capturedOtps().stream()
                .filter(o -> phoneE164.equals(o.destination()) && purpose.equals(o.purpose()))
                .reduce((first, second) -> second)
                .map(PassengerNotificationTransport.SentOtp::plainCode)
                .orElseThrow(() -> new AssertionError("No OTP captured for " + phoneE164 + " / " + purpose));
    }

    private JsonNode expect(String method, String path, String jwt, Object body, int expectedStatus) throws Exception {
        var resp = sendRaw(method, path, jwt, body);
        assertThat(resp.statusCode())
                .as("%s %s body=%s", method, path, resp.body())
                .isEqualTo(expectedStatus);
        if (resp.body() == null || resp.body().isBlank()) return json.createObjectNode();
        return json.readTree(resp.body());
    }

    private HttpResponse<String> sendRaw(String method, String path, String jwt, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json");
        if (jwt != null) {
            b.header("Authorization", "Bearer " + jwt);
        }
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String uniqueDigits(int len) {
        long v = Math.abs(UUID.randomUUID().getMostSignificantBits());
        String s = String.format("%012d", v % 1_000_000_000_000L);
        return s.substring(s.length() - len);
    }

    private static String sha256(String raw) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
    }
}
