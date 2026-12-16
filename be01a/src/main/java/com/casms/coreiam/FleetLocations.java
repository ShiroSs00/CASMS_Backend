package com.casms.coreiam;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.code;
import static com.casms.coreiam.CatalogInput.optional;
import static com.casms.coreiam.CatalogInput.required;
import static com.casms.coreiam.CatalogInput.text;
import static com.casms.coreiam.CatalogStore.Table.OFFERING;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.FleetDtos.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

@Service
class FleetLocations {
    private static final String LOCATION_FROM = """
            casms_core.offering_placement p JOIN casms_core.offering o ON o.id = p.offering_id
            LEFT JOIN casms_core.destination d ON d.id = p.destination_id
            LEFT JOIN casms_core.ship_area a ON a.id = p.ship_area_id
            LEFT JOIN casms_core.ship s ON s.id = p.ship_id
            LEFT JOIN casms_core.ship_model_area ma ON ma.id = a.model_area_id AND ma.model_version_id = a.model_version_id
            CROSS JOIN (VALUES (CAST(? AS date))) vn(today)
            """;
    private static final String LOCATION_FIELDS = """
            p.*, d.port_id, (o.status = 'ACTIVE' AND (p.ship_id IS NULL OR s.status = 'ACTIVE' AND a.status = 'ACTIVE'
                AND (o.capacity IS NULL OR o.capacity <= s.operating_capacity
                    AND (a.operating_capacity IS NULL OR o.capacity <= a.operating_capacity)
                    AND (ma.capacity IS NULL OR o.capacity <= ma.capacity)))
                AND (o.source_type = 'SHIP_INCLUDED' OR EXISTS (
                    SELECT 1 FROM casms_core.supplier_contract c
                    JOIN casms_core.contract_offering r ON r.contract_id = c.id AND r.supplier_id = c.supplier_id
                    JOIN casms_core.supplier sp ON sp.id = c.supplier_id
                    WHERE r.offering_id = o.id AND r.supplier_id = o.supplier_id AND r.status = 'APPROVED'
                        AND c.status = 'ACTIVE' AND sp.status = 'ACTIVE'
                        AND vn.today BETWEEN r.effective_from AND r.effective_to
                        AND vn.today BETWEEN c.valid_from AND c.valid_to))) AS operationally_eligible
            """;

    private final CatalogStore store;
    private final FleetAccess fleet;
    private final CatalogTime time;

    FleetLocations(CatalogStore store, FleetAccess fleet, CatalogTime time) {
        this.store = store;
        this.fleet = fleet;
        this.time = time;
    }

