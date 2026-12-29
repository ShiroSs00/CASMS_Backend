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
                SELECT v.capacity, v.standard_eligibility, m.code AS model_code
                FROM casms_core.ship_model_version v JOIN casms_core.ship_model m ON m.id = v.model_id
                WHERE v.id = ? AND v.status = 'ACTIVE' AND m.status = 'ACTIVE'
                """, version);
        String eligibility = string(model, "standard_eligibility");
        String modelCode = string(model, "model_code");
        if ("LEGACY_RESTRICTED".equals(eligibility) || "STANDARD_DRAFT".equals(eligibility)) {
            throw error(CONFLICT, "MODEL_NOT_STANDARD_ELIGIBLE", "modelVersionId",
                    "Ship model version is not approved for new ship provisioning (" + eligibility + ").");
        }
        // FS-R12: When strict standard catalog policy is enforced, ONLY approved canonical models are permitted
        var policy = store.one("SELECT strict_standard_provisioning, allowed_standard_model_codes FROM casms_core.fleet_standard_catalog_policy WHERE id = 1");
        if (Boolean.TRUE.equals(policy.get("strict_standard_provisioning"))) {
            var allowedSet = java.util.Arrays.stream(string(policy, "allowed_standard_model_codes").split(","))
                    .map(String::trim).filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.toSet());
            if (!"STANDARD_APPROVED".equals(eligibility) || !allowedSet.contains(modelCode)) {
                throw error(CONFLICT, "STANDARD_CATALOG_MODEL_REQUIRED", "modelVersionId",
                        "Standard catalog mode only permits provisioning from approved canonical models: " + allowedSet);
            }
        }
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
        // FLEET-STANDARD-01.1 (FS-R03 & FS-R04): Strictly enforce full cabin materialization on STANDARD_APPROVED models
        materializeStandardCabins(ship, version, eligibility, capacity, actor.id());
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
        int nextOperatingCapacity = positive(body.operatingCapacity());
        // FS-R13: Enforce operatingCapacity <= model design capacity AND <= total active cabin capacity on standardized ships
        UUID mvId = uuid(row, "model_version_id");
        var mvCap = store.one("SELECT capacity, standard_eligibility FROM casms_core.ship_model_version WHERE id = ?", mvId);
        if (nextOperatingCapacity > integer(mvCap, "capacity")) {
            throw error(CONFLICT, "CAPACITY_EXCEEDS_STANDARD_MODEL", "operatingCapacity",
                    "Operating capacity exceeds model design capacity (" + integer(mvCap, "capacity") + ").");
        }
        if ("STANDARD_APPROVED".equals(string(mvCap, "standard_eligibility"))) {
            Integer activeCabinCap = store.jdbc.queryForObject("""
                    SELECT COALESCE(SUM(ct.max_occupancy), 0)
                    FROM casms_core.ship_cabin sc
                    JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                    WHERE sc.ship_id = ? AND sc.model_version_id = ? AND sc.status = 'ACTIVE'
                    """, Integer.class, id, mvId);
            if (activeCabinCap != null && nextOperatingCapacity > activeCabinCap) {
                throw error(CONFLICT, "CAPACITY_EXCEEDS_STANDARD_MODEL", "operatingCapacity",
                        "Operating capacity (" + nextOperatingCapacity + ") exceeds active cabin capacity (" + activeCabinCap + ").");
            }
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship SET name = ?, operating_capacity = ?, status = ?,
                    cruising_speed_knots = ?, cruising_speed_source = ?,
                    cruising_speed_verified_at = ?, cruising_speed_updated_by = ?,
                    max_speed_knots = ?, max_speed_source = ?, max_speed_verified_at = ?, updated_by = ?
                WHERE id = ? AND revision = ?
                """, text(body.name(), 200), nextOperatingCapacity, required(body.status()).name(),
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
        return FleetAccess.page(store.pageOrdered(
                "a.*, u.username AS manager_username",
                "casms_core.ship_manager_assignment a LEFT JOIN casms_core.app_user u ON u.id = a.manager_user_id",
                "a.ship_id = ?", "reason", "a.effective_from, a.id", filters, ship),
                row -> new Assignment(uuid(row, "id"), uuid(row, "ship_id"), uuid(row, "manager_user_id"),
                        uuid(row, "assigned_by"), instant(row, "assigned_at"), instant(row, "effective_from"),
                        instant(row, "effective_to"), string(row, "assignment_status"), string(row, "reason"),
                        uuid(row, "ended_by"), string(row, "manager_username")));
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
        UUID currentVersion = uuid(fleet.ship(ship), "model_version_id");
        // BUG-BE-03: Search both area name and area code (case/accent insensitive)
        return FleetAccess.page(store.page("a.*, m.code, m.name, m.deck_code, m.area_type",
                "casms_core.ship_area a JOIN casms_core.ship_model_area m ON m.id = a.model_area_id",
                "a.ship_id = ? AND a.model_version_id = ?", java.util.List.of("m.name", "m.code"),
                filters, ship, currentVersion), this::area);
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
                WHERE a.ship_id = ? AND a.model_version_id = ?
                ORDER BY m.deck_code, m.code
                """, ship, versionId).stream().map(r -> new BoundArea(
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
                WHERE sc.ship_id = ? AND sc.model_version_id = ?
                ORDER BY sc.deck_code, sc.code
                """, ship, versionId).stream().map(r -> new BoundCabin(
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

    // --- FLEET-STANDARD-01.1 (FS-R02..FS-R07): Standard Cabin Auto-Materialization & Least-Privilege Cutover ---

    private int materializeStandardCabins(UUID shipId, UUID modelVersionId, String eligibility, int operatingCapacity, UUID actorId) {
        long profileCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_cabin_profile WHERE model_version_id = ?",
                Long.class, modelVersionId);
        boolean mustMaterialize = "STANDARD_APPROVED".equals(eligibility) || profileCount > 0L;
        if (!mustMaterialize) {
            return 0;
        }
        long modelCabinCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_cabin WHERE model_version_id = ?",
                Long.class, modelVersionId);
        if (modelCabinCount <= 0L) {
            throw error(CONFLICT, "MODEL_STRUCTURE_INCOMPLETE", "modelVersionId",
                    "Standardized ship model must define at least one model cabin.");
        }
        var profiles = store.jdbc.queryForList("""
                SELECT p.deck_code, p.model_cabin_code, p.default_cabin_type_id, p.display_room_label,
                       p.approved_min_occupancy, p.approved_max_occupancy, p.approval_status,
                       ct.status AS cabin_type_status, ct.min_occupancy, ct.max_occupancy
                FROM casms_core.ship_model_cabin_profile p
                JOIN casms_core.cabin_type ct ON ct.id = p.default_cabin_type_id
                WHERE p.model_version_id = ?
                ORDER BY p.deck_code ASC, p.display_room_label ASC, p.model_cabin_code ASC
                """, modelVersionId);
        if (profiles.size() != modelCabinCount) {
            throw error(CONFLICT, "CABIN_PROFILE_UNAPPROVED", "modelVersionId",
                    "Standardized ship model is missing cabin profiles for one or more model cabins.");
        }
        int totalApprovedCabinCapacity = 0;
        for (var p : profiles) {
            if (!"APPROVED".equals(string(p, "approval_status"))) {
                throw error(CONFLICT, "CABIN_PROFILE_UNAPPROVED", "modelVersionId",
                        "All model cabin profiles must be APPROVED before provisioning.");
            }
            if (!"ACTIVE".equals(string(p, "cabin_type_status"))) {
                throw error(CONFLICT, "CABIN_TYPE_INACTIVE", "defaultCabinTypeId",
                        "Default cabin type for model cabin " + string(p, "model_cabin_code") + " must be ACTIVE.");
            }
            Integer profMin = (Integer) p.get("approved_min_occupancy");
            Integer profMax = (Integer) p.get("approved_max_occupancy");
            int ctMin = integer(p, "min_occupancy");
            int ctMax = integer(p, "max_occupancy");
            if (profMin == null || profMax == null || profMin != ctMin || profMax != ctMax) {
                throw error(CONFLICT, "OCCUPANCY_MISMATCH_WITH_CABIN_TYPE", "modelVersionId",
                        "Approved profile occupancy must be non-null and match canonical cabin type occupancy.");
            }
            totalApprovedCabinCapacity += profMax;
        }
        if (operatingCapacity > totalApprovedCabinCapacity) {
            throw error(CONFLICT, "CAPACITY_EXCEEDS_STANDARD_MODEL", "operatingCapacity",
                    "Operating capacity (" + operatingCapacity + ") exceeds standardized cabin occupancy capacity ("
                            + totalApprovedCabinCapacity + ").");
        }
        int created = 0;
        for (var p : profiles) {
            created += store.jdbc.update("""
                    INSERT INTO casms_core.ship_cabin(
                        id, ship_id, model_version_id, deck_code, cabin_type_id, code,
                        model_cabin_code, created_by, updated_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), shipId, modelVersionId, string(p, "deck_code"),
                    uuid(p, "default_cabin_type_id"), string(p, "display_room_label"),
                    string(p, "model_cabin_code"), actorId, actorId);
        }
        if (created != modelCabinCount) {
            throw new IllegalStateException("Expected exactly " + modelCabinCount + " materialized cabins, got " + created);
        }
        return created;
    }

    @Transactional(readOnly = true)
    List<ShipModelBindingHistoryEntry> bindingHistory(CorePrincipal actor, UUID shipId) {
        fleet.authorizeShip(actor, shipId);
        fleet.ship(shipId);
        return store.jdbc.queryForList("""
                SELECT b.id, b.ship_id, b.model_version_id, m.code AS model_code, v.version AS model_version,
                       b.binding_state, b.effective_from, b.effective_to, b.cutover_reason, b.revision
                FROM casms_core.ship_model_binding b
                JOIN casms_core.ship_model_version v ON v.id = b.model_version_id
                JOIN casms_core.ship_model m ON m.id = v.model_id
                WHERE b.ship_id = ?
                ORDER BY b.effective_from DESC, b.id DESC
                """, shipId).stream().map(r -> new ShipModelBindingHistoryEntry(
                uuid(r, "id"), uuid(r, "ship_id"), uuid(r, "model_version_id"), string(r, "model_code"),
                integer(r, "model_version"), string(r, "binding_state"),
                instant(r, "effective_from"), instant(r, "effective_to"),
                string(r, "cutover_reason"), count(r, "revision"))).toList();
    }

    @Transactional(readOnly = true)
    ShipModelCutoverDryRun dryRunModelCutover(CorePrincipal actor, UUID shipId, ShipModelCutoverDryRunRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(req);
        UUID targetMvId = required(req.targetModelVersionId());
        return evaluateCutover(shipId, targetMvId, req.targetOperatingCapacity());
    }

    @Transactional
    ShipModelCutoverResult applyModelCutover(CorePrincipal actor, UUID shipId, ShipModelCutoverApplyRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(req);
        if (!"APPLY_SHIP_MODEL_CUTOVER".equals(req.confirmation())) {
            throw error(BAD_REQUEST, "CUTOVER_CONFIRMATION_REQUIRED", "confirmation",
                    "confirmation must equal APPLY_SHIP_MODEL_CUTOVER.");
        }
        String reason = text(req.reason(), 1000);
        UUID targetMvId = required(req.targetModelVersionId());

        // Lock ship schedule advisory lock + target model version (FOR SHARE) + ship row (FOR UPDATE) in deterministic order (FS-R14)
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                "casms-cruise-ship-schedule:" + shipId);
        store.jdbc.queryForList("SELECT id FROM casms_core.ship_model_version WHERE id = ? FOR SHARE", targetMvId);
        var shipRow = store.one("SELECT * FROM casms_core.ship WHERE id = ? FOR UPDATE", shipId);
        store.revision(shipRow, req.revision());

        var eval = evaluateCutover(shipId, targetMvId, req.targetOperatingCapacity());
        if (req.planHash() == null || !req.planHash().equals(eval.planHash())) {
            throw error(CONFLICT, "CUTOVER_PLAN_HASH_MISMATCH", "planHash",
                    "Dry-run planHash does not match current ship/target/dependency fingerprint; re-run dry-run.");
        }
        if (!eval.eligible()) {
            throw error(CONFLICT, eval.blockers().getFirst().code(), "targetModelVersionId",
                    eval.blockers().getFirst().detail());
        }

        // FS-R02 & FS-R14: Bind authenticated actor context and execute cutover exclusively via SECURITY DEFINER DB function
        store.jdbc.queryForObject("SELECT set_config('casms.actor_id', ?, true)", String.class, actor.id().toString());
        var res = store.one("""
                SELECT * FROM casms_core.execute_authorized_ship_model_cutover(?, ?, ?, ?, ?, ?)
                """, shipId, targetMvId, eval.targetOperatingCapacity(), req.revision(), actor.id(), reason);

        return new ShipModelCutoverResult(shipId, eval.shipCode(), uuid(res, "previous_model_version_id"),
                targetMvId, integer(res, "retired_cabins"), integer(res, "retired_areas"),
                integer(res, "materialized_cabins"), integer(res, "materialized_areas"),
                count(res, "new_revision"));
    }

    private ShipModelCutoverDryRun evaluateCutover(UUID shipId, UUID targetMvId, Integer requestedCapacity) {
        var ship = fleet.ship(shipId);
        String shipCode = string(ship, "code");
        long shipRev = count(ship, "revision");
        UUID currentMvId = uuid(ship, "model_version_id");
        int currentCap = integer(ship, "operating_capacity");
        int targetCap = requestedCapacity == null ? currentCap : positive(requestedCapacity);

        List<ShipModelCutoverBlocker> blockers = new java.util.ArrayList<>();
        if ("DECOMMISSIONED".equals(string(ship, "status"))) {
            blockers.add(new ShipModelCutoverBlocker("SHIP_DECOMMISSIONED", "SHIP", shipId, shipCode,
                    "Cannot cut over a decommissioned ship."));
        }
        if (currentMvId.equals(targetMvId)) {
            blockers.add(new ShipModelCutoverBlocker("ALREADY_BOUND_TO_TARGET_MODEL", "SHIP", shipId, shipCode,
                    "Ship is already bound to target model version."));
        }
        boolean previouslyBound = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.ship_model_binding WHERE ship_id = ? AND model_version_id = ?
                )
                """, Boolean.class, shipId, targetMvId));
        if (previouslyBound && !currentMvId.equals(targetMvId)) {
            blockers.add(new ShipModelCutoverBlocker("TARGET_MODEL_PREVIOUSLY_BOUND", "SHIP", shipId, shipCode,
                    "Ship was already bound to this model version previously; create a new model version instead."));
        }

        var mvRows = store.jdbc.queryForList("""
                SELECT v.id, v.status AS version_status, v.capacity, v.standard_eligibility,
                       m.status AS model_status, m.code AS model_code
                FROM casms_core.ship_model_version v
                JOIN casms_core.ship_model m ON m.id = v.model_id
                WHERE v.id = ?
                """, targetMvId);
        int targetModelCabins = 0;
        int targetModelAreas = 0;
        long profileRevSum = 0L;
        if (mvRows.isEmpty() || !"ACTIVE".equals(string(mvRows.getFirst(), "version_status"))
                || !"ACTIVE".equals(string(mvRows.getFirst(), "model_status"))) {
            blockers.add(new ShipModelCutoverBlocker("TARGET_MODEL_NOT_ACTIVE", "SHIP_MODEL_VERSION", targetMvId, null,
                    "Target ship model version does not exist or is not ACTIVE."));
        } else {
            String targetElig = string(mvRows.getFirst(), "standard_eligibility");
            String targetModelCode = string(mvRows.getFirst(), "model_code");
            if (!"STANDARD_APPROVED".equals(targetElig)) {
                blockers.add(new ShipModelCutoverBlocker("MODEL_NOT_STANDARD_ELIGIBLE", "SHIP_MODEL_VERSION",
                        targetMvId, targetModelCode,
                        "Target model version must have standardEligibility=STANDARD_APPROVED (found " + targetElig + ")."));
            }
            int modelCap = integer(mvRows.getFirst(), "capacity");
            if (targetCap > modelCap) {
                blockers.add(new ShipModelCutoverBlocker("CAPACITY_EXCEEDS_STANDARD_MODEL", "SHIP_MODEL_VERSION", targetMvId,
                        targetModelCode,
                        "Target operating capacity (" + targetCap + ") exceeds model design capacity (" + modelCap + ")."));
            }
            targetModelCabins = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.ship_model_cabin WHERE model_version_id = ?",
                    Integer.class, targetMvId);
            targetModelAreas = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.ship_model_area WHERE model_version_id = ?",
                    Integer.class, targetMvId);
            var profAgg = store.one("""
                    SELECT count(*) AS approved_cnt,
                           COALESCE(SUM(p.approved_max_occupancy), 0) AS sum_max,
                           COALESCE(SUM(p.revision), 0) AS rev_sum
                    FROM casms_core.ship_model_cabin_profile p
                    JOIN casms_core.cabin_type ct ON ct.id = p.default_cabin_type_id
                    WHERE p.model_version_id = ?
                      AND p.approval_status = 'APPROVED'
                      AND ct.status = 'ACTIVE'
                      AND p.approved_min_occupancy IS NOT NULL
                      AND p.approved_max_occupancy IS NOT NULL
                      AND p.approved_min_occupancy = ct.min_occupancy
                      AND p.approved_max_occupancy = ct.max_occupancy
                    """, targetMvId);
            int approvedProfiles = integer(profAgg, "approved_cnt");
            int sumMax = integer(profAgg, "sum_max");
            profileRevSum = count(profAgg, "rev_sum");
            if (targetModelCabins <= 0 || approvedProfiles != targetModelCabins) {
                blockers.add(new ShipModelCutoverBlocker("CABIN_PROFILE_UNAPPROVED", "SHIP_MODEL_VERSION", targetMvId,
                        targetModelCode,
                        "All " + targetModelCabins + " model cabins must have APPROVED profiles with valid occupancy (found "
                                + approvedProfiles + ")."));
            } else if (targetCap > sumMax) {
                blockers.add(new ShipModelCutoverBlocker("CAPACITY_EXCEEDS_STANDARD_MODEL", "SHIP_MODEL_VERSION", targetMvId,
                        targetModelCode,
                        "Target operating capacity (" + targetCap + ") exceeds approved cabin capacity (" + sumMax + ")."));
            }
        }

        // FS-R07: Full dependency validation
        // 1. Committed voyages (IN_PROGRESS, APPROVED, PENDING_APPROVAL)
        for (var c : store.jdbc.queryForList("""
                SELECT id, code, status FROM casms_core.cruise
                WHERE ship_id = ? AND status IN ('IN_PROGRESS', 'APPROVED', 'PENDING_APPROVAL')
                ORDER BY departure_at ASC, id ASC
                """, shipId)) {
            blockers.add(new ShipModelCutoverBlocker("COMMITTED_CRUISE_BLOCKER", "CRUISE",
                    uuid(c, "id"), string(c, "code"),
                    "Cruise " + string(c, "code") + " is " + string(c, "status") + " and cannot be silently rebound."));
        }
        // 2. Draft cruises
        for (var c : store.jdbc.queryForList("""
                SELECT id, code FROM casms_core.cruise
                WHERE ship_id = ? AND status = 'DRAFT'
                ORDER BY departure_at ASC, id ASC
                """, shipId)) {
            blockers.add(new ShipModelCutoverBlocker("DRAFT_REPLAN_REQUIRED", "CRUISE",
                    uuid(c, "id"), string(c, "code"),
                    "Draft cruise " + string(c, "code") + " must be replanned or detached before cutover."));
        }
        // 3. Active scheduled maintenance blocks
        for (var m : store.jdbc.queryForList("""
                SELECT id, scope_type FROM casms_core.fleet_maintenance_block
                WHERE ship_id = ? AND status = 'SCHEDULED' AND ends_at > now()
                ORDER BY starts_at ASC, id ASC
                """, shipId)) {
            blockers.add(new ShipModelCutoverBlocker("ACTIVE_MAINTENANCE_BLOCKER", "MAINTENANCE",
                    uuid(m, "id"), string(m, "scope_type"),
                    "Active scheduled maintenance block must be completed or cancelled before cutover."));
        }
        // 4. Active POS placements on ship (must be explicitly released & re-placed on approved target area)
        for (var p : store.jdbc.queryForList("""
                SELECT pp.id, pd.code FROM casms_core.pos_placement pp
                JOIN casms_core.pos_device pd ON pd.id = pp.device_id
                WHERE pp.ship_id = ? AND pp.released_at IS NULL
                ORDER BY pd.code ASC, pp.id ASC
                """, shipId)) {
            blockers.add(new ShipModelCutoverBlocker("ACTIVE_POS_PLACEMENT_BLOCKER", "POS_PLACEMENT",
                    uuid(p, "id"), string(p, "code"),
                    "Active POS placement for device " + string(p, "code") + " must be released before model cutover."));
        }
        // 5. Active onboard offering placements on old ship areas
        for (var op : store.jdbc.queryForList("""
                SELECT id FROM casms_core.offering_placement
                WHERE ship_id = ? AND ship_area_id IS NOT NULL AND status = 'ACTIVE'
                ORDER BY id ASC
                """, shipId)) {
            blockers.add(new ShipModelCutoverBlocker("ACTIVE_OFFERING_PLACEMENT_BLOCKER", "OFFERING_PLACEMENT",
                    uuid(op, "id"), null,
                    "Active onboard offering placement must be retired or remapped to an approved target area before cutover."));
        }
        // 6. Active offline sessions or unclosed voyage sync states
        for (var os : store.jdbc.queryForList("""
                SELECT os.id, c.code FROM casms_core.offline_session os
                JOIN casms_core.cruise c ON c.id = os.cruise_id
                WHERE c.ship_id = ? AND os.status = 'ACTIVE'
                ORDER BY os.id ASC
                """, shipId)) {
            blockers.add(new ShipModelCutoverBlocker("OFFLINE_SYNC_OR_SESSION_BLOCKER", "OFFLINE_SESSION",
                    uuid(os, "id"), string(os, "code"),
                    "Active offline session on cruise " + string(os, "code") + " must be closed/revoked before cutover."));
        }
        for (var cs : store.jdbc.queryForList("""
                SELECT c.id, c.code, css.sync_status FROM casms_core.cruise_sync_state css
                JOIN casms_core.cruise c ON c.id = css.cruise_id
                WHERE c.ship_id = ? AND css.sync_status <> 'CLOSED'
                ORDER BY c.code ASC
                """, shipId)) {
            blockers.add(new ShipModelCutoverBlocker("OFFLINE_SYNC_OR_SESSION_BLOCKER", "CRUISE_SYNC_STATE",
                    uuid(cs, "id"), string(cs, "code"),
                    "Cruise " + string(cs, "code") + " has unclosed offline sync status (" + string(cs, "sync_status") + ")."));
        }
        // 7. Open (unfinalized/unpaid) supplier settlements
        for (var ss : store.jdbc.queryForList("""
                SELECT ss.id, ss.settlement_code, ss.status FROM casms_core.supplier_settlement ss
                JOIN casms_core.cruise c ON c.id = ss.cruise_id
                WHERE c.ship_id = ? AND ss.status NOT IN ('FINALIZED', 'PAID')
                ORDER BY ss.settlement_code ASC
                """, shipId)) {
            blockers.add(new ShipModelCutoverBlocker("OPEN_SETTLEMENT_BLOCKER", "SUPPLIER_SETTLEMENT",
                    uuid(ss, "id"), string(ss, "settlement_code"),
                    "Supplier settlement " + string(ss, "settlement_code") + " is " + string(ss, "status") + "; finalize/settle first."));
        }

        // FS-R15: Fingerprint planHash with exact ordered IDs, revisions, and mappings (not only counts!)
        String profileFingerprint = store.jdbc.queryForList("""
                SELECT id, model_cabin_code, default_cabin_type_id, approved_min_occupancy, approved_max_occupancy, revision
                FROM casms_core.ship_model_cabin_profile
                WHERE model_version_id = ? AND approval_status = 'APPROVED'
                ORDER BY model_cabin_code ASC, id ASC
                """, targetMvId).stream()
                .map(r -> r.get("id") + ":" + r.get("model_cabin_code") + ":" + r.get("default_cabin_type_id")
                        + ":" + r.get("approved_min_occupancy") + "-" + r.get("approved_max_occupancy") + ":" + r.get("revision"))
                .collect(java.util.stream.Collectors.joining(","));
        String cabinFingerprint = store.jdbc.queryForList("""
                SELECT id, code, status, revision FROM casms_core.ship_cabin
                WHERE ship_id = ? AND model_version_id = ?
                ORDER BY id ASC
                """, shipId, currentMvId).stream()
                .map(r -> r.get("id") + ":" + r.get("code") + ":" + r.get("status") + ":" + r.get("revision"))
                .collect(java.util.stream.Collectors.joining(","));
        String areaFingerprint = store.jdbc.queryForList("""
                SELECT id, model_area_id, status, revision FROM casms_core.ship_area
                WHERE ship_id = ? AND model_version_id = ?
                ORDER BY id ASC
                """, shipId, currentMvId).stream()
                .map(r -> r.get("id") + ":" + r.get("model_area_id") + ":" + r.get("status") + ":" + r.get("revision"))
                .collect(java.util.stream.Collectors.joining(","));
        String blockerFingerprint = blockers.stream()
                .map(b -> b.code() + ":" + b.entityType() + ":" + b.entityId())
                .collect(java.util.stream.Collectors.joining(","));
        String planHash = sha256Hex(shipId + "|" + shipRev + "|" + currentMvId + "|" + targetMvId + "|" + targetCap
                + "|" + profileRevSum + "|" + targetModelCabins + "|" + targetModelAreas
                + "|P=" + profileFingerprint + "|C=" + cabinFingerprint + "|A=" + areaFingerprint + "|B=" + blockerFingerprint);

        return new ShipModelCutoverDryRun(shipId, shipCode, shipRev, currentMvId, targetMvId,
                currentCap, targetCap, targetModelCabins, targetModelAreas,
                blockers.isEmpty(), List.copyOf(blockers), planHash);
    }

    private static String sha256Hex(String input) {
        try {
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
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

