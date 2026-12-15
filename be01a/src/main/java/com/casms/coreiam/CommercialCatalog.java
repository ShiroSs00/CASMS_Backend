package com.casms.coreiam;

import java.time.LocalDate;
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
class CommercialCatalog {
    private static final String BUSINESS_DATE = " CROSS JOIN (VALUES (CAST(? AS date))) vn(today)";
    private final CatalogStore store;
    private final SupplierCatalog suppliers;
    private final CatalogTime time;

    CommercialCatalog(CatalogStore store, SupplierCatalog suppliers, CatalogTime time) {
        this.store = store;
        this.suppliers = suppliers;
        this.time = time;
    }

    @Transactional(readOnly = true)
    CatalogStore.Page contracts(CorePrincipal actor, UUID supplier, Map<String, String> filters) {
        UUID tenant = supplier;
        if (tenant == null) {
            tenant = store.own(actor);
        } else {
            store.authorize(actor, ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, CRUISE_MANAGER, FINANCE_OFFICER);
            suppliers.profile(tenant);
        }
        return store.page("c.*, (c.status = 'ACTIVE' AND vn.today BETWEEN c.valid_from AND c.valid_to) AS eligible",
                CONTRACT.sqlName + " c" + BUSINESS_DATE, "c.supplier_id = ?", "c.code", filters, time.today(), tenant);
    }

    @Transactional
    Map<String, Object> createContract(CorePrincipal actor, UUID supplier, Contract body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        suppliers.profile(supplier);
        contractDates(body.validFrom(), body.validTo());
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.supplier_contract(id, supplier_id, code, valid_from, valid_to, signed_on,
                    document_ref, terms, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, supplier, code(body.code()), body.validFrom(), body.validTo(), body.signedOn(),
                optional(body.documentRef(), 2000), optional(body.terms(), 20000), actor.id(), actor.id());
        return store.row(CONTRACT, id, supplier);
    }

