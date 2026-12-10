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

            // A09: Materialize voyage-specific Itinerary + CruiseStop copied from route_reference_cruise_id with historical dates
            String itinHash = HistoricalImportJournal.sha256("ITIN|" + voyageKey + "|" + routeRefCruiseId + "|" + depAt + "|" + retAt);
            if (journal.findMappedDomainId(datasetId, "ITINERARY", voyageKey, itinHash).isEmpty()) {
                var refItins = jdbc.queryForList(
                        "SELECT itinerary_id, itinerary_name, itinerary_type FROM \"Itinerary\" WHERE cruise_id=? ORDER BY created_at ASC LIMIT 1",
                        routeRefCruiseId);
                if (!refItins.isEmpty()) {
                    var ri = refItins.getFirst();
                    UUID refItinId = (UUID) ri.get("itinerary_id");
                    UUID newItinId = jdbc.queryForObject("""
                            INSERT INTO "Itinerary" (
                                itinerary_id, cruise_id, itinerary_name, start_date, end_date,
                                itinerary_type, status, created_at, updated_at
                            ) VALUES (
                                gen_random_uuid(), ?, ?, ?::date, ?::date,
                                COALESCE(?, 'ROUND_TRIP')::"Itinerary_itinerary_type", 'APPROVED', ?, ?
                            ) RETURNING itinerary_id
                            """, UUID.class, cruiseId,
                            "Historical " + voyageKey + " - " + ri.get("itinerary_name"),
                            Timestamp.from(depAt), Timestamp.from(retAt),
                            ri.get("itinerary_type"), Timestamp.from(depAt.minusSeconds(86400L * 45)), Timestamp.from(depAt.minusSeconds(86400L * 45)));
                    // Copy ItineraryDay rows first so CruiseStop has valid arrival_itinerary_day_id / departure_itinerary_day_id
                    Map<UUID, UUID> newDayIdByOld = new LinkedHashMap<>();
                    var refDays = jdbc.queryForList(
                            "SELECT itinerary_day_id, day_number, day_type, ship_time_zone_id, day_role FROM \"ItineraryDay\" WHERE itinerary_id=? ORDER BY day_number ASC",
                            refItinId);
                    for (var rd : refDays) {
                        UUID oldDayId = (UUID) rd.get("itinerary_day_id");
                        int dayNum = ((Number) rd.get("day_number")).intValue();
                        Instant dayInstant = depAt.plusSeconds(86400L * Math.max(0, dayNum - 1));
                        UUID newDayId = jdbc.queryForObject("""
                                INSERT INTO "ItineraryDay" (
                                    itinerary_day_id, itinerary_id, day_number, date, day_type, ship_time_zone_id, day_role
                                ) VALUES (gen_random_uuid(), ?, ?, ?::date, ?, ?, ?)
                                RETURNING itinerary_day_id
                                """, UUID.class, newItinId, dayNum, Timestamp.from(dayInstant),
                                rd.get("day_type"), rd.get("ship_time_zone_id"), rd.get("day_role"));
                        newDayIdByOld.put(oldDayId, newDayId);
                    }
                    var refStops = jdbc.queryForList(
                            "SELECT arrival_itinerary_day_id, departure_itinerary_day_id, port_id, destination_id, stop_order, call_type, arrival_method FROM \"CruiseStop\" WHERE itinerary_id=? ORDER BY stop_order ASC",
                            refItinId);
                    for (var rs : refStops) {
                        UUID arrDayId = newDayIdByOld.get((UUID) rs.get("arrival_itinerary_day_id"));
                        UUID depDayId = newDayIdByOld.get((UUID) rs.get("departure_itinerary_day_id"));
                        if (arrDayId == null && !newDayIdByOld.isEmpty()) arrDayId = newDayIdByOld.values().iterator().next();
                        if (depDayId == null) depDayId = arrDayId;
                        jdbc.update("""
                                INSERT INTO "CruiseStop" (
                                    cruise_stop_id, itinerary_id, arrival_itinerary_day_id, departure_itinerary_day_id,
                                    port_id, destination_id, stop_order,
                                    planned_arrival, planned_departure, call_type, arrival_method, status
                                ) VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?, COALESCE(?, 'NORMAL')::"CruiseStop_call_type", COALESCE(?, 'BERTH')::"CruiseStop_arrival_method", 'PLANNED')
                                """, newItinId, arrDayId, depDayId, rs.get("port_id"), rs.get("destination_id"), rs.get("stop_order"),
                                Timestamp.from(depAt), Timestamp.from(retAt), rs.get("call_type"), rs.get("arrival_method"));
                    }
                    journal.recordMapping(datasetId, "ITINERARY", voyageKey, newItinId, itinHash, "APPLIED", "Copied from " + refItinId);
                }
            }
        }

        // A08: Materialize 32 voyage-specific OnboardActivity sessions from distinct (voyage_key, session_key, activity_code, start_at)
        Map<String, String> voyageByPaxKey = new LinkedHashMap<>();
        Map<String, String> bookingByPax = new LinkedHashMap<>();
        for (var p : reader.readPassengers()) bookingByPax.put(String.valueOf(p.get("passenger_key")), String.valueOf(p.get("booking_key")));
        Map<String, String> voyageByBooking = new LinkedHashMap<>();
        for (var b : reader.readBookings()) voyageByBooking.put(String.valueOf(b.get("booking_key")), String.valueOf(b.get("voyage_key")));
        bookingByPax.forEach((pk, bk) -> voyageByPaxKey.put(pk, voyageByBooking.get(bk)));

        Map<String, Map<String, Object>> catalogActByCode = new LinkedHashMap<>();
        for (var ca : jdbc.queryForList("""
                SELECT onboard_activity_id, activity_code, activity_name, capacity, price, currency_code, category, location
                FROM "OnboardActivity" WHERE catalog_entry = true
                """)) {
            catalogActByCode.put(String.valueOf(ca.get("activity_code")).trim(), ca);
        }
        Set<String> seenSessions = new LinkedHashSet<>();
        for (var ac : reader.readActivities()) {
            String sessionKey = String.valueOf(ac.get("session_key")).trim();
            if (!seenSessions.add(sessionKey)) continue;
            String actCode = String.valueOf(ac.get("activity_code")).trim();
            String paxKey = String.valueOf(ac.get("passenger_key"));
            String vk = voyageByPaxKey.get(paxKey);
            UUID cruiseId = cruiseIdByVoyageKey.get(vk);
            Instant startAt = toInstant(ac.get("start_at"));
            var cat = catalogActByCode.get(actCode);
            if (cruiseId == null || cat == null) continue;
            String sHash = HistoricalImportJournal.sha256("ACTSESS|" + sessionKey + "|" + actCode + "|" + startAt);
            if (journal.findMappedDomainId(datasetId, "ACTIVITY_SESSION", sessionKey, sHash).isEmpty()) {
                UUID sessionActId = jdbc.queryForObject("""
                        INSERT INTO "OnboardActivity" (
                            onboard_activity_id, activity_code, activity_name, start_time, end_time,
                            location, capacity, price, currency_code, status,
                            cruise_id, category, catalog_entry, source_activity_id, created_at, updated_at
                        ) VALUES (
                            gen_random_uuid(), ?, ?, ?, ?,
                            ?, COALESCE(?, 40), COALESCE(?, 0), COALESCE(?, 'VND'), 'OPEN',
                            ?, ?, false, ?, ?, ?
                        ) RETURNING onboard_activity_id
                        """, UUID.class,
                        actCode + "-" + sessionKey, String.valueOf(cat.get("activity_name")),
                        Timestamp.from(startAt), Timestamp.from(startAt.plusSeconds(5400)),
                        cat.get("location"), cat.get("capacity"), cat.get("price"), cat.get("currency_code"),
                        cruiseId, cat.get("category"), cat.get("onboard_activity_id"),
                        Timestamp.from(startAt.minusSeconds(86400L * 30)), Timestamp.from(startAt.minusSeconds(86400L * 30)));
                journal.recordMapping(datasetId, "ACTIVITY_SESSION", sessionKey, sessionActId, sHash, "APPLIED", actCode);
            }
        }

        // 2. Materialize concrete workforce package assignments + CruiseCostLine snapshots (ZERO commercial roster rows)
        // FINAL-03: In authorized simulationMode, ensure dataset-owned synthetic Supplier/Contract/Pool/Offering rows exist for FK integrity
        if (plan.simulationMode()) {
            ensureSimulationWorkforceCatalogRecords(datasetId, plan.workforceReport().resolvedAllocations());
        }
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
                UUID lineKeyUuid = UUID.nameUUIDFromBytes(costKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                UUID costLineId = jdbc.queryForObject("""
                        INSERT INTO "CruiseCostLine" (
                            cost_line_id, line_key, revision, cruise_id, supply_assignment_id,
                            owner_role, category, description, unit, basis,
                            quantity, unit_cost, committed_vnd, actual_vnd, paid_vnd,
                            status, estimate_basis, evidence_ref, created_at
                        ) VALUES (
                            gen_random_uuid(), ?, 1, ?, ?,
                            'OPERATIONS_MANAGER', 'WORKFORCE', ?, ?, 'FIXED',
                            ?, ?, ?, ?, ?,
                            'APPROVED', 'CONTRACT_PACKAGE', ?, now()
                        ) RETURNING cost_line_id
                        """, UUID.class,
                        lineKeyUuid, cruiseId, assignmentId,
                        "Workforce package " + alloc.packageCode() + " (" + alloc.workforceGroup() + ")",
                        alloc.pricingUnit(),
                        alloc.billableQuantity(), alloc.unitPrice(),
                        alloc.totalCost(), alloc.totalCost(), alloc.totalCost(),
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
        UUID refDutyServiceId = jdbc.queryForObject("SELECT service_id FROM \"Service\" ORDER BY service_code LIMIT 1", UUID.class);
        UUID refDutyActivityId = jdbc.queryForObject("SELECT onboard_activity_id FROM \"OnboardActivity\" WHERE catalog_entry=true ORDER BY activity_code LIMIT 1", UUID.class);
        var refExcList = jdbc.queryForList("SELECT shore_excursion_id FROM \"ShoreExcursion\" ORDER BY excursion_code LIMIT 1", UUID.class);
        UUID refDutyExcursionId = refExcList.isEmpty() ? null : refExcList.getFirst();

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
                UUID svcId = null;
                UUID actId = null;
                UUID excId = null;
                if ("ACTIVITY".equalsIgnoreCase(duty.duty()) && refDutyActivityId != null) {
                    actId = refDutyActivityId;
                } else if ("SHORE".equalsIgnoreCase(duty.duty()) && refDutyExcursionId != null) {
                    excId = refDutyExcursionId;
                } else {
                    svcId = refDutyServiceId;
                }
                UUID dutyId = jdbc.queryForObject("""
                        INSERT INTO "CruiseStaffDuty" (
                            duty_id, cruise_staff_id, service_id, onboard_activity_id, shore_excursion_id,
                            assigned_by, assigned_at, ended_by, ended_at
                        ) VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?)
                        RETURNING duty_id
                        """, UUID.class, csId, svcId, actId, excId, assignerId,
                        Timestamp.from(duty.startsAt()), assignerId, Timestamp.from(duty.endsAt()));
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
                    writeJson(Map.of(
                            "evidenceSourceId", ev.evidenceSourceId(),
                            "scope", ev.evidenceScope(),
                            "verifierRef", ev.verifierRef(),
                            "simulationMode", plan.simulationMode(),
                            "datasetId", datasetId)),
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

    /**
     * FINAL-03: Materializes dataset-owned synthetic Supplier (CASMS_SIMULATION_ONLY), Contract, Pool, and Offering
     * records in isolated QA so simulated CruiseSupplyAssignment rows satisfy all canonical foreign keys
     * without promoting real supplier estimates or fabricating real commercial contracts.
     */
    private void ensureSimulationWorkforceCatalogRecords(
            String datasetId, List<HistoricalWorkforceResolver.ResolvedPackageAllocation> allocations) {
        UUID actorId = jdbc.queryForObject("SELECT user_id FROM \"User\" ORDER BY user_id LIMIT 1", UUID.class);
        for (var alloc : allocations) {
            jdbc.update("""
                    INSERT INTO "Supplier" (
                        supplier_id, supplier_name, supplier_type, contact_name, status, verification_status,
                        notes, created_at, updated_at
                    ) VALUES (?, ?, 'CASMS_SIMULATION_ONLY', 'SIM-QA-CONTACT', 'ACTIVE', 'VERIFIED', ?, now(), now())
                    ON CONFLICT (supplier_id) DO NOTHING
                    """, alloc.supplierId(), "SIM Workforce Supplier (" + alloc.packageCode() + ")",
                    "Dataset-owned synthetic QA supplier for " + datasetId);
            String cap = "HOUSEKEEPING".equalsIgnoreCase(alloc.workforceGroup()) ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY";
            jdbc.update("""
                    INSERT INTO "SupplierCapability" (supplier_id, capability)
                    VALUES (?, ?) ON CONFLICT DO NOTHING
                    """, alloc.supplierId(), cap);
            jdbc.update("""
                    INSERT INTO "SupplierContract" (
                        contract_id, supplier_id, contract_code, version, status,
                        valid_from, valid_to, signed_on, document_ref, terms, created_by, created_at
                    ) VALUES (?, ?, ?, 1, 'ACTIVE', DATE '2026-01-01', DATE '2026-12-31', DATE '2026-01-01', 'SIM-QA-DOC', ?, ?, now())
                    ON CONFLICT (contract_id) DO NOTHING
                    """, alloc.contractId(), alloc.supplierId(), "SIM-CON-" + alloc.contractId().toString().substring(0, 8),
                    "Dataset-owned synthetic QA scenario contract for " + datasetId, actorId);
            if (alloc.sharedPoolId() != null) {
                Integer poolCap = alloc.poolMaxConcurrentPersonnel();
                if (poolCap == null || poolCap <= 0) {
                    throw new IllegalStateException("SIM_POOL_CAPACITY_MISSING: poolId=" + alloc.sharedPoolId()
                            + ", group=" + alloc.workforceGroup());
                }
                jdbc.update("""
                        INSERT INTO "SupplierWorkforceCapacityPool" (
                            pool_id, supplier_id, pool_code, pool_name, workforce_group,
                            max_concurrent_personnel, status, revision, created_at
                        ) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 1, now())
                        ON CONFLICT (pool_id) DO UPDATE
                        SET max_concurrent_personnel = EXCLUDED.max_concurrent_personnel
                        """, alloc.sharedPoolId(), alloc.supplierId(),
                        "SIM-POOL-" + alloc.sharedPoolId().toString().substring(0, 8),
                        "Synthetic QA Pool " + alloc.workforceGroup(), alloc.workforceGroup(), poolCap);
            }
            jdbc.update("""
                    INSERT INTO "SupplierContractOffering" (
                        offering_id, contract_id, offering_code, workforce_position,
                        unit, unit_cost, currency, cost_component,
                        workforce_group, workforce_package_name, headcount_per_package,
                        role_counts, shared_pool_id, package_revision, package_status
                    ) VALUES (
                        ?, ?, ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?,
                        ?::jsonb, ?, 1, 'ACTIVE'
                    ) ON CONFLICT (offering_id) DO NOTHING
                    """, alloc.offeringId(), alloc.contractId(), alloc.packageCode(), alloc.workforceGroup(),
                    alloc.pricingUnit(), alloc.unitPrice(), alloc.currency(), alloc.costComponent(),
                    alloc.workforceGroup(), alloc.packageName(), alloc.headcountPerPackage(),
                    writeJson(alloc.roleCounts()), alloc.sharedPoolId());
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
