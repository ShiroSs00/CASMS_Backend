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

        // Existing domain counts (read-only; fail closed if mandatory tables are unreadable)
        long cruises = safeCount("\"Cruise\"", blockers);
        long bookings = safeCount("\"Booking\"", blockers);
        long passengers = safeCount("\"Passenger\"", blockers);
        long users = safeCount("\"User\"", blockers);
        long payments = safeCount("\"Payment\"", blockers);
        long suppliers = safeCount("\"Supplier\"", blockers);
        long packages = safeCount("\"SupplierContractOffering\"", blockers);
        long invoices = safeCount("\"Invoice\"", blockers);
        long onboardAccounts = safeCount("\"OnboardAccount\"", blockers);

        domainCounts.put("cruises", cruises);
        domainCounts.put("bookings", bookings);
        domainCounts.put("passengers", passengers);
        domainCounts.put("users", users);
        domainCounts.put("payments", payments);
        domainCounts.put("suppliers", suppliers);
        domainCounts.put("supplierOfferings", packages);
        domainCounts.put("invoices", invoices);
        domainCounts.put("onboardAccounts", onboardAccounts);

        boolean stagingExists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.schemata WHERE schema_name = 'casms_history_input')",
                Boolean.class));
        domainCounts.put("stagingSchemaExists", stagingExists ? 1L : 0L);

        boolean journalExists = stagingExists && tableExists("casms_history_input", "import_journal");
        long existingJournalRows = journalExists
                ? queryLong("SELECT COUNT(*) FROM casms_history_input.import_journal WHERE dataset_id = ?", config.getDatasetId())
                : 0L;
        domainCounts.put("existingDatasetJournalRows", existingJournalRows);

        // RELEASE-09B: Row-level real-data detection (NOT existingJournalRows == 0).
        // Detect any operational record NOT owned by this datasetId in import_journal.
        long nonHistoricalBookings = journalExists
                ? queryLong("""
                        SELECT COUNT(*) FROM "Booking" b
                        WHERE b.booking_id NOT IN (
                            SELECT domain_id FROM casms_history_input.import_journal
                            WHERE dataset_id = ? AND entity_type = 'BOOKING'
                        )
                        """, config.getDatasetId())
                : Math.max(0L, bookings);
        long nonHistoricalPayments = journalExists
                ? queryLong("""
                        SELECT COUNT(*) FROM "Payment" p
                        WHERE p.payment_id NOT IN (
                            SELECT domain_id FROM casms_history_input.import_journal
                            WHERE dataset_id = ? AND entity_type = 'PAYMENT'
                        )
                        """, config.getDatasetId())
                : Math.max(0L, payments);
        long nonHistoricalInvoices = journalExists
                ? queryLong("""
                        SELECT COUNT(*) FROM "Invoice" i
                        WHERE i.invoice_id NOT IN (
                            SELECT domain_id FROM casms_history_input.import_journal
                            WHERE dataset_id = ? AND entity_type = 'INVOICE'
                        )
                        """, config.getDatasetId())
                : Math.max(0L, invoices);
        long nonHistoricalAccounts = journalExists
                ? queryLong("""
                        SELECT COUNT(*) FROM "OnboardAccount" a
                        WHERE a.onboard_account_id NOT IN (
                            SELECT domain_id FROM casms_history_input.import_journal
                            WHERE dataset_id = ? AND entity_type = 'ONBOARD_ACCOUNT'
                        )
                        """, config.getDatasetId())
                : Math.max(0L, onboardAccounts);
        domainCounts.put("nonHistoricalBookings", nonHistoricalBookings);
        domainCounts.put("nonHistoricalPayments", nonHistoricalPayments);
        domainCounts.put("nonHistoricalInvoices", nonHistoricalInvoices);
        domainCounts.put("nonHistoricalAccounts", nonHistoricalAccounts);

        // RELEASE-09B / TASK 02: Independently provisioned database-side target identity verification
        // Mandatory on ALL deployed targets (fail closed if missing)
        if (!tableExists("public", "casms_target_identity")) {
            if (deployedTarget) {
                blockers.add("TARGET_IDENTITY_TABLE_MISSING: public.casms_target_identity is required on all deployed targets.");
            }
        } else {
            var idRows = jdbc.queryForList(
                    "SELECT target_database_id, environment_classification, isolated_target_marker FROM public.casms_target_identity LIMIT 2");
            if (idRows.size() != 1) {
                blockers.add("TARGET_IDENTITY_METADATA_INVALID: expected 1 row in public.casms_target_identity, found=" + idRows.size());
            } else {
                var row = idRows.getFirst();
                String dbTargetId = row.get("target_database_id") == null ? "" : row.get("target_database_id").toString().trim();
                String dbEnvClass = row.get("environment_classification") == null ? "" : row.get("environment_classification").toString().trim().toUpperCase();
                String dbMarker = row.get("isolated_target_marker") == null ? "" : row.get("isolated_target_marker").toString().trim();
                if ("PRODUCTION".equals(dbEnvClass) && config.isSimulationModeEnabled()) {
                    blockers.add("TARGET_DB_IS_PRODUCTION: Simulation mode strictly forbidden regardless of caller flags.");
                }
                if (config.getExpectedTargetId() != null && !config.getExpectedTargetId().isBlank()
                        && !config.getExpectedTargetId().trim().equals(dbTargetId)) {
                    blockers.add("TARGET_DATABASE_ID_MISMATCH: expected=" + config.getExpectedTargetId().trim() + ", db=" + dbTargetId);
                }
                if (config.getEnvironmentClassification() != null && !config.getEnvironmentClassification().isBlank()
                        && !config.getEnvironmentClassification().trim().equalsIgnoreCase(dbEnvClass)) {
                    blockers.add("TARGET_ENVIRONMENT_MISMATCH: caller=" + config.getEnvironmentClassification().trim() + ", db=" + dbEnvClass);
                }
                if (config.getIsolatedDemoTargetMarker() != null && !config.getIsolatedDemoTargetMarker().isBlank()
                        && !config.getIsolatedDemoTargetMarker().trim().equals(dbMarker)) {
                    blockers.add("TARGET_ISOLATION_MARKER_MISMATCH: caller=" + config.getIsolatedDemoTargetMarker().trim() + ", db=" + dbMarker);
                }
            }
        }

        // BE-P0-12 / RELEASE-09B: Real-customer & simulation isolation check (row-level, never bypassed by journal existence)
        if (deployedTarget || config.isSimulationModeEnabled()) {
            String envClass = config.getEnvironmentClassification() == null
                    ? "" : config.getEnvironmentClassification().trim().toUpperCase();
            if (deployedTarget && "PRODUCTION".equals(envClass) && !config.isApprovedProductionIsolation()) {
                blockers.add("PRODUCTION_ISOLATION_REQUIRED: Synthetic historical import blocked on PRODUCTION.");
            }
            if (deployedTarget && config.isSimulationModeEnabled() && !List.of("QA", "DEMO").contains(envClass)) {
                blockers.add("SIMULATION_ISOLATION_REQUIRED: Simulation mode requires verified QA or DEMO target, got=" + envClass);
            }
            if (nonHistoricalBookings > 0 || nonHistoricalPayments > 0 || nonHistoricalInvoices > 0 || nonHistoricalAccounts > 0) {
                blockers.add("REAL_CUSTOMER_DATA_DETECTED: nonHistoricalBookings=" + nonHistoricalBookings
                        + ", nonHistoricalPayments=" + nonHistoricalPayments
                        + ", nonHistoricalInvoices=" + nonHistoricalInvoices
                        + ", nonHistoricalAccounts=" + nonHistoricalAccounts);
            }
        }

        // BE-P0-12 / RELEASE-09B: Collision checks (safe when import_journal does not yet exist — branch in Java)
        if (stagingExists && tableExists("casms_history_input", "voyage")) {
            long voyageCodeCollisions = journalExists
                    ? queryLong("""
                            SELECT COUNT(*) FROM casms_history_input.voyage v
                            JOIN "Cruise" c ON c.cruise_code = v.voyage_key
                            WHERE c.cruise_id NOT IN (
                                SELECT domain_id FROM casms_history_input.import_journal
                                WHERE dataset_id = ? AND entity_type = 'CRUISE'
                            )
                            """, config.getDatasetId())
                    : queryLong("""
                            SELECT COUNT(*) FROM casms_history_input.voyage v
                            JOIN "Cruise" c ON c.cruise_code = v.voyage_key
                            """);
            collisions.put("voyageCodeCollisions", voyageCodeCollisions);
            if (voyageCodeCollisions > 0) {
                blockers.add("COLLISION_VOYAGE_CODE: count=" + voyageCodeCollisions);
            }
        }

        if (stagingExists && tableExists("casms_history_input", "booking")) {
            long bookingCodeCollisions = journalExists
                    ? queryLong("""
                            SELECT COUNT(*) FROM casms_history_input.booking sb
                            JOIN "Booking" b ON b.booking_reference = sb.booking_key
                            WHERE b.booking_id NOT IN (
                                SELECT domain_id FROM casms_history_input.import_journal
                                WHERE dataset_id = ? AND entity_type = 'BOOKING'
                            )
                            """, config.getDatasetId())
                    : queryLong("""
                            SELECT COUNT(*) FROM casms_history_input.booking sb
                            JOIN "Booking" b ON b.booking_reference = sb.booking_key
                            """);
            collisions.put("bookingCodeCollisions", bookingCodeCollisions);
            if (bookingCodeCollisions > 0) {
                blockers.add("COLLISION_BOOKING_CODE: count=" + bookingCodeCollisions);
            }
        }

        if (stagingExists && tableExists("casms_history_input", "payment")) {
            long paymentRefCollisions = journalExists
                    ? queryLong("""
                            SELECT COUNT(*) FROM casms_history_input.payment sp
                            JOIN "Payment" p ON p.processor_reference = sp.payment_key
                            WHERE p.payment_id NOT IN (
                                SELECT domain_id FROM casms_history_input.import_journal
                                WHERE dataset_id = ? AND entity_type = 'PAYMENT'
                            )
                            """, config.getDatasetId())
                    : queryLong("""
                            SELECT COUNT(*) FROM casms_history_input.payment sp
                            JOIN "Payment" p ON p.processor_reference = sp.payment_key
                            """);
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
            int maxAgeHours = Math.max(1, config.getMaxBackupAgeHours());
            if (createdAt.isBefore(Instant.now().minusSeconds(maxAgeHours * 3600L))) {
                throw new IllegalStateException("BACKUP_MANIFEST_EXPIRED: createdAt=" + createdAtStr
                        + " exceeds maxBackupAgeHours=" + maxAgeHours);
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

        // R05: Require an actual backup artifact file (with live SHA-256 match) OR a trusted provider snapshot reference
        String artifactPath = manifest.get("backupArtifactPath") == null ? "" : manifest.get("backupArtifactPath").toString().trim();
        String providerSnapId = manifest.get("providerSnapshotId") == null ? "" : manifest.get("providerSnapshotId").toString().trim();
        String providerSnapVerifiedAt = manifest.get("providerSnapshotVerifiedAt") == null ? "" : manifest.get("providerSnapshotVerifiedAt").toString().trim();
        String providerAccountRef = manifest.get("providerAccountRef") == null ? "" : manifest.get("providerAccountRef").toString().trim();

        boolean artifactVerified = false;
        if (!artifactPath.isEmpty()) {
            Path ap = Path.of(artifactPath);
            if (!Files.exists(ap) || !Files.isRegularFile(ap)) {
                throw new IllegalStateException("BACKUP_ARTIFACT_MISSING: " + artifactPath);
            }
            try {
                long fileSize = Files.size(ap);
                if (fileSize <= 0) {
                    throw new IllegalStateException("BACKUP_ARTIFACT_EMPTY: " + artifactPath);
                }
                if (manifest.get("artifactSizeBytes") != null) {
                    long expectedSize = Long.parseLong(manifest.get("artifactSizeBytes").toString().trim());
                    if (expectedSize != fileSize) {
                        throw new IllegalStateException("BACKUP_ARTIFACT_SIZE_MISMATCH: expected=" + expectedSize + ", actual=" + fileSize);
                    }
                }
                String actualSha = computeStreamingSha256(ap);
                if (!actualSha.equalsIgnoreCase(sha)) {
                    throw new IllegalStateException("BACKUP_ARTIFACT_SHA256_MISMATCH: expected=" + sha + ", actual=" + actualSha);
                }
                artifactVerified = true;
            } catch (IllegalStateException ise) {
                throw ise;
            } catch (Exception ex) {
                throw new IllegalStateException("BACKUP_ARTIFACT_READ_ERROR: " + ex.getMessage(), ex);
            }
        }
        boolean providerSnapVerified = false;
        if (providerSnapId.matches("^(snap-|prisma-snap-|rds-|pg-backup-)[a-zA-Z0-9._-]+$")
                && !providerAccountRef.isEmpty()
                && !providerSnapVerifiedAt.isEmpty()) {
            try {
                OffsetDateTime.parse(providerSnapVerifiedAt);
            } catch (Exception ex) {
                throw new IllegalStateException("BACKUP_PROVIDER_SNAPSHOT_INVALID_TIMESTAMP: " + providerSnapVerifiedAt);
            }
            // TASK 03: Do not accept provider snapshot claims solely from user-supplied JSON.
            // Require a verifiable detached provider receipt file whose live SHA-256 matches providerSnapshotReceiptSha256.
            String receiptPath = manifest.get("providerSnapshotReceiptPath") == null ? "" : manifest.get("providerSnapshotReceiptPath").toString().trim();
            String receiptSha = manifest.get("providerSnapshotReceiptSha256") == null ? "" : manifest.get("providerSnapshotReceiptSha256").toString().trim();
            if (receiptPath.isEmpty() || !receiptSha.matches("^[0-9a-fA-F]{64}$")) {
                throw new IllegalStateException(
                        "BACKUP_PROVIDER_RECEIPT_MISSING: providerSnapshotId requires verifiable providerSnapshotReceiptPath and 64-char providerSnapshotReceiptSha256.");
            }
            // A11: Reject self-generated importer receipts
            String rpLower = receiptPath.toLowerCase();
            if (rpLower.contains("historical-import") || rpLower.contains("casms_history_input")) {
                throw new IllegalStateException(
                        "BACKUP_PROVIDER_RECEIPT_UNTRUSTED: Importer-generated receipt path cannot serve as independent provider verification.");
            }
            Path rp = Path.of(receiptPath);
            if (!Files.exists(rp) || !Files.isRegularFile(rp)) {
                throw new IllegalStateException("BACKUP_PROVIDER_RECEIPT_FILE_MISSING: " + receiptPath);
            }
            try {
                byte[] rBytes = Files.readAllBytes(rp);
                if (rBytes.length == 0) {
                    throw new IllegalStateException("BACKUP_PROVIDER_RECEIPT_EMPTY: " + receiptPath);
                }
                var md = java.security.MessageDigest.getInstance("SHA-256");
                String actualRSha = java.util.HexFormat.of().formatHex(md.digest(rBytes));
                if (!actualRSha.equalsIgnoreCase(receiptSha)) {
                    throw new IllegalStateException("BACKUP_PROVIDER_RECEIPT_SHA256_MISMATCH: expected=" + receiptSha + ", actual=" + actualRSha);
                }
                providerSnapVerified = true;
            } catch (IllegalStateException ise) {
                throw ise;
            } catch (Exception ex) {
                throw new IllegalStateException("BACKUP_PROVIDER_RECEIPT_READ_ERROR: " + ex.getMessage(), ex);
            }
        }
        if (!artifactVerified && !providerSnapVerified) {
            throw new IllegalStateException(
                    "BACKUP_PROOF_MISSING: Requires either an existing backupArtifactPath matching integritySha256 "
                            + "or a providerSnapshotId backed by a verified providerSnapshotReceiptPath.");
        }

        // RELEASE-09C: Verify actual restore evidence file (never accept bare non-empty string or self-declared boolean)
        String restoreEvidenceRef = manifest.get("restoreVerificationEvidenceRef") == null
                ? "" : manifest.get("restoreVerificationEvidenceRef").toString().trim();
        if (restoreEvidenceRef.isEmpty()) {
            throw new IllegalStateException(
                    "BACKUP_RESTORE_EVIDENCE_MISSING: restoreVerificationEvidenceRef is required.");
        }
        Path restoreEvPath = Path.of(restoreEvidenceRef);
        if (!Files.exists(restoreEvPath) || !Files.isRegularFile(restoreEvPath)) {
            throw new IllegalStateException("BACKUP_RESTORE_EVIDENCE_FILE_MISSING: " + restoreEvidenceRef);
        }
        String expectedRestoreSha = manifest.get("restoreEvidenceSha256") == null
                ? "" : manifest.get("restoreEvidenceSha256").toString().trim();
        if (!expectedRestoreSha.matches("^[0-9a-fA-F]{64}$")) {
            throw new IllegalStateException(
                    "BACKUP_RESTORE_EVIDENCE_SHA256_MISSING: 64-char restoreEvidenceSha256 is mandatory.");
        }
        try {
            String actualRestoreSha = computeStreamingSha256(restoreEvPath);
            if (!actualRestoreSha.equalsIgnoreCase(expectedRestoreSha)) {
                throw new IllegalStateException("BACKUP_RESTORE_EVIDENCE_SHA256_MISMATCH: expected=" + expectedRestoreSha + ", actual=" + actualRestoreSha);
            }
            Map<String, Object> restoreEv = MAPPER.readValue(Files.readString(restoreEvPath), new TypeReference<>() {});
            String restoreStatus = restoreEv.get("restoreStatus") == null ? "" : restoreEv.get("restoreStatus").toString().trim();
            if (!"PASSED".equalsIgnoreCase(restoreStatus)) {
                throw new IllegalStateException("BACKUP_RESTORE_EVIDENCE_NOT_PASSED: status=" + restoreStatus);
            }
            String evBackupSha = restoreEv.get("sourceBackupSha256") == null ? "" : restoreEv.get("sourceBackupSha256").toString().trim();
            if (!sha.equalsIgnoreCase(evBackupSha)) {
                throw new IllegalStateException("BACKUP_RESTORE_EVIDENCE_BACKUP_SHA_MISMATCH: manifest=" + sha + ", restoreEvidence=" + evBackupSha);
            }
            String evSourceTarget = restoreEv.get("sourceTargetDatabaseId") == null ? "" : restoreEv.get("sourceTargetDatabaseId").toString().trim();
            String evRestoreTarget = restoreEv.get("restoreTargetDatabaseId") == null ? "" : restoreEv.get("restoreTargetDatabaseId").toString().trim();
            if (!targetDbId.equals(evSourceTarget) || evRestoreTarget.isEmpty() || targetDbId.equals(evRestoreTarget)) {
                throw new IllegalStateException("BACKUP_RESTORE_EVIDENCE_TARGET_INVALID: source=" + evSourceTarget + ", restoreTarget=" + evRestoreTarget);
            }
        } catch (IllegalStateException ise) {
            throw ise;
        } catch (Exception ex) {
            throw new IllegalStateException("BACKUP_RESTORE_EVIDENCE_INVALID_JSON: " + ex.getMessage(), ex);
        }
        // HOTFIX-01 / HOTFIX-02: Mandatory 64-char SHA-256 baselineDataFingerprint & dataset-aware drift check
        String manifestBaselineFp = manifest.get("baselineDataFingerprint") == null
                ? "" : manifest.get("baselineDataFingerprint").toString().trim();
        if (!manifestBaselineFp.matches("^[0-9a-fA-F]{64}$")) {
            throw new IllegalStateException(
                    "BACKUP_BASELINE_FINGERPRINT_INVALID: 64-char SHA-256 baselineDataFingerprint is mandatory.");
        }
        String liveFp = computeLiveBaselineFingerprint(config.getDatasetId());
        if (!manifestBaselineFp.equalsIgnoreCase(liveFp)) {
            throw new IllegalStateException("BACKUP_SOURCE_STATE_DRIFT: Live non-dataset baselineDataFingerprint="
                    + liveFp + " differs from backup manifest=" + manifestBaselineFp
                    + ". Take a fresh backup before APPLY.");
        }
        String approver = manifest.get("authorizedApprovedBy") == null ? "" : manifest.get("authorizedApprovedBy").toString().trim();
        if (approver.isEmpty()) {
            throw new IllegalStateException("BACKUP_MANIFEST_APPROVER_MISSING: authorizedApprovedBy is required.");
        }
        // TASK 03: For deployed APPLY, require exact non-blank approvedPlanHash AND trusted commitSha binding
        String manifestPlanHash = manifest.get("approvedPlanHash") == null ? "" : manifest.get("approvedPlanHash").toString().trim();
        String manifestCommit = manifest.get("commitSha") == null ? "" : manifest.get("commitSha").toString().trim();
        boolean isDeployedApply = config.isDeployedTargetEnabled() && "apply".equalsIgnoreCase(config.getMode());
        if (isDeployedApply) {
            if (manifestPlanHash.isEmpty() || config.getApprovedPlanHash() == null || config.getApprovedPlanHash().isBlank()
                    || !manifestPlanHash.equalsIgnoreCase(config.getApprovedPlanHash().trim())) {
                throw new IllegalStateException("BACKUP_MANIFEST_PLAN_HASH_REQUIRED_AND_MUST_MATCH_FOR_DEPLOYED_APPLY");
            }
            if (manifestCommit.isEmpty() || config.getExpectedCommitSha() == null || config.getExpectedCommitSha().isBlank()
                    || !manifestCommit.equalsIgnoreCase(config.getExpectedCommitSha().trim())) {
                throw new IllegalStateException("BACKUP_MANIFEST_COMMIT_SHA_REQUIRED_AND_MUST_MATCH_FOR_DEPLOYED_APPLY");
            }
        } else {
            if (!manifestPlanHash.isEmpty() && config.getApprovedPlanHash() != null && !config.getApprovedPlanHash().isBlank()
                    && !manifestPlanHash.equalsIgnoreCase(config.getApprovedPlanHash().trim())) {
                throw new IllegalStateException("BACKUP_MANIFEST_PLAN_HASH_MISMATCH");
            }
            if (!manifestCommit.isEmpty() && config.getExpectedCommitSha() != null && !config.getExpectedCommitSha().isBlank()
                    && !manifestCommit.equalsIgnoreCase(config.getExpectedCommitSha().trim())) {
                throw new IllegalStateException("BACKUP_MANIFEST_COMMIT_SHA_MISMATCH");
            }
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
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '64' AND script = 'V64__supplier_workforce_service_packages.sql' AND success = true", Long.class);
        Long hasV214 = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '214' AND script = 'V214__supplier_workforce_service_packages.sql' AND success = true", Long.class);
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

    /**
     * HOTFIX-01 / HOTFIX-02: Canonical UTF-8 SHA-256 baseline fingerprint matching backup-deployed-operations.sh.
     * Excludes dataset-owned journal rows and CASMS_SIMULATION_ONLY suppliers so legitimate interrupted APPLY resume
     * and completed idempotent retry preserve the original verified backup while still blocking unrelated target drift.
     */
    private String computeLiveBaselineFingerprint(String datasetId) {
        boolean journalExists = tableExists("casms_history_input", "import_journal");
        String raw = journalExists
                ? jdbc.queryForObject("""
                        SELECT 'ships=' || (SELECT count(*) FROM "Ship")
                            || '|cabins=' || (SELECT count(*) FROM "Cabin")
                            || '|cruises=' || (SELECT count(*) FROM "Cruise" WHERE cruise_id NOT IN (
                                SELECT domain_id FROM casms_history_input.import_journal WHERE dataset_id=? AND entity_type='CRUISE'))
                            || '|bookings=' || (SELECT count(*) FROM "Booking" WHERE booking_id NOT IN (
                                SELECT domain_id FROM casms_history_input.import_journal WHERE dataset_id=? AND entity_type='BOOKING'))
                            || '|payments=' || (SELECT count(*) FROM "Payment" WHERE payment_id NOT IN (
                                SELECT domain_id FROM casms_history_input.import_journal WHERE dataset_id=? AND entity_type='PAYMENT'))
                            || '|suppliers=' || (SELECT count(*) FROM "Supplier" WHERE COALESCE(supplier_type,'') <> 'CASMS_SIMULATION_ONLY')
                            || '|grossFare=' || COALESCE((SELECT SUM(agreed_fare_amount)::bigint::text FROM "Booking"
                                WHERE booking_status='Confirmed' AND booking_id NOT IN (
                                    SELECT domain_id FROM casms_history_input.import_journal WHERE dataset_id=? AND entity_type='BOOKING')), '0')
                        """, String.class, datasetId, datasetId, datasetId, datasetId)
                : jdbc.queryForObject("""
                        SELECT 'ships=' || (SELECT count(*) FROM "Ship")
                            || '|cabins=' || (SELECT count(*) FROM "Cabin")
                            || '|cruises=' || (SELECT count(*) FROM "Cruise")
                            || '|bookings=' || (SELECT count(*) FROM "Booking")
                            || '|payments=' || (SELECT count(*) FROM "Payment")
                            || '|suppliers=' || (SELECT count(*) FROM "Supplier" WHERE COALESCE(supplier_type,'') <> 'CASMS_SIMULATION_ONLY')
                            || '|grossFare=' || COALESCE((SELECT SUM(agreed_fare_amount)::bigint::text FROM "Booking" WHERE booking_status='Confirmed'), '0')
                        """, String.class);
        return HistoricalImportJournal.sha256(raw == null ? "" : raw);
    }

    private static String computeStreamingSha256(Path filePath) throws Exception {
        var md = java.security.MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        try (var in = Files.newInputStream(filePath)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        }
        return java.util.HexFormat.of().formatHex(md.digest());
    }

    private long safeCount(String quotedTable, List<String> blockers) {
        try {
            Long c = jdbc.queryForObject("SELECT COUNT(*) FROM " + quotedTable, Long.class);
            return c == null ? 0L : c;
        } catch (Exception ex) {
            blockers.add("DOMAIN_TABLE_UNREADABLE:" + quotedTable + ":" + ex.getClass().getSimpleName());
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
