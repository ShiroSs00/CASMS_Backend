package com.casms.coreiam;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.FleetDtos.*;
import static com.casms.coreiam.FleetDtos.Capability.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

@Service
class FleetShips {
    private static final String STAFF_ASSIGNED_SHIP_FILTER = """
            EXISTS (
                SELECT 1 FROM casms_core.cruise c
                JOIN casms_core.cruise_manager cm ON cm.cruise_id = c.id
                WHERE c.ship_id = ship.id AND cm.manager_user_id = ?
                  AND cm.assignment_type = 'STAFF_MANAGER' AND cm.active = true
            )
            """;
    private final CatalogStore store;
    private final FleetAccess fleet;
    private final FleetModels models;
    private final ObjectMapper json;

    FleetShips(CatalogStore store, FleetAccess fleet, FleetModels models, ObjectMapper json) {
        this.store = store;
        this.fleet = fleet;
        this.models = models;
        this.json = json;
    }

    @Transactional(readOnly = true)
    Page<Ship> list(CorePrincipal actor, Map<String, String> filters) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        if (actor.role() == SHIP_MANAGER) {
            return FleetAccess.page(store.page("*", "casms_core.ship", "casms_core.manages_ship(?, id)", List.of("name", "code"), filters, actor.id()), this::ship);
        }
        if (actor.role() == STAFF_MANAGER) {
            return FleetAccess.page(store.page("*", "casms_core.ship", STAFF_ASSIGNED_SHIP_FILTER, List.of("name", "code"), filters, actor.id()), this::ship);
        }
        return FleetAccess.page(store.page("*", "casms_core.ship", "true", List.of("name", "code"), filters), this::ship);
    }

    @Transactional(readOnly = true)
    Ship read(CorePrincipal actor, UUID id) {
        fleet.authorizeShip(actor, id);
        return ship(fleet.ship(id));
    }

    @Transactional
    Ship provision(CorePrincipal actor, ShipCreate body) {
        fleet.requireCapabilities(actor, SHIP_PROVISION, SHIP_MANAGER_ASSIGN);
        UUID version = required(body.modelVersionId());
        var model = store.one("""
                SELECT v.capacity FROM casms_core.ship_model_version v JOIN casms_core.ship_model m ON m.id = v.model_id
                WHERE v.id = ? AND v.status = 'ACTIVE' AND m.status = 'ACTIVE'
                """, version);
        int capacity = positive(body.operatingCapacity());
        if (capacity > integer(model, "capacity")) {
            throw error(CONFLICT);
        }
        UUID ship = UUID.randomUUID();
        // R2-F02: SHIP_MANAGER always self-provisions; never trust an arbitrary client-supplied managerUserId.
        if (body.managerUserId() != null && !body.managerUserId().equals(actor.id())) {
            throw error(FORBIDDEN);
        }
        UUID manager = actor.id();
        String reason = (body.reason() == null || body.reason().isBlank())
                ? "Self-provisioned initial ship assignment"
                : text(body.reason(), 1000);
        BigDecimal speedKnots = validateSpeed(body.cruisingSpeedKnots());
        String speedSource = optional(body.cruisingSpeedSource(), 200);
        BigDecimal maxSpeedKnots = validateSpeed(body.maxSpeedKnots());
        String maxSpeedSource = optional(body.maxSpeedSource(), 200);
        validateSpeedCoherence(speedKnots, speedSource, maxSpeedKnots, maxSpeedSource);
        OffsetDateTime nowTs = databaseTime();
        OffsetDateTime cruisingVerifiedAt = speedKnots != null ? nowTs : null;
        UUID cruisingUpdatedBy = speedKnots != null ? actor.id() : null;
        OffsetDateTime maxSpeedVerifiedAt = maxSpeedKnots != null ? nowTs : null;
        store.jdbc.update("""
                INSERT INTO casms_core.ship(id, code, name, model_version_id, registration_number, registration_country,
                    operating_capacity, cruising_speed_knots, cruising_speed_source,
                    cruising_speed_verified_at, cruising_speed_updated_by,
                    max_speed_knots, max_speed_source, max_speed_verified_at, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, ship, code(body.code()), text(body.name(), 200), version, registrationNumber(body.registrationNumber()),
                country(body.registrationCountry()), capacity, speedKnots, speedSource,
                cruisingVerifiedAt, cruisingUpdatedBy,
                maxSpeedKnots, maxSpeedSource, maxSpeedVerifiedAt, actor.id(), actor.id());
        verifyManager(manager);
        assign(ship, manager, actor.id(), reason, databaseTime());
        store.jdbc.update("""
                INSERT INTO casms_core.ship_area(ship_id, model_version_id, model_area_id, operating_capacity, updated_by)
                SELECT ?, a.model_version_id, a.id, CASE WHEN a.capacity IS NOT NULL THEN least(a.capacity, ?) END, ?
                FROM casms_core.ship_model_area a WHERE a.model_version_id = ?
                """, ship, capacity, actor.id(), version);
        return ship(fleet.ship(ship));
    }

    @Transactional
    Ship edit(CorePrincipal actor, UUID id, ShipPatch body) {
        fleet.lockShip(actor, id);
        var row = fleet.ship(id);
        store.revision(row, body.revision());
        // Preserve existing cruising & verified max speed when omitted from patch (never backfill max from cruising!)
        BigDecimal existingSpeed = (BigDecimal) row.get("cruising_speed_knots");
        String existingSpeedSource = string(row, "cruising_speed_source");
        BigDecimal nextSpeed = body.cruisingSpeedKnots() != null
                ? validateSpeed(body.cruisingSpeedKnots())
                : existingSpeed;
        boolean cruisingSpeedValueChanged = body.cruisingSpeedKnots() != null
                && (existingSpeed == null || existingSpeed.compareTo(nextSpeed) != 0);
        String nextSpeedSource;
        if (body.cruisingSpeedSource() != null) {
            nextSpeedSource = optional(body.cruisingSpeedSource(), 200);
        } else if (cruisingSpeedValueChanged) {
            // Changing cruisingSpeedKnots requires fresh explicit provenance source (R1-04)
            throw error(BAD_REQUEST);
        } else {
            nextSpeedSource = existingSpeedSource;
        }
        BigDecimal nextMaxSpeed = body.maxSpeedKnots() != null
                ? validateSpeed(body.maxSpeedKnots())
                : (BigDecimal) row.get("max_speed_knots");
        String nextMaxSpeedSource = body.maxSpeedSource() != null
                ? optional(body.maxSpeedSource(), 200)
                : string(row, "max_speed_source");
        if (body.cruisingSpeedKnots() != null || body.cruisingSpeedSource() != null) {
            validateSpeedCoherence(nextSpeed, nextSpeedSource, nextMaxSpeed, nextMaxSpeedSource);
        } else {
            // Preserve omitted legacy cruising speed even if unsourced when unrelated fields are edited
            if (nextMaxSpeed != null && (nextMaxSpeedSource == null || nextMaxSpeedSource.isBlank())) {
                throw error(BAD_REQUEST);
            }
            if (nextSpeed != null && nextMaxSpeed != null && nextSpeed.compareTo(nextMaxSpeed) > 0) {
                throw error(BAD_REQUEST);
            }
        }
        boolean cruisingUpdated = body.cruisingSpeedKnots() != null || body.cruisingSpeedSource() != null;
        Object nextCruisingVerifiedAt = cruisingUpdated ? databaseTime() : row.get("cruising_speed_verified_at");
        Object nextCruisingUpdatedBy = cruisingUpdated ? actor.id() : row.get("cruising_speed_updated_by");
        Object nextMaxVerifiedAt = body.maxSpeedKnots() != null
                ? databaseTime()
                : row.get("max_speed_verified_at");
        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship SET name = ?, operating_capacity = ?, status = ?,
                    cruising_speed_knots = ?, cruising_speed_source = ?,
                    cruising_speed_verified_at = ?, cruising_speed_updated_by = ?,
                    max_speed_knots = ?, max_speed_source = ?, max_speed_verified_at = ?, updated_by = ?
                WHERE id = ? AND revision = ?
                """, text(body.name(), 200), positive(body.operatingCapacity()), required(body.status()).name(),
                nextSpeed, nextSpeedSource, nextCruisingVerifiedAt, nextCruisingUpdatedBy,
                nextMaxSpeed, nextMaxSpeedSource, nextMaxVerifiedAt,
                actor.id(), id, body.revision()));
        return ship(fleet.ship(id));
    }

    /**
     * SC01-F: Narrow OPS reference planning-speed governance (cruising_speed_knots + source + audit).
     * Never grants broad OPS fleet write; STAFF_MANAGER and non-OPS roles are strictly denied (403).
     * Never infers max_speed_knots or mutates already-approved cruise snapshots / actual events.
     */
    @Transactional
    Ship updatePlanningSpeed(CorePrincipal actor, UUID id, ShipPlanningSpeedPatch body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        if (body == null || body.revision() == null) {
            throw error(BAD_REQUEST);
        }
        var row = store.one("SELECT * FROM casms_core.ship WHERE id = ? FOR UPDATE", id);
        if ("DECOMMISSIONED".equals(string(row, "status"))) {
            throw error(CONFLICT);
        }
        store.revision(row, body.revision());
        BigDecimal nextSpeed = validateSpeed(body.cruisingSpeedKnots());
        if (nextSpeed == null) {
            throw error(BAD_REQUEST);
        }
        String nextSource = text(body.cruisingSpeedSource(), 200);
        String reason = optional(body.reason(), 500);
        BigDecimal existingMax = (BigDecimal) row.get("max_speed_knots");
        String existingMaxSource = string(row, "max_speed_source");
        validateSpeedCoherence(nextSpeed, nextSource, existingMax, existingMaxSource);
        OffsetDateTime now = databaseTime();
        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship
                SET cruising_speed_knots = ?,
                    cruising_speed_source = ?,
                    cruising_speed_verified_at = ?,
                    cruising_speed_updated_by = ?,
                    cruising_speed_update_reason = ?,
                    updated_by = ?
                WHERE id = ? AND revision = ?
                """, nextSpeed, nextSource, now, actor.id(), reason, actor.id(), id, body.revision()));
        return ship(fleet.ship(id));
    }

    @Transactional
    Ship reassign(CorePrincipal actor, UUID id, ManagerChange body) {
        fleet.requireCapabilities(actor, SHIP_MANAGER_REASSIGN);
        var ship = fleet.ship(id);
        store.revision(ship, body.revision());
        var assignment = currentAssignment(id);
        UUID manager = required(body.managerUserId());
        verifyManager(manager);
        if (manager.equals(uuid(assignment, "manager_user_id"))) {
            throw error(CONFLICT);
        }
        String reason = text(body.reason(), 1000);
        OffsetDateTime at = databaseTime();
        closeAssignment(id, actor.id(), at);
        assign(id, manager, actor.id(), reason, at);
        store.changed(store.jdbc.update("UPDATE casms_core.ship SET updated_by = ? WHERE id = ? AND revision = ?",
                actor.id(), id, body.revision()));
        return ship(fleet.ship(id));
    }

    @Transactional
    Ship decommission(CorePrincipal actor, UUID id, Decommission body) {
        fleet.requireCapabilities(actor, SHIP_DECOMMISSION);
        var ship = fleet.ship(id);
        store.revision(ship, body.revision());
        if ("DECOMMISSIONED".equals(ship.get("status"))) {
            throw error(CONFLICT);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship SET status = 'DECOMMISSIONED', decommission_reason = ?, updated_by = ?
                WHERE id = ? AND revision = ?
                """, text(body.reason(), 1000), actor.id(), id, body.revision()));
        closeAssignment(id, actor.id(), databaseTime());
        return ship(fleet.ship(id));
    }

    @Transactional(readOnly = true)
    Page<Assignment> history(CorePrincipal actor, UUID ship, Map<String, String> filters) {
        store.authorize(actor, OPERATIONS_MANAGER, SHIP_MANAGER);
        if (actor.role() == SHIP_MANAGER) {
            fleet.assigned(actor, ship);
        }
        fleet.ship(ship);
        return FleetAccess.page(store.pageOrdered("*", "casms_core.ship_manager_assignment", "ship_id = ?", "reason",
                "effective_from, id", filters, ship), row -> new Assignment(uuid(row, "id"), uuid(row, "ship_id"), uuid(row, "manager_user_id"),
                uuid(row, "assigned_by"), instant(row, "assigned_at"), instant(row, "effective_from"),
                instant(row, "effective_to"), string(row, "assignment_status"), string(row, "reason"),
                uuid(row, "ended_by")));
    }

    @Transactional(readOnly = true)
    java.util.List<ModelDeck> decks(CorePrincipal actor, UUID ship) {
        fleet.authorizeShip(actor, ship);
        UUID version = uuid(fleet.ship(ship), "model_version_id");
        return store.jdbc.query("""
                SELECT code, name, ordinal FROM casms_core.ship_model_deck WHERE model_version_id = ? ORDER BY ordinal
                """, (rs, n) -> new ModelDeck(rs.getString("code"), rs.getString("name"), rs.getInt("ordinal")), version);
    }

    @Transactional(readOnly = true)
    Page<Area> areas(CorePrincipal actor, UUID ship, Map<String, String> filters) {
        fleet.authorizeShip(actor, ship);
        fleet.ship(ship);
        return FleetAccess.page(store.page("a.*, m.code, m.name, m.deck_code, m.area_type",
                "casms_core.ship_area a JOIN casms_core.ship_model_area m ON m.id = a.model_area_id",
                "a.ship_id = ?", "m.name", filters, ship), this::area);
    }

    @Transactional(readOnly = true)
    AreaDetail readArea(CorePrincipal actor, UUID ship, UUID areaId) {
        fleet.authorizeShip(actor, ship);
        UUID version = uuid(fleet.ship(ship), "model_version_id");
        var row = store.one("""
                SELECT a.*, m.code, m.deck_code, m.name, m.area_type, m.capacity AS model_capacity,
                       m.geometry::text AS geometry
                FROM casms_core.ship_area a
                JOIN casms_core.ship_model_area m ON m.id = a.model_area_id
                WHERE a.id = ? AND a.ship_id = ? AND a.model_version_id = ?
                """, areaId, ship, version);
        long placements = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.offering_placement WHERE ship_area_id = ? AND ship_id = ?",
                Long.class, areaId, ship);
        long activePos = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.pos_placement WHERE ship_area_id = ? AND ship_id = ? AND released_at IS NULL",
                Long.class, areaId, ship);
        Integer opCap = (Integer) row.get("operating_capacity");
        return new AreaDetail(uuid(row, "id"), uuid(row, "ship_id"), uuid(row, "model_version_id"),
                uuid(row, "model_area_id"), string(row, "code"), string(row, "deck_code"), string(row, "name"),
                AreaType.valueOf(string(row, "area_type")), (Integer) row.get("model_capacity"), opCap,
                opCap != null, Boolean.TRUE.equals(row.get("exclusive_occupancy")),
                AreaStatus.valueOf(string(row, "status")), count(row, "revision"),
                parseJson(string(row, "geometry")), placements, activePos);
    }

    @Transactional
    Area editArea(CorePrincipal actor, UUID ship, UUID area, AreaPatch body) {
        fleet.lockShip(actor, ship);
        UUID version = uuid(fleet.ship(ship), "model_version_id");
        var row = fleet.sameArea(ship, version, area);
        store.revision(row, body.revision());
        boolean exclusive = body.exclusiveOccupancy() != null
                ? body.exclusiveOccupancy()
                : Boolean.TRUE.equals(row.get("exclusive_occupancy"));
        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship_area SET operating_capacity = ?, exclusive_occupancy = ?, status = ?, updated_by = ?
                WHERE id = ? AND ship_id = ? AND revision = ?
                """, optionalPositive(body.operatingCapacity()), exclusive, required(body.status()).name(),
                actor.id(), area, ship, body.revision()));
        return area(fleet.sameArea(ship, version, area));
    }

    @Transactional(readOnly = true)
    ShipModelBinding modelBinding(CorePrincipal actor, UUID ship) {
        fleet.authorizeShip(actor, ship);
        var s = fleet.ship(ship);
        UUID versionId = uuid(s, "model_version_id");
        var mv = store.one("""
                SELECT v.id, v.model_id, v.version, v.coordinate_system, v.coordinate_unit, v.model_units_per_meter,
                       m.code AS model_code,
                       EXISTS (SELECT 1 FROM casms_core.ship_model_version_asset va
                               WHERE va.model_version_id = v.id) AS binary_asset_available
                FROM casms_core.ship_model_version v
                JOIN casms_core.ship_model m ON m.id = v.model_id
                WHERE v.id = ?
                """, versionId);
        UUID modelId = uuid(mv, "model_id");
        boolean binaryAvailable = Boolean.TRUE.equals(mv.get("binary_asset_available"));
        String assetUrl = binaryAvailable ? "/api/ship-models/" + modelId + "/versions/" + versionId + "/asset" : null;
        var deckList = decks(actor, ship);
        List<BoundArea> boundAreas = store.jdbc.queryForList("""
                SELECT a.id, a.model_area_id, m.code, m.deck_code, m.name, m.area_type,
                       m.capacity AS model_capacity, a.operating_capacity, a.exclusive_occupancy, a.status,
                       m.geometry::text AS geometry
                FROM casms_core.ship_area a
                JOIN casms_core.ship_model_area m ON m.id = a.model_area_id
                WHERE a.ship_id = ?
                ORDER BY m.deck_code, m.code
                """, ship).stream().map(r -> new BoundArea(
                uuid(r, "id"), uuid(r, "model_area_id"), string(r, "code"), string(r, "deck_code"),
                string(r, "name"), AreaType.valueOf(string(r, "area_type")), (Integer) r.get("model_capacity"),
                (Integer) r.get("operating_capacity"), Boolean.TRUE.equals(r.get("exclusive_occupancy")),
                AreaStatus.valueOf(string(r, "status")), parseJson(string(r, "geometry")))).toList();
        List<BoundCabin> boundCabins = store.jdbc.queryForList("""
                SELECT sc.id, sc.code, sc.model_cabin_code, sc.deck_code, sc.cabin_type_id,
                       ct.code AS cabin_type_code, ct.min_occupancy, ct.max_occupancy, sc.status,
                       mc.geometry::text AS geometry
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                LEFT JOIN casms_core.ship_model_cabin mc
                  ON mc.model_version_id = sc.model_version_id
                 AND mc.deck_code = sc.deck_code
                 AND mc.code = sc.model_cabin_code
                WHERE sc.ship_id = ?
                ORDER BY sc.deck_code, sc.code
                """, ship).stream().map(r -> new BoundCabin(
                uuid(r, "id"), string(r, "code"), string(r, "model_cabin_code"), string(r, "deck_code"),
                uuid(r, "cabin_type_id"), string(r, "cabin_type_code"), integer(r, "min_occupancy"),
                integer(r, "max_occupancy"), string(r, "status"),
                r.get("geometry") == null ? null : parseJson(string(r, "geometry")))).toList();
        return new ShipModelBinding(ship, string(s, "code"), modelId, string(mv, "model_code"),
                versionId, integer(mv, "version"), binaryAvailable, assetUrl,
                string(mv, "coordinate_system"), string(mv, "coordinate_unit"),
                (BigDecimal) mv.get("model_units_per_meter"),
                models.versionCompleteness(versionId, ship),
                deckList, boundAreas, boundCabins);
    }

    /**
     * SC-BE05: Minimal authorized read projection of model cabins on a ship's model version
     * joined with existing physical ship_cabin bindings (no duplicate cabin master).
     */
    @Transactional(readOnly = true)
    List<ModelCabinCandidate> modelCabinCandidates(CorePrincipal actor, UUID ship) {
        fleet.authorizeShip(actor, ship);
        var s = fleet.ship(ship);
        UUID versionId = uuid(s, "model_version_id");
        return store.jdbc.queryForList("""
                SELECT mc.code AS model_cabin_code, mc.name, mc.deck_code,
                       sc.id AS bound_ship_cabin_id, sc.code AS bound_physical_code,
                       sc.cabin_type_id AS bound_cabin_type_id, sc.status AS bound_status
                FROM casms_core.ship_model_cabin mc
                LEFT JOIN casms_core.ship_cabin sc
                  ON sc.ship_id = ?
                 AND sc.model_version_id = mc.model_version_id
                 AND sc.deck_code = mc.deck_code
                 AND sc.model_cabin_code = mc.code
                WHERE mc.model_version_id = ?
                ORDER BY mc.deck_code ASC, mc.code ASC
                """, ship, versionId).stream().map(r -> {
            UUID boundId = uuid(r, "bound_ship_cabin_id");
            return new ModelCabinCandidate(
                    string(r, "model_cabin_code"), string(r, "name"), string(r, "deck_code"),
                    boundId != null, boundId, string(r, "bound_physical_code"),
                    uuid(r, "bound_cabin_type_id"), string(r, "bound_status"));
        }).toList();
    }

    private JsonNode parseJson(String raw) {
        if (raw == null) return null;
        try {
            return json.readTree(raw);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Stored geometry JSON is invalid", ex);
        }
    }

    private void verifyManager(UUID id) {
        if (!Boolean.TRUE.equals(store.jdbc.queryForObject(
                "SELECT casms_core.actor_has_role(?, 'SHIP_MANAGER')", Boolean.class, id))) {
            throw error(CONFLICT);
        }
    }

    private void assign(UUID ship, UUID manager, UUID actor, String reason, OffsetDateTime when) {
        store.jdbc.update("""
                INSERT INTO casms_core.ship_manager_assignment(ship_id, manager_user_id, assigned_by,
                    effective_from, reason) VALUES (?, ?, ?, ?, ?)
                """, ship, manager, actor, when, reason);
    }

    private void closeAssignment(UUID ship, UUID actor, OffsetDateTime when) {
        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship_manager_assignment SET effective_to = ?, ended_by = ?, assignment_status = 'CLOSED'
                WHERE ship_id = ? AND assignment_status = 'ACTIVE'
                """, when, actor, ship));
    }

    private Map<String, Object> currentAssignment(UUID id) {
        return store.one("SELECT * FROM casms_core.ship_manager_assignment WHERE ship_id = ? AND assignment_status = 'ACTIVE'", id);
    }

    private OffsetDateTime databaseTime() {
        return store.jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class);
    }

    private static BigDecimal validateSpeed(BigDecimal knots) {
        if (knots == null) return null;
        if (knots.compareTo(BigDecimal.ZERO) <= 0 || knots.compareTo(BigDecimal.valueOf(60)) > 0) {
            throw error(BAD_REQUEST);
        }
        // Reject fractional precision finer than numeric(6,2) so tiny values like 0.001 never silently round to 0.00
        if (knots.stripTrailingZeros().scale() > 2) {
            throw error(BAD_REQUEST);
        }
        return knots;
    }

    private static void validateSpeedCoherence(BigDecimal cruising, String cruisingSource, BigDecimal max, String maxSource) {
        if (max != null && (maxSource == null || maxSource.isBlank())) {
            throw error(BAD_REQUEST);
        }
        if (cruising != null && (cruisingSource == null || cruisingSource.isBlank())) {
            throw error(BAD_REQUEST);
        }
        if (cruising != null && max != null && cruising.compareTo(max) > 0) {
            throw error(BAD_REQUEST);
        }
    }

    private Ship ship(Map<String, Object> row) {
        return new Ship(uuid(row, "id"), string(row, "code"), string(row, "name"), uuid(row, "model_version_id"),
                string(row, "registration_number"), string(row, "registration_country"), integer(row, "operating_capacity"),
                string(row, "status"), count(row, "revision"), string(row, "decommission_reason"),
                (BigDecimal) row.get("cruising_speed_knots"), string(row, "cruising_speed_source"),
                instant(row, "cruising_speed_verified_at"), uuid(row, "cruising_speed_updated_by"),
                string(row, "cruising_speed_update_reason"),
                (BigDecimal) row.get("max_speed_knots"), string(row, "max_speed_source"),
                instant(row, "max_speed_verified_at"));
    }

    private Area area(Map<String, Object> row) {
        return new Area(uuid(row, "id"), uuid(row, "ship_id"), uuid(row, "model_version_id"), uuid(row, "model_area_id"),
                string(row, "code"), string(row, "deck_code"), string(row, "name"), AreaType.valueOf(string(row, "area_type")),
                (Integer) row.get("operating_capacity"), AreaStatus.valueOf(string(row, "status")), count(row, "revision"));
    }
}

