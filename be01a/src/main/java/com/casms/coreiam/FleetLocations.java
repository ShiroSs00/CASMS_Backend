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
            p.*, o.name AS offering_name, o.code AS offering_code, o.source_type AS offering_source_type,
            p.availability_windows_json::text AS availability_windows_text, d.port_id, (o.status = 'ACTIVE' AND (p.ship_id IS NULL OR s.status = 'ACTIVE' AND a.status = 'ACTIVE'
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
        // BUG-BE-05: Support optional status filter (ACTIVE | RETIRED) without breaking CatalogStore query param check
        var clean = new java.util.HashMap<>(filters == null ? Map.of() : filters);
        String statusParam = clean.remove("status");
        if (statusParam != null && !statusParam.isBlank()) {
            String norm = statusParam.trim().toUpperCase(java.util.Locale.ROOT);
            if (!java.util.Set.of("ACTIVE", "RETIRED").contains(norm)) {
                throw error(BAD_REQUEST, "INVALID_PORT_STATUS", "status", "status must be ACTIVE or RETIRED.");
            }
            return FleetAccess.page(store.page("*", "casms_core.port", "status = ?", List.of("name", "code"), clean, norm),
                    this::port);
        }
        return FleetAccess.page(store.page("*", "casms_core.port", "true", List.of("name", "code"), clean), this::port);
    }

    @Transactional
    Port createPort(CorePrincipal actor, PortCreate body) {
        store.lock(actor, OPERATIONS_MANAGER);
        // BE-05: Validate port country code with contextual error code/field instead of ship registration error
        String rawCountry = body.countryCode() == null ? "" : body.countryCode().trim().toUpperCase(java.util.Locale.ROOT);
        if (!rawCountry.matches("^[A-Z]{2}$")) {
            throw new CatalogRuleViolation(BAD_REQUEST, "INVALID_PORT_COUNTRY", "countryCode",
                    "Port country code must be a 2-letter ISO code (e.g. VN).", Map.of());
        }
        UUID port = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.port(id, code, name, country_code, created_by) VALUES (?, ?, ?, ?, ?)
                """, port, code(body.code()), text(body.name(), 200), rawCountry, actor.id());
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
    Page<OfferingPlacementCandidate> onboardCandidates(CorePrincipal actor, UUID ship, UUID modelVersionId,
                                                       UUID shipAreaId, Map<String, String> filters) {
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER);
        UUID requiredShip = required(ship);
        UUID requiredVersion = required(modelVersionId);
        UUID requiredArea = required(shipAreaId);
        var vessel = fleet.ship(requiredShip);
        store.state(vessel, "ACTIVE");
        if (!requiredVersion.equals(uuid(vessel, "model_version_id"))) {
            throw mismatch();
        }
        var area = fleet.sameArea(requiredShip, requiredVersion, requiredArea);
        if (!"ACTIVE".equals(area.get("status"))) {
            throw mismatch();
        }
        String areaType = string(area, "area_type");
        String targetKind = "ACTIVITY_SPACE".equals(areaType) ? "ACTIVITY"
                : ("SERVICE".equals(areaType) ? "SERVICE" : null);

        Map<String, String> clean = filters == null ? new java.util.HashMap<>() : new java.util.HashMap<>(filters);
        clean.remove("modelVersionId");
        clean.remove("shipAreaId");

        if (targetKind == null) {
            var empty = store.pageOrdered("o.id", "casms_core.offering o", "false",
                    List.of("o.name", "o.code"), "o.name ASC, o.id ASC", clean);
            return new Page<>(List.of(), 0L, empty.page(), empty.size());
        }

        int shipCap = integer(vessel, "operating_capacity");
        Integer areaCap = (Integer) area.get("operating_capacity");
        Integer modelCap = (Integer) area.get("model_capacity");

        String fields = """
                o.id, o.code, o.name, o.kind, o.location_type, o.status, o.capacity,
                o.source_type, o.supplier_id, sp.name AS supplier_name
                """;
        String from = """
                casms_core.offering o
                LEFT JOIN casms_core.supplier sp ON sp.id = o.supplier_id
                """;
        String where = """
                o.location_type = 'ONBOARD'
                AND o.status <> 'RETIRED'
                AND o.kind = ?
                AND (o.source_type = 'SHIP_INCLUDED'
                     OR (o.source_type = 'SUPPLIER' AND sp.kind = 'SERVICE_ACTIVITY' AND sp.status = 'ACTIVE'))
                AND (o.capacity IS NULL OR (
                     o.capacity <= ?
                     AND (CAST(? AS integer) IS NULL OR o.capacity <= CAST(? AS integer))
                     AND (CAST(? AS integer) IS NULL OR o.capacity <= CAST(? AS integer))))
                """;
        return FleetAccess.page(store.pageOrdered(fields, from, where, List.of("o.name", "o.code"),
                "o.name ASC, o.id ASC", clean, targetKind, shipCap, areaCap, areaCap, modelCap, modelCap),
                this::candidate);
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
        // SC-BE02 canonical lock order: lock referencing cruises ORDER BY id ASC FIRST to serialize with approveCruise()!
        store.jdbc.queryForList("""
                SELECT id FROM casms_core.cruise
                WHERE id IN (SELECT DISTINCT cruise_id FROM casms_core.cruise_offering WHERE placement_id = ?)
                ORDER BY id ASC FOR UPDATE
                """, UUID.class, placementId);
        var row = store.one("SELECT *, availability_windows_json::text AS availability_windows_text FROM casms_core.offering_placement WHERE id = ? AND ship_id = ? FOR UPDATE",
                placementId, ship);
        store.revision(row, body.revision());
        if (!"ACTIVE".equals(string(row, "status"))) throw error(CONFLICT);
        var committed = committedCruiseBlockersForPlacement(placementId);
        if (!committed.isEmpty()) {
            throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                    "Cannot modify placement referenced by APPROVED or IN_PROGRESS cruises", committed);
        }

        // Omitted availabilityMode preserves existing structured availability (V37 backward compatibility!)
        AvailabilityMode nextMode;
        String nextTz;
        String nextWinJson;
        String nextNotes;
        List<DailyAvailabilityWindow> nextWindows;
        if (body.availabilityMode() == null) {
            nextMode = parseAvailabilityMode(string(row, "availability_mode"));
            nextTz = string(row, "availability_timezone") != null ? string(row, "availability_timezone") : PlacementAvailabilityValidator.DEFAULT_TIMEZONE;
            nextWinJson = string(row, "availability_windows_text");
            nextWindows = PlacementAvailabilityValidator.parseStoredWindows(nextWinJson);
            nextNotes = body.availabilityNotes() != null ? optional(body.availabilityNotes(), 2000) : string(row, "availability_notes");
        } else {
            var validated = PlacementAvailabilityValidator.validateAndNormalize(
                    body.availabilityMode(), body.availabilityTimezone(), body.availabilityWindows());
            nextMode = validated.mode();
            nextTz = validated.timezone();
            nextWinJson = validated.windowsJson();
            nextWindows = validated.windows();
            nextNotes = body.availabilityNotes() != null ? optional(body.availabilityNotes(), 2000)
                    : (nextMode == AvailabilityMode.UNCONFIGURED ? null : string(row, "availability_notes"));
        }

        // SC-BE02: Never allow a placement update to silently invalidate a PENDING_APPROVAL cruise!
        List<ImpactedDraftWindow> pendingImpacts = findImpactedWindows(placementId, nextMode, nextTz, nextWindows, "PENDING_APPROVAL");
        if (!pendingImpacts.isEmpty()) {
            var blockers = pendingImpacts.stream().map(w -> new IamRuleViolationException.OperationalBlocker(
                    "CRUISE", w.cruiseId(), w.cruiseCode(), "OFFERING_WINDOW", w.cruiseStatus(),
                    "Proposed availability invalidates window " + w.windowId() + " on PENDING_APPROVAL cruise " + w.cruiseCode() + ": " + w.explanation()))
                    .toList();
            throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                    "Cannot modify placement availability because it invalidates windows on PENDING_APPROVAL cruises", blockers);
        }

        String nextOpCond = body.operatingConditions() != null
                ? optional(body.operatingConditions(), 2000)
                : string(row, "operating_conditions");
        store.changed(store.jdbc.update("""
                UPDATE casms_core.offering_placement
                SET operating_conditions = ?,
                    availability_mode = ?,
                    availability_timezone = ?,
                    availability_windows_json = CAST(? AS jsonb),
                    availability_notes = ?,
                    updated_by = ?,
                    updated_at = now()
                WHERE id = ? AND ship_id = ? AND revision = ?
                """, nextOpCond, nextMode.name(), nextTz, nextWinJson, nextNotes,
                actor.id(), placementId, ship, body.revision()));
        return toPlacementDetail(findLocationRow("p.id = ? AND p.ship_id = ?", placementId, ship));
    }

    @Transactional
    PlacementDetail retireOnboardPlacement(CorePrincipal actor, UUID ship, UUID placementId, PlacementRetire body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        fleet.ship(ship);
        required(body);
        // BE-R3-12: Lock referenced cruises first in deterministic order, block on PENDING_APPROVAL/APPROVED/IN_PROGRESS,
        // and clean orphaned pos_device_offering_scope entries on retire
        store.jdbc.queryForList("""
                SELECT c.id FROM casms_core.cruise c
                WHERE c.id IN (SELECT co.cruise_id FROM casms_core.cruise_offering co WHERE co.placement_id = ?)
                ORDER BY c.id FOR UPDATE
                """, UUID.class, placementId);
        var row = store.one("SELECT * FROM casms_core.offering_placement WHERE id = ? AND ship_id = ? FOR UPDATE",
                placementId, ship);
        store.revision(row, body.revision());
        if (!"ACTIVE".equals(string(row, "status"))) throw error(CONFLICT);
        var committed = store.jdbc.queryForList("""
                SELECT DISTINCT c.id, c.code, c.status
                FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.placement_id = ? AND c.status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                ORDER BY c.code
                """, placementId).stream()
                .map(c -> new IamRuleViolationException.OperationalBlocker(
                        "CRUISE", uuid(c, "id"), string(c, "code"), "PLACEMENT", string(c, "status"),
                        "Placement is referenced by active cruise " + string(c, "code")))
                .toList();
        if (!committed.isEmpty()) {
            throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                    "Cannot retire placement committed on PENDING_APPROVAL, APPROVED or IN_PROGRESS cruises", committed);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.offering_placement
                SET status = 'RETIRED', updated_by = ?, updated_at = now()
                WHERE id = ? AND ship_id = ? AND revision = ?
                """, actor.id(), placementId, ship, body.revision()));
        UUID offeringId = uuid(row, "offering_id");
        long remainingActiveOnShip = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.offering_placement
                WHERE offering_id = ? AND ship_id = ? AND status = 'ACTIVE'
                """, Long.class, offeringId, ship);
        if (remainingActiveOnShip == 0L) {
            store.jdbc.update("""
                    DELETE FROM casms_core.pos_device_offering_scope
                    WHERE ship_id = ? AND offering_id = ?
                    """, ship, offeringId);
        }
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
        AvailabilityMode mode = parseAvailabilityMode(string(row, "availability_mode"));
        String tz = string(row, "availability_timezone") != null ? string(row, "availability_timezone") : PlacementAvailabilityValidator.DEFAULT_TIMEZONE;
        List<DailyAvailabilityWindow> windows = PlacementAvailabilityValidator.parseStoredWindows(string(row, "availability_windows_text"));
        String summary = PlacementAvailabilityValidator.summarize(mode, tz, windows);
        List<ImpactedDraftWindow> impacted = findImpactedWindows(placementId, mode, tz, windows, "DRAFT");
        return new PlacementDetail(placementId, uuid(row, "offering_id"),
                string(row, "offering_name"), string(row, "offering_code"), string(row, "offering_source_type"),
                shipId, areaId,
                uuid(row, "port_id"), uuid(row, "destination_id"), string(row, "operating_conditions"),
                string(row, "status"), count(row, "revision"), Boolean.TRUE.equals(row.get("operationally_eligible")),
                cruiseIds, winCount, posCount, mode, tz, windows, string(row, "availability_notes"),
                summary, impacted);
    }

    private List<ImpactedDraftWindow> findImpactedWindows(
            UUID placementId, AvailabilityMode mode, String tz, List<DailyAvailabilityWindow> windows, String targetCruiseStatus) {
        if (mode != AvailabilityMode.FIXED_DAILY_WINDOWS) return List.of();
        var rows = store.jdbc.queryForList("""
                SELECT c.id AS cruise_id, c.code AS cruise_code, c.title AS cruise_title, c.status AS cruise_status,
                       co.id AS cruise_offering_id, ow.id AS window_id, ow.starts_at, ow.ends_at
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                JOIN casms_core.cruise c ON c.id = ow.cruise_id
                WHERE co.placement_id = ? AND c.status = ?
                ORDER BY c.code ASC, ow.starts_at ASC
                """, placementId, targetCruiseStatus);
        List<ImpactedDraftWindow> out = new java.util.ArrayList<>();
        for (var r : rows) {
            var issue = PlacementAvailabilityValidator.validateWindowAgainstAvailability(
                    uuid(r, "cruise_offering_id"), mode, tz, windows,
                    instant(r, "starts_at"), instant(r, "ends_at"));
            if (issue != null) {
                out.add(new ImpactedDraftWindow(
                        uuid(r, "cruise_id"), string(r, "cruise_code"), string(r, "cruise_title"),
                        string(r, "cruise_status"), uuid(r, "cruise_offering_id"), uuid(r, "window_id"),
                        instant(r, "starts_at"), instant(r, "ends_at"), issue.code(), issue.suggestion()));
            }
        }
        return List.copyOf(out);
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
        var validated = body.availabilityMode() == null
                ? new PlacementAvailabilityValidator.ValidatedAvailability(
                        AvailabilityMode.UNCONFIGURED, PlacementAvailabilityValidator.DEFAULT_TIMEZONE,
                        List.of(), null, PlacementAvailabilityValidator.summarize(AvailabilityMode.UNCONFIGURED, PlacementAvailabilityValidator.DEFAULT_TIMEZONE, List.of()))
                : PlacementAvailabilityValidator.validateAndNormalize(
                        body.availabilityMode(), body.availabilityTimezone(), body.availabilityWindows());
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.offering_placement(id, offering_id, ship_id, ship_area_id, operating_conditions,
                    availability_mode, availability_timezone, availability_windows_json, availability_notes,
                    created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?)
                """, id, offering, ship, areaId, optional(body.operatingConditions(), 2000),
                validated.mode().name(), validated.timezone(), validated.windowsJson(),
                optional(body.availabilityNotes(), 2000), actor.id(), actor.id());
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
        java.math.BigDecimal lat = (java.math.BigDecimal) row.get("latitude");
        java.math.BigDecimal lon = (java.math.BigDecimal) row.get("longitude");
        return new Port(
                uuid(row, "id"), string(row, "code"), string(row, "name"), string(row, "country_code"),
                string(row, "status"), string(row, "point_kind"),
                Boolean.TRUE.equals(row.get("shore_access_confirmed")),
                lat != null && lon != null, lat, lon);
    }

    private Destination destination(Map<String, Object> row) {
        return new Destination(uuid(row, "id"), uuid(row, "port_id"), string(row, "code"), string(row, "name"),
                string(row, "details"));
    }

    private Location location(Map<String, Object> row) {
        AvailabilityMode mode = parseAvailabilityMode(string(row, "availability_mode"));
        String tz = string(row, "availability_timezone") != null ? string(row, "availability_timezone") : PlacementAvailabilityValidator.DEFAULT_TIMEZONE;
        List<DailyAvailabilityWindow> windows = PlacementAvailabilityValidator.parseStoredWindows(string(row, "availability_windows_text"));
        String summary = PlacementAvailabilityValidator.summarize(mode, tz, windows);
        return new Location(uuid(row, "id"), uuid(row, "offering_id"),
                string(row, "offering_name"), string(row, "offering_code"), string(row, "offering_source_type"),
                uuid(row, "ship_id"), uuid(row, "ship_area_id"),
                uuid(row, "port_id"), uuid(row, "destination_id"), string(row, "operating_conditions"),
                string(row, "status"), Boolean.TRUE.equals(row.get("operationally_eligible")),
                mode, tz, windows, string(row, "availability_notes"), summary);
    }

    private OfferingPlacementCandidate candidate(Map<String, Object> row) {
        return new OfferingPlacementCandidate(
                uuid(row, "id"),
                string(row, "code"),
                string(row, "name"),
                string(row, "kind"),
                string(row, "location_type"),
                string(row, "status"),
                (Integer) row.get("capacity"),
                string(row, "source_type"),
                uuid(row, "supplier_id"),
                string(row, "supplier_name"));
    }

    private static AvailabilityMode parseAvailabilityMode(String raw) {
        if (raw == null || raw.isBlank()) return AvailabilityMode.UNCONFIGURED;
        return AvailabilityMode.valueOf(raw);
    }
}



