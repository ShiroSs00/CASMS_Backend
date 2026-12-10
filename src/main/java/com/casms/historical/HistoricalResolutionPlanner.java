package com.casms.historical;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/**
 * BE-P0-05: Deterministic global resolution planner with full-history Flyway lineage check
 * (no LIMIT 10 truncation) and canonical SHA-256 planHash over dataset identity, fixture SHA256,
 * staging content digest, migration lineage/checksums, concrete resolved domain IDs/revisions/prices/quantities,
 * staff mappings, safety evidence identities, and blockers.
 */
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalResolutionPlanner {

    private final JdbcTemplate jdbc;
    private final HistoricalImportConfig config;
    private final HistoricalStagingReader reader;
    private final HistoricalWorkforceResolver workforceResolver;

    public record ResolutionPlan(
            String datasetId,
            String fixtureSha256,
            String workforceFixtureSha256,
            String stagingContentDigest,
            String workforceContentDigest,
            String flywayLineage,
            Map<String, String> lineageChecksums,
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

        // 1. Verify BOTH fixture file SHA256s independently if accessible on disk (HR-01)
        String fixtureSha = resolveAndVerifySha256(
                config.getInputPath(), config.getAllowedInputSha256(), "FIXTURE_SHA256", blockers);
        String workforceFixtureSha = resolveAndVerifySha256(
                config.getWorkforceInputPath(), config.getAllowedWorkforceInputSha256(), "WORKFORCE_FIXTURE_SHA256", blockers);

        // 2. Verify valid Flyway lineage across ALL successful migrations (no LIMIT 10)
        Map<String, String> lineageChecksums = new LinkedHashMap<>();
        String lineage = verifyFullFlywayLineage(lineageChecksums, blockers);

        // 3. Staging counts + canonical content digests (both historical & workforce schemas)
        Map<String, Long> counts = reader.stagingTableCounts();
        String contentDigest = reader.computeStagingContentDigest();
        String workforceDigest = reader.computeWorkforceContentDigest();

        // Validate workforce manifest provenance if schema is loaded (never allow operational_authority=true)
        if (reader.isWorkforceInputSchemaPresent()) {
            var wfManifest = reader.readWorkforceManifest();
            if (wfManifest.isEmpty()
                    || Boolean.TRUE.equals(wfManifest.getFirst().get("operational_authority"))) {
                blockers.add("WORKFORCE_INPUT_MANIFEST_INVALID");
            }
        }

        // 4. FIX-02 & R09: Validate approved route & port references and capture them into canonical planHash
        var voyages = reader.readVoyages();
        Map<String, String> resolvedRoutes = new LinkedHashMap<>();
        for (var v : voyages) {
            String vk = String.valueOf(v.get("voyage_key"));
            String shipIdStr = String.valueOf(v.get("ship_id"));
            Object refRaw = v.get("route_reference_cruise_id");
            if (refRaw == null || refRaw.toString().isBlank()) {
                blockers.add("V4_VOYAGE_ROUTE_REFERENCE_MISSING:" + vk);
                continue;
            }
            try {
                UUID refId = UUID.fromString(refRaw.toString().trim());
                var refRows = jdbc.queryForList(
                        "SELECT departure_port_id, return_port_id FROM \"Cruise\" WHERE cruise_id=?", refId);
                if (refRows.isEmpty()) {
                    blockers.add("V4_VOYAGE_ROUTE_REFERENCE_NOT_FOUND:" + vk + ":refCruiseId=" + refId);
                } else if (refRows.getFirst().get("departure_port_id") == null
                        || refRows.getFirst().get("return_port_id") == null) {
                    blockers.add("V4_VOYAGE_ROUTE_PORTS_MISSING:" + vk + ":refCruiseId=" + refId);
                } else {
                    resolvedRoutes.put(vk, shipIdStr + "->" + refId + ":"
                            + refRows.getFirst().get("departure_port_id") + "/" + refRows.getFirst().get("return_port_id"));
                }
            } catch (Exception ex) {
                blockers.add("V4_VOYAGE_ROUTE_REFERENCE_INVALID:" + vk);
            }
        }

        // 5. Concrete resolution of ALL 8 V4 workforce tables + HR-08 internal duty candidates
        var wfReport = workforceResolver.resolveAllWorkforceChains(
                datasetId,
                voyages,
                reader.readV4WorkforceRequirements(),
                reader.readV4WorkforceOfferings(),
                reader.readV4WorkforceCapacityPools(),
                reader.readV4WorkforceOrders(),
                reader.readV4WorkforceCostSnapshots(),
                reader.readV4WorkforceHandovers(),
                reader.readV4WorkforceSafetyEvidence(),
                reader.readV4InternalStaffAssignments(),
                reader.readWorkforceInternalDutyCandidates());

        // 6. R09: Canonical deterministic planHash bound to target DB, commit SHA, BOTH fixtures & digests,
        // lineage, resolved routes/ports, requirements, allocations, safety verifiers, staff & duties
        String currentDb = jdbc.queryForObject("SELECT current_database()", String.class);
        StringBuilder canonical = new StringBuilder();
        canonical.append("dataset=").append(datasetId)
                .append("|targetDb=").append(currentDb)
                .append("|targetId=").append(config.getExpectedTargetId() == null ? "" : config.getExpectedTargetId().trim())
                .append("|commitSha=").append(config.getExpectedCommitSha() == null ? "" : config.getExpectedCommitSha().trim())
                .append("|fixtureSha=").append(fixtureSha)
                .append("|workforceFixtureSha=").append(workforceFixtureSha)
                .append("|stagingDigest=").append(contentDigest)
                .append("|workforceDigest=").append(workforceDigest)
                .append("|lineage=").append(lineage)
                .append("|lineageChecksums=").append(lineageChecksums)
                .append("|routes=").append(resolvedRoutes);
        for (var r : wfReport.resolvedRequirements()) {
            canonical.append("|req:").append(r.requirementKey()).append('=').append(r.requirementId())
                    .append("@r").append(r.revision()).append(':').append(r.shipId());
        }
        for (var a : wfReport.resolvedAllocations()) {
            canonical.append("|alloc:").append(a.orderSetKey()).append('=').append(a.offeringId())
                    .append("@r").append(a.packageRevision()).append("*").append(a.orderedQuantity())
                    .append(':').append(a.unitPrice().toPlainString()).append(a.currency())
                    .append(':').append(a.totalCost().toPlainString())
                    .append(':').append(a.sharedPoolId())
                    .append(':').append(a.reservationStartsAt()).append("..").append(a.reservationEndsAt());
        }
        for (var s : wfReport.resolvedSafetyEvidence()) {
            canonical.append("|safety:").append(s.evidenceRequestKey()).append('=').append(s.evidenceSourceId())
                    .append(':').append(s.verifierUserId())
                    .append(':').append(s.captainConfirmed()).append(':').append(s.certificatesVerified());
        }
        for (var st : wfReport.resolvedInternalStaff()) {
            canonical.append("|staff:").append(st.staffRequestKey()).append('=').append(st.userId())
                    .append(':').append(st.roleCode());
        }
        for (var dt : wfReport.resolvedInternalDuties()) {
            canonical.append("|duty:").append(dt.dutyKey()).append('=').append(dt.userId())
                    .append(':').append(dt.startsAt()).append("..").append(dt.endsAt());
        }
        canonical.append("|blockers=").append(blockers)
                .append("|wfBlockers=").append(wfReport.blockers());

        String planHash = HistoricalImportJournal.sha256(canonical.toString());
        return new ResolutionPlan(
                datasetId, fixtureSha, workforceFixtureSha, contentDigest, workforceDigest, lineage,
                Collections.unmodifiableMap(lineageChecksums),
                planHash, counts, wfReport, List.copyOf(blockers));
    }

    private String resolveAndVerifySha256(String pathStr, List<String> allowlist, String errorPrefix, List<String> blockers) {
        if (pathStr == null || pathStr.isBlank()) {
            blockers.add(errorPrefix + "_PATH_UNSPECIFIED");
            return "UNSPECIFIED";
        }
        Path p = Path.of(pathStr);
        if (!Files.exists(p)) {
            blockers.add(errorPrefix + "_FILE_MISSING:" + pathStr);
            return "MISSING";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = Files.readAllBytes(p);
            String sha = HexFormat.of().formatHex(md.digest(bytes));
            boolean allowed = allowlist.stream().anyMatch(a -> a.equalsIgnoreCase(sha));
            if (!allowed) {
                blockers.add(errorPrefix + "_NOT_ALLOWLISTED:" + sha);
            }
            return sha;
        } catch (Exception e) {
            blockers.add(errorPrefix + "_READ_ERROR");
            return "ERROR";
        }
    }

    private String verifyFullFlywayLineage(Map<String, String> lineageChecksums, List<String> blockers) {
        var applied = jdbc.queryForList("""
                SELECT version, script, checksum
                FROM "flyway_schema_history"
                WHERE success = true AND version IS NOT NULL
                ORDER BY installed_rank ASC
                """);
        boolean hasV64 = false;
        boolean hasV214 = false;
        for (var row : applied) {
            String ver = String.valueOf(row.get("version"));
            if ("63".equals(ver) || "64".equals(ver) || "213".equals(ver) || "214".equals(ver)) {
                lineageChecksums.put("V" + ver, String.valueOf(row.get("checksum")));
            }
            if ("64".equals(ver)) hasV64 = true;
            if ("214".equals(ver)) hasV214 = true;
        }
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
