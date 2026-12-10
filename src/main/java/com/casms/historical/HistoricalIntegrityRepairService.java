package com.casms.historical;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * CASMS-HIST-2026-06-11-INTEGRITY-R1:
 * Audited, idempotent, journal-scoped repair & DQ01-DQ17 verification service for the already imported
 * six-month historical dataset. Preserves original domain IDs, canonical financial totals,
 * non-historical cruises, and immutable import_journal / import_checkpoint tables.
 */
@Slf4j
@Service
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalIntegrityRepairService {

    public static final String REPAIR_ID = "CASMS-HIST-2026-06-11-INTEGRITY-R1";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final HistoricalImportConfig config;
    private final HistoricalImportJournal journal;

    public record RepairPlan(
            String repairId,
            String datasetId,
            String targetId,
            String commitSha,
            String overlayPath,
            String overlaySha256,
            String beforeStateFingerprint,
            String repairPlanHash,
            Map<String, Long> pendingCounts,
            boolean goForApply,
            List<String> blockers
    ) {}

    public record RepairApplySummary(
            String repairId,
            String repairPlanHash,
            boolean noop,
            Map<String, Integer> mutatedCounts,
            String afterStateFingerprint
    ) {}

    public record RepairVerifyReport(
            String repairId,
            String datasetId,
            boolean passed,
            Map<String, Long> gateFindings,
            Map<String, Object> totals,
            List<String> failedGates
    ) {}

    public RepairPlan buildRepairPlan(String datasetId) {
        List<String> blockers = new ArrayList<>();
        String overlayPathStr = config.getRepairOverlayPath();
        Path overlayPath = Path.of(overlayPathStr);
        String overlaySha = "";
        JsonNode overlay = null;
        if (!Files.isRegularFile(overlayPath)) {
            blockers.add("REPAIR_OVERLAY_MISSING: " + overlayPathStr);
        } else {
            try {
                byte[] bytes = Files.readAllBytes(overlayPath);
                overlaySha = sha256Hex(bytes);
                if (config.getExpectedRepairOverlaySha256() != null && !config.getExpectedRepairOverlaySha256().isBlank()
                        && !config.getExpectedRepairOverlaySha256().trim().equalsIgnoreCase(overlaySha)) {
                    blockers.add("REPAIR_OVERLAY_SHA_MISMATCH: expected=" + config.getExpectedRepairOverlaySha256() + ", actual=" + overlaySha);
                }
                overlay = MAPPER.readTree(bytes);
            } catch (Exception ex) {
                blockers.add("REPAIR_OVERLAY_PARSE_ERROR: " + ex.getMessage());
            }
        }

        // Verify original dataset was imported and has 12 COMPLETED cruises
        long importedCruises = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND c.status='COMPLETED'
                """, datasetId);
        if (importedCruises != 12) {
            blockers.add("IMPORTED_COMPLETED_CRUISES_MISMATCH: expected=12, actual=" + importedCruises);
        }

        // Validate overlay voyage identities match journal-owned cruises
        if (overlay != null && overlay.has("voyages")) {
            Map<String, UUID> cruiseByKey = loadJournalMap(datasetId, "CRUISE");
            for (JsonNode v : overlay.get("voyages")) {
                String vk = v.get("voyage_key").asText();
                if (!cruiseByKey.containsKey(vk)) {
                    blockers.add("OVERLAY_VOYAGE_NOT_IN_JOURNAL: " + vk);
                }
            }
        }

        // Verify passenger ancestry integrity (05_repair_passenger_profiles_qa.sql guard)
        long paxConflicts = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.passenger s
                JOIN casms_history_input.import_journal pj ON pj.dataset_id=? AND pj.entity_type='PASSENGER' AND pj.source_key=s.passenger_key
                JOIN public."Passenger" p ON p.passenger_id=pj.domain_id
                LEFT JOIN casms_history_input.import_journal bpj ON bpj.dataset_id=pj.dataset_id AND bpj.entity_type='BOOKING_PASSENGER' AND bpj.source_key=s.passenger_key
                LEFT JOIN casms_history_input.import_journal bj ON bj.dataset_id=pj.dataset_id AND bj.entity_type='BOOKING' AND bj.source_key=s.booking_key
                LEFT JOIN public."BookingPassenger" bp ON bp.booking_passenger_id=bpj.domain_id
                WHERE bp.booking_passenger_id IS NULL OR bj.domain_id IS NULL
                   OR bp.passenger_id IS DISTINCT FROM p.passenger_id
                   OR bp.booking_id IS DISTINCT FROM bj.domain_id
                   OR p.full_name IS DISTINCT FROM s.full_name
                   OR s.birth_date IS NULL OR nullif(btrim(s.nationality),'') IS NULL
                   OR (p.date_of_birth IS NOT NULL AND p.date_of_birth IS DISTINCT FROM s.birth_date)
                   OR (nullif(btrim(p.nationality),'') IS NOT NULL AND p.nationality IS DISTINCT FROM s.nationality)
                """, datasetId);
        if (paxConflicts > 0) {
            blockers.add("PASSENGER_ANCESTRY_OR_PROFILE_CONFLICT: " + paxConflicts);
        }

        Map<String, Long> pending = collectDqFindings(datasetId);
        String beforeFp = computeDatasetStateFingerprint(datasetId);
        String targetId = config.getExpectedTargetId() == null ? "" : config.getExpectedTargetId().trim();
        String commitSha = config.getExpectedCommitSha() == null ? "" : config.getExpectedCommitSha().trim();

        String canonical = "repairId=" + REPAIR_ID
                + "|datasetId=" + datasetId
                + "|targetId=" + targetId
                + "|commitSha=" + commitSha
                + "|overlaySha=" + overlaySha
                + "|nonHistoricalFp=" + computeNonHistoricalBaselineFingerprint(datasetId);
        String repairPlanHash = HistoricalImportJournal.sha256(canonical);

        return new RepairPlan(
                REPAIR_ID, datasetId, targetId, commitSha, overlayPathStr, overlaySha,
                beforeFp, repairPlanHash, pending, blockers.isEmpty(), List.copyOf(blockers)
        );
    }

    @Transactional
    public RepairApplySummary applyRepair(RepairPlan plan, String actor) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("REPAIR_R1_BLOCKED: " + plan.blockers());
        }
        ensureRepairJournalTable();

        String datasetId = plan.datasetId();
        JsonNode overlay;
        try {
            overlay = MAPPER.readTree(Files.readAllBytes(Path.of(plan.overlayPath())));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read repair overlay: " + ex.getMessage(), ex);
        }

        UUID crmUserId = jdbc.queryForObject("SELECT user_id FROM public.\"User\" WHERE username='cruise_manager' LIMIT 1", UUID.class);
        UUID opsUserId = jdbc.queryForObject("SELECT user_id FROM public.\"User\" WHERE username='ops_manager' LIMIT 1", UUID.class);
        if (crmUserId == null || opsUserId == null) {
            throw new IllegalStateException("REPAIR_R1_BLOCKED: Required demo managers cruise_manager / ops_manager not found.");
        }

        Map<String, UUID> cruiseByKey = loadJournalMap(datasetId, "CRUISE");
        Map<String, UUID> itineraryByKey = loadJournalMap(datasetId, "ITINERARY");
        Map<String, Integer> mutated = new LinkedHashMap<>();
        List<Object[]> repairJournalBatch = new ArrayList<>();

        // 1. DQ01 + DQ02 + DQ03 + DQ06: Cruises, Itineraries, Days, Stops, DestinationVisits, PlanReviews
        int cruisesRepaired = 0, itinsRepaired = 0, daysRepaired = 0, stopsRepaired = 0, visitsInserted = 0, reviewsInserted = 0;

        for (JsonNode v : overlay.get("voyages")) {
            String vk = v.get("voyage_key").asText();
            UUID cruiseId = cruiseByKey.get(vk);
            UUID itinId = itineraryByKey.get(vk);
            UUID srcTripId = UUID.fromString(v.get("source_trip_id").asText());
            UUID srcVerId = UUID.fromString(v.get("source_version_id").asText());
            UUID depPortId = UUID.fromString(v.get("departure_port_id").asText());
            UUID retPortId = UUID.fromString(v.get("return_port_id").asText());
            String depFactsJson = v.get("departure_port_facts").toString();
            String retFactsJson = v.get("return_port_facts").toString();

            int cUpd = jdbc.update("""
                    UPDATE public."Cruise"
                    SET source_trip_id = ?, source_version_id = ?,
                        departure_port_id = ?, return_port_id = ?,
                        preparation_coordinator_id = COALESCE(preparation_coordinator_id, ?)
                    WHERE cruise_id = ?
                      AND (source_trip_id IS DISTINCT FROM ? OR source_version_id IS DISTINCT FROM ?
                           OR departure_port_id IS DISTINCT FROM ? OR return_port_id IS DISTINCT FROM ?
                           OR preparation_coordinator_id IS NULL)
                    """, srcTripId, srcVerId, depPortId, retPortId, crmUserId, cruiseId, srcTripId, srcVerId, depPortId, retPortId);
            if (cUpd > 0) {
                cruisesRepaired += cUpd;
                repairJournalBatch.add(rjRow(datasetId, vk, "CRUISE", vk, cruiseId, "REPAIR_RELATION",
                        "APPROVED_REFERENCE_TEMPLATE", "src=null", srcTripId + ":" + srcVerId, actor));
            }

            int iUpd = jdbc.update("""
                    UPDATE public."Itinerary"
                    SET departure_port_facts = ?::jsonb, return_port_facts = ?::jsonb
                    WHERE itinerary_id = ?
                      AND (departure_port_facts IS NULL OR return_port_facts IS NULL)
                    """, depFactsJson, retFactsJson, itinId);
            if (iUpd > 0) {
                itinsRepaired += iUpd;
                repairJournalBatch.add(rjRow(datasetId, vk, "ITINERARY", vk, itinId, "REPAIR_SNAPSHOT",
                        "APPROVED_REFERENCE_TEMPLATE", "facts=null", "dep=" + depPortId + "|ret=" + retPortId, actor));
            }

            // Repair ItineraryDays (map day_number -> itinerary_day_id)
            Map<Integer, UUID> dayIdByNumber = new LinkedHashMap<>();
            for (var dRow : jdbc.queryForList("SELECT itinerary_day_id, day_number FROM public.\"ItineraryDay\" WHERE itinerary_id=?", itinId)) {
                dayIdByNumber.put(((Number) dRow.get("day_number")).intValue(), (UUID) dRow.get("itinerary_day_id"));
            }
            for (JsonNode d : v.get("days")) {
                int dayNum = d.get("day_number").asInt();
                LocalDate localDate = LocalDate.parse(d.get("date").asText());
                String dayType = d.get("day_type").asText();
                String dayRole = d.get("day_role").asText();
                String tz = d.get("ship_time_zone_id").asText();
                UUID dayId = dayIdByNumber.get(dayNum);
                if (dayId != null) {
                    int dUpd = jdbc.update("""
                            UPDATE public."ItineraryDay"
                            SET date = ?, day_type = ?, day_role = ?, ship_time_zone_id = ?
                            WHERE itinerary_day_id = ?
                              AND (date IS DISTINCT FROM ? OR day_role IS DISTINCT FROM ? OR ship_time_zone_id IS DISTINCT FROM ?)
                            """, Date.valueOf(localDate), dayType, dayRole, tz, dayId, Date.valueOf(localDate), dayRole, tz);
                    daysRepaired += dUpd;
                }
            }

            // Repair CruiseStops & CruiseDestinationVisits
            Map<Integer, UUID> stopIdByOrder = new LinkedHashMap<>();
            for (var sRow : jdbc.queryForList("SELECT cruise_stop_id, stop_order FROM public.\"CruiseStop\" WHERE itinerary_id=?", itinId)) {
                stopIdByOrder.put(((Number) sRow.get("stop_order")).intValue(), (UUID) sRow.get("cruise_stop_id"));
            }
            for (JsonNode st : v.get("stops")) {
                int stopOrder = st.get("stop_order").asInt();
                UUID stopId = stopIdByOrder.get(stopOrder);
                if (stopId == null) {
                    throw new IllegalStateException("REPAIR_R1_STOP_MISSING: voyage=" + vk + " stop_order=" + stopOrder);
                }
                UUID sourceStopId = UUID.fromString(st.get("source_stop_id").asText());
                UUID portId = UUID.fromString(st.get("port_id").asText());
                UUID destId = st.hasNonNull("destination_id") ? UUID.fromString(st.get("destination_id").asText()) : null;
                UUID arrDayId = dayIdByNumber.get(st.get("arrival_day_number").asInt());
                UUID depDayId = dayIdByNumber.get(st.get("departure_day_number").asInt());
                Timestamp plannedArr = Timestamp.from(OffsetDateTime.parse(st.get("planned_arrival").asText()).toInstant());
                Timestamp plannedDep = Timestamp.from(OffsetDateTime.parse(st.get("planned_departure").asText()).toInstant());
                Timestamp allAboard = st.hasNonNull("all_aboard_time") ? Timestamp.from(OffsetDateTime.parse(st.get("all_aboard_time").asText()).toInstant()) : null;
                Timestamp disembarkStart = st.hasNonNull("disembarkation_starts_at") ? Timestamp.from(OffsetDateTime.parse(st.get("disembarkation_starts_at").asText()).toInstant()) : null;
                Integer disembarkMin = st.hasNonNull("disembarkation_minutes") ? st.get("disembarkation_minutes").asInt() : null;
                Integer tenderMin = st.hasNonNull("tender_transfer_minutes") ? st.get("tender_transfer_minutes").asInt() : null;
                String callType = st.get("call_type").asText();
                String arrMethod = st.get("arrival_method").asText();
                String portFactsJson = st.get("port_facts").toString();
                String windowEvJson = st.get("port_window_evidence").toString();

                Timestamp disembarkPlannedArr = disembarkStart != null ? plannedArr : null;
                int sUpd = jdbc.update("""
                        UPDATE public."CruiseStop"
                        SET source_stop_id = ?, port_id = ?, destination_id = ?,
                            arrival_itinerary_day_id = ?, departure_itinerary_day_id = ?,
                            planned_arrival = ?, planned_departure = ?,
                            all_aboard_time = ?, disembarkation_starts_at = ?,
                            disembarkation_minutes = ?, disembarkation_planned_arrival = ?,
                            tender_transfer_minutes = ?,
                            call_type = ?, arrival_method = ?,
                            port_facts = ?::jsonb, port_window_evidence = ?::jsonb
                        WHERE cruise_stop_id = ?
                          AND (source_stop_id IS DISTINCT FROM ? OR port_facts IS NULL OR planned_arrival IS DISTINCT FROM ? OR planned_departure IS DISTINCT FROM ?)
                        """, sourceStopId, portId, destId, arrDayId, depDayId,
                        plannedArr, plannedDep, allAboard, disembarkStart, disembarkMin, disembarkPlannedArr, tenderMin,
                        callType, arrMethod, portFactsJson, windowEvJson,
                        stopId, sourceStopId, plannedArr, plannedDep);
                if (sUpd > 0) {
                    stopsRepaired += sUpd;
                    repairJournalBatch.add(rjRow(datasetId, vk, "CRUISE_STOP", vk + ":stop:" + stopOrder, stopId,
                            "REPAIR_SNAPSHOT", "APPROVED_REFERENCE_TEMPLATE", "whole_voyage_time",
                            plannedArr.toInstant() + "->" + plannedDep.toInstant(), actor));
                }

                // Destination visits
                for (JsonNode vis : st.get("destination_visits")) {
                    UUID srcVisitId = UUID.fromString(vis.get("source_visit_id").asText());
                    UUID visDestId = UUID.fromString(vis.get("destination_id").asText());
                    int seq = vis.get("sequence").asInt();
                    String destName = vis.get("destination_name_snapshot").asText();
                    Long existsVis = jdbc.queryForObject("""
                            SELECT COUNT(*) FROM public."CruiseDestinationVisit"
                            WHERE cruise_stop_id = ? AND source_visit_id = ?
                            """, Long.class, stopId, srcVisitId);
                    if (existsVis == null || existsVis == 0) {
                        UUID visitId = UUID.randomUUID();
                        jdbc.update("""
                                INSERT INTO public."CruiseDestinationVisit" (
                                    visit_id, cruise_stop_id, destination_id, source_visit_id, sequence, destination_name_snapshot
                                ) VALUES (?, ?, ?, ?, ?, ?)
                                """, visitId, stopId, visDestId, srcVisitId, seq, destName);
                        visitsInserted++;
                        repairJournalBatch.add(rjRow(datasetId, vk, "CRUISE_DESTINATION_VISIT",
                                vk + ":stop:" + stopOrder + ":visit:" + seq, visitId,
                                "INSERT_MISSING", "APPROVED_REFERENCE_TEMPLATE", "none", destName, actor));
                    }
                }
            }

            // Ensure CruisePlanReview exists for OPS visibility (DQ06 / DQ16)
            int rIns = jdbc.update("""
                    INSERT INTO public."CruisePlanReview" (
                        cruise_id, revision, status, submitted_by, submitted_at, reviewed_by, reviewed_at, reason, submitted_revision
                    )
                    SELECT c.cruise_id, COALESCE(c.revision, 1), 'APPROVED', ?, c.departure_datetime - interval '14 days',
                           ?, c.departure_datetime - interval '10 days',
                           'Synthetic historical completed voyage archive review (' || ? || ')', COALESCE(c.revision, 1)
                    FROM public."Cruise" c WHERE c.cruise_id = ?
                    ON CONFLICT (cruise_id) DO NOTHING
                    """, crmUserId, opsUserId, REPAIR_ID, cruiseId);
            reviewsInserted += rIns;
        }
        mutated.put("cruisesRepaired", cruisesRepaired);
        mutated.put("itinerariesRepaired", itinsRepaired);
        mutated.put("daysRepaired", daysRepaired);
        mutated.put("stopsRepaired", stopsRepaired);
        mutated.put("visitsInserted", visitsInserted);
        mutated.put("reviewsInserted", reviewsInserted);

        // 2. DQ04 + DQ12: Close OPEN historical OnboardActivity sessions & rebind 96 catalog CruiseStaffDuty rows + end all historical duties
        int sessionsClosed = jdbc.update("""
                UPDATE public."OnboardActivity" a
                SET status = 'COMPLETED'
                FROM casms_history_input.import_journal j
                WHERE j.dataset_id = ? AND j.entity_type = 'CRUISE' AND a.cruise_id = j.domain_id
                  AND NOT a.catalog_entry AND a.status = 'OPEN'
                """, datasetId);
        mutated.put("activitySessionsClosed", sessionsClosed);

        int dutiesRebound = jdbc.update("""
                WITH voyage_sessions AS (
                    SELECT a.cruise_id, a.onboard_activity_id,
                           row_number() OVER (PARTITION BY a.cruise_id ORDER BY a.start_time, a.onboard_activity_id) AS rn,
                           count(*) OVER (PARTITION BY a.cruise_id) AS cnt
                    FROM public."OnboardActivity" a
                    JOIN casms_history_input.import_journal jc ON jc.dataset_id = ? AND jc.entity_type = 'CRUISE' AND jc.domain_id = a.cruise_id
                    WHERE NOT a.catalog_entry
                ), bad_duties AS (
                    SELECT d.duty_id, cs.cruise_id,
                           row_number() OVER (PARTITION BY cs.cruise_id ORDER BY d.duty_id) AS drn
                    FROM casms_history_input.import_journal jd
                    JOIN public."CruiseStaffDuty" d ON d.duty_id = jd.domain_id
                    JOIN public."CruiseStaff" cs ON cs.cruise_staff_id = d.cruise_staff_id
                    LEFT JOIN public."OnboardActivity" a ON a.onboard_activity_id = d.onboard_activity_id
                    WHERE jd.dataset_id = ? AND jd.entity_type = 'INTERNAL_DUTY'
                      AND d.onboard_activity_id IS NOT NULL
                      AND (a.cruise_id IS DISTINCT FROM cs.cruise_id OR a.catalog_entry IS DISTINCT FROM false)
                )
                UPDATE public."CruiseStaffDuty" d
                SET onboard_activity_id = vs.onboard_activity_id
                FROM bad_duties bd
                JOIN voyage_sessions vs ON vs.cruise_id = bd.cruise_id AND vs.rn = ((bd.drn - 1) % vs.cnt) + 1
                WHERE d.duty_id = bd.duty_id
                """, datasetId, datasetId);
        mutated.put("activityDutiesRebound", dutiesRebound);

        int dutiesClosed = jdbc.update("""
                UPDATE public."CruiseStaffDuty" d
                SET ended_at = COALESCE(d.ended_at, c.return_datetime),
                    ended_by = COALESCE(d.ended_by, ?)
                FROM casms_history_input.import_journal jd,
                     public."CruiseStaff" cs,
                     public."Cruise" c
                WHERE jd.dataset_id = ? AND jd.entity_type = 'INTERNAL_DUTY' AND jd.domain_id = d.duty_id
                  AND cs.cruise_staff_id = d.cruise_staff_id AND c.cruise_id = cs.cruise_id
                  AND (d.ended_at IS NULL OR d.ended_by IS NULL)
                """, opsUserId, datasetId);
        mutated.put("dutiesClosed", dutiesClosed);

        // 3. DQ10: Repair 5,080 Passenger birth_date, nationality, and synthetic non-PII protected document
        int paxProfilesRepaired = jdbc.update("""
                UPDATE public."Passenger" p
                SET date_of_birth = COALESCE(p.date_of_birth, s.birth_date),
                    nationality = COALESCE(NULLIF(btrim(p.nationality), ''), s.nationality),
                    document_type = COALESCE(p.document_type, 'Passport'),
                    document_number_protected = COALESCE(NULLIF(btrim(p.document_number_protected), ''), 'SYN-HIST-' || s.passenger_key)
                FROM casms_history_input.passenger s
                JOIN casms_history_input.import_journal j
                  ON j.dataset_id = ? AND j.entity_type = 'PASSENGER' AND j.source_key = s.passenger_key
                WHERE p.passenger_id = j.domain_id
                  AND (p.date_of_birth IS NULL OR NULLIF(btrim(p.nationality), '') IS NULL
                       OR p.document_type IS NULL OR NULLIF(btrim(p.document_number_protected), '') IS NULL)
                """, datasetId);
        mutated.put("passengerProfilesRepaired", paxProfilesRepaired);

        // 4. DQ10: Booking.commercial_terms_snapshot is protected by an immutable DB trigger after insert
        // (never disable triggers). BookingQuote & BookingContract carry the canonical commercial terms.
        mutated.put("bookingCommercialTermsSkippedImmutable", 0);

        // 4b. R2 Economics: Materialize deterministic synthetic retrospective CruiseCostLine rows from master EconomicsReferenceRate
        // for VESSEL, FUEL, PORT, SERVICE, ACTIVITY, EQUIPMENT (preserving existing 24 CREW workforce cost lines untouched, paid_vnd=NULL)
        int r2EconCostLinesInserted = jdbc.update("""
                WITH h AS (
                    SELECT v.*, j.domain_id AS cruise_id
                    FROM casms_history_input.voyage v
                    JOIN casms_history_input.import_journal j
                      ON j.dataset_id = ? AND j.entity_type = 'CRUISE' AND j.source_key = v.voyage_key
                ), fixed_need AS (
                    SELECT h.voyage_key, h.cruise_id, n.rate_code, n.quantity, n.basis_note
                    FROM h CROSS JOIN LATERAL (VALUES
                        ('EC-VESSEL-CHARTER', ceil(extract(epoch FROM h.return_at - h.departure_at)/86400.0), 'elapsed_24h_rounded_up; charter_allocation'),
                        ('EC-FUEL', ceil(extract(epoch FROM h.return_at - h.departure_at)/86400.0), 'elapsed_24h_rounded_up; fuel_estimate'),
                        ('EC-PORT-AGENCY', (SELECT count(*) FROM public."CruiseStop" s JOIN public."Itinerary" i USING(itinerary_id) WHERE i.cruise_id=h.cruise_id)::numeric, 'materialized_port_calls'),
                        ('EC-EQUIPMENT-POS', GREATEST(1, (SELECT count(DISTINCT ps.terminal_id) FROM public."PosSale" ps JOIN public."OnboardAccount" oa USING(onboard_account_id) WHERE oa.cruise_id=h.cruise_id))::numeric, 'distinct_pos_terminals_used'),
                        ('EC-EQUIPMENT-SAFETY', 1::numeric, 'per_voyage_safety_equipment_estimate')
                    ) n(rate_code, quantity, basis_note)
                ), svc_need AS (
                    SELECT h.voyage_key, h.cruise_id, 'EC-SVC-' || u.service_code AS rate_code,
                           sum(u.quantity)::numeric AS quantity, 'completed_service_usage_units' AS basis_note
                    FROM h
                    JOIN casms_history_input.booking b ON b.voyage_key = h.voyage_key
                    JOIN casms_history_input.passenger p USING(booking_key)
                    JOIN casms_history_input.usage u USING(passenger_key)
                    WHERE u.target_status = 'COMPLETED'
                    GROUP BY 1, 2, 3
                ), act_need AS (
                    SELECT h.voyage_key, h.cruise_id, 'EC-ACT-' || a.activity_code AS rate_code,
                           count(DISTINCT a.session_key)::numeric AS quantity, 'materialized_activity_sessions' AS basis_note
                    FROM h
                    JOIN casms_history_input.booking b ON b.voyage_key = h.voyage_key
                    JOIN casms_history_input.passenger p USING(booking_key)
                    JOIN casms_history_input.activity a USING(passenger_key)
                    GROUP BY 1, 2, 3
                ), all_need AS (
                    SELECT * FROM fixed_need UNION ALL SELECT * FROM svc_need UNION ALL SELECT * FROM act_need
                )
                INSERT INTO public."CruiseCostLine" (
                    cost_line_id, line_key, revision, cruise_id, rate_code, owner_role,
                    category, description, unit, basis, quantity, unit_cost,
                    committed_vnd, actual_vnd, paid_vnd,
                    status, estimate_basis, evidence_ref, change_reason, actor_id
                )
                SELECT
                    gen_random_uuid(), gen_random_uuid(), 1, n.cruise_id, r.rate_code,
                    CASE r.category
                        WHEN 'VESSEL' THEN 'SHIP_MANAGER'
                        WHEN 'FUEL' THEN 'SHIP_MANAGER'
                        WHEN 'PORT' THEN 'OPERATIONS_MANAGER'
                        WHEN 'EQUIPMENT' THEN 'OPERATIONS_MANAGER'
                        WHEN 'SERVICE' THEN 'ACTIVITY_SERVICE_MANAGER'
                        WHEN 'ACTIVITY' THEN 'ACTIVITY_SERVICE_MANAGER'
                        ELSE 'CRUISE_MANAGER'
                    END,
                    r.category,
                    'Synthetic retrospective ' || r.category || ' cost (' || r.rate_code || ') - ' || n.voyage_key,
                    r.unit, r.basis, n.quantity, r.unit_cost,
                    round(n.quantity * r.unit_cost, 0),
                    round(n.quantity * r.unit_cost, 0),
                    NULL,
                    'APPROVED',
                    'RETROSPECTIVE_SIMULATION_FROM_MASTER_RATE:' || r.rate_code || '|' || n.basis_note,
                    'SYNTHETIC_DEMO_R2:' || ?::text,
                    'R2 system-linked retrospective economics reconstruction (not real payable)',
                    ?
                FROM all_need n
                JOIN public."EconomicsReferenceRate" r ON r.rate_code = n.rate_code
                WHERE NOT EXISTS (
                    SELECT 1 FROM public."CruiseCostLine" existing
                    WHERE existing.cruise_id = n.cruise_id AND existing.rate_code = r.rate_code AND existing.status = 'APPROVED'
                )
                """, datasetId, REPAIR_ID, opsUserId);
        mutated.put("r2EconCostLinesInserted", r2EconCostLinesInserted);

        // 4c. R2 Insurance synthetic scenario estimate line (DOMESTIC LOW 10,000 VND/person/day * boarded * days, clearly labeled NOT_A_REAL_POLICY)
        int r2InsCostLinesInserted = jdbc.update("""
                INSERT INTO public."CruiseCostLine" (
                    cost_line_id, line_key, revision, cruise_id, rate_code, owner_role,
                    category, description, unit, basis, quantity, unit_cost,
                    committed_vnd, actual_vnd, paid_vnd,
                    status, estimate_basis, evidence_ref, change_reason, actor_id
                )
                SELECT
                    gen_random_uuid(), gen_random_uuid(), 1, j.domain_id,
                    NULL, 'FINANCE_OFFICER', 'INSURANCE',
                    'Synthetic retrospective domestic passenger insurance estimate - ' || v.voyage_key,
                    'PERSON_DAY', 'VARIABLE',
                    (v.boarded_passengers * ceil(extract(epoch FROM v.return_at - v.departure_at)/86400.0))::numeric,
                    10000::numeric,
                    round((v.boarded_passengers * ceil(extract(epoch FROM v.return_at - v.departure_at)/86400.0) * 10000)::numeric, 0),
                    round((v.boarded_passengers * ceil(extract(epoch FROM v.return_at - v.departure_at)/86400.0) * 10000)::numeric, 0),
                    NULL,
                    'APPROVED',
                    'RETROSPECTIVE_SIMULATION_INSURANCE_REF:DOMESTIC_LOW_10000_VND_BOARDED_PAX_DAY|NOT_A_REAL_POLICY',
                    'SYNTHETIC_DEMO_R2:' || ?::text,
                    'R2 synthetic insurance scenario estimate (no real insurer policy issued)',
                    ?
                FROM casms_history_input.voyage v
                JOIN casms_history_input.import_journal j
                  ON j.dataset_id = ? AND j.entity_type = 'CRUISE' AND j.source_key = v.voyage_key
                WHERE NOT EXISTS (
                    SELECT 1 FROM public."CruiseCostLine" existing
                    WHERE existing.cruise_id = j.domain_id AND existing.category = 'INSURANCE' AND existing.status = 'APPROVED'
                )
                """, REPAIR_ID, opsUserId, datasetId);
        mutated.put("r2InsuranceCostLinesInserted", r2InsCostLinesInserted);

        // 4c-ii. R2 OTHER synthetic operational overhead line (utilities/cleaning/waste handling, 5,000,000 VND/voyage, paid_vnd=NULL)
        int r2OtherCostLinesInserted = jdbc.update("""
                INSERT INTO public."CruiseCostLine" (
                    cost_line_id, line_key, revision, cruise_id, rate_code, owner_role,
                    category, description, unit, basis, quantity, unit_cost,
                    committed_vnd, actual_vnd, paid_vnd,
                    status, estimate_basis, evidence_ref, change_reason, actor_id
                )
                SELECT
                    gen_random_uuid(), gen_random_uuid(), 1, j.domain_id,
                    NULL, 'OPERATIONS_MANAGER', 'OTHER',
                    'Synthetic retrospective utilities, cleaning & waste handling overhead - ' || v.voyage_key,
                    'VOYAGE', 'FIXED', 1::numeric, 5000000::numeric,
                    5000000::numeric, 5000000::numeric, NULL,
                    'APPROVED',
                    'RETROSPECTIVE_SIMULATION_OVERHEAD:UTILITIES_CLEANING_WASTE_5M_VND_VOYAGE',
                    'SYNTHETIC_DEMO_R2:' || ?::text,
                    'R2 synthetic operational overhead estimate (not real payable)',
                    ?
                FROM casms_history_input.voyage v
                JOIN casms_history_input.import_journal j
                  ON j.dataset_id = ? AND j.entity_type = 'CRUISE' AND j.source_key = v.voyage_key
                WHERE NOT EXISTS (
                    SELECT 1 FROM public."CruiseCostLine" existing
                    WHERE existing.cruise_id = j.domain_id AND existing.category = 'OTHER' AND existing.status = 'APPROVED'
                )
                """, REPAIR_ID, opsUserId, datasetId);
        mutated.put("r2OtherCostLinesInserted", r2OtherCostLinesInserted);

        // 4c-iii. Phase F: Repair POS CruiseSupplierMenuItem.unit_cost_snapshot_vnd from actual SupplierMenuItem.unit_cost_vnd (never sale price)
        int posMenuCostsRepaired = jdbc.update("""
                UPDATE public."CruiseSupplierMenuItem" cmi
                SET unit_cost_snapshot_vnd = mi.unit_cost_vnd
                FROM public."SupplierMenuItem" mi,
                     public."CruiseSupplyAssignment" csa,
                     casms_history_input.import_journal j
                WHERE cmi.menu_item_id = mi.menu_item_id
                  AND cmi.supply_assignment_id = csa.assignment_id
                  AND j.dataset_id = ? AND j.entity_type = 'CRUISE' AND j.domain_id = csa.cruise_id
                  AND mi.unit_cost_vnd IS NOT NULL AND mi.unit_cost_vnd > 0
                  AND cmi.unit_cost_snapshot_vnd IS DISTINCT FROM mi.unit_cost_vnd
                """, datasetId);
        mutated.put("posMenuCostsRepaired", posMenuCostsRepaired);

        // 4c-iv. Ensure existing 24 CREW workforce cost lines have committed_vnd and actual_vnd reconciled (paid_vnd untouched)
        int crewActualsReconciled = jdbc.update("""
                UPDATE public."CruiseCostLine" cl
                SET committed_vnd = COALESCE(cl.committed_vnd, cl.estimated_vnd),
                    actual_vnd = COALESCE(cl.actual_vnd, cl.estimated_vnd)
                FROM casms_history_input.import_journal j
                WHERE j.dataset_id = ? AND j.entity_type = 'WORKFORCE_COST_LINE' AND j.domain_id = cl.cost_line_id
                  AND (cl.committed_vnd IS NULL OR cl.actual_vnd IS NULL)
                """, datasetId);
        mutated.put("crewCostActualsReconciled", crewActualsReconciled);

        // 4d. Reconcile Cruise.operating_budget_vnd to exact sum of APPROVED cost lines per historical voyage
        int budgetsReconciled = jdbc.update("""
                WITH totals AS (
                    SELECT j.domain_id AS cruise_id, COALESCE(SUM(cl.estimated_vnd), 0) AS total_est
                    FROM casms_history_input.import_journal j
                    JOIN public."CruiseCostLine" cl ON cl.cruise_id = j.domain_id AND cl.status = 'APPROVED'
                    WHERE j.dataset_id = ? AND j.entity_type = 'CRUISE'
                    GROUP BY j.domain_id
                )
                UPDATE public."Cruise" c
                SET operating_budget_vnd = t.total_est
                FROM totals t
                WHERE c.cruise_id = t.cruise_id AND t.total_est > 0
                  AND c.operating_budget_vnd IS DISTINCT FROM t.total_est
                """, datasetId);
        mutated.put("cruiseOperatingBudgetsReconciled", budgetsReconciled);

        // 5. DQ14: Insert missing 1,646 non-POS Charge rows, repair 2,498 ONBOARD Invoice headers, reconstruct all 4,996 InvoiceLines
        int missingChargesInserted = jdbc.update("""
                INSERT INTO public."Charge" (
                    charge_id, transaction_id, passenger_id, source_type, source_reference_id,
                    quantity, unit_price, gross_amount, discount_amount, net_amount, tax_amount,
                    charged_at, created_by_user_id, note
                )
                SELECT
                    gen_random_uuid(), t.transaction_id, t.passenger_id,
                    COALESCE(NULLIF(btrim(t.source_type), ''), 'SERVICE'), t.transaction_id,
                    1, t.amount, t.amount, 0, t.amount, 0,
                    t.transaction_time, ?, COALESCE(t.description, 'Historical onboard charge')
                FROM public."OnboardTransaction" t
                JOIN casms_history_input.import_journal j
                  ON j.dataset_id = ? AND j.entity_type = 'ONBOARD_TX' AND j.domain_id = t.transaction_id
                WHERE t.transaction_type = 'CHARGE'
                  AND NOT EXISTS (SELECT 1 FROM public."Charge" ch WHERE ch.transaction_id = t.transaction_id)
                """, opsUserId, datasetId);
        mutated.put("missingChargesInserted", missingChargesInserted);

        int onboardInvoicesRepaired = jdbc.update("""
                UPDATE public."Invoice" i
                SET document_type = 'FinalStatement',
                    onboard_account_id = ja.domain_id
                FROM casms_history_input.import_journal ji
                JOIN casms_history_input.invoice_expectation e ON e.invoice_key = ji.source_key
                JOIN casms_history_input.onboard_account a ON a.booking_key = e.booking_key
                JOIN casms_history_input.import_journal ja
                  ON ja.dataset_id = ji.dataset_id AND ja.entity_type = 'ONBOARD_ACCOUNT' AND ja.source_key = a.account_key
                WHERE ji.dataset_id = ? AND ji.entity_type = 'INVOICE' AND ji.domain_id = i.invoice_id
                  AND upper(e.invoice_kind) IN ('ONBOARD', 'SETTLEMENT')
                  AND (i.document_type::text <> 'FinalStatement' OR i.onboard_account_id IS DISTINCT FROM ja.domain_id)
                """, datasetId);
        mutated.put("onboardInvoicesRepaired", onboardInvoicesRepaired);

        // 5a. Insert BookingInvoice lines (2,498 FARE invoices)
        int fareLinesInserted = jdbc.update("""
                INSERT INTO public."InvoiceLine" (
                    invoice_line_id, invoice_id, line_no, description_snapshot,
                    quantity_snapshot, base_amount_snapshot, tax_amount_snapshot, total_amount_snapshot,
                    source_charge_id, booking_fare_amount_snapshot
                )
                SELECT
                    gen_random_uuid(), i.invoice_id, 1,
                    'Cruise Booking Fare - ' || b.booking_reference,
                    1, i.snapshot_total_amount, 0, i.snapshot_total_amount,
                    NULL, i.snapshot_total_amount
                FROM casms_history_input.import_journal ji
                JOIN public."Invoice" i ON i.invoice_id = ji.domain_id
                JOIN public."Booking" b ON b.booking_id = i.booking_id
                WHERE ji.dataset_id = ? AND ji.entity_type = 'INVOICE'
                  AND i.document_type::text = 'BookingInvoice'
                  AND NOT EXISTS (SELECT 1 FROM public."InvoiceLine" il WHERE il.invoice_id = i.invoice_id)
                """, datasetId);
        mutated.put("fareInvoiceLinesInserted", fareLinesInserted);

        // 5b. Insert FinalStatement positive net lines (1,805 ONBOARD invoices with net > 0, matching InvoiceService.java non-negative net rule)
        int onboardPositiveLinesInserted = jdbc.update("""
                WITH rev_by_orig AS (
                    SELECT original_transaction_id, SUM(amount) AS rev_amt
                    FROM public."OnboardTransaction"
                    WHERE transaction_type = 'VOID' AND original_transaction_id IS NOT NULL
                    GROUP BY original_transaction_id
                ), net_charges AS (
                    SELECT
                        i.invoice_id,
                        ch.charge_id,
                        COALESCE(ch.note, t.description, 'Onboard Charge') AS descr,
                        ch.quantity,
                        (ch.net_amount - COALESCE(r.rev_amt, 0)) AS net_amt,
                        row_number() OVER (PARTITION BY i.invoice_id ORDER BY ch.charged_at, ch.charge_id) AS ln
                    FROM casms_history_input.import_journal ji
                    JOIN public."Invoice" i ON i.invoice_id = ji.domain_id
                    JOIN public."OnboardTransaction" t ON t.onboard_account_id = i.onboard_account_id AND t.transaction_type = 'CHARGE'
                    JOIN public."Charge" ch ON ch.transaction_id = t.transaction_id
                    LEFT JOIN rev_by_orig r ON r.original_transaction_id = t.transaction_id
                    WHERE ji.dataset_id = ? AND ji.entity_type = 'INVOICE'
                      AND i.document_type::text = 'FinalStatement'
                      AND NOT EXISTS (SELECT 1 FROM public."InvoiceLine" il WHERE il.invoice_id = i.invoice_id)
                      AND (ch.net_amount - COALESCE(r.rev_amt, 0)) > 0
                )
                INSERT INTO public."InvoiceLine" (
                    invoice_line_id, invoice_id, line_no, description_snapshot,
                    quantity_snapshot, base_amount_snapshot, tax_amount_snapshot, total_amount_snapshot,
                    source_charge_id, booking_fare_amount_snapshot
                )
                SELECT
                    gen_random_uuid(), invoice_id, ln, descr,
                    quantity, net_amt, 0, net_amt,
                    charge_id, NULL
                FROM net_charges
                """, datasetId);
        mutated.put("onboardPositiveLinesInserted", onboardPositiveLinesInserted);

        // 5c. Insert FinalStatement 0-VND summary line for 693 onboard invoices with 0 net charges
        int onboardZeroLinesInserted = jdbc.update("""
                INSERT INTO public."InvoiceLine" (
                    invoice_line_id, invoice_id, line_no, description_snapshot,
                    quantity_snapshot, base_amount_snapshot, tax_amount_snapshot, total_amount_snapshot,
                    source_charge_id, booking_fare_amount_snapshot
                )
                SELECT
                    gen_random_uuid(), i.invoice_id, 1,
                    'Onboard Final Statement - No Net Charges (0 VND)',
                    1, 0, 0, 0,
                    NULL, 0
                FROM casms_history_input.import_journal ji
                JOIN public."Invoice" i ON i.invoice_id = ji.domain_id
                WHERE ji.dataset_id = ? AND ji.entity_type = 'INVOICE'
                  AND i.document_type::text = 'FinalStatement'
                  AND i.snapshot_total_amount = 0
                  AND NOT EXISTS (SELECT 1 FROM public."InvoiceLine" il WHERE il.invoice_id = i.invoice_id)
                """, datasetId);
        mutated.put("onboardZeroLinesInserted", onboardZeroLinesInserted);

        // Record aggregate summary rows in repair_journal when mutations occurred
        if (!repairJournalBatch.isEmpty()) {
            HistoricalImportJournal.batchUpdateChunked(jdbc, """
                    INSERT INTO casms_history_input.repair_journal (
                        repair_id, dataset_id, voyage_key, entity_type, natural_key, domain_id,
                        operation, provenance, before_hash, after_hash, actor
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (repair_id, entity_type, natural_key) DO NOTHING
                    """, repairJournalBatch);
        }

        boolean noop = mutated.values().stream().mapToInt(Integer::intValue).sum() == 0;
        String afterFp = computeDatasetStateFingerprint(datasetId);
        log.info("HISTORICAL_REPAIR_R1_APPLY repairId={} planHash={} noop={} mutated={} afterFp={}",
                REPAIR_ID, plan.repairPlanHash(), noop, mutated, afterFp);
        return new RepairApplySummary(REPAIR_ID, plan.repairPlanHash(), noop, mutated, afterFp);
    }

    public RepairVerifyReport verifyRepair(String datasetId) {
        Map<String, Long> findings = collectDqFindings(datasetId);
        List<String> failed = new ArrayList<>();
        for (var e : findings.entrySet()) {
            if (e.getValue() > 0) {
                failed.add(e.getKey() + "=" + e.getValue());
            }
        }

        // Canonical financial totals MUST remain exact
        BigDecimal grossFare = jdbc.queryForObject("""
                SELECT COALESCE(SUM(b.agreed_fare_amount), 0)
                FROM casms_history_input.import_journal j
                JOIN public."Booking" b ON b.booking_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='BOOKING' AND b.booking_status='Confirmed'
                """, BigDecimal.class, datasetId);
        BigDecimal onboardNet = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN t.transaction_type='CHARGE' THEN t.amount ELSE -t.amount END), 0)
                FROM casms_history_input.import_journal j
                JOIN public."OnboardTransaction" t ON t.transaction_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='ONBOARD_TX'
                """, BigDecimal.class, datasetId);
        BigDecimal wfCost = jdbc.queryForObject("""
                SELECT COALESCE(SUM(cl.estimated_vnd), 0)
                FROM casms_history_input.import_journal j
                JOIN public."CruiseCostLine" cl ON cl.cost_line_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='WORKFORCE_COST_LINE'
                """, BigDecimal.class, datasetId);
        BigDecimal totalR2Cost = jdbc.queryForObject("""
                SELECT COALESCE(SUM(cl.actual_vnd), 0)
                FROM casms_history_input.import_journal j
                JOIN public."CruiseCostLine" cl ON cl.cruise_id = j.domain_id AND cl.status = 'APPROVED'
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                """, BigDecimal.class, datasetId);

        if (grossFare == null || grossFare.compareTo(new BigDecimal("7068000000")) != 0) {
            failed.add("GROSS_FARE_MISMATCH=" + grossFare);
        }
        if (onboardNet == null || onboardNet.compareTo(new BigDecimal("214495000")) != 0) {
            failed.add("ONBOARD_NET_MISMATCH=" + onboardNet);
        }
        if (wfCost == null || wfCost.compareTo(new BigDecimal("1160800000")) != 0) {
            failed.add("WORKFORCE_COST_MISMATCH=" + wfCost);
        }

        long invoiceLineCount = queryLong("""
                SELECT COUNT(*) FROM public."InvoiceLine" il
                JOIN casms_history_input.import_journal ji
                  ON ji.dataset_id=? AND ji.entity_type='INVOICE' AND ji.domain_id=il.invoice_id
                """, datasetId);
        long visitCount = queryLong("""
                SELECT COUNT(*) FROM public."CruiseDestinationVisit" cv
                JOIN public."CruiseStop" s ON s.cruise_stop_id = cv.cruise_stop_id
                JOIN public."Itinerary" i ON i.itinerary_id = s.itinerary_id
                JOIN casms_history_input.import_journal jc
                  ON jc.dataset_id=? AND jc.entity_type='CRUISE' AND jc.domain_id=i.cruise_id
                """, datasetId);

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("grossFareVnd", grossFare);
        totals.put("onboardNetVnd", onboardNet);
        totals.put("workforceCostVnd", wfCost);
        totals.put("totalR2ApprovedCostVnd", totalR2Cost);
        totals.put("invoiceLinesTotal", invoiceLineCount);
        totals.put("destinationVisitsTotal", visitCount);

        return new RepairVerifyReport(REPAIR_ID, datasetId, failed.isEmpty(), findings, totals, List.copyOf(failed));
    }

    public Map<String, Long> collectDqFindings(String datasetId) {
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("DQ01_cruises_missing_source", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND (c.source_trip_id IS NULL OR c.source_version_id IS NULL)
                """, datasetId));
        m.put("DQ02_itineraries_missing_port_facts", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Itinerary" i ON i.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND (i.departure_port_facts IS NULL OR i.return_port_facts IS NULL)
                """, datasetId));
        m.put("DQ02_bad_stop_facts", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Itinerary" i ON i.cruise_id = j.domain_id
                JOIN public."CruiseStop" s ON s.itinerary_id = i.itinerary_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (s.port_facts IS NULL OR nullif(btrim(s.port_facts->>'portName'),'') IS NULL
                       OR nullif(btrim(s.port_facts->>'timeZoneId'),'') IS NULL
                       OR NOT EXISTS (SELECT 1 FROM pg_timezone_names z WHERE z.name=s.port_facts->>'timeZoneId'))
                """, datasetId));
        m.put("DQ02_whole_voyage_time_stops", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.voyage v
                JOIN casms_history_input.import_journal j ON j.dataset_id=? AND j.entity_type='CRUISE' AND j.source_key=v.voyage_key
                JOIN public."Itinerary" i ON i.cruise_id = j.domain_id
                JOIN public."CruiseStop" s ON s.itinerary_id = i.itinerary_id
                WHERE s.planned_arrival = v.departure_at AND s.planned_departure = v.return_at
                """, datasetId));
        m.put("DQ02_stops_missing_source", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Itinerary" i ON i.cruise_id = j.domain_id
                JOIN public."CruiseStop" s ON s.itinerary_id = i.itinerary_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND s.source_stop_id IS NULL
                """, datasetId));
        m.put("DQ02_invalid_stop_times", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.voyage v
                JOIN casms_history_input.import_journal j ON j.dataset_id=? AND j.entity_type='CRUISE' AND j.source_key=v.voyage_key
                JOIN public."Itinerary" i ON i.cruise_id = j.domain_id
                JOIN public."CruiseStop" s ON s.itinerary_id = i.itinerary_id
                WHERE s.planned_arrival < v.departure_at OR s.planned_departure > v.return_at
                   OR s.planned_departure < s.planned_arrival
                   OR (s.all_aboard_time IS NOT NULL AND (s.all_aboard_time < s.planned_arrival OR s.all_aboard_time > s.planned_departure))
                """, datasetId));
        m.put("DQ03_voyages_missing_destination_visits", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND NOT EXISTS (
                      SELECT 1 FROM public."Itinerary" i
                      JOIN public."CruiseStop" s ON s.itinerary_id = i.itinerary_id
                      JOIN public."CruiseDestinationVisit" cv ON cv.cruise_stop_id = s.cruise_stop_id
                      WHERE i.cruise_id = j.domain_id
                  )
                """, datasetId));
        m.put("DQ06_cruises_missing_coordinator_or_review", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (c.preparation_coordinator_id IS NULL
                       OR NOT EXISTS (SELECT 1 FROM public."CruisePlanReview" r WHERE r.cruise_id=c.cruise_id AND r.submitted_at IS NOT NULL AND r.status='APPROVED'))
                """, datasetId));
        m.put("R2_voyages_missing_econ_categories", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (SELECT COUNT(DISTINCT cl.category) FROM public."CruiseCostLine" cl
                       WHERE cl.cruise_id = j.domain_id AND cl.status = 'APPROVED' AND cl.actual_vnd IS NOT NULL) < 9
                """, datasetId));
        m.put("PHASE_F_pos_menu_cost_mismatch", queryLong("""
                SELECT COUNT(*) FROM public."CruiseSupplierMenuItem" cmi
                JOIN public."SupplierMenuItem" mi ON mi.menu_item_id = cmi.menu_item_id
                JOIN public."CruiseSupplyAssignment" csa ON csa.assignment_id = cmi.supply_assignment_id
                JOIN casms_history_input.import_journal j
                  ON j.dataset_id=? AND j.entity_type='CRUISE' AND j.domain_id = csa.cruise_id
                WHERE mi.unit_cost_vnd IS NOT NULL AND mi.unit_cost_vnd > 0
                  AND cmi.unit_cost_snapshot_vnd IS DISTINCT FROM mi.unit_cost_vnd
                """, datasetId));
        m.put("DQ10_passenger_missing_dob_or_nat_or_doc", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Passenger" p ON p.passenger_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='PASSENGER'
                  AND (p.date_of_birth IS NULL OR nullif(btrim(p.nationality),'') IS NULL
                       OR p.document_type IS NULL OR nullif(btrim(p.document_number_protected),'') IS NULL)
                """, datasetId));
        m.put("DQ12_activity_duty_wrong_cruise_or_catalog", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."CruiseStaffDuty" d ON d.duty_id = j.domain_id
                JOIN public."CruiseStaff" cs USING(cruise_staff_id)
                LEFT JOIN public."OnboardActivity" a ON a.onboard_activity_id = d.onboard_activity_id
                WHERE j.dataset_id=? AND j.entity_type='INTERNAL_DUTY' AND d.onboard_activity_id IS NOT NULL
                  AND (a.cruise_id IS DISTINCT FROM cs.cruise_id OR a.catalog_entry IS DISTINCT FROM false)
                """, datasetId));
        m.put("DQ12_activity_sessions_open_on_completed_cruise", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."OnboardActivity" a ON a.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND NOT a.catalog_entry AND a.status='OPEN'
                """, datasetId));
        m.put("DQ12_open_duties_on_completed_cruise", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."CruiseStaffDuty" d ON d.duty_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='INTERNAL_DUTY' AND d.ended_at IS NULL
                """, datasetId));
        m.put("DQ14_invoices_without_lines", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Invoice" i ON i.invoice_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='INVOICE'
                  AND NOT EXISTS (SELECT 1 FROM public."InvoiceLine" il WHERE il.invoice_id = i.invoice_id)
                """, datasetId));
        m.put("DQ14_invoices_with_line_total_mismatch", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Invoice" i ON i.invoice_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='INVOICE'
                  AND EXISTS (SELECT 1 FROM public."InvoiceLine" il WHERE il.invoice_id = i.invoice_id)
                  AND i.snapshot_total_amount IS DISTINCT FROM (SELECT COALESCE(SUM(il.total_amount_snapshot), 0) FROM public."InvoiceLine" il WHERE il.invoice_id = i.invoice_id)
                """, datasetId));
        m.put("DQ14_invoice_kind_onboard_but_booking_type", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN casms_history_input.invoice_expectation e ON e.invoice_key = j.source_key
                JOIN public."Invoice" i ON i.invoice_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='INVOICE'
                  AND upper(e.invoice_kind) IN ('ONBOARD','SETTLEMENT') AND i.document_type::text='BookingInvoice'
                """, datasetId));
        m.put("DQ14_onboard_invoice_missing_account", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN casms_history_input.invoice_expectation e ON e.invoice_key = j.source_key
                JOIN public."Invoice" i ON i.invoice_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='INVOICE'
                  AND upper(e.invoice_kind) IN ('ONBOARD','SETTLEMENT') AND i.onboard_account_id IS NULL
                """, datasetId));
        m.put("DQ16_non_completed_historical_cruise", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND c.status <> 'COMPLETED'
                """, datasetId));
        return m;
    }

    public String computeNonHistoricalBaselineFingerprint(String datasetId) {
        String raw = jdbc.queryForObject("""
                SELECT 'ships=' || (SELECT count(*) FROM public."Ship")
                  || '|nonHistCruises=' || (SELECT count(*) FROM public."Cruise" c WHERE NOT EXISTS (
                        SELECT 1 FROM casms_history_input.import_journal j WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND j.domain_id=c.cruise_id))
                  || '|nonHistBookings=' || (SELECT count(*) FROM public."Booking" b WHERE NOT EXISTS (
                        SELECT 1 FROM casms_history_input.import_journal j WHERE j.dataset_id=? AND j.entity_type='BOOKING' AND j.domain_id=b.booking_id))
                """, String.class, datasetId, datasetId);
        return HistoricalImportJournal.sha256(raw == null ? "" : raw);
    }

    private String computeDatasetStateFingerprint(String datasetId) {
        return HistoricalImportJournal.sha256(collectDqFindings(datasetId).toString());
    }

    private void ensureRepairJournalTable() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS casms_history_input.repair_journal (
                    repair_id varchar(80) NOT NULL,
                    dataset_id varchar(80) NOT NULL,
                    voyage_key varchar(40) NOT NULL,
                    entity_type varchar(60) NOT NULL,
                    natural_key varchar(180) NOT NULL,
                    domain_id uuid NOT NULL,
                    operation varchar(40) NOT NULL,
                    provenance varchar(80) NOT NULL,
                    before_hash text,
                    after_hash text,
                    actor varchar(120) NOT NULL,
                    applied_at timestamptz NOT NULL DEFAULT now(),
                    PRIMARY KEY (repair_id, entity_type, natural_key)
                )
                """);
    }

    private Object[] rjRow(String datasetId, String vk, String entityType, String naturalKey, UUID domainId,
                           String op, String prov, String beforeVal, String afterVal, String actor) {
        return new Object[]{
                REPAIR_ID, datasetId, vk, entityType, naturalKey, domainId, op, prov,
                HistoricalImportJournal.sha256(beforeVal), HistoricalImportJournal.sha256(afterVal), actor
        };
    }

    private Map<String, UUID> loadJournalMap(String datasetId, String entityType) {
        Map<String, UUID> map = new LinkedHashMap<>();
        for (var r : jdbc.queryForList("""
                SELECT source_key, domain_id FROM casms_history_input.import_journal
                WHERE dataset_id=? AND entity_type=?
                """, datasetId, entityType)) {
            map.put(String.valueOf(r.get("source_key")), (UUID) r.get("domain_id"));
        }
        return map;
    }

    private long queryLong(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0L : v;
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
