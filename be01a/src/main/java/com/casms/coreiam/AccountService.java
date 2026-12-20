package com.casms.coreiam;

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
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService {
    private final JdbcTemplate jdbc;
    private final AccountDirectory directory;
    private final PasswordEncoder encoder;
    private final CoreTokens tokens;
    private final IamPolicy policy;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;

    AccountService(JdbcTemplate jdbc, AccountDirectory directory, PasswordEncoder encoder, CoreTokens tokens,
                   IamPolicy policy) {
        this.jdbc = jdbc;
        this.directory = directory;
        this.encoder = encoder;
        this.tokens = tokens;
        this.policy = policy;
        dummyHash = encoder.encode(newSecret());
    }

    @Transactional
    public UUID register(String username, String password, HumanRole role) {
        if (role != HumanRole.PASSENGER) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return insertUser(username, passwordHash(password), "ACTIVE", role);
    }

    public String login(String username, String password) {
        if (!validPasswordLength(password)) {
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
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return tokens.issue(account.principal());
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
        jdbc.update("UPDATE casms_core.app_user SET password_hash = ? WHERE id = ?",
                passwordHash(newPassword), actor.id());
    }

    @Transactional
    public Invitation invite(CorePrincipal actor, String username, HumanRole role, UUID supplierId) {
        policy.requireAdministration(actor);
        if (role == null || (role == HumanRole.SUPPLIER) != (supplierId != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        UUID id = insertUser(username, null, "PENDING", role);
        if (supplierId != null) {
            if (!activeSupplier(supplierId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
        }
        return newInvite(id);
    }

    @Transactional
    public Invitation reset(CorePrincipal actor, UUID id) {
        policy.requireAdministration(actor);
        if (!lockIdentity(id, false)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return newInvite(id);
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
                SELECT u.id, u.username, u.role, u.status,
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

        List<AdminUserSummary> items = jdbc.query(selectSql, (rs, rowNum) -> new AdminUserSummary(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                HumanRole.valueOf(rs.getString("role")),
                rs.getString("status"),
                rs.getObject("supplier_id", UUID.class),
                rs.getString("supplier_status"),
                rs.getInt("active_ship_count"),
                rs.getInt("active_cruise_count")
        ), pageParams.toArray());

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
            throw new IamRuleViolationException(HttpStatus.CONFLICT, "ACCOUNT_PENDING_ACTIVATION",
                    "Pending account must complete activation with a valid invitation token", List.of());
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
        String purpose = inviteRows.getFirst().get("invite_purpose") == null
                ? "ADMIN_INVITE" : inviteRows.getFirst().get("invite_purpose").toString();
        if ("PASSENGER_AUTO_PROVISION".equals(purpose)) {
            // P041-R03: Auto-provisioned passengers MUST complete phone OTP activation, NEVER bypass via generic invite!
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        UUID id = (UUID) inviteRows.getFirst().get("user_id");
        if (id == null || !lockIdentity(id, true)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var account = directory.byId(id);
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
        boolean validPhoneUsername = role == HumanRole.PASSENGER && PhoneNormalizer.tryNormalize(username).isPresent();
        if (username == null || (!validPhoneUsername && !username.matches("[A-Za-z0-9][A-Za-z0-9_.@-]{2,99}"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String normalizedPhone = validPhoneUsername ? PhoneNormalizer.tryNormalize(username).orElse(null) : null;
        String storedUsername = normalizedPhone != null ? normalizedPhone : username;
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, status, role, normalized_phone)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, storedUsername, passwordHash, status, role.name(), normalizedPhone);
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

    private Invitation newInvite(UUID id) {
        jdbc.update("DELETE FROM casms_core.user_invite WHERE user_id = ?", id);
        String token = newSecret();
        Instant expires = Instant.now().plusSeconds(3600);
        jdbc.update("INSERT INTO casms_core.user_invite(token_hash, user_id, expires_at) VALUES (?, ?, ?)",
                hashToken(token), id, OffsetDateTime.ofInstant(expires, ZoneOffset.UTC));
        return new Invitation(id, token, expires);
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
        directory.byId(targetUserId);
        jdbc.query("SELECT casms_core.revoke_fleet_capability(?, ?, ?)", rs -> {}, actor.id(), targetUserId, capability);
        var caps = jdbc.queryForList(
                "SELECT capability FROM casms_core.fleet_capability WHERE user_id = ? ORDER BY capability",
                String.class, targetUserId);
        return new FleetCapabilityGrantView(targetUserId, caps);
    }

    public record FleetCapabilityGrantView(UUID userId, List<String> capabilities) {}

    public record Invitation(UUID userId, String token, Instant expiresAt) {}

    public record AdminUserSummary(
            UUID id,
            String username,
            HumanRole role,
            String status,
            UUID supplierId,
            String supplierStatus,
            int activeShipAssignmentCount,
            int activeCruiseAssignmentCount) {}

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
            where.append(" AND lower(s.name) LIKE ?");
            params.add("%" + q.trim().toLowerCase(Locale.ROOT) + "%");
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