    @Transactional
    Map<String, Object> editContract(CorePrincipal actor, UUID supplier, UUID id, ContractEdit body) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        var existing = store.row(CONTRACT, id, supplier);
        store.revision(existing, body.revision());
        store.state(existing, "DRAFT");
        contractDates(body.validFrom(), body.validTo());
        store.changed(store.jdbc.update("""
                UPDATE casms_core.supplier_contract
                SET valid_from = ?, valid_to = ?, signed_on = ?, document_ref = ?, terms = ?, updated_by = ?
                WHERE id = ? AND supplier_id = ? AND revision = ? AND submitted_at IS NULL
                """, body.validFrom(), body.validTo(), body.signedOn(), optional(body.documentRef(), 2000),
                optional(body.terms(), 20000), actor.id(), id, supplier, body.revision()));
        return store.row(CONTRACT, id, supplier);
    }

    @Transactional
    Map<String, Object> contractTransition(CorePrincipal actor, UUID supplier, UUID id, Revision body, String action) {
        store.lock(actor, "submit".equals(action) ? ACTIVITY_SERVICE_MANAGER : OPERATIONS_MANAGER);
        var existing = store.row(CONTRACT, id, supplier);
        store.revision(existing, body.revision());
        if (!"terminate".equals(action)) {
            time.requireUnexpired(time.date(existing, "valid_to"), time.today());
        }
        String assignment = switch (action) {
            case "submit" -> {
                store.state(existing, "DRAFT");
                if (existing.get("submitted_at") != null) {
                    throw error(CONFLICT);
                }
                yield "submitted_by = ?, submitted_at = now(), updated_by = ?";
            }
            case "approve" -> {
                store.state(existing, "DRAFT");
                yield "approved_by = ?, approved_at = now(), updated_by = ?, status = 'ACTIVE'";
            }
            case "terminate" -> {
                store.state(existing, "ACTIVE");
                yield "updated_by = ?, status = 'TERMINATED'";
            }
            default -> throw error(NOT_FOUND);
        };
        String sql = "UPDATE casms_core.supplier_contract SET " + assignment
                + " WHERE id = ? AND supplier_id = ? AND revision = ?";
        store.changed("terminate".equals(action)
                ? store.jdbc.update(sql, actor.id(), id, supplier, body.revision())
                : store.jdbc.update(sql, actor.id(), actor.id(), id, supplier, body.revision()));
        return store.row(CONTRACT, id, supplier);
    }

    @Transactional(readOnly = true)
    CatalogStore.Page rates(CorePrincipal actor, UUID supplier, UUID contract, Map<String, String> filters) {
        UUID tenant = supplier;
        if (tenant == null) {
            tenant = store.own(actor);
        } else {
            store.authorize(actor, ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, CRUISE_MANAGER, FINANCE_OFFICER);
        }
        store.row(CONTRACT, contract, tenant);
        String fields = """
                r.*, (r.status = 'APPROVED' AND vn.today BETWEEN r.effective_from AND r.effective_to
                    AND EXISTS (SELECT 1 FROM casms_core.supplier_contract c
                        JOIN casms_core.supplier s ON s.id = c.supplier_id
                        JOIN casms_core.offering o ON o.id = r.offering_id AND o.supplier_id = c.supplier_id
                        WHERE c.id = r.contract_id AND c.supplier_id = r.supplier_id
                            AND c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND o.status = 'ACTIVE'
                            AND vn.today BETWEEN c.valid_from AND c.valid_to)) AS eligible
                """;
        return store.page(fields, RATE.sqlName + " r" + BUSINESS_DATE, "r.supplier_id = ? AND r.contract_id = ?",
                "r.status", filters, time.today(), tenant, contract);
    }

    @Transactional
    Map<String, Object> proposeRate(CorePrincipal actor, UUID contract, Rate body) {
        UUID supplier = store.lockOwn(actor);
        var parent = store.row(CONTRACT, contract, supplier);
        var offering = store.row(OFFERING, required(body.offeringId()), supplier);
        LocalDate today = time.today();
        requireProposable(parent, today);
        if ("RETIRED".equals(offering.get("status"))) {
            throw error(CONFLICT);
        }
        dateRange(body.effectiveFrom(), body.effectiveTo());
        if (body.effectiveFrom().isBefore(time.date(parent, "valid_from"))
                || body.effectiveTo().isAfter(time.date(parent, "valid_to"))) {
            throw error(BAD_REQUEST);
        }
        time.requireUnexpired(body.effectiveTo(), today);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.contract_offering(id, contract_id, supplier_id, offering_id, price_vnd,
                    commission_rate, effective_from, effective_to, proposed_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, contract, supplier, body.offeringId(), amount(body.priceVnd()),
                commission(body.commissionRate()), body.effectiveFrom(), body.effectiveTo(), actor.id(), actor.id());
        return rate(supplier, contract, id);
    }

    @Transactional
    Map<String, Object> rateTransition(CorePrincipal actor, UUID supplier, UUID contract, UUID id,
                                       Revision body, String action) {
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        var record = rate(supplier, contract, id);
        store.revision(record, body.revision());
        store.state(record, "retire".equals(action) ? "APPROVED" : "PROPOSED");
        String next = switch (action) {
            case "approve" -> "APPROVED";
            case "reject" -> "REJECTED";
            case "retire" -> "RETIRED";
            default -> throw error(NOT_FOUND);
        };
        if ("approve".equals(action)) {
            LocalDate today = time.today();
            var parent = store.row(CONTRACT, contract, supplier);
            store.state(parent, "ACTIVE");
            time.requireUnexpired(time.date(parent, "valid_to"), today);
            time.requireUnexpired(time.date(record, "effective_to"), today);
            lockOffering((UUID) record.get("offering_id"), supplier);
            store.changed(store.jdbc.update("""
                    UPDATE casms_core.contract_offering
                    SET status = ?, updated_by = ?, approved_by = ?, approved_at = now()
                    WHERE id = ? AND supplier_id = ? AND contract_id = ? AND revision = ?
                    """, next, actor.id(), actor.id(), id, supplier, contract, body.revision()));
        } else {
            store.changed(store.jdbc.update("""
                    UPDATE casms_core.contract_offering SET status = ?, updated_by = ?
                    WHERE id = ? AND supplier_id = ? AND contract_id = ? AND revision = ?
                    """, next, actor.id(), id, supplier, contract, body.revision()));
        }
        return rate(supplier, contract, id);
    }

    @Transactional(readOnly = true)
    CatalogStore.Page teams(CorePrincipal actor, UUID supplier, Map<String, String> filters) {
        UUID tenant = supplier;
        String fields = "t.*";
        if (tenant == null) {
            tenant = store.own(actor);
        } else {
            store.authorize(actor, ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, FINANCE_OFFICER);
            suppliers.profile(tenant);
            if (actor.role() == SHIP_MANAGER) {
                fields = "t.id, t.supplier_id, t.contract_id, t.code, t.name, t.team_type, t.headcount, t.status, t.version";
            }
        }
        fields += """
                , (t.status = 'APPROVED' AND vn.today >= (t.approved_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                    AND EXISTS (SELECT 1 FROM casms_core.supplier_contract c
                    JOIN casms_core.supplier s ON s.id = c.supplier_id
                    WHERE c.id = t.contract_id AND c.supplier_id = t.supplier_id
                        AND c.status = 'ACTIVE' AND s.status = 'ACTIVE'
                        AND vn.today BETWEEN c.valid_from AND c.valid_to)) AS eligible
                """;
        return store.page(fields, TEAM.sqlName + " t" + BUSINESS_DATE, "t.supplier_id = ?", "t.name",
                filters, time.today(), tenant);
    }

    @Transactional
    Map<String, Object> proposeTeam(CorePrincipal actor, UUID tenant, Team body) {
        UUID supplier = tenant;
        if (supplier == null) {
            supplier = store.lockOwn(actor);
        } else {
            store.lock(actor, ACTIVITY_SERVICE_MANAGER);
        }
        var contract = store.row(CONTRACT, required(body.contractId()), supplier);
        var previous = body.previousTeamId() == null ? null : store.row(TEAM, body.previousTeamId(), supplier);
        requireProposable(contract, time.today());
        String teamCode = code(body.code());
        String teamType = required(body.teamType()).name();
        Integer latest = store.jdbc.queryForObject("""
                SELECT max(version) FROM casms_core.supplier_team WHERE supplier_id = ? AND code = ?
                """, Integer.class, supplier, teamCode);
        int version = 1;
        if (previous != null) {
            int previousVersion = ((Number) previous.get("version")).intValue();
            if (!teamCode.equals(previous.get("code")) || !teamType.equals(previous.get("team_type"))
                    || !Integer.valueOf(previousVersion).equals(latest)
                    || !("APPROVED".equals(previous.get("status")) || "RETIRED".equals(previous.get("status")))) {
                throw error(CONFLICT);
            }
            version = previousVersion + 1;
        } else if (latest != null) {
            throw error(CONFLICT);
        }
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.supplier_team(id, supplier_id, contract_id, code, name, team_type, headcount,
                    contact_name, price_per_day_vnd, previous_team_id, version, proposed_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, supplier, body.contractId(), teamCode, text(body.name(), 200),
                teamType, positive(body.headcount()), optional(body.contactName(), 200),
                amount(body.pricePerDayVnd()), body.previousTeamId(), version, actor.id(), actor.id());
        return store.row(TEAM, id, supplier);
    }

    @Transactional
    Map<String, Object> teamTransition(CorePrincipal actor, UUID supplier, UUID id, Revision body, boolean approve) {
        store.lock(actor, OPERATIONS_MANAGER);
        var row = store.row(TEAM, id, supplier);
        store.revision(row, body.revision());
        store.state(row, approve ? "PROPOSED" : "APPROVED");
        if (approve) {
            var contract = store.row(CONTRACT, (UUID) row.get("contract_id"), supplier);
            store.state(contract, "ACTIVE");
            LocalDate today = time.today();
            time.requireUnexpired(time.date(contract, "valid_to"), today);
            UUID predecessor = (UUID) row.get("previous_team_id");
            if (predecessor != null) {
                time.requireCurrent(time.date(contract, "valid_from"), time.date(contract, "valid_to"), today);
                store.jdbc.update("""
                        UPDATE casms_core.supplier_team SET status = 'RETIRED', updated_by = ?
                        WHERE id = ? AND supplier_id = ? AND status = 'APPROVED'
                        """, actor.id(), predecessor, supplier);
            }
            store.changed(store.jdbc.update("""
                    UPDATE casms_core.supplier_team
                    SET status = 'APPROVED', approved_by = ?, approved_at = now(), updated_by = ?
                    WHERE id = ? AND supplier_id = ? AND revision = ?
                    """, actor.id(), actor.id(), id, supplier, body.revision()));
        } else {
            store.changed(store.jdbc.update("""
                    UPDATE casms_core.supplier_team SET status = 'RETIRED', updated_by = ?
                    WHERE id = ? AND supplier_id = ? AND revision = ?
                    """, actor.id(), id, supplier, body.revision()));
        }
        return store.row(TEAM, id, supplier);
    }

    private void requireProposable(Map<String, Object> contract, LocalDate today) {
        if (!("ACTIVE".equals(contract.get("status")) || "DRAFT".equals(contract.get("status")))) {
            throw error(CONFLICT);
        }
        time.requireUnexpired(time.date(contract, "valid_to"), today);
    }

    private Map<String, Object> rate(UUID supplier, UUID contract, UUID id) {
        return store.one("SELECT * FROM casms_core.contract_offering WHERE id = ? AND contract_id = ? AND supplier_id = ?",
                id, contract, supplier);
    }

    private void lockOffering(UUID offering, UUID supplier) {
        store.one("SELECT id FROM casms_core.offering WHERE id = ? AND supplier_id = ? FOR UPDATE", offering, supplier);
    }
}

