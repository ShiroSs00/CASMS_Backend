package com.casms.coreiam;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.FleetDtos.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

@Service
class FleetDevices {
    private static final String DEVICE_FIELDS = """
            d.*, (SELECT p.id FROM casms_core.pos_placement p
                WHERE p.device_id = d.id AND p.released_at IS NULL) AS current_placement_id
            """;
    private final CatalogStore store;
    private final FleetAccess fleet;
    private final BookingClock clock;

    FleetDevices(CatalogStore store, FleetAccess fleet, BookingClock clock) {
        this.store = store;
        this.fleet = fleet;
        this.clock = clock;
    }

    private static final List<DeviceTypeReference> DEVICE_TYPE_REFERENCES = List.of(
            new DeviceTypeReference("TABLET_POS", "Tablet POS", "Fixed or portable tablet POS terminal for bar/restaurant/spa counters"),
            new DeviceTypeReference("HANDHELD_POS", "Handheld POS", "Compact handheld QR scanner & usage terminal"),
            new DeviceTypeReference("COUNTER_POS", "Counter POS", "Stationary service-counter POS workstation"),
            new DeviceTypeReference("KIOSK_POS", "Self-Service / Check-in Kiosk", "Stationary passenger check-in or area verification kiosk"));

    /**
     * SC-BE06: Reference vocabulary for recognized POS device types (extensible; legacy values preserved).
     */
    @Transactional(readOnly = true)
    List<DeviceTypeReference> deviceTypeReferences(CorePrincipal actor) {
        store.authorize(actor, ADMIN, OPERATIONS_MANAGER, SHIP_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
        return DEVICE_TYPE_REFERENCES;
    }

    @Transactional(readOnly = true)
    Page<Device> list(CorePrincipal actor, UUID ship, Map<String, String> filters) {
        readScope(actor, ship);
        return FleetAccess.page(store.page(DEVICE_FIELDS, "casms_core.pos_device d", "d.ship_id = ?", "d.code",
                filters, ship), this::device);
    }

    @Transactional(readOnly = true)
    Device read(CorePrincipal actor, UUID ship, UUID id) {
        readScope(actor, ship);
        return device(row(ship, id));
    }

    @Transactional
    Device register(CorePrincipal actor, UUID ship, DeviceCreate body) {
        fleet.lockShip(actor, ship);
        fleet.ship(ship);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.pos_device(id, ship_id, code, serial_number, device_type, device_model,
                    created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, ship, code(body.code()), code(body.serialNumber()), code(body.deviceType()),
                optional(body.deviceModel(), 200), actor.id(), actor.id());
        return device(row(ship, id));
    }

    @Transactional
    Device setStatus(CorePrincipal actor, UUID ship, UUID id, DevicePatch body) {
        fleet.lockShip(actor, ship);
        var state = row(ship, id);
        store.revision(state, body.revision());
        DeviceStatus next = required(body.status());
        if (next.name().equals(state.get("status")) || "RETIRED".equals(state.get("status"))) {
            throw error(CONFLICT);
        }
        if (next != DeviceStatus.ACTIVE) {
            OffsetDateTime at = effectivePlacementTime(id, ship);
            closeCurrent(id, ship, actor.id(), at);
            // CLEAN03-07: revoke active credentials and offline sessions when device becomes INACTIVE or RETIRED
            store.jdbc.update("""
                    UPDATE casms_core.pos_device_credential
                    SET status = 'REVOKED', revoked_at = ?
                    WHERE device_id = ? AND ship_id = ? AND status = 'ACTIVE'
                    """, at, id, ship);
            store.jdbc.update("""
                    UPDATE casms_core.offline_session
                    SET status = 'REVOKED'
                    WHERE device_id = ? AND status = 'ACTIVE'
                    """, id);
            if (next == DeviceStatus.RETIRED) {
                store.jdbc.update("DELETE FROM casms_core.pos_device_offering_scope WHERE device_id = ?", id);
            }
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.pos_device SET status = ?, updated_by = ?
                WHERE id = ? AND ship_id = ? AND revision = ?
                """, next.name(), actor.id(), id, ship, body.revision()));
        return device(row(ship, id));
    }

    @Transactional(readOnly = true)
    Page<Position> history(CorePrincipal actor, UUID ship, UUID id, Map<String, String> filters) {
        readScope(actor, ship);
        row(ship, id);
        String atRaw = filters == null ? null : filters.get("at");
        if (atRaw != null && !atRaw.isBlank()) {
            OffsetDateTime at;
            try {
                at = OffsetDateTime.parse(atRaw.trim());
            } catch (Exception ex) {
                throw error(BAD_REQUEST);
            }
            var filtered = new java.util.HashMap<>(filters);
            filtered.remove("at");
            return FleetAccess.page(store.pageOrdered("*", "casms_core.pos_placement",
                    "ship_id = ? AND device_id = ? AND tstzrange(placed_at, released_at, '[)') @> ?::timestamptz",
                    "CAST(ship_area_id AS text)", "placed_at, id", filtered, ship, id, at), this::position);
        }
        return FleetAccess.page(store.pageOrdered("*", "casms_core.pos_placement", "ship_id = ? AND device_id = ?",
                "CAST(ship_area_id AS text)", "placed_at, id", filters, ship, id), this::position);
    }

    @Transactional(readOnly = true)
    Position placement(CorePrincipal actor, UUID ship, UUID placementId) {
        readScope(actor, ship);
        return position(store.one("SELECT * FROM casms_core.pos_placement WHERE id = ? AND ship_id = ?",
                placementId, ship));
    }

    @Transactional
    Position move(CorePrincipal actor, UUID ship, UUID id, PositionChange body) {
        fleet.lockShip(actor, ship);
        var device = row(ship, id);
        store.revision(device, body.revision());
        store.state(device, "ACTIVE");
        var vessel = fleet.ship(ship);
        store.state(vessel, "ACTIVE");
        UUID area = required(body.shipAreaId());
        var areaRow = fleet.sameArea(ship, uuid(vessel, "model_version_id"), area);
        store.state(areaRow, "ACTIVE");
        var current = store.jdbc.queryForList("""
                SELECT ship_area_id FROM casms_core.pos_placement
                WHERE device_id = ? AND ship_id = ? AND released_at IS NULL
                """, id, ship);
        if (!current.isEmpty() && area.equals(uuid(current.getFirst(), "ship_area_id"))) {
            throw error(CONFLICT);
        }
        OffsetDateTime at = effectivePlacementTime(id, ship);
        closeCurrent(id, ship, actor.id(), at);
        UUID placement = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.pos_placement(id, device_id, ship_id, ship_area_id, placed_at, placed_by)
                VALUES (?, ?, ?, ?, ?, ?)
                """, placement, id, ship, area, at, actor.id());
        // CLEAN03-07: prune any offering scopes not placed in the new ship_area_id so moved POS cannot serve old area
        store.jdbc.update("""
                DELETE FROM casms_core.pos_device_offering_scope s
                WHERE s.device_id = ? AND NOT EXISTS (
                    SELECT 1 FROM casms_core.offering_placement op
                    WHERE op.offering_id = s.offering_id AND op.ship_id = ? AND op.ship_area_id = ?
                      AND op.status = 'ACTIVE'
                )
                """, id, ship, area);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.pos_device SET updated_by = ? WHERE id = ? AND ship_id = ? AND revision = ?
                """, actor.id(), id, ship, body.revision()));
        return position(store.one("SELECT * FROM casms_core.pos_placement WHERE id = ? AND ship_id = ?", placement, ship));
    }

    private void readScope(CorePrincipal actor, UUID ship) {
        store.authorize(actor, OPERATIONS_MANAGER, SHIP_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
        fleet.authorizeShip(actor, ship);
        fleet.ship(ship);
    }

    private void closeCurrent(UUID id, UUID ship, UUID actor, OffsetDateTime at) {
        store.jdbc.update("""
                UPDATE casms_core.pos_placement SET released_at = ?, released_by = ?
                WHERE device_id = ? AND ship_id = ? AND released_at IS NULL
                """, at, actor, id, ship);
    }

    private Map<String, Object> row(UUID ship, UUID id) {
        return store.one("SELECT " + DEVICE_FIELDS + " FROM casms_core.pos_device d WHERE d.id = ? AND d.ship_id = ?", id, ship);
    }

    private OffsetDateTime effectivePlacementTime(UUID deviceId, UUID shipId) {
        Instant now = clock.now();
        var latest = store.jdbc.queryForList(
                "SELECT MAX(placed_at) AS max_placed FROM casms_core.pos_placement WHERE device_id = ? AND ship_id = ?",
                deviceId, shipId);
        if (!latest.isEmpty() && latest.getFirst().get("max_placed") != null) {
            Instant lastPlaced = instant(latest.getFirst(), "max_placed");
            if (!now.isAfter(lastPlaced)) {
                now = lastPlaced.plusNanos(1_000_000L);
            }
        }
        return OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
    }

    private Device device(Map<String, Object> row) {
        return new Device(uuid(row, "id"), uuid(row, "ship_id"), string(row, "code"), string(row, "serial_number"),
                string(row, "device_type"), string(row, "device_model"), DeviceStatus.valueOf(string(row, "status")),
                count(row, "revision"), uuid(row, "current_placement_id"));
    }

    private Position position(Map<String, Object> row) {
        return new Position(uuid(row, "id"), uuid(row, "device_id"), uuid(row, "ship_id"), uuid(row, "ship_area_id"),
                instant(row, "placed_at"), uuid(row, "placed_by"), instant(row, "released_at"), uuid(row, "released_by"));
    }
}

