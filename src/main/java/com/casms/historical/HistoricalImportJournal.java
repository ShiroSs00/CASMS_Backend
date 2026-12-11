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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        private final long targetLockKey;
        private final long datasetLockKey;
        private boolean closed = false;

        private DatasetLockHandle(Connection connection, long targetLockKey, long datasetLockKey) {
            this.connection = connection;
            this.targetLockKey = targetLockKey;
            this.datasetLockKey = datasetLockKey;
        }

        public void assertLockStillHeld() {
            if (closed) {
                throw new IllegalStateException("LOCK_SESSION_CLOSED: Historical import lock handle is already closed.");
            }
            try {
                if (connection.isClosed() || !connection.isValid(2)) {
                    throw new IllegalStateException("LOCK_SESSION_LOST: Advisory lock JDBC connection is no longer valid.");
                }
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT COUNT(*) FROM pg_locks WHERE locktype = 'advisory' AND pid = pg_backend_pid() AND granted = true")) {
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next() || rs.getInt(1) < 2) {
                            throw new IllegalStateException("LOCK_SESSION_LOST: Target or dataset advisory lock is no longer held by session.");
                        }
                    }
                }
            } catch (IllegalStateException ise) {
                throw ise;
            } catch (Exception ex) {
                throw new IllegalStateException("LOCK_SESSION_CHECK_FAILED: " + ex.getMessage(), ex);
            }
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            boolean unlockedCleanly = false;
            try (PreparedStatement ps = connection.prepareStatement("SELECT pg_advisory_unlock(?), pg_advisory_unlock(?)")) {
                ps.setLong(1, datasetLockKey);
                ps.setLong(2, targetLockKey);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && rs.getBoolean(1) && rs.getBoolean(2)) {
                        unlockedCleanly = true;
                    }
                }
            } catch (Exception ignored) {
                // Unlock failed; abort connection below so HikariCP never reuses a connection holding locks
            } finally {
                try {
                    if (!unlockedCleanly) {
                        connection.abort(Runnable::run);
                    }
                } catch (Exception ignored) {}
                try {
                    connection.close();
                } catch (Exception ignored) {}
            }
        }
    }

    public DatasetLockHandle acquireDatasetLock(String datasetId) {
        long targetLockKey = deriveStableLockKey("__TARGET_WIDE__");
        long datasetLockKey = deriveStableLockKey(datasetId);
        Connection conn = null;
        try {
            conn = dataSource.getConnection();
            try (PreparedStatement ps = conn.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                ps.setLong(1, targetLockKey);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next() || !rs.getBoolean(1)) {
                        conn.close();
                        throw new IllegalStateException(
                                "TARGET_IMPORT_LOCK_BUSY: Another historical import process is currently mutating this target database.");
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                ps.setLong(1, datasetLockKey);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next() || !rs.getBoolean(1)) {
                        try (PreparedStatement unlock = conn.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                            unlock.setLong(1, targetLockKey);
                            unlock.execute();
                        } catch (Exception ignored) {}
                        conn.close();
                        throw new IllegalStateException(
                                "DATASET_IMPORT_LOCK_BUSY: Another historical import process holds the advisory lock for dataset " + datasetId);
                    }
                }
            }
            return new DatasetLockHandle(conn, targetLockKey, datasetLockKey);
        } catch (RuntimeException re) {
            if (conn != null) {
                try { conn.abort(Runnable::run); } catch (Exception ignored) {}
                try { conn.close(); } catch (Exception ignored) {}
            }
            throw re;
        } catch (Exception ex) {
            if (conn != null) {
                try { conn.abort(Runnable::run); } catch (Exception ignored) {}
                try { conn.close(); } catch (Exception ignored) {}
            }
            throw new IllegalStateException("Failed to acquire session-bound advisory locks for " + datasetId, ex);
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

    public record JournalEntry(UUID domainId, String contentHash) {}

    public Map<String, JournalEntry> loadJournalEntries(String datasetId, String entityType) {
        Map<String, JournalEntry> map = new LinkedHashMap<>();
        for (var r : jdbc.queryForList("""
                SELECT source_key, domain_id, content_hash
                FROM casms_history_input.import_journal
                WHERE dataset_id=? AND entity_type=?
                """, datasetId, entityType)) {
            map.put(String.valueOf(r.get("source_key")),
                    new JournalEntry((UUID) r.get("domain_id"), String.valueOf(r.get("content_hash")).trim()));
        }
        return map;
    }

    public Optional<UUID> lookupPreloaded(Map<String, JournalEntry> preloaded, String entityType,
                                          String sourceKey, String expectedHash) {
        JournalEntry e = preloaded.get(sourceKey);
        if (e == null) return Optional.empty();
        if (expectedHash != null && !expectedHash.equalsIgnoreCase(e.contentHash())) {
            throw new IllegalStateException("IDEMPOTENCY_MAPPING_CONFLICT for " + entityType + ":" + sourceKey
                    + " (storedHash=" + e.contentHash() + ", expectedHash=" + expectedHash + ")");
        }
        return Optional.of(e.domainId());
    }

    public void recordMappingsBatch(List<Object[]> rows) {
        if (rows == null || rows.isEmpty()) return;
        String sql = """
                INSERT INTO casms_history_input.import_journal
                    (dataset_id, entity_type, source_key, domain_id, content_hash, outcome, note)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """;
        for (int i = 0; i < rows.size(); i += 500) {
            jdbc.batchUpdate(sql, rows.subList(i, Math.min(i + 500, rows.size())));
        }
    }

    public static void batchUpdateChunked(JdbcTemplate jdbc, String sql, List<Object[]> rows) {
        if (rows == null || rows.isEmpty()) return;
        for (int i = 0; i < rows.size(); i += 500) {
            jdbc.batchUpdate(sql, rows.subList(i, Math.min(i + 500, rows.size())));
        }
    }

    public Optional<String> findCheckpointStatus(String datasetId, String phaseKey) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema='casms_history_input' AND table_name='import_checkpoint')",
                Boolean.class);
        if (!Boolean.TRUE.equals(exists)) return Optional.empty();
        var rows = jdbc.queryForList("""
                SELECT status, plan_hash FROM casms_history_input.import_checkpoint
                WHERE dataset_id=? AND phase_key=?
                """, datasetId, phaseKey);
        if (rows.isEmpty()) return Optional.empty();
        return Optional.of(String.valueOf(rows.getFirst().get("status")));
    }

    public void assertPhasePlanConsistent(String datasetId, String phaseKey, String expectedPlanHash) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema='casms_history_input' AND table_name='import_checkpoint')",
                Boolean.class);
        if (!Boolean.TRUE.equals(exists)) return;
        var rows = jdbc.queryForList("""
                SELECT status, plan_hash FROM casms_history_input.import_checkpoint
                WHERE dataset_id=? AND phase_key=?
                """, datasetId, phaseKey);
        if (rows.isEmpty()) return;
        String storedHash = String.valueOf(rows.getFirst().get("plan_hash")).trim();
        String storedStatus = String.valueOf(rows.getFirst().get("status")).trim();
        if ("COMPLETED".equals(storedStatus) && !expectedPlanHash.equalsIgnoreCase(storedHash)) {
            throw new IllegalStateException("CHECKPOINT_PLAN_HASH_CONFLICT for phase=" + phaseKey
                    + " (storedPlanHash=" + storedHash + ", currentPlanHash=" + expectedPlanHash + ")");
        }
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
