package com.casms.historical;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Getter
@Setter
@Configuration
@Profile({"historical-import", "historical-deploy"})
@ConfigurationProperties(prefix = "casms.historical.import")
public class HistoricalImportConfig {

    public static final String REQUIRED_APPLY_CONFIRMATION = "APPLY-CASMS-HISTORICAL-V4_1";
    public static final String REQUIRED_REPAIR_R1_CONFIRMATION = "APPLY-CASMS-HISTORICAL-REPAIR-R1";

    private boolean enabled = false;
    private boolean deployedTargetEnabled = false;
    private String datasetId = "CASMS-HIST-2026-06-11";
    private String mode = "plan";
    private String approvedPlanHash = "";
    private String confirmation = "";
    private String backupReference = "";
    private String expectedCommitSha = "";
    private String inputPath = "database/fixtures/historical/CASMS_Historical_Operations_2026_06_11_V4_2.sql";
    private String expectedFixtureSha256 = "3481df7cabc5620f684aa96d989e3f08023bbf28b5cfb39248a53d1f44fccef6";
    private List<String> allowedInputSha256 = new ArrayList<>(List.of(
            "3481df7cabc5620f684aa96d989e3f08023bbf28b5cfb39248a53d1f44fccef6",
            "f4f58b507a93f48dacc2a4dbbccfc058c45dbc415826adf2b86a66033c6e9e06",
            "b75f22c951efaaf346146966a81e0ffb41ce1830596f0a0fa6c231d115b9adcc",
            "ac3ccc79ffe1f2fd77e79d2e63c127aa02eaff2a6edbf6b7cd6fba56042df5c1",
            "c710f7ca7a16a578eaf09ca2341895d6236c6714d9694b7f535fcae4a5b39554"
    ));
    private String workforceInputPath = "database/fixtures/historical/CASMS_Workforce_Master_Data_V1_1.sql";
    private String expectedWorkforceFixtureSha256 = "5070eded7e56d6d9fcb45fcf15dad5720ec7a8c9e735cf07c18914097b37f63a";
    private List<String> allowedWorkforceInputSha256 = new ArrayList<>(List.of(
            "5070eded7e56d6d9fcb45fcf15dad5720ec7a8c9e735cf07c18914097b37f63a",
            "5a7742c7e1ed58e411e2600173dd232e1bd0262800180cb3138eef17a5c088f0",
            "d0961e11cc300af499501faa132e6d0390ff1194f2dc3cde5f1143b28d8d3872"
    ));
    private List<String> allowedDbHosts = new ArrayList<>(List.of("localhost", "127.0.0.1"));
    private List<String> allowedDbNamePrefixes = new ArrayList<>(List.of("casms_qa", "casms_uat", "casms_hist"));
    private String allowedDeployedDbHost = "";
    private String allowedDeployedDbName = "";
    private String expectedTargetId = "";
    private String deployedPgUrl = "";
    private String environmentClassification = "";
    private boolean approvedProductionIsolation = false;
    private boolean simulationModeEnabled = false;
    private String simulationApprovalRef = "";
    private String isolatedDemoTargetMarker = "";
    private boolean requireIsolatedMarker = true;
    private boolean externalSideEffectsDisabled = true;
    private int maxBackupAgeHours = 24;
    private String expectedStagingContentDigest = "";
    private String expectedWorkforceContentDigest = "";
    private String repairOverlayPath = "database/fixtures/historical/CASMS_Live_Scenario_Manifest.json";
    private String expectedRepairOverlaySha256 = "47dee0051aab151e84bd80cf7b8ed23eae23d193ed413053b075059c833feb55";
    private String repairBudgetCsvPath = "database/fixtures/historical/CASMS_Live_Voyage_Budget_Candidates.csv";
    private String expectedRepairBudgetCsvSha256 = "7528ba1642846776552f1cbe947fead15577888b11a138511b3b99166882b8ca";
    private String repairSqlPath = "database/fixtures/historical/CASMS_Historical_Complete_Business_Repair.sql";
    private String expectedRepairSqlSha256 = "cd37ed5d49c7a2fbfdcfa30e318cc53319f659912a88fcf70f0d4d76de6a02bf";
    private String approvedRepairPlanHash = "";
    private String repairActor = "RELEASE-OPS";

    public void assertSafeQaTarget(String jdbcUrl) {
        if (!enabled) {
            throw new IllegalStateException("Historical import is disabled (casms.historical.import.enabled=false).");
        }
        if (!externalSideEffectsDisabled) {
            throw new IllegalStateException("External side effects MUST be disabled during historical import.");
        }
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("Historical import requires a PostgreSQL JDBC URL.");
        }
        String lower = jdbcUrl.toLowerCase(Locale.ROOT);
        if (lower.contains("db.prisma.io") || lower.contains("supabase.co") || lower.contains("supabase.com")
                || lower.contains("rds.amazonaws.com") || lower.contains("prod")) {
            throw new IllegalStateException("BLOCKED: Production/cloud database target is strictly forbidden for historical import.");
        }
        URI uri = URI.create(jdbcUrl.substring("jdbc:".length()));
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String dbName = uri.getPath() == null ? "" : uri.getPath().replaceFirst("^/", "").toLowerCase(Locale.ROOT);

