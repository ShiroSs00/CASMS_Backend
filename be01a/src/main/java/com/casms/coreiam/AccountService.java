package com.casms.coreiam;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService {
    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9-]+(?:\\.[a-z0-9-]+)+$");
    private static final int LOGIN_MAX_FAILURES_BEFORE_LOCK = 5;
    private static final long LOGIN_WINDOW_SECONDS = 900L; // 15 minutes
    private static final long LOGIN_BASE_LOCKOUT_SECONDS = 60L;
    private static final long LOGIN_MAX_LOCKOUT_SECONDS = 900L;

    private record LoginThrottleState(int failures, Instant windowStart, Instant lockedUntil) {}

    private final ConcurrentHashMap<String, LoginThrottleState> loginThrottles = new ConcurrentHashMap<>();

    private final JdbcTemplate jdbc;
    private final AccountDirectory directory;
    private final PasswordEncoder encoder;
    private final CoreTokens tokens;
    private final IamPolicy policy;
    private final PassengerNotificationTransport notifications;
    private final String webAdminBaseUrl;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;

    AccountService(JdbcTemplate jdbc, AccountDirectory directory, PasswordEncoder encoder, CoreTokens tokens,
                   IamPolicy policy, PassengerNotificationTransport notifications,
                   @Value("${coreiam.webadmin.base-url:https://adminocevie.vercel.app}") String webAdminBaseUrl) {
        this.jdbc = jdbc;
        this.directory = directory;
        this.encoder = encoder;
        this.tokens = tokens;
        this.policy = policy;
        this.notifications = notifications;
        String cleanBase = (webAdminBaseUrl == null || webAdminBaseUrl.isBlank())
                ? "https://adminocevie.vercel.app"
                : webAdminBaseUrl.trim().replaceAll("/+$", "");
        this.webAdminBaseUrl = cleanBase;
        dummyHash = encoder.encode(newSecret());
    }

    @Transactional
    public UUID register(String username, String password, HumanRole role) {
        if (role != HumanRole.PASSENGER) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var maybePhone = PhoneNormalizer.tryNormalize(username);
        if (maybePhone.isPresent()) {
            String phone = maybePhone.get();
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended('casms-phone:' || ?, 0))",
                    Object.class, phone);
            if (directory.byNormalizedPhone(phone) != null || directory.byName(phone) != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
        }
        return insertUser(username, passwordHash(password), "ACTIVE", role);
    }

    public String login(String username, String password) {
        return login(username, password, "unknown");
    }

    public String login(String username, String password, String clientKey) {
        String throttleKey = normalizeLoginThrottleKey(username, clientKey);
        Instant now = Instant.now();
        checkLoginThrottle(throttleKey, now);
        if (!validPasswordLength(password)) {
            recordLoginFailure(throttleKey, now);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var account = directory.byName(username);
        if (account == null) {
            var e164 = PhoneNormalizer.tryNormalize(username);
            if (e164.isPresent()) {
                account = directory.byNormalizedPhone(e164.get());
            }
        }
        String hash = account == null || account.passwordHash() == null ? dummyHash : account.passwordHash();
        if (!encoder.matches(password, hash) || account == null || !account.permitsLogin()) {
            recordLoginFailure(throttleKey, now);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        loginThrottles.remove(throttleKey);
        return tokens.issue(account.principal());
    }

    private String normalizeLoginThrottleKey(String username, String clientKey) {
        String userPart = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        String ipPart = (clientKey == null || clientKey.isBlank()) ? "unknown" : clientKey.trim();
        return userPart + "|" + ipPart;
    }

    private void checkLoginThrottle(String key, Instant now) {
        LoginThrottleState state = loginThrottles.get(key);
        if (state == null) {
            return;
        }
        if (state.lockedUntil() != null && now.isBefore(state.lockedUntil())) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many failed login attempts. Please retry later.");
        }
        if (state.windowStart().plusSeconds(LOGIN_WINDOW_SECONDS).isBefore(now)) {
            loginThrottles.remove(key, state);
        }
    }

    private void recordLoginFailure(String key, Instant now) {
        if (loginThrottles.size() > 10_000) {
            loginThrottles.entrySet().removeIf(e ->
                    e.getValue().windowStart().plusSeconds(LOGIN_WINDOW_SECONDS).isBefore(now)
                            && (e.getValue().lockedUntil() == null || !now.isBefore(e.getValue().lockedUntil())));
        }
        loginThrottles.compute(key, (k, prev) -> {
            if (prev == null || prev.windowStart().plusSeconds(LOGIN_WINDOW_SECONDS).isBefore(now)) {
                return new LoginThrottleState(1, now, null);
            }
            int nextFailures = prev.failures() + 1;
            Instant lockedUntil = null;
            if (nextFailures >= LOGIN_MAX_FAILURES_BEFORE_LOCK) {
                int step = Math.min(nextFailures - LOGIN_MAX_FAILURES_BEFORE_LOCK, 4);
                long lockSeconds = Math.min(LOGIN_BASE_LOCKOUT_SECONDS * (1L << step), LOGIN_MAX_LOCKOUT_SECONDS);
                lockedUntil = now.plusSeconds(lockSeconds);
            }
            return new LoginThrottleState(nextFailures, prev.windowStart(), lockedUntil);
        });
    }

    @Transactional
    public void changePassword(CorePrincipal actor, String currentPassword, String newPassword) {
        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (!validPasswordLength(currentPassword)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (!lockIdentity(actor.id(), false)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var account = directory.byId(actor.id());
        if (account == null || account.passwordHash() == null || !encoder.matches(currentPassword, account.passwordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        // BE-11: Reject reusing identical password and revoke active offline sessions on password change
        if (currentPassword.equals(newPassword)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        jdbc.update("UPDATE casms_core.app_user SET password_hash = ? WHERE id = ?",
                passwordHash(newPassword), actor.id());
        jdbc.update("UPDATE casms_core.offline_session SET status = 'REVOKED' WHERE actor_user_id = ? AND status = 'ACTIVE'",
                actor.id());
    }

    @Transactional
    public Invitation invite(CorePrincipal actor, String username, HumanRole role, UUID supplierId) {
        return invite(actor, username, role, supplierId, null);
    }

    @Transactional
    public Invitation invite(CorePrincipal actor, String username, HumanRole role, UUID supplierId, String rawEmail) {
        policy.requireAdministration(actor);
        if (role == HumanRole.PASSENGER) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "PASSENGER_SELF_SERVICE_REQUIRED",
                    "PASSENGER accounts cannot be created via Admin invite; passengers must register or activate via self-service.",
                    List.of());
        }
        if (role == null || (role == HumanRole.SUPPLIER) != (supplierId != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String contactEmail = normalizeOptionalEmail(rawEmail);
        if (contactEmail == null && isValidEmailFormat(username)) {
            contactEmail = username.trim().toLowerCase(Locale.ROOT);
        }
        UUID id = insertUser(username, null, "PENDING", role, contactEmail);
        if (supplierId != null) {
            if (!activeSupplier(supplierId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
        }
        return issueInvitationWithEmail(id, username.trim(), contactEmail, false);
    }

    @Transactional
    public Invitation reset(CorePrincipal actor, UUID id) {
        return reset(actor, id, null);
    }

    @Transactional
    public Invitation reset(CorePrincipal actor, UUID id, String rawEmail) {
        policy.requireAdministration(actor);
        String overrideEmail = normalizeOptionalEmail(rawEmail);
        if (!lockAnyIdentity(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var current = directory.byId(id);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (current.role() == HumanRole.PASSENGER) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "PASSENGER_SELF_SERVICE_REQUIRED",
                    "PASSENGER accounts cannot be reset by Admin; passengers must use self-service activation or password recovery.",
                    List.of());
        }
        // IAM-05 + BE-R3-03: Allow resetting activation code for ACTIVE, PENDING, or never-activated DISABLED accounts (password_hash IS NULL)
        if ("DISABLED".equals(current.status())) {
            if (current.passwordHash() != null && !current.passwordHash().isBlank()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            if (current.role() == HumanRole.SUPPLIER
                    && (current.supplierId() == null || !activeSupplier(current.supplierId()))) {
                throw new IamRuleViolationException(HttpStatus.CONFLICT, "SUPPLIER_INACTIVE",
                        "Cannot reset never-activated DISABLED SUPPLIER account without an ACTIVE supplier binding",
                        List.of());
            }
            jdbc.update("UPDATE casms_core.app_user SET status = 'PENDING', auth_version = auth_version + 1 WHERE id = ?", id);
        } else if (!"ACTIVE".equals(current.status()) && !"PENDING".equals(current.status())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        // BE-11: Revoke active offline sessions on reset of ACTIVE account (online JWT invalidation occurs upon password activation/disable per IAM-05 & A21 contract)
        if ("ACTIVE".equals(current.status())) {
            jdbc.update("UPDATE casms_core.offline_session SET status = 'REVOKED' WHERE actor_user_id = ? AND status = 'ACTIVE'", id);
        }
        if (overrideEmail != null) {
            jdbc.update("UPDATE casms_core.app_user SET contact_email = ? WHERE id = ?", overrideEmail, id);
        }
        var row = jdbc.queryForMap("SELECT username, contact_email FROM casms_core.app_user WHERE id = ?", id);
        String username = (String) row.get("username");
        String contactEmail = overrideEmail != null ? overrideEmail : (String) row.get("contact_email");
        if (contactEmail == null && isValidEmailFormat(username)) {
            contactEmail = username.trim().toLowerCase(Locale.ROOT);
        }
        return issueInvitationWithEmail(id, username, contactEmail, true);
    }

    private static final Set<String> VALID_STATUSES = Set.of("PENDING", "ACTIVE", "DISABLED");

    @Transactional(readOnly = true)
    public AdminUserPage listUsers(CorePrincipal actor, String query, HumanRole role, String status,
                                   int page, int size, String sort) {
        policy.requireAdministration(actor);
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String normalizedStatus = null;
        if (status != null && !status.isBlank()) {
            normalizedStatus = status.trim().toUpperCase(Locale.ROOT);
            if (!VALID_STATUSES.contains(normalizedStatus)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        }
        String orderBy = resolveUserSort(sort);

        var where = new StringBuilder(" WHERE 1=1");
        var params = new ArrayList<Object>();
        if (query != null && !query.isBlank()) {
            String escaped = query.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_");
            where.append(" AND lower(u.username) LIKE ? ESCAPE '\\'");
            params.add("%" + escaped + "%");
        }
        if (role != null) {
            where.append(" AND u.role = ?");
            params.add(role.name());
        }
        if (normalizedStatus != null) {
            where.append(" AND u.status = ?");
            params.add(normalizedStatus);
        }

        Long total = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.app_user u" + where,
                Long.class, params.toArray());

        var pageParams = new ArrayList<Object>(params);
        pageParams.add(size);
        pageParams.add((long) page * size);

        String selectSql = """
                SELECT u.id, u.username, u.role, u.status, u.contact_email,
                       (u.password_hash IS NOT NULL) AS has_password,
                       b.supplier_id, s.status AS supplier_status,
                       (SELECT count(*) FROM casms_core.ship_manager_assignment sma
                        WHERE sma.manager_user_id = u.id AND sma.assignment_status = 'ACTIVE') AS active_ship_count,
                       (SELECT count(*) FROM casms_core.cruise_manager cm
                        JOIN casms_core.cruise c ON c.id = cm.cruise_id
                        WHERE cm.manager_user_id = u.id AND cm.active = true
                          AND c.status NOT IN ('COMPLETED', 'CANCELLED')) AS active_cruise_count
                FROM casms_core.app_user u
                LEFT JOIN casms_core.supplier_account b ON b.user_id = u.id
                LEFT JOIN casms_core.supplier s ON s.id = b.supplier_id
                """ + where + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?";

        List<AdminUserSummary> rawItems = jdbc.query(selectSql, (rs, rowNum) -> new AdminUserSummary(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                HumanRole.valueOf(rs.getString("role")),
                rs.getString("status"),
                rs.getObject("supplier_id", UUID.class),
                rs.getString("supplier_status"),
                rs.getInt("active_ship_count"),
                rs.getInt("active_cruise_count"),
                rs.getString("contact_email"),
                List.of(),
                !rs.getBoolean("has_password"),
                rs.getBoolean("has_password")
        ), pageParams.toArray());

        Map<UUID, List<String>> capsByUser = loadFleetCapabilitiesForUsers(
                rawItems.stream().map(AdminUserSummary::id).toList());
        List<AdminUserSummary> items = rawItems.stream()
                .map(u -> new AdminUserSummary(
                        u.id(), u.username(), u.role(), u.status(), u.supplierId(), u.supplierStatus(),
                        u.activeShipAssignmentCount(), u.activeCruiseAssignmentCount(), u.email(),
                        capsByUser.getOrDefault(u.id(), List.of()),
                        u.neverActivated(), u.hasPassword()))
                .toList();

        return new AdminUserPage(items, total == null ? 0L : total, page, size);
    }

    @Transactional
    public CorePrincipal changeRole(CorePrincipal actor, UUID id, HumanRole newRole, UUID supplierId) {
        policy.requireAdministration(actor);
        if (newRole == null || (newRole == HumanRole.SUPPLIER) != (supplierId != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (!lockAnyIdentity(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var current = directory.byId(id);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (current.role() == HumanRole.PASSENGER || newRole == HumanRole.PASSENGER) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "PASSENGER_ROLE_IMMUTABLE",
                    "PASSENGER role is immutable and strictly separated from internal/partner roles", List.of());
        }
        if ("DISABLED".equals(current.status())) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "ACCOUNT_DISABLED",
                    "Cannot change role of a DISABLED account; enable account first", List.of());
        }
        if (current.role() == HumanRole.ADMIN && "ACTIVE".equals(current.status()) && newRole != HumanRole.ADMIN) {
            assertAnotherActiveAdminExists(id, "Cannot demote the last active ADMIN account");
        }
        List<IamRuleViolationException.OperationalBlocker> blockers = collectOperationalBlockers(id, newRole, false);
        if (!blockers.isEmpty()) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "OPERATIONAL_BLOCKER",
                    "Account holds active operational assignments incompatible with target role; hand off first",
                    blockers);
        }
        if (supplierId != null && !activeSupplier(supplierId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        jdbc.update("DELETE FROM casms_core.supplier_account WHERE user_id = ?", id);
        jdbc.update("UPDATE casms_core.offline_session SET status = 'REVOKED' WHERE actor_user_id = ? AND status = 'ACTIVE'", id);
        jdbc.update("UPDATE casms_core.app_user SET role = ?, auth_version = auth_version + 1 WHERE id = ?",
                newRole.name(), id);
        if (supplierId != null) {
            jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
        }
        return directory.byId(id).principal();
    }

    @Transactional
    public AdminUserStatusView disableUser(CorePrincipal actor, UUID id) {
        policy.requireAdministration(actor);
        if (!lockAnyIdentity(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var current = directory.byId(id);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if ("DISABLED".equals(current.status())) {
            jdbc.update("DELETE FROM casms_core.user_invite WHERE user_id = ?", id);
            jdbc.update("""
                    UPDATE casms_core.identity_verification_challenge
                    SET status = 'REVOKED'
                    WHERE user_id = ? AND status IN ('PENDING_DELIVERY', 'ACTIVE')
                    """, id);
            return new AdminUserStatusView(current.id(), current.username(), current.role(),
                    current.status(), current.supplierId());
        }
        if (current.role() == HumanRole.ADMIN && "ACTIVE".equals(current.status())) {
            assertAnotherActiveAdminExists(id, "Cannot disable the last active ADMIN account");
        }
        List<IamRuleViolationException.OperationalBlocker> blockers = collectOperationalBlockers(id, null, true);
        if (!blockers.isEmpty()) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "OPERATIONAL_BLOCKER",
                    "Account holds active operational assignments; hand off before disabling", blockers);
        }
        jdbc.update("DELETE FROM casms_core.user_invite WHERE user_id = ?", id);
        jdbc.update("""
                UPDATE casms_core.identity_verification_challenge
                SET status = 'REVOKED'
                WHERE user_id = ? AND status IN ('PENDING_DELIVERY', 'ACTIVE')
                """, id);
        jdbc.update("UPDATE casms_core.offline_session SET status = 'REVOKED' WHERE actor_user_id = ? AND status = 'ACTIVE'", id);
        jdbc.update("UPDATE casms_core.app_user SET status = 'DISABLED' WHERE id = ?", id);
        var updated = directory.byId(id);
        return new AdminUserStatusView(updated.id(), updated.username(), updated.role(),
                updated.status(), updated.supplierId());
    }

    @Transactional
    public AdminUserStatusView enableUser(CorePrincipal actor, UUID id) {
        policy.requireAdministration(actor);
        if (!lockAnyIdentity(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var current = directory.byId(id);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if ("ACTIVE".equals(current.status())) {
            return new AdminUserStatusView(current.id(), current.username(), current.role(),
                    current.status(), current.supplierId());
        }
        if ("PENDING".equals(current.status())) {
            String pendingMsg = current.role() == HumanRole.PASSENGER
                    ? "Pending passenger account must complete self-service phone OTP activation."
                    : "Pending account must complete activation with a valid invitation token";
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "ACCOUNT_PENDING_ACTIVATION",
                    pendingMsg, List.of());
        }
        if (current.passwordHash() == null || current.passwordHash().isBlank()) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "CREDENTIAL_REQUIRED",
                    "Cannot enable account without a valid password credential", List.of());
        }
        if (current.role() == HumanRole.SUPPLIER
                && (current.supplierId() == null || !activeSupplier(current.supplierId()))) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "SUPPLIER_INACTIVE",
                    "Cannot enable SUPPLIER account without an ACTIVE supplier binding", List.of());
        }
        jdbc.update("UPDATE casms_core.app_user SET status = 'ACTIVE' WHERE id = ?", id);
        var updated = directory.byId(id);
        return new AdminUserStatusView(updated.id(), updated.username(), updated.role(),
                updated.status(), updated.supplierId());
    }

    private void assertAnotherActiveAdminExists(UUID excludedId, String message) {
        Long otherAdmins = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.app_user WHERE role = 'ADMIN' AND status = 'ACTIVE' AND id <> ?",
                Long.class, excludedId);
        if (otherAdmins == null || otherAdmins <= 0) {
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "LAST_ACTIVE_ADMIN", message, List.of());
        }
    }

    private List<IamRuleViolationException.OperationalBlocker> collectOperationalBlockers(
            UUID userId, HumanRole targetRole, boolean disabling) {
        var blockers = new ArrayList<IamRuleViolationException.OperationalBlocker>();
        if (disabling || targetRole != HumanRole.SHIP_MANAGER) {
            blockers.addAll(jdbc.query("""
                    SELECT s.id AS entity_id, s.code AS entity_code, s.status AS entity_status
                    FROM casms_core.ship_manager_assignment sma
                    JOIN casms_core.ship s ON s.id = sma.ship_id
                    WHERE sma.manager_user_id = ? AND sma.assignment_status = 'ACTIVE'
                    ORDER BY s.code ASC, s.id ASC
                    """, (rs, rowNum) -> {
                String shipCode = rs.getString("entity_code");
                return new IamRuleViolationException.OperationalBlocker(
                        "SHIP",
                        rs.getObject("entity_id", UUID.class),
                        shipCode,
                        "SHIP_MANAGER",
                        rs.getString("entity_status"),
                        "Active ship manager assignment on ship " + shipCode + "; reassign ship manager first");
            }, userId));
        }

        String cruiseSql = disabling ? """
                SELECT c.id AS entity_id, c.code AS entity_code, cm.assignment_type, c.status AS entity_status
                FROM casms_core.cruise_manager cm
                JOIN casms_core.cruise c ON c.id = cm.cruise_id
                WHERE cm.manager_user_id = ?
                  AND cm.active = true
                  AND c.status NOT IN ('COMPLETED', 'CANCELLED')
                ORDER BY c.code ASC, cm.assignment_type ASC, c.id ASC
                """ : """
                SELECT c.id AS entity_id, c.code AS entity_code, cm.assignment_type, c.status AS entity_status
                FROM casms_core.cruise_manager cm
                JOIN casms_core.cruise c ON c.id = cm.cruise_id
                WHERE cm.manager_user_id = ?
                  AND cm.active = true
                  AND c.status NOT IN ('COMPLETED', 'CANCELLED')
                  AND cm.assignment_type <> ?
                ORDER BY c.code ASC, cm.assignment_type ASC, c.id ASC
                """;
        Object[] cruiseParams = disabling ? new Object[] {userId} : new Object[] {userId, targetRole.name()};
        blockers.addAll(jdbc.query(cruiseSql, (rs, rowNum) -> {
            String cruiseCode = rs.getString("entity_code");
            String assignmentType = rs.getString("assignment_type");
            String cruiseStatus = rs.getString("entity_status");
            return new IamRuleViolationException.OperationalBlocker(
                    "CRUISE",
                    rs.getObject("entity_id", UUID.class),
                    cruiseCode,
                    assignmentType,
                    cruiseStatus,
                    "Active " + assignmentType + " assignment on " + cruiseStatus + " cruise " + cruiseCode
                            + "; reassign cruise role first");
        }, cruiseParams));

        return blockers;
    }

    private String resolveUserSort(String sort) {
        if (sort == null || sort.isBlank()) {
            return "lower(u.username) ASC, u.id ASC";
        }
        return switch (sort.trim().toLowerCase(Locale.ROOT)) {
            case "username,asc" -> "lower(u.username) ASC, u.id ASC";
            case "username,desc" -> "lower(u.username) DESC, u.id ASC";
            case "role,asc" -> "u.role ASC, lower(u.username) ASC, u.id ASC";
            case "role,desc" -> "u.role DESC, lower(u.username) ASC, u.id ASC";
            case "status,asc" -> "u.status ASC, lower(u.username) ASC, u.id ASC";
            case "status,desc" -> "u.status DESC, lower(u.username) ASC, u.id ASC";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        };
    }

    private boolean lockAnyIdentity(UUID id) {
        return jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", id) == 1;
    }

    @Transactional
    public void activate(String token, String password) {
        String tokenHash = hashToken(token);
        var inviteRows = jdbc.queryForList(
                "SELECT user_id, invite_purpose FROM casms_core.user_invite WHERE token_hash = ? AND expires_at > now()",
                tokenHash);
        if (inviteRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        UUID id = (UUID) inviteRows.getFirst().get("user_id");
        if (id == null || !lockAnyIdentity(id)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var account = directory.byId(id);
        if (account == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        // IAM-R02-03: Block ALL PASSENGER accounts from generic /api/auth/activate regardless of invite_purpose or status
        if (account.role() == HumanRole.PASSENGER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        String purpose = inviteRows.getFirst().get("invite_purpose") == null
                ? "ADMIN_INVITE" : inviteRows.getFirst().get("invite_purpose").toString();
        if ("PASSENGER_AUTO_PROVISION".equals(purpose)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (!"PENDING".equals(account.status()) && !"ACTIVE".equals(account.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (account.role() == HumanRole.SUPPLIER
                && (account.supplierId() == null || !activeSupplier(account.supplierId()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (jdbc.update("DELETE FROM casms_core.user_invite WHERE token_hash = ? AND expires_at > now()", tokenHash) != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        jdbc.update("UPDATE casms_core.app_user SET password_hash = ?, status = 'ACTIVE' WHERE id = ?",
                passwordHash(password), id);
    }

    @Transactional
    public void bootstrapAdmin(String username, String password) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(714029, 1)", rs -> {});
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM casms_core.app_user WHERE role = 'ADMIN')", Boolean.class))) {
            return;
        }
        insertUser(username, passwordHash(password), "ACTIVE", HumanRole.ADMIN);
    }

    private UUID insertUser(String username, String passwordHash, String status, HumanRole role) {
        return insertUser(username, passwordHash, status, role, null);
    }

    private UUID insertUser(String username, String passwordHash, String status, HumanRole role, String contactEmail) {
        boolean validPhoneUsername = role == HumanRole.PASSENGER && PhoneNormalizer.tryNormalize(username).isPresent();
        if (username == null || (!validPhoneUsername && !username.matches("[A-Za-z0-9][A-Za-z0-9_.@-]{2,99}"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String normalizedPhone = validPhoneUsername ? PhoneNormalizer.tryNormalize(username).orElse(null) : null;
        String storedUsername = normalizedPhone != null ? normalizedPhone : username;
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, status, role, normalized_phone, contact_email)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, storedUsername, passwordHash, status, role.name(), normalizedPhone, contactEmail);
        return id;
    }

    private boolean activeSupplier(UUID supplierId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM casms_core.supplier WHERE id = ? AND status = 'ACTIVE')
                """, Boolean.class, supplierId));
    }

    private boolean lockIdentity(UUID id, boolean pendingAllowed) {
        // Fire the statement-level identity lock before taking an account or invitation row lock.
        return jdbc.update("""
                UPDATE casms_core.app_user SET auth_version = auth_version
                WHERE id = ? AND (status = 'ACTIVE' OR (? AND status = 'PENDING'))
                """, id, pendingAllowed) == 1;
    }

    private Invitation issueInvitationWithEmail(UUID id, String username, String contactEmail, boolean isReset) {
        jdbc.update("DELETE FROM casms_core.user_invite WHERE user_id = ?", id);
        String token = newSecret();
        Instant expires = Instant.now().plusSeconds(3600);
        jdbc.update("INSERT INTO casms_core.user_invite(token_hash, user_id, expires_at) VALUES (?, ?, ?)",
                hashToken(token), id, OffsetDateTime.ofInstant(expires, ZoneOffset.UTC));

        String masked = maskEmail(contactEmail);
        if (contactEmail == null || "FAIL_CLOSED".equals(notifications.activeMode())) {
            return new Invitation(id, token, expires, "SKIPPED", masked);
        }
        String activationLink = webAdminBaseUrl + "/activate#token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
        String subject = isReset
                ? "[OceVie] Cấp lại mã kích hoạt / đặt lại mật khẩu"
                : "[OceVie] Kích hoạt tài khoản cổng vận hành";
        String purpose = isReset
                ? "Quản trị hệ thống vừa cấp lại mã kích hoạt / đặt lại mật khẩu cho tài khoản của bạn."
                : "Quản trị hệ thống vừa tạo tài khoản cổng vận hành OceVie cho bạn.";
        String body = """
                Xin chào,

                %s
                Tên đăng nhập: %s

                Vui lòng mở liên kết dưới đây để thiết lập mật khẩu (tối thiểu 12 ký tự) và kích hoạt tài khoản:
                %s

                Liên kết và mã kích hoạt có hiệu lực trong 60 phút và chỉ sử dụng được một lần.
                Lưu ý bảo mật: Không chia sẻ liên kết hoặc mã kích hoạt này cho bất kỳ ai.

                Trân trọng,
                Hệ thống quản trị vận hành OceVie
                """.formatted(purpose, username, activationLink);
        try {
            notifications.sendEmail(UUID.randomUUID(), contactEmail,
                    isReset ? "ADMIN_USER_RESET" : "ADMIN_USER_INVITE", subject, body);
            return new Invitation(id, token, expires, "SENT", masked);
        } catch (RuntimeException ex) {
            log.warn("Admin {} email delivery failed for userId={} ({})",
                    isReset ? "reset" : "invite", id, ex.getClass().getSimpleName());
            return new Invitation(id, token, expires, "FAILED", masked);
        }
    }

    static String normalizeOptionalEmail(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > 255 || !EMAIL_PATTERN.matcher(normalized).matches()) {
            throw CatalogStore.error(HttpStatus.BAD_REQUEST, "INVALID_EMAIL", "email",
                    "Email address format is invalid.");
        }
        return normalized;
    }

    static boolean isValidEmailFormat(String raw) {
        if (raw == null || raw.isBlank()) return false;
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return normalized.length() <= 255 && EMAIL_PATTERN.matcher(normalized).matches();
    }

    static String maskEmail(String email) {
        if (email == null || email.isBlank()) return null;
        int at = email.indexOf('@');
        if (at <= 0 || at >= email.length() - 1) return "***";
        return email.charAt(0) + "***" + email.substring(at);
    }

    private String newSecret() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hashToken(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private String passwordHash(String password) {
        if (!validPasswordLength(password) || password.length() < 12) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return encoder.encode(password);
    }

    private boolean validPasswordLength(String password) {
        return password != null && !password.isEmpty() && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    @Transactional(readOnly = true)
    public AssignmentCandidatePage listAssignmentCandidates(CorePrincipal actor, HumanRole targetRole,
                                                            String query, int page, int size) {
        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (targetRole == null || page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        boolean allowed = switch (actor.role()) {
            case CRUISE_MANAGER -> targetRole == HumanRole.ACTIVITY_SERVICE_MANAGER;
            case OPERATIONS_MANAGER -> targetRole == HumanRole.CRUISE_MANAGER
                    || targetRole == HumanRole.SHIP_MANAGER
                    || targetRole == HumanRole.STAFF_MANAGER;
            default -> false;
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var where = new StringBuilder(" WHERE u.status = 'ACTIVE' AND u.role = ?");
        var params = new ArrayList<Object>();
        params.add(targetRole.name());
        if (query != null && !query.isBlank()) {
            String escaped = query.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_");
            where.append(" AND lower(u.username) LIKE ? ESCAPE '\\'");
            params.add("%" + escaped + "%");
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM casms_core.app_user u" + where,
                Long.class, params.toArray());
        var pageParams = new ArrayList<Object>(params);
        pageParams.add(size);
        pageParams.add((long) page * size);
        List<AssignmentCandidate> items = jdbc.query(
                "SELECT u.id, u.username, u.role FROM casms_core.app_user u" + where
                        + " ORDER BY lower(u.username) ASC, u.id ASC LIMIT ? OFFSET ?",
                (rs, rowNum) -> new AssignmentCandidate(
                        rs.getObject("id", UUID.class),
                        rs.getString("username"),
                        HumanRole.valueOf(rs.getString("role")),
                        true),
                pageParams.toArray());
        return new AssignmentCandidatePage(items, total == null ? 0L : total, page, size);
    }

    @Transactional
    public FleetCapabilityGrantView grantFleetCapability(CorePrincipal actor, UUID targetUserId, String rawCapability) {
        if (actor.role() != HumanRole.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (targetUserId == null || rawCapability == null || rawCapability.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String capability = rawCapability.trim().toUpperCase(Locale.ROOT);
        if (!"SHIP_MANAGER_REASSIGN".equals(capability) && !"SHIP_DECOMMISSION".equals(capability)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (actor.id().equals(targetUserId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (!lockIdentity(actor.id(), false)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var target = directory.byId(targetUserId);
        if (target == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!"ACTIVE".equals(target.status()) || target.role() != HumanRole.OPERATIONS_MANAGER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        jdbc.query("SELECT casms_core.grant_fleet_capability(?, ?, ?)", rs -> {}, actor.id(), targetUserId, capability);
        var caps = jdbc.queryForList(
                "SELECT capability FROM casms_core.fleet_capability WHERE user_id = ? ORDER BY capability",
                String.class, targetUserId);
        return new FleetCapabilityGrantView(targetUserId, caps);
    }

    @Transactional
    public FleetCapabilityGrantView revokeFleetCapability(CorePrincipal actor, UUID targetUserId, String rawCapability) {
        if (actor.role() != HumanRole.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (targetUserId == null || rawCapability == null || rawCapability.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String capability = rawCapability.trim().toUpperCase(Locale.ROOT);
        if (!lockIdentity(actor.id(), false)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var target = directory.byId(targetUserId);
        if (target == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        jdbc.query("SELECT casms_core.revoke_fleet_capability(?, ?, ?)", rs -> {}, actor.id(), targetUserId, capability);
        var caps = jdbc.queryForList(
                "SELECT capability FROM casms_core.fleet_capability WHERE user_id = ? ORDER BY capability",
                String.class, targetUserId);
        return new FleetCapabilityGrantView(targetUserId, caps);
    }

    @Transactional(readOnly = true)
    public List<String> listFleetCapabilities(UUID userId) {
        if (userId == null) {
            return List.of();
        }
        return jdbc.queryForList(
                "SELECT capability FROM casms_core.fleet_capability WHERE user_id = ? ORDER BY capability",
                String.class, userId);
    }

    private Map<UUID, List<String>> loadFleetCapabilitiesForUsers(List<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(userIds.size(), "?"));
        Map<UUID, List<String>> byUser = new java.util.HashMap<>();
        jdbc.query(
                "SELECT user_id, capability FROM casms_core.fleet_capability WHERE user_id IN (" + placeholders + ") ORDER BY user_id, capability",
                rs -> {
                    UUID uid = rs.getObject("user_id", UUID.class);
                    byUser.computeIfAbsent(uid, k -> new ArrayList<>()).add(rs.getString("capability"));
                },
                userIds.toArray());
        return byUser;
    }

    public record FleetCapabilityGrantView(UUID userId, List<String> capabilities) {}

    public record Invitation(UUID userId, String token, Instant expiresAt,
                             String emailDeliveryStatus, String recipientEmailMasked) {}

    public record AdminUserSummary(
            UUID id,
            String username,
            HumanRole role,
            String status,
            UUID supplierId,
            String supplierStatus,
            int activeShipAssignmentCount,
            int activeCruiseAssignmentCount,
            String email,
            List<String> fleetCapabilities,
            boolean neverActivated,
            boolean hasPassword) {
        public AdminUserSummary(
                UUID id, String username, HumanRole role, String status, UUID supplierId,
                String supplierStatus, int activeShipAssignmentCount, int activeCruiseAssignmentCount,
                String email, List<String> fleetCapabilities) {
            this(id, username, role, status, supplierId, supplierStatus,
                    activeShipAssignmentCount, activeCruiseAssignmentCount, email, fleetCapabilities,
                    false, true);
        }
    }

    public record AdminUserPage(
            List<AdminUserSummary> items,
            long total,
            int page,
            int size) {}

    public record AdminUserStatusView(
            UUID id,
            String username,
            HumanRole role,
            String status,
            UUID supplierId) {}

    public record AssignmentCandidate(
            UUID id,
            String username,
            HumanRole role,
            boolean eligible) {}

    /**
     * SC-BE04: Minimal IAM supplier reference lookup for ADMIN account invitation & role assignment.
     * Exposes only identity/status/kind/eligibility — NEVER contract terms, rates, or commercial catalogue.
     */
    @Transactional(readOnly = true)
    public SupplierLookupPage lookupSuppliersForAdmin(
            CorePrincipal actor, String q, String status, String kind, int page, int size) {
        if (actor == null || actor.role() != HumanRole.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        StringBuilder where = new StringBuilder("WHERE true");
        List<Object> params = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            String escaped = q.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            where.append(" AND lower(s.name) LIKE ? ESCAPE '\\'");
            params.add("%" + escaped + "%");
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND s.status = ?");
            params.add(status.trim().toUpperCase(Locale.ROOT));
        }
        if (kind != null && !kind.isBlank()) {
            where.append(" AND s.kind = ?");
            params.add(kind.trim().toUpperCase(Locale.ROOT));
        }
        long total = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.supplier s " + where, Long.class, params.toArray());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(safeSize);
        pageParams.add((long) safePage * safeSize);
        List<SupplierLookupItem> items = jdbc.query("""
                SELECT s.id, s.name, s.kind, s.status
                FROM casms_core.supplier s
                """ + where + " ORDER BY lower(s.name) ASC, s.id ASC LIMIT ? OFFSET ?",
                (rs, n) -> {
                    String st = rs.getString("status");
                    return new SupplierLookupItem(
                            rs.getObject("id", UUID.class),
                            rs.getString("name"),
                            rs.getString("kind"),
                            st,
                            "ACTIVE".equals(st));
                }, pageParams.toArray());
        return new SupplierLookupPage(items, total, safePage, safeSize);
    }

    public record SupplierLookupItem(
            UUID supplierId,
            String displayName,
            String kind,
            String status,
            boolean eligibleForAccountAssignment) {}

    public record SupplierLookupPage(
            List<SupplierLookupItem> items,
            long total,
            int page,
            int size) {}

    public record AssignmentCandidatePage(
            List<AssignmentCandidate> items,
            long total,
            int page,
            int size) {}
}

