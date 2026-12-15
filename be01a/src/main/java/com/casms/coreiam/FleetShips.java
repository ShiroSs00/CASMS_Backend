package com.casms.coreiam;

import java.time.OffsetDateTime;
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
    private final CatalogStore store;
    private final FleetAccess fleet;

    FleetShips(CatalogStore store, FleetAccess fleet) {
        this.store = store;
        this.fleet = fleet;
    }

    @Transactional(readOnly = true)
    Page<Ship> list(CorePrincipal actor, Map<String, String> filters) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        return FleetAccess.page(actor.role() == SHIP_MANAGER
                ? store.page("*", "casms_core.ship", "casms_core.manages_ship(?, id)", "name", filters, actor.id())
                : store.page("*", "casms_core.ship", "true", "name", filters), this::ship);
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
        store.jdbc.update("""
                INSERT INTO casms_core.ship(id, code, name, model_version_id, registration_number, registration_country,
                    operating_capacity, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, ship, code(body.code()), text(body.name(), 200), version, code(body.registrationNumber()),
                country(body.registrationCountry()), capacity, actor.id(), actor.id());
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
        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship SET name = ?, operating_capacity = ?, status = ?, updated_by = ?
                WHERE id = ? AND revision = ?
                """, text(body.name(), 200), positive(body.operatingCapacity()), required(body.status()).name(),
                actor.id(), id, body.revision()));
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
        store.authorize(actor, OPERATIONS_MANAGER);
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

    @Transactional
    Area editArea(CorePrincipal actor, UUID ship, UUID area, AreaPatch body) {
        fleet.lockShip(actor, ship);
        UUID version = uuid(fleet.ship(ship), "model_version_id");
        var row = fleet.sameArea(ship, version, area);
        store.revision(row, body.revision());
        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship_area SET operating_capacity = ?, status = ?, updated_by = ?
                WHERE id = ? AND ship_id = ? AND revision = ?
                """, optionalPositive(body.operatingCapacity()), required(body.status()).name(),
                actor.id(), area, ship, body.revision()));
        return area(fleet.sameArea(ship, version, area));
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

    private Ship ship(Map<String, Object> row) {
        return new Ship(uuid(row, "id"), string(row, "code"), string(row, "name"), uuid(row, "model_version_id"),
                string(row, "registration_number"), string(row, "registration_country"), integer(row, "operating_capacity"),
                string(row, "status"), count(row, "revision"), string(row, "decommission_reason"));
    }

    private Area area(Map<String, Object> row) {
        return new Area(uuid(row, "id"), uuid(row, "ship_id"), uuid(row, "model_version_id"), uuid(row, "model_area_id"),
                string(row, "code"), string(row, "deck_code"), string(row, "name"), AreaType.valueOf(string(row, "area_type")),
                (Integer) row.get("operating_capacity"), AreaStatus.valueOf(string(row, "status")), count(row, "revision"));
    }
}

