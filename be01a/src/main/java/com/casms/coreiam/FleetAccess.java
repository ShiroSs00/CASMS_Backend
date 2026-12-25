package com.casms.coreiam;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetDtos.*;
import static com.casms.coreiam.HumanRole.*;

@Component
class FleetAccess {
    private final CatalogStore store;

    FleetAccess(CatalogStore store) {
        this.store = store;
    }

    void authorizeShip(CorePrincipal actor, UUID ship) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        if (actor.role() == SHIP_MANAGER) {
            assigned(actor, ship);
        } else if (actor.role() == STAFF_MANAGER) {
            assignedStaffShip(actor, ship);
        }
    }

    void assignedStaffShip(CorePrincipal actor, UUID ship) {
        if (!Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.cruise c
                    JOIN casms_core.cruise_manager cm ON cm.cruise_id = c.id
                    WHERE c.ship_id = ? AND cm.manager_user_id = ?
                      AND cm.assignment_type = 'STAFF_MANAGER' AND cm.active = true
                )
                """, Boolean.class, ship, actor.id()))) {
            throw error(HttpStatus.FORBIDDEN);
        }
    }

    void lockShip(CorePrincipal actor, UUID ship) {
        store.lock(actor, SHIP_MANAGER);
        assigned(actor, ship);
    }

    void requireCapabilities(CorePrincipal actor, Capability... capabilities) {
        if (capabilities == null || capabilities.length == 0) {
            throw error(HttpStatus.FORBIDDEN);
        }
        HumanRole requiredRole = switch (capabilities[0]) {
            case FLEET_MODEL_PROVISION, FLEET_MODEL_VERSION -> ADMIN;
            case SHIP_PROVISION, SHIP_MANAGER_ASSIGN -> SHIP_MANAGER;
            case SHIP_MANAGER_REASSIGN, SHIP_DECOMMISSION -> OPERATIONS_MANAGER;
        };
        store.lock(actor, requiredRole);
        for (Capability capability : capabilities) {
            if (!Boolean.TRUE.equals(store.jdbc.queryForObject(
                    "SELECT casms_core.has_fleet_capability(?, ?)", Boolean.class, actor.id(), capability.name()))) {
                throw error(HttpStatus.FORBIDDEN);
            }
        }
    }

    void assigned(CorePrincipal actor, UUID ship) {
        if (!Boolean.TRUE.equals(store.jdbc.queryForObject(
                "SELECT casms_core.manages_ship(?, ?)", Boolean.class, actor.id(), ship))) {
            throw error(HttpStatus.FORBIDDEN);
        }
    }

    Map<String, Object> ship(UUID id) {
        return store.one("SELECT * FROM casms_core.ship WHERE id = ?", id);
    }

    Map<String, Object> sameArea(UUID ship, UUID model, UUID area) {
        var match = store.jdbc.queryForList("""
                SELECT a.*, m.code, m.deck_code, m.name, m.area_type, m.capacity AS model_capacity
                FROM casms_core.ship_area a JOIN casms_core.ship_model_area m ON m.id = a.model_area_id
                WHERE a.id = ? AND a.ship_id = ? AND a.model_version_id = ?
                """, area, ship, model);
        if (match.isEmpty()) {
            throw mismatch();
        }
        return match.getFirst();
    }

    private static final java.util.Set<String> ISO_COUNTRIES = java.util.Set.of(Locale.getISOCountries());

    static String country(String value) {
        if (value == null || value.isBlank()) {
            throw error(HttpStatus.BAD_REQUEST, "INVALID_REGISTRATION_COUNTRY", "registrationCountry",
                    "Country code must be a valid 2-letter ISO-3166-1 alpha-2 code.");
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        if (!normalized.matches("[A-Z]{2}") || !ISO_COUNTRIES.contains(normalized)) {
            throw error(HttpStatus.BAD_REQUEST, "INVALID_REGISTRATION_COUNTRY", "registrationCountry",
                    "Country code must be a valid 2-letter ISO-3166-1 alpha-2 code.");
        }
        return normalized;
    }

    static String registrationNumber(String value) {
        if (value == null || value.isBlank()) {
            throw error(HttpStatus.BAD_REQUEST, "INVALID_REGISTRATION_NUMBER", "registrationNumber",
                    "Registration number must be 2-60 uppercase alphanumeric characters (A-Z, 0-9, _, ., -).");
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        if (!normalized.matches("[A-Z0-9][A-Z0-9_.-]{1,59}")) {
            throw error(HttpStatus.BAD_REQUEST, "INVALID_REGISTRATION_NUMBER", "registrationNumber",
                    "Registration number must be 2-60 uppercase alphanumeric characters (A-Z, 0-9, _, ., -).");
        }
        return normalized;
    }

    static FleetRuleViolation mismatch() {
        return new FleetRuleViolation("ACTIVITY_AREA_MODEL_MISMATCH");
    }

    static UUID uuid(Map<String, Object> row, String field) {
        return (UUID) row.get(field);
    }

    static String string(Map<String, Object> row, String field) {
        return (String) row.get(field);
    }

    static int integer(Map<String, Object> row, String field) {
        return ((Number) row.get(field)).intValue();
    }

    static long count(Map<String, Object> row, String field) {
        return ((Number) row.get(field)).longValue();
    }

    static Instant instant(Map<String, Object> row, String field) {
        return switch (row.get(field)) {
            case Timestamp value -> value.toInstant();
            case OffsetDateTime value -> value.toInstant();
            case null -> null;
            default -> throw new IllegalStateException("Unexpected time field: " + field);
        };
    }

    static <T> Page<T> page(CatalogStore.Page page, Function<Map<String, Object>, T> row) {
        return new Page<>(page.items().stream().map(row).toList(), page.total(), page.page(), page.size());
    }
}

final class FleetRuleViolation extends ResponseStatusException {
    FleetRuleViolation(String code) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, code);
    }
}

