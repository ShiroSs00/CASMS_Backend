package com.casms.coreiam;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

@Service
class SupplierCatalog {
    private static final String BASIC = "id, code, name, kind, status, revision";
    private static final String PROFILE = "id, code, name, kind, contact_name, contact_email, contact_phone, "
            + "status, created_at, updated_at, created_by, updated_by, revision";
    private final CatalogStore store;

    SupplierCatalog(CatalogStore store) {
        this.store = store;
    }

    @Transactional(readOnly = true)
    CatalogStore.Page list(CorePrincipal actor, Map<String, String> filters) {
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, FINANCE_OFFICER);
        // BE-OPT-04: Support optional kind & status query params + pending approval counts for Finance/ASM/OPS
        var clean = new java.util.HashMap<>(filters == null ? Map.of() : filters);
        String kindParam = clean.remove("kind");
        String statusParam = clean.remove("status");

        StringBuilder where = new StringBuilder(actor.role() == SHIP_MANAGER ? "kind = 'CREW'" : "true");
        var params = new java.util.ArrayList<Object>();
        if (kindParam != null && !kindParam.isBlank()) {
            String normKind = kindParam.trim().toUpperCase(java.util.Locale.ROOT);
            if ("SERVICE".equals(normKind)) {
                normKind = "SERVICE_ACTIVITY";
            }
            if (!java.util.Set.of("SERVICE_ACTIVITY", "CREW").contains(normKind)) {
                throw error(BAD_REQUEST, "INVALID_SUPPLIER_KIND", "kind", "kind must be SERVICE_ACTIVITY or CREW.");
            }
            if (actor.role() != SHIP_MANAGER || "CREW".equals(normKind)) {
                where.append(" AND kind = ?");
                params.add(normKind);
            } else {
                where.append(" AND false");
            }
        }
        if (statusParam != null && !statusParam.isBlank()) {
            String normStatus = statusParam.trim().toUpperCase(java.util.Locale.ROOT);
            if (!java.util.Set.of("DRAFT", "ACTIVE", "INACTIVE").contains(normStatus)) {
                throw error(BAD_REQUEST, "INVALID_SUPPLIER_STATUS", "status", "status must be DRAFT, ACTIVE, or INACTIVE.");
            }
            where.append(" AND status = ?");
            params.add(normStatus);
        }
        String baseFields = actor.role() == ACTIVITY_SERVICE_MANAGER ? PROFILE : BASIC;
        String selectFields = (actor.role() == FINANCE_OFFICER || actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == OPERATIONS_MANAGER)
                ? baseFields
                  + ", (SELECT count(*)::int FROM casms_core.supplier_contract sc WHERE sc.supplier_id = casms_core.supplier.id AND sc.status = 'DRAFT' AND sc.submitted_at IS NOT NULL) AS pending_contract_count"
                  + ", (SELECT count(*)::int FROM casms_core.contract_offering cr WHERE cr.supplier_id = casms_core.supplier.id AND cr.status = 'PROPOSED') AS pending_rate_count"
                : baseFields;
        return store.page(selectFields, "casms_core.supplier",
                where.toString(), java.util.List.of("name", "code"), clean, params.toArray());
    }

    @Transactional(readOnly = true)
    Map<String, Object> read(CorePrincipal actor, UUID supplier) {
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, FINANCE_OFFICER, SUPPLIER);
        if (actor.role() == SUPPLIER && !supplier.equals(actor.supplierId())) {
            throw error(NOT_FOUND);
        }
        if (actor.role() == SHIP_MANAGER) {
            return store.one("SELECT " + BASIC + " FROM casms_core.supplier WHERE id = ? AND kind = 'CREW'", supplier);
        }
        if (actor.role() == OPERATIONS_MANAGER || actor.role() == CRUISE_MANAGER || actor.role() == FINANCE_OFFICER) {
            var basic = store.one("SELECT " + BASIC + " FROM casms_core.supplier WHERE id = ?", supplier);
            var caps = store.jdbc.queryForList(
                    "SELECT capability FROM casms_core.supplier_capability WHERE supplier_id = ? ORDER BY capability",
                    String.class, supplier);
            basic.put("capabilities", caps);
            attachTeamPermissions(basic, caps);
            return basic;
        }
        var result = profile(supplier);
        var caps = store.jdbc.queryForList(
                "SELECT capability FROM casms_core.supplier_capability WHERE supplier_id = ? ORDER BY capability",
                String.class, supplier);
        result.put("capabilities", caps);
        attachTeamPermissions(result, caps);
        return result;
    }

    record SupplierAuthMetadata(
            String supplierKind,
            String supplierStatus,
            List<String> supplierCapabilities,
            List<String> allowedTeamTypes,
            boolean canCreateTeam) {}

    @Transactional(readOnly = true)
    SupplierAuthMetadata authMetadataForSupplier(UUID supplierId) {
        if (supplierId == null) {
            return new SupplierAuthMetadata(null, null, List.of(), List.of(), false);
        }
        var rows = store.jdbc.queryForList(
                "SELECT kind, status FROM casms_core.supplier WHERE id = ?", supplierId);
        if (rows.isEmpty()) {
            return new SupplierAuthMetadata(null, null, List.of(), List.of(), false);
        }
        String kind = String.valueOf(rows.getFirst().get("kind"));
        String status = String.valueOf(rows.getFirst().get("status"));
        var caps = store.jdbc.queryForList(
                "SELECT capability FROM casms_core.supplier_capability WHERE supplier_id = ? ORDER BY capability",
                String.class, supplierId);
        List<String> allowed = computeAllowedTeamTypes(status, kind, caps);
        return new SupplierAuthMetadata(kind, status, List.copyOf(caps), allowed, !allowed.isEmpty());
    }

    static List<String> computeAllowedTeamTypes(Object status, Object kind, List<String> caps) {
        boolean activeCrew = "ACTIVE".equals(status) && "CREW".equals(kind);
        return activeCrew
                ? caps.stream().filter(c -> "SHIP_CREW".equals(c) || "HOUSEKEEPING_CREW".equals(c)).toList()
                : List.of();
    }

    private static void attachTeamPermissions(Map<String, Object> target, List<String> caps) {
        List<String> allowed = computeAllowedTeamTypes(target.get("status"), target.get("kind"), caps);
        target.put("allowed_team_types", allowed);
        target.put("can_create_team", !allowed.isEmpty());
    }

    @Transactional
    Map<String, Object> create(CorePrincipal actor, Profile body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.supplier(id, code, name, kind, contact_name, contact_email, contact_phone,
                    status, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?)
                """, id, code(body.code()), text(body.name(), 200), required(body.kind()).name(),
                optional(body.contactName(), 200), email(body.contactEmail()), optional(body.contactPhone(), 50),
                actor.id(), actor.id());
        return profile(id);
    }

    @Transactional
    Map<String, Object> edit(CorePrincipal actor, UUID supplier, ProfileEdit body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        store.revision(profile(supplier), body.revision());
        store.changed(store.jdbc.update("""
                UPDATE casms_core.supplier
                SET name = ?, kind = ?, contact_name = ?, contact_email = ?, contact_phone = ?, updated_by = ?
                WHERE id = ? AND revision = ?
                """, text(body.name(), 200), required(body.kind()).name(), optional(body.contactName(), 200),
                email(body.contactEmail()), optional(body.contactPhone(), 50), actor.id(), supplier, body.revision()));
        return read(actor, supplier);
    }

    @Transactional
    Map<String, Object> capabilities(CorePrincipal actor, UUID supplier, Capabilities body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        var profile = profile(supplier);
        store.revision(profile, body.revision());
        var desired = new HashSet<String>();
        for (Capability capability : required(body.capabilities())) {
            if (!desired.add(required(capability).name())) {
                throw error(BAD_REQUEST);
            }
        }
        if (desired.isEmpty() && "ACTIVE".equals(profile.get("status"))) {
            throw error(CONFLICT);
        }
        var previous = store.jdbc.queryForList(
                "SELECT capability FROM casms_core.supplier_capability WHERE supplier_id = ?", String.class, supplier);
        for (String capability : desired) {
            if (!previous.contains(capability)) {
                store.jdbc.update("INSERT INTO casms_core.supplier_capability(supplier_id, capability) VALUES (?, ?)",
                        supplier, capability);
            }
        }
        for (String capability : previous) {
            if (!desired.contains(capability)) {
                store.jdbc.update("DELETE FROM casms_core.supplier_capability WHERE supplier_id = ? AND capability = ?",
                        supplier, capability);
            }
        }
        store.changed(store.jdbc.update("UPDATE casms_core.supplier SET updated_by = ? WHERE id = ? AND revision = ?",
                actor.id(), supplier, body.revision()));
        return read(actor, supplier);
    }

    @Transactional
    Map<String, Object> transition(CorePrincipal actor, UUID supplier, Revision body, boolean activate) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        var profile = profile(supplier);
        store.revision(profile, body.revision());
        String status = (String) profile.get("status");
        if (activate) {
            if ("ACTIVE".equals(status) || !Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM casms_core.supplier_capability WHERE supplier_id = ?)
                    """, Boolean.class, supplier))) {
                throw error(CONFLICT);
            }
        } else {
            store.state(profile, "ACTIVE");
            store.jdbc.update("""
                    DELETE FROM casms_core.user_invite
                    WHERE user_id IN (SELECT user_id FROM casms_core.supplier_account WHERE supplier_id = ?)
                    """, supplier);
            store.jdbc.update("""
                    UPDATE casms_core.offline_session
                    SET status = 'REVOKED'
                    WHERE actor_user_id IN (SELECT user_id FROM casms_core.supplier_account WHERE supplier_id = ?)
                      AND status = 'ACTIVE'
                    """, supplier);
            store.jdbc.update("""
                    UPDATE casms_core.app_user u SET status = 'DISABLED'
                    FROM casms_core.supplier_account b
                    WHERE u.id = b.user_id AND b.supplier_id = ? AND u.status IN ('ACTIVE', 'PENDING')
                    """, supplier);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.supplier SET status = ?, updated_by = ? WHERE id = ? AND revision = ?
                """, activate ? "ACTIVE" : "INACTIVE", actor.id(), supplier, body.revision()));
        return read(actor, supplier);
    }

    Map<String, Object> profile(UUID supplier) {
        return store.one("SELECT " + PROFILE + " FROM casms_core.supplier WHERE id = ?", supplier);
    }

    private String email(String value) {
        String email = optional(value, 254);
        if (email != null && !email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw error(BAD_REQUEST);
        }
        return email;
    }
}

