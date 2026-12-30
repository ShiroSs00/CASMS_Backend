package com.casms.coreiam;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.*;
import static com.casms.coreiam.PassengerIdentityDtos.*;
import static org.springframework.http.HttpStatus.*;

@Service
class PassengerIdentityService {
    private static final Logger log = LoggerFactory.getLogger(PassengerIdentityService.class);
    private static final int MAX_EMAIL_RETRIES = 5;
    private static final int STALE_PENDING_DELIVERY_SECONDS = 120;
    private static final String ACTIVATION_GENERIC_MESSAGE =
            "Nếu số điện thoại đủ điều kiện, hệ thống sẽ xử lý yêu cầu gửi mã xác minh.";
    private static final String RECOVERY_GENERIC_MESSAGE =
            "Nếu số điện thoại đủ điều kiện, hệ thống sẽ xử lý yêu cầu gửi mã khôi phục mật khẩu.";

    private final CatalogStore store;
    private final JdbcTemplate jdbc;
    private final AccountDirectory directory;
    private final PasswordEncoder encoder;
    private final BookingClock clock;
    private final PassengerNotificationTransport transport;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final TransactionTemplate requiresNewTx;
    private final SecureRandom random = new SecureRandom();
    private final boolean demoSharedPasswordEnabled;
    private final String mobileAppDownloadUrl;
    private final byte[] otpHmacKey;
    private final boolean otpAsyncDelivery;
    private final int otpTtlMinutes;
    private final int otpMaxAttempts;
    private final int otpMaxSendsPerWindow;
    private final int otpWindowMinutes;
    private final int otpResendCooldownSeconds;
    private final int otpMaxSourceSendsPerWindow;
    private final ExecutorService otpDeliveryExecutor;
    private final AtomicReference<Runnable> testActivationMutationHook = new AtomicReference<>(null);

    PassengerIdentityService(
            CatalogStore store,
            JdbcTemplate jdbc,
            AccountDirectory directory,
            PasswordEncoder encoder,
            BookingClock clock,
            PassengerNotificationTransport transport,
            ObjectMapper json,
            PlatformTransactionManager txManager,
            @Value("${coreiam.token-secret}") String tokenSecret,
            @Value("${coreiam.demo.allow-shared-passenger-password:false}") boolean demoSharedPasswordEnabled,
            @Value("${coreiam.mobile.download-url:}") String mobileAppDownloadUrl,
            @Value("${coreiam.otp.async-delivery:true}") boolean otpAsyncDelivery,
            @Value("${coreiam.otp.ttl-minutes:10}") int otpTtlMinutes,
            @Value("${coreiam.otp.max-attempts:5}") int otpMaxAttempts,
            @Value("${coreiam.otp.max-sends-per-window:3}") int otpMaxSendsPerWindow,
            @Value("${coreiam.otp.window-minutes:15}") int otpWindowMinutes,
            @Value("${coreiam.otp.resend-cooldown-seconds:60}") int otpResendCooldownSeconds,
            @Value("${coreiam.otp.max-source-sends-per-window:30}") int otpMaxSourceSendsPerWindow) {
        this.store = store;
        this.jdbc = jdbc;
        this.directory = directory;
        this.encoder = encoder;
        this.clock = clock;
        this.transport = transport;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        if (tokenSecret == null || tokenSecret.isBlank()) {
            throw new IllegalStateException("coreiam.token-secret must be configured for OTP HMAC");
        }
        this.otpHmacKey = deriveSubKey(tokenSecret.getBytes(StandardCharsets.UTF_8), "casms-otp-hmac-v1");
        this.demoSharedPasswordEnabled = demoSharedPasswordEnabled;
        this.mobileAppDownloadUrl = mobileAppDownloadUrl == null ? "" : mobileAppDownloadUrl.trim();
        this.otpAsyncDelivery = otpAsyncDelivery;
        this.otpTtlMinutes = Math.max(1, Math.min(30, otpTtlMinutes));
        this.otpMaxAttempts = Math.max(1, Math.min(10, otpMaxAttempts));
        this.otpMaxSendsPerWindow = Math.max(1, Math.min(10, otpMaxSendsPerWindow));
        this.otpWindowMinutes = Math.max(1, Math.min(60, otpWindowMinutes));
        this.otpResendCooldownSeconds = Math.max(0, Math.min(600, otpResendCooldownSeconds));
        this.otpMaxSourceSendsPerWindow = Math.max(5, Math.min(200, otpMaxSourceSendsPerWindow));
        this.otpDeliveryExecutor = new ThreadPoolExecutor(
                2, 4, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(256),
                r -> {
                    Thread t = new Thread(r, "casms-otp-delivery");
                    t.setDaemon(true);
                    return t;
                });
    }

    @PreDestroy
    void shutdownOtpExecutor() {
        otpDeliveryExecutor.shutdownNow();
    }

    void setTestActivationMutationHook(Runnable hook) {
        testActivationMutationHook.set(hook);
    }

