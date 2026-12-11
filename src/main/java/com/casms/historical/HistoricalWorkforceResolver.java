package com.casms.historical;

import com.casms.ship.service.CruiseSupplierWorkforceService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;

/**
 * BE-P0-02, BE-P0-03, BE-P0-04: Concrete end-to-end resolver for all 8 v4_* workforce tables.
 * Produces concrete resolved domain bindings (requirements, 1-to-many workforce package orders,
 * global peak concurrent capacity sweeps across offerings & shared pools, concrete internal company
 * user assignments with overlap & separation-of-duties checks, and verified safety evidence).
 * NEVER fabricates commercial rosters, unverified suppliers, or fake safety certificates.
 */
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalWorkforceResolver {

    private static final ZoneId CONTRACT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> SHIP_CREW_ROLES = Set.of(
            "CAPTAIN", "DECK_OFFICER", "ENGINE_OFFICER", "DECK_RATING", "ENGINE_RATING", "SAFETY_STAFF");
    private static final Set<String> HOUSEKEEPING_ROLES = Set.of(
            "HOUSEKEEPING_SUPERVISOR", "HOUSEKEEPING", "LAUNDRY");

    private final JdbcTemplate jdbc;

    public record ResolvedRequirementBinding(
            String requirementKey, String voyageKey, String workforceGroup, UUID shipId,
            UUID requirementId, String requirementCode, long revision,
            int maxServicePassengers, int minCrew, int minHousekeeping,
            Map<String, Integer> minimumRoleCounts) {}

    public record ResolvedPackageAllocation(
            String orderSetKey, String voyageKey, String workforceGroup,
            UUID requirementId, long requirementRevision,
            UUID supplierId, UUID contractId, UUID offeringId, UUID teamId,
            String packageCode, String packageName, long packageRevision,
            int orderedQuantity, int headcountPerPackage, int totalHeadcount,
            Map<String, Integer> roleCounts,
            UUID sharedPoolId, Integer poolMaxConcurrentPersonnel,
            Instant reservationStartsAt, Instant reservationEndsAt,
            int billableDays, int billableQuantity,
            String pricingUnit, BigDecimal unitPrice, String currency,
            String costComponent, BigDecimal totalCost) {}

    public record ResolvedSafetyEvidenceBinding(
            String evidenceRequestKey, String handoverRequestKey, String orderSetKey,
            String voyageKey, String workforceGroup,
            String evidenceSourceId, String evidenceScope, boolean captainConfirmed,
            boolean certificatesVerified, UUID verifierUserId, String verifierRef) {}

    public record ResolvedInternalStaffBinding(
            String staffRequestKey, String voyageKey, String functionHint,
            UUID userId, String roleCode, Instant serviceStartsAt, Instant serviceEndsAt) {}

    public record ResolvedInternalDutyBinding(
            String dutyKey, String voyageKey, String duty,
            Instant startsAt, Instant endsAt, UUID userId, String roleCode, int workloadCount) {}

    public record WorkforceResolutionReport(
            int totalRequirementRows,
            List<ResolvedRequirementBinding> resolvedRequirements,
            int totalOrderSetRows,
            List<ResolvedPackageAllocation> resolvedAllocations,
            int totalSafetyRows,
            List<ResolvedSafetyEvidenceBinding> resolvedSafetyEvidence,
            int totalInternalStaffRows,
            List<ResolvedInternalStaffBinding> resolvedInternalStaff,
            List<ResolvedInternalDutyBinding> resolvedInternalDuties,
            List<String> blockers) {
        public boolean ready() {
            return blockers.isEmpty();
        }
    }

    public WorkforceResolutionReport resolveAllWorkforceChains(
            String datasetId,
            boolean simulationMode,
            List<Map<String, Object>> voyages,
            List<Map<String, Object>> requirements,
            List<Map<String, Object>> offerings,
            List<Map<String, Object>> pools,
            List<Map<String, Object>> orders,
            List<Map<String, Object>> costSnapshots,
            List<Map<String, Object>> handovers,
            List<Map<String, Object>> safetyRows,
            List<Map<String, Object>> internalStaffRows,
            List<Map<String, Object>> internalDutyCandidates) {

        List<String> blockers = new ArrayList<>();
        Map<String, Map<String, Object>> voyageByKey = new LinkedHashMap<>();
        for (var v : voyages) voyageByKey.put(str(v.get("voyage_key")), v);

        Map<String, Map<String, Object>> reqRowByKey = new LinkedHashMap<>();
        for (var r : requirements) reqRowByKey.put(str(r.get("requirement_key")), r);

        Map<String, Map<String, Object>> offRowByKey = new LinkedHashMap<>();
        for (var o : offerings) offRowByKey.put(str(o.get("offering_request_key")), o);

        Map<String, Map<String, Object>> poolByOffKey = new LinkedHashMap<>();
        for (var p : pools) poolByOffKey.put(str(p.get("offering_request_key")), p);

        Map<String, Map<String, Object>> orderByKey = new LinkedHashMap<>();
        for (var ord : orders) orderByKey.put(str(ord.get("order_set_key")), ord);

        Map<String, Map<String, Object>> costByOrderKey = new LinkedHashMap<>();
        for (var cs : costSnapshots) costByOrderKey.put(str(cs.get("order_set_key")), cs);

        Map<String, Map<String, Object>> handoverByKey = new LinkedHashMap<>();
        Map<String, Map<String, Object>> handoverByOrderKey = new LinkedHashMap<>();
        for (var h : handovers) {
            handoverByKey.put(str(h.get("handover_request_key")), h);
            handoverByOrderKey.put(str(h.get("order_set_key")), h);
        }

        // 1. BE-P0-04: Concrete Approved Requirement Resolution + Physical Vessel Capacity Check
        List<ResolvedRequirementBinding> resolvedReqs = new ArrayList<>();
        Map<String, ResolvedRequirementBinding> resolvedReqByKey = new LinkedHashMap<>();

        for (var r : requirements) {
            String reqKey = str(r.get("requirement_key"));
            String voyageKey = str(r.get("voyage_key"));
            String group = strOr(r.get("workforce_group"), "SHIP_CREW");
            String shipIdStr = str(r.get("ship_id"));
            Integer requestedPax = intVal(r.get("requested_passengers"));
            Integer requestedCabins = intVal(r.get("requested_cabins"));
            LocalDate requiredAsOf = parseDate(r.get("required_as_of"));

            if (shipIdStr == null || requestedPax == null || requestedCabins == null || requiredAsOf == null) {
                blockers.add("V4_REQ_INCOMPLETE:" + reqKey);
                continue;
            }
            UUID shipId = UUID.fromString(shipIdStr);
            var shipRows = jdbc.queryForList("""
                    SELECT s.ship_id, s.ship_type_id, s.total_capacity,
                           (SELECT COUNT(*) FROM "Cabin" c WHERE c.ship_id=s.ship_id) AS physical_cabins
                    FROM "Ship" s
                    WHERE s.ship_id=? AND s.archived_at IS NULL
                    """, shipId);
            if (shipRows.isEmpty()) {
                blockers.add("V4_SHIP_NOT_FOUND:" + reqKey + ":shipId=" + shipId);
                continue;
            }
            var ship = shipRows.getFirst();
            UUID shipTypeId = (UUID) ship.get("ship_type_id");
            int physicalCap = ship.get("total_capacity") == null ? 0 : ((Number) ship.get("total_capacity")).intValue();
            int physicalCabins = ((Number) ship.get("physical_cabins")).intValue();
            // HR-02: Never treat missing or zero physical capacity/cabins as unlimited
            if (physicalCap <= 0) {
                blockers.add("V4_VESSEL_PHYSICAL_CAPACITY_MISSING:" + voyageKey + ":shipId=" + shipId);
            } else if (requestedPax > physicalCap) {
                blockers.add("V4_VESSEL_PASSENGER_CAPACITY_EXCEEDED:" + voyageKey
                        + ":requested=" + requestedPax + ",vesselMax=" + physicalCap);
            }
            if (physicalCabins <= 0) {
                blockers.add("V4_VESSEL_PHYSICAL_CABINS_MISSING:" + voyageKey + ":shipId=" + shipId);
            } else if (requestedCabins > physicalCabins) {
                blockers.add("V4_VESSEL_CABIN_CAPACITY_EXCEEDED:" + voyageKey
                        + ":requested=" + requestedCabins + ",vesselCabins=" + physicalCabins);
            }

            // HR-02: Resolve actual route traffic scope (never hardcode DOMESTIC)
            String scope = resolveVoyageTrafficScope(voyageByKey.get(voyageKey));
            Instant requiredAsOfTs = parseInstant(r.get("required_as_of"));
            java.sql.Timestamp asOfSqlTs = requiredAsOfTs != null
                    ? java.sql.Timestamp.from(requiredAsOfTs)
                    : java.sql.Timestamp.from(requiredAsOf.plusDays(1).atStartOfDay(CONTRACT_ZONE).toInstant());

            // HR-03 / A10 / BE-WF-05: Support both effective ACTIVE configs and historical APPROVED configs
            var reqCandidates = jdbc.queryForList("""
                    SELECT requirement_id, requirement_code, revision, ship_id, ship_type_id, traffic_scope,
                           max_service_passengers, min_crew, min_housekeeping,
                           minimum_role_counts::text AS min_roles_json
                    FROM "ShipWorkforceRequirement"
                    WHERE status IN ('ACTIVE', 'APPROVED')
                      AND CASE WHEN status='ACTIVE' THEN activated_by IS NOT NULL AND activated_at IS NOT NULL AND activated_at <= ?
                               ELSE approved_at IS NOT NULL AND approved_at <= ? END
                      AND effective_from <= ?
                      AND (effective_to IS NULL OR effective_to > ?)
                      AND (traffic_scope='ALL' OR traffic_scope=?)
                      AND (ship_id=? OR (ship_id IS NULL AND ship_type_id=?))
                      AND max_service_passengers >= ?
                    ORDER BY (ship_id IS NOT NULL) DESC, (traffic_scope=?) DESC, max_service_passengers ASC, requirement_code ASC
                    """, asOfSqlTs, asOfSqlTs, java.sql.Date.valueOf(requiredAsOf), java.sql.Date.valueOf(requiredAsOf),
                    scope, shipId, shipTypeId, requestedPax, scope);
            if (reqCandidates.isEmpty() && simulationMode) {
                // FINAL-03: Resolve simulated requirement from casms_workforce_input.voyage_requirement_candidate
                var simReqRows = jdbc.queryForList("""
                        SELECT tier, estimated_headcount, estimated_role_counts::text AS role_json,
                               requested_passengers, requested_cabins
                        FROM casms_workforce_input.voyage_requirement_candidate
                        WHERE requirement_key = ? AND tier IS NOT NULL
                        """, reqKey);
                if (!simReqRows.isEmpty()) {
                    var sr = simReqRows.getFirst();
                    String tier = String.valueOf(sr.get("tier"));
                    int estHc = ((Number) sr.get("estimated_headcount")).intValue();
                    Map<String, Integer> estRoles = parseRoleCounts(String.valueOf(sr.get("role_json")));
                    UUID simReqId = UUID.nameUUIDFromBytes(("SIM-REQ:" + datasetId + ":" + reqKey).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    ResolvedRequirementBinding binding = new ResolvedRequirementBinding(
                            reqKey, voyageKey, group, shipId,
                            simReqId, "SIM-TIER-" + tier, 1L,
                            requestedPax,
                            "SHIP_CREW".equalsIgnoreCase(group) ? estHc : 0,
                            "HOUSEKEEPING".equalsIgnoreCase(group) ? estHc : 0,
                            estRoles);
                    resolvedReqs.add(binding);
                    resolvedReqByKey.put(reqKey, binding);
                    continue;
                }
            }
            if (reqCandidates.isEmpty()) {
                blockers.add("V4_APPROVED_REQUIREMENT_MISSING:" + reqKey
                        + ":pax=" + requestedPax + ":cabins=" + requestedCabins + ":asOf=" + requiredAsOf);
                continue;
            }
            // Reject ambiguous ties at the tightest capacity tier
            var first = reqCandidates.getFirst();
            int bestCap = ((Number) first.get("max_service_passengers")).intValue();
            boolean bestShipSpecific = first.get("ship_id") != null;
            long tiedCount = reqCandidates.stream()
                    .filter(c -> ((Number) c.get("max_service_passengers")).intValue() == bestCap
                            && (c.get("ship_id") != null) == bestShipSpecific)
                    .count();
            if (tiedCount > 1) {
                blockers.add("V4_APPROVED_REQUIREMENT_AMBIGUOUS:" + reqKey + ":matches=" + tiedCount);
                continue;
            }
            ResolvedRequirementBinding binding = new ResolvedRequirementBinding(
                    reqKey, voyageKey, group, shipId,
                    (UUID) first.get("requirement_id"),
                    String.valueOf(first.get("requirement_code")),
                    ((Number) first.get("revision")).longValue(),
                    bestCap,
                    ((Number) first.get("min_crew")).intValue(),
                    ((Number) first.get("min_housekeeping")).intValue(),
                    parseRoleCounts(String.valueOf(first.get("min_roles_json"))));
            resolvedReqs.add(binding);
            resolvedReqByKey.put(reqKey, binding);
        }

        // 2. BE-P0-03: Concrete 1-to-Many Workforce Package Order Resolution + Global Peak Capacity Sweep
        List<ResolvedPackageAllocation> resolvedAllocations = new ArrayList<>();
        Map<UUID, List<Object[]>> offeringPeakIntervals = new LinkedHashMap<>();
        Map<UUID, List<Object[]>> poolPkgIntervals = new LinkedHashMap<>();
        Map<UUID, List<Object[]>> poolPersIntervals = new LinkedHashMap<>();

        for (var ord : orders) {
            String orderSetKey = str(ord.get("order_set_key"));
            String offReqKey = str(ord.get("offering_request_key"));
            var offRow = offRowByKey.get(offReqKey);
            if (offRow == null) {
                blockers.add("V4_ORDER_MISSING_OFFERING_REQUEST:" + orderSetKey);
                continue;
            }
            String reqKey = str(offRow.get("requirement_key"));
            var reqRow = reqRowByKey.get(reqKey);
            var resolvedReq = resolvedReqByKey.get(reqKey);
            var poolRow = poolByOffKey.get(offReqKey);
            var costRow = costByOrderKey.get(orderSetKey);
            if (reqRow == null || poolRow == null || costRow == null) {
                blockers.add("V4_ORDER_CHAIN_INCOMPLETE:" + orderSetKey);
                continue;
            }
            String voyageKey = str(reqRow.get("voyage_key"));
            String group = strOr(reqRow.get("workforce_group"), "SHIP_CREW");
            int reqPax = intVal(reqRow.get("requested_passengers"));
            int reqCabins = intVal(reqRow.get("requested_cabins"));
            Instant svcStart = parseInstant(offRow.get("service_starts_at"));
            Instant svcEnd = parseInstant(offRow.get("service_ends_at"));
            Instant resStart = parseInstant(poolRow.get("reservation_starts_at"));
            Instant resEnd = parseInstant(poolRow.get("reservation_ends_at"));
            LocalDate startDate = svcStart.atZone(CONTRACT_ZONE).toLocalDate();
            LocalDate endDate = svcEnd.minusNanos(1000).atZone(CONTRACT_ZONE).toLocalDate();
            int chargeableDays = CruiseSupplierWorkforceService.computeChargeableDays(
                    svcStart.atOffset(ZoneOffset.UTC), svcEnd.atOffset(ZoneOffset.UTC));
            String cap = "HOUSEKEEPING".equalsIgnoreCase(group) ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY";
            int targetHeadcount = resolvedReq != null
                    ? ("HOUSEKEEPING".equalsIgnoreCase(group) ? resolvedReq.minHousekeeping() : resolvedReq.minCrew())
                    : 0;

            var eligiblePackages = jdbc.queryForList("""
                    SELECT o.offering_id, o.offering_code, COALESCE(o.workforce_package_name, t.team_name, o.offering_code) AS pkg_name,
                           COALESCE(o.headcount_per_package, t.planned_headcount, 1) AS hc_per_pkg,
                           COALESCE(o.role_counts::text, t.role_counts::text) AS role_counts_json,
                           COALESCE(o.shared_pool_id, t.shared_pool_id) AS shared_pool_id,
                           o.max_quantity, COALESCE(o.unit, t.pricing_unit) AS pricing_unit,
                           o.unit_cost, o.currency, COALESCE(o.cost_component, t.cost_component, 'ALL_IN') AS cost_component,
                           o.package_revision, t.team_id, k.contract_id, k.supplier_id,
                           t.max_passengers, t.max_cabins, t.min_trip_days, t.max_trip_days
                    FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                    JOIN "Supplier" s ON s.supplier_id=k.supplier_id
                    LEFT JOIN "SupplierWorkforceTeam" t ON t.offering_id=o.offering_id
                    WHERE o.workforce_position IS NOT NULL
                      AND NOT (
                          upper(coalesce(o.workforce_position, '')) = 'CAPTAIN'
                          OR (COALESCE(o.headcount_per_package, 1) = 1
                              AND COALESCE(o.role_counts, '{}'::jsonb) = '{"CAPTAIN":1}'::jsonb)
                      )
                      AND o.retired_at IS NULL
                      AND COALESCE(o.package_status, 'DRAFT') = 'ACTIVE'
                      AND (t.team_id IS NULL OR t.status = 'ACTIVE')
                      AND k.status = 'ACTIVE'
                      AND k.valid_from <= ? AND k.valid_to >= ?
                      AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED'
                      AND COALESCE(s.supplier_type,'') NOT IN ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
                      AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability=?)
                      AND (o.ship_id IS NULL OR o.ship_id = ?::uuid)
                      AND (t.max_passengers IS NULL OR t.max_passengers >= ?)
                      AND (t.max_cabins IS NULL OR t.max_cabins >= ?)
                      AND (t.min_trip_days IS NULL OR t.min_trip_days <= ?)
                      AND (t.max_trip_days IS NULL OR t.max_trip_days >= ?)
                    ORDER BY COALESCE(o.headcount_per_package, t.planned_headcount, 1) DESC, o.unit_cost ASC, o.offering_id ASC
                    """, java.sql.Date.valueOf(startDate), java.sql.Date.valueOf(endDate),
                    cap, str(reqRow.get("ship_id")), reqPax, reqCabins, chargeableDays, chargeableDays);

            if (eligiblePackages.isEmpty() && simulationMode) {
                // FINAL-03 / HF-12: Resolve simulated packages from canonical_package_candidate overlay view (excludes standalone Captain PERSON rows)
                var simPkgs = jdbc.queryForList("""
                        SELECT pc.package_code, pc.supplier_reference, pc.workforce_group, pc.package_kind,
                               pc.headcount AS hc_per_pkg, pc.role_counts::text AS role_counts_json,
                               pc.pricing_unit, pc.reference_unit_cost_vnd AS unit_cost,
                               pc.pool_code, pl.estimated_max_personnel
                        FROM casms_workforce_input.canonical_package_candidate pc
                        JOIN casms_workforce_input.pool_candidate pl ON pl.pool_code = pc.pool_code
                        WHERE pc.workforce_group = ?
                          AND pc.max_passengers >= ? AND pc.max_cabins >= ?
                          AND pc.min_days <= ? AND pc.max_days >= ?
                        ORDER BY pc.headcount DESC, pc.reference_unit_cost_vnd ASC, pc.package_code ASC
                        """, group, reqPax, reqCabins, chargeableDays, chargeableDays);
                List<Map<String, Object>> converted = new ArrayList<>();
                for (var sp : simPkgs) {
                    String supRef = String.valueOf(sp.get("supplier_reference"));
                    String pkgCode = String.valueOf(sp.get("package_code"));
                    String poolCode = String.valueOf(sp.get("pool_code"));
                    UUID simSupId = UUID.nameUUIDFromBytes(("SIM-SUP:" + datasetId + ":" + supRef).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    UUID simConId = UUID.nameUUIDFromBytes(("SIM-CON:" + datasetId + ":" + supRef).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    UUID simPoolId = UUID.nameUUIDFromBytes(("SIM-POOL:" + datasetId + ":" + poolCode).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    UUID simOffId = UUID.nameUUIDFromBytes(("SIM-OFF:" + datasetId + ":" + pkgCode).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("offering_id", simOffId);
                    m.put("offering_code", pkgCode);
                    m.put("pkg_name", "SIM " + pkgCode + " (" + supRef + ")");
                    m.put("hc_per_pkg", sp.get("hc_per_pkg"));
                    m.put("role_counts_json", sp.get("role_counts_json"));
                    m.put("shared_pool_id", simPoolId);
                    m.put("pool_max_personnel", sp.get("estimated_max_personnel"));
                    m.put("max_quantity", sp.get("estimated_max_personnel"));
                    m.put("pricing_unit", sp.get("pricing_unit"));
                    m.put("unit_cost", new BigDecimal(String.valueOf(sp.get("unit_cost"))));
                    m.put("currency", "VND");
                    m.put("cost_component", "ALL_IN");
                    m.put("package_revision", 1L);
                    m.put("team_id", null);
                    m.put("contract_id", simConId);
                    m.put("supplier_id", simSupId);
                    converted.add(m);
                }
                eligiblePackages = converted;
            }
            if (eligiblePackages.isEmpty()) {
                blockers.add("V4_ACTIVE_VERIFIED_PACKAGE_MISSING:" + offReqKey
                        + ":group=" + group + ":pax=" + reqPax + ":cabins=" + reqCabins
                        + ":window=" + startDate + ".." + endDate);
                continue;
            }
            if (resolvedReq == null) {
                continue; // Cannot allocate concrete package quantities without an approved requirement
            }

            // HR-05: Deterministic role-aware 1-to-many allocation (main team + supplementary role packages)
            Set<String> groupRoleUniverse = "HOUSEKEEPING".equalsIgnoreCase(group) ? HOUSEKEEPING_ROLES : SHIP_CREW_ROLES;
            Map<String, Integer> requiredRoles = new LinkedHashMap<>();
            resolvedReq.minimumRoleCounts().forEach((role, count) -> {
                if (count != null && count > 0 && groupRoleUniverse.contains(role)) {
                    requiredRoles.put(role, count);
                }
            });
            Map<String, Integer> assignedRoles = new LinkedHashMap<>();
            Map<String, Integer> roleDeficits = new LinkedHashMap<>(requiredRoles);
            int remainingHc = targetHeadcount;
            int assignedCaptains = 0;

            // Track selected package quantities by offeringId to avoid duplicate allocation rows
            Map<UUID, Integer> selectedQtyByOffering = new LinkedHashMap<>();
            Map<UUID, Map<String, Object>> pkgByOffering = new LinkedHashMap<>();
            Map<UUID, Map<String, Integer>> rolesByOffering = new LinkedHashMap<>();
            for (var pkg : eligiblePackages) {
                UUID oid = (UUID) pkg.get("offering_id");
                pkgByOffering.put(oid, pkg);
                rolesByOffering.put(oid, parseRoleCounts(pkg.get("role_counts_json") == null ? null : String.valueOf(pkg.get("role_counts_json"))));
            }

            // Phase 1 & 2: Iteratively choose deterministic package reducing role deficits (or remaining headcount) without duplicating CAPTAIN
            int maxIterations = Math.max(10, targetHeadcount + 10);
            for (int iter = 0; iter < maxIterations; iter++) {
                boolean hasRoleDeficit = roleDeficits.values().stream().anyMatch(v -> v > 0);
                if (!hasRoleDeficit && remainingHc <= 0) break;

                Map<String, Object> bestPkg = null;
                int bestRoleGain = -1;
                int bestHcGain = -1;
                BigDecimal bestUnitCost = null;

                for (var pkg : eligiblePackages) {
                    UUID oid = (UUID) pkg.get("offering_id");
                    Map<String, Integer> pRoles = rolesByOffering.getOrDefault(oid, Map.of());
                    int pkgCaptains = pRoles.getOrDefault("CAPTAIN", 0);
                    if ("SHIP_CREW".equalsIgnoreCase(group) && pkgCaptains > 0 && assignedCaptains + pkgCaptains > 1) {
                        continue; // Never purchase a second CAPTAIN
                    }
                    Integer maxQty = pkg.get("max_quantity") == null ? null : ((Number) pkg.get("max_quantity")).intValue();
                    int alreadyQty = selectedQtyByOffering.getOrDefault(oid, 0);
                    int hcPerPkg = ((Number) pkg.get("hc_per_pkg")).intValue();
                    String pu = String.valueOf(pkg.get("pricing_unit")).trim().toUpperCase(Locale.ROOT);
                    int nextQuota = CruiseSupplierWorkforceService.computeQuotaConsumption(pu, alreadyQty + 1, hcPerPkg);
                    if (maxQty != null && nextQuota > maxQty) {
                        continue;
                    }
                    int roleGain = 0;
                    for (var e : pRoles.entrySet()) {
                        int def = roleDeficits.getOrDefault(e.getKey(), 0);
                        if (def > 0) roleGain += Math.min(def, e.getValue());
                    }
                    if (hasRoleDeficit && roleGain <= 0) {
                        continue; // Must cover an actual role deficit first
                    }
                    int hcGain = Math.min(Math.max(0, remainingHc), hcPerPkg);
                    BigDecimal uCost = (BigDecimal) pkg.get("unit_cost");
                    if (bestPkg == null
                            || roleGain > bestRoleGain
                            || (roleGain == bestRoleGain && hcGain > bestHcGain)
                            || (roleGain == bestRoleGain && hcGain == bestHcGain && uCost.compareTo(bestUnitCost) < 0)) {
                        bestPkg = pkg;
                        bestRoleGain = roleGain;
                        bestHcGain = hcGain;
                        bestUnitCost = uCost;
                    }
                }
                if (bestPkg == null) break;

                UUID chosenId = (UUID) bestPkg.get("offering_id");
                Map<String, Integer> chosenRoles = rolesByOffering.getOrDefault(chosenId, Map.of());
                int hcPerPkg = ((Number) bestPkg.get("hc_per_pkg")).intValue();
                selectedQtyByOffering.merge(chosenId, 1, Integer::sum);
                assignedCaptains += chosenRoles.getOrDefault("CAPTAIN", 0);
                remainingHc -= hcPerPkg;
                for (var e : chosenRoles.entrySet()) {
                    assignedRoles.merge(e.getKey(), e.getValue(), Integer::sum);
                    if (roleDeficits.containsKey(e.getKey())) {
                        roleDeficits.put(e.getKey(), Math.max(0, roleDeficits.get(e.getKey()) - e.getValue()));
                    }
                }
            }

            // Emit concrete allocations and record capacity intervals
            for (var sel : selectedQtyByOffering.entrySet()) {
                UUID offeringId = sel.getKey();
                int qty = sel.getValue();
                var pkg = pkgByOffering.get(offeringId);
                int hcPerPkg = ((Number) pkg.get("hc_per_pkg")).intValue();
                Map<String, Integer> roles = rolesByOffering.getOrDefault(offeringId, Map.of());
                String pricingUnit = String.valueOf(pkg.get("pricing_unit")).trim().toUpperCase(Locale.ROOT);
                int billableQty = CruiseSupplierWorkforceService.computeBillableQuantity(pricingUnit, qty, hcPerPkg, chargeableDays);
                BigDecimal unitPrice = (BigDecimal) pkg.get("unit_cost");
                BigDecimal totalCost = unitPrice.multiply(BigDecimal.valueOf(billableQty));
                UUID sharedPoolId = (UUID) pkg.get("shared_pool_id");
                Integer poolMaxPers = pkg.get("pool_max_personnel") == null
                        ? null : ((Number) pkg.get("pool_max_personnel")).intValue();
                if (poolMaxPers == null && sharedPoolId != null) {
                    var poolCapRows = jdbc.queryForList(
                            "SELECT max_concurrent_personnel FROM \"SupplierWorkforceCapacityPool\" WHERE pool_id=?",
                            sharedPoolId);
                    if (!poolCapRows.isEmpty() && poolCapRows.getFirst().get("max_concurrent_personnel") != null) {
                        poolMaxPers = ((Number) poolCapRows.getFirst().get("max_concurrent_personnel")).intValue();
                    }
                }

                ResolvedPackageAllocation alloc = new ResolvedPackageAllocation(
                        orderSetKey, voyageKey, group,
                        resolvedReq.requirementId(), resolvedReq.revision(),
                        (UUID) pkg.get("supplier_id"), (UUID) pkg.get("contract_id"),
                        offeringId, (UUID) pkg.get("team_id"),
                        String.valueOf(pkg.get("offering_code")), String.valueOf(pkg.get("pkg_name")),
                        ((Number) pkg.get("package_revision")).longValue(),
                        qty, hcPerPkg, qty * hcPerPkg, roles, sharedPoolId, poolMaxPers,
                        resStart, resEnd, chargeableDays, billableQty,
                        pricingUnit, unitPrice, String.valueOf(pkg.get("currency")).trim(),
                        String.valueOf(pkg.get("cost_component")), totalCost);
                resolvedAllocations.add(alloc);

                int quotaConsumed = CruiseSupplierWorkforceService.computeQuotaConsumption(pricingUnit, qty, hcPerPkg);
                offeringPeakIntervals.computeIfAbsent(offeringId, k -> new ArrayList<>())
                        .add(new Object[]{resStart, resEnd, quotaConsumed});
                if (sharedPoolId != null) {
                    poolPkgIntervals.computeIfAbsent(sharedPoolId, k -> new ArrayList<>())
                            .add(new Object[]{resStart, resEnd, qty});
                    poolPersIntervals.computeIfAbsent(sharedPoolId, k -> new ArrayList<>())
                            .add(new Object[]{resStart, resEnd, qty * hcPerPkg});
                }
            }

            // Phase 3: Recheck EVERY required role, total headcount, and captain uniqueness
            for (var reqRole : requiredRoles.entrySet()) {
                int assigned = assignedRoles.getOrDefault(reqRole.getKey(), 0);
                if (assigned < reqRole.getValue()) {
                    blockers.add("V4_WORKFORCE_ROLE_DEFICIT:" + orderSetKey + ":" + reqRole.getKey()
                            + ":required=" + reqRole.getValue() + ",assigned=" + assigned);
                }
            }
            if (remainingHc > 0) {
                blockers.add("V4_WORKFORCE_HEADCOUNT_UNSATISFIED:" + orderSetKey + ":shortfall=" + remainingHc);
            }
            if ("SHIP_CREW".equalsIgnoreCase(group) && assignedCaptains != 1) {
                blockers.add("V4_WORKFORCE_CAPTAIN_COVERAGE_INVALID:" + orderSetKey + ":captains=" + assignedCaptains);
            }
        }

        // HR-06: Global Peak Concurrent Capacity Sweep across ALL 12 voyages + preexisting non-fixture assignments
        // Excludes current datasetId journal rows to avoid double counting during idempotency retry
        Map<UUID, Integer> simPoolMaxPersonnel = new LinkedHashMap<>();
        if (simulationMode) {
            for (var pl : jdbc.queryForList("SELECT pool_code, estimated_max_personnel FROM casms_workforce_input.pool_candidate")) {
                UUID pid = UUID.nameUUIDFromBytes(("SIM-POOL:" + datasetId + ":" + pl.get("pool_code")).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                simPoolMaxPersonnel.put(pid, ((Number) pl.get("estimated_max_personnel")).intValue());
            }
        }
        boolean journalExists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema='casms_history_input' AND table_name='import_journal')",
                Boolean.class));
        for (var entry : offeringPeakIntervals.entrySet()) {
            UUID offeringId = entry.getKey();
            var maxRows = jdbc.queryForList(
                    "SELECT max_quantity FROM \"SupplierContractOffering\" WHERE offering_id=?", offeringId);
            Integer maxQty = maxRows.isEmpty() || maxRows.getFirst().get("max_quantity") == null
                    ? null : ((Number) maxRows.getFirst().get("max_quantity")).intValue();
            if (maxQty != null) {
                List<Object[]> combined = new ArrayList<>(entry.getValue());
                var preexisting = journalExists
                        ? jdbc.queryForList("""
                                SELECT a.starts_at, a.ends_at,
                                       CASE WHEN UPPER(COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot, '')) IN ('TEAM_TRIP','TEAM_DAY')
                                            THEN COALESCE(a.workforce_ordered_quantity, 1)
                                            ELSE COALESCE(a.workforce_capacity_consumption, a.workforce_headcount_snapshot, 1) END AS c
                                FROM "CruiseSupplyAssignment" a
                                WHERE a.offering_id=? AND a.status<>'CANCELLED'
                                  AND COALESCE((a.workforce_requirement_evidence->>'planningEstimate')::boolean, false) = false
                                  AND a.assignment_id NOT IN (
                                      SELECT domain_id FROM casms_history_input.import_journal
                                      WHERE dataset_id=? AND entity_type='WORKFORCE_PACKAGE_ORDER'
                                  )
                                """, offeringId, datasetId)
                        : jdbc.queryForList("""
                                SELECT a.starts_at, a.ends_at,
                                       CASE WHEN UPPER(COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot, '')) IN ('TEAM_TRIP','TEAM_DAY')
                                            THEN COALESCE(a.workforce_ordered_quantity, 1)
                                            ELSE COALESCE(a.workforce_capacity_consumption, a.workforce_headcount_snapshot, 1) END AS c
                                FROM "CruiseSupplyAssignment" a
                                WHERE a.offering_id=? AND a.status<>'CANCELLED'
                                  AND COALESCE((a.workforce_requirement_evidence->>'planningEstimate')::boolean, false) = false
                                """, offeringId);
                for (var p : preexisting) {
                    combined.add(new Object[]{parseInstant(p.get("starts_at")), parseInstant(p.get("ends_at")), ((Number) p.get("c")).intValue()});
                }
                int peak = CruiseSupplierWorkforceService.computePeakConcurrentUsage(null, combined);
                if (peak > maxQty) {
                    blockers.add("V4_OFFERING_PEAK_CAPACITY_EXCEEDED:offeringId=" + offeringId + ":peak=" + peak + ",max=" + maxQty);
                }
            }
        }
        for (var entry : poolPkgIntervals.entrySet()) {
            UUID poolId = entry.getKey();
            if (simulationMode && simPoolMaxPersonnel.containsKey(poolId)) {
                int maxPers = simPoolMaxPersonnel.get(poolId);
                int peakPers = CruiseSupplierWorkforceService.computePeakConcurrentUsage(null, poolPersIntervals.getOrDefault(poolId, List.of()));
                if (peakPers > maxPers) {
                    blockers.add("V4_SIM_POOL_PERSONNEL_EXCEEDED:" + poolId + ":peak=" + peakPers + ",max=" + maxPers);
                }
                continue;
            }
            var poolMeta = jdbc.queryForList(
                    "SELECT max_concurrent_packages, max_concurrent_personnel, status FROM \"SupplierWorkforceCapacityPool\" WHERE pool_id=?",
                    poolId);
            if (poolMeta.isEmpty() || !"ACTIVE".equals(poolMeta.getFirst().get("status"))) {
                blockers.add("V4_SHARED_POOL_INACTIVE:" + poolId);
                continue;
            }
            List<Object[]> combinedPkg = new ArrayList<>(entry.getValue());
            List<Object[]> combinedPers = new ArrayList<>(poolPersIntervals.getOrDefault(poolId, List.of()));
            var preexistingPool = journalExists
                    ? jdbc.queryForList("""
                            SELECT a.starts_at, a.ends_at,
                                   COALESCE(a.workforce_ordered_quantity, 1) AS qty,
                                   COALESCE(a.workforce_capacity_consumption, a.workforce_headcount_snapshot, 1) AS pers
                            FROM "CruiseSupplyAssignment" a
                            WHERE a.workforce_shared_pool_id=? AND a.status<>'CANCELLED'
                              AND COALESCE((a.workforce_requirement_evidence->>'planningEstimate')::boolean, false) = false
                              AND a.assignment_id NOT IN (
                                  SELECT domain_id FROM casms_history_input.import_journal
                                  WHERE dataset_id=? AND entity_type='WORKFORCE_PACKAGE_ORDER'
                              )
                            """, poolId, datasetId)
                    : jdbc.queryForList("""
                            SELECT a.starts_at, a.ends_at,
                                   COALESCE(a.workforce_ordered_quantity, 1) AS qty,
                                   COALESCE(a.workforce_capacity_consumption, a.workforce_headcount_snapshot, 1) AS pers
                            FROM "CruiseSupplyAssignment" a
                            WHERE a.workforce_shared_pool_id=? AND a.status<>'CANCELLED'
                              AND COALESCE((a.workforce_requirement_evidence->>'planningEstimate')::boolean, false) = false
                            """, poolId);
            for (var p : preexistingPool) {
                Instant s = parseInstant(p.get("starts_at"));
                Instant e = parseInstant(p.get("ends_at"));
                combinedPkg.add(new Object[]{s, e, ((Number) p.get("qty")).intValue()});
                combinedPers.add(new Object[]{s, e, ((Number) p.get("pers")).intValue()});
            }
            Integer maxPkg = poolMeta.getFirst().get("max_concurrent_packages") == null ? null : ((Number) poolMeta.getFirst().get("max_concurrent_packages")).intValue();
            Integer maxPers = poolMeta.getFirst().get("max_concurrent_personnel") == null ? null : ((Number) poolMeta.getFirst().get("max_concurrent_personnel")).intValue();
            if (maxPkg != null) {
                int peakPkg = CruiseSupplierWorkforceService.computePeakConcurrentUsage(null, combinedPkg);
                if (peakPkg > maxPkg) blockers.add("V4_SHARED_POOL_PACKAGES_EXCEEDED:" + poolId + ":peak=" + peakPkg + ",max=" + maxPkg);
            }
            if (maxPers != null) {
                int peakPers = CruiseSupplierWorkforceService.computePeakConcurrentUsage(null, combinedPers);
                if (peakPers > maxPers) blockers.add("V4_SHARED_POOL_PERSONNEL_EXCEEDED:" + poolId + ":peak=" + peakPers + ",max=" + maxPers);
            }
        }

        // 3. BE-P0-02: Real Safety Evidence Resolution (full chain: safety -> handover -> order -> offering -> req -> voyage)
        List<ResolvedSafetyEvidenceBinding> resolvedSafety = new ArrayList<>();
        for (var sf : safetyRows) {
            String evKey = str(sf.get("evidence_request_key"));
            String hoKey = str(sf.get("handover_request_key"));
            String scope = strOr(sf.get("evidence_scope"), "UNKNOWN");
            var hoRow = handoverByKey.get(hoKey);
            var ordRow = hoRow == null ? null : orderByKey.get(str(hoRow.get("order_set_key")));
            var offRow = ordRow == null ? null : offRowByKey.get(str(ordRow.get("offering_request_key")));
            var reqRow = offRow == null ? null : reqRowByKey.get(str(offRow.get("requirement_key")));
            if (hoRow == null || ordRow == null || offRow == null || reqRow == null) {
                blockers.add("V4_SAFETY_CHAIN_BROKEN:" + evKey);
                continue;
            }
            String voyageKey = str(reqRow.get("voyage_key"));
            String group = strOr(reqRow.get("workforce_group"), "SHIP_CREW");
            String orderSetKey = str(hoRow.get("order_set_key"));

            // Check 1: Verified CruiseWorkforceSafetyEvidence already linked to a mapped cruise in QA DB
            List<Map<String, Object>> domainEv = journalExists
                    ? jdbc.queryForList("""
                            SELECT e.evidence_id, e.captain_confirmed, e.safety_certificates_verified,
                                   e.verified_by::text AS verifier_ref,
                                   COALESCE(e.certificate_evidence->>'evidenceSourceId', e.evidence_id::text) AS orig_source_id
                            FROM casms_history_input.import_journal j
                            JOIN "CruiseWorkforceSafetyEvidence" e ON e.cruise_id = j.domain_id
                            WHERE j.entity_type = 'CRUISE' AND j.source_key = ?
                              AND e.workforce_group = ? AND e.handover_status = 'VERIFIED'
                              AND e.safety_certificates_verified = true
                              AND (? <> 'SHIP_CREW' OR e.captain_confirmed = true)
                              AND e.verified_by IS NOT NULL
                            LIMIT 1
                            """, voyageKey, group, group)
                    : List.of();

            if (!domainEv.isEmpty()) {
                var ev = domainEv.getFirst();
                UUID verifierUid = UUID.fromString(String.valueOf(ev.get("verifier_ref")));
                resolvedSafety.add(new ResolvedSafetyEvidenceBinding(
                        evKey, hoKey, orderSetKey, voyageKey, group,
                        String.valueOf(ev.get("orig_source_id")), scope,
                        Boolean.TRUE.equals(ev.get("captain_confirmed")),
                        Boolean.TRUE.equals(ev.get("safety_certificates_verified")),
                        verifierUid, String.valueOf(ev.get("verifier_ref"))));
                continue;
            }

            // HR-09 / R06: Structured pre-materialization safety evidence with verified DB user authority
            var preEv = jdbc.queryForList("""
                    SELECT entity_code, source_ref, assumption
                    FROM "MasterDataSourceEvidence"
                    WHERE entity_kind = 'QA_SAFETY_EVIDENCE'
                      AND entity_code = ?
                      AND source_kind = 'REPO_REFERENCE'
                      AND nullif(btrim(source_ref), '') IS NOT NULL
                      AND nullif(btrim(assumption), '') IS NOT NULL
                    LIMIT 1
                    """, evKey);
            if (!preEv.isEmpty()) {
                var ev = preEv.getFirst();
                Instant voyageDepAt = voyageByKey.containsKey(voyageKey)
                        ? parseInstant(voyageByKey.get(voyageKey).get("departure_at")) : null;
                Instant voyageRetAt = voyageByKey.containsKey(voyageKey)
                        ? parseInstant(voyageByKey.get(voyageKey).get("return_at")) : null;
                ResolvedSafetyEvidenceBinding parsed = parseStructuredSafetyEvidence(
                        evKey, hoKey, orderSetKey, voyageKey, group, scope, voyageDepAt, voyageRetAt,
                        String.valueOf(ev.get("source_ref")), String.valueOf(ev.get("assumption")));
                if (parsed != null) {
                    resolvedSafety.add(parsed);
                } else {
                    blockers.add("V4_MANDATORY_SAFETY_EVIDENCE_UNAUTHORIZED_OR_INVALID:" + evKey + ":scope=" + scope);
                }
            } else if (simulationMode) {
                // FINAL-03: Isolated QA simulation scenario assertion (explicitly marked SIMULATED_QA_SCENARIO, never real maritime cert)
                var simVerifierRows = jdbc.queryForList("""
                        SELECT u.user_id, u.username FROM "User" u
                        JOIN "UserRole" ur ON ur.user_id = u.user_id
                        WHERE u.status = 'ACTIVE' AND ur.role IN ('OPERATIONS_MANAGER', 'SHIP_MANAGER', 'ADMIN')
                        ORDER BY u.user_id LIMIT 1
                        """);
                if (simVerifierRows.isEmpty()) {
                    blockers.add("V4_SIM_SAFETY_VERIFIER_MISSING:" + evKey);
                } else {
                    UUID vUid = (UUID) simVerifierRows.getFirst().get("user_id");
                    String vName = String.valueOf(simVerifierRows.getFirst().get("username"));
                    resolvedSafety.add(new ResolvedSafetyEvidenceBinding(
                            evKey, hoKey, orderSetKey, voyageKey, group,
                            "SIMULATED_QA_SCENARIO:" + evKey, scope,
                            "SHIP_CREW".equalsIgnoreCase(group), true, vUid, "SIM_VERIFIER:" + vName));
                }
            } else {
                blockers.add("V4_MANDATORY_SAFETY_EVIDENCE_PENDING:" + evKey + ":scope=" + scope);
            }
        }

        // 4. HR-07 & HR-08: Concrete Internal Company Staff Resolution + Existing CruiseStaff Commitments + Duty Windows
        List<ResolvedInternalStaffBinding> resolvedStaff = new ArrayList<>();
        Map<UUID, List<Instant[]>> userBusyWindows = new HashMap<>();
        Map<String, Set<UUID>> voyageAssignedManagers = new HashMap<>();

        // HR-07: Load preexisting non-cancelled domain CruiseStaff commitments (outside current datasetId)
        try {
            var existingStaffCommitments = journalExists
                    ? jdbc.queryForList("""
                            SELECT cs.user_id, c.departure_datetime, c.return_datetime
                            FROM "CruiseStaff" cs
                            JOIN "Cruise" c ON c.cruise_id = cs.cruise_id
                            WHERE c.status NOT IN ('CANCELLED')
                              AND c.departure_datetime IS NOT NULL AND c.return_datetime IS NOT NULL
                              AND c.cruise_id NOT IN (
                                  SELECT domain_id FROM casms_history_input.import_journal
                                  WHERE dataset_id=? AND entity_type='CRUISE'
                              )
                            """, datasetId)
                    : jdbc.queryForList("""
                            SELECT cs.user_id, c.departure_datetime, c.return_datetime
                            FROM "CruiseStaff" cs
                            JOIN "Cruise" c ON c.cruise_id = cs.cruise_id
                            WHERE c.status NOT IN ('CANCELLED')
                              AND c.departure_datetime IS NOT NULL AND c.return_datetime IS NOT NULL
                            """);
            for (var ec : existingStaffCommitments) {
                UUID uid = (UUID) ec.get("user_id");
                Instant s = parseInstant(ec.get("departure_datetime"));
                Instant e = parseInstant(ec.get("return_datetime"));
                if (uid != null && s != null && e != null) {
                    userBusyWindows.computeIfAbsent(uid, k -> new ArrayList<>()).add(new Instant[]{s, e});
                }
            }
        } catch (Exception ignored) {
            // CruiseStaff table optional in minimal test schemas
        }

        // Group HR-08 internal_duty_candidate peak simultaneous slots per voyage
        Map<String, Integer> peakDutySlotsByVoyage = new LinkedHashMap<>();
        if (internalDutyCandidates != null) {
            Map<String, Map<Instant, Integer>> windowSlotSums = new LinkedHashMap<>();
            for (var dc : internalDutyCandidates) {
                String vk = str(dc.get("voyage_key"));
                Instant ws = parseInstant(dc.get("starts_at"));
                Integer slots = intVal(dc.get("estimated_slots"));
                String duty = str(dc.get("duty"));
                if (vk != null && ws != null && slots != null && slots > 0 && !"ASM_COORDINATION".equalsIgnoreCase(duty)) {
                    windowSlotSums.computeIfAbsent(vk, k -> new LinkedHashMap<>()).merge(ws, slots, Integer::sum);
                }
            }
            for (var e : windowSlotSums.entrySet()) {
                int peak = e.getValue().values().stream().mapToInt(Integer::intValue).max().orElse(0);
                peakDutySlotsByVoyage.put(e.getKey(), peak);
            }
        }

        for (var st : internalStaffRows) {
            String key = str(st.get("staff_request_key"));
            String voyageKey = str(st.get("voyage_key"));
            String hint = str(st.get("function_hint"));
            Instant svcStart = parseInstant(st.get("service_starts_at"));
            Instant svcEnd = parseInstant(st.get("service_ends_at"));
            List<String> roles = mapFunctionHintToRoles(hint);
            if (roles.isEmpty() || svcStart == null || svcEnd == null) {
                blockers.add("V4_INTERNAL_STAFF_ROLE_UNMAPPED:" + key + ":hint=" + hint);
                continue;
            }

            UUID chosenUserId = null;
            String chosenRole = null;
            Set<UUID> alreadyOnVoyage = voyageAssignedManagers.computeIfAbsent(voyageKey, k -> new HashSet<>());
            for (String role : roles) {
                var candidates = jdbc.queryForList("""
                        SELECT u.user_id
                        FROM "User" u
                        JOIN "UserRole" ur ON ur.user_id=u.user_id
                        JOIN "Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
                        WHERE u.status='ACTIVE' AND ur.role=?
                          AND NOT EXISTS (SELECT 1 FROM "UserRole" adm WHERE adm.user_id=u.user_id AND adm.role='ADMIN')
                        ORDER BY u.user_id
                        """, role);
                for (var c : candidates) {
                    UUID uid = (UUID) c.get("user_id");
                    if (alreadyOnVoyage.contains(uid)) continue; // Separation of duties on same voyage
                    boolean overlaps = userBusyWindows.getOrDefault(uid, List.of()).stream()
                            .anyMatch(w -> w[0].isBefore(svcEnd) && svcStart.isBefore(w[1]));
                    if (!overlaps) {
                        chosenUserId = uid;
                        chosenRole = role;
                        break;
                    }
                }
                if (chosenUserId != null) break;
            }
            if (chosenUserId == null) {
                blockers.add("V4_INTERNAL_COMPANY_USER_MISSING:" + key + ":roles=" + roles);
            } else {
                alreadyOnVoyage.add(chosenUserId);
                userBusyWindows.computeIfAbsent(chosenUserId, k -> new ArrayList<>())
                        .add(new Instant[]{svcStart, svcEnd});
                resolvedStaff.add(new ResolvedInternalStaffBinding(
                        key, voyageKey, hint, chosenUserId, chosenRole, svcStart, svcEnd));

                // HR-08: One ASM alone is NOT sufficient when simultaneous SERVICE/POS/ACTIVITY/SHORE duty slots require ONBOARD_STAFF
                if ("SERVICE_POS_ACTIVITY_TOUR_INTERNAL_DUTIES".equalsIgnoreCase(hint)) {
                    int peakDutySlots = peakDutySlotsByVoyage.getOrDefault(voyageKey, 0);
                    if (peakDutySlots > 0) {
                        var onboardCandidates = jdbc.queryForList("""
                                SELECT u.user_id
                                FROM "User" u
                                JOIN "UserRole" ur ON ur.user_id=u.user_id
                                JOIN "Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
                                WHERE u.status='ACTIVE' AND ur.role='ONBOARD_STAFF'
                                  AND NOT EXISTS (SELECT 1 FROM "UserRole" adm WHERE adm.user_id=u.user_id AND adm.role='ADMIN')
                                ORDER BY u.user_id
                                """);
                        long freeOnboard = onboardCandidates.stream()
                                .map(c -> (UUID) c.get("user_id"))
                                .filter(uid -> !alreadyOnVoyage.contains(uid))
                                .filter(uid -> userBusyWindows.getOrDefault(uid, List.of()).stream()
                                        .noneMatch(w -> w[0].isBefore(svcEnd) && svcStart.isBefore(w[1])))
                                .count();
                        if (freeOnboard < peakDutySlots) {
                            blockers.add("V4_INTERNAL_DUTY_COVERAGE_INSUFFICIENT:" + voyageKey
                                    + ":requiredPeakOnboardSlots=" + peakDutySlots + ",availableOnboardStaff=" + freeOnboard);
                        }
                    }
                }
            }
        }

        // R02: Concrete per-duty ONBOARD_STAFF allocation with strict busy-window reservation (no double counting)
        List<ResolvedInternalDutyBinding> resolvedDuties = new ArrayList<>();
        if (internalDutyCandidates != null && !internalDutyCandidates.isEmpty()) {
            var onboardStaffPool = jdbc.queryForList("""
                    SELECT u.user_id
                    FROM "User" u
                    JOIN "UserRole" ur ON ur.user_id=u.user_id
                    WHERE u.status='ACTIVE' AND ur.role='ONBOARD_STAFF'
                    ORDER BY u.user_id
                    """);
            List<UUID> onboardStaffIds = onboardStaffPool.stream().map(r -> (UUID) r.get("user_id")).toList();
            int dutyIdx = 0;
            for (var dc : internalDutyCandidates) {
                String vk = str(dc.get("voyage_key"));
                String duty = str(dc.get("duty"));
                Instant ws = parseInstant(dc.get("starts_at"));
                Instant we = parseInstant(dc.get("ends_at"));
                Integer slots = intVal(dc.get("estimated_slots"));
                Integer workload = intVal(dc.get("workload_count"));
                if (vk == null || duty == null || ws == null || we == null || slots == null || slots <= 0
                        || "ASM_COORDINATION".equalsIgnoreCase(duty)) {
                    continue;
                }
                dutyIdx++;
                int allocated = 0;
                for (UUID uid : onboardStaffIds) {
                    if (allocated >= slots) break;
                    boolean overlaps = userBusyWindows.getOrDefault(uid, List.of()).stream()
                            .anyMatch(w -> w[0].isBefore(we) && ws.isBefore(w[1]));
                    if (!overlaps) {
                        userBusyWindows.computeIfAbsent(uid, k -> new ArrayList<>()).add(new Instant[]{ws, we});
                        String dutyKey = vk + ":" + duty + ":" + dutyIdx + ":" + (allocated + 1);
                        resolvedDuties.add(new ResolvedInternalDutyBinding(
                                dutyKey, vk, duty, ws, we, uid, "ONBOARD_STAFF", workload == null ? 0 : workload));
                        allocated++;
                    }
                }
                if (allocated < slots) {
                    blockers.add("V4_INTERNAL_DUTY_STAFF_SHORTFALL:" + vk + ":" + duty
                            + ":window=" + ws + ":required=" + slots + ",allocated=" + allocated);
                }
            }
        }

        return new WorkforceResolutionReport(
                requirements.size(), List.copyOf(resolvedReqs),
                orders.size(), List.copyOf(resolvedAllocations),
                safetyRows.size(), List.copyOf(resolvedSafety),
                internalStaffRows.size(), List.copyOf(resolvedStaff),
                List.copyOf(resolvedDuties),
                List.copyOf(blockers));
    }

    private String resolveVoyageTrafficScope(Map<String, Object> voyageRow) {
        if (voyageRow != null && voyageRow.get("route_reference_cruise_id") != null) {
            try {
                UUID refCruiseId = UUID.fromString(voyageRow.get("route_reference_cruise_id").toString().trim());
                var rows = jdbc.queryForList("SELECT planned_scope FROM \"Cruise\" WHERE cruise_id=?", refCruiseId);
                if (!rows.isEmpty() && rows.getFirst().get("planned_scope") != null) {
                    String s = rows.getFirst().get("planned_scope").toString().trim().toUpperCase(Locale.ROOT);
                    if (!s.isBlank()) return s;
                }
            } catch (Exception ignored) {
                // Fall through to ALL when reference cruise is not yet materialized
            }
        }
        return "ALL";
    }

    /**
     * HR-09 / R06: Structured safety evidence parser with database authority verification.
     * Requires authorizedVerifier to resolve to an ACTIVE User holding OPERATIONS_MANAGER/SHIP_MANAGER/ADMIN,
     * validUntil >= voyage return date, non-future approvedAt, and explicit syntheticIsolated=true for QA/demo.
     */
    private ResolvedSafetyEvidenceBinding parseStructuredSafetyEvidence(
            String evKey, String hoKey, String orderSetKey, String voyageKey, String group, String scope,
            Instant voyageDepAt, Instant voyageReturnAt, String sourceRef, String assumptionJson) {
        try {
            Map<String, Object> payload = MAPPER.readValue(assumptionJson, new TypeReference<>() {});
            String evVoyage = str(payload.get("voyageKey"));
            String evGroup = str(payload.get("workforceGroup"));
            String handoverStatus = str(payload.get("handoverStatus"));
            String verifierStr = str(payload.get("authorizedVerifier"));
            Instant approvedAt = parseInstant(payload.get("approvedAt"));
            Instant validFrom = parseInstant(payload.get("validFrom"));
            Instant validUntil = parseInstant(payload.get("validUntil"));
            boolean certsVerified = Boolean.TRUE.equals(payload.get("safetyCertificatesVerified"));
            boolean captainConfirmed = Boolean.TRUE.equals(payload.get("captainConfirmed"));
            boolean syntheticIsolated = Boolean.TRUE.equals(payload.get("syntheticIsolated"));

            if (!voyageKey.equals(evVoyage)) return null;
            if (!group.equalsIgnoreCase(evGroup)) return null;
            if (!"VERIFIED".equalsIgnoreCase(handoverStatus)) return null;
            if (verifierStr == null || verifierStr.isBlank()) return null;
            if (approvedAt == null || approvedAt.isAfter(Instant.now())) return null;
            // TASK 03: Mandatory validity interval covering the entire voyage [voyageDepAt, voyageReturnAt]
            if (validFrom == null || validUntil == null || !validUntil.isAfter(validFrom)) return null;
            if (voyageDepAt != null && validFrom.isAfter(voyageDepAt)) return null;
            if (voyageReturnAt != null && validUntil.isBefore(voyageReturnAt)) return null;
            if (!certsVerified) return null;
            if ("SHIP_CREW".equalsIgnoreCase(group) && !captainConfirmed) return null;
            if (!syntheticIsolated) return null;

            // R06: Verify authorizedVerifier is a real ACTIVE User with authorized safety/operations role in DB
            var authRows = jdbc.queryForList("""
                    SELECT u.user_id FROM "User" u
                    JOIN "UserRole" ur ON ur.user_id = u.user_id
                    WHERE u.status = 'ACTIVE'
                      AND (u.user_id::text = ? OR u.username = ?)
                      AND ur.role IN ('OPERATIONS_MANAGER', 'SHIP_MANAGER', 'ADMIN')
                    LIMIT 1
                    """, verifierStr, verifierStr);
            if (authRows.isEmpty()) {
                return null;
            }
            UUID verifierUid = (UUID) authRows.getFirst().get("user_id");

            return new ResolvedSafetyEvidenceBinding(
                    evKey, hoKey, orderSetKey, voyageKey, group,
                    evKey + "|SYNTHETIC_ISOLATED", scope,
                    captainConfirmed, certsVerified, verifierUid, verifierStr + " (" + sourceRef + ")");
        } catch (Exception ex) {
            return null;
        }
    }

    private static List<String> mapFunctionHintToRoles(String hint) {
        if (hint == null) return List.of();
        return switch (hint.trim().toUpperCase(Locale.ROOT)) {
            case "CRUISE_MANAGEMENT" -> List.of("CRUISE_MANAGER");
            case "OPERATIONS_MANAGEMENT" -> List.of("OPERATIONS_MANAGER");
            case "SHIP_MANAGEMENT" -> List.of("SHIP_MANAGER");
            case "FINANCE" -> List.of("FINANCE_OFFICER");
            case "SERVICE_POS_ACTIVITY_TOUR_INTERNAL_DUTIES" -> List.of("ACTIVITY_SERVICE_MANAGER", "ONBOARD_STAFF");
            default -> List.of();
        };
    }

    private static Map<String, Integer> parseRoleCounts(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            Map<String, Integer> raw = MAPPER.readValue(json, new TypeReference<>() {});
            Map<String, Integer> out = new LinkedHashMap<>();
            raw.forEach((k, v) -> { if (k != null && v != null) out.put(k.trim().toUpperCase(Locale.ROOT), v); });
            return out;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String str(Object v) {
        if (v == null) return null;
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String strOr(Object v, String fallback) {
        String s = str(v);
        return s == null ? fallback : s;
    }

    private static Integer intVal(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(v.toString().trim()); } catch (Exception e) { return null; }
    }

    private static Instant parseInstant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof java.sql.Timestamp ts) return ts.toInstant();
        if (v instanceof OffsetDateTime odt) return odt.toInstant();
        try { return OffsetDateTime.parse(v.toString().trim()).toInstant(); } catch (Exception e) { return null; }
    }

    private static LocalDate parseDate(Object v) {
        Instant i = parseInstant(v);
        if (i != null) return i.atZone(CONTRACT_ZONE).toLocalDate();
        if (v instanceof LocalDate ld) return ld;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        try { return LocalDate.parse(v.toString().trim().substring(0, 10)); } catch (Exception e) { return null; }
    }
}
