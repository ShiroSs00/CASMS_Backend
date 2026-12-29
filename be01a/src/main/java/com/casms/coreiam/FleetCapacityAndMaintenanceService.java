package com.casms.coreiam;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.required;
import static com.casms.coreiam.CatalogInput.text;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.FleetDtos.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

@Service
class FleetCapacityAndMaintenanceService {
    private final CatalogStore store;
    private final FleetAccess fleet;
    private final BookingClock clock;

    FleetCapacityAndMaintenanceService(CatalogStore store, FleetAccess fleet, BookingClock clock) {
        this.store = store;
        this.fleet = fleet;
        this.clock = clock;
    }

    // --- CLEAN03-05: Time-Based Maintenance / Availability Blocks ---

    @Transactional(readOnly = true)
    List<MaintenanceBlock> listMaintenanceBlocks(CorePrincipal actor, UUID shipId, String statusFilter) {
        fleet.authorizeShip(actor, shipId);
        fleet.ship(shipId);
        if (statusFilter != null && !statusFilter.isBlank()) {
            MaintenanceStatus st;
            try {
                st = MaintenanceStatus.valueOf(statusFilter.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw error(BAD_REQUEST);
            }
            return store.jdbc.queryForList("""
                    SELECT * FROM casms_core.fleet_maintenance_block
                    WHERE ship_id = ? AND status = ?
                    ORDER BY starts_at ASC, id ASC
                    """, shipId, st.name()).stream().map(this::toBlock).toList();
        }
        return store.jdbc.queryForList("""
                SELECT * FROM casms_core.fleet_maintenance_block
                WHERE ship_id = ?
                ORDER BY starts_at ASC, id ASC
                """, shipId).stream().map(this::toBlock).toList();
    }

    @Transactional
    MaintenanceBlock createMaintenanceBlock(CorePrincipal actor, UUID shipId, MaintenanceCreate body) {
        fleet.lockShip(actor, shipId);
        required(body);
        var ship = fleet.ship(shipId);
        if ("DECOMMISSIONED".equals(string(ship, "status"))) {
            throw error(CONFLICT);
        }
        MaintenanceScope scope = required(body.scopeType());
        Instant startsAt = required(body.startsAt());
        Instant endsAt = required(body.endsAt());
        if (!endsAt.isAfter(startsAt) || !endsAt.isAfter(clock.now())) {
            throw error(BAD_REQUEST);
        }
        String reason = text(body.reason(), 1000);
        UUID cabinId = body.shipCabinId();
        UUID areaId = body.shipAreaId();

        UUID currentModelVersionId = uuid(ship, "model_version_id");
        if (scope == MaintenanceScope.SHIP) {
            if (cabinId != null || areaId != null) throw error(BAD_REQUEST);
        } else if (scope == MaintenanceScope.CABIN) {
            if (cabinId == null || areaId != null) throw error(BAD_REQUEST);
            // BE-19: Verify cabin belongs to ship's CURRENT model_version_id (reject historical post-cutover cabins)
            store.one("SELECT id FROM casms_core.ship_cabin WHERE id = ? AND ship_id = ? AND model_version_id = ?",
                    cabinId, shipId, currentModelVersionId);
        } else {
            if (areaId == null || cabinId != null) throw error(BAD_REQUEST);
            // BE-19: Verify area belongs to ship's CURRENT model_version_id
            store.one("SELECT id FROM casms_core.ship_area WHERE id = ? AND ship_id = ? AND model_version_id = ?",
                    areaId, shipId, currentModelVersionId);
        }

        // Acquire same ship-schedule advisory lock before checking committed cruise overlap
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                "casms-cruise-ship-schedule:" + shipId);

        List<Map<String, Object>> affectedCruises = findAffectedCommittedCruises(shipId, scope, cabinId, areaId, startsAt, endsAt);
        if (!affectedCruises.isEmpty()) {
            List<IamRuleViolationException.OperationalBlocker> blockers = affectedCruises.stream()
                    .map(c -> new IamRuleViolationException.OperationalBlocker(
                            "CRUISE",
                            uuid(c, "id"),
                            string(c, "code"),
                            scope.name(),
                            string(c, "status"),
                            "MAINTENANCE_OVERLAPS_COMMITTED_CRUISE"))
                    .toList();
            throw new IamRuleViolationException(CONFLICT, "MAINTENANCE_OVERLAPS_COMMITTED_CRUISE",
                    "Maintenance block overlaps one or more committed cruises", blockers);
        }

        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.fleet_maintenance_block(
                    id, ship_id, scope_type, ship_cabin_id, ship_area_id, starts_at, ends_at,
                    reason, status, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'SCHEDULED', ?, ?)
                """, id, shipId, scope.name(), cabinId, areaId,
                Timestamp.from(startsAt), Timestamp.from(endsAt), reason, actor.id(), actor.id());
        return toBlock(store.one("SELECT * FROM casms_core.fleet_maintenance_block WHERE id = ?", id));
    }

    @Transactional
    MaintenanceBlock cancelMaintenanceBlock(CorePrincipal actor, UUID shipId, UUID blockId, Long expectedRevision) {
        fleet.lockShip(actor, shipId);
        // BE-19: Lock block row, enforce optional optimistic revision and forbid cancelling already-ended blocks
        var row = store.one("SELECT * FROM casms_core.fleet_maintenance_block WHERE id = ? AND ship_id = ? FOR UPDATE", blockId, shipId);
        if (!"SCHEDULED".equals(string(row, "status"))) {
            throw error(CONFLICT);
        }
        if (expectedRevision != null) {
            store.revision(row, expectedRevision);
        }
        Instant endsAt = instant(row, "ends_at");
        if (endsAt != null && !endsAt.isAfter(clock.now())) {
            throw error(CONFLICT);
        }
        long curRev = ((Number) row.get("revision")).longValue();
        store.changed(store.jdbc.update("""
                UPDATE casms_core.fleet_maintenance_block
                SET status = 'CANCELLED', cancelled_by = ?, cancelled_at = now(), updated_by = ?
                WHERE id = ? AND ship_id = ? AND status = 'SCHEDULED' AND revision = ?
                """, actor.id(), actor.id(), blockId, shipId, curRev));
        return toBlock(store.one("SELECT * FROM casms_core.fleet_maintenance_block WHERE id = ?", blockId));
    }

    // --- CLEAN03-06: Canonical Dynamic Capacity Engine ---

    @Transactional(readOnly = true)
    List<ShipAvailabilityView> listShipsAvailability(CorePrincipal actor, Instant departureAt, Instant returnAt) {
        store.authorize(actor, CRUISE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER);
        if (departureAt == null || returnAt == null || !returnAt.isAfter(departureAt)) {
            throw error(BAD_REQUEST);
        }
        List<Map<String, Object>> ships = actor.role() == SHIP_MANAGER
                ? store.jdbc.queryForList("""
                        SELECT id FROM casms_core.ship WHERE casms_core.manages_ship(?, id) ORDER BY name, code
                        """, actor.id())
                : store.jdbc.queryForList("SELECT id FROM casms_core.ship ORDER BY name, code");
        return ships.stream()
                .map(r -> computeShipAvailability(uuid(r, "id"), departureAt, returnAt, null))
                .toList();
    }

    @Transactional(readOnly = true)
    ShipAvailabilityView getShipAvailability(CorePrincipal actor, UUID shipId, Instant departureAt, Instant returnAt) {
        fleet.authorizeShip(actor, shipId);
        if (departureAt == null || returnAt == null || !returnAt.isAfter(departureAt)) {
            throw error(BAD_REQUEST);
        }
        return computeShipAvailability(shipId, departureAt, returnAt, null);
    }

    ShipAvailabilityView computeShipAvailability(UUID shipId, Instant departureAt, Instant returnAt, UUID excludeCruiseId) {
        var ship = store.one("""
                SELECT s.id, s.code, s.name, s.status, s.model_version_id, s.operating_capacity,
                       v.capacity AS model_design_capacity
                FROM casms_core.ship s
                JOIN casms_core.ship_model_version v ON v.id = s.model_version_id
                WHERE s.id = ?
                """, shipId);
        String shipStatus = string(ship, "status");
        UUID modelVersionId = uuid(ship, "model_version_id");
        int modelDesignCapacity = integer(ship, "model_design_capacity");
        int shipOperatingCapacity = integer(ship, "operating_capacity");

        List<String> reasons = new ArrayList<>();
        if (!"ACTIVE".equals(shipStatus)) {
            reasons.add("SHIP_NOT_ACTIVE:" + shipStatus);
        }

        boolean cruiseOverlap = excludeCruiseId == null
                ? Boolean.TRUE.equals(store.jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM casms_core.cruise c
                            WHERE c.ship_id = ? AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                              AND c.departure_at < ? AND c.return_at > ?
                        )
                        """, Boolean.class, shipId, Timestamp.from(returnAt), Timestamp.from(departureAt)))
                : Boolean.TRUE.equals(store.jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM casms_core.cruise c
                            WHERE c.ship_id = ? AND c.id <> ? AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                              AND c.departure_at < ? AND c.return_at > ?
                        )
                        """, Boolean.class, shipId, excludeCruiseId, Timestamp.from(returnAt), Timestamp.from(departureAt)));
        if (cruiseOverlap) {
            reasons.add("COMMITTED_CRUISE_OVERLAP");
        }

        boolean shipMaintenanceOverlap = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.fleet_maintenance_block m
                    WHERE m.ship_id = ? AND m.scope_type = 'SHIP' AND m.status = 'SCHEDULED'
                      AND m.starts_at < ? AND m.ends_at > ?
                )
                """, Boolean.class, shipId, Timestamp.from(returnAt), Timestamp.from(departureAt)));
        if (shipMaintenanceOverlap) {
            reasons.add("SHIP_MAINTENANCE_OVERLAP");
        }

        // Compute per-cabin-type real availability excluding INACTIVE/MAINTENANCE cabins and overlapping CABIN maintenance blocks
        var cabinRows = store.jdbc.queryForList("""
                SELECT ct.id AS cabin_type_id, ct.code AS cabin_type_code, ct.name AS cabin_type_name,
                       ct.min_occupancy, ct.max_occupancy, ct.status AS cabin_type_status,
                       sc.status AS cabin_status,
                       EXISTS (
                           SELECT 1 FROM casms_core.fleet_maintenance_block m
                           WHERE m.ship_cabin_id = sc.id AND m.scope_type = 'CABIN' AND m.status = 'SCHEDULED'
                             AND m.starts_at < ? AND m.ends_at > ?
                       ) AS maint_blocked
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ? AND sc.model_version_id = ?
                ORDER BY ct.code, sc.code
                """, Timestamp.from(returnAt), Timestamp.from(departureAt), shipId, modelVersionId);

        Map<UUID, int[]> countsByType = new LinkedHashMap<>();
        Map<UUID, Map<String, Object>> metaByType = new LinkedHashMap<>();
        for (var r : cabinRows) {
            UUID ctId = uuid(r, "cabin_type_id");
            metaByType.putIfAbsent(ctId, r);
            int[] c = countsByType.computeIfAbsent(ctId, k -> new int[2]); // [0]=total, [1]=available
            c[0]++;
            boolean cabAvail = "ACTIVE".equals(string(r, "cabin_status"))
                    && "ACTIVE".equals(string(r, "cabin_type_status"))
                    && !Boolean.TRUE.equals(r.get("maint_blocked"));
            if (cabAvail) {
                c[1]++;
            }
        }

        List<CabinTypeAvailability> breakdown = new ArrayList<>();
        int availableCabinCapacity = 0;
        for (var entry : countsByType.entrySet()) {
            UUID ctId = entry.getKey();
            var m = metaByType.get(ctId);
            int total = entry.getValue()[0];
            int avail = entry.getValue()[1];
            int minOcc = integer(m, "min_occupancy");
            int maxOcc = integer(m, "max_occupancy");
            int cap = avail * maxOcc;
            availableCabinCapacity += cap;
            breakdown.add(new CabinTypeAvailability(ctId, string(m, "cabin_type_code"), string(m, "cabin_type_name"),
                    minOcc, maxOcc, total, avail, total - avail, cap));
        }

        if (availableCabinCapacity <= 0) {
            reasons.add("NO_AVAILABLE_CABINS");
        }

        // Area availability summary
        var areaRows = store.jdbc.queryForList("""
                SELECT a.status, a.operating_capacity,
                       EXISTS (
                           SELECT 1 FROM casms_core.fleet_maintenance_block m
                           WHERE m.ship_area_id = a.id AND m.scope_type = 'AREA' AND m.status = 'SCHEDULED'
                             AND m.starts_at < ? AND m.ends_at > ?
                       ) AS maint_blocked
                FROM casms_core.ship_area a
                WHERE a.ship_id = ? AND a.model_version_id = ?
                """, Timestamp.from(returnAt), Timestamp.from(departureAt), shipId, modelVersionId);
        int totalAreas = areaRows.size();
        int activeAreas = 0;
        int maintBlockedAreas = 0;
        int totalAreaCap = 0;
        for (var a : areaRows) {
            boolean blocked = Boolean.TRUE.equals(a.get("maint_blocked"));
            if (blocked) maintBlockedAreas++;
            if ("ACTIVE".equals(string(a, "status")) && !blocked) {
                activeAreas++;
                Integer opCap = (Integer) a.get("operating_capacity");
                if (opCap != null) totalAreaCap += opCap;
            }
        }

        boolean available = reasons.isEmpty();
        int feasibleUpperBound = available ? Math.min(shipOperatingCapacity, availableCabinCapacity) : 0;

        return new ShipAvailabilityView(shipId, string(ship, "code"), string(ship, "name"), shipStatus,
                modelVersionId, available, List.copyOf(reasons), modelDesignCapacity, shipOperatingCapacity,
                availableCabinCapacity, feasibleUpperBound, List.copyOf(breakdown),
                new AreaAvailabilitySummary(totalAreas, activeAreas, maintBlockedAreas, totalAreaCap));
    }

    private List<Map<String, Object>> findAffectedCommittedCruises(UUID shipId, MaintenanceScope scope,
                                                                   UUID cabinId, UUID areaId,
                                                                   Instant startsAt, Instant endsAt) {
        if (scope == MaintenanceScope.SHIP) {
            return store.jdbc.queryForList("""
                    SELECT id, code, status FROM casms_core.cruise
                    WHERE ship_id = ? AND status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                      AND departure_at < ? AND return_at > ?
                    ORDER BY departure_at ASC
                    """, shipId, Timestamp.from(endsAt), Timestamp.from(startsAt));
        }
        if (scope == MaintenanceScope.CABIN) {
            return store.jdbc.queryForList("""
                    SELECT DISTINCT c.id, c.code, c.status
                    FROM casms_core.cruise_cabin cc
                    JOIN casms_core.cruise c ON c.id = cc.cruise_id
                    WHERE cc.ship_cabin_id = ? AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                      AND c.departure_at < ? AND c.return_at > ?
                    ORDER BY c.code ASC
                    """, cabinId, Timestamp.from(endsAt), Timestamp.from(startsAt));
        }
        return store.jdbc.queryForList("""
                SELECT DISTINCT c.id, c.code, c.status
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                JOIN casms_core.offering_placement op ON op.id = co.placement_id
                JOIN casms_core.cruise c ON c.id = ow.cruise_id
                WHERE op.ship_area_id = ? AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                  AND ow.starts_at < ? AND ow.ends_at > ?
                UNION
                SELECT DISTINCT c.id, c.code, c.status
                FROM casms_core.cruise_offering co
                JOIN casms_core.offering_placement op ON op.id = co.placement_id
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE op.ship_area_id = ? AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                  AND NOT EXISTS (SELECT 1 FROM casms_core.offering_window ow WHERE ow.cruise_offering_id = co.id)
                  AND c.departure_at < ? AND c.return_at > ?
                ORDER BY code ASC
                """, areaId, Timestamp.from(endsAt), Timestamp.from(startsAt),
                areaId, Timestamp.from(endsAt), Timestamp.from(startsAt));
    }

    private MaintenanceBlock toBlock(Map<String, Object> r) {
        return new MaintenanceBlock(uuid(r, "id"), uuid(r, "ship_id"),
                MaintenanceScope.valueOf(string(r, "scope_type")),
                uuid(r, "ship_cabin_id"), uuid(r, "ship_area_id"),
                instant(r, "starts_at"), instant(r, "ends_at"), string(r, "reason"),
                MaintenanceStatus.valueOf(string(r, "status")), count(r, "revision"),
                uuid(r, "created_by"), instant(r, "created_at"),
                uuid(r, "cancelled_by"), instant(r, "cancelled_at"));
    }
}