    private static byte[] deriveSubKey(byte[] master, String label) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(master, "HmacSHA256"));
            return mac.doFinal(label.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    // --- 1. Passenger Phone Registration ---

    @Transactional
    PhoneRegistrationResponse registerByPhone(PhoneRegistrationRequest req) {
        if (req == null) throw error(BAD_REQUEST);
        String phone = PhoneNormalizer.normalizeRequired(req.phone());
        validatePasswordPolicy(req.password());
        String email = PhoneNormalizer.normalizeEmailOptional(req.personalEmail());
        String nat = normalizeNationalityOptional(req.nationality());
        String fullName = trimOrNull(req.fullName());
        if (req.dateOfBirth() != null && req.dateOfBirth().isAfter(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")))) {
            throw error(BAD_REQUEST, "INVALID_DATE_OF_BIRTH", "dateOfBirth", "Date of birth cannot be in the future.");
        }

        // Serialize registration vs concurrent auto-provisioning on the same canonical phone
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                Object.class, phone);

        if (directory.byNormalizedPhone(phone) != null || directory.byName(phone) != null) {
            throw error(CONFLICT);
        }

        UUID userId = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status, normalized_phone, phone_verified)
                    VALUES (?, ?, ?, 'PASSENGER', 'ACTIVE', ?, false)
                    """, userId, phone, encoder.encode(req.password()), phone);
            jdbc.update("""
                    INSERT INTO casms_core.passenger_profile(user_id, full_name, date_of_birth, nationality, personal_email)
                    VALUES (?, ?, ?, ?, ?)
                    """, userId, fullName, req.dateOfBirth() == null ? null : Date.valueOf(req.dateOfBirth()), nat, email);
        } catch (DataIntegrityViolationException ex) {
            throw error(CONFLICT);
        }
        return new PhoneRegistrationResponse(userId, phone, phone, false);
    }

    // --- 2. Passenger Personal Profile (Strictly Separate from Immutable Booking Snapshots) ---

    @Transactional(readOnly = true)
    PassengerProfileView getMyProfile(CorePrincipal actor) {
        store.authorize(actor, PASSENGER);
        var acct = directory.byId(actor.id());
        if (acct == null) throw error(UNAUTHORIZED);
        var rows = jdbc.queryForList("SELECT * FROM casms_core.passenger_profile WHERE user_id = ?", actor.id());
        if (rows.isEmpty()) {
            return new PassengerProfileView(acct.id(), acct.username(), acct.normalizedPhone(), acct.phoneVerified(),
                    null, null, null, null, false, 0L);
        }
        var p = rows.getFirst();
        return new PassengerProfileView(
                acct.id(), acct.username(), acct.normalizedPhone(), acct.phoneVerified(),
                string(p, "full_name"),
                p.get("date_of_birth") == null ? null : ((Date) p.get("date_of_birth")).toLocalDate(),
                string(p, "nationality"),
                string(p, "personal_email"),
                Boolean.TRUE.equals(p.get("email_verified")),
                ((Number) p.get("revision")).longValue());
    }

    @Transactional
    PassengerProfileView updateMyProfile(CorePrincipal actor, PassengerProfileUpdateRequest req) {
        store.authorize(actor, PASSENGER);
        if (req == null) throw error(BAD_REQUEST);
        String email = PhoneNormalizer.normalizeEmailOptional(req.personalEmail());
        String nat = normalizeNationalityOptional(req.nationality());
        String fullName = trimOrNull(req.fullName());
        if (req.dateOfBirth() != null && req.dateOfBirth().isAfter(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")))) {
            throw error(BAD_REQUEST, "INVALID_DATE_OF_BIRTH", "dateOfBirth", "Date of birth cannot be in the future.");
        }

        var rows = jdbc.queryForList("SELECT * FROM casms_core.passenger_profile WHERE user_id = ? FOR UPDATE", actor.id());
        if (rows.isEmpty()) {
            if (req.revision() != 0L) throw error(CONFLICT);
            jdbc.update("""
                    INSERT INTO casms_core.passenger_profile(user_id, full_name, date_of_birth, nationality, personal_email)
                    VALUES (?, ?, ?, ?, ?)
                    """, actor.id(), fullName, req.dateOfBirth() == null ? null : Date.valueOf(req.dateOfBirth()), nat, email);
        } else {
            var cur = rows.getFirst();
            long currentRev = ((Number) cur.get("revision")).longValue();
            if (currentRev != req.revision()) throw error(CONFLICT);
            String oldEmail = string(cur, "personal_email");
            boolean emailChanged = (email == null) ? oldEmail != null : !email.equals(oldEmail);
            int updated = jdbc.update("""
                    UPDATE casms_core.passenger_profile
                    SET full_name = ?, date_of_birth = ?, nationality = ?,
                        personal_email = ?,
                        email_verified = CASE WHEN ? THEN false ELSE email_verified END,
                        email_verified_at = CASE WHEN ? THEN NULL ELSE email_verified_at END,
                        updated_at = now()
                    WHERE user_id = ? AND revision = ?
                    """, fullName, req.dateOfBirth() == null ? null : Date.valueOf(req.dateOfBirth()), nat,
                    email, emailChanged, emailChanged, actor.id(), req.revision());
            if (updated != 1) throw error(CONFLICT);
        }
        return getMyProfile(actor);
    }

    // --- 3. Auto-Provisioned Passenger Activation (Independent Phone OTP + Password Setup, Atomic Single-TX) ---

    void activatePassengerAccount(PassengerActivationRequest req) {
        if (req == null) throw error(BAD_REQUEST);
        String phone = PhoneNormalizer.normalizeRequired(req.phone());
        validatePasswordPolicy(req.password());
        if (req.otpCode() == null || req.otpCode().isBlank()) throw error(BAD_REQUEST);
        String encodedPassword = encoder.encode(req.password());

        HttpStatus outcome = tx.execute(status -> {
            // Consistent lock order: canonical phone advisory lock -> app_user row lock -> challenge row lock
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, phone);

            var acct = directory.byNormalizedPhone(phone);
            if (acct == null || acct.role() != PASSENGER || !"PENDING".equals(acct.status())) {
                return BAD_REQUEST;
            }
            if (jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", acct.id()) != 1) {
                return BAD_REQUEST;
            }
            acct = directory.byId(acct.id());
            if (acct == null || acct.role() != PASSENGER || !"PENDING".equals(acct.status())
                    || !phone.equals(acct.normalizedPhone())) {
                return BAD_REQUEST;
            }

            UUID userId = acct.id();
            long authVersion = acct.authVersion();
            return verifyAndConsumeInCurrentTx(userId, "ACTIVATION_VERIFY", null, phone, authVersion, req.otpCode(), () -> {
                Runnable hook = testActivationMutationHook.get();
                if (hook != null) {
                    hook.run();
                }
                Instant now = clock.now();
                int updated = jdbc.update("""
                        UPDATE casms_core.app_user
                        SET password_hash = ?, status = 'ACTIVE', phone_verified = true, phone_verified_at = ?
                        WHERE id = ? AND role = 'PASSENGER' AND status = 'PENDING'
                        """, encodedPassword, Timestamp.from(now), userId);
                if (updated != 1) {
                    throw new IllegalStateException("Expected exactly 1 PENDING PASSENGER account update");
                }
                // Clean up any legacy PASSENGER_AUTO_PROVISION marker rows
                jdbc.update("DELETE FROM casms_core.user_invite WHERE user_id = ?", userId);
                // Revoke any other pending activation challenges
                jdbc.update("""
                        UPDATE casms_core.identity_verification_challenge
                        SET status = 'REVOKED'
                        WHERE user_id = ? AND purpose = 'ACTIVATION_VERIFY' AND status IN ('PENDING_DELIVERY', 'ACTIVE')
                        """, userId);
                // BE-R3-18 (S5-08): Activate all pending links belonging to CONFIRMED bookings for this user
                jdbc.update("""
                        UPDATE casms_core.booking_passenger_account_link l
                        SET link_status = 'ACTIVE', verified_at = ?, updated_at = ?
                        FROM casms_core.booking b
                        WHERE l.booking_id = b.id
                          AND b.booking_status = 'CONFIRMED'
                          AND l.linked_user_id = ?
                          AND l.link_kind IN ('AUTO_PROVISIONED', 'EXISTING_ACCOUNT')
                          AND l.link_status = 'PENDING_VERIFICATION'
                        """, Timestamp.from(now), Timestamp.from(now), userId);
            });
        });

        if (outcome != null) {
            throw error(outcome);
        }
    }

    // IAM-R02: Unified first-request & resend activation OTP endpoint (generic 200, uniform rate-limit, 3-phase delivery)
    GenericRecoveryResponse resendPassengerActivation(ForgotPasswordRequest req) {
        return resendPassengerActivation(req, null);
    }

    GenericRecoveryResponse resendPassengerActivation(ForgotPasswordRequest req, String sourceKey) {
        if (req == null) throw error(BAD_REQUEST);
        String phone = PhoneNormalizer.normalizeRequired(req.phone());
        requestSelfServiceOtp(phone, sourceKey, "ACTIVATION_VERIFY", "PENDING");
        return new GenericRecoveryResponse(true, ACTIVATION_GENERIC_MESSAGE);
    }

    // --- 4. Forgot Password & Reset Password (Generic Response, Zero Enumeration, Atomic Single-TX) ---

    GenericRecoveryResponse requestPasswordRecovery(ForgotPasswordRequest req) {
        return requestPasswordRecovery(req, null);
    }

    GenericRecoveryResponse requestPasswordRecovery(ForgotPasswordRequest req, String sourceKey) {
        if (req == null) throw error(BAD_REQUEST);
        String phone = PhoneNormalizer.normalizeRequired(req.phone());
        requestSelfServiceOtp(phone, sourceKey, "PASSWORD_RECOVERY", "ACTIVE");
        return new GenericRecoveryResponse(true, RECOVERY_GENERIC_MESSAGE);
    }

    void resetPassword(ResetPasswordRequest req) {
        if (req == null) throw error(BAD_REQUEST);
        String phone = PhoneNormalizer.normalizeRequired(req.phone());
        validatePasswordPolicy(req.newPassword());
        if (req.code() == null || req.code().isBlank()) throw error(BAD_REQUEST);
        String encodedPassword = encoder.encode(req.newPassword());

        HttpStatus outcome = tx.execute(status -> {
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, phone);

            var acct = directory.byNormalizedPhone(phone);
            if (acct == null || acct.role() != PASSENGER || !"ACTIVE".equals(acct.status())) {
                return BAD_REQUEST;
            }
            if (jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", acct.id()) != 1) {
                return BAD_REQUEST;
            }
            acct = directory.byId(acct.id());
            if (acct == null || acct.role() != PASSENGER || !"ACTIVE".equals(acct.status())
                    || !phone.equals(acct.normalizedPhone())) {
                return BAD_REQUEST;
            }

            UUID userId = acct.id();
            long authVersion = acct.authVersion();
            return verifyAndConsumeInCurrentTx(userId, "PASSWORD_RECOVERY", null, phone, authVersion, req.code(), () -> {
                // Updating password_hash fires bump_account_version() trigger -> invalidates all old JWTs!
                int updated = jdbc.update("""
                        UPDATE casms_core.app_user
                        SET password_hash = ?
                        WHERE id = ? AND role = 'PASSENGER' AND status = 'ACTIVE'
                        """, encodedPassword, userId);
                if (updated != 1) {
                    throw new IllegalStateException("Expected exactly 1 ACTIVE PASSENGER password update");
                }
                jdbc.update("""
                        UPDATE casms_core.identity_verification_challenge
                        SET status = 'REVOKED'
                        WHERE user_id = ? AND purpose = 'PASSWORD_RECOVERY' AND status IN ('PENDING_DELIVERY', 'ACTIVE')
                        """, userId);
            });
        });

        if (outcome != null) {
            throw error(outcome);
        }
    }

    // --- 5. Existing Account Booking Association & Historical Trip Claim ---

    @Transactional
    ClaimRequestResponse requestBookingClaim(CorePrincipal actor, ClaimRequest req) {
        store.authorize(actor, PASSENGER);
        if (req == null || req.bookingCode() == null || req.bookingCode().isBlank()) throw error(BAD_REQUEST);
        var acct = directory.byId(actor.id());
        if (acct == null || acct.normalizedPhone() == null) {
            throw error(CONFLICT); // Must have canonical phone identity to claim trips
        }

        UUID targetPassengerId = req.bookingPassengerId();
        var bookingRows = jdbc.queryForList(
                "SELECT id, cruise_id, booking_status FROM casms_core.booking WHERE booking_code = ?",
                req.bookingCode().trim());
        if (bookingRows.isEmpty()) throw error(NOT_FOUND);
        UUID bookingId = uuid(bookingRows.getFirst(), "id");
        if (!"CONFIRMED".equals(string(bookingRows.getFirst(), "booking_status"))) {
            throw error(CONFLICT);
        }

        var profRows = jdbc.queryForList("SELECT date_of_birth FROM casms_core.passenger_profile WHERE user_id = ?", actor.id());
        LocalDate profDob = (!profRows.isEmpty() && profRows.getFirst().get("date_of_birth") != null)
                ? ((Date) profRows.getFirst().get("date_of_birth")).toLocalDate() : null;

        if (targetPassengerId == null) {
            // BE-29: Collect ALL phone-matching passengers; never blindly pick first row if ambiguous!
            var paxRows = jdbc.queryForList(
                    "SELECT id, contact_phone, date_of_birth FROM casms_core.booking_passenger WHERE booking_id = ?", bookingId);
            List<UUID> phoneMatches = new ArrayList<>();
            List<UUID> eligible = new ArrayList<>();
            List<UUID> actorPending = new ArrayList<>();
            for (var pr : paxRows) {
                var norm = PhoneNormalizer.tryNormalize(string(pr, "contact_phone"));
                if (norm.isEmpty() || !norm.get().equals(acct.normalizedPhone())) continue;
                UUID pid = uuid(pr, "id");
                phoneMatches.add(pid);
                if (profDob != null && pr.get("date_of_birth") != null) {
                    LocalDate paxDob = ((Date) pr.get("date_of_birth")).toLocalDate();
                    if (!profDob.equals(paxDob)) continue;
                }
                var links = jdbc.queryForList("""
                        SELECT linked_user_id, link_status FROM casms_core.booking_passenger_account_link
                        WHERE booking_passenger_id = ?
                        """, pid);
                boolean blocked = false;
                boolean isActorPending = false;
                for (var lk : links) {
                    String st = string(lk, "link_status");
                    UUID lu = uuid(lk, "linked_user_id");
                    if ("IDENTITY_CONFLICT".equals(st)) {
                        blocked = true;
                        break;
                    }
                    if (("ACTIVE".equals(st) || "PENDING_VERIFICATION".equals(st)) && lu != null && !lu.equals(actor.id())) {
                        blocked = true;
                        break;
                    }
                    if ("PENDING_VERIFICATION".equals(st) && actor.id().equals(lu)) {
                        isActorPending = true;
                    }
                }
                if (blocked) continue;
                eligible.add(pid);
                if (isActorPending) actorPending.add(pid);
            }
            if (phoneMatches.isEmpty()) throw error(NOT_FOUND);
            if (actorPending.size() == 1) {
                targetPassengerId = actorPending.getFirst();
            } else if (eligible.size() == 1) {
                targetPassengerId = eligible.getFirst();
            } else {
                // Either 0 eligible (identity conflict / linked to another user) or >1 ambiguous matches -> manual support
                throw error(CONFLICT);
            }
        } else {
            var pax = store.one("SELECT id, contact_phone, date_of_birth FROM casms_core.booking_passenger WHERE id = ? AND booking_id = ?",
                    targetPassengerId, bookingId);
            var norm = PhoneNormalizer.tryNormalize(string(pax, "contact_phone"));
            if (norm.isEmpty() || !norm.get().equals(acct.normalizedPhone())) {
                throw error(FORBIDDEN);
            }
        }

        // P041-R04: Verify identity consistency (DOB match against profile when present) before permitting historical claim!
        var targetPaxRow = store.one("SELECT date_of_birth FROM casms_core.booking_passenger WHERE id = ?", targetPassengerId);
        if (profDob != null && targetPaxRow.get("date_of_birth") != null) {
            LocalDate paxDob = ((Date) targetPaxRow.get("date_of_birth")).toLocalDate();
            if (!profDob.equals(paxDob)) {
                throw error(CONFLICT); // Historical identity mismatch -> requires manual review
            }
        }

        // Reject if IDENTITY_CONFLICT, already actively linked to ANOTHER user, or already ACTIVE for this actor (BE-R3-16)
        var existingLinks = jdbc.queryForList("""
                SELECT linked_user_id, link_status FROM casms_core.booking_passenger_account_link
                WHERE booking_passenger_id = ? AND link_status IN ('ACTIVE','PENDING_VERIFICATION','IDENTITY_CONFLICT')
                """, targetPassengerId);
        for (var lk : existingLinks) {
            String st = string(lk, "link_status");
            UUID linked = uuid(lk, "linked_user_id");
            if ("IDENTITY_CONFLICT".equals(st) || (linked != null && !linked.equals(actor.id()))) {
                throw error(CONFLICT);
            }
            if ("ACTIVE".equals(st) && actor.id().equals(linked)) {
                throw error(CONFLICT, "ALREADY_LINKED", "bookingPassengerId",
                        "Passenger is already actively linked to your account.");
            }
        }

        try {
            var ch = issueAndDeliverSynchronously(actor.id(), "BOOKING_CLAIM", targetPassengerId,
                    "PHONE_OTP", acct.normalizedPhone(), "ACTIVE", true);
            return new ClaimRequestResponse(ch.challengeId(), targetPassengerId, PhoneNormalizer.maskPhone(acct.normalizedPhone()), ch.expiresAt());
        } catch (PassengerNotificationTransport.ProviderNotConfiguredException
                 | PassengerNotificationTransport.DeliveryFailedException ex) {
            throw error(SERVICE_UNAVAILABLE);
        }
    }

    ClaimVerifyResponse verifyBookingClaim(CorePrincipal actor, ClaimVerifyRequest req) {
        store.authorize(actor, PASSENGER);
        if (req == null || req.bookingPassengerId() == null || req.otpCode() == null || req.otpCode().isBlank()) {
            throw error(BAD_REQUEST);
        }

        var responseHolder = new AtomicReference<ClaimVerifyResponse>();
        HttpStatus outcome = tx.execute(status -> {
            var acct = directory.byId(actor.id());
            if (acct == null || acct.role() != PASSENGER || !"ACTIVE".equals(acct.status()) || acct.normalizedPhone() == null) {
                return CONFLICT;
            }
            String phone = acct.normalizedPhone();
            // Consistent lock order: canonical phone -> claim target -> app_user row
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, phone);
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-claim:' || ?, 0))",
                    Object.class, req.bookingPassengerId().toString());
            if (jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", actor.id()) != 1) {
                return CONFLICT;
            }
            acct = directory.byId(actor.id());
            if (acct == null || !"ACTIVE".equals(acct.status()) || !phone.equals(acct.normalizedPhone())) {
                return CONFLICT;
            }

            return verifyAndConsumeInCurrentTx(actor.id(), "BOOKING_CLAIM", req.bookingPassengerId(),
                    phone, acct.authVersion(), req.otpCode(), () -> {
                        var pax = store.one("""
                                SELECT bp.id, bp.booking_id, b.cruise_id, bp.contact_phone, bp.date_of_birth
                                FROM casms_core.booking_passenger bp
                                JOIN casms_core.booking b ON b.id = bp.booking_id
                                WHERE bp.id = ? AND b.booking_status = 'CONFIRMED'
                                """, req.bookingPassengerId());
                        UUID bookingId = uuid(pax, "booking_id");
                        UUID cruiseId = uuid(pax, "cruise_id");
                        Instant now = clock.now();

                        // BE-R3-16: Re-verify DOB consistency against profile under lock
                        var profRows = jdbc.queryForList(
                                "SELECT date_of_birth FROM casms_core.passenger_profile WHERE user_id = ?", actor.id());
                        if (!profRows.isEmpty() && profRows.getFirst().get("date_of_birth") != null
                                && pax.get("date_of_birth") != null) {
                            LocalDate profDob = ((Date) profRows.getFirst().get("date_of_birth")).toLocalDate();
                            LocalDate paxDob = ((Date) pax.get("date_of_birth")).toLocalDate();
                            if (!profDob.equals(paxDob)) {
                                throw error(CONFLICT);
                            }
                        }

                        // Mark phone verified on account once passenger proves OTP possession
                        jdbc.update("""
                                UPDATE casms_core.app_user
                                SET phone_verified = true, phone_verified_at = COALESCE(phone_verified_at, ?)
                                WHERE id = ? AND status = 'ACTIVE'
                                """, Timestamp.from(now), actor.id());

                        var links = jdbc.queryForList("""
                                SELECT id, linked_user_id, link_kind, link_status
                                FROM casms_core.booking_passenger_account_link
                                WHERE booking_passenger_id = ? AND link_status IN ('PENDING_VERIFICATION','ACTIVE','IDENTITY_CONFLICT')
                                FOR UPDATE
                                """, req.bookingPassengerId());
                        String linkKind;
                        if (!links.isEmpty()) {
                            var existing = links.getFirst();
                            if ("IDENTITY_CONFLICT".equals(string(existing, "link_status"))) {
                                throw error(CONFLICT);
                            }
                            UUID linkedUser = uuid(existing, "linked_user_id");
                            if (linkedUser != null && !linkedUser.equals(actor.id())) {
                                throw error(CONFLICT);
                            }
                            linkKind = string(existing, "link_kind");
                            jdbc.update("""
                                    UPDATE casms_core.booking_passenger_account_link
                                    SET link_status = 'ACTIVE', provisioning_status = 'ALREADY_EXISTS',
                                        verified_at = ?, updated_at = ?
                                    WHERE id = ?
                                    """, Timestamp.from(now), Timestamp.from(now), uuid(existing, "id"));
                        } else {
                            linkKind = "CLAIMED_HISTORICAL";
                            jdbc.update("""
                                    INSERT INTO casms_core.booking_passenger_account_link(
                                        id, booking_id, booking_passenger_id, cruise_id, linked_user_id,
                                        normalized_phone_snapshot, link_kind, link_status, provisioning_status,
                                        provenance, verified_at, created_at, updated_at)
                                    VALUES (?, ?, ?, ?, ?, ?, 'CLAIMED_HISTORICAL', 'ACTIVE', 'ALREADY_EXISTS',
                                            'HISTORICAL_CLAIM', ?, ?, ?)
                                    """, UUID.randomUUID(), bookingId, req.bookingPassengerId(), cruiseId, actor.id(),
                                    phone, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
                        }
                        responseHolder.set(new ClaimVerifyResponse(req.bookingPassengerId(), bookingId, linkKind, "ACTIVE", now));
                    });
        });

        if (outcome != null) {
            throw error(outcome);
        }
        return responseHolder.get();
    }

    // --- 6. Post-Payment Durable Provisioning & Email Outbox Execution (P04.1-05, P04.1-07) ---

    private record PendingClaimDispatch(UUID userId, UUID paxId, String normPhone) {}
    private record ProvisioningTxResult(BookingProvisioningStatusView status, List<PendingClaimDispatch> claimDispatches) {}

    void processProvisioningTaskSafe(UUID bookingId) {
        ProvisioningTxResult res;
        try {
            // P041-R08: Explicit TransactionTemplate(REQUIRES_NEW) avoids Spring self-invocation proxy bypass!
            res = requiresNewTx.execute(st -> processProvisioningForBookingInternal(bookingId));
        } catch (Exception ex) {
            log.warn("Post-payment provisioning deferred for retry on bookingId={}: {}", bookingId, ex.getMessage());
            markTaskRetryable(bookingId, ex.getMessage());
            return;
        }
        if (res != null) {
            dispatchClaimOtpsIsolated(res.claimDispatches());
        }
    }

    void markTaskRetryable(UUID bookingId, String reason) {
        String sanitized = reason == null ? "Provisioning error" : reason.substring(0, Math.min(390, reason.length()));
        requiresNewTx.executeWithoutResult(st -> jdbc.update("""
                UPDATE casms_core.passenger_provisioning_task
                SET status = 'FAILED_RETRYABLE', attempt_count = attempt_count + 1,
                    last_error = ?, last_attempt_at = ?
                WHERE booking_id = ? AND status <> 'COMPLETED'
                """, sanitized, Timestamp.from(clock.now()), bookingId));
    }

    BookingProvisioningStatusView processProvisioningForBooking(UUID bookingId) {
        ProvisioningTxResult res = requiresNewTx.execute(st -> processProvisioningForBookingInternal(bookingId));
        if (res != null) {
            dispatchClaimOtpsIsolated(res.claimDispatches());
            return res.status();
        }
        return loadProvisioningStatus(bookingId);
    }

    private void dispatchClaimOtpsIsolated(List<PendingClaimDispatch> dispatches) {
        if (dispatches == null || dispatches.isEmpty()) return;
        for (var d : dispatches) {
            try {
                issueAndDeliverSynchronously(d.userId(), "BOOKING_CLAIM", d.paxId(), "PHONE_OTP", d.normPhone(), "ACTIVE");
            } catch (RuntimeException ex) {
                // IAM-R02-10: Isolate all OTP provider/throttle errors from booking & payment confirmation
                log.warn("BOOKING_CLAIM OTP deferred ({}) for userId={}", ex.getClass().getSimpleName(), d.userId());
            }
        }
    }

    private ProvisioningTxResult processProvisioningForBookingInternal(UUID bookingId) {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-prov:' || ?, 0))",
                Object.class, bookingId.toString());

        var b = store.one("""
                SELECT b.id, b.booking_code, b.cruise_id, b.booker_user_id, b.booking_status, b.payment_status,
                       b.booker_contact_email, c.title AS cruise_title, c.departure_at, c.return_at
                FROM casms_core.booking b
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                WHERE b.id = ?
                """, bookingId);
        if (!"CONFIRMED".equals(string(b, "booking_status")) || !"PAID".equals(string(b, "payment_status"))) {
            throw error(CONFLICT); // NEVER provision unpaid/unconfirmed bookings!
        }

        Instant now = clock.now();
        // Ensure durable task row exists
        jdbc.update("""
                INSERT INTO casms_core.passenger_provisioning_task(id, booking_id, status, attempt_count, last_attempt_at, created_at)
                VALUES (?, ?, 'PENDING', 0, ?, ?)
                ON CONFLICT (booking_id) DO NOTHING
                """, UUID.randomUUID(), bookingId, Timestamp.from(now), Timestamp.from(now));

        UUID cruiseId = uuid(b, "cruise_id");
        UUID bookerId = uuid(b, "booker_user_id");
        var booker = directory.byId(bookerId);
        String bookerPhone = booker != null ? booker.normalizedPhone() : null;

        var passengers = jdbc.queryForList("""
                SELECT id, full_name, date_of_birth, nationality, contact_phone
                FROM casms_core.booking_passenger
                WHERE booking_id = ?
                ORDER BY id
                """, bookingId);

        List<Map<String, Object>> emailSummaryPassengers = new ArrayList<>();
        List<PendingClaimDispatch> claimDispatches = new ArrayList<>();
        Set<UUID> claimedUsersInBooking = new HashSet<>();
        LocalDate departureDate = ((Timestamp) b.get("departure_at")).toInstant()
                .atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();

        for (var p : passengers) {
            UUID paxId = uuid(p, "id");
            String fullName = string(p, "full_name");
            LocalDate dob = ((Date) p.get("date_of_birth")).toLocalDate();
            String nat = string(p, "nationality");
            String rawPhone = string(p, "contact_phone");
            boolean hasRawPhone = rawPhone != null && !rawPhone.isBlank();
            String normPhone = PhoneNormalizer.tryNormalize(rawPhone).orElse(null);

            // Idempotency: check if an effective link already exists for this booking_passenger
            var existingLink = jdbc.queryForList("""
                    SELECT linked_user_id, link_kind, link_status, provisioning_status, normalized_phone_snapshot
                    FROM casms_core.booking_passenger_account_link
                    WHERE booking_passenger_id = ? AND link_status IN ('PENDING_VERIFICATION','ACTIVE','IDENTITY_CONFLICT')
                    """, paxId);
            if (!existingLink.isEmpty()) {
                var el = existingLink.getFirst();
                UUID existingUid = uuid(el, "linked_user_id");
                if (existingUid != null) claimedUsersInBooking.add(existingUid);
                emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, string(el, "normalized_phone_snapshot"),
                        string(el, "provisioning_status")));
                continue;
            }

            if (normPhone == null) {
                int ageAtDeparture = Period.between(dob, departureDate).getYears();
                if (!hasRawPhone && ageAtDeparture < 18) {
                    // P041-R05: Child (< 18) without personal phone -> MANAGED_COMPANION (zero fake app_user!)
                    jdbc.update("""
                            INSERT INTO casms_core.booking_passenger_account_link(
                                id, booking_id, booking_passenger_id, cruise_id, linked_user_id,
                                managed_by_booker_id, normalized_phone_snapshot, link_kind, link_status,
                                provisioning_status, provenance, verified_at, created_at, updated_at)
                            VALUES (?, ?, ?, ?, NULL, ?, NULL, 'MANAGED_COMPANION', 'ACTIVE',
                                    'MANAGED_COMPANION', 'PAYMENT_CONFIRMATION', ?, ?, ?)
                            """, UUID.randomUUID(), bookingId, paxId, cruiseId, bookerId,
                            Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
                    emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, null, "MANAGED_COMPANION"));
                } else {
                    // P041-R05: Adult without phone OR invalid phone -> UNLINKED_ADULT (NEVER auto-managed child, zero fake account!)
                    String note = hasRawPhone ? "Invalid contact phone format" : "Adult passenger without personal phone";
                    jdbc.update("""
                            INSERT INTO casms_core.booking_passenger_account_link(
                                id, booking_id, booking_passenger_id, cruise_id, linked_user_id,
                                managed_by_booker_id, normalized_phone_snapshot, link_kind, link_status,
                                provisioning_status, provenance, conflict_reason, created_at, updated_at)
                            VALUES (?, ?, ?, ?, NULL, NULL, NULL, 'UNLINKED_ADULT', 'PENDING_VERIFICATION',
                                    'VERIFICATION_REQUIRED', 'PAYMENT_CONFIRMATION', ?, ?, ?)
                            """, UUID.randomUUID(), bookingId, paxId, cruiseId, note,
                            Timestamp.from(now), Timestamp.from(now));
                    emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, null, "VERIFICATION_REQUIRED"));
                }
                continue;
            }

            // Serialize per canonical phone across concurrent bookings/registrations
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, normPhone);

            if (bookerPhone != null && bookerPhone.equals(normPhone)) {
                // P041-R06 & R09: Verify booker DOB consistency & prevent linking booker to multiple passengers in same booking!
                var bookerProf = jdbc.queryForList(
                        "SELECT date_of_birth FROM casms_core.passenger_profile WHERE user_id = ?", bookerId);
                boolean dobMismatch = !bookerProf.isEmpty() && bookerProf.getFirst().get("date_of_birth") != null
                        && !((Date) bookerProf.getFirst().get("date_of_birth")).toLocalDate().equals(dob);
                if (dobMismatch || !claimedUsersInBooking.add(bookerId)) {
                    insertConflictLink(bookingId, paxId, cruiseId, normPhone,
                            dobMismatch ? "Booker phone entered on passenger with different date of birth"
                                    : "Duplicate passenger sharing booker phone in same booking", now);
                    emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, normPhone, "IDENTITY_CONFLICT"));
                    continue;
                }
                jdbc.update("""
                        INSERT INTO casms_core.booking_passenger_account_link(
                            id, booking_id, booking_passenger_id, cruise_id, linked_user_id,
                            normalized_phone_snapshot, link_kind, link_status, provisioning_status,
                            provenance, verified_at, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'BOOKER_SELF', 'ACTIVE', 'ALREADY_EXISTS',
                                'PAYMENT_CONFIRMATION', ?, ?, ?)
                        """, UUID.randomUUID(), bookingId, paxId, cruiseId, bookerId, normPhone,
                        Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
                emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, normPhone, "ALREADY_EXISTS"));
                continue;
            }

            var existingUser = directory.byNormalizedPhone(normPhone);
            if (existingUser != null) {
                if (!claimedUsersInBooking.add(existingUser.id())) {
                    insertConflictLink(bookingId, paxId, cruiseId, normPhone,
                            "Duplicate passenger sharing the same phone in one booking", now);
                    emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, normPhone, "IDENTITY_CONFLICT"));
                    continue;
                }
                // Case 3: Existing Account Reuse or Conflict (NEVER reset password, NEVER auto-enable DISABLED, NEVER touch non-PASSENGER!)
                if (existingUser.role() != PASSENGER) {
                    insertConflictLink(bookingId, paxId, cruiseId, normPhone,
                            "Phone belongs to non-passenger role " + existingUser.role(), now);
                    emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, normPhone, "IDENTITY_CONFLICT"));
                    continue;
                }
                if ("DISABLED".equals(existingUser.status())) {
                    insertConflictLink(bookingId, paxId, cruiseId, normPhone,
                            "Existing passenger account is DISABLED", now);
                    emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, normPhone, "IDENTITY_CONFLICT"));
                    continue;
                }
                // Check DOB consistency against existing passenger_profile if present
                var profRows = jdbc.queryForList(
                        "SELECT date_of_birth FROM casms_core.passenger_profile WHERE user_id = ?", existingUser.id());
                if (!profRows.isEmpty() && profRows.getFirst().get("date_of_birth") != null) {
                    LocalDate existingDob = ((Date) profRows.getFirst().get("date_of_birth")).toLocalDate();
                    if (!existingDob.equals(dob)) {
                        insertConflictLink(bookingId, paxId, cruiseId, normPhone,
                                "Date of birth does not match existing passenger profile", now);
                        emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, normPhone, "IDENTITY_CONFLICT"));
                        continue;
                    }
                }
                // Valid existing PASSENGER -> create PENDING_VERIFICATION link & defer BOOKING_CLAIM OTP outside payment TX
                jdbc.update("""
                        INSERT INTO casms_core.booking_passenger_account_link(
                            id, booking_id, booking_passenger_id, cruise_id, linked_user_id,
                            normalized_phone_snapshot, link_kind, link_status, provisioning_status,
                            provenance, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'EXISTING_ACCOUNT', 'PENDING_VERIFICATION', 'VERIFICATION_REQUIRED',
                                'PAYMENT_CONFIRMATION', ?, ?)
                        """, UUID.randomUUID(), bookingId, paxId, cruiseId, existingUser.id(), normPhone,
                        Timestamp.from(now), Timestamp.from(now));
                if ("ACTIVE".equals(existingUser.status())) {
                    claimDispatches.add(new PendingClaimDispatch(existingUser.id(), paxId, normPhone));
                }
                emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, normPhone, "ALREADY_EXISTS"));
            } else {
                // Case 4: Brand-New Passenger Account (PENDING, password_hash NULL; passenger requests OTP on demand)
                UUID newUserId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO casms_core.app_user(id, username, password_hash, role, status, normalized_phone, phone_verified)
                        VALUES (?, ?, NULL, 'PASSENGER', 'PENDING', ?, false)
                        """, newUserId, normPhone, normPhone);
                jdbc.update("""
                        INSERT INTO casms_core.passenger_profile(user_id, full_name, date_of_birth, nationality)
                        VALUES (?, ?, ?, ?)
                        """, newUserId, fullName, Date.valueOf(dob), nat);

                // Keep non-usable PASSENGER_AUTO_PROVISION marker for legacy compatibility (generic /api/auth/activate always 403 for PASSENGER)
                String inviteSecret = randomUrlToken();
                jdbc.update("INSERT INTO casms_core.user_invite(token_hash, user_id, expires_at, invite_purpose) VALUES (?, ?, ?, 'PASSENGER_AUTO_PROVISION')",
                        sha256Hex(inviteSecret), newUserId, Timestamp.from(now.plus(Duration.ofHours(24))));
                claimedUsersInBooking.add(newUserId);

                jdbc.update("""
                        INSERT INTO casms_core.booking_passenger_account_link(
                            id, booking_id, booking_passenger_id, cruise_id, linked_user_id,
                            normalized_phone_snapshot, link_kind, link_status, provisioning_status,
                            provenance, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'AUTO_PROVISIONED', 'PENDING_VERIFICATION', 'PROVISIONED',
                                'PAYMENT_CONFIRMATION', ?, ?)
                        """, UUID.randomUUID(), bookingId, paxId, cruiseId, newUserId, normPhone,
                        Timestamp.from(now), Timestamp.from(now));

                // IAM-R02: Do NOT call SMS gateway inline during payment confirmation; passenger requests OTP via self-service when ready.
                emailSummaryPassengers.add(sanitizedEmailPassenger(fullName, normPhone, "PROVISIONED"));
            }
        }

        // Enqueue deduplicated booker summary email (if booker has valid contact email)
        String recipientEmail = resolveBookerEmail(b, bookerId);
        if (recipientEmail != null) {
            String dedupeKey = "BOOKING_ACCOUNT_SUMMARY:" + bookingId;
            String bookingCode = string(b, "booking_code");
            String cruiseTitle = string(b, "cruise_title");
            String subject = "[CASMS] Booking Confirmed & Passenger Account Summary - " + bookingCode;
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("bookingCode", bookingCode);
            payload.put("cruiseTitle", cruiseTitle);
            payload.put("departureAt", ((Timestamp) b.get("departure_at")).toInstant().toString());
            payload.put("returnAt", ((Timestamp) b.get("return_at")).toInstant().toString());
            payload.put("bookingStatus", "CONFIRMED");
            payload.put("passengers", emailSummaryPassengers);
            if (!mobileAppDownloadUrl.isBlank()) {
                payload.put("mobileAppUrl", mobileAppDownloadUrl);
            }
            String payloadJson;
            try {
                payloadJson = json.writeValueAsString(payload);
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            UUID outboxId = UUID.randomUUID();
            int inserted = jdbc.update("""
                    INSERT INTO casms_core.email_notification_outbox(
                        id, dedupe_key, booking_id, recipient_email, template_type, subject,
                        sanitized_payload, status, retry_count, next_attempt_at, created_at)
                    VALUES (?, ?, ?, ?, 'BOOKING_ACCOUNT_SUMMARY', ?, CAST(? AS jsonb), 'PENDING', 0, ?, ?)
                    ON CONFLICT (dedupe_key) DO NOTHING
                    """, outboxId, dedupeKey, bookingId, recipientEmail, subject, payloadJson,
                    Timestamp.from(now), Timestamp.from(now));
            if (inserted == 1) {
                attemptEmailDelivery(outboxId, recipientEmail, "BOOKING_ACCOUNT_SUMMARY", subject, payloadJson);
            }
        }

        jdbc.update("""
                UPDATE casms_core.passenger_provisioning_task
                SET status = 'COMPLETED', attempt_count = attempt_count + 1,
                    last_error = NULL, last_attempt_at = ?, completed_at = COALESCE(completed_at, ?)
                WHERE booking_id = ?
                """, Timestamp.from(now), Timestamp.from(now), bookingId);

        return new ProvisioningTxResult(loadProvisioningStatus(bookingId), List.copyOf(claimDispatches));
    }

    @Scheduled(fixedDelayString = "${coreiam.notifications.retry-poll-ms:60000}")
    @Transactional
    void retryPendingOutboxAndProvisioning() {
        Instant now = clock.now();
        // Prune expired OTP rate-limit events and fail stale PENDING_DELIVERY challenges
        jdbc.update("DELETE FROM casms_core.otp_rate_limit_event WHERE expires_at <= ?", Timestamp.from(now));
        jdbc.update("""
                UPDATE casms_core.identity_verification_challenge
                SET status = 'DELIVERY_FAILED',
                    delivery_error = COALESCE(delivery_error, 'Delivery timed out / stale pending')
                WHERE status = 'PENDING_DELIVERY'
                  AND created_at <= ?
                """, Timestamp.from(now.minusSeconds(STALE_PENDING_DELIVERY_SECONDS)));

        var tasks = jdbc.queryForList("""
                SELECT booking_id FROM casms_core.passenger_provisioning_task
                WHERE status IN ('PENDING','FAILED_RETRYABLE') AND attempt_count < 5
                ORDER BY created_at ASC LIMIT 20
                """);
        for (var t : tasks) {
            processProvisioningTaskSafe(uuid(t, "booking_id"));
        }
        var emails = jdbc.queryForList("""
                SELECT id, recipient_email, template_type, subject, sanitized_payload::text AS payload
                FROM casms_core.email_notification_outbox
                WHERE status IN ('PENDING','FAILED_RETRYABLE') AND retry_count < ? AND next_attempt_at <= ?
                ORDER BY created_at ASC LIMIT 20
                """, MAX_EMAIL_RETRIES, Timestamp.from(now));
        for (var e : emails) {
            attemptEmailDelivery(uuid(e, "id"), string(e, "recipient_email"),
                    string(e, "template_type"), string(e, "subject"), string(e, "payload"));
        }
    }

    @Transactional
    BookingProvisioningStatusView retryProvisioningManual(CorePrincipal actor, UUID bookingId) {
        store.authorize(actor, OPERATIONS_MANAGER, ADMIN);
        var res = processProvisioningForBooking(bookingId);
        // Also retry pending/failed email outbox for this booking
        var emails = jdbc.queryForList("""
                SELECT id, recipient_email, template_type, subject, sanitized_payload::text AS payload
                FROM casms_core.email_notification_outbox
                WHERE booking_id = ? AND status IN ('PENDING','FAILED_RETRYABLE') AND retry_count < ?
                """, bookingId, MAX_EMAIL_RETRIES);
        for (var e : emails) {
            attemptEmailDelivery(uuid(e, "id"), string(e, "recipient_email"),
                    string(e, "template_type"), string(e, "subject"), string(e, "payload"));
        }
        return loadProvisioningStatus(bookingId);
    }

    @Transactional(readOnly = true)
    BookingProvisioningStatusView getBookingProvisioningStatus(CorePrincipal actor, UUID bookingId) {
        store.authorize(actor, PASSENGER, OPERATIONS_MANAGER, ADMIN);
        var b = store.one("SELECT booker_user_id FROM casms_core.booking WHERE id = ?", bookingId);
        if (actor.role() == PASSENGER && !actor.id().equals(uuid(b, "booker_user_id"))) {
            throw error(FORBIDDEN);
        }
        return loadProvisioningStatus(bookingId);
    }

    // --- 7. Personal Scoped Passenger Trips (P04.1-11 & P04.2 Foundation) ---

    @Transactional(readOnly = true)
    List<PersonalTripView> listMyPersonalTrips(CorePrincipal actor) {
        return listMyPersonalTrips(actor, null, null, null, null, null, null);
    }

    @Transactional(readOnly = true)
    List<PersonalTripView> listMyPersonalTrips(CorePrincipal actor, String phase, LocalDate from, LocalDate to,
                                               String q, Integer page, Integer size) {
        store.authorize(actor, PASSENGER);
        if (from != null && to != null && from.isAfter(to)) throw error(BAD_REQUEST);
        if (page != null && page < 0) throw error(BAD_REQUEST);
        if (size != null && (size <= 0 || size > 100)) throw error(BAD_REQUEST);
        String normPhase = (phase == null || phase.isBlank()) ? null : phase.trim().toUpperCase(Locale.ROOT);
        if (normPhase != null && !Set.of("UPCOMING", "IN_PROGRESS", "COMPLETED", "CANCELLED").contains(normPhase)) {
            throw error(BAD_REQUEST);
        }

        StringBuilder sql = new StringBuilder("""
                SELECT DISTINCT b.id AS booking_id, b.booking_code, b.booker_user_id,
                       c.id AS cruise_id, c.code AS cruise_code, c.title AS cruise_title, c.status AS cruise_status,
                       c.departure_at, c.return_at, c.ship_id, c.model_version_id, s.name AS ship_name
                FROM casms_core.booking b
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                JOIN casms_core.ship s ON s.id = c.ship_id
                LEFT JOIN casms_core.booking_passenger_account_link l
                  ON l.booking_id = b.id AND l.linked_user_id = ? AND l.link_status = 'ACTIVE'
                WHERE b.booking_status = 'CONFIRMED'
                  AND (b.booker_user_id = ? OR l.id IS NOT NULL)
                """);
        List<Object> params = new ArrayList<>();
        params.add(actor.id());
        params.add(actor.id());
        if ("UPCOMING".equals(normPhase)) {
            sql.append(" AND c.status = 'APPROVED'");
        } else if (normPhase != null) {
            sql.append(" AND c.status = ?");
            params.add(normPhase);
        }
        if (from != null) {
            sql.append(" AND c.departure_at >= ?");
            params.add(Timestamp.from(from.atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant()));
        }
        if (to != null) {
            sql.append(" AND c.departure_at < ?");
            params.add(Timestamp.from(to.plusDays(1).atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant()));
        }
        if (q != null && !q.isBlank()) {
            String escaped = q.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            String pat = "%" + escaped + "%";
            sql.append(" AND (lower(c.title) LIKE ? ESCAPE '\\' OR lower(c.code) LIKE ? ESCAPE '\\' OR lower(b.booking_code) LIKE ? ESCAPE '\\')");
            params.add(pat);
            params.add(pat);
            params.add(pat);
        }
        sql.append(" ORDER BY c.departure_at DESC, b.booking_code ASC");
        if (page != null || size != null) {
            int p = page == null ? 0 : page;
            int s = size == null ? 20 : size;
            sql.append(" LIMIT ? OFFSET ?");
            params.add(s);
            params.add(p * s);
        }
        var rows = jdbc.queryForList(sql.toString(), params.toArray());

        List<PersonalTripView> out = new ArrayList<>();
        for (var r : rows) {
            UUID bookingId = uuid(r, "booking_id");
            boolean isBooker = actor.id().equals(uuid(r, "booker_user_id"));

            // Find actor's own ACTIVE linked booking_passenger in this booking (if any)
            var myLinkRows = jdbc.queryForList("""
                    SELECT l.booking_passenger_id, l.link_kind, l.link_status,
                           bp.passenger_status, bp.checkin_status,
                           br.cabin_code_snapshot, br.cabin_type_name_snapshot
                    FROM casms_core.booking_passenger_account_link l
                    JOIN casms_core.booking_passenger bp ON bp.id = l.booking_passenger_id
                    JOIN casms_core.booking_room br ON br.id = bp.booking_room_id
                    WHERE l.booking_id = ? AND l.linked_user_id = ? AND l.link_status = 'ACTIVE'
                    LIMIT 1
                    """, bookingId, actor.id());

            UUID myPaxId = null;
            String myCabin = null, myCabinType = null, myPaxStatus = null, myCheckin = null, linkKind = null, linkStatus = null;
            List<PersonalEntitlementItem> myEnts = List.of();
            if (!myLinkRows.isEmpty()) {
                var ml = myLinkRows.getFirst();
                myPaxId = uuid(ml, "booking_passenger_id");
                myCabin = string(ml, "cabin_code_snapshot");
                myCabinType = string(ml, "cabin_type_name_snapshot");
                myPaxStatus = string(ml, "passenger_status");
                myCheckin = string(ml, "checkin_status");
                linkKind = string(ml, "link_kind");
                linkStatus = string(ml, "link_status");
                myEnts = jdbc.queryForList("""
                        SELECT pe.id, pe.cruise_offering_id, co.offering_name,
                               pe.entitlement_source, pe.status, pe.valid_from, pe.valid_to
                        FROM casms_core.passenger_entitlement pe
                        JOIN casms_core.cruise_offering co ON co.id = pe.cruise_offering_id
                        WHERE pe.booking_passenger_id = ? AND pe.status = 'ACTIVE'
                        ORDER BY pe.entitlement_source, co.offering_name
                        """, myPaxId).stream().map(e -> new PersonalEntitlementItem(
                        uuid(e, "id"), uuid(e, "cruise_offering_id"), string(e, "offering_name"),
                        string(e, "entitlement_source"), string(e, "status"),
                        ((Timestamp) e.get("valid_from")).toInstant(),
                        ((Timestamp) e.get("valid_to")).toInstant())).toList();
            }

            // Managed companions ONLY visible to the booking's booker (scoped strictly to this booking!)
            List<ManagedCompanionSummary> companions = List.of();
            if (isBooker) {
                companions = jdbc.queryForList("""
                        SELECT bp.id, bp.full_name, bp.date_of_birth, bp.nationality,
                               br.cabin_code_snapshot, bp.passenger_status, bp.checkin_status,
                               (SELECT count(*) FROM casms_core.passenger_entitlement pe
                                WHERE pe.booking_passenger_id = bp.id AND pe.status = 'ACTIVE') AS ent_cnt
                        FROM casms_core.booking_passenger_account_link l
                        JOIN casms_core.booking_passenger bp ON bp.id = l.booking_passenger_id
                        JOIN casms_core.booking_room br ON br.id = bp.booking_room_id
                        WHERE l.booking_id = ? AND l.link_kind = 'MANAGED_COMPANION'
                          AND l.managed_by_booker_id = ? AND l.link_status = 'ACTIVE'
                        ORDER BY bp.full_name
                        """, bookingId, actor.id()).stream().map(c -> new ManagedCompanionSummary(
                        uuid(c, "id"), string(c, "full_name"),
                        ((Date) c.get("date_of_birth")).toLocalDate(), string(c, "nationality"),
                        string(c, "cabin_code_snapshot"), string(c, "passenger_status"),
                        string(c, "checkin_status"), ((Number) c.get("ent_cnt")).intValue())).toList();
            }

            out.add(new PersonalTripView(
                    bookingId, string(r, "booking_code"),
                    uuid(r, "cruise_id"), string(r, "cruise_code"), string(r, "cruise_title"),
                    string(r, "cruise_status"),
                    ((Timestamp) r.get("departure_at")).toInstant(),
                    ((Timestamp) r.get("return_at")).toInstant(),
                    uuid(r, "ship_id"), string(r, "ship_name"), uuid(r, "model_version_id"),
                    isBooker, myPaxId, myCabin, myCabinType, myPaxStatus, myCheckin,
                    linkKind, linkStatus, myEnts, companions));
        }
        return List.copyOf(out);
    }

    // --- Internal Helpers ---

    private void attemptEmailDelivery(UUID outboxId, String recipient, String templateType, String subject, String body) {
        Instant now = clock.now();
        try {
            transport.sendEmail(outboxId, recipient, templateType, subject, body);
            jdbc.update("""
                    UPDATE casms_core.email_notification_outbox
                    SET status = 'SENT', retry_count = retry_count + 1,
                        last_attempt_at = ?, sent_at = ?, last_error = NULL
                    WHERE id = ?
                    """, Timestamp.from(now), Timestamp.from(now), outboxId);
        } catch (Exception ex) {
            String err = ex.getMessage() == null ? "Delivery failed"
                    : ex.getMessage().substring(0, Math.min(390, ex.getMessage().length()));
            jdbc.update("""
                    UPDATE casms_core.email_notification_outbox
                    SET status = CASE WHEN retry_count + 1 >= ? THEN 'FAILED_PERMANENT' ELSE 'FAILED_RETRYABLE' END,
                        retry_count = retry_count + 1,
                        last_attempt_at = ?,
                        next_attempt_at = ?,
                        last_error = ?
                    WHERE id = ?
                    """, MAX_EMAIL_RETRIES, Timestamp.from(now),
                    Timestamp.from(now.plus(Duration.ofMinutes(5))), err, outboxId);
        }
    }

    private record IssuedChallenge(UUID challengeId, Instant expiresAt) {}
    private record ReservedChallenge(UUID challengeId, UUID userId, String purpose, UUID targetRefId,
                                     String channel, String destination, String expectedAccountStatus,
                                     long accountAuthVersion, String plainOtp, Instant expiresAt) {}

    /**
     * IAM-R02 uniform self-service OTP request (known & unknown phones share identical rate-limit & generic response).
     * Phase 1 (TX1): enforce rate limit + reserve PENDING_DELIVERY if eligible.
     * Phase 2 (outside TX, async in real mode): dispatch via OTP transport.
     * Phase 3 (TX2): atomically promote to ACTIVE (superseding prior ACTIVE) or mark DELIVERY_FAILED.
     */
    private void requestSelfServiceOtp(String phone, String sourceKey, String purpose, String requiredStatus) {
        ReservedChallenge reserved = requiresNewTx.execute(status -> {
            Instant now = clock.now();
            // Consistent lock order: canonical phone advisory lock first
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, phone);

            String phoneHash = hmacScope("PHONE", phone);
            String sourceHash = (sourceKey == null || sourceKey.isBlank()) ? null : hmacScope("SOURCE", sourceKey);
            enforceUniformRateLimitInTx(phoneHash, sourceHash, purpose, now);

            var acct = directory.byNormalizedPhone(phone);
            if (acct == null || acct.role() != PASSENGER || !requiredStatus.equals(acct.status())) {
                return null;
            }
            if (jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", acct.id()) != 1) {
                return null;
            }
            acct = directory.byId(acct.id());
            if (acct == null || acct.role() != PASSENGER || !requiredStatus.equals(acct.status())
                    || !phone.equals(acct.normalizedPhone())) {
                return null;
            }

            // Ensure resend never bypasses a recently LOCKED challenge for this user & purpose
            Instant windowStart = now.minus(Duration.ofMinutes(otpWindowMinutes));
            Long lockedRecent = jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.identity_verification_challenge
                    WHERE user_id = ? AND purpose = ? AND status = 'LOCKED' AND created_at >= ?
                    """, Long.class, acct.id(), purpose, Timestamp.from(windowStart));
            if (lockedRecent != null && lockedRecent > 0) {
                throw error(TOO_MANY_REQUESTS);
            }

            return reserveChallengeRowInTx(acct.id(), purpose, null, "PHONE_OTP", phone,
                    requiredStatus, acct.authVersion(), now);
        });

        if (reserved == null) {
            return;
        }

        if (otpAsyncDelivery && !"TEST_MEMORY".equals(transport.activeOtpMode())) {
            try {
                otpDeliveryExecutor.execute(() -> deliverAndFinalizeChallengeSafe(reserved));
            } catch (RuntimeException rejected) {
                markDeliveryFailedInTx(reserved, "OTP delivery queue saturated");
            }
        } else {
            deliverAndFinalizeChallengeSafe(reserved);
        }
    }

    private IssuedChallenge issueAndDeliverSynchronously(UUID userId, String purpose, UUID targetRefId,
                                                         String channel, String destination,
                                                         String requiredStatus) {
        return issueAndDeliverSynchronously(userId, purpose, targetRefId, channel, destination, requiredStatus, false);
    }

    private IssuedChallenge issueAndDeliverSynchronously(UUID userId, String purpose, UUID targetRefId,
                                                         String channel, String destination,
                                                         String requiredStatus, boolean enforceResendCooldown) {
        ReservedChallenge reserved = requiresNewTx.execute(status -> {
            Instant now = clock.now();
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, destination);
            if (jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", userId) != 1) {
                throw error(CONFLICT);
            }
            var acct = directory.byId(userId);
            if (acct == null || acct.role() != PASSENGER || !requiredStatus.equals(acct.status())) {
                throw error(CONFLICT);
            }

            Instant windowStart = now.minus(Duration.ofMinutes(otpWindowMinutes));
            Long lockedRecent = jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.identity_verification_challenge
                    WHERE user_id = ? AND purpose = ? AND status = 'LOCKED' AND created_at >= ?
                    """, Long.class, userId, purpose, Timestamp.from(windowStart));
            if (lockedRecent != null && lockedRecent > 0) {
                throw error(TOO_MANY_REQUESTS);
            }
            Long issuedRecent = jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.identity_verification_challenge
                    WHERE user_id = ? AND purpose = ? AND created_at >= ?
                    """, Long.class, userId, purpose, Timestamp.from(windowStart));
            if (issuedRecent != null && issuedRecent >= otpMaxSendsPerWindow) {
                throw error(TOO_MANY_REQUESTS);
            }
            // BE-R3-16: Enforce resend cooldown on user-initiated BOOKING_CLAIM OTP requests
            if (enforceResendCooldown && otpResendCooldownSeconds > 0) {
                String phoneHash = hmacScope("PHONE", destination);
                Instant cooldownStart = now.minusSeconds(otpResendCooldownSeconds);
                Long recentCooldown = jdbc.queryForObject("""
                        SELECT count(*) FROM casms_core.otp_rate_limit_event
                        WHERE scope_type = 'PHONE' AND scope_hash = ? AND purpose = ? AND created_at > ?
                        """, Long.class, phoneHash, purpose, Timestamp.from(cooldownStart));
                if (recentCooldown != null && recentCooldown > 0) {
                    throw error(TOO_MANY_REQUESTS, "OTP_RESEND_COOLDOWN", "bookingCode",
                            "Please wait before requesting another verification code.");
                }
                jdbc.update("""
                        INSERT INTO casms_core.otp_rate_limit_event(id, scope_type, scope_hash, purpose, created_at, expires_at)
                        VALUES (?, 'PHONE', ?, ?, ?, ?)
                        """, UUID.randomUUID(), phoneHash, purpose, Timestamp.from(now), Timestamp.from(now.plus(Duration.ofHours(1))));
            }

            return reserveChallengeRowInTx(userId, purpose, targetRefId, channel, destination,
                    requiredStatus, acct.authVersion(), now);
        });

        deliverAndFinalizeChallengeOrThrow(reserved);
        return new IssuedChallenge(reserved.challengeId(), reserved.expiresAt());
    }

    private void enforceUniformRateLimitInTx(String phoneHash, String sourceHash, String purpose, Instant now) {
        Instant windowStart = now.minus(Duration.ofMinutes(otpWindowMinutes));
        // Opportunistic cleanup of expired rows for this phone hash
        jdbc.update("""
                DELETE FROM casms_core.otp_rate_limit_event
                WHERE scope_type = 'PHONE' AND scope_hash = ? AND expires_at <= ?
                """, phoneHash, Timestamp.from(now));

        Long phoneCount = jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.otp_rate_limit_event
                WHERE scope_type = 'PHONE' AND scope_hash = ? AND purpose = ? AND created_at >= ?
                """, Long.class, phoneHash, purpose, Timestamp.from(windowStart));
        if (phoneCount != null && phoneCount >= otpMaxSendsPerWindow) {
            throw error(TOO_MANY_REQUESTS);
        }

        if (otpResendCooldownSeconds > 0) {
            Instant cooldownStart = now.minusSeconds(otpResendCooldownSeconds);
            Long recentCooldown = jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.otp_rate_limit_event
                    WHERE scope_type = 'PHONE' AND scope_hash = ? AND purpose = ? AND created_at > ?
                    """, Long.class, phoneHash, purpose, Timestamp.from(cooldownStart));
            if (recentCooldown != null && recentCooldown > 0) {
                throw error(TOO_MANY_REQUESTS);
            }
        }

        if (sourceHash != null) {
            Long sourceCount = jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.otp_rate_limit_event
                    WHERE scope_type = 'SOURCE' AND scope_hash = ? AND purpose = ? AND created_at >= ?
                    """, Long.class, sourceHash, purpose, Timestamp.from(windowStart));
            if (sourceCount != null && sourceCount >= otpMaxSourceSendsPerWindow) {
                throw error(TOO_MANY_REQUESTS);
            }
        }

        Timestamp tsNow = Timestamp.from(now);
        Timestamp tsExp = Timestamp.from(now.plus(Duration.ofHours(1)));
        jdbc.update("""
                INSERT INTO casms_core.otp_rate_limit_event(id, scope_type, scope_hash, purpose, created_at, expires_at)
                VALUES (?, 'PHONE', ?, ?, ?, ?)
                """, UUID.randomUUID(), phoneHash, purpose, tsNow, tsExp);
        if (sourceHash != null) {
            jdbc.update("""
                    INSERT INTO casms_core.otp_rate_limit_event(id, scope_type, scope_hash, purpose, created_at, expires_at)
                    VALUES (?, 'SOURCE', ?, ?, ?, ?)
                    """, UUID.randomUUID(), sourceHash, purpose, tsNow, tsExp);
        }
    }

    private ReservedChallenge reserveChallengeRowInTx(UUID userId, String purpose, UUID targetRefId,
                                                      String channel, String destination,
                                                      String expectedAccountStatus, long authVersion,
                                                      Instant now) {
        // Fail stale PENDING_DELIVERY rows (> 120s) for this user/purpose without touching still-valid ACTIVE codes
        jdbc.update("""
                UPDATE casms_core.identity_verification_challenge
                SET status = 'DELIVERY_FAILED',
                    delivery_error = COALESCE(delivery_error, 'Delivery timed out / stale pending')
                WHERE user_id = ? AND purpose = ? AND status = 'PENDING_DELIVERY' AND created_at <= ?
                """, userId, purpose, Timestamp.from(now.minusSeconds(STALE_PENDING_DELIVERY_SECONDS)));

        Instant expiresAt = now.plus(Duration.ofMinutes(otpTtlMinutes));
        String otp = String.format("%06d", random.nextInt(1_000_000));
        UUID chId = UUID.randomUUID();
        String masked = "PHONE_OTP".equals(channel) ? PhoneNormalizer.maskPhone(destination)
                : PhoneNormalizer.maskEmail(destination);
        String destHash = hmacDestination(destination);
        jdbc.update("""
                INSERT INTO casms_core.identity_verification_challenge(
                    id, user_id, purpose, target_ref_id, channel, destination_masked, destination_hash,
                    code_hash, account_auth_version, attempt_count, max_attempts, status, expires_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, 'PENDING_DELIVERY', ?, ?)
                """, chId, userId, purpose, targetRefId, channel, masked, destHash,
                hmacOtp(chId, otp), authVersion, otpMaxAttempts, Timestamp.from(expiresAt), Timestamp.from(now));

        return new ReservedChallenge(chId, userId, purpose, targetRefId, channel, destination,
                expectedAccountStatus, authVersion, otp, expiresAt);
    }

    private void deliverAndFinalizeChallengeSafe(ReservedChallenge reserved) {
        try {
            deliverAndFinalizeChallengeOrThrow(reserved);
        } catch (PassengerNotificationTransport.ProviderNotConfiguredException ex) {
            log.warn("OTP delivery skipped (provider not configured) for challengeId={} purpose={}",
                    reserved.challengeId(), reserved.purpose());
        } catch (RuntimeException ex) {
            log.warn("OTP delivery failed for challengeId={} purpose={} ({})",
                    reserved.challengeId(), reserved.purpose(), ex.getClass().getSimpleName());
        }
    }

    private void deliverAndFinalizeChallengeOrThrow(ReservedChallenge reserved) {
        PassengerNotificationTransport.OtpDispatchResult dispatchResult;
        try {
            dispatchResult = transport.sendOtp(reserved.challengeId(), reserved.channel(),
                    reserved.destination(), reserved.purpose(), reserved.plainOtp());
        } catch (RuntimeException ex) {
            markDeliveryFailedInTx(reserved, sanitizeDeliveryError(ex));
            throw ex;
        }

        // Phase 3 (TX2): Atomically promote PENDING_DELIVERY -> ACTIVE and supersede any prior ACTIVE challenge
        requiresNewTx.executeWithoutResult(status -> {
            Instant now = clock.now();
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, reserved.destination());
            if (jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", reserved.userId()) != 1) {
                jdbc.update("UPDATE casms_core.identity_verification_challenge SET status = 'REVOKED' WHERE id = ? AND status = 'PENDING_DELIVERY'",
                        reserved.challengeId());
                return;
            }
            var acct = directory.byId(reserved.userId());
            boolean accountStillValid = acct != null
                    && acct.role() == PASSENGER
                    && reserved.expectedAccountStatus().equals(acct.status())
                    && acct.authVersion() == reserved.accountAuthVersion()
                    && reserved.destination().equals(acct.normalizedPhone())
                    && now.isBefore(reserved.expiresAt());

            if (!accountStillValid) {
                jdbc.update("""
                        UPDATE casms_core.identity_verification_challenge
                        SET status = 'REVOKED', provider_message_id = ?, delivered_at = ?
                        WHERE id = ? AND status = 'PENDING_DELIVERY'
                        """, dispatchResult.providerMessageId(), Timestamp.from(now), reserved.challengeId());
                return;
            }

            // Supersede any previously ACTIVE challenge in the exact same (user_id, purpose, target_ref_id) scope
            if (reserved.targetRefId() == null) {
                jdbc.update("""
                        UPDATE casms_core.identity_verification_challenge
                        SET status = 'SUPERSEDED'
                        WHERE user_id = ? AND purpose = ? AND target_ref_id IS NULL
                          AND status = 'ACTIVE' AND id <> ?
                        """, reserved.userId(), reserved.purpose(), reserved.challengeId());
            } else {
                jdbc.update("""
                        UPDATE casms_core.identity_verification_challenge
                        SET status = 'SUPERSEDED'
                        WHERE user_id = ? AND purpose = ? AND target_ref_id = ?
                          AND status = 'ACTIVE' AND id <> ?
                        """, reserved.userId(), reserved.purpose(), reserved.targetRefId(), reserved.challengeId());
            }

            jdbc.update("""
                    UPDATE casms_core.identity_verification_challenge
                    SET status = 'ACTIVE', provider_message_id = ?, delivered_at = ?, delivery_error = NULL
                    WHERE id = ? AND status = 'PENDING_DELIVERY'
                    """, dispatchResult.providerMessageId(), Timestamp.from(now), reserved.challengeId());
        });
    }

    private void markDeliveryFailedInTx(ReservedChallenge reserved, String sanitizedError) {
        requiresNewTx.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, reserved.destination());
            jdbc.update("""
                    UPDATE casms_core.identity_verification_challenge
                    SET status = 'DELIVERY_FAILED', delivery_error = ?
                    WHERE id = ? AND status = 'PENDING_DELIVERY'
                    """, sanitizedError, reserved.challengeId());
        });
    }

    private static String sanitizeDeliveryError(RuntimeException ex) {
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return ex.getClass().getSimpleName();
        }
        return msg.length() > 240 ? msg.substring(0, 240) : msg;
    }

    /**
     * IAM-R02-04: Single-transaction verification & atomic business mutation.
     * - Expected verification failures (wrong OTP, expired, locked, revoked) mutate ONLY the challenge row
     *   and return a non-null HttpStatus so the transaction commits attempt_count/LOCKED/EXPIRED with ZERO business mutation.
     * - On valid OTP: consumes the challenge AND executes businessMutation inside the EXACT SAME transaction.
     *   Any exception thrown by businessMutation rolls back BOTH the business mutation AND the OTP consumption!
     */
    private HttpStatus verifyAndConsumeInCurrentTx(UUID userId, String purpose, UUID targetRefId,
                                                   String expectedDestination, long expectedAuthVersion,
                                                   String plainCode, Runnable businessMutation) {
        if (plainCode == null || plainCode.isBlank()) {
            return BAD_REQUEST;
        }
        Instant now = clock.now();
        List<Map<String, Object>> rows;
        if (targetRefId == null) {
            rows = jdbc.queryForList("""
                    SELECT id, code_hash, destination_hash, account_auth_version, attempt_count, max_attempts, expires_at
                    FROM casms_core.identity_verification_challenge
                    WHERE user_id = ? AND purpose = ? AND target_ref_id IS NULL AND status = 'ACTIVE'
                    ORDER BY created_at DESC LIMIT 1
                    FOR UPDATE
                    """, userId, purpose);
        } else {
            rows = jdbc.queryForList("""
                    SELECT id, code_hash, destination_hash, account_auth_version, attempt_count, max_attempts, expires_at
                    FROM casms_core.identity_verification_challenge
                    WHERE user_id = ? AND purpose = ? AND target_ref_id = ? AND status = 'ACTIVE'
                    ORDER BY created_at DESC LIMIT 1
                    FOR UPDATE
                    """, userId, purpose, targetRefId);
        }
        if (rows.isEmpty()) {
            // Check if a recently LOCKED challenge exists to return 429 consistently
            Instant windowStart = now.minus(Duration.ofMinutes(otpWindowMinutes));
            Long lockedRecent = jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.identity_verification_challenge
                    WHERE user_id = ? AND purpose = ? AND status = 'LOCKED' AND created_at >= ?
                    """, Long.class, userId, purpose, Timestamp.from(windowStart));
            return (lockedRecent != null && lockedRecent > 0) ? TOO_MANY_REQUESTS : BAD_REQUEST;
        }

        var ch = rows.getFirst();
        UUID chId = uuid(ch, "id");
        Instant exp = ((Timestamp) ch.get("expires_at")).toInstant();
        if (!now.isBefore(exp)) {
            jdbc.update("UPDATE casms_core.identity_verification_challenge SET status = 'EXPIRED' WHERE id = ?", chId);
            return BAD_REQUEST;
        }

        Object chAuthVerObj = ch.get("account_auth_version");
        if (chAuthVerObj != null && ((Number) chAuthVerObj).longValue() != expectedAuthVersion) {
            jdbc.update("UPDATE casms_core.identity_verification_challenge SET status = 'REVOKED' WHERE id = ?", chId);
            return BAD_REQUEST;
        }
        String chDestHash = string(ch, "destination_hash");
        if (chDestHash != null && !MessageDigest.isEqual(
                chDestHash.getBytes(StandardCharsets.UTF_8),
                hmacDestination(expectedDestination).getBytes(StandardCharsets.UTF_8))) {
            jdbc.update("UPDATE casms_core.identity_verification_challenge SET status = 'REVOKED' WHERE id = ?", chId);
            return BAD_REQUEST;
        }

        int attempts = ((Number) ch.get("attempt_count")).intValue();
        int maxAttempts = ((Number) ch.get("max_attempts")).intValue();
        if (attempts >= maxAttempts) {
            jdbc.update("UPDATE casms_core.identity_verification_challenge SET status = 'LOCKED' WHERE id = ?", chId);
            return TOO_MANY_REQUESTS;
        }

        String providedHash = hmacOtp(chId, plainCode.trim());
        String expectedHash = string(ch, "code_hash");
        if (!MessageDigest.isEqual(providedHash.getBytes(StandardCharsets.UTF_8), expectedHash.getBytes(StandardCharsets.UTF_8))) {
            int nextAttempts = attempts + 1;
            String nextStatus = nextAttempts >= maxAttempts ? "LOCKED" : "ACTIVE";
            jdbc.update("""
                    UPDATE casms_core.identity_verification_challenge
                    SET attempt_count = ?, status = ?
                    WHERE id = ?
                    """, nextAttempts, nextStatus, chId);
            return nextAttempts >= maxAttempts ? TOO_MANY_REQUESTS : BAD_REQUEST;
        }

        int consumed = jdbc.update("""
                UPDATE casms_core.identity_verification_challenge
                SET status = 'CONSUMED', verified_at = ?, consumed_at = ?
                WHERE id = ? AND status = 'ACTIVE'
                """, Timestamp.from(now), Timestamp.from(now), chId);
        if (consumed != 1) {
            return BAD_REQUEST;
        }

        // Execute business mutation inside the EXACT SAME transaction! Any failure rolls back both.
        businessMutation.run();
        return null;
    }

    private void insertConflictLink(UUID bookingId, UUID paxId, UUID cruiseId, String normPhone, String reason, Instant now) {
        jdbc.update("""
                INSERT INTO casms_core.booking_passenger_account_link(
                    id, booking_id, booking_passenger_id, cruise_id, linked_user_id,
                    normalized_phone_snapshot, link_kind, link_status, provisioning_status,
                    provenance, conflict_reason, created_at, updated_at)
                VALUES (?, ?, ?, ?, NULL, ?, 'EXISTING_ACCOUNT', 'IDENTITY_CONFLICT', 'IDENTITY_CONFLICT',
                        'PAYMENT_CONFIRMATION', ?, ?, ?)
                """, UUID.randomUUID(), bookingId, paxId, cruiseId, normPhone, reason,
                Timestamp.from(now), Timestamp.from(now));
    }

    private BookingProvisioningStatusView loadProvisioningStatus(UUID bookingId) {
        var b = store.one("SELECT booking_code FROM casms_core.booking WHERE id = ?", bookingId);
        var tasks = jdbc.queryForList("SELECT * FROM casms_core.passenger_provisioning_task WHERE booking_id = ?", bookingId);
        String taskStatus = tasks.isEmpty() ? "NOT_STARTED" : string(tasks.getFirst(), "status");
        int attempts = tasks.isEmpty() ? 0 : ((Number) tasks.getFirst().get("attempt_count")).intValue();
        Instant completedAt = tasks.isEmpty() || tasks.getFirst().get("completed_at") == null
                ? null : ((Timestamp) tasks.getFirst().get("completed_at")).toInstant();

        var items = jdbc.queryForList("""
                SELECT bp.id AS pax_id, bp.full_name,
                       l.normalized_phone_snapshot, l.link_kind, l.link_status,
                       COALESCE(l.provisioning_status, 'PENDING') AS provisioning_status,
                       l.conflict_reason, l.verified_at
                FROM casms_core.booking_passenger bp
                LEFT JOIN casms_core.booking_passenger_account_link l
                  ON l.booking_passenger_id = bp.id AND l.link_status IN ('PENDING_VERIFICATION','ACTIVE','IDENTITY_CONFLICT')
                WHERE bp.booking_id = ?
                ORDER BY bp.full_name
                """, bookingId).stream().map(r -> new PassengerProvisioningItem(
                uuid(r, "pax_id"), string(r, "full_name"),
                string(r, "normalized_phone_snapshot") == null ? null : PhoneNormalizer.maskPhone(string(r, "normalized_phone_snapshot")),
                string(r, "link_kind"), string(r, "link_status"), string(r, "provisioning_status"),
                string(r, "conflict_reason"),
                r.get("verified_at") == null ? null : ((Timestamp) r.get("verified_at")).toInstant())).toList();

        var emails = jdbc.queryForList("""
                SELECT id, recipient_email, template_type, status, retry_count, sent_at, last_error
                FROM casms_core.email_notification_outbox
                WHERE booking_id = ?
                ORDER BY created_at DESC LIMIT 1
                """, bookingId);
        EmailOutboxStatusView emailView = emails.isEmpty() ? null : new EmailOutboxStatusView(
                uuid(emails.getFirst(), "id"),
                PhoneNormalizer.maskEmail(string(emails.getFirst(), "recipient_email")),
                string(emails.getFirst(), "template_type"),
                string(emails.getFirst(), "status"),
                ((Number) emails.getFirst().get("retry_count")).intValue(),
                emails.getFirst().get("sent_at") == null ? null : ((Timestamp) emails.getFirst().get("sent_at")).toInstant(),
                string(emails.getFirst(), "last_error"));

        return new BookingProvisioningStatusView(
                bookingId, string(b, "booking_code"), taskStatus, attempts, completedAt, items, emailView);
    }

    private String resolveBookerEmail(Map<String, Object> bookingRow, UUID bookerId) {
        String snap = string(bookingRow, "booker_contact_email");
        if (snap != null && !snap.isBlank()) {
            try { return PhoneNormalizer.normalizeEmailRequired(snap); } catch (Exception ignored) {}
        }
        var prof = jdbc.queryForList("SELECT personal_email FROM casms_core.passenger_profile WHERE user_id = ?", bookerId);
        if (!prof.isEmpty() && prof.getFirst().get("personal_email") != null) {
            try { return PhoneNormalizer.normalizeEmailRequired(string(prof.getFirst(), "personal_email")); } catch (Exception ignored) {}
        }
        return null;
    }

    private static Map<String, Object> sanitizedEmailPassenger(String fullName, String normPhone, String status) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fullName", fullName);
        if (normPhone != null) m.put("phoneMasked", PhoneNormalizer.maskPhone(normPhone));
        m.put("accountStatus", status);
        m.put("instruction", switch (status) {
            case "PROVISIONED" -> "New passenger account created. Complete phone OTP activation in CASMS to set your personal password.";
            case "ALREADY_EXISTS", "VERIFICATION_REQUIRED" -> "Existing CASMS account detected. Sign in with your existing credentials and verify booking association.";
            case "MANAGED_COMPANION" -> "Managed companion linked under booker scope; no separate account created.";
            default -> "Identity verification required; please contact support if needed.";
        });
        return m;
    }

    private void validatePasswordPolicy(String password) {
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw error(BAD_REQUEST);
        }
    }

    private String randomUrlToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hmacOtp(UUID challengeId, String otp) {
        return hmacHex("otp:" + challengeId + ":" + otp);
    }

    private String hmacDestination(String destination) {
        return hmacHex("dest:" + destination);
    }

    private String hmacScope(String scopeType, String value) {
        return hmacHex("rl:" + scopeType + ":" + value);
    }

    private String hmacHex(String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(otpHmacKey, "HmacSHA256"));
            byte[] out = mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(out);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String sha256Hex(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String normalizeNationalityOptional(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String n = raw.trim().toUpperCase(Locale.ROOT);
        if (!n.matches("^[A-Z]{2}$")) throw error(BAD_REQUEST);
        return n;
    }

    private static String trimOrNull(String v) { return (v == null || v.isBlank()) ? null : v.trim(); }
    private static UUID uuid(Map<String, Object> r, String k) { return (UUID) r.get(k); }
    private static String string(Map<String, Object> r, String k) { return r.get(k) == null ? null : r.get(k).toString(); }
}
