package com.casms.historical;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * BE-P0-08: Session-bound PostgreSQL advisory lock + strict idempotency journal & checkpoints.
 * Guarantees acquire and release run on the exact same physical JDBC Connection (never leaking locks
 * into the HikariCP pool), uses SHA-256 64-bit lock key derivation, and rejects mismatched mapping conflicts.
 */
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalImportJournal {

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    public static final class DatasetLockHandle implements AutoCloseable {
        private final Connection connection;
        private final long lockKey;
        private boolean closed = false;

        private DatasetLockHandle(Connection connection, long lockKey) {
            this.connection = connection;
            this.lockKey = lockKey;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            try (PreparedStatement ps = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                ps.setLong(1, lockKey);
                ps.execute();
            } catch (Exception ignored) {
                // Closing connection also releases session-level advisory locks
            } finally {
                try {
                    connection.close();
                } catch (Exception ignored) {}
            }
        }
    }

    public DatasetLockHandle acquireDatasetLock(String datasetId) {
        long lockKey = deriveStableLockKey(datasetId);
        Connection conn = null;
        try {
            conn = dataSource.getConnection();
            try (PreparedStatement ps = conn.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                ps.setLong(1, lockKey);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next() || !rs.getBoolean(1)) {
                        conn.close();
                        throw new IllegalStateException(
                                "Another historical import process holds the advisory lock for dataset " + datasetId);
                    }
                }
            }
            return new DatasetLockHandle(conn, lockKey);
        } catch (RuntimeException re) {
            if (conn != null) {
                try { conn.close(); } catch (Exception ignored) {}
            }
            throw re;
        } catch (Exception ex) {
            if (conn != null) {
                try { conn.close(); } catch (Exception ignored) {}
            }
            throw new IllegalStateException("Failed to acquire session-bound advisory lock for " + datasetId, ex);
        }
    }

    public static long deriveStableLockKey(String datasetId) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(("CASMS_HIST_LOCK:" + datasetId).getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(digest, 0, 8).getLong();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public void ensureControlTables() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS casms_history_input.import_journal (
                    dataset_id varchar(80) NOT NULL,
                    entity_type varchar(60) NOT NULL,
                    source_key varchar(160) NOT NULL,
                    domain_id uuid NOT NULL,
                    content_hash char(64) NOT NULL,
                    outcome varchar(30) NOT NULL CHECK (outcome IN ('APPLIED','SUBSTITUTED','INAPPLICABLE')),
                    note text,
                    applied_at timestamptz NOT NULL DEFAULT now(),
                    PRIMARY KEY (dataset_id, entity_type, source_key)
                )
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS casms_history_input.import_checkpoint (
                    dataset_id varchar(80) NOT NULL,
                    phase_key varchar(80) NOT NULL,
                    plan_hash char(64) NOT NULL,
                    status varchar(20) NOT NULL CHECK (status IN ('COMPLETED','FAILED')),
                    detail text,
                    updated_at timestamptz NOT NULL DEFAULT now(),
                    PRIMARY KEY (dataset_id, phase_key)
                )
                """);
    }

    public Optional<UUID> findMappedDomainId(String datasetId, String entityType, String sourceKey, String expectedHash) {
        var rows = jdbc.queryForList("""
                SELECT domain_id, content_hash
                FROM casms_history_input.import_journal
                WHERE dataset_id=? AND entity_type=? AND source_key=?
                """, datasetId, entityType, sourceKey);
        if (rows.isEmpty()) return Optional.empty();
        String storedHash = String.valueOf(rows.getFirst().get("content_hash")).trim();
        if (expectedHash != null && !expectedHash.equalsIgnoreCase(storedHash)) {
            throw new IllegalStateException("IDEMPOTENCY_MAPPING_CONFLICT for " + entityType + ":" + sourceKey
                    + " (storedHash=" + storedHash + ", expectedHash=" + expectedHash + ")");
        }
        return Optional.of((UUID) rows.getFirst().get("domain_id"));
    }

    /**
     * Strict mapping persistence: never silently hides a conflicting domain_id or content_hash.
     */
    public void recordMapping(String datasetId, String entityType, String sourceKey,
                              UUID domainId, String contentHash, String outcome, String note) {
        var existing = jdbc.queryForList("""
                SELECT domain_id, content_hash
                FROM casms_history_input.import_journal
                WHERE dataset_id=? AND entity_type=? AND source_key=?
                """, datasetId, entityType, sourceKey);
        if (!existing.isEmpty()) {
            UUID storedId = (UUID) existing.getFirst().get("domain_id");
            String storedHash = String.valueOf(existing.getFirst().get("content_hash")).trim();
            if (!domainId.equals(storedId) || !contentHash.equalsIgnoreCase(storedHash)) {
                throw new IllegalStateException("IDEMPOTENCY_MAPPING_CONFLICT on write for " + entityType + ":" + sourceKey
                        + " (storedId=" + storedId + ", newId=" + domainId + ")");
            }
            return;
        }
        jdbc.update("""
                INSERT INTO casms_history_input.import_journal
                    (dataset_id, entity_type, source_key, domain_id, content_hash, outcome, note)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, datasetId, entityType, sourceKey, domainId, contentHash, outcome, note);
    }

    public void recordCheckpoint(String datasetId, String phaseKey, String planHash, String status, String detail) {
        jdbc.update("""
                INSERT INTO casms_history_input.import_checkpoint
                    (dataset_id, phase_key, plan_hash, status, detail, updated_at)
                VALUES (?, ?, ?, ?, ?, now())
                ON CONFLICT (dataset_id, phase_key) DO UPDATE
                SET plan_hash = EXCLUDED.plan_hash,
                    status = EXCLUDED.status,
                    detail = EXCLUDED.detail,
                    updated_at = now()
                """, datasetId, phaseKey, planHash, status, detail);
    }

    public static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
