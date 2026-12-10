package com.casms.historical;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BE-P0-11 / BE-P0-12 / FIX-05: Read-only preflight inspection, target identity & permission verification,
 * structured backup manifest validation, existing-data collision detection, and production isolation guard.
 */
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalPreflightGuard {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;

    public record PreflightReport(
            String datasetId,
            String dbName,
            String dbUser,
            boolean isSuperuser,
            String flywayLineage,
            Map<String, Long> existingDomainCounts,
            Map<String, Long> collisions,
            List<String> blockers) {
        public boolean passed() {
            return blockers.isEmpty();
        }
    }

    /**
     * Pure read-only preflight inspection against target database.
     * Never writes, truncates, or modifies any schema or domain table.
     */
    @Transactional(readOnly = true)
    public PreflightReport inspect(HistoricalImportConfig config, boolean deployedTarget) {
        List<String> blockers = new ArrayList<>();
        Map<String, Long> domainCounts = new LinkedHashMap<>();
        Map<String, Long> collisions = new LinkedHashMap<>();

        String dbName = queryString("SELECT current_database()");
        String dbUser = queryString("SELECT current_user");
        boolean isSuperuser = Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT rolsuper FROM pg_roles WHERE rolname = current_user", Boolean.class));

        // Check basic schema privileges
        boolean hasPublicUsage = Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT has_schema_privilege(current_user, 'public', 'USAGE')", Boolean.class));
        if (!hasPublicUsage) {
            blockers.add("DB_ROLE_MISSING_PUBLIC_USAGE: user=" + dbUser);
        }

        // Check Flyway lineage compatibility (full history, no LIMIT 10)
        String lineage = detectFlywayLineage(blockers);

        // Existing domain counts (read-only)
        long cruises = safeCount("\"Cruise\"");
        long bookings = safeCount("\"Booking\"");
        long passengers = safeCount("\"Passenger\"");
        long users = safeCount("\"User\"");
        long payments = safeCount("\"Payment\"");
        long suppliers = safeCount("\"Supplier\"");
        long packages = safeCount("\"SupplierContractOffering\"");
        long invoices = safeCount("\"Invoice\"");

        domainCounts.put("cruises", cruises);
        domainCounts.put("bookings", bookings);
        domainCounts.put("passengers", passengers);
        domainCounts.put("users", users);
        domainCounts.put("payments", payments);
        domainCounts.put("suppliers", suppliers);
        domainCounts.put("supplierOfferings", packages);
        domainCounts.put("invoices", invoices);

        boolean stagingExists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.schemata WHERE schema_name = 'casms_history_input')",
                Boolean.class));
        domainCounts.put("stagingSchemaExists", stagingExists ? 1L : 0L);

        boolean journalExists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema='casms_history_input' AND table_name='import_journal')",
                Boolean.class));
        long existingJournalRows = journalExists
                ? queryLong("SELECT COUNT(*) FROM casms_history_input.import_journal WHERE dataset_id = ?", config.getDatasetId())
                : 0L;
        domainCounts.put("existingDatasetJournalRows", existingJournalRows);

        // BE-P0-12: Real-customer isolation check on deployed target
        if (deployedTarget) {
            String envClass = config.getEnvironmentClassification() == null
                    ? "" : config.getEnvironmentClassification().trim().toUpperCase();
            if ("PRODUCTION".equals(envClass) && !config.isApprovedProductionIsolation()) {
                blockers.add("PRODUCTION_ISOLATION_REQUIRED: Synthetic historical import blocked on PRODUCTION.");
            }
            if ((bookings > 0 || payments > 0) && existingJournalRows == 0 && "PRODUCTION".equals(envClass)) {
                blockers.add("REAL_CUSTOMER_DATA_DETECTED: Existing non-historical bookings=" + bookings
                        + ", payments=" + payments + " on PRODUCTION target.");
            }
        }

        // BE-P0-12: Collision checks when staging schema is loaded
        if (stagingExists && tableExists("casms_history_input", "voyage")) {
            long voyageCodeCollisions = queryLong("""
                    SELECT COUNT(*) FROM casms_history_input.voyage v
                    JOIN "Cruise" c ON c.cruise_code = v.voyage_key
                    WHERE NOT EXISTS (
                        SELECT 1 FROM information_schema.tables t
                        WHERE t.table_schema='casms_history_input' AND t.table_name='import_journal'
                    ) OR c.cruise_id NOT IN (
                        SELECT domain_id FROM casms_history_input.import_journal
                        WHERE dataset_id = ? AND entity_type = 'CRUISE'
                    )
                    """, config.getDatasetId());
            collisions.put("voyageCodeCollisions", voyageCodeCollisions);
            if (voyageCodeCollisions > 0) {
                blockers.add("COLLISION_VOYAGE_CODE: count=" + voyageCodeCollisions);
            }
        }

        if (stagingExists && tableExists("casms_history_input", "booking")) {
            long bookingCodeCollisions = queryLong("""
                    SELECT COUNT(*) FROM casms_history_input.booking sb
                    JOIN "Booking" b ON b.booking_reference = sb.booking_key
                    WHERE NOT EXISTS (
                        SELECT 1 FROM information_schema.tables t
                        WHERE t.table_schema='casms_history_input' AND t.table_name='import_journal'
                    ) OR b.booking_id NOT IN (
                        SELECT domain_id FROM casms_history_input.import_journal
                        WHERE dataset_id = ? AND entity_type = 'BOOKING'
                    )
                    """, config.getDatasetId());
            collisions.put("bookingCodeCollisions", bookingCodeCollisions);
            if (bookingCodeCollisions > 0) {
                blockers.add("COLLISION_BOOKING_CODE: count=" + bookingCodeCollisions);
            }
        }

        if (stagingExists && tableExists("casms_history_input", "payment")) {
            long paymentRefCollisions = queryLong("""
                    SELECT COUNT(*) FROM casms_history_input.payment sp
                    JOIN "Payment" p ON p.processor_reference = sp.payment_key
                    WHERE NOT EXISTS (
                        SELECT 1 FROM information_schema.tables t
                        WHERE t.table_schema='casms_history_input' AND t.table_name='import_journal'
                    ) OR p.payment_id NOT IN (
                        SELECT domain_id FROM casms_history_input.import_journal
                        WHERE dataset_id = ? AND entity_type = 'PAYMENT'
                    )
                    """, config.getDatasetId());
            collisions.put("paymentRefCollisions", paymentRefCollisions);
            if (paymentRefCollisions > 0) {
                blockers.add("COLLISION_PAYMENT_REF: count=" + paymentRefCollisions);
            }
        }

        return new PreflightReport(
                config.getDatasetId(),
                dbName,
                dbUser,
                isSuperuser,
                lineage,
                domainCounts,
                collisions,
                blockers
        );
    }

    /**
     * FIX-05: Structured backup manifest verification.
     * Rejects bare non-empty strings. Requires verifiable JSON manifest (file path or inline JSON) containing:
     * targetDatabaseId, createdAt (non-future ISO-8601), integritySha256 (64-char hex),
     * datasetId, restoreVerified=true (or approvedRestoreProcedureRef), and authorizedApprovedBy.
     */
    public void verifyBackupManifest(HistoricalImportConfig config) {
        String ref = config.getBackupReference();
        if (ref == null || ref.isBlank()) {
            throw new IllegalStateException("BACKUP_MANIFEST_MISSING: backupReference is required.");
        }
        String rawJson;
        String trimmed = ref.trim();
        if (trimmed.startsWith("{")) {
            rawJson = trimmed;
        } else {
            Path p = Path.of(trimmed);
            if (!Files.exists(p) || !Files.isRegularFile(p)) {
                throw new IllegalStateException(
                        "BACKUP_MANIFEST_UNVERIFIABLE: backupReference must be an existing JSON backup manifest file or structured JSON object, got '" + trimmed + "'.");
            }
            try {
                rawJson = Files.readString(p);
            } catch (Exception ex) {
                throw new IllegalStateException("BACKUP_MANIFEST_READ_ERROR: " + ex.getMessage(), ex);
            }
        }
        Map<String, Object> manifest;
        try {
            manifest = MAPPER.readValue(rawJson, new TypeReference<>() {});
        } catch (Exception ex) {
            throw new IllegalStateException("BACKUP_MANIFEST_INVALID_JSON: " + ex.getMessage(), ex);
        }

        String targetDbId = manifest.get("targetDatabaseId") == null ? "" : manifest.get("targetDatabaseId").toString().trim();
        String expectedTarget = config.getExpectedTargetId() == null ? "" : config.getExpectedTargetId().trim();
        if (targetDbId.isEmpty() || (!expectedTarget.isEmpty() && !expectedTarget.equals(targetDbId))) {
            throw new IllegalStateException("BACKUP_MANIFEST_TARGET_MISMATCH: expected=" + expectedTarget + ", actual=" + targetDbId);
        }
        String dsId = manifest.get("datasetId") == null ? "" : manifest.get("datasetId").toString().trim();
        if (!config.getDatasetId().equals(dsId)) {
            throw new IllegalStateException("BACKUP_MANIFEST_DATASET_MISMATCH: expected=" + config.getDatasetId() + ", actual=" + dsId);
        }
        String createdAtStr = manifest.get("createdAt") == null ? "" : manifest.get("createdAt").toString().trim();
        try {
            Instant createdAt = OffsetDateTime.parse(createdAtStr).toInstant();
            if (createdAt.isAfter(Instant.now().plusSeconds(60))) {
                throw new IllegalStateException("BACKUP_MANIFEST_FUTURE_TIMESTAMP: " + createdAtStr);
            }
        } catch (IllegalStateException ise) {
            throw ise;
        } catch (Exception ex) {
            throw new IllegalStateException("BACKUP_MANIFEST_INVALID_CREATED_AT: " + createdAtStr);
        }
        String sha = manifest.get("integritySha256") == null ? "" : manifest.get("integritySha256").toString().trim();
        if (!sha.matches("^[0-9a-fA-F]{64}$")) {
            throw new IllegalStateException("BACKUP_MANIFEST_INVALID_SHA256: integritySha256 must be a 64-character hex SHA-256 digest.");
        }
        boolean restoreVerified = Boolean.TRUE.equals(manifest.get("restoreVerified"));
        String restoreProc = manifest.get("approvedRestoreProcedureRef") == null ? "" : manifest.get("approvedRestoreProcedureRef").toString().trim();
        if (!restoreVerified && restoreProc.isEmpty()) {
            throw new IllegalStateException("BACKUP_MANIFEST_RESTORE_UNVERIFIED: requires restoreVerified=true or approvedRestoreProcedureRef.");
        }
        String approver = manifest.get("authorizedApprovedBy") == null ? "" : manifest.get("authorizedApprovedBy").toString().trim();
        if (approver.isEmpty()) {
            throw new IllegalStateException("BACKUP_MANIFEST_APPROVER_MISSING: authorizedApprovedBy is required.");
        }
    }

    private String detectFlywayLineage(List<String> blockers) {
        boolean hasFlyway = tableExists("public", "flyway_schema_history");
        if (!hasFlyway) {
            blockers.add("FLYWAY_HISTORY_MISSING");
            return "UNKNOWN";
        }
        Long failedCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = false", Long.class);
        if (failedCount != null && failedCount > 0) {
            blockers.add("FLYWAY_FAILED_MIGRATIONS: count=" + failedCount);
        }
        Long hasV64 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '64' AND success = true", Long.class);
        Long hasV214 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '214' AND success = true", Long.class);
        boolean nativeOk = hasV64 != null && hasV64 > 0;
        boolean legacyOk = hasV214 != null && hasV214 > 0;
        if (nativeOk && legacyOk) {
            blockers.add("FLYWAY_MIXED_LINEAGE: Both V64 and V214 applied on same database.");
            return "MIXED_INVALID";
        }
        if (nativeOk) {
            return "NATIVE_V64";
        }
        if (legacyOk) {
            return "LEGACY_V214";
        }
        blockers.add("FLYWAY_SCHEMA_INCOMPATIBLE: Neither V64 (native) nor V214 (legacy) workforce package migration is applied.");
        return "INCOMPATIBLE";
    }

    private boolean tableExists(String schema, String table) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema = ? AND table_name = ?)",
                Boolean.class, schema, table);
        return Boolean.TRUE.equals(exists);
    }

    private long safeCount(String quotedTable) {
        try {
            Long c = jdbc.queryForObject("SELECT COUNT(*) FROM " + quotedTable, Long.class);
            return c == null ? 0L : c;
        } catch (Exception ex) {
            return -1L;
        }
    }

    private long queryLong(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0L : v;
    }

    private String queryString(String sql) {
        String s = jdbc.queryForObject(sql, String.class);
        return s == null ? "" : s;
    }
}