        boolean hostAllowed = allowedDbHosts.stream().anyMatch(h -> h.equalsIgnoreCase(host));
        if (!hostAllowed) {
            throw new IllegalStateException("BLOCKED: Database host '" + host + "' is not in QA allowlist " + allowedDbHosts);
        }
        boolean dbAllowed = allowedDbNamePrefixes.stream().anyMatch(p -> dbName.startsWith(p.toLowerCase(Locale.ROOT)));
        if (!dbAllowed) {
            throw new IllegalStateException("BLOCKED: Database name '" + dbName + "' does not match QA prefixes " + allowedDbNamePrefixes);
        }
    }

    /**
     * Strict 10-point fail-closed preflight guard for deployed-target historical import (BE-P0-11).
     * Never weakens QA profile; only callable when 'historical-deploy' profile is explicitly active.
     */
    public void assertSafeDeployedTarget(String jdbcUrl, String modeName) {
        if (!enabled) {
            throw new IllegalStateException("BLOCKED: Historical import is disabled (casms.historical.import.enabled=false).");
        }
        if (!deployedTargetEnabled) {
            throw new IllegalStateException("BLOCKED: Deployed-target import is disabled (casms.historical.import.deployed-target-enabled=false).");
        }
        if (!externalSideEffectsDisabled) {
            throw new IllegalStateException("BLOCKED: External side effects MUST be disabled during historical import.");
        }
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("BLOCKED: Deployed import requires a PostgreSQL JDBC URL.");
        }
        if (deployedPgUrl == null || !(deployedPgUrl.startsWith("postgres://") || deployedPgUrl.startsWith("postgresql://"))) {
            throw new IllegalStateException("BLOCKED: HISTORICAL_DEPLOY_PG_URL must be a valid postgres:// or postgresql:// URL.");
        }
        if (allowedDeployedDbHost == null || allowedDeployedDbHost.isBlank()) {
            throw new IllegalStateException("BLOCKED: HISTORICAL_ALLOWED_DB_HOST is required.");
        }
        if (allowedDeployedDbName == null || allowedDeployedDbName.isBlank()) {
            throw new IllegalStateException("BLOCKED: HISTORICAL_ALLOWED_DB_NAME is required.");
        }
        if (expectedTargetId == null || expectedTargetId.isBlank()) {
            throw new IllegalStateException("BLOCKED: HISTORICAL_EXPECTED_TARGET_ID is required.");
        }
        if (expectedFixtureSha256 == null || expectedFixtureSha256.isBlank()
                || allowedInputSha256.stream().noneMatch(s -> s.equalsIgnoreCase(expectedFixtureSha256.trim()))) {
            throw new IllegalStateException("BLOCKED: HISTORICAL_EXPECTED_FIXTURE_SHA256 is missing or not an audited V4/V4.1 checksum.");
        }

        URI jdbcUri = URI.create(jdbcUrl.substring("jdbc:".length()));
        URI pgUri = URI.create(deployedPgUrl);

        String jdbcHost = jdbcUri.getHost() == null ? "" : jdbcUri.getHost().toLowerCase(Locale.ROOT);
        String pgHost = pgUri.getHost() == null ? "" : pgUri.getHost().toLowerCase(Locale.ROOT);
        int jdbcPort = jdbcUri.getPort() > 0 ? jdbcUri.getPort() : 5432;
        int pgPort = pgUri.getPort() > 0 ? pgUri.getPort() : 5432;
        String jdbcDb = jdbcUri.getPath() == null ? "" : jdbcUri.getPath().replaceFirst("^/", "");
        String pgDb = pgUri.getPath() == null ? "" : pgUri.getPath().replaceFirst("^/", "");

        // 1. Exact hostname match
        if (!jdbcHost.equalsIgnoreCase(allowedDeployedDbHost.trim())) {
            throw new IllegalStateException("BLOCKED: JDBC host '" + jdbcHost + "' does not match HISTORICAL_ALLOWED_DB_HOST '" + allowedDeployedDbHost + "'.");
        }
        // 2. Exact database name match
        if (!jdbcDb.equals(allowedDeployedDbName.trim())) {
            throw new IllegalStateException("BLOCKED: JDBC database '" + jdbcDb + "' does not match HISTORICAL_ALLOWED_DB_NAME '" + allowedDeployedDbName + "'.");
        }
        // 3. JDBC URL and PG URL point to the exact same target
        if (!jdbcHost.equalsIgnoreCase(pgHost) || jdbcPort != pgPort || !jdbcDb.equals(pgDb)) {
            throw new IllegalStateException("BLOCKED: HISTORICAL_DEPLOY_JDBC_URL and HISTORICAL_DEPLOY_PG_URL do not point to the exact same host/port/database.");
        }
        // 4. SSL enforced on both URLs
        if (!hasRequiredSslMode(jdbcUri.getQuery()) || !hasRequiredSslMode(pgUri.getQuery())) {
            throw new IllegalStateException("BLOCKED: Both JDBC and PostgreSQL URLs must enforce SSL (sslmode=require|verify-ca|verify-full).");
        }
        // 5. Environment classification guard (no implicit QA fallback for deployed targets)
        String envClass = environmentClassification == null ? "" : environmentClassification.trim().toUpperCase(Locale.ROOT);
        if (envClass.isEmpty() || !List.of("QA", "DEMO", "STAGING", "PRODUCTION").contains(envClass)) {
            throw new IllegalStateException("BLOCKED: Explicit environmentClassification is required for deployed target (QA, DEMO, STAGING, PRODUCTION), got '" + environmentClassification + "'.");
        }
        if ("PRODUCTION".equals(envClass) && simulationModeEnabled) {
            throw new IllegalStateException("BLOCKED: A04/RELEASE-03 simulationModeEnabled is strictly forbidden on PRODUCTION.");
        }
        if (simulationModeEnabled) {
            if (!List.of("QA", "DEMO").contains(envClass)) {
                throw new IllegalStateException("BLOCKED: RELEASE-03 simulationModeEnabled is permitted ONLY on verified isolated QA or DEMO targets (got '" + envClass + "').");
            }
            if (simulationApprovalRef == null || simulationApprovalRef.isBlank()) {
                throw new IllegalStateException("BLOCKED: A04/RELEASE-03 simulationModeEnabled requires explicit simulationApprovalRef.");
            }
            if (requireIsolatedMarker && (isolatedDemoTargetMarker == null || isolatedDemoTargetMarker.isBlank())) {
                throw new IllegalStateException("BLOCKED: RELEASE-03 deployed simulation requires explicit isolatedDemoTargetMarker.");
            }
            if (expectedCommitSha == null || expectedCommitSha.isBlank()) {
                throw new IllegalStateException("BLOCKED: RELEASE-03 deployed simulation requires explicit expectedCommitSha.");
            }
        }
        // RELEASE-05: Generic physical database name 'postgres' (e.g. Prisma) is allowed ONLY with explicit target ID + isolated marker
        if ("postgres".equalsIgnoreCase(jdbcDb)
                && (expectedTargetId == null || expectedTargetId.isBlank()
                || isolatedDemoTargetMarker == null || isolatedDemoTargetMarker.isBlank())) {
            throw new IllegalStateException("BLOCKED: Generic physical database 'postgres' requires verified expectedTargetId AND isolatedDemoTargetMarker.");
        }
        if ("PRODUCTION".equals(envClass) && !approvedProductionIsolation) {
            throw new IllegalStateException("BLOCKED: Synthetic historical dataset import is forbidden on PRODUCTION without approvedProductionIsolation=true.");
        }
        // 6. Strict PLAN/APPLY digest & APPLY approval gates
        if ("plan".equalsIgnoreCase(modeName) || "apply".equalsIgnoreCase(modeName)) {
            if (expectedStagingContentDigest == null || !expectedStagingContentDigest.trim().matches("^[0-9a-fA-F]{64}$")) {
                throw new IllegalStateException("BLOCKED: Deployed " + modeName.toUpperCase(Locale.ROOT)
                        + " requires 64-char expectedStagingContentDigest.");
            }
            if (expectedWorkforceContentDigest == null || !expectedWorkforceContentDigest.trim().matches("^[0-9a-fA-F]{64}$")) {
                throw new IllegalStateException("BLOCKED: Deployed " + modeName.toUpperCase(Locale.ROOT)
                        + " requires 64-char expectedWorkforceContentDigest.");
            }
        }
        if ("apply".equalsIgnoreCase(modeName)) {
            if (backupReference == null || backupReference.isBlank()) {
                throw new IllegalStateException("BLOCKED: Deployed APPLY requires a verified backupReference.");
            }
            if (!REQUIRED_APPLY_CONFIRMATION.equals(confirmation == null ? "" : confirmation.trim())) {
                throw new IllegalStateException("BLOCKED: Deployed APPLY requires exact confirmation='" + REQUIRED_APPLY_CONFIRMATION + "'.");
            }
            if (approvedPlanHash == null || approvedPlanHash.isBlank()) {
                throw new IllegalStateException("BLOCKED: Deployed APPLY requires an approvedPlanHash.");
            }
        }
    }

    @Bean(name = "handlerExceptionResolver")
    @ConditionalOnMissingBean(name = "handlerExceptionResolver")
    public HandlerExceptionResolver nonWebCliHandlerExceptionResolver() {
        return (request, response, handler, ex) -> null;
    }

    private static boolean hasRequiredSslMode(String query) {
        if (query == null || query.isBlank()) {
            return false;
        }
        String lower = query.toLowerCase(Locale.ROOT);
        return lower.contains("sslmode=require")
                || lower.contains("sslmode=verify-ca")
                || lower.contains("sslmode=verify-full");
    }
}
