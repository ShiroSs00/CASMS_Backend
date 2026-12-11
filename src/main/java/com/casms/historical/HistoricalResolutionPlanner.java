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
            boolean simulationMode,
            String fixtureSha256,
            String workforceFixtureSha256,
            String stagingContentDigest,
            String workforceContentDigest,
            String flywayLineage,
            Map<String, String> lineageChecksums,
            String planHash,
            Map<String, Long> stagingCounts,
            Map<String, UUID> resolvedRoomToCabin,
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
        if (config.getExpectedStagingContentDigest() != null && !config.getExpectedStagingContentDigest().isBlank()
                && !config.getExpectedStagingContentDigest().trim().equalsIgnoreCase(contentDigest)) {
            blockers.add("STAGING_CONTENT_DIGEST_MISMATCH:expected=" + config.getExpectedStagingContentDigest().trim()
                    + ",actual=" + contentDigest);
        }
        if (config.getExpectedWorkforceContentDigest() != null && !config.getExpectedWorkforceContentDigest().isBlank()
                && !config.getExpectedWorkforceContentDigest().trim().equalsIgnoreCase(workforceDigest)) {
            blockers.add("WORKFORCE_CONTENT_DIGEST_MISMATCH:expected=" + config.getExpectedWorkforceContentDigest().trim()
                    + ",actual=" + workforceDigest);
        }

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

        // 4b. A05 / RELEASE-02: Deterministic cabin allocation by service interval, existing reservations, cabin_type & capacity
        Map<String, UUID> resolvedRoomToCabin = resolveDeterministicCabinAllocations(datasetId, voyages, blockers);

        // 5. Concrete resolution of ALL 8 V4 workforce tables + HR-08 internal duty candidates + FINAL-03 simulation mode
        var wfReport = workforceResolver.resolveAllWorkforceChains(
                datasetId,
                config.isSimulationModeEnabled(),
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
        // FINAL-02 / S04: Strengthen reference target fingerprint beyond simple row counts (stable ID digests, excl. CASMS_SIMULATION_ONLY)
        String targetStateFp = jdbc.queryForObject("""
                SELECT 'ships=' || (SELECT COUNT(*) FROM "Ship")
                    || ':' || COALESCE((SELECT md5(string_agg(ship_id::text, ',' ORDER BY ship_id::text)) FROM "Ship"), 'NONE')
                    || '|cabins=' || (SELECT COUNT(*) FROM "Cabin")
                    || '|realSuppliers=' || (SELECT COUNT(*) FROM "Supplier" WHERE COALESCE(supplier_type,'') <> 'CASMS_SIMULATION_ONLY')
                """, String.class);
        StringBuilder canonical = new StringBuilder();
        canonical.append("dataset=").append(datasetId)
                .append("|simulationMode=").append(config.isSimulationModeEnabled())
                .append("|simulationApprovalRef=").append(config.getSimulationApprovalRef() == null ? "" : config.getSimulationApprovalRef().trim())
                .append("|isolatedDemoMarker=").append(config.getIsolatedDemoTargetMarker() == null ? "" : config.getIsolatedDemoTargetMarker().trim())
                .append("|targetDb=").append(currentDb)
                .append("|targetStateFp=").append(targetStateFp)
                .append("|targetId=").append(config.getExpectedTargetId() == null ? "" : config.getExpectedTargetId().trim())
                .append("|commitSha=").append(config.getExpectedCommitSha() == null ? "" : config.getExpectedCommitSha().trim())
                .append("|fixtureSha=").append(fixtureSha)
                .append("|workforceFixtureSha=").append(workforceFixtureSha)
                .append("|stagingDigest=").append(contentDigest)
                .append("|workforceDigest=").append(workforceDigest)
                .append("|lineage=").append(lineage)
                .append("|lineageChecksums=").append(lineageChecksums)
                .append("|routes=").append(resolvedRoutes)
                .append("|roomsMapped=").append(resolvedRoomToCabin.size())
                .append("|roomsDigest=").append(HistoricalImportJournal.sha256(resolvedRoomToCabin.toString()));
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
                datasetId, config.isSimulationModeEnabled(), fixtureSha, workforceFixtureSha, contentDigest, workforceDigest, lineage,
                Collections.unmodifiableMap(lineageChecksums),
                planHash, counts, Collections.unmodifiableMap(resolvedRoomToCabin), wfReport, List.copyOf(blockers));
    }

    /**
     * A05 / RELEASE-02: Deterministic allocation of all 2,660 rooms against AVAILABLE physical cabins by
     * service interval (excluding preexisting non-dataset reservations on overlapping cruises),
     * cabin_type, and occupancy <= capacity. No cabin is ever reused within a voyage; no modulo wrap-around.
     */
    private Map<String, UUID> resolveDeterministicCabinAllocations(
            String datasetId, List<Map<String, Object>> voyages, List<String> blockers) {
        Map<String, UUID> shipByVoyage = new LinkedHashMap<>();
        Map<String, Set<UUID>> preexistingReservedByVoyage = new LinkedHashMap<>();
        boolean journalExists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema='casms_history_input' AND table_name='import_journal')",
                Boolean.class));
        for (var v : voyages) {
            String vk = String.valueOf(v.get("voyage_key"));
            UUID shipId = UUID.fromString(String.valueOf(v.get("ship_id")));
            shipByVoyage.put(vk, shipId);
            // Exclude cabins already reserved by preexisting non-dataset cruises whose interval overlaps this voyage
            var reservedRows = journalExists
                    ? jdbc.queryForList("""
                            SELECT DISTINCT ca.cabin_id
                            FROM "CabinAssignment" ca
                            JOIN "BookingPassenger" bp ON bp.booking_passenger_id = ca.booking_passenger_id
                            JOIN "Booking" b ON b.booking_id = bp.booking_id
                            JOIN "Cruise" c ON c.cruise_id = b.cruise_id
                            WHERE c.ship_id = ?
                              AND b.booking_status <> 'Cancelled'
                              AND c.status <> 'CANCELLED'
                              AND c.departure_datetime < ?::timestamptz
                              AND c.return_datetime > ?::timestamptz
                              AND c.cruise_id NOT IN (
                                  SELECT domain_id FROM casms_history_input.import_journal
                                  WHERE dataset_id = ? AND entity_type = 'CRUISE'
                              )
                            """, UUID.class, shipId, String.valueOf(v.get("return_at")), String.valueOf(v.get("departure_at")), datasetId)
                    : jdbc.queryForList("""
                            SELECT DISTINCT ca.cabin_id
                            FROM "CabinAssignment" ca
                            JOIN "BookingPassenger" bp ON bp.booking_passenger_id = ca.booking_passenger_id
                            JOIN "Booking" b ON b.booking_id = bp.booking_id
                            JOIN "Cruise" c ON c.cruise_id = b.cruise_id
                            WHERE c.ship_id = ?
                              AND b.booking_status <> 'Cancelled'
                              AND c.status <> 'CANCELLED'
                              AND c.departure_datetime < ?::timestamptz
                              AND c.return_datetime > ?::timestamptz
                            """, UUID.class, shipId, String.valueOf(v.get("return_at")), String.valueOf(v.get("departure_at")));
            preexistingReservedByVoyage.put(vk, new HashSet<>(reservedRows));
        }
        Map<String, String> voyageByBooking = new LinkedHashMap<>();
        for (var b : reader.readBookings()) {
            voyageByBooking.put(String.valueOf(b.get("booking_key")), String.valueOf(b.get("voyage_key")));
        }
        Map<UUID, List<Map<String, Object>>> cabinsByShip = new LinkedHashMap<>();
        Map<String, Set<UUID>> usedCabinsByVoyage = new LinkedHashMap<>();
        Map<String, UUID> mapping = new LinkedHashMap<>();
        Map<String, Integer> shortfallByVoyageType = new LinkedHashMap<>();

        for (var rm : reader.readRooms()) {
            String roomKey = String.valueOf(rm.get("room_key"));
            String bkKey = String.valueOf(rm.get("booking_key"));
            String vk = voyageByBooking.get(bkKey);
            UUID shipId = shipByVoyage.get(vk);
            String reqType = String.valueOf(rm.get("cabin_type")).trim().toUpperCase(Locale.ROOT);
            int occupants = ((Number) rm.get("occupants")).intValue();

            var shipCabins = cabinsByShip.computeIfAbsent(shipId, sid -> jdbc.queryForList("""
                    SELECT cabin_id, UPPER(cabin_type::text) AS cabin_type, capacity
                    FROM "Cabin"
                    WHERE ship_id = ? AND status = 'AVAILABLE'
                    ORDER BY capacity ASC, cabin_number ASC, cabin_id ASC
                    """, sid));
            Set<UUID> used = usedCabinsByVoyage.computeIfAbsent(vk, k -> new HashSet<>(
                    preexistingReservedByVoyage.getOrDefault(k, Set.of())));
            UUID chosen = null;
            for (var c : shipCabins) {
                UUID cid = (UUID) c.get("cabin_id");
                if (used.contains(cid)) continue;
                String cType = String.valueOf(c.get("cabin_type"));
                int cap = ((Number) c.get("capacity")).intValue();
                if (reqType.equals(cType) && cap >= occupants) {
                    chosen = cid;
                    break;
                }
            }
            if (chosen == null) {
                shortfallByVoyageType.merge(vk + ":" + reqType, 1, Integer::sum);
            } else {
                used.add(chosen);
                mapping.put(roomKey, chosen);
            }
        }
        shortfallByVoyageType.forEach((k, cnt) ->
                blockers.add("A05_CABIN_ALLOCATION_SHORTFALL:" + k + ":unmappedRooms=" + cnt));
        return mapping;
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
            String script = String.valueOf(row.get("script"));
            if (("63".equals(ver) && "V63__edge_cloud_offline_sync.sql".equals(script))
                    || ("64".equals(ver) && "V64__supplier_workforce_service_packages.sql".equals(script))
                    || ("213".equals(ver) && "V213__edge_cloud_offline_sync.sql".equals(script))
                    || ("214".equals(ver) && "V214__supplier_workforce_service_packages.sql".equals(script))) {
                lineageChecksums.put("V" + ver, String.valueOf(row.get("checksum")));
            }
            if ("64".equals(ver) && "V64__supplier_workforce_service_packages.sql".equals(script)) hasV64 = true;
            if ("214".equals(ver) && "V214__supplier_workforce_service_packages.sql".equals(script)) hasV214 = true;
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
