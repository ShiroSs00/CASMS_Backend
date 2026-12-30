package com.casms.coreiam;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.Table.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

@Service
class SupplierContent {
    private final CatalogStore store;
    private final SupplierCatalog suppliers;
    private final CatalogTime time;

    SupplierContent(CatalogStore store, SupplierCatalog suppliers, CatalogTime time) {
        this.store = store;
        this.suppliers = suppliers;
        this.time = time;
    }

    private static final String OWN_MENU_FIELDS = """
            m.*,
            (SELECT count(*) FROM casms_core.supplier_menu_item smi
             WHERE smi.menu_id = m.id AND smi.supplier_id = m.supplier_id) AS item_count,
            (SELECT count(*) FROM casms_core.supplier_menu_item smi
             WHERE smi.menu_id = m.id AND smi.supplier_id = m.supplier_id AND smi.enabled = true) AS enabled_item_count
            """;

    @Transactional(readOnly = true)
    CatalogStore.Page list(CorePrincipal actor, CatalogStore.Table table, UUID supplier, Map<String, String> filters) {
        if (supplier == null) {
            if (table == MENU) {
                UUID ownSupplier = store.own(actor);
                return store.pageOrdered(OWN_MENU_FIELDS, "casms_core.supplier_menu m",
                        "m.supplier_id = ?", List.of("m.name"), "m.id", filters, ownSupplier);
            }
            if (table == OFFERING || table == PRODUCT) {
                return store.page("*", table.sqlName, "supplier_id = ?", List.of("name", "code"), filters, store.own(actor));
            }
            return store.list(table, store.own(actor), filters);
        }
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, FINANCE_OFFICER);
        suppliers.profile(supplier);
        String fields = switch (table) {
            case OFFERING -> "id, supplier_id, code, name, kind, location_type, capacity, duration_minutes, requires_reservation, status";
            case PRODUCT -> "id, supplier_id, code, name, unit, status";
            case MENU -> "id, supplier_id, offering_id, name, version, status, effective_from, effective_to";
            default -> throw new IllegalArgumentException();
        };
        List<String> searchCols = (table == OFFERING || table == PRODUCT) ? List.of("name", "code") : List.of("name");
        return store.page(actor.role() == ACTIVITY_SERVICE_MANAGER ? "*" : fields, table.sqlName,
                "supplier_id = ?", searchCols, filters, supplier);
    }

    @Transactional(readOnly = true)
    Map<String, Object> read(CorePrincipal actor, CatalogStore.Table table, UUID id) {
        UUID supplier = store.own(actor);
        var row = store.row(table, id, supplier);
        return table == MENU ? withItems(row, id, supplier) : row;
    }

    @Transactional(readOnly = true)
    Map<String, Object> readInternal(CorePrincipal actor, CatalogStore.Table table, UUID supplier, UUID id) {
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER);
        var row = store.row(table, id, supplier);
        return table == MENU ? withItems(row, id, supplier) : row;
    }

    @Transactional(readOnly = true)
    CatalogStore.Page shipActivities(CorePrincipal actor, Map<String, String> filters) {
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        return store.page("*", OFFERING.sqlName, "source_type = 'SHIP_INCLUDED'", "name", filters);
    }

    @Transactional(readOnly = true)
    Map<String, Object> readShipActivity(CorePrincipal actor, UUID id) {
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        return store.one("SELECT * FROM casms_core.offering WHERE id = ? AND source_type = 'SHIP_INCLUDED'", id);
    }

    @Transactional
    Map<String, Object> createOffering(CorePrincipal actor, Offering body, boolean ship) {
        UUID tenant = offeringOwner(actor, ship);
        validOffering(body.kind(), body.locationType(), ship);
        String offeringCode = resolveOrGenerateCode(body.code(), ship ? "ACT" : "OFF", cand -> {
            Integer cnt = ship
                    ? store.jdbc.queryForObject(
                            "SELECT count(*) FROM casms_core.offering WHERE source_type = 'SHIP_INCLUDED' AND code = ?",
                            Integer.class, cand)
                    : store.jdbc.queryForObject(
                            "SELECT count(*) FROM casms_core.offering WHERE supplier_id = ? AND code = ?",
                            Integer.class, tenant, cand);
            return cnt != null && cnt > 0;
        });
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.offering(id, supplier_id, source_type, kind, code, name, description,
                    location_type, capacity, duration_minutes, requires_reservation, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, tenant, ship ? "SHIP_INCLUDED" : "SUPPLIER", body.kind().name(), offeringCode,
                text(body.name(), 200), optional(body.description(), 10000), body.locationType().name(),
                optionalPositive(body.capacity()), optionalPositive(body.durationMinutes()), required(body.requiresReservation()),
                actor.id(), actor.id());
        return offering(id, tenant);
    }

    @Transactional
    Map<String, Object> editOffering(CorePrincipal actor, UUID id, OfferingEdit body, boolean ship) {
        UUID tenant = offeringOwner(actor, ship);
        var row = offering(id, tenant);
        store.revision(row, body.revision());
        if (!"DRAFT".equals(row.get("status"))) {
            throw error(CONFLICT, "OFFERING_NOT_DRAFT", "status", "Only DRAFT offerings can be edited.");
        }
        validOffering(body.kind(), body.locationType(), ship);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.offering SET kind = ?, name = ?, description = ?, location_type = ?,
                    capacity = ?, duration_minutes = ?, requires_reservation = ?, updated_by = ?
                WHERE id = ? AND supplier_id IS NOT DISTINCT FROM ? AND revision = ?
                """, body.kind().name(), text(body.name(), 200), optional(body.description(), 10000),
                body.locationType().name(), optionalPositive(body.capacity()), optionalPositive(body.durationMinutes()),
                required(body.requiresReservation()), actor.id(), id, tenant, body.revision()));
        return offering(id, tenant);
    }

    @Transactional
    Map<String, Object> offeringTransition(CorePrincipal actor, UUID id, Revision body, boolean ship, boolean activate) {
        UUID tenant = offeringOwner(actor, ship);
        var row = offering(id, tenant);
        store.revision(row, body.revision());
        if (activate) {
            if (!"DRAFT".equals(row.get("status"))) {
                throw error(CONFLICT, "OFFERING_NOT_DRAFT", "status", "Only DRAFT offerings can be activated.");
            }
        } else {
            if ("RETIRED".equals(row.get("status"))) {
                throw error(CONFLICT, "OFFERING_RETIRED", "status", "Offering is already retired.");
            }
            var blockers = store.jdbc.query("""
                    SELECT DISTINCT c.id AS entity_id, c.code AS entity_code, c.status AS entity_status
                    FROM casms_core.cruise_offering co
                    JOIN casms_core.cruise c ON c.id = co.cruise_id
                    WHERE co.offering_id = ? AND c.status IN ('APPROVED', 'IN_PROGRESS')
                    ORDER BY c.code ASC, c.id ASC
                    """, (rs, rowNum) -> {
                String code = rs.getString("entity_code");
                String status = rs.getString("entity_status");
                return new IamRuleViolationException.OperationalBlocker(
                        "CRUISE", rs.getObject("entity_id", UUID.class), code, "OFFERING", status,
                        "Offering is committed on " + status + " cruise " + code);
            }, id);
            if (!blockers.isEmpty()) {
                throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                        "Cannot retire offering committed on APPROVED or IN_PROGRESS cruises", blockers);
            }
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.offering SET status = ?, updated_by = ?
                WHERE id = ? AND supplier_id IS NOT DISTINCT FROM ? AND revision = ?
                """, activate ? "ACTIVE" : "RETIRED", actor.id(), id, tenant, body.revision()));
        return offering(id, tenant);
    }

    @Transactional
    Map<String, Object> createProduct(CorePrincipal actor, Product body) {
        UUID tenant = store.lockOwn(actor);
        String productCode = resolveOrGenerateCode(body.code(), "PRD", cand -> {
            Integer cnt = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.product WHERE supplier_id = ? AND code = ?",
                    Integer.class, tenant, cand);
            return cnt != null && cnt > 0;
        });
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.product(id, supplier_id, code, name, description, unit, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, tenant, productCode, text(body.name(), 200), optional(body.description(), 10000),
                text(body.unit(), 60), actor.id(), actor.id());
        return store.row(PRODUCT, id, tenant);
    }

    @Transactional
    Map<String, Object> editProduct(CorePrincipal actor, UUID id, ProductEdit body) {
        UUID tenant = store.lockOwn(actor);
        var row = store.row(PRODUCT, id, tenant);
        store.revision(row, body.revision());
        store.changed(store.jdbc.update("""
                UPDATE casms_core.product SET name = ?, description = ?, unit = ?, status = coalesce(?, status), updated_by = ?
                WHERE id = ? AND supplier_id = ? AND revision = ?
                """, text(body.name(), 200), optional(body.description(), 10000), text(body.unit(), 60),
                body.status() == null ? null : body.status().name(), actor.id(), id, tenant, body.revision()));
        return store.row(PRODUCT, id, tenant);
    }

    @Transactional
    Map<String, Object> createMenu(CorePrincipal actor, Menu body) {
        UUID tenant = store.lockOwn(actor);
        UUID offering = required(body.offeringId());
        lockOffering(offering, tenant);
        dateRange(body.effectiveFrom(), body.effectiveTo());
        UUID id = insertMenu(actor.id(), tenant, offering, text(body.name(), 200), body.effectiveFrom(),
                body.effectiveTo(), nextVersion(offering, tenant));
        return withItems(store.row(MENU, id, tenant), id, tenant);
    }

    @Transactional
    Map<String, Object> editMenu(CorePrincipal actor, UUID id, MenuEdit body) {
        UUID tenant = store.lockOwn(actor);
        var row = store.row(MENU, id, tenant);
        store.revision(row, body.revision());
        if (!"DRAFT".equals(row.get("status"))) {
            throw error(CONFLICT, "MENU_NOT_DRAFT", "status", "Only DRAFT menus can be edited.");
        }
        dateRange(body.effectiveFrom(), body.effectiveTo());
        store.changed(store.jdbc.update("""
                UPDATE casms_core.supplier_menu SET name = ?, effective_from = ?, effective_to = ?, updated_by = ?
                WHERE id = ? AND supplier_id = ? AND revision = ?
                """, text(body.name(), 200), body.effectiveFrom(), body.effectiveTo(), actor.id(), id, tenant, body.revision()));
        return withItems(store.row(MENU, id, tenant), id, tenant);
    }

    @Transactional
    Map<String, Object> items(CorePrincipal actor, UUID id, Items body) {
        UUID tenant = store.lockOwn(actor);
        var row = store.row(MENU, id, tenant);
        store.revision(row, body.revision());
        if (!"DRAFT".equals(row.get("status"))) {
            throw error(CONFLICT, "MENU_NOT_DRAFT", "status", "Only DRAFT menus can be edited.");
        }
        List<Item> items = required(body.items());
        if (items.size() > 500) {
            throw error(BAD_REQUEST);
        }
        var seen = new HashSet<UUID>();
        for (Item item : items) {
            required(item);
            UUID product = required(item.productId());
            store.state(store.row(PRODUCT, product, tenant), "ACTIVE");
            if (!seen.add(product)) {
                throw error(CONFLICT, "DUPLICATE_MENU_PRODUCT", "productId",
                        "A product can only appear once per menu.");
            }
            if (required(item.sortOrder()) < 0) {
                throw error(BAD_REQUEST);
            }
        }
        store.jdbc.update("DELETE FROM casms_core.supplier_menu_item WHERE menu_id = ? AND supplier_id = ?", id, tenant);
        for (Item item : items) {
            store.jdbc.update("""
                    INSERT INTO casms_core.supplier_menu_item(menu_id, supplier_id, product_id, display_name,
                        portion_description, sort_order, enabled)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, id, tenant, item.productId(), text(item.displayName(), 200),
                    optional(item.portionDescription(), 4000), item.sortOrder(), required(item.enabled()));
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.supplier_menu SET updated_by = ? WHERE id = ? AND supplier_id = ? AND revision = ?
                """, actor.id(), id, tenant, body.revision()));
        return withItems(store.row(MENU, id, tenant), id, tenant);
    }

    @Transactional
    Map<String, Object> menuTransition(CorePrincipal actor, UUID id, Revision body, boolean publish) {
        UUID tenant = store.lockOwn(actor);
        var row = store.row(MENU, id, tenant);
        store.revision(row, body.revision());
        store.state(row, publish ? "DRAFT" : "ACTIVE");
        UUID offering = (UUID) row.get("offering_id");
        lockOffering(offering, tenant);
        if (publish) {
            LocalDate from = time.date(row, "effective_from");
            LocalDate to = time.date(row, "effective_to");
            LocalDate today = time.today();
            if (today.isBefore(from) || today.isAfter(to)) {
                throw error(CONFLICT, "MENU_EFFECTIVE_WINDOW_NOT_CURRENT",
                        today.isBefore(from) ? "effectiveFrom" : "effectiveTo",
                        "Menu effective window must include current business date (" + today + ").",
                        Map.of("serverToday", today.toString()));
            }
            store.jdbc.update("""
                    UPDATE casms_core.supplier_menu
                    SET status = 'RETIRED', updated_by = ?, retired_by = ?, retired_at = now()
                    WHERE offering_id = ? AND supplier_id = ? AND status = 'ACTIVE'
                    """, actor.id(), actor.id(), offering, tenant);
            store.changed(store.jdbc.update("""
                    UPDATE casms_core.supplier_menu
                    SET status = 'ACTIVE', updated_by = ?, published_by = ?, published_at = now()
                    WHERE id = ? AND supplier_id = ? AND revision = ?
                    """, actor.id(), actor.id(), id, tenant, body.revision()));
        } else {
            store.changed(store.jdbc.update("""
                    UPDATE casms_core.supplier_menu
                    SET status = 'RETIRED', updated_by = ?, retired_by = ?, retired_at = now()
                    WHERE id = ? AND supplier_id = ? AND revision = ?
                    """, actor.id(), actor.id(), id, tenant, body.revision()));
        }
        return withItems(store.row(MENU, id, tenant), id, tenant);
    }

    @Transactional
    Map<String, Object> version(CorePrincipal actor, UUID id, Revision body) {
        UUID tenant = store.lockOwn(actor);
        var row = store.row(MENU, id, tenant);
        store.revision(row, body.revision());
        UUID offering = (UUID) row.get("offering_id");
        lockOffering(offering, tenant);
        int version = nextVersion(offering, tenant);
        if (version - 1 != ((Number) row.get("version")).intValue()) {
            throw error(CONFLICT);
        }
        UUID copy = insertMenu(actor.id(), tenant, offering, (String) row.get("name"), row.get("effective_from"),
                row.get("effective_to"), version);
        store.jdbc.update("""
                INSERT INTO casms_core.supplier_menu_item(menu_id, supplier_id, product_id, display_name,
                    portion_description, sort_order, enabled)
                SELECT ?, supplier_id, product_id, display_name, portion_description, sort_order, enabled
                FROM casms_core.supplier_menu_item WHERE menu_id = ? AND supplier_id = ?
                """, copy, id, tenant);
        return withItems(store.row(MENU, copy, tenant), copy, tenant);
    }

    private UUID insertMenu(UUID actor, UUID tenant, UUID offering, String name, Object from, Object to, int version) {
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.supplier_menu(id, supplier_id, offering_id, version, name, effective_from, effective_to,
                    created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, tenant, offering, version, name, from, to, actor, actor);
        return id;
    }

    private int nextVersion(UUID offering, UUID tenant) {
        return store.jdbc.queryForObject("""
                SELECT coalesce(max(version), 0) + 1 FROM casms_core.supplier_menu WHERE offering_id = ? AND supplier_id = ?
                """, Integer.class, offering, tenant);
    }

    private Map<String, Object> withItems(Map<String, Object> menu, UUID id, UUID supplier) {
        menu.put("items", store.jdbc.queryForList("""
                SELECT * FROM casms_core.supplier_menu_item WHERE menu_id = ? AND supplier_id = ? ORDER BY sort_order, id
                """, id, supplier));
        return menu;
    }

    private UUID offeringOwner(CorePrincipal actor, boolean ship) {
        if (ship) {
            store.lock(actor, ACTIVITY_SERVICE_MANAGER);
            return null;
        }
        return store.lockOwn(actor);
    }

    private Map<String, Object> offering(UUID id, UUID supplier) {
        return store.one("SELECT * FROM casms_core.offering WHERE id = ? AND supplier_id IS NOT DISTINCT FROM ?", id, supplier);
    }

    private void lockOffering(UUID id, UUID tenant) {
        store.one("SELECT id FROM casms_core.offering WHERE id = ? AND supplier_id = ? FOR UPDATE", id, tenant);
    }

    private void validOffering(OfferingKind kind, Location location, boolean ship) {
        required(kind);
        required(location);
        if ((ship && (kind != OfferingKind.ACTIVITY || location != Location.ONBOARD))
                || (location == Location.ONSHORE && kind != OfferingKind.ACTIVITY)) {
            throw error(BAD_REQUEST);
        }
    }
}

