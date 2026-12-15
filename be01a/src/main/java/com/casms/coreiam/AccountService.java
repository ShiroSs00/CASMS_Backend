package com.casms.coreiam;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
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
        String hash = account == null || account.passwordHash() == null ? dummyHash : account.passwordHash();
        if (!encoder.matches(password, hash) || account == null || !account.permitsLogin()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return tokens.issue(account.principal());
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

    @Transactional
    public CorePrincipal changeRole(CorePrincipal actor, UUID id, HumanRole newRole, UUID supplierId) {
        policy.requireAdministration(actor);
        if (newRole == null || (newRole == HumanRole.SUPPLIER) != (supplierId != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (!lockIdentity(id, true)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var current = directory.byId(id);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (current.role() == HumanRole.SHIP_MANAGER && newRole != HumanRole.SHIP_MANAGER) {
            Long activeShips = jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.ship_manager_assignment WHERE manager_user_id = ? AND assignment_status = 'ACTIVE'",
                    Long.class, id);
            if (activeShips != null && activeShips > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
        }
        if (supplierId != null && !activeSupplier(supplierId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        jdbc.update("""
                UPDATE casms_core.cruise_manager
                SET active = false, revoked_at = now(), revoked_by = ?
                WHERE manager_user_id = ? AND active = true AND assignment_type <> ?
                """, actor.id(), id, newRole.name());
        jdbc.update("DELETE FROM casms_core.supplier_account WHERE user_id = ?", id);
        jdbc.update("UPDATE casms_core.app_user SET role = ?, auth_version = auth_version + 1 WHERE id = ?",
                newRole.name(), id);
        if (supplierId != null) {
            jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
        }
        return directory.byId(id).principal();
    }

    @Transactional
    public void activate(String token, String password) {
        String tokenHash = hashToken(token);
        UUID id = jdbc.query("SELECT user_id FROM casms_core.user_invite WHERE token_hash = ? AND expires_at > now()",
                (rs, row) -> rs.getObject(1, UUID.class), tokenHash).stream().findFirst().orElse(null);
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
        if (username == null || !username.matches("[A-Za-z0-9][A-Za-z0-9_.@-]{2,99}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, status, role)
                VALUES (?, ?, ?, ?, ?)
                """, id, username, passwordHash, status, role.name());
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

    public record Invitation(UUID userId, String token, Instant expiresAt) {}
}

