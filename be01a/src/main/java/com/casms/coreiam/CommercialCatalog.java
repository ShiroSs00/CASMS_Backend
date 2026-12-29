package com.casms.coreiam;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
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
class CommercialCatalog {
    private static final String BUSINESS_DATE = " CROSS JOIN (VALUES (CAST(? AS date))) vn(today)";
    private static final String PLANNING_WINDOW = " CROSS JOIN (VALUES (CAST(? AS date), CAST(? AS date), CAST(? AS date))) vn(today, use_from, use_to)";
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
        var planning = parsePlanningWindow(filters);
        if (planning == null) {
            return store.page("c.*, (c.status = 'ACTIVE' AND vn.today BETWEEN c.valid_from AND c.valid_to) AS eligible",
                    CONTRACT.sqlName + " c" + BUSINESS_DATE, "c.supplier_id = ?", "c.code", filters, time.today(), tenant);
        }
        String planCond = "(c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND c.valid_from <= vn.use_from AND c.valid_to >= vn.use_to)";
        String fields = "c.*, (c.status = 'ACTIVE' AND vn.today BETWEEN c.valid_from AND c.valid_to) AS eligible, "
                + planCond + " AS planning_eligible, "
                + "CASE WHEN s.status <> 'ACTIVE' THEN 'SUPPLIER_NOT_ACTIVE' "
                + "WHEN c.status <> 'ACTIVE' THEN 'CONTRACT_NOT_ACTIVE' "
                + "WHEN c.valid_from > vn.use_from OR c.valid_to < vn.use_to THEN 'CONTRACT_DATE_OUT_OF_RANGE' "
                + "ELSE NULL END AS planning_blocker_reason";
        String where = "c.supplier_id = ?" + (planning.onlyEligible() ? " AND " + planCond : "");
        return store.pageOrdered(fields,
                CONTRACT.sqlName + " c JOIN casms_core.supplier s ON s.id = c.supplier_id" + PLANNING_WINDOW,
                where, "c.code", "c.id", planning.cleanFilters(), time.today(), planning.useFrom(), planning.useTo(), tenant);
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
        store.lock(actor, "submit".equals(action) ? ACTIVITY_SERVICE_MANAGER : FINANCE_OFFICER);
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
                var blockers = committedCruiseBlockersForContract(id);
                if (!blockers.isEmpty()) {
                    throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                            "Cannot terminate contract committed on APPROVED or IN_PROGRESS cruises", blockers);
                }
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
        var planning = parsePlanningWindow(filters);
        if (planning == null) {
            String fields = """
                    r.*, o.code AS offering_code, o.name AS offering_name,
                    (r.status = 'APPROVED' AND vn.today BETWEEN r.effective_from AND r.effective_to
                        AND EXISTS (SELECT 1 FROM casms_core.supplier_contract c
                            JOIN casms_core.supplier s ON s.id = c.supplier_id
                            JOIN casms_core.offering o2 ON o2.id = r.offering_id AND o2.supplier_id = c.supplier_id
                            WHERE c.id = r.contract_id AND c.supplier_id = r.supplier_id
                                AND c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND o2.status = 'ACTIVE'
                                AND vn.today BETWEEN c.valid_from AND c.valid_to)) AS eligible
                    """;
            String fromSql = RATE.sqlName + " r LEFT JOIN casms_core.offering o ON o.id = r.offering_id AND o.supplier_id = r.supplier_id" + BUSINESS_DATE;
            return store.pageOrdered(fields, fromSql, "r.supplier_id = ? AND r.contract_id = ?",
                    "r.status", "r.id", filters, time.today(), tenant, contract);
        }
        String planCond = """
                (r.status = 'APPROVED' AND c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND o.status = 'ACTIVE'
                    AND r.effective_from <= vn.use_from AND r.effective_to >= vn.use_to
                    AND c.valid_from <= vn.use_from AND c.valid_to >= vn.use_to)
                """;
        String fields = """
                r.*, o.code AS offering_code, o.name AS offering_name,
                (r.status = 'APPROVED' AND vn.today BETWEEN r.effective_from AND r.effective_to
                    AND c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND o.status = 'ACTIVE'
                    AND vn.today BETWEEN c.valid_from AND c.valid_to) AS eligible,
                """ + planCond + """
                 AS planning_eligible,
                CASE WHEN s.status <> 'ACTIVE' THEN 'SUPPLIER_NOT_ACTIVE'
                     WHEN c.status <> 'ACTIVE' THEN 'CONTRACT_NOT_ACTIVE'
                     WHEN o.status <> 'ACTIVE' THEN 'OFFERING_NOT_ACTIVE'
                     WHEN r.status <> 'APPROVED' THEN 'RATE_NOT_APPROVED'
                     WHEN c.valid_from > vn.use_from OR c.valid_to < vn.use_to THEN 'CONTRACT_DATE_OUT_OF_RANGE'
                     WHEN r.effective_from > vn.use_from OR r.effective_to < vn.use_to THEN 'RATE_DATE_OUT_OF_RANGE'
                     ELSE NULL END AS planning_blocker_reason
                """;
        String table = RATE.sqlName + " r "
                + "JOIN casms_core.supplier_contract c ON c.id = r.contract_id AND c.supplier_id = r.supplier_id "
                + "JOIN casms_core.supplier s ON s.id = c.supplier_id "
                + "JOIN casms_core.offering o ON o.id = r.offering_id AND o.supplier_id = r.supplier_id"
                + PLANNING_WINDOW;
        String where = "r.supplier_id = ? AND r.contract_id = ?" + (planning.onlyEligible() ? " AND " + planCond : "");
        return store.pageOrdered(fields, table, where, "r.status", "r.id", planning.cleanFilters(),
                time.today(), planning.useFrom(), planning.useTo(), tenant, contract);
    }

    @Transactional
    Map<String, Object> proposeRate(CorePrincipal actor, UUID contract, Rate body) {
        UUID supplier = store.lockOwn(actor);
        var parent = store.row(CONTRACT, contract, supplier);
        var offering = store.row(OFFERING, required(body.offeringId()), supplier);
        LocalDate today = time.today();
        requireProposable(parent, today);
        if ("RETIRED".equals(offering.get("status"))) {
            throw error(CONFLICT, "OFFERING_RETIRED", "offeringId", "Cannot propose rate for a retired offering.");
        }
        dateRange(body.effectiveFrom(), body.effectiveTo());
        if (body.effectiveFrom().isBefore(time.date(parent, "valid_from"))
                || body.effectiveTo().isAfter(time.date(parent, "valid_to"))) {
            throw error(BAD_REQUEST, "RATE_OUTSIDE_CONTRACT_WINDOW", "effectiveFrom",
                    "Rate effective dates must stay within the contract validity window.");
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
        store.lock(actor, FINANCE_OFFICER);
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
            if ("retire".equals(action)) {
                var blockers = committedCruiseBlockersForRate(id);
                if (!blockers.isEmpty()) {
                    throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                            "Cannot retire commercial rate committed on APPROVED or IN_PROGRESS cruises", blockers);
                }
            }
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
        var planning = parsePlanningWindow(filters);
        if (planning == null) {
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
        String planCond = "(t.status = 'APPROVED' AND c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND c.valid_from <= vn.use_from AND c.valid_to >= vn.use_to)";
        fields += """
                , (t.status = 'APPROVED' AND vn.today >= (t.approved_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                    AND c.status = 'ACTIVE' AND s.status = 'ACTIVE'
                    AND vn.today BETWEEN c.valid_from AND c.valid_to) AS eligible,
                """ + planCond + """
                 AS planning_eligible,
                CASE WHEN s.status <> 'ACTIVE' THEN 'SUPPLIER_NOT_ACTIVE'
                     WHEN c.status <> 'ACTIVE' THEN 'CONTRACT_NOT_ACTIVE'
                     WHEN t.status <> 'APPROVED' THEN 'TEAM_NOT_APPROVED'
                     WHEN c.valid_from > vn.use_from OR c.valid_to < vn.use_to THEN 'CONTRACT_DATE_OUT_OF_RANGE'
                     ELSE NULL END AS planning_blocker_reason
                """;
        String table = TEAM.sqlName + " t "
                + "JOIN casms_core.supplier_contract c ON c.id = t.contract_id AND c.supplier_id = t.supplier_id "
                + "JOIN casms_core.supplier s ON s.id = c.supplier_id"
                + PLANNING_WINDOW;
        String where = "t.supplier_id = ?" + (planning.onlyEligible() ? " AND " + planCond : "");
        return store.pageOrdered(fields, table, where, "t.name", "t.id", planning.cleanFilters(),
                time.today(), planning.useFrom(), planning.useTo(), tenant);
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
            throw error(CONFLICT, "TEAM_CODE_ALREADY_EXISTS", "code",
                    "Crew team code already exists for this supplier.");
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
        store.lock(actor, ACTIVITY_SERVICE_MANAGER);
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
            var blockers = committedCruiseBlockersForTeam(id);
            if (!blockers.isEmpty()) {
                throw new IamRuleViolationException(CONFLICT, "OPERATIONAL_BLOCKER",
                        "Cannot retire crew package committed on APPROVED or IN_PROGRESS cruises", blockers);
            }
            store.changed(store.jdbc.update("""
                    UPDATE casms_core.supplier_team SET status = 'RETIRED', updated_by = ?
                    WHERE id = ? AND supplier_id = ? AND revision = ?
                    """, actor.id(), id, supplier, body.revision()));
        }
        return store.row(TEAM, id, supplier);
    }

    private void requireProposable(Map<String, Object> contract, LocalDate today) {
        if (!("ACTIVE".equals(contract.get("status")) || "DRAFT".equals(contract.get("status")))) {
            throw error(CONFLICT, "CONTRACT_NOT_PROPOSABLE", "contractId",
                    "Contract status does not allow new proposals.");
        }
        if (today.isAfter(time.date(contract, "valid_to"))) {
            throw error(CONFLICT, "CONTRACT_EXPIRED", "contractId",
                    "Contract validity window has expired.");
        }
    }

    private Map<String, Object> rate(UUID supplier, UUID contract, UUID id) {
        return store.one("SELECT * FROM casms_core.contract_offering WHERE id = ? AND contract_id = ? AND supplier_id = ?",
                id, contract, supplier);
    }

    private void lockOffering(UUID offering, UUID supplier) {
        store.one("SELECT id FROM casms_core.offering WHERE id = ? AND supplier_id = ? FOR UPDATE", offering, supplier);
    }

    private PlanningWindow parsePlanningWindow(Map<String, String> filters) {
        if (filters == null) return null;
        boolean hasFrom = filters.containsKey("useFrom");
        boolean hasTo = filters.containsKey("useTo");
        boolean hasOnly = filters.containsKey("planningEligibleOnly");
        if (!hasFrom && !hasTo && !hasOnly) return null;
        if (!hasFrom && !hasTo) {
            throw error(BAD_REQUEST);
        }
        LocalDate from;
        LocalDate to;
        try {
            from = LocalDate.parse(hasFrom ? filters.get("useFrom") : filters.get("useTo"));
            to = LocalDate.parse(hasTo ? filters.get("useTo") : filters.get("useFrom"));
        } catch (DateTimeParseException | NullPointerException ex) {
            throw error(BAD_REQUEST);
        }
        dateRange(from, to);
        boolean onlyEligible = false;
        if (hasOnly) {
            String raw = filters.get("planningEligibleOnly");
            if ("true".equalsIgnoreCase(raw)) {
                onlyEligible = true;
            } else if (!"false".equalsIgnoreCase(raw)) {
                throw error(BAD_REQUEST);
            }
        }
        var clean = new HashMap<>(filters);
        clean.remove("useFrom");
        clean.remove("useTo");
        clean.remove("planningEligibleOnly");
        return new PlanningWindow(from, to, onlyEligible, clean);
    }

    private List<IamRuleViolationException.OperationalBlocker> committedCruiseBlockersForContract(UUID contractId) {
        return store.jdbc.query("""
                SELECT DISTINCT c.id AS entity_id, c.code AS entity_code, c.status AS entity_status
                FROM casms_core.cruise c
                WHERE c.status IN ('APPROVED', 'IN_PROGRESS')
                  AND (EXISTS (SELECT 1 FROM casms_core.cruise_team ct WHERE ct.cruise_id = c.id AND ct.contract_id = ?)
                    OR EXISTS (SELECT 1 FROM casms_core.cruise_offering co WHERE co.cruise_id = c.id AND co.contract_id = ?))
                ORDER BY c.code ASC, c.id ASC
                """, (rs, rowNum) -> {
            String code = rs.getString("entity_code");
            String status = rs.getString("entity_status");
            return new IamRuleViolationException.OperationalBlocker(
                    "CRUISE", rs.getObject("entity_id", UUID.class), code, "CONTRACT", status,
                    "Contract is committed on " + status + " cruise " + code);
        }, contractId, contractId);
    }

    private List<IamRuleViolationException.OperationalBlocker> committedCruiseBlockersForRate(UUID rateId) {
        return store.jdbc.query("""
                SELECT DISTINCT c.id AS entity_id, c.code AS entity_code, c.status AS entity_status
                FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.rate_id = ? AND c.status IN ('APPROVED', 'IN_PROGRESS')
                ORDER BY c.code ASC, c.id ASC
                """, (rs, rowNum) -> {
            String code = rs.getString("entity_code");
            String status = rs.getString("entity_status");
            return new IamRuleViolationException.OperationalBlocker(
                    "CRUISE", rs.getObject("entity_id", UUID.class), code, "COMMERCIAL_RATE", status,
                    "Commercial rate is committed on " + status + " cruise " + code);
        }, rateId);
    }

    private List<IamRuleViolationException.OperationalBlocker> committedCruiseBlockersForTeam(UUID teamId) {
        return store.jdbc.query("""
                SELECT DISTINCT c.id AS entity_id, c.code AS entity_code, c.status AS entity_status
                FROM casms_core.cruise_team ct
                JOIN casms_core.cruise c ON c.id = ct.cruise_id
                WHERE ct.supplier_team_id = ? AND c.status IN ('APPROVED', 'IN_PROGRESS')
                ORDER BY c.code ASC, c.id ASC
                """, (rs, rowNum) -> {
            String code = rs.getString("entity_code");
            String status = rs.getString("entity_status");
            return new IamRuleViolationException.OperationalBlocker(
                    "CRUISE", rs.getObject("entity_id", UUID.class), code, "CREW_PACKAGE", status,
                    "Crew package is committed on " + status + " cruise " + code);
        }, teamId);
    }

    private record PlanningWindow(LocalDate useFrom, LocalDate useTo, boolean onlyEligible,
                                  Map<String, String> cleanFilters) {}
}

