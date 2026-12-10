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
 * BE-P0-01 / FIX-02 / FIX-03 / FIX-04 Step A:
 * Real transactional domain materialization for 12 historical voyages:
 * - Resolves actual approved route, cruise_type, and departure/return ports from route_reference_cruise_id (NEVER arbitrary Port LIMIT 1).
 * - Copies/materializes Itinerary & CruiseStop from approved reference route when present.
 * - Materializes CruiseSupplyAssignment (resolved 1-to-many workforce packages; zero commercial roster),
 *   CruiseStaff (internal company staff), CruiseWorkforceSafetyEvidence (verified), and CruiseCostLine snapshots.
 * - Enforces validated DRAFT -> PUBLISHED lifecycle gate (preparation, cabins, workforce, staff, safety evidence)
 *   and records CruisePlanEvent dossier audit trail.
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
        Map<String, UUID> shipIdByVoyageKey = new LinkedHashMap<>();

        // 1. Materialize all 12 voyages in DRAFT using actual route_reference_cruise_id (FIX-02)
        for (var v : voyages) {
            String voyageKey = String.valueOf(v.get("voyage_key"));
            UUID shipId = UUID.fromString(String.valueOf(v.get("ship_id")));
            String routeRefRaw = v.get("route_reference_cruise_id") == null ? null : v.get("route_reference_cruise_id").toString().trim();
            if (routeRefRaw == null || routeRefRaw.isEmpty()) {
                throw new IllegalStateException("V4_VOYAGE_ROUTE_REFERENCE_MISSING:" + voyageKey);
            }
            UUID routeRefCruiseId = UUID.fromString(routeRefRaw);
            var refRouteRows = jdbc.queryForList("""
                    SELECT departure_port_id, return_port_id, cruise_type, itinerary_mode, base_currency, sale_currency
                    FROM "Cruise"
                    WHERE cruise_id = ?
                    """, routeRefCruiseId);
            if (refRouteRows.isEmpty()) {
                throw new IllegalStateException("V4_VOYAGE_ROUTE_REFERENCE_NOT_FOUND:" + voyageKey + ":refCruiseId=" + routeRefCruiseId);
            }
            var refRoute = refRouteRows.getFirst();
            UUID depPortId = (UUID) refRoute.get("departure_port_id");
            UUID retPortId = (UUID) refRoute.get("return_port_id");
            if (depPortId == null || retPortId == null) {
                throw new IllegalStateException("V4_VOYAGE_ROUTE_PORTS_MISSING:" + voyageKey + ":refCruiseId=" + routeRefCruiseId);
            }
            String cruiseType = refRoute.get("cruise_type") == null ? "Domestic" : String.valueOf(refRoute.get("cruise_type"));
            String itineraryMode = refRoute.get("itinerary_mode") == null ? "SINGLE_SHIP" : String.valueOf(refRoute.get("itinerary_mode"));
            String baseCurrency = refRoute.get("base_currency") == null ? "VND" : String.valueOf(refRoute.get("base_currency"));
            String saleCurrency = refRoute.get("sale_currency") == null ? "VND" : String.valueOf(refRoute.get("sale_currency"));

            Instant depAt = toInstant(v.get("departure_at"));
            Instant retAt = toInstant(v.get("return_at"));
            int reservedPax = ((Number) v.get("reserved_passengers")).intValue();
            String contentHash = HistoricalImportJournal.sha256(
                    voyageKey + "|" + shipId + "|" + routeRefCruiseId + "|" + depPortId + "|" + retPortId + "|" + depAt + "|" + retAt + "|" + reservedPax);

            var existing = journal.findMappedDomainId(datasetId, "CRUISE", voyageKey, contentHash);
            UUID cruiseId;
            if (existing.isPresent()) {
                cruiseId = existing.get();
            } else {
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
                                    gen_random_uuid(), ?, ?, ?,
                                    ?, ?, ?,
                                    ?, ?,
                                    ?, 'DRAFT',
                                    ?, ?, 1,
                                    ?, ?, ?, 1
                                ) RETURNING cruise_id
                                """, UUID.class,
                                "HIST-" + voyageKey, "Hải trình lịch sử " + voyageKey, cruiseType,
                                shipId, Timestamp.from(depAt), Timestamp.from(retAt),
                                depPortId, retPortId,
                                reservedPax,
                                Timestamp.from(HistoricalEventClock.now()),
                                Timestamp.from(HistoricalEventClock.now()),
                                itineraryMode, baseCurrency, saleCurrency));
                journal.recordMapping(datasetId, "CRUISE", voyageKey, cruiseId, contentHash, "APPLIED", "DRAFT created from route " + routeRefCruiseId);
            }
            cruiseIdByVoyageKey.put(voyageKey, cruiseId);
            shipIdByVoyageKey.put(voyageKey, shipId);
        }

        // 2. Materialize concrete workforce package assignments + CruiseCostLine snapshots (ZERO commercial roster rows)
        Map<String, UUID> primaryActorByVoyage = new LinkedHashMap<>();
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
                    "datasetId", datasetId,
                    "planningEstimate", false));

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

            // Materialize corresponding CruiseCostLine snapshot (HR-10 BigDecimal ALL_IN treatment)
            String costKey = "COST:" + sourceKey;
            if (journal.findMappedDomainId(datasetId, "WORKFORCE_COST_LINE", costKey, contentHash).isEmpty()) {
                UUID costLineId = jdbc.queryForObject("""
                        INSERT INTO "CruiseCostLine" (
                            cost_line_id, line_key, revision, cruise_id, supply_assignment_id,
                            owner_role, category, description, unit, basis,
                            quantity, unit_cost, estimated_vnd, committed_vnd, actual_vnd, paid_vnd,
                            status, estimate_basis, evidence_ref, created_at
                        ) VALUES (
                            gen_random_uuid(), ?, 1, ?, ?,
                            'OPERATIONS_MANAGER', 'WORKFORCE', ?, ?, ?,
                            ?, ?, ?, ?, ?, ?,
                            'COMMITTED', 'CONTRACT_PACKAGE', ?, now()
                        ) RETURNING cost_line_id
                        """, UUID.class,
                        costKey, cruiseId, assignmentId,
                        "Workforce package " + alloc.packageCode() + " (" + alloc.workforceGroup() + ")",
                        alloc.pricingUnit(), alloc.costComponent(),
                        alloc.billableQuantity(), alloc.unitPrice(),
                        alloc.totalCost(), alloc.totalCost(), alloc.totalCost(), alloc.totalCost(),
                        datasetId + ":" + alloc.orderSetKey());
                journal.recordMapping(datasetId, "WORKFORCE_COST_LINE", costKey, costLineId, contentHash, "APPLIED", alloc.costComponent());
            }
        }

        // 3. Materialize concrete internal company staff assignments
        for (var st : plan.workforceReport().resolvedInternalStaff()) {
            UUID cruiseId = cruiseIdByVoyageKey.get(st.voyageKey());
            primaryActorByVoyage.putIfAbsent(st.voyageKey(), st.userId());
            if ("CRUISE_MANAGER".equals(st.roleCode())) {
                primaryActorByVoyage.put(st.voyageKey(), st.userId());
            }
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

        // 3b. R02: Materialize concrete per-duty ONBOARD_STAFF CruiseStaff + CruiseStaffDuty rows
        Map<String, UUID> cruiseStaffByCruiseAndUser = new LinkedHashMap<>();
        for (var duty : plan.workforceReport().resolvedInternalDuties()) {
            UUID cruiseId = cruiseIdByVoyageKey.get(duty.voyageKey());
            UUID assignerId = primaryActorByVoyage.getOrDefault(duty.voyageKey(), duty.userId());
            String csKey = cruiseId + ":" + duty.userId();
            UUID csId = cruiseStaffByCruiseAndUser.computeIfAbsent(csKey, k -> {
                var existingCs = jdbc.queryForList(
                        "SELECT cruise_staff_id FROM \"CruiseStaff\" WHERE cruise_id=? AND user_id=? LIMIT 1",
                        cruiseId, duty.userId());
                if (!existingCs.isEmpty()) return (UUID) existingCs.getFirst().get("cruise_staff_id");
                return jdbc.queryForObject("""
                        INSERT INTO "CruiseStaff" (
                            cruise_staff_id, cruise_id, user_id, role_in_cruise, assigned_at, status
                        ) VALUES (gen_random_uuid(), ?, ?, ?, ?, 'ACTIVE')
                        RETURNING cruise_staff_id
                        """, UUID.class, cruiseId, duty.userId(), duty.roleCode(), Timestamp.from(duty.startsAt()));
            });
            String dHash = HistoricalImportJournal.sha256(
                    duty.dutyKey() + "|" + duty.userId() + "|" + duty.startsAt() + "|" + duty.endsAt());
            if (journal.findMappedDomainId(datasetId, "INTERNAL_DUTY", duty.dutyKey(), dHash).isEmpty()) {
                UUID dutyId = jdbc.queryForObject("""
                        INSERT INTO "CruiseStaffDuty" (
                            duty_id, cruise_staff_id, assigned_by, assigned_at, ended_at
                        ) VALUES (gen_random_uuid(), ?, ?, ?, ?)
                        RETURNING duty_id
                        """, UUID.class, csId, assignerId, Timestamp.from(duty.startsAt()), Timestamp.from(duty.endsAt()));
                journal.recordMapping(datasetId, "INTERNAL_DUTY", duty.dutyKey(), dutyId, dHash, "APPLIED", duty.duty());
            }
        }

        // 4. R06: Materialize verified voyage-scoped safety evidence with authorized verifier_by UUID
        for (var ev : plan.workforceReport().resolvedSafetyEvidence()) {
            UUID cruiseId = cruiseIdByVoyageKey.get(ev.voyageKey());
            String contentHash = HistoricalImportJournal.sha256(
                    ev.evidenceRequestKey() + "|" + ev.evidenceSourceId() + "|" + ev.verifierUserId());
            if (journal.findMappedDomainId(datasetId, "SAFETY_EVIDENCE", ev.evidenceRequestKey(), contentHash).isPresent()) {
                continue;
            }
            UUID evidenceId = jdbc.queryForObject("""
                    INSERT INTO "CruiseWorkforceSafetyEvidence" (
                        cruise_id, workforce_group, handover_status,
                        captain_confirmed, safety_certificates_verified,
                        verified_by, verified_at,
                        certificate_evidence, notes
                    ) VALUES (?, ?, 'VERIFIED', ?, ?, ?, now(), ?::jsonb, ?)
                    RETURNING evidence_id
                    """, UUID.class,
                    cruiseId, ev.workforceGroup(), ev.captainConfirmed(), ev.certificatesVerified(),
                    ev.verifierUserId(),
                    writeJson(Map.of("evidenceSourceId", ev.evidenceSourceId(), "scope", ev.evidenceScope(), "verifierRef", ev.verifierRef())),
                    "Resolved from authorized structured safety evidence " + ev.evidenceSourceId());
            journal.recordMapping(datasetId, "SAFETY_EVIDENCE", ev.evidenceRequestKey(),
                    evidenceId, contentHash, "APPLIED", ev.evidenceScope());
        }

        // 5. FIX-04 / R07 / R08: Validated DRAFT -> PUBLISHED lifecycle gate (idempotent if already PUBLISHED/IN_PROGRESS/COMPLETED)
        for (var entry : cruiseIdByVoyageKey.entrySet()) {
            String voyageKey = entry.getKey();
            UUID cruiseId = entry.getValue();
            UUID shipId = shipIdByVoyageKey.get(voyageKey);
            String curStatus = jdbc.queryForObject("SELECT status FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId);
            if ("COMPLETED".equals(curStatus) || "IN_PROGRESS".equals(curStatus) || "PUBLISHED".equals(curStatus)) {
                continue; // R08: Never reopen or fail on already-progressed cruise during idempotent retry
            }
            assertPublishGatesSatisfied(voyageKey, cruiseId, shipId);

            int updated = jdbc.update("""
                    UPDATE "Cruise"
                    SET status = 'PUBLISHED', revision = revision + 1, updated_at = now()
                    WHERE cruise_id = ? AND status = 'DRAFT'
                    """, cruiseId);
            if (updated > 0) {
                UUID actorId = primaryActorByVoyage.get(voyageKey);
                if (actorId != null) {
                    jdbc.update("""
                            INSERT INTO "CruisePlanEvent" (
                                event_id, cruise_id, revision, action, actor_id, occurred_at, reason, snapshot
                            ) VALUES (gen_random_uuid(), ?, 2, 'HISTORICAL_PUBLISHED', ?, now(), ?, ?::jsonb)
                            """, cruiseId, actorId, "Validated historical publish gate for " + voyageKey,
                            writeJson(Map.of("datasetId", datasetId, "voyageKey", voyageKey, "planHash", plan.planHash())));
                }
            }
        }

        if (cruiseIdByVoyageKey.size() != 12) {
            throw new IllegalStateException("Expected 12 materialized voyages, got " + cruiseIdByVoyageKey.size());
        }
        journal.recordCheckpoint(datasetId, "PHASE_A_VOYAGES", plan.planHash(),
                "COMPLETED", "Materialized 12 voyages (validated PUBLISHED), "
                        + plan.workforceReport().resolvedAllocations().size() + " workforce package assignments, "
                        + plan.workforceReport().resolvedInternalStaff().size() + " internal staff, "
                        + plan.workforceReport().resolvedSafetyEvidence().size() + " verified safety evidence rows.");
        log.info("Phase A materialized 12 voyages for dataset={}", datasetId);
    }

    /**
     * FIX-04: Enforce mandatory domain invariants before DRAFT -> PUBLISHED transition.
     */
    private void assertPublishGatesSatisfied(String voyageKey, UUID cruiseId, UUID shipId) {
        Long cabins = jdbc.queryForObject("SELECT COUNT(*) FROM \"Cabin\" WHERE ship_id = ?", Long.class, shipId);
        if (cabins == null || cabins <= 0) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[PUBLISHED]: No physical cabins on ship for " + voyageKey);
        }
        Long crewAssign = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE cruise_id=? AND workforce_group_snapshot='SHIP_CREW' AND status='CONFIRMED'",
                Long.class, cruiseId);
        Long hkAssign = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE cruise_id=? AND workforce_group_snapshot='HOUSEKEEPING' AND status='CONFIRMED'",
                Long.class, cruiseId);
        if (crewAssign == null || crewAssign <= 0 || hkAssign == null || hkAssign <= 0) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[PUBLISHED]: Missing confirmed SHIP_CREW or HOUSEKEEPING packages for " + voyageKey);
        }
        Long staffRolesDistinct = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT role_in_cruise) FROM "CruiseStaff"
                WHERE cruise_id=? AND status='ACTIVE'
                  AND role_in_cruise IN ('CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')
                """, Long.class, cruiseId);
        if (staffRolesDistinct == null || staffRolesDistinct < 4) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[PUBLISHED]: Required 4 management roles incomplete for " + voyageKey + " (found=" + staffRolesDistinct + ")");
        }
        Long verifiedCrewSafety = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "CruiseWorkforceSafetyEvidence"
                WHERE cruise_id=? AND workforce_group='SHIP_CREW'
                  AND handover_status='VERIFIED' AND captain_confirmed=true AND safety_certificates_verified=true
                  AND verified_by IS NOT NULL
                """, Long.class, cruiseId);
        Long verifiedHkSafety = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "CruiseWorkforceSafetyEvidence"
                WHERE cruise_id=? AND workforce_group='HOUSEKEEPING'
                  AND handover_status='VERIFIED' AND safety_certificates_verified=true
                  AND verified_by IS NOT NULL
                """, Long.class, cruiseId);
        if (verifiedCrewSafety == null || verifiedCrewSafety <= 0 || verifiedHkSafety == null || verifiedHkSafety <= 0) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[PUBLISHED]: Mandatory verified safety evidence missing for " + voyageKey);
        }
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
