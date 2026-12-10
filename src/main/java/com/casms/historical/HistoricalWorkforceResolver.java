package com.casms.historical;

import com.casms.ship.service.CruiseSupplierWorkforceService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;

/**
 * Cross-contract V4 Workforce Resolver (HIST-WF-01 / HIST-WF-02):
 * Resolves all 8 v4_* staging workforce tables against real domain ShipWorkforceRequirement,
 * SupplierContractOffering, SupplierWorkforceCapacityPool, internal company users, and safety evidence
 * WITHOUT fabricating commercial rosters, certificates, or unverified suppliers.
 */
@Component
@Profile("historical-import")
@RequiredArgsConstructor
public class HistoricalWorkforceResolver {

    private final JdbcTemplate jdbc;

    public record WorkforceResolutionReport(
            int totalRequirementRows,
            int resolvedRequirements,
            int totalOfferingRows,
            int resolvedOfferings,
            int totalInternalStaffRows,
            int resolvedInternalStaff,
            List<String> blockers) {
        public boolean ready() {
            return blockers.isEmpty();
        }
    }

    public WorkforceResolutionReport validateWorkforceChains(
            List<Map<String, Object>> requirements,
            List<Map<String, Object>> offerings,
            List<Map<String, Object>> pools,
            List<Map<String, Object>> orders,
            List<Map<String, Object>> safetyRows,
            List<Map<String, Object>> internalStaffRows) {

        List<String> blockers = new ArrayList<>();
        int resolvedReq = 0;
        for (var r : requirements) {
            String key = str(r.get("requirement_key"));
            String shipIdStr = str(r.get("ship_id"));
            Integer expectedPax = intVal(r.get("expected_passengers"));
            String scope = strOr(r.get("traffic_scope"), "DOMESTIC");
            LocalDate effectiveOn = parseDate(r.get("effective_on"));
            if (shipIdStr == null || expectedPax == null || effectiveOn == null) {
                blockers.add("V4_REQ_INCOMPLETE:" + key);
                continue;
            }
            Long matched = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM "ShipWorkforceRequirement"
                    WHERE status='APPROVED'
                      AND effective_from <= ?
                      AND (effective_to IS NULL OR effective_to > ?)
                      AND (traffic_scope='ALL' OR traffic_scope=?)
                      AND max_service_passengers >= ?
                      AND (ship_id = ?::uuid OR ship_id IS NULL)
                    """, Long.class, java.sql.Date.valueOf(effectiveOn), java.sql.Date.valueOf(effectiveOn),
                    scope, expectedPax, shipIdStr);
            if (matched == null || matched == 0L) {
                blockers.add("V4_APPROVED_REQUIREMENT_MISSING:" + key + ":pax=" + expectedPax + ":date=" + effectiveOn);
            } else {
                resolvedReq++;
            }
        }

        int resolvedOff = 0;
        for (var o : offerings) {
            String key = str(o.get("offering_set_key"));
            String group = strOr(o.get("workforce_group"), "SHIP_CREW");
            LocalDate startsOn = parseDate(o.get("service_start_date"));
            LocalDate endsOn = parseDate(o.get("service_end_date"));
            if (startsOn == null || endsOn == null) {
                blockers.add("V4_OFFERING_WINDOW_MISSING:" + key);
                continue;
            }
            String cap = "HOUSEKEEPING".equalsIgnoreCase(group) ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY";
            Long eligibleOfferings = jdbc.queryForObject("""
                    SELECT COUNT(*)
                    FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                    JOIN "Supplier" s ON s.supplier_id=k.supplier_id
                    WHERE o.workforce_position IS NOT NULL
                      AND o.retired_at IS NULL
                      AND COALESCE(o.package_status, 'DRAFT') = 'ACTIVE'
                      AND k.status = 'ACTIVE'
                      AND k.valid_from <= ? AND k.valid_to >= ?
                      AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED'
                      AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability=?)
                    """, Long.class, java.sql.Date.valueOf(startsOn), java.sql.Date.valueOf(endsOn), cap);
            if (eligibleOfferings == null || eligibleOfferings == 0L) {
                blockers.add("V4_ACTIVE_VERIFIED_PACKAGE_MISSING:" + key + ":group=" + group + ":window=" + startsOn + ".." + endsOn);
            } else {
                resolvedOff++;
            }
        }

        // Verify positive ordered quantities and valid pricing units on all V4 orders
        for (var ord : orders) {
            String key = str(ord.get("order_set_key"));
            Integer qty = intVal(ord.get("ordered_quantity"));
            String unit = str(ord.get("pricing_unit"));
            if (qty != null && qty <= 0) {
                blockers.add("V4_ORDER_QUANTITY_INVALID:" + key);
            }
            if (unit != null && !unit.isBlank()) {
                try {
                    CruiseSupplierWorkforceService.computeBillableQuantity(unit, Math.max(1, qty == null ? 1 : qty), 1, 1);
                } catch (Exception ex) {
                    blockers.add("V4_ORDER_PRICING_UNIT_INVALID:" + key + ":" + unit);
                }
            }
        }

        // Verify internal company staff availability (no outsourced accounts)
        int resolvedStaff = 0;
        for (var st : internalStaffRows) {
            String key = str(st.get("assignment_key"));
            String role = str(st.get("role_code"));
            if (role == null) {
                blockers.add("V4_INTERNAL_STAFF_ROLE_MISSING:" + key);
                continue;
            }
            Long activeUsers = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM "User" u
                    JOIN "UserRole" ur ON ur.user_id=u.user_id
                    WHERE u.status='ACTIVE' AND ur.role=?
                    """, Long.class, role);
            if (activeUsers == null || activeUsers == 0L) {
                blockers.add("V4_INTERNAL_COMPANY_USER_MISSING:" + key + ":role=" + role);
            } else {
                resolvedStaff++;
            }
        }

        // Verify mandatory safety evidence references are explicitly supplied (never fabricated)
        for (var sf : safetyRows) {
            String key = str(sf.get("safety_key"));
            String ref = str(sf.get("evidence_ref"));
            if (ref == null || ref.isBlank()) {
                blockers.add("V4_MANDATORY_SAFETY_EVIDENCE_UNRESOLVED:" + key);
            }
        }

        return new WorkforceResolutionReport(
                requirements.size(), resolvedReq,
                offerings.size(), resolvedOff,
                internalStaffRows.size(), resolvedStaff,
                List.copyOf(blockers));
    }

    private static String str(Object v) {
        if (v == null) return null;
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String strOr(Object v, String fallback) {
        String s = str(v);
        return s == null ? fallback : s;
    }

    private static Integer intVal(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(v.toString().trim()); } catch (Exception e) { return null; }
    }

    private static LocalDate parseDate(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate ld) return ld;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        try { return LocalDate.parse(v.toString().trim().substring(0, 10)); } catch (Exception e) { return null; }
    }
}