    @Transactional(readOnly = true)
    Page<Port> ports(CorePrincipal actor, Map<String, String> filters) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, SUPPLIER);
        return FleetAccess.page(store.page("*", "casms_core.port", "true", "name", filters), this::port);
    }

    @Transactional
    Port createPort(CorePrincipal actor, PortCreate body) {
        store.lock(actor, OPERATIONS_MANAGER);
        UUID port = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.port(id, code, name, country_code, created_by) VALUES (?, ?, ?, ?, ?)
                """, port, code(body.code()), text(body.name(), 200), country(body.countryCode()), actor.id());
        return port(store.one("SELECT * FROM casms_core.port WHERE id = ?", port));
    }

    @Transactional(readOnly = true)
    Page<Destination> destinations(CorePrincipal actor, UUID port, Map<String, String> filters) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, SUPPLIER);
        store.one("SELECT id FROM casms_core.port WHERE id = ?", port);
        return FleetAccess.page(store.page("*", "casms_core.destination", "port_id = ?", "name", filters, port),
                this::destination);
    }

    @Transactional
    Destination createDestination(CorePrincipal actor, UUID port, DestinationCreate body) {
        store.lock(actor, OPERATIONS_MANAGER);
        store.one("SELECT id FROM casms_core.port WHERE id = ?", port);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.destination(id, port_id, code, name, details, created_by) VALUES (?, ?, ?, ?, ?, ?)
                """, id, port, code(body.code()), text(body.name(), 200), optional(body.details(), 2000), actor.id());
        return destination(store.one("SELECT * FROM casms_core.destination WHERE id = ?", id));
    }

    @Transactional(readOnly = true)
    Location shore(CorePrincipal actor, UUID offering) {
        UUID supplier = store.own(actor);
        store.row(OFFERING, offering, supplier);
        return findLocation("p.offering_id = ? AND o.supplier_id = ? AND p.destination_id IS NOT NULL", offering, supplier);
    }

    @Transactional
    Location putShore(CorePrincipal actor, UUID offering, ShoreLocation body) {
        UUID supplier = store.lockOwn(actor);
        var row = store.row(OFFERING, offering, supplier);
        store.state(row, "DRAFT");
        if (!"ONSHORE".equals(row.get("location_type")) || !"ACTIVITY".equals(row.get("kind"))) {
            throw error(BAD_REQUEST);
        }
        UUID destination = required(body.destinationId());
        UUID port = required(body.portId());
        boolean compatible = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM casms_core.destination WHERE id = ? AND port_id = ?)
                """, Boolean.class, destination, port));
        if (!compatible) {
            throw new FleetRuleViolation("SHORE_PORT_DESTINATION_MISMATCH");
        }
        store.jdbc.update("""
                INSERT INTO casms_core.offering_placement(offering_id, destination_id, operating_conditions,
                    created_by, updated_by) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (offering_id) WHERE destination_id IS NOT NULL
                DO UPDATE SET destination_id = excluded.destination_id, operating_conditions = excluded.operating_conditions,
                    updated_by = excluded.updated_by, updated_at = now()
                """, offering, destination, optional(body.operatingConditions(), 2000), actor.id(), actor.id());
        return findLocation("p.offering_id = ? AND o.supplier_id = ? AND p.destination_id IS NOT NULL", offering, supplier);
    }

    @Transactional(readOnly = true)
    Page<Location> onboard(CorePrincipal actor, UUID ship, Map<String, String> filters) {
        fleet.authorizeShip(actor, ship);
        fleet.ship(ship);
        String status = filters == null ? null : filters.get("status");
        String where = "ALL".equalsIgnoreCase(status) ? "p.ship_id = ?"
                : ("RETIRED".equalsIgnoreCase(status) ? "p.ship_id = ? AND p.status = 'RETIRED'"
                        : "p.ship_id = ? AND p.status = 'ACTIVE'");
        Map<String, String> clean = filters == null ? Map.of() : new java.util.HashMap<>(filters);
        if (clean instanceof java.util.HashMap<String, String> hm) hm.remove("status");
        return FleetAccess.page(store.page(LOCATION_FIELDS, LOCATION_FROM, where, "o.name", clean,
                time.today(), ship), this::location);
    }

    @Transactional(readOnly = true)
    PlacementDetail placementDetail(CorePrincipal actor, UUID ship, UUID placementId) {
        fleet.authorizeShip(actor, ship);
        fleet.ship(ship);
        var row = findLocationRow("p.id = ? AND p.ship_id = ?", placementId, ship);
        return toPlacementDetail(row);
    }

    @Transactional
    PlacementDetail updateOnboardPlacement(CorePrincipal actor, UUID ship, UUID placementId, PlacementPatch body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        fleet.ship(ship);
        required(body);
        var row = store.one("SELECT * FROM casms_core.offering_placement WHERE id = ? AND ship_id = ? FOR UPDATE",
                placementId, ship);
        store.revision(row, body.revision());
        if (!"ACTIVE".equals(string(row, "status"))) throw error(CONFLICT);
        var committed = committedCruiseBlockersForPlacement(placementId);
        if (!committed.isEmpty()) {
            throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                    "Cannot modify placement referenced by APPROVED or IN_PROGRESS cruises", committed);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.offering_placement
                SET operating_conditions = ?, updated_by = ?, updated_at = now()
                WHERE id = ? AND ship_id = ? AND revision = ?
                """, optional(body.operatingConditions(), 2000), actor.id(), placementId, ship, body.revision()));
        return toPlacementDetail(findLocationRow("p.id = ? AND p.ship_id = ?", placementId, ship));
    }

    @Transactional
    PlacementDetail retireOnboardPlacement(CorePrincipal actor, UUID ship, UUID placementId, PlacementRetire body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        fleet.ship(ship);
        required(body);
        var row = store.one("SELECT * FROM casms_core.offering_placement WHERE id = ? AND ship_id = ? FOR UPDATE",
                placementId, ship);
        store.revision(row, body.revision());
        if (!"ACTIVE".equals(string(row, "status"))) throw error(CONFLICT);
        var committed = committedCruiseBlockersForPlacement(placementId);
        if (!committed.isEmpty()) {
            throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                    "Cannot retire placement committed on APPROVED or IN_PROGRESS cruises", committed);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.offering_placement
                SET status = 'RETIRED', updated_by = ?, updated_at = now()
                WHERE id = ? AND ship_id = ? AND revision = ?
                """, actor.id(), placementId, ship, body.revision()));
        return toPlacementDetail(findLocationRow("p.id = ? AND p.ship_id = ?", placementId, ship));
    }

    @Transactional
    void deleteOnboardPlacement(CorePrincipal actor, UUID ship, UUID placementId) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        fleet.ship(ship);
        var row = store.one("SELECT id, ship_area_id FROM casms_core.offering_placement WHERE id = ? AND ship_id = ? FOR UPDATE",
                placementId, ship);
        long cruiseRefs = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_offering WHERE placement_id = ?", Long.class, placementId);
        long posRefs = row.get("ship_area_id") == null ? 0L : store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.pos_placement WHERE ship_id = ? AND ship_area_id = ? AND released_at IS NULL",
                Long.class, ship, uuid(row, "ship_area_id"));
        if (cruiseRefs > 0 || posRefs > 0) {
            throw error(CONFLICT);
        }
        store.changed(store.jdbc.update("DELETE FROM casms_core.offering_placement WHERE id = ? AND ship_id = ?",
                placementId, ship));
    }

    private List<IamRuleViolationException.OperationalBlocker> committedCruiseBlockersForPlacement(UUID placementId) {
        return store.jdbc.query("""
                SELECT DISTINCT c.id AS entity_id, c.code AS entity_code, c.status AS entity_status
                FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.placement_id = ? AND c.status IN ('APPROVED', 'IN_PROGRESS')
                ORDER BY c.code ASC, c.id ASC
                """, (rs, n) -> new IamRuleViolationException.OperationalBlocker(
                "CRUISE", rs.getObject("entity_id", UUID.class), rs.getString("entity_code"),
                "OFFERING_PLACEMENT", rs.getString("entity_status"),
                "Placement is committed on " + rs.getString("entity_status") + " cruise " + rs.getString("entity_code")),
                placementId);
    }

    private PlacementDetail toPlacementDetail(Map<String, Object> row) {
        UUID placementId = uuid(row, "id");
        UUID shipId = uuid(row, "ship_id");
        UUID areaId = uuid(row, "ship_area_id");
        List<UUID> cruiseIds = store.jdbc.queryForList(
                "SELECT DISTINCT cruise_id FROM casms_core.cruise_offering WHERE placement_id = ? ORDER BY cruise_id",
                UUID.class, placementId);
        long winCount = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                WHERE co.placement_id = ?
                """, Long.class, placementId);
        long posCount = (shipId == null || areaId == null) ? 0L : store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.pos_placement WHERE ship_id = ? AND ship_area_id = ? AND released_at IS NULL",
                Long.class, shipId, areaId);
        return new PlacementDetail(placementId, uuid(row, "offering_id"), shipId, areaId,
                uuid(row, "port_id"), uuid(row, "destination_id"), string(row, "operating_conditions"),
                string(row, "status"), count(row, "revision"), Boolean.TRUE.equals(row.get("operationally_eligible")),
                cruiseIds, winCount, posCount);
    }

    private Map<String, Object> findLocationRow(String criteria, Object... keys) {
        Object[] args = new Object[keys.length + 1];
        args[0] = time.today();
        System.arraycopy(keys, 0, args, 1, keys.length);
        return store.one("SELECT " + LOCATION_FIELDS + " FROM " + LOCATION_FROM + " WHERE " + criteria, args);
    }

    @Transactional
    Location placeOnboard(CorePrincipal actor, UUID ship, OnboardPlacement body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        var vessel = fleet.ship(ship);
        store.state(vessel, "ACTIVE");
        UUID version = required(body.modelVersionId());
        if (!version.equals(uuid(vessel, "model_version_id"))) {
            throw mismatch();
        }
        UUID areaId = required(body.shipAreaId());
        var area = fleet.sameArea(ship, version, areaId);
        UUID offering = required(body.offeringId());
        var offer = store.one("SELECT * FROM casms_core.offering WHERE id = ?", offering);
        String areaType = "ACTIVITY".equals(offer.get("kind")) ? "ACTIVITY_SPACE" : "SERVICE";
        if (!"ACTIVE".equals(area.get("status")) || !areaType.equals(area.get("area_type"))) {
            throw mismatch();
        }
        if (!"ONBOARD".equals(offer.get("location_type")) || "RETIRED".equals(offer.get("status"))) {
            throw error(CONFLICT);
        }
        Integer offerCapacity = (Integer) offer.get("capacity");
        if (offerCapacity != null && (offerCapacity > integer(vessel, "operating_capacity")
                || exceeds(offerCapacity, (Integer) area.get("operating_capacity"))
                || exceeds(offerCapacity, (Integer) area.get("model_capacity")))) {
            throw error(CONFLICT);
        }
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.offering_placement(id, offering_id, ship_id, ship_area_id, operating_conditions,
                    created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, offering, ship, areaId, optional(body.operatingConditions(), 2000), actor.id(), actor.id());
        return findLocation("p.id = ? AND p.ship_id = ?", id, ship);
    }

    private boolean exceeds(int capacity, Integer limit) {
        return limit != null && capacity > limit;
    }

    private Location findLocation(String criteria, Object... keys) {
        Object[] args = new Object[keys.length + 1];
        args[0] = time.today();
        System.arraycopy(keys, 0, args, 1, keys.length);
        return location(store.one("SELECT " + LOCATION_FIELDS + " FROM " + LOCATION_FROM + " WHERE " + criteria, args));
    }

    private Port port(Map<String, Object> row) {
        return new Port(uuid(row, "id"), string(row, "code"), string(row, "name"), string(row, "country_code"));
    }

    private Destination destination(Map<String, Object> row) {
        return new Destination(uuid(row, "id"), uuid(row, "port_id"), string(row, "code"), string(row, "name"),
                string(row, "details"));
    }

    private Location location(Map<String, Object> row) {
        return new Location(uuid(row, "id"), uuid(row, "offering_id"), uuid(row, "ship_id"), uuid(row, "ship_area_id"),
                uuid(row, "port_id"), uuid(row, "destination_id"), string(row, "operating_conditions"),
                Boolean.TRUE.equals(row.get("operationally_eligible")));
    }
}



