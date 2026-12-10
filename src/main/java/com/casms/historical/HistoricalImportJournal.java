package com.casms.historical;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Fixture-only mapping journal & checkpoint store inside staging schema casms_history_input.
 * Enforces dataset advisory locking, idempotent resume, and content-hash verification without modifying domain schema.
 */
@Component
@Profile("historical-import")
@RequiredArgsConstructor
public class HistoricalImportJournal {

    private final JdbcTemplate jdbc;

    public void acquireDatasetLock(String datasetId) {
        long lockKey = Math.abs((long) datasetId.hashCode());
        Boolean acquired = jdbc.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, lockKey);
        if (!Boolean.TRUE.equals(acquired)) {
            throw new IllegalStateException("Another historical import process holds the advisory lock for dataset " + datasetId);
        }
    }

    public void releaseDatasetLock(String datasetId) {
        long lockKey = Math.abs((long) datasetId.hashCode());
        jdbc.queryForObject("SELECT pg_advisory_unlock(?)", Boolean.class, lockKey);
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
            throw new IllegalStateException("Resume conflict for " + entityType + ":" + sourceKey
                    + " (storedHash=" + storedHash + ", expectedHash=" + expectedHash + ")");
        }
        return Optional.of((UUID) rows.getFirst().get("domain_id"));
    }

    public void recordMapping(String datasetId, String entityType, String sourceKey,
                              UUID domainId, String contentHash, String outcome, String note) {
        jdbc.update("""
                INSERT INTO casms_history_input.import_journal
                    (dataset_id, entity_type, source_key, domain_id, content_hash, outcome, note)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (dataset_id, entity_type, source_key) DO NOTHING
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
