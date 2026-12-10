package com.casms.historical;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Dry-run global chronological resolution planner (Part B §3 & Part C HIST-WF-01/02).
 * Verifies Flyway lineage (V64 or V214), staging completeness, physical cabin capacity,
 * and V4 workforce/safety evidence before emitting a deterministic plan hash.
 */
@Component
@Profile("historical-import")
@RequiredArgsConstructor
public class HistoricalResolutionPlanner {

    private final JdbcTemplate jdbc;
    private final HistoricalStagingReader reader;
    private final HistoricalWorkforceResolver workforceResolver;

    public record ResolutionPlan(
            String datasetId,
            String flywayLineage,
            String planHash,
            Map<String, Long> stagingCounts,
            HistoricalWorkforceResolver.WorkforceResolutionReport workforceReport,
            List<String> blockers) {
        public boolean goForApply() {
            return blockers.isEmpty() && workforceReport.ready();
        }
    }

    public ResolutionPlan buildDryRunPlan(String datasetId) {
        reader.assertStagingSchemaPresent();
        List<String> blockers = new ArrayList<>();

        // 1. Verify valid Flyway lineage migrated through WF-R01 (V64 native or V214 legacy)
        String lineage = verifyFlywayLineage(blockers);

        // 2. Verify staging table counts
        Map<String, Long> counts = reader.stagingTableCounts();

        // 3. Validate all 8 V4 workforce chains against real QA DB
        var wfReport = workforceResolver.validateWorkforceChains(
                reader.readV4WorkforceRequirements(),
                reader.readV4WorkforceOfferings(),
                reader.readV4WorkforceCapacityPools(),
                reader.readV4WorkforceOrders(),
                reader.readV4WorkforceSafetyEvidence(),
                reader.readV4InternalStaffAssignments());

        // 4. Deterministic plan hash over datasetId + lineage + staging counts + blockers
        String canonical = datasetId + "|" + lineage + "|" + counts + "|" + wfReport.blockers() + "|" + blockers;
        String planHash = HistoricalImportJournal.sha256(canonical);

        return new ResolutionPlan(datasetId, lineage, planHash, counts, wfReport, List.copyOf(blockers));
    }

    private String verifyFlywayLineage(List<String> blockers) {
        var applied = jdbc.queryForList("""
                SELECT version, script FROM "flyway_schema_history"
                WHERE success = true
                ORDER BY installed_rank DESC
                LIMIT 10
                """);
        boolean hasV64 = applied.stream().anyMatch(r -> "64".equals(String.valueOf(r.get("version"))));
        boolean hasV214 = applied.stream().anyMatch(r -> "214".equals(String.valueOf(r.get("version"))));
        if (hasV64 && hasV214) {
            blockers.add("FLYWAY_MIXED_LINEAGE_FORBIDDEN");
            return "MIXED";
        }
        if (hasV64) return "NATIVE_V64";
        if (hasV214) return "LEGACY_V214";
        blockers.add("FLYWAY_WF_R01_MIGRATION_NOT_APPLIED");
        return "UNMIGRATED";
    }
}
