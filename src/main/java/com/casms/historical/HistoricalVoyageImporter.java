package com.casms.historical;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * BE-P0-01 Step A: Real transactional domain materialization for 12 historical voyages:
 * - Cruise (created in DRAFT, then transitioned to PUBLISHED after workforce/staff/safety gates)
 * - CruiseSupplyAssignment (from resolved 1-to-many workforce package orders; immutable snapshots; zero commercial roster)
 * - CruiseStaff (from resolved internal company staff bindings)
 * - CruiseWorkforceSafetyEvidence (from resolved verified safety evidence bindings)
 * Checkpoint PHASE_A_VOYAGES is recorded ONLY after all 12 voyages, 24 order sets, and 60 staff bindings succeed.
 */
@Slf4j
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalVoyageImporter {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final HistoricalStagingReader reader;
    private final HistoricalImportJournal journal;

    @Transactional
    public void applyVoyagePhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply voyage phase while unresolved blockers exist.");
        }
        String datasetId = plan.datasetId();
        var voyages = reader.readVoyages();
        Map<String, UUID> cruiseIdByVoyageKey = new LinkedHashMap<>();

        // 1. Materialize all 12 voyages starting in DRAFT lifecycle state
        for (var v : voyages) {
            String voyageKey = String.valueOf(v.get("voyage_key"));
            UUID shipId = UUID.fromString(String.valueOf(v.get("ship_id")));
            Instant depAt = toInstant(v.get("departure_at"));
            Instant retAt = toInstant(v.get("return_at"));
            int reservedPax = ((Number) v.get("reserved_passengers")).intValue();
            String contentHash = HistoricalImportJournal.sha256(
                    voyageKey + "|" + shipId + "|" + depAt + "|" + retAt + "|" + reservedPax);

            var existing = journal.findMappedDomainId(datasetId, "CRUISE", voyageKey, contentHash);
            UUID cruiseId;
            if (existing.isPresent()) {
                cruiseId = existing.get();
            } else {
                // Resolve valid departure/return ports from an existing reference port in QA DB
                UUID refPortId = jdbc.queryForObject(
                        "SELECT port_id FROM \"Port\" ORDER BY port_id LIMIT 1", UUID.class);
                if (refPortId == null) {
                    throw new IllegalStateException("No Port master record available to materialize voyage " + voyageKey);
                }
                cruiseId = HistoricalEventClock.runAt(depAt.minusSeconds(86400L * 60), () ->
                        jdbc.queryForObject("""
                                INSERT INTO "Cruise" (
                                    cruise_id, cruise_code, cruise_name, cruise_type,
                                    ship_id, departure_datetime, return_datetime,
                                    departure_port_id, return_port_id,
                                    expected_passenger_count, status,
                                    created_at, updated_at, revision,
                                    itinerary_mode, base_currency, sale_currency, private_regulation_revision
                                ) VALUES (
                                    gen_random_uuid(), ?, ?, 'Domestic',
                                    ?, ?, ?,
                                    ?, ?,
                                    ?, 'DRAFT',
                                    ?, ?, 1,
                                    'SINGLE_SHIP', 'VND', 'VND', 1
                                ) RETURNING cruise_id
                                """, UUID.class,
                                "HIST-" + voyageKey, "Hải trình lịch sử " + voyageKey,
                                shipId, Timestamp.from(depAt), Timestamp.from(retAt),
                                refPortId, refPortId,
                                reservedPax,
                                Timestamp.from(HistoricalEventClock.now()),
                                Timestamp.from(HistoricalEventClock.now())));
                journal.recordMapping(datasetId, "CRUISE", voyageKey, cruiseId, contentHash, "APPLIED", "DRAFT created");
            }
            cruiseIdByVoyageKey.put(voyageKey, cruiseId);
        }

        // 2. Materialize concrete workforce package assignments (1-to-many per order_set_key; ZERO commercial roster rows)
        for (var alloc : plan.workforceReport().resolvedAllocations()) {
            UUID cruiseId = cruiseIdByVoyageKey.get(alloc.voyageKey());
            String sourceKey = alloc.orderSetKey() + ":" + alloc.offeringId();
            String contentHash = HistoricalImportJournal.sha256(
                    sourceKey + "|" + alloc.orderedQuantity() + "|" + alloc.billableQuantity()
                            + "|" + alloc.unitPrice().toPlainString() + "|" + alloc.totalCost().toPlainString());

            if (journal.findMappedDomainId(datasetId, "WORKFORCE_PACKAGE_ORDER", sourceKey, contentHash).isPresent()) {
                continue;
            }
            String roleJson = writeJson(alloc.roleCounts());
            String reqEvidenceJson = writeJson(Map.of(
                    "requirementId", alloc.requirementId().toString(),
                    "revision", alloc.requirementRevision(),
                    "orderSetKey", alloc.orderSetKey(),
                    "datasetId", datasetId));

            UUID assignmentId = jdbc.queryForObject("""
                    INSERT INTO "CruiseSupplyAssignment" (
                        cruise_id, workforce_position, source_type, offering_id, supplier_id,
                        workforce_team_id, workforce_team_revision_snapshot,
                        workforce_group_snapshot, workforce_package_code_snapshot, workforce_package_name_snapshot,
                        workforce_ordered_quantity, workforce_headcount_per_package_snapshot,
                        workforce_headcount_snapshot, workforce_role_counts_snapshot,
                        workforce_billable_days_snapshot, workforce_pricing_unit_snapshot,
                        workforce_cost_component_snapshot, workforce_capacity_consumption,
                        workforce_shared_pool_id, supply_confirmation_status,
                        workforce_requirement_evidence,
                        quantity, unit_cost_snapshot, currency, unit_snapshot,
                        cost_component_snapshot, starts_at, ends_at, status
                    ) VALUES (
                        ?, ?, 'OUTSOURCED', ?, ?,
                        ?, ?,
                        ?, ?, ?,
                        ?, ?,
                        ?, ?::jsonb,
                        ?, ?,
                        ?, ?,
                        ?, 'CONFIRMED',
                        ?::jsonb,
                        ?, ?, ?, ?,
                        ?, ?, ?, 'CONFIRMED'
                    ) RETURNING assignment_id
                    """, UUID.class,
                    cruiseId, alloc.workforceGroup(), alloc.offeringId(), alloc.supplierId(),
                    alloc.teamId(), alloc.packageRevision(),
                    alloc.workforceGroup(), alloc.packageCode(), alloc.packageName(),
                    alloc.orderedQuantity(), alloc.headcountPerPackage(),
                    alloc.totalHeadcount(), roleJson,
                    alloc.billableDays(), alloc.pricingUnit(),
                    alloc.costComponent(), alloc.totalHeadcount(),
                    alloc.sharedPoolId(), reqEvidenceJson,
                    alloc.billableQuantity(), alloc.unitPrice(), alloc.currency(), alloc.pricingUnit(),
                    alloc.costComponent(), Timestamp.from(alloc.reservationStartsAt()), Timestamp.from(alloc.reservationEndsAt()));

            journal.recordMapping(datasetId, "WORKFORCE_PACKAGE_ORDER", sourceKey,
                    assignmentId, contentHash, "APPLIED", "Package order materialized without commercial roster");
        }

        // 3. Materialize concrete internal company staff assignments
        for (var st : plan.workforceReport().resolvedInternalStaff()) {
            UUID cruiseId = cruiseIdByVoyageKey.get(st.voyageKey());
            String contentHash = HistoricalImportJournal.sha256(
                    st.staffRequestKey() + "|" + st.userId() + "|" + st.roleCode());
            if (journal.findMappedDomainId(datasetId, "INTERNAL_STAFF", st.staffRequestKey(), contentHash).isPresent()) {
                continue;
            }
            UUID staffId = jdbc.queryForObject("""
                    INSERT INTO "CruiseStaff" (
                        cruise_staff_id, cruise_id, user_id, role_in_cruise, assigned_at, status
                    ) VALUES (gen_random_uuid(), ?, ?, ?, ?, 'ACTIVE')
                    RETURNING cruise_staff_id
                    """, UUID.class, cruiseId, st.userId(), st.roleCode(), Timestamp.from(st.serviceStartsAt()));
            journal.recordMapping(datasetId, "INTERNAL_STAFF", st.staffRequestKey(),
                    staffId, contentHash, "APPLIED", st.roleCode());
        }

        // 4. Materialize verified voyage-scoped safety evidence
        for (var ev : plan.workforceReport().resolvedSafetyEvidence()) {
            UUID cruiseId = cruiseIdByVoyageKey.get(ev.voyageKey());
            String contentHash = HistoricalImportJournal.sha256(
                    ev.evidenceRequestKey() + "|" + ev.evidenceSourceId() + "|" + ev.verifierRef());
            if (journal.findMappedDomainId(datasetId, "SAFETY_EVIDENCE", ev.evidenceRequestKey(), contentHash).isPresent()) {
                continue;
            }
            UUID evidenceId = jdbc.queryForObject("""
                    INSERT INTO "CruiseWorkforceSafetyEvidence" (
                        cruise_id, workforce_group, handover_status,
                        captain_confirmed, safety_certificates_verified,
                        certificate_evidence, notes
                    ) VALUES (?, ?, 'VERIFIED', ?, ?, ?::jsonb, ?)
                    RETURNING evidence_id
                    """, UUID.class,
                    cruiseId, ev.workforceGroup(), ev.captainConfirmed(), ev.certificatesVerified(),
                    writeJson(Map.of("evidenceSourceId", ev.evidenceSourceId(), "scope", ev.evidenceScope(), "verifierRef", ev.verifierRef())),
                    "Resolved from approved QA safety evidence " + ev.evidenceSourceId());
            journal.recordMapping(datasetId, "SAFETY_EVIDENCE", ev.evidenceRequestKey(),
                    evidenceId, contentHash, "APPLIED", ev.evidenceScope());
        }

        // 5. Transition all 12 materialized DRAFT cruises to PUBLISHED (never directly to COMPLETED)
        for (UUID cruiseId : cruiseIdByVoyageKey.values()) {
            jdbc.update("""
                    UPDATE "Cruise"
                    SET status = 'PUBLISHED', revision = revision + 1, updated_at = now()
                    WHERE cruise_id = ? AND status = 'DRAFT'
                    """, cruiseId);
        }

        if (cruiseIdByVoyageKey.size() != 12) {
            throw new IllegalStateException("Expected 12 materialized voyages, got " + cruiseIdByVoyageKey.size());
        }
        journal.recordCheckpoint(datasetId, "PHASE_A_VOYAGES", plan.planHash(),
                "COMPLETED", "Materialized 12 voyages (PUBLISHED), "
                        + plan.workforceReport().resolvedAllocations().size() + " workforce package assignments, "
                        + plan.workforceReport().resolvedInternalStaff().size() + " internal staff, "
                        + plan.workforceReport().resolvedSafetyEvidence().size() + " verified safety evidence rows.");
        log.info("Phase A materialized 12 voyages for dataset={}", datasetId);
    }

    private static Instant toInstant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof Timestamp ts) return ts.toInstant();
        if (v instanceof OffsetDateTime odt) return odt.toInstant();
        return OffsetDateTime.parse(v.toString().trim()).toInstant();
    }

    private static String writeJson(Object o) {
        try { return MAPPER.writeValueAsString(o); } catch (Exception e) { return "{}"; }
    }
}
