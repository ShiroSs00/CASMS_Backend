package com.casms.coreiam;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.*;
import static com.casms.coreiam.ReportingSettlementDtos.*;
import static org.springframework.http.HttpStatus.*;

@Service
class ReportingSettlementService {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final List<String> MANDATORY_COST_TYPES = List.of(
            "SHIP_CREW_RENTAL", "HOUSEKEEPING_RENTAL", "FUEL", "SHIP_PORT_FEE");

    private final CatalogStore store;
    private final BookingClock clock;
    private final BookingPaymentService bookingPaymentService;

    ReportingSettlementService(CatalogStore store, BookingClock clock, BookingPaymentService bookingPaymentService) {
        this.store = store;
        this.clock = clock;
        this.bookingPaymentService = bookingPaymentService;
    }

    private static final Set<String> FINANCE_RECON_METRICS = Set.of(
            "unallocatedReceiptsVnd", "overpaymentExcessVnd", "underpaidAmountVnd", "ALL");

    private static final String RECON_UNALLOCATED_CONTRIBUTION_SQL = """
            CASE
              WHEN pr.exception_type = 'OVERPAID' AND pr.booking_id IS NOT NULL AND EXISTS (
                SELECT 1 FROM casms_core.verified_bank_transaction vbt WHERE vbt.booking_id = pr.booking_id
              )
                THEN greatest(pr.received_amount_vnd - coalesce(pr.expected_amount_vnd, 0), 0)
              WHEN pr.exception_type IN ('UNMATCHED', 'UNDERPAID', 'OVERPAID', 'LATE_AFTER_EXPIRY', 'BOOKING_CANCELLED', 'DUPLICATE_PAYMENT', 'CRUISE_CANCELLED_PAID')
                THEN pr.received_amount_vnd
              ELSE 0
            END
            """;

    private static final Set<String> FINANCE_DATE_BASES = Set.of(
            "PLANNED_DEPARTURE", "BOOKING_CREATED", "PAYMENT_RECEIVED", "ACTUAL_COMPLETION");
    private static final Set<String> SUPPLIER_DATE_BASES = Set.of(
            "PLANNED_DEPARTURE", "USAGE_OCCURRED");

    // ========================================================================
    // BE07-05 & CLEAN06-05: Actual Cost Verification Workflow
    // ========================================================================

    @Transactional
    CruiseCostVerificationView submitActualCost(CorePrincipal actor, UUID cruiseId, UUID costId, ActualCostSubmitRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER);
        if (req == null || req.actualVnd() == null || req.actualVnd() < 0
                || req.evidenceRef() == null || req.evidenceRef().isBlank()
                || req.evidenceRef().trim().length() > 500
                || (req.note() != null && req.note().trim().length() > 500)) {
            throw error(BAD_REQUEST);
        }
        // BE-14 + C06-F11: Consistent lock order (cruise -> cruise_cost), IN_PROGRESS/COMPLETED only, block if settled
        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        if (!List.of("IN_PROGRESS", "COMPLETED").contains(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        var cost = store.one("SELECT * FROM casms_core.cruise_cost WHERE id = ? AND cruise_id = ? FOR UPDATE", costId, cruiseId);
        Long finalizedSettlements = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.supplier_settlement
                WHERE cruise_id = ? AND status IN ('FINALIZED', 'PAID')
                """, Long.class, cruiseId);
        if (finalizedSettlements != null && finalizedSettlements > 0L) {
            throw error(CONFLICT);
        }
        String prevStatus = string(cost, "verification_status");
        if ("VERIFIED".equals(prevStatus)) {
            throw error(CONFLICT);
        }
        // Require explicit revision precondition if overwriting an already SUBMITTED cost (or whenever revision is supplied)
        if (req.revision() != null) {
            store.revision(cost, req.revision());
        } else if ("SUBMITTED".equals(prevStatus)) {
            throw error(CONFLICT);
        }
        Long prevActual = longOrNull(cost, "actual_vnd");
        Instant now = clock.now();
        store.jdbc.update("""
                UPDATE casms_core.cruise_cost
                SET actual_vnd = ?, verification_status = 'SUBMITTED', evidence_ref = ?,
                    submitted_by = ?, submitted_at = ?, return_reason = NULL, revision = revision + 1
                WHERE id = ?
                """, req.actualVnd(), req.evidenceRef().trim(), actor.id(), Timestamp.from(now), costId);
        recordCostHistory(costId, cruiseId, "ACTUAL_SUBMITTED", prevActual, req.actualVnd(),
                prevStatus, "SUBMITTED", req.evidenceRef().trim(), trimOrNull(req.note()), actor.id(), now);
        return loadCostVerificationView(costId);
    }

    @Transactional
    CruiseCostVerificationView verifyActualCost(CorePrincipal actor, UUID cruiseId, UUID costId, ActualCostVerifyRequest req) {
        store.authorize(actor, FINANCE_OFFICER);
        if (req == null || req.revision() == null
                || (req.note() != null && req.note().trim().length() > 500)) throw error(BAD_REQUEST);
        var cost = store.one("SELECT * FROM casms_core.cruise_cost WHERE id = ? AND cruise_id = ? FOR UPDATE", costId, cruiseId);
        store.revision(cost, req.revision());
        String prevStatus = string(cost, "verification_status");
        if (!"SUBMITTED".equals(prevStatus)) throw error(CONFLICT);
        if (actor.id().equals(uuid(cost, "submitted_by"))) throw error(FORBIDDEN);
        Long actual = longOrNull(cost, "actual_vnd");
        if (actual == null) throw error(CONFLICT);
        String evidence = string(cost, "evidence_ref");
        if (evidence == null || evidence.isBlank()) throw error(CONFLICT);
        Instant now = clock.now();
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise_cost
                SET verification_status = 'VERIFIED', verified_by = ?, verified_at = ?,
                    return_reason = NULL, revision = revision + 1
                WHERE id = ? AND revision = ?
                """, actor.id(), Timestamp.from(now), costId, req.revision()));
        recordCostHistory(costId, cruiseId, "VERIFIED", actual, actual,
                prevStatus, "VERIFIED", evidence, trimOrNull(req.note()), actor.id(), now);
        return loadCostVerificationView(costId);
    }

    @Transactional
    CruiseCostVerificationView returnActualCost(CorePrincipal actor, UUID cruiseId, UUID costId, ActualCostReturnRequest req) {
        store.authorize(actor, FINANCE_OFFICER);
        if (req == null || req.revision() == null || req.reason() == null || req.reason().isBlank()
                || req.reason().trim().length() > 500) {
            throw error(BAD_REQUEST);
        }
        var cost = store.one("SELECT * FROM casms_core.cruise_cost WHERE id = ? AND cruise_id = ? FOR UPDATE", costId, cruiseId);
        store.revision(cost, req.revision());
        String prevStatus = string(cost, "verification_status");
        if (!"SUBMITTED".equals(prevStatus)) throw error(CONFLICT);
        if (actor.id().equals(uuid(cost, "submitted_by"))) throw error(FORBIDDEN);
        Long actual = longOrNull(cost, "actual_vnd");
        Instant now = clock.now();
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise_cost
                SET verification_status = 'RETURNED', verified_by = ?, verified_at = ?,
                    return_reason = ?, revision = revision + 1
                WHERE id = ? AND revision = ?
                """, actor.id(), Timestamp.from(now), req.reason().trim(), costId, req.revision()));
        recordCostHistory(costId, cruiseId, "RETURNED", actual, actual,
                prevStatus, "RETURNED", string(cost, "evidence_ref"), req.reason().trim(), actor.id(), now);
        return loadCostVerificationView(costId);
    }

    @Transactional(readOnly = true)
    List<CruiseCostHistoryView> listCostHistory(CorePrincipal actor, UUID cruiseId, UUID costId) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER, CRUISE_MANAGER);
        store.one("SELECT id FROM casms_core.cruise_cost WHERE id = ? AND cruise_id = ?", costId, cruiseId);
        return store.jdbc.queryForList("""
                SELECT * FROM casms_core.cruise_cost_history
                WHERE cruise_cost_id = ? AND cruise_id = ?
                ORDER BY occurred_at DESC, id DESC
                """, costId, cruiseId).stream().map(r -> new CruiseCostHistoryView(
                uuid(r, "id"), uuid(r, "cruise_cost_id"), uuid(r, "cruise_id"), string(r, "action"),
                longOrNull(r, "previous_actual_vnd"), longOrNull(r, "new_actual_vnd"),
                string(r, "previous_status"), string(r, "new_status"),
                string(r, "evidence_ref"), string(r, "note"), uuid(r, "actor_user_id"), instant(r, "occurred_at")
        )).toList();
    }

    @Transactional(readOnly = true)
    List<CruiseCostVerificationView> listFinanceCosts(CorePrincipal actor, UUID cruiseId, String verificationStatus,
                                                      String costGroup, String costType) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER);
        StringBuilder sql = new StringBuilder("""
                SELECT cc.*, c.code AS cruise_code, c.title AS cruise_title
                FROM casms_core.cruise_cost cc
                JOIN casms_core.cruise c ON c.id = cc.cruise_id
                WHERE true
                """);
        List<Object> params = new ArrayList<>();
        if (cruiseId != null) { sql.append(" AND cc.cruise_id = ?"); params.add(cruiseId); }
        if (verificationStatus != null && !verificationStatus.isBlank()) {
            sql.append(" AND cc.verification_status = ?");
            params.add(verificationStatus.trim().toUpperCase(Locale.ROOT));
        }
        if (costGroup != null && !costGroup.isBlank()) {
            sql.append(" AND cc.cost_group = ?");
            params.add(costGroup.trim().toUpperCase(Locale.ROOT));
        }
        if (costType != null && !costType.isBlank()) {
            sql.append(" AND cc.cost_type = ?");
            params.add(costType.trim().toUpperCase(Locale.ROOT));
        }
        sql.append(" ORDER BY cc.submitted_at DESC NULLS LAST, cc.created_at DESC");
        return store.jdbc.queryForList(sql.toString(), params.toArray()).stream()
                .map(this::toCostVerificationView).toList();
    }

    // ========================================================================
    // BE07-06 & CLEAN06-07: Supplier Settlement (Commercial & Crew Rental)
    // ========================================================================

    @Transactional(readOnly = true)
    SettlementReadinessView evaluateSettlementReadiness(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER);
        return evaluateSettlementReadinessInternal(cruiseId);
    }

    private SettlementReadinessView evaluateSettlementReadinessInternal(UUID cruiseId) {
        var cruise = store.one("SELECT id, code, status FROM casms_core.cruise WHERE id = ?", cruiseId);
        String cruiseCode = string(cruise, "code");
        String status = string(cruise, "status");
        List<String> blockers = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> actions = new ArrayList<>();

        if (!"COMPLETED".equals(status)) {
            blockers.add("CRUISE_NOT_COMPLETED:" + status);
            actions.add("Complete cruise operations before generating or finalizing supplier settlements");
        }
        // CLEAN-07 (C07-F12): Enforce voyage data synchronization closure & expected source reconciliation
        // R01: Missing synchronization state MUST NOT be silently interpreted as completed synchronization!
        var syncStates = store.jdbc.queryForList(
                "SELECT sync_status, source_inventory_status FROM casms_core.cruise_sync_state WHERE cruise_id = ?", cruiseId);
        int totalSources = countInt("SELECT count(*) FROM casms_core.cruise_sync_source WHERE cruise_id = ?", cruiseId);
        int missingSources = countInt(
                "SELECT count(*) FROM casms_core.cruise_sync_source WHERE cruise_id = ? AND source_status <> 'RECONCILED'",
                cruiseId);
        if (missingSources > 0) {
            blockers.add("MISSING_EXPECTED_OFFLINE_SOURCES:" + missingSources);
            actions.add("Reconcile final manifests for all expected offline POS/capture sources");
        }
        if (syncStates.isEmpty()) {
            blockers.add("MISSING_SYNC_STATE");
            actions.add("Confirm expected capture source inventory and complete voyage synchronization before settlement");
        } else {
            String syncStatus = string(syncStates.getFirst(), "sync_status");
            String invStatus = string(syncStates.getFirst(), "source_inventory_status");
            if (!"LEGACY_PRE_V36".equals(invStatus)) {
                if (totalSources == 0 && !"VERIFIED_ZERO_SOURCES".equals(invStatus)) {
                    blockers.add("ZERO_SOURCES_NOT_CONFIRMED");
                    actions.add("Explicitly confirm zero-source voyage preparation before closing synchronization");
                }
                if (!"CLOSED".equals(syncStatus)) {
                    blockers.add("VOYAGE_SYNC_NOT_CLOSED:" + syncStatus);
                    actions.add("Close voyage offline data synchronization before generating or finalizing settlements");
                }
            }
        }
        int openReviews = countInt(
                "SELECT count(*) FROM casms_core.offline_event_inbox WHERE cruise_id = ? AND status = 'NEEDS_REVIEW'",
                cruiseId);
        if (openReviews > 0) {
            blockers.add("OPEN_OFFLINE_REVIEWS:" + openReviews);
            actions.add("Resolve all NEEDS_REVIEW offline events for this cruise");
        }
        int openRecons = countInt("""
                SELECT count(*) FROM casms_core.payment_reconciliation pr
                JOIN casms_core.booking b ON b.id = pr.booking_id
                WHERE b.cruise_id = ? AND pr.status IN ('OPEN', 'REFUND_PENDING')
                """, cruiseId);
        if (openRecons > 0) {
            blockers.add("OPEN_PAYMENT_RECONCILIATIONS:" + openRecons);
            actions.add("Resolve open payment reconciliation exceptions linked to bookings on this cruise");
        }
        var costs = store.jdbc.queryForList("SELECT cost_type, verification_status, actual_vnd FROM casms_core.cruise_cost WHERE cruise_id = ?", cruiseId);
        Set<String> verifiedTypes = new HashSet<>();
        int unverifiedCount = 0;
        for (var c : costs) {
            if ("VERIFIED".equals(string(c, "verification_status")) && c.get("actual_vnd") != null) {
                verifiedTypes.add(string(c, "cost_type"));
            } else {
                unverifiedCount++;
            }
        }
        if (costs.isEmpty() || unverifiedCount > 0) {
            blockers.add("UNVERIFIED_COSTS:" + unverifiedCount);
            actions.add("Submit and verify all actual cruise costs");
        }
        for (String reqType : MANDATORY_COST_TYPES) {
            if (!verifiedTypes.contains(reqType)) {
                blockers.add("MISSING_MANDATORY_COST:" + reqType);
                actions.add("Provide and verify mandatory cost category " + reqType);
            }
        }

        int commSources = countInt("""
                SELECT count(*) FROM casms_core.booking_offering_snapshot bos
                JOIN casms_core.booking b ON b.id = bos.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND bos.supplier_id IS NOT NULL
                """, cruiseId);
        int crewSources = countInt("SELECT count(*) FROM casms_core.cruise_team WHERE cruise_id = ?", cruiseId);
        Set<UUID> supIds = new LinkedHashSet<>();
        for (var r : store.jdbc.queryForList("""
                SELECT DISTINCT bos.supplier_id FROM casms_core.booking_offering_snapshot bos
                JOIN casms_core.booking b ON b.id = bos.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND bos.supplier_id IS NOT NULL
                """, cruiseId)) {
            supIds.add(uuid(r, "supplier_id"));
        }
        for (var r : store.jdbc.queryForList("SELECT DISTINCT supplier_id FROM casms_core.cruise_team WHERE cruise_id = ?", cruiseId)) {
            supIds.add(uuid(r, "supplier_id"));
        }
        if (supIds.isEmpty()) {
            warnings.add("NO_SUPPLIER_OBLIGATIONS");
        }
        return new SettlementReadinessView(cruiseId, cruiseCode, status, blockers.isEmpty(),
                List.copyOf(blockers), List.copyOf(warnings), commSources, crewSources,
                List.copyOf(supIds), List.copyOf(actions));
    }

    @Transactional
    List<SupplierSettlementView> generateCruiseSettlements(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, FINANCE_OFFICER);
        // R06: Consistent cruise-level concurrency lock (same order as finalizeSettlement, closeCruiseSync, reopenCruiseSync!)
        store.one("SELECT id FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended('casms-settlement-cruise:' || ?, 0))",
                Object.class, cruiseId.toString());

        SettlementReadinessView readiness = evaluateSettlementReadinessInternal(cruiseId);
        if (!readiness.ready()) {
            throw error(CONFLICT);
        }
        String cruiseCode = readiness.cruiseCode();
        Instant now = clock.now();

        // 1. Commercial Supplier Settlements (from confirmed booking_offering_snapshot)
        var commSuppliers = store.jdbc.queryForList("""
                SELECT DISTINCT bos.supplier_id
                FROM casms_core.booking_offering_snapshot bos
                JOIN casms_core.booking b ON b.id = bos.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND bos.supplier_id IS NOT NULL
                ORDER BY bos.supplier_id
                """, cruiseId);
        for (var row : commSuppliers) {
            UUID supplierId = uuid(row, "supplier_id");
            var existing = store.jdbc.queryForList("""
                    SELECT id FROM casms_core.supplier_settlement
                    WHERE cruise_id = ? AND supplier_id = ? AND settlement_type = 'COMMERCIAL'
                    """, cruiseId, supplierId);
            if (!existing.isEmpty()) continue;

            var snapRows = store.jdbc.queryForList("""
                    SELECT bos.id, bos.offering_name_snapshot, bos.gross_total_vnd,
                           bos.commission_total_vnd, bos.supplier_payable_total_vnd
                    FROM casms_core.booking_offering_snapshot bos
                    JOIN casms_core.booking b ON b.id = bos.booking_id
                    WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND bos.supplier_id = ?
                    ORDER BY bos.id
                    """, cruiseId, supplierId);
            long gross = 0L, comm = 0L, payable = 0L;
            for (var s : snapRows) {
                gross += longVal(s, "gross_total_vnd");
                comm += longVal(s, "commission_total_vnd");
                payable += longVal(s, "supplier_payable_total_vnd");
            }
            UUID settlementId = UUID.randomUUID();
            String code = "STL-COM-" + cruiseCode + "-" + supplierId.toString().substring(0, 6).toUpperCase(Locale.ROOT);
            store.jdbc.update("""
                    INSERT INTO casms_core.supplier_settlement(
                        id, settlement_code, cruise_id, supplier_id, settlement_type, status,
                        gross_amount_vnd, commission_amount_vnd, payable_amount_vnd,
                        adjustment_amount_vnd, approved_amount_vnd, created_by, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'COMMERCIAL', 'READY_FOR_REVIEW', ?, ?, ?, 0, ?, ?, ?, ?)
                    """, settlementId, code, cruiseId, supplierId, gross, comm, payable, payable,
                    actor.id(), Timestamp.from(now), Timestamp.from(now));
            for (var s : snapRows) {
                store.jdbc.update("""
                        INSERT INTO casms_core.supplier_settlement_line(
                            id, settlement_id, source_type, source_ref_id, description,
                            gross_vnd, commission_vnd, payable_vnd, created_by, created_at)
                        VALUES (?, ?, 'BOOKING_OFFERING_SNAPSHOT', ?, ?, ?, ?, ?, ?, ?)
                        """, UUID.randomUUID(), settlementId, uuid(s, "id"),
                        string(s, "offering_name_snapshot"),
                        longVal(s, "gross_total_vnd"), longVal(s, "commission_total_vnd"),
                        longVal(s, "supplier_payable_total_vnd"), actor.id(), Timestamp.from(now));
            }
        }

        // 2. Crew Rental Supplier Settlements (from cruise_team, ZERO commission!)
        var crewSuppliers = store.jdbc.queryForList("""
                SELECT DISTINCT supplier_id FROM casms_core.cruise_team WHERE cruise_id = ? ORDER BY supplier_id
                """, cruiseId);
        for (var row : crewSuppliers) {
            UUID supplierId = uuid(row, "supplier_id");
            var existing = store.jdbc.queryForList("""
                    SELECT id FROM casms_core.supplier_settlement
                    WHERE cruise_id = ? AND supplier_id = ? AND settlement_type = 'CREW_RENTAL'
                    """, cruiseId, supplierId);
            if (!existing.isEmpty()) continue;

            var teamRows = store.jdbc.queryForList("""
                    SELECT id, team_role, total_cost_vnd
                    FROM casms_core.cruise_team
                    WHERE cruise_id = ? AND supplier_id = ?
                    ORDER BY id
                    """, cruiseId, supplierId);
            long total = 0L;
            for (var t : teamRows) total += longVal(t, "total_cost_vnd");
            UUID settlementId = UUID.randomUUID();
            String code = "STL-CRW-" + cruiseCode + "-" + supplierId.toString().substring(0, 6).toUpperCase(Locale.ROOT);
            store.jdbc.update("""
                    INSERT INTO casms_core.supplier_settlement(
                        id, settlement_code, cruise_id, supplier_id, settlement_type, status,
                        gross_amount_vnd, commission_amount_vnd, payable_amount_vnd,
                        adjustment_amount_vnd, approved_amount_vnd, created_by, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'CREW_RENTAL', 'READY_FOR_REVIEW', ?, 0, ?, 0, ?, ?, ?, ?)
                    """, settlementId, code, cruiseId, supplierId, total, total, total,
                    actor.id(), Timestamp.from(now), Timestamp.from(now));
            for (var t : teamRows) {
                long amt = longVal(t, "total_cost_vnd");
                store.jdbc.update("""
                        INSERT INTO casms_core.supplier_settlement_line(
                            id, settlement_id, source_type, source_ref_id, description,
                            gross_vnd, commission_vnd, payable_vnd, created_by, created_at)
                        VALUES (?, ?, 'CRUISE_TEAM_COST', ?, ?, ?, 0, ?, ?, ?)
                        """, UUID.randomUUID(), settlementId, uuid(t, "id"),
                        "Crew rental: " + string(t, "team_role"), amt, amt, actor.id(), Timestamp.from(now));
            }
        }

        return store.jdbc.queryForList(
                "SELECT id FROM casms_core.supplier_settlement WHERE cruise_id = ? ORDER BY settlement_type, settlement_code",
                cruiseId).stream().map(r -> loadSettlement(uuid(r, "id"))).toList();
    }

    @Transactional(readOnly = true)
    List<SupplierSettlementView> listSettlements(CorePrincipal actor, UUID cruiseId, UUID supplierId, String status) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER, SUPPLIER);
        UUID effectiveSupplier = actor.role() == SUPPLIER ? actor.supplierId() : supplierId;
        if (actor.role() == SUPPLIER && effectiveSupplier == null) throw error(FORBIDDEN);
        StringBuilder sql = new StringBuilder("SELECT id FROM casms_core.supplier_settlement WHERE true");
        List<Object> params = new ArrayList<>();
        if (cruiseId != null) { sql.append(" AND cruise_id = ?"); params.add(cruiseId); }
        if (effectiveSupplier != null) { sql.append(" AND supplier_id = ?"); params.add(effectiveSupplier); }
        if (status != null && !status.isBlank()) { sql.append(" AND status = ?"); params.add(status.trim().toUpperCase(Locale.ROOT)); }
        sql.append(" ORDER BY created_at DESC, settlement_code");
        List<UUID> ids = store.jdbc.queryForList(sql.toString(), params.toArray()).stream()
                .map(r -> uuid(r, "id")).toList();
        return loadSettlementsBatch(ids);
    }

    @Transactional(readOnly = true)
    SupplierSettlementView getSettlement(CorePrincipal actor, UUID settlementId) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER, SUPPLIER);
        var view = loadSettlement(settlementId);
        if (actor.role() == SUPPLIER && !view.supplierId().equals(actor.supplierId())) {
            throw error(NOT_FOUND);
        }
        return view;
    }

    @Transactional
    SupplierSettlementView finalizeSettlement(CorePrincipal actor, UUID settlementId, SettlementFinalizeRequest req) {
        store.authorize(actor, FINANCE_OFFICER);
        if (req == null || req.revision() == null) throw error(BAD_REQUEST);
        // BE-08: Consistent lock ordering (cruise FOR UPDATE -> supplier_settlement FOR UPDATE) to prevent AB-BA deadlocks
        var sRef = store.one("SELECT cruise_id FROM casms_core.supplier_settlement WHERE id = ?", settlementId);
        UUID cruiseId = uuid(sRef, "cruise_id");
        store.one("SELECT id FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        var s = store.one("SELECT * FROM casms_core.supplier_settlement WHERE id = ? FOR UPDATE", settlementId);
        store.revision(s, req.revision());
        String status = string(s, "status");
        if (!List.of("DRAFT", "READY_FOR_REVIEW").contains(status)) throw error(CONFLICT);
        // C06-F05: Re-evaluate financial readiness at finalization time (never blindly trust stale generation!)
        if (!evaluateSettlementReadinessInternal(cruiseId).ready()) {
            throw error(CONFLICT);
        }
        long approved = longVal(s, "approved_amount_vnd");
        if (approved < 0) throw error(CONFLICT);
        Instant now = clock.now();
        LocalDate todayVn = now.atZone(VN_ZONE).toLocalDate();
        String rawDue = req.dueDate();
        LocalDate dueDate = null;
        if (rawDue != null) {
            String trimmedDue = rawDue.trim();
            if (trimmedDue.isEmpty()) {
                dueDate = null;
            } else {
                if (!trimmedDue.matches("^\\d{4}-\\d{2}-\\d{2}$")) {
                    throw CatalogStore.error(BAD_REQUEST, "SETTLEMENT_DUE_DATE_INVALID", "dueDate",
                            "Payment due date must use strict YYYY-MM-DD format.");
                }
                try {
                    dueDate = LocalDate.parse(trimmedDue);
                } catch (java.time.format.DateTimeParseException ex) {
                    throw CatalogStore.error(BAD_REQUEST, "SETTLEMENT_DUE_DATE_INVALID", "dueDate",
                            "Payment due date is not a valid calendar date (YYYY-MM-DD).");
                }
            }
        }
        if (approved > 0L) {
            if (dueDate == null) {
                throw CatalogStore.error(BAD_REQUEST, "SETTLEMENT_DUE_DATE_REQUIRED", "dueDate",
                        "Finance must select a payment due date when finalizing a positive settlement.");
            }
            if (dueDate.isBefore(todayVn)) {
                throw CatalogStore.error(BAD_REQUEST, "SETTLEMENT_DUE_DATE_INVALID", "dueDate",
                        "Payment due date (" + dueDate + ") cannot be before today (" + todayVn + " Asia/Ho_Chi_Minh).");
            }
        } else if (dueDate != null) {
            throw CatalogStore.error(BAD_REQUEST, "SETTLEMENT_DUE_DATE_INVALID", "dueDate",
                    "Zero-obligation settlement must not specify a payment due date.");
        }
        // Zero approved obligation transitions directly to PAID without fabricating a 0 VND payment
        String nextStatus = approved == 0L ? "PAID" : "FINALIZED";
        store.changed(store.jdbc.update("""
                UPDATE casms_core.supplier_settlement
                SET status = ?, finalized_by = ?, finalized_at = ?, due_date = ?, updated_at = ?, revision = revision + 1
                WHERE id = ? AND revision = ?
                """, nextStatus, actor.id(), Timestamp.from(now),
                dueDate == null ? null : Date.valueOf(dueDate), Timestamp.from(now), settlementId, req.revision()));
        return loadSettlement(settlementId);
    }

    @Transactional
    SupplierSettlementView recordSettlementPayment(CorePrincipal actor, UUID settlementId, SettlementPaymentRequest req) {
        store.authorize(actor, FINANCE_OFFICER);
        if (req == null || req.clientPaymentId() == null || req.amountVnd() == null || req.amountVnd() <= 0
                || req.paymentDate() == null || req.evidenceRef() == null || req.evidenceRef().isBlank()
                || req.evidenceRef().trim().length() > 500
                || (req.note() != null && req.note().trim().length() > 500)) {
            throw error(BAD_REQUEST);
        }
        // C06-F06: Reject future payment dates as already paid
        LocalDate todayVn = clock.now().atZone(VN_ZONE).toLocalDate();
        if (req.paymentDate().isAfter(todayVn)) {
            throw error(BAD_REQUEST);
        }
        String trimmedEv = req.evidenceRef().trim();
        // Serialize concurrent payments & replays on the same settlement row
        var s = store.one("SELECT * FROM casms_core.supplier_settlement WHERE id = ? FOR UPDATE", settlementId);

        // C06-F06: Strict idempotency — same clientPaymentId MUST match settlement, amount, date, and evidenceRef!
        var existingPay = store.jdbc.queryForList("""
                SELECT settlement_id, amount_vnd, payment_date, evidence_ref
                FROM casms_core.supplier_settlement_payment
                WHERE client_payment_id = ?
                """, req.clientPaymentId());
        if (!existingPay.isEmpty()) {
            var ep = existingPay.getFirst();
            boolean samePayload = settlementId.equals(uuid(ep, "settlement_id"))
                    && req.amountVnd().longValue() == longVal(ep, "amount_vnd")
                    && req.paymentDate().equals(((Date) ep.get("payment_date")).toLocalDate())
                    && trimmedEv.equals(string(ep, "evidence_ref"));
            if (!samePayload) throw error(CONFLICT);
            return loadSettlement(settlementId);
        }

        if (!"FINALIZED".equals(string(s, "status"))) throw error(CONFLICT);
        long approved = longVal(s, "approved_amount_vnd");
        long alreadyPaid = store.jdbc.queryForObject(
                "SELECT coalesce(sum(amount_vnd), 0) FROM casms_core.supplier_settlement_payment WHERE settlement_id = ?",
                Long.class, settlementId);
        if (alreadyPaid + req.amountVnd() > approved) {
            throw error(CONFLICT); // Overpayment strictly rejected!
        }
        Instant now = clock.now();
        store.jdbc.update("""
                INSERT INTO casms_core.supplier_settlement_payment(
                    id, settlement_id, client_payment_id, amount_vnd, payment_date,
                    evidence_ref, note, recorded_by, recorded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), settlementId, req.clientPaymentId(), req.amountVnd(),
                Date.valueOf(req.paymentDate()), trimmedEv, trimOrNull(req.note()),
                actor.id(), Timestamp.from(now));
        if (alreadyPaid + req.amountVnd() == approved) {
            store.jdbc.update("""
                    UPDATE casms_core.supplier_settlement
                    SET status = 'PAID', updated_at = ?, revision = revision + 1
                    WHERE id = ?
                    """, Timestamp.from(now), settlementId);
        }
        return loadSettlement(settlementId);
    }

    @Transactional
    SupplierSettlementView addSettlementAdjustment(CorePrincipal actor, UUID settlementId, SettlementAdjustmentRequest req) {
        store.authorize(actor, FINANCE_OFFICER);
        if (req == null || req.revision() == null || req.amountVnd() == null || req.amountVnd() == 0
                || req.reason() == null || req.reason().isBlank()
                || req.reason().trim().length() > 500) {
            throw error(BAD_REQUEST);
        }
        // BE-08: Consistent lock ordering (cruise FOR UPDATE -> supplier_settlement FOR UPDATE) to prevent AB-BA deadlocks
        var sRef = store.one("SELECT cruise_id FROM casms_core.supplier_settlement WHERE id = ?", settlementId);
        store.one("SELECT id FROM casms_core.cruise WHERE id = ? FOR UPDATE", uuid(sRef, "cruise_id"));
        var s = store.one("SELECT * FROM casms_core.supplier_settlement WHERE id = ? FOR UPDATE", settlementId);
        store.revision(s, req.revision());
        // C06-F07: Direct adjustments permitted ONLY before FINALIZED (immutable once FINALIZED or PAID!)
        if (!List.of("DRAFT", "READY_FOR_REVIEW").contains(string(s, "status"))) {
            throw error(CONFLICT);
        }
        long newAdj = longVal(s, "adjustment_amount_vnd") + req.amountVnd();
        long newApproved = longVal(s, "payable_amount_vnd") + newAdj;
        if (newApproved < 0) throw error(CONFLICT);
        Instant now = clock.now();
        String trimmedReason = req.reason().trim();
        String adjDesc = "Adjustment: " + trimmedReason;
        if (adjDesc.length() > 300) {
            adjDesc = adjDesc.substring(0, 300);
        }
        store.jdbc.update("""
                INSERT INTO casms_core.supplier_settlement_line(
                    id, settlement_id, source_type, source_ref_id, description,
                    gross_vnd, commission_vnd, payable_vnd, adjustment_reason, created_by, created_at)
                VALUES (?, ?, 'ADJUSTMENT', NULL, ?, 0, 0, ?, ?, ?, ?)
                """, UUID.randomUUID(), settlementId, adjDesc,
                req.amountVnd(), trimmedReason, actor.id(), Timestamp.from(now));
        store.changed(store.jdbc.update("""
                UPDATE casms_core.supplier_settlement
                SET adjustment_amount_vnd = ?, approved_amount_vnd = ?, updated_at = ?, revision = revision + 1
                WHERE id = ? AND revision = ?
                """, newAdj, newApproved, Timestamp.from(now), settlementId, req.revision()));
        return loadSettlement(settlementId);
    }

    // ========================================================================
    // BE07-04 & BE07-12: Canonical Supplier Dashboard (Shared by SUPPLIER & ASM!)
    // ========================================================================

    @Transactional(readOnly = true)
    SupplierDetailedDashboard ownSupplierAnalytics(CorePrincipal actor, LocalDate from, LocalDate to, String dateBasis) {
        UUID supplierId = store.own(actor);
        return computeSupplierDetailedDashboard(supplierId, from, to, dateBasis);
    }

    @Transactional(readOnly = true)
    SupplierDetailedDashboard asmSupplierDashboard(CorePrincipal actor, UUID supplierId, LocalDate from, LocalDate to, String dateBasis) {
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER);
        return computeSupplierDetailedDashboard(supplierId, from, to, dateBasis);
    }

    private SupplierDetailedDashboard computeSupplierDetailedDashboard(UUID supplierId, LocalDate from, LocalDate to, String dateBasis) {
        var sup = store.one("SELECT id, name, kind FROM casms_core.supplier WHERE id = ?", supplierId);
        validateDateRange(from, to);
        String basis = normalizeDateBasis(dateBasis, "PLANNED_DEPARTURE", SUPPLIER_DATE_BASES);
        Timestamp fromTs = toStartTimestamp(from);
        Timestamp toTs = toEndTimestamp(to);

        LocalDate today = clock.now().atZone(VN_ZONE).toLocalDate();
        int activeOfferings = countInt("SELECT count(*) FROM casms_core.offering WHERE supplier_id = ? AND status = 'ACTIVE'", supplierId);
        int activeMenus = countInt(
                "SELECT count(*) FROM casms_core.supplier_menu WHERE supplier_id = ? AND status = 'ACTIVE' AND effective_from <= ? AND effective_to >= ?",
                supplierId, Date.valueOf(today), Date.valueOf(today));
        int activeProducts = countInt("SELECT count(*) FROM casms_core.product WHERE supplier_id = ? AND status = 'ACTIVE'", supplierId);
        int activeContracts = countInt("SELECT count(*) FROM casms_core.supplier_contract WHERE supplier_id = ? AND status = 'ACTIVE'", supplierId);
        LocalDate soon = today.plusDays(30);
        int expiringContracts = countInt(
                "SELECT count(*) FROM casms_core.supplier_contract WHERE supplier_id = ? AND status = 'ACTIVE' AND valid_to >= ? AND valid_to <= ?",
                supplierId, Date.valueOf(today), Date.valueOf(soon));

        // BE-16: When dateBasis=USAGE_OCCURRED, select cruises with actual usage/attendance events in [fromTs, toTs)
        boolean usageBasis = "USAGE_OCCURRED".equals(basis);
        String usageDateCol = usageBasis ? "sue.occurred_at" : "c.departure_at";
        String attDateCol = usageBasis ? "aa.occurred_at" : "c.departure_at";

        var cruiseRows = usageBasis
                ? store.jdbc.queryForList("""
                        SELECT DISTINCT c.id, c.code, c.status, c.departure_at
                        FROM casms_core.cruise c
                        WHERE (
                            EXISTS (
                                SELECT 1 FROM casms_core.service_usage_event sue
                                JOIN casms_core.cruise_offering co ON co.id = sue.cruise_offering_id
                                WHERE sue.cruise_id = c.id AND co.supplier_id = ? AND sue.reversed = false
                                  AND (CAST(? AS timestamptz) IS NULL OR sue.occurred_at >= CAST(? AS timestamptz))
                                  AND (CAST(? AS timestamptz) IS NULL OR sue.occurred_at < CAST(? AS timestamptz))
                            )
                            OR EXISTS (
                                SELECT 1 FROM casms_core.activity_attendance aa
                                JOIN casms_core.cruise_offering co ON co.id = aa.cruise_offering_id
                                WHERE aa.cruise_id = c.id AND co.supplier_id = ? AND aa.attendance_status = 'ATTENDED'
                                  AND (CAST(? AS timestamptz) IS NULL OR aa.occurred_at >= CAST(? AS timestamptz))
                                  AND (CAST(? AS timestamptz) IS NULL OR aa.occurred_at < CAST(? AS timestamptz))
                            )
                        )
                        ORDER BY c.departure_at DESC
                        """, supplierId, fromTs, fromTs, toTs, toTs, supplierId, fromTs, fromTs, toTs, toTs)
                : store.jdbc.queryForList("""
                        SELECT DISTINCT c.id, c.code, c.status, c.departure_at
                        FROM casms_core.cruise c
                        WHERE (
                            EXISTS (SELECT 1 FROM casms_core.cruise_offering co WHERE co.cruise_id = c.id AND co.supplier_id = ?)
                            OR EXISTS (SELECT 1 FROM casms_core.cruise_team ct WHERE ct.cruise_id = c.id AND ct.supplier_id = ?)
                        )
                          AND (CAST(? AS timestamptz) IS NULL OR c.departure_at >= CAST(? AS timestamptz))
                          AND (CAST(? AS timestamptz) IS NULL OR c.departure_at < CAST(? AS timestamptz))
                        ORDER BY c.departure_at DESC
                        """, supplierId, supplierId, fromTs, fromTs, toTs, toTs);

        int upcoming = 0, inProgress = 0, completed = 0;
        List<UUID> cruiseIds = new ArrayList<>();
        for (var c : cruiseRows) {
            cruiseIds.add(uuid(c, "id"));
            String st = string(c, "status");
            if ("APPROVED".equals(st)) upcoming++;
            else if ("IN_PROGRESS".equals(st)) inProgress++;
            else if ("COMPLETED".equals(st)) completed++;
        }

        // Distinct passenger counts across ALL offerings of this supplier (NEVER sum per-offering distincts!)
        int distinctEligible;
        if (usageBasis) {
            if (cruiseIds.isEmpty()) {
                distinctEligible = 0;
            } else {
                String inC = String.join(", ", Collections.nCopies(cruiseIds.size(), "?"));
                Object[] eligArgs = new Object[1 + cruiseIds.size()];
                eligArgs[0] = supplierId;
                for (int i = 0; i < cruiseIds.size(); i++) eligArgs[1 + i] = cruiseIds.get(i);
                distinctEligible = countInt(
                        "SELECT count(DISTINCT pe.booking_passenger_id)"
                        + " FROM casms_core.passenger_entitlement pe"
                        + " JOIN casms_core.cruise_offering co ON co.id = pe.cruise_offering_id"
                        + " JOIN casms_core.booking b ON b.id = pe.booking_id"
                        + " WHERE co.supplier_id = ? AND pe.status = 'ACTIVE' AND b.booking_status = 'CONFIRMED'"
                        + " AND b.cruise_id IN (" + inC + ")", eligArgs);
            }
        } else {
            distinctEligible = countInt("""
                    SELECT count(DISTINCT pe.booking_passenger_id)
                    FROM casms_core.passenger_entitlement pe
                    JOIN casms_core.cruise_offering co ON co.id = pe.cruise_offering_id
                    JOIN casms_core.booking b ON b.id = pe.booking_id
                    JOIN casms_core.cruise c ON c.id = b.cruise_id
                    WHERE co.supplier_id = ? AND pe.status = 'ACTIVE' AND b.booking_status = 'CONFIRMED'
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at >= CAST(? AS timestamptz))
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at < CAST(? AS timestamptz))
                    """, supplierId, fromTs, fromTs, toTs, toTs);
        }

        int distinctServed = countInt(
                "SELECT count(DISTINCT sue.booking_passenger_id)"
                + " FROM casms_core.service_usage_event sue"
                + " JOIN casms_core.cruise_offering co ON co.id = sue.cruise_offering_id"
                + " JOIN casms_core.cruise c ON c.id = sue.cruise_id"
                + " WHERE co.supplier_id = ? AND sue.reversed = false"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + usageDateCol + " >= CAST(? AS timestamptz))"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + usageDateCol + " < CAST(? AS timestamptz))",
                supplierId, fromTs, fromTs, toTs, toTs);

        int validUsageEvents = countInt(
                "SELECT count(*)"
                + " FROM casms_core.service_usage_event sue"
                + " JOIN casms_core.cruise_offering co ON co.id = sue.cruise_offering_id"
                + " JOIN casms_core.cruise c ON c.id = sue.cruise_id"
                + " WHERE co.supplier_id = ? AND sue.reversed = false"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + usageDateCol + " >= CAST(? AS timestamptz))"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + usageDateCol + " < CAST(? AS timestamptz))",
                supplierId, fromTs, fromTs, toTs, toTs);

        long totalProductQty = countLong(
                "SELECT coalesce(sum(sui.quantity), 0)"
                + " FROM casms_core.service_usage_item sui"
                + " JOIN casms_core.service_usage_event sue ON sue.id = sui.usage_event_id"
                + " JOIN casms_core.cruise_offering co ON co.id = sue.cruise_offering_id"
                + " JOIN casms_core.cruise c ON c.id = sue.cruise_id"
                + " WHERE co.supplier_id = ? AND sue.reversed = false"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + usageDateCol + " >= CAST(? AS timestamptz))"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + usageDateCol + " < CAST(? AS timestamptz))",
                supplierId, fromTs, fromTs, toTs, toTs);

        int distinctAttended = countInt(
                "SELECT count(DISTINCT aa.booking_passenger_id)"
                + " FROM casms_core.activity_attendance aa"
                + " JOIN casms_core.cruise_offering co ON co.id = aa.cruise_offering_id"
                + " JOIN casms_core.cruise c ON c.id = aa.cruise_id"
                + " WHERE co.supplier_id = ? AND aa.attendance_status = 'ATTENDED'"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + attDateCol + " >= CAST(? AS timestamptz))"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + attDateCol + " < CAST(? AS timestamptz))",
                supplierId, fromTs, fromTs, toTs, toTs);

        int onboardAtt = countInt(
                "SELECT count(*)"
                + " FROM casms_core.activity_attendance aa"
                + " JOIN casms_core.cruise_offering co ON co.id = aa.cruise_offering_id"
                + " JOIN casms_core.cruise c ON c.id = aa.cruise_id"
                + " WHERE co.supplier_id = ? AND aa.attendance_status = 'ATTENDED' AND aa.location_context = 'ONBOARD'"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + attDateCol + " >= CAST(? AS timestamptz))"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + attDateCol + " < CAST(? AS timestamptz))",
                supplierId, fromTs, fromTs, toTs, toTs);

        int onshoreAtt = countInt(
                "SELECT count(*)"
                + " FROM casms_core.activity_attendance aa"
                + " JOIN casms_core.cruise_offering co ON co.id = aa.cruise_offering_id"
                + " JOIN casms_core.cruise c ON c.id = aa.cruise_id"
                + " WHERE co.supplier_id = ? AND aa.attendance_status = 'ATTENDED' AND aa.location_context = 'ONSHORE'"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + attDateCol + " >= CAST(? AS timestamptz))"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + attDateCol + " < CAST(? AS timestamptz))",
                supplierId, fromTs, fromTs, toTs, toTs);

        long commGross;
        long commCommission;
        long commPayable;
        long crewPayable;
        long paidVnd;
        if (usageBasis) {
            if (cruiseIds.isEmpty()) {
                commGross = 0L;
                commCommission = 0L;
                commPayable = 0L;
                crewPayable = 0L;
                paidVnd = 0L;
            } else {
                String inC = String.join(", ", Collections.nCopies(cruiseIds.size(), "?"));
                Object[] supCruiseArgs = new Object[1 + cruiseIds.size()];
                supCruiseArgs[0] = supplierId;
                for (int i = 0; i < cruiseIds.size(); i++) supCruiseArgs[1 + i] = cruiseIds.get(i);
                var commFin = store.one(
                        "SELECT coalesce(sum(bos.gross_total_vnd), 0) AS gross,"
                        + " coalesce(sum(bos.commission_total_vnd), 0) AS comm,"
                        + " coalesce(sum(bos.supplier_payable_total_vnd), 0) AS payable"
                        + " FROM casms_core.booking_offering_snapshot bos"
                        + " JOIN casms_core.booking b ON b.id = bos.booking_id"
                        + " WHERE bos.supplier_id = ? AND b.booking_status = 'CONFIRMED'"
                        + " AND b.cruise_id IN (" + inC + ")",
                        supCruiseArgs);
                commGross = longVal(commFin, "gross");
                commCommission = longVal(commFin, "comm");
                commPayable = longVal(commFin, "payable");
                crewPayable = countLong(
                        "SELECT coalesce(sum(ct.total_cost_vnd), 0)"
                        + " FROM casms_core.cruise_team ct"
                        + " JOIN casms_core.cruise c ON c.id = ct.cruise_id"
                        + " WHERE ct.supplier_id = ? AND c.status IN ('APPROVED','IN_PROGRESS','COMPLETED')"
                        + " AND ct.cruise_id IN (" + inC + ")",
                        supCruiseArgs);
                paidVnd = countLong(
                        "SELECT coalesce(sum(p.amount_vnd), 0)"
                        + " FROM casms_core.supplier_settlement_payment p"
                        + " JOIN casms_core.supplier_settlement s ON s.id = p.settlement_id"
                        + " WHERE s.supplier_id = ? AND s.cruise_id IN (" + inC + ")",
                        supCruiseArgs);
            }
        } else {
            var commFin = store.one("""
                    SELECT coalesce(sum(bos.gross_total_vnd), 0) AS gross,
                           coalesce(sum(bos.commission_total_vnd), 0) AS comm,
                           coalesce(sum(bos.supplier_payable_total_vnd), 0) AS payable
                    FROM casms_core.booking_offering_snapshot bos
                    JOIN casms_core.booking b ON b.id = bos.booking_id
                    JOIN casms_core.cruise c ON c.id = b.cruise_id
                    WHERE bos.supplier_id = ? AND b.booking_status = 'CONFIRMED'
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at >= CAST(? AS timestamptz))
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at < CAST(? AS timestamptz))
                    """, supplierId, fromTs, fromTs, toTs, toTs);
            commGross = longVal(commFin, "gross");
            commCommission = longVal(commFin, "comm");
            commPayable = longVal(commFin, "payable");

            crewPayable = countLong("""
                    SELECT coalesce(sum(ct.total_cost_vnd), 0)
                    FROM casms_core.cruise_team ct
                    JOIN casms_core.cruise c ON c.id = ct.cruise_id
                    WHERE ct.supplier_id = ? AND c.status IN ('APPROVED','IN_PROGRESS','COMPLETED')
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at >= CAST(? AS timestamptz))
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at < CAST(? AS timestamptz))
                    """, supplierId, fromTs, fromTs, toTs, toTs);

            paidVnd = countLong("""
                    SELECT coalesce(sum(p.amount_vnd), 0)
                    FROM casms_core.supplier_settlement_payment p
                    JOIN casms_core.supplier_settlement s ON s.id = p.settlement_id
                    JOIN casms_core.cruise c ON c.id = s.cruise_id
                    WHERE s.supplier_id = ?
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at >= CAST(? AS timestamptz))
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at < CAST(? AS timestamptz))
                    """, supplierId, fromTs, fromTs, toTs, toTs);
        }
        long totalPayable = commPayable + crewPayable;

        var productBreakdown = store.jdbc.queryForList(
                "SELECT p.id, p.code, p.name, p.unit, coalesce(sum(sui.quantity), 0) AS qty"
                + " FROM casms_core.service_usage_item sui"
                + " JOIN casms_core.service_usage_event sue ON sue.id = sui.usage_event_id"
                + " JOIN casms_core.cruise_offering co ON co.id = sue.cruise_offering_id"
                + " JOIN casms_core.product p ON p.id = sui.product_id"
                + " JOIN casms_core.cruise c ON c.id = sue.cruise_id"
                + " WHERE co.supplier_id = ? AND sue.reversed = false"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + usageDateCol + " >= CAST(? AS timestamptz))"
                + " AND (CAST(? AS timestamptz) IS NULL OR " + usageDateCol + " < CAST(? AS timestamptz))"
                + " GROUP BY p.id, p.code, p.name, p.unit"
                + " ORDER BY qty DESC, p.code",
                supplierId, fromTs, fromTs, toTs, toTs).stream()
                .map(r -> new ProductUsageSummary(uuid(r, "id"), string(r, "code"), string(r, "name"),
                        string(r, "unit"), longVal(r, "qty"))).toList();

        List<SupplierCruiseSummary> cruiseBreakdown = new ArrayList<>();
        if (!cruiseIds.isEmpty()) {
            String inC = String.join(", ", Collections.nCopies(cruiseIds.size(), "?"));
            Object[] baseArgs = new Object[1 + cruiseIds.size()];
            baseArgs[0] = supplierId;
            for (int i = 0; i < cruiseIds.size(); i++) baseArgs[1 + i] = cruiseIds.get(i);

            Map<UUID, Integer> eligByCruise = new HashMap<>();
            for (var r : store.jdbc.queryForList(
                    "SELECT co.cruise_id, count(DISTINCT pe.booking_passenger_id) AS cnt"
                    + " FROM casms_core.passenger_entitlement pe"
                    + " JOIN casms_core.cruise_offering co ON co.id = pe.cruise_offering_id"
                    + " JOIN casms_core.booking b ON b.id = pe.booking_id"
                    + " WHERE co.supplier_id = ? AND co.cruise_id IN (" + inC + ")"
                    + " AND pe.status = 'ACTIVE' AND b.booking_status = 'CONFIRMED'"
                    + " GROUP BY co.cruise_id", baseArgs)) {
                eligByCruise.put(uuid(r, "cruise_id"), intVal(r, "cnt"));
            }

            Object[] timedArgs;
            if (usageBasis) {
                timedArgs = new Object[1 + cruiseIds.size() + 4];
                timedArgs[0] = supplierId;
                for (int i = 0; i < cruiseIds.size(); i++) timedArgs[1 + i] = cruiseIds.get(i);
                int off = 1 + cruiseIds.size();
                timedArgs[off] = fromTs;
                timedArgs[off + 1] = fromTs;
                timedArgs[off + 2] = toTs;
                timedArgs[off + 3] = toTs;
            } else {
                timedArgs = baseArgs;
            }
            String usageTimeFilter = usageBasis
                    ? " AND (CAST(? AS timestamptz) IS NULL OR sue.occurred_at >= CAST(? AS timestamptz))"
                      + " AND (CAST(? AS timestamptz) IS NULL OR sue.occurred_at < CAST(? AS timestamptz))"
                    : "";
            String attTimeFilter = usageBasis
                    ? " AND (CAST(? AS timestamptz) IS NULL OR aa.occurred_at >= CAST(? AS timestamptz))"
                      + " AND (CAST(? AS timestamptz) IS NULL OR aa.occurred_at < CAST(? AS timestamptz))"
                    : "";

            Map<UUID, Integer> servByCruise = new HashMap<>();
            for (var r : store.jdbc.queryForList(
                    "SELECT sue.cruise_id, count(DISTINCT sue.booking_passenger_id) AS cnt"
                    + " FROM casms_core.service_usage_event sue"
                    + " JOIN casms_core.cruise_offering co ON co.id = sue.cruise_offering_id"
                    + " WHERE co.supplier_id = ? AND sue.cruise_id IN (" + inC + ") AND sue.reversed = false"
                    + usageTimeFilter
                    + " GROUP BY sue.cruise_id", timedArgs)) {
                servByCruise.put(uuid(r, "cruise_id"), intVal(r, "cnt"));
            }

            Map<UUID, Integer> attByCruise = new HashMap<>();
            for (var r : store.jdbc.queryForList(
                    "SELECT aa.cruise_id, count(DISTINCT aa.booking_passenger_id) AS cnt"
                    + " FROM casms_core.activity_attendance aa"
                    + " JOIN casms_core.cruise_offering co ON co.id = aa.cruise_offering_id"
                    + " WHERE co.supplier_id = ? AND aa.cruise_id IN (" + inC + ") AND aa.attendance_status = 'ATTENDED'"
                    + attTimeFilter
                    + " GROUP BY aa.cruise_id", timedArgs)) {
                attByCruise.put(uuid(r, "cruise_id"), intVal(r, "cnt"));
            }

            Map<UUID, Long> qtyByCruise = new HashMap<>();
            for (var r : store.jdbc.queryForList(
                    "SELECT sue.cruise_id, coalesce(sum(sui.quantity), 0) AS qty"
                    + " FROM casms_core.service_usage_item sui"
                    + " JOIN casms_core.service_usage_event sue ON sue.id = sui.usage_event_id"
                    + " JOIN casms_core.cruise_offering co ON co.id = sue.cruise_offering_id"
                    + " WHERE co.supplier_id = ? AND sue.cruise_id IN (" + inC + ") AND sue.reversed = false"
                    + usageTimeFilter
                    + " GROUP BY sue.cruise_id", timedArgs)) {
                qtyByCruise.put(uuid(r, "cruise_id"), longVal(r, "qty"));
            }

            Map<UUID, long[]> finByCruise = new HashMap<>();
            for (var r : store.jdbc.queryForList(
                    "SELECT b.cruise_id,"
                    + " coalesce(sum(bos.gross_total_vnd), 0) AS g,"
                    + " coalesce(sum(bos.commission_total_vnd), 0) AS cm,"
                    + " coalesce(sum(bos.supplier_payable_total_vnd), 0) AS p"
                    + " FROM casms_core.booking_offering_snapshot bos"
                    + " JOIN casms_core.booking b ON b.id = bos.booking_id"
                    + " WHERE bos.supplier_id = ? AND b.cruise_id IN (" + inC + ") AND b.booking_status = 'CONFIRMED'"
                    + " GROUP BY b.cruise_id", baseArgs)) {
                finByCruise.put(uuid(r, "cruise_id"),
                        new long[]{longVal(r, "g"), longVal(r, "cm"), longVal(r, "p")});
            }

            for (var c : cruiseRows) {
                UUID cid = uuid(c, "id");
                int cElig = eligByCruise.getOrDefault(cid, 0);
                int cServ = servByCruise.getOrDefault(cid, 0);
                int cAtt = attByCruise.getOrDefault(cid, 0);
                long cQty = qtyByCruise.getOrDefault(cid, 0L);
                long[] cf = finByCruise.getOrDefault(cid, new long[]{0L, 0L, 0L});
                cruiseBreakdown.add(new SupplierCruiseSummary(
                        cid, string(c, "code"), string(c, "status"),
                        cElig, cServ, ratioPct(cServ, cElig), cAtt, cQty,
                        cf[0], cf[1], cf[2]));
            }
        }

        List<SupplierObligationGrain> grains = usageBasis
                ? (cruiseIds.isEmpty() ? List.of() : computeCanonicalObligationGrains(supplierId, null, null, cruiseIds))
                : computeCanonicalObligationGrains(supplierId, fromTs, toTs, null);
        ObligationTotals obl = aggregateObligations(grains);

        return new SupplierDetailedDashboard(
                meta(basis, from, to, "COMPLETE", "CANONICAL_GRAIN_OBLIGATION_AND_CONFIRMED_SNAPSHOT"),
                supplierId, string(sup, "name"), string(sup, "kind"),
                activeOfferings, activeMenus, activeProducts, activeContracts, expiringContracts,
                upcoming, inProgress, completed,
                distinctEligible, distinctServed, ratioPct(distinctServed, distinctEligible),
                validUsageEvents, totalProductQty, ratioAvg(totalProductQty, distinctServed),
                distinctAttended, onboardAtt, onshoreAtt,
                commGross, commCommission, commPayable, crewPayable,
                totalPayable, obl.paidVnd(), obl.totalOpenObligationVnd(),
                productBreakdown, cruiseBreakdown,
                obl.plannedCommittedVnd(), obl.inProgressVnd(), obl.pendingSettlementVnd(),
                obl.finalizedApprovedVnd(), obl.outstandingFinalizedVnd(),
                obl.totalOpenObligationVnd(), obl.adjustmentVnd(), obl.discrepancyVnd(),
                grains, obl.overdueFinalizedVnd(), obl.unknownDueDateOutstandingVnd());
    }

    // ========================================================================
    // BE07-07 & CLEAN06: Finance Dashboard, Bank Transactions, Reconciliations & Payables
    // ========================================================================

    @Transactional(readOnly = true)
    List<BankTransactionView> listBankTransactions(CorePrincipal actor, LocalDate from, LocalDate to,
                                                   UUID cruiseId, String q) {
        store.authorize(actor, FINANCE_OFFICER);
        validateDateRange(from, to);
        Timestamp fromTs = toStartTimestamp(from);
        Timestamp toTs = toEndTimestamp(to);
        StringBuilder sql = new StringBuilder("""
                SELECT v.id, v.provider_event_id, v.booking_id, b.booking_code, b.cruise_id,
                       c.code AS cruise_code, v.bank_reference_code, pe.receiving_account,
                       v.amount_vnd, v.currency, v.verified_at, pe.transaction_at
                FROM casms_core.verified_bank_transaction v
                JOIN casms_core.payment_provider_event pe ON pe.id = v.provider_event_id
                JOIN casms_core.booking b ON b.id = v.booking_id
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                WHERE (CAST(? AS uuid) IS NULL OR b.cruise_id = CAST(? AS uuid))
                  AND (CAST(? AS timestamptz) IS NULL OR v.verified_at >= CAST(? AS timestamptz))
                  AND (CAST(? AS timestamptz) IS NULL OR v.verified_at < CAST(? AS timestamptz))
                """);
        List<Object> params = new ArrayList<>();
        params.add(cruiseId); params.add(cruiseId);
        params.add(fromTs); params.add(fromTs);
        params.add(toTs); params.add(toTs);
        if (q != null && !q.isBlank()) {
            String escaped = q.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            sql.append(" AND (lower(coalesce(v.bank_reference_code, '')) LIKE ? ESCAPE '\\' OR lower(b.booking_code) LIKE ? ESCAPE '\\')");
            String like = "%" + escaped + "%";
            params.add(like); params.add(like);
        }
        sql.append(" ORDER BY v.verified_at DESC, v.id DESC");
        return store.jdbc.queryForList(sql.toString(), params.toArray()).stream()
                .map(this::toBankTxView).toList();
    }

    @Transactional(readOnly = true)
    BankTransactionView getBankTransaction(CorePrincipal actor, UUID id) {
        store.authorize(actor, FINANCE_OFFICER);
        return toBankTxView(store.one("""
                SELECT v.id, v.provider_event_id, v.booking_id, b.booking_code, b.cruise_id,
                       c.code AS cruise_code, v.bank_reference_code, pe.receiving_account,
                       v.amount_vnd, v.currency, v.verified_at, pe.transaction_at
                FROM casms_core.verified_bank_transaction v
                JOIN casms_core.payment_provider_event pe ON pe.id = v.provider_event_id
                JOIN casms_core.booking b ON b.id = v.booking_id
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                WHERE v.id = ?
                """, id));
    }

    @Transactional(readOnly = true)
    FinanceReconciliationsPage financeReconciliations(CorePrincipal actor, String metric,
                                                      LocalDate from, LocalDate to, String dateBasis,
                                                      UUID cruiseId, UUID shipId, String statusFilter,
                                                      int page, int size) {
        store.authorize(actor, FINANCE_OFFICER);
        validateDateRange(from, to);
        if (page < 0 || size < 1 || size > 100) {
            throw error(BAD_REQUEST);
        }
        String normalizedMetric = (metric == null || metric.isBlank()) ? "unallocatedReceiptsVnd" : metric.trim();
        if (!FINANCE_RECON_METRICS.contains(normalizedMetric)) {
            throw error(BAD_REQUEST);
        }
        if (dateBasis != null && !dateBasis.isBlank()) {
            normalizeDateBasis(dateBasis, "PLANNED_DEPARTURE", FINANCE_DATE_BASES);
        }
        if (statusFilter != null && !statusFilter.isBlank()) {
            String ns = statusFilter.trim().toUpperCase(Locale.ROOT);
            if (!List.of("APPROVED", "IN_PROGRESS", "COMPLETED").contains(ns)) {
                throw error(BAD_REQUEST);
            }
        }

        Timestamp fromTs = toStartTimestamp(from);
        Timestamp toTs = toEndTimestamp(to);

        String contributionExpr = switch (normalizedMetric) {
            case "overpaymentExcessVnd" ->
                    "greatest(pr.received_amount_vnd - coalesce(pr.expected_amount_vnd, 0), 0)";
            case "underpaidAmountVnd" ->
                    "greatest(coalesce(pr.expected_amount_vnd, 0) - pr.received_amount_vnd, 0)";
            default -> RECON_UNALLOCATED_CONTRIBUTION_SQL;
        };
        String typeFilterSql = switch (normalizedMetric) {
            case "overpaymentExcessVnd" -> "pr.exception_type = 'OVERPAID'";
            case "underpaidAmountVnd" -> "pr.exception_type = 'UNDERPAID'";
            case "unallocatedReceiptsVnd" ->
                    "pr.exception_type IN ('UNMATCHED', 'UNDERPAID', 'LATE_AFTER_EXPIRY', 'BOOKING_CANCELLED', 'DUPLICATE_PAYMENT', 'CRUISE_CANCELLED_PAID', 'OVERPAID')";
            default -> "1=1";
        };

        String baseWhere = " FROM casms_core.payment_reconciliation pr"
                + " JOIN casms_core.payment_provider_event pe ON pe.id = pr.provider_event_id"
                + " LEFT JOIN casms_core.booking b ON b.id = pr.booking_id"
                + " LEFT JOIN casms_core.cruise c ON c.id = b.cruise_id"
                + " LEFT JOIN casms_core.ship s ON s.id = c.ship_id"
                + " WHERE " + typeFilterSql
                + " AND (CAST(? AS uuid) IS NULL OR b.cruise_id = CAST(? AS uuid))"
                + " AND (CAST(? AS timestamptz) IS NULL OR pr.created_at >= CAST(? AS timestamptz))"
                + " AND (CAST(? AS timestamptz) IS NULL OR pr.created_at < CAST(? AS timestamptz))";

        var totals = store.one(
                "SELECT count(*) AS cnt, coalesce(sum(" + contributionExpr + "), 0) AS total_contrib " + baseWhere,
                cruiseId, cruiseId, fromTs, fromTs, toTs, toTs);
        long totalElements = longVal(totals, "cnt");
        long totalContributionVnd = longVal(totals, "total_contrib");

        var rows = store.jdbc.queryForList(
                "SELECT pr.id, pr.provider_event_id, pe.provider_event_id AS external_event_id, "
                + "pr.created_at, pr.exception_type, pr.status, pr.received_amount_vnd, pr.expected_amount_vnd, "
                + "(" + contributionExpr + ") AS contribution_vnd, pr.refund_required, "
                + "pr.booking_id, b.booking_code, b.cruise_id, c.code AS cruise_code, "
                + "c.ship_id, s.name AS ship_name, pr.resolution_note, pr.resolved_at "
                + baseWhere + " ORDER BY pr.created_at DESC, pr.id DESC LIMIT ? OFFSET ?",
                cruiseId, cruiseId, fromTs, fromTs, toTs, toTs, size, (long) page * size);

        List<FinanceReconciliationItem> items = rows.stream().map(r -> new FinanceReconciliationItem(
                uuid(r, "id"), uuid(r, "provider_event_id"), string(r, "external_event_id"),
                instant(r, "created_at"), string(r, "exception_type"), string(r, "status"),
                longVal(r, "received_amount_vnd"), longOrNull(r, "expected_amount_vnd"),
                longVal(r, "contribution_vnd"), Boolean.TRUE.equals(r.get("refund_required")),
                uuid(r, "booking_id"), string(r, "booking_code"),
                uuid(r, "cruise_id"), string(r, "cruise_code"),
                uuid(r, "ship_id"), string(r, "ship_name"),
                string(r, "resolution_note"), instant(r, "resolved_at")
        )).toList();

        List<String> appliedFilters = new ArrayList<>();
        if (from != null) appliedFilters.add("from");
        if (to != null) appliedFilters.add("to");
        if (cruiseId != null) appliedFilters.add("cruiseId");
        List<String> ignoredFilters = new ArrayList<>();
        if (shipId != null) ignoredFilters.add("shipId");
        if (statusFilter != null && !statusFilter.isBlank()) ignoredFilters.add("status");
        if (dateBasis != null && !dateBasis.isBlank()) ignoredFilters.add("dateBasis");

        String appliedScope = cruiseId != null
                ? "CRUISE_SCOPED_BY_RECONCILIATION_CREATED_AT"
                : "SYSTEM_WIDE_BY_RECONCILIATION_CREATED_AT";
        String semantics = "CANONICAL_RECONCILIATION_DRILLDOWN:" + normalizedMetric;
        return new FinanceReconciliationsPage(
                meta("RECONCILIATION_CREATED_AT", from, to, "COMPLETE", semantics),
                normalizedMetric, appliedScope, List.copyOf(appliedFilters), List.copyOf(ignoredFilters),
                totalElements, totalContributionVnd, page, size, items);
    }

    @Transactional(readOnly = true)
    ReconciliationDetailView getReconciliationDetail(CorePrincipal actor, UUID id) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER);
        var r = store.one("""
                SELECT pr.*, pe.provider_event_id AS external_event_id,
                       b.booking_code, b.cruise_id,
                       EXISTS (
                           SELECT 1 FROM casms_core.verified_bank_transaction vbt
                           WHERE vbt.booking_id = pr.booking_id
                       ) AS booking_has_verified_tx
                FROM casms_core.payment_reconciliation pr
                JOIN casms_core.payment_provider_event pe ON pe.id = pr.provider_event_id
                LEFT JOIN casms_core.booking b ON b.id = pr.booking_id
                WHERE pr.id = ?
                """, id);
        String exType = string(r, "exception_type");
        long received = longVal(r, "received_amount_vnd");
        Long expected = longOrNull(r, "expected_amount_vnd");
        boolean hasVerifiedTx = Boolean.TRUE.equals(r.get("booking_has_verified_tx"));
        long unalloc = ("OVERPAID".equals(exType) && hasVerifiedTx)
                ? Math.max(0L, received - (expected == null ? 0L : expected))
                : received;
        return new ReconciliationDetailView(
                uuid(r, "id"), uuid(r, "provider_event_id"), string(r, "external_event_id"),
                uuid(r, "booking_id"), string(r, "booking_code"), uuid(r, "cruise_id"),
                exType, received, expected, unalloc, Boolean.TRUE.equals(r.get("refund_required")),
                string(r, "status"), string(r, "resolution_note"), uuid(r, "resolved_by"),
                instant(r, "resolved_at"), instant(r, "created_at"));
    }

    @Transactional
    ReconciliationDetailView resolveReconciliation(CorePrincipal actor, UUID id, ReconciliationResolveRequest req) {
        store.authorize(actor, FINANCE_OFFICER);
        if (req == null || req.resolutionNote() == null || req.resolutionNote().isBlank()) {
            throw error(BAD_REQUEST, "RESOLUTION_NOTE_REQUIRED", "resolutionNote",
                    "resolutionNote is required.");
        }
        String note = req.resolutionNote().trim();
        if (note.length() > 2000) {
            throw error(BAD_REQUEST, "RESOLUTION_NOTE_TOO_LONG", "resolutionNote",
                    "resolutionNote must not exceed 2000 characters.");
        }
        var pr = store.one("SELECT * FROM casms_core.payment_reconciliation WHERE id = ? FOR UPDATE", id);
        String currentStatus = string(pr, "status");
        if ("RESOLVED".equals(currentStatus)) {
            throw error(CONFLICT, "RECONCILIATION_ALREADY_RESOLVED", "status",
                    "Payment reconciliation is already resolved.");
        }
        boolean refundRequired = Boolean.TRUE.equals(pr.get("refund_required"));
        String ref = req.refundReference() == null ? null : req.refundReference().trim();
        if (ref != null && ref.isEmpty()) ref = null;
        if (refundRequired && !Boolean.TRUE.equals(req.refundExecuted()) && ref == null) {
            throw error(BAD_REQUEST, "REFUND_CONFIRMATION_REQUIRED", "refundExecuted",
                    "Refund confirmation (refundExecuted=true) or refundReference is required for refund-required reconciliations.");
        }
        String finalNote = note;
        if (ref != null) {
            String suffix = " [RefundRef: " + ref + "]";
            finalNote = (note.length() + suffix.length() <= 2000)
                    ? note + suffix
                    : note.substring(0, Math.max(0, 2000 - suffix.length())) + suffix;
        }
        Instant now = clock.now();
        store.jdbc.update("""
                UPDATE casms_core.payment_reconciliation
                SET status = 'RESOLVED', resolution_note = ?, resolved_by = ?, resolved_at = ?
                WHERE id = ?
                """, finalNote, actor.id(), Timestamp.from(now), id);
        UUID bookingId = uuid(pr, "booking_id");
        if (bookingId != null) {
            String auditDetail = finalNote.length() <= 500 ? finalNote : finalNote.substring(0, 500);
            store.jdbc.update("""
                    INSERT INTO casms_core.booking_audit_log(booking_id, event_type, actor_user_id, detail, created_at)
                    VALUES (?, 'RECONCILIATION_RESOLVED', ?, ?, ?)
                    """, bookingId, actor.id(), auditDetail, Timestamp.from(now));
        }
        return getReconciliationDetail(actor, id);
    }

    private BankTransactionView toBankTxView(Map<String, Object> r) {
        return new BankTransactionView(
                uuid(r, "id"), uuid(r, "provider_event_id"), uuid(r, "booking_id"), string(r, "booking_code"),
                uuid(r, "cruise_id"), string(r, "cruise_code"), string(r, "bank_reference_code"),
                maskAccount(string(r, "receiving_account")), longVal(r, "amount_vnd"),
                string(r, "currency"), instant(r, "verified_at"), instant(r, "transaction_at"));
    }

    private static String maskAccount(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();
        if (s.length() <= 4) return "****";
        return "*".repeat(s.length() - 4) + s.substring(s.length() - 4);
    }

    @Transactional(readOnly = true)
    FinanceDashboardView financeDashboard(CorePrincipal actor, LocalDate from, LocalDate to,
                                          String dateBasis, UUID cruiseId, UUID shipId, String statusFilter) {
        store.authorize(actor, FINANCE_OFFICER);
        validateDateRange(from, to);
        String basis = normalizeDateBasis(dateBasis, "PLANNED_DEPARTURE", FINANCE_DATE_BASES);
        Timestamp fromTs = toStartTimestamp(from);
        Timestamp toTs = toEndTimestamp(to);
        String normalizedStatus = (statusFilter == null || statusFilter.isBlank())
                ? null : statusFilter.trim().toUpperCase(Locale.ROOT);
        if (normalizedStatus != null && !List.of("APPROVED", "IN_PROGRESS", "COMPLETED").contains(normalizedStatus)) {
            throw error(BAD_REQUEST);
        }

        // BE-15 + C06-F01/F03: Apply exact date basis to cruise cohort (ACTUAL_COMPLETION uses actual_return_at with safe fallback)
        String cruiseDateClause = switch (basis) {
            case "ACTUAL_COMPLETION" ->
                    " AND c.status = 'COMPLETED'"
                    + " AND (CAST(? AS timestamptz) IS NULL OR COALESCE(c.actual_return_at, c.updated_at) >= CAST(? AS timestamptz))"
                    + " AND (CAST(? AS timestamptz) IS NULL OR COALESCE(c.actual_return_at, c.updated_at) < CAST(? AS timestamptz))";
            case "BOOKING_CREATED" ->
                    " AND (CAST(? AS timestamptz) IS NULL AND CAST(? AS timestamptz) IS NULL"
                    + "      OR EXISTS (SELECT 1 FROM casms_core.booking b2 WHERE b2.cruise_id = c.id AND b2.booking_status = 'CONFIRMED'"
                    + "                 AND (CAST(? AS timestamptz) IS NULL OR b2.created_at >= CAST(? AS timestamptz))"
                    + "                 AND (CAST(? AS timestamptz) IS NULL OR b2.created_at < CAST(? AS timestamptz))))";
            case "PAYMENT_RECEIVED" ->
                    " AND (CAST(? AS timestamptz) IS NULL AND CAST(? AS timestamptz) IS NULL"
                    + "      OR EXISTS (SELECT 1 FROM casms_core.verified_bank_transaction v2"
                    + "                 JOIN casms_core.booking b2 ON b2.id = v2.booking_id WHERE b2.cruise_id = c.id"
                    + "                 AND (CAST(? AS timestamptz) IS NULL OR v2.verified_at >= CAST(? AS timestamptz))"
                    + "                 AND (CAST(? AS timestamptz) IS NULL OR v2.verified_at < CAST(? AS timestamptz))))";
            default -> // PLANNED_DEPARTURE
                    " AND (CAST(? AS timestamptz) IS NULL OR c.departure_at >= CAST(? AS timestamptz))"
                    + " AND (CAST(? AS timestamptz) IS NULL OR c.departure_at < CAST(? AS timestamptz))";
        };
        List<Object> cruiseParams = new ArrayList<>();
        cruiseParams.add(cruiseId); cruiseParams.add(cruiseId);
        cruiseParams.add(shipId); cruiseParams.add(shipId);
        cruiseParams.add(normalizedStatus); cruiseParams.add(normalizedStatus);
        if ("BOOKING_CREATED".equals(basis) || "PAYMENT_RECEIVED".equals(basis)) {
            cruiseParams.add(fromTs); cruiseParams.add(toTs);
            cruiseParams.add(fromTs); cruiseParams.add(fromTs);
            cruiseParams.add(toTs); cruiseParams.add(toTs);
        } else {
            cruiseParams.add(fromTs); cruiseParams.add(fromTs);
            cruiseParams.add(toTs); cruiseParams.add(toTs);
        }

        var cruises = store.jdbc.queryForList("""
                SELECT c.id, c.code, c.status FROM casms_core.cruise c
                WHERE c.status IN ('APPROVED','IN_PROGRESS','COMPLETED')
                  AND (CAST(? AS uuid) IS NULL OR c.id = CAST(? AS uuid))
                  AND (CAST(? AS uuid) IS NULL OR c.ship_id = CAST(? AS uuid))
                  AND (CAST(? AS text) IS NULL OR c.status = CAST(? AS text))
                """ + cruiseDateClause + " ORDER BY c.departure_at DESC", cruiseParams.toArray());

        int totalBookings = 0, totalPax = 0, totalCabins = 0;
        long totalRoomRev = 0L, totalPkgGross = 0L, totalComm = 0L, totalCommPayable = 0L, totalCrewPayable = 0L;
        long totalEstMgmt = 0L, totalEstOps = 0L, totalVerMgmt = 0L, totalVerOps = 0L;
        long completedCompRevSubtotal = 0L;
        int completeCruiseCount = 0, incompleteCruiseCount = 0;
        boolean allCompletedAndVerified = !cruises.isEmpty();

        List<CruiseFinanceRow> cruiseRows = new ArrayList<>();
        for (var c : cruises) {
            UUID cid = uuid(c, "id");
            String st = string(c, "status");
            var bAgg = store.one("""
                    SELECT count(*) AS cnt,
                           coalesce(sum(passenger_count), 0) AS pax,
                           coalesce(sum(room_total_vnd), 0) AS room_rev,
                           coalesce(sum(package_total_vnd), 0) AS pkg_gross
                    FROM casms_core.booking
                    WHERE cruise_id = ? AND booking_status = 'CONFIRMED'
                    """, cid);
            int cabs = countInt("""
                    SELECT count(*) FROM casms_core.booking_room br
                    JOIN casms_core.booking b ON b.id = br.booking_id
                    WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND br.allocation_status = 'CONFIRMED'
                    """, cid);
            var oAgg = store.one("""
                    SELECT coalesce(sum(bos.commission_total_vnd), 0) AS comm,
                           coalesce(sum(bos.supplier_payable_total_vnd), 0) AS payable
                    FROM casms_core.booking_offering_snapshot bos
                    JOIN casms_core.booking b ON b.id = bos.booking_id
                    WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED'
                    """, cid);
            long cCrew = countLong("SELECT coalesce(sum(total_cost_vnd), 0) FROM casms_core.cruise_team WHERE cruise_id = ?", cid);

            var cCosts = store.jdbc.queryForList(
                    "SELECT cost_group, cost_type, estimated_vnd, actual_vnd, verification_status FROM casms_core.cruise_cost WHERE cruise_id = ?",
                    cid);
            long estMgmt = 0L, estOps = 0L, verMgmt = 0L, verOps = 0L;
            Set<String> verifiedTypes = new HashSet<>();
            boolean allCostsVerified = !cCosts.isEmpty();
            for (var cc : cCosts) {
                boolean mgmt = "MANAGEMENT".equals(string(cc, "cost_group"));
                long est = longVal(cc, "estimated_vnd");
                if (mgmt) estMgmt += est; else estOps += est;
                if ("VERIFIED".equals(string(cc, "verification_status")) && cc.get("actual_vnd") != null) {
                    long act = longVal(cc, "actual_vnd");
                    if (mgmt) verMgmt += act; else verOps += act;
                    verifiedTypes.add(string(cc, "cost_type"));
                } else {
                    allCostsVerified = false;
                }
            }
            boolean hasMandatoryCategories = verifiedTypes.containsAll(MANDATORY_COST_TYPES);
            boolean cruiseRealizedReady = "COMPLETED".equals(st) && allCostsVerified && hasMandatoryCategories;
            if (cruiseRealizedReady) {
                completeCruiseCount++;
            } else {
                incompleteCruiseCount++;
                allCompletedAndVerified = false;
            }

            int bCnt = intVal(bAgg, "cnt");
            int pax = intVal(bAgg, "pax");
            long roomRev = longVal(bAgg, "room_rev");
            long pkgGross = longVal(bAgg, "pkg_gross");
            long comm = longVal(oAgg, "comm");
            long payable = longVal(oAgg, "payable");
            long compRev = roomRev + comm;
            Long verTotal = (allCostsVerified && hasMandatoryCategories) ? (verMgmt + verOps) : null;
            Long actProfit = cruiseRealizedReady ? (compRev - (verMgmt + verOps)) : null;

            totalBookings += bCnt;
            totalPax += pax;
            totalCabins += cabs;
            totalRoomRev += roomRev;
            totalPkgGross += pkgGross;
            totalComm += comm;
            totalCommPayable += payable;
            totalCrewPayable += cCrew;
            totalEstMgmt += estMgmt;
            totalEstOps += estOps;
            if (cruiseRealizedReady) {
                totalVerMgmt += verMgmt;
                totalVerOps += verOps;
                completedCompRevSubtotal += compRev;
            }
            cruiseRows.add(new CruiseFinanceRow(cid, string(c, "code"), st, bCnt, pax,
                    roomRev, pkgGross, comm, compRev, estMgmt + estOps, verTotal, actProfit));
        }

        // BE-15 + C06-F02: Reuse canonical filteredCruiseIds cohort across cabin/supplier/matchedReceipts
        List<UUID> filteredCruiseIds = cruises.stream().map(c -> uuid(c, "id")).toList();
        Object[] cohortArgs = filteredCruiseIds.toArray();
        String cohortIn = filteredCruiseIds.isEmpty() ? "" : String.join(", ", Collections.nCopies(filteredCruiseIds.size(), "?"));

        long confirmedBookingValue = totalRoomRev + totalPkgGross;
        long matchedReceipts;
        if ("PAYMENT_RECEIVED".equals(basis)) {
            matchedReceipts = countLong("""
                    SELECT coalesce(sum(v.amount_vnd), 0)
                    FROM casms_core.verified_bank_transaction v
                    JOIN casms_core.booking b ON b.id = v.booking_id
                    JOIN casms_core.cruise c ON c.id = b.cruise_id
                    WHERE c.status IN ('APPROVED','IN_PROGRESS','COMPLETED')
                      AND (CAST(? AS uuid) IS NULL OR c.id = CAST(? AS uuid))
                      AND (CAST(? AS uuid) IS NULL OR c.ship_id = CAST(? AS uuid))
                      AND (CAST(? AS text) IS NULL OR c.status = CAST(? AS text))
                      AND (CAST(? AS timestamptz) IS NULL OR v.verified_at >= CAST(? AS timestamptz))
                      AND (CAST(? AS timestamptz) IS NULL OR v.verified_at < CAST(? AS timestamptz))
                    """, cruiseId, cruiseId, shipId, shipId, normalizedStatus, normalizedStatus, fromTs, fromTs, toTs, toTs);
        } else if (filteredCruiseIds.isEmpty()) {
            matchedReceipts = 0L;
        } else {
            matchedReceipts = countLong(
                    "SELECT coalesce(sum(v.amount_vnd), 0)"
                    + " FROM casms_core.verified_bank_transaction v"
                    + " JOIN casms_core.booking b ON b.id = v.booking_id"
                    + " WHERE b.cruise_id IN (" + cohortIn + ")", cohortArgs);
        }
        long verifiedReceipts = matchedReceipts;
        long overpaymentExcess = countLong("""
                SELECT coalesce(sum(greatest(pr.received_amount_vnd - coalesce(pr.expected_amount_vnd, 0), 0)), 0)
                FROM casms_core.payment_reconciliation pr
                LEFT JOIN casms_core.booking b ON b.id = pr.booking_id
                WHERE pr.exception_type = 'OVERPAID'
                  AND (CAST(? AS uuid) IS NULL OR b.cruise_id = CAST(? AS uuid))
                  AND (CAST(? AS timestamptz) IS NULL OR pr.created_at >= CAST(? AS timestamptz))
                  AND (CAST(? AS timestamptz) IS NULL OR pr.created_at < CAST(? AS timestamptz))
                """, cruiseId, cruiseId, fromTs, fromTs, toTs, toTs);
        long underpaidAmount = countLong("""
                SELECT coalesce(sum(greatest(coalesce(pr.expected_amount_vnd, 0) - pr.received_amount_vnd, 0)), 0)
                FROM casms_core.payment_reconciliation pr
                LEFT JOIN casms_core.booking b ON b.id = pr.booking_id
                WHERE pr.exception_type = 'UNDERPAID'
                  AND (CAST(? AS uuid) IS NULL OR b.cruise_id = CAST(? AS uuid))
                  AND (CAST(? AS timestamptz) IS NULL OR pr.created_at >= CAST(? AS timestamptz))
                  AND (CAST(? AS timestamptz) IS NULL OR pr.created_at < CAST(? AS timestamptz))
                """, cruiseId, cruiseId, fromTs, fromTs, toTs, toTs);
        long unallocatedReceipts = countLong(
                "SELECT coalesce(sum(" + RECON_UNALLOCATED_CONTRIBUTION_SQL + "), 0)"
                + " FROM casms_core.payment_reconciliation pr"
                + " LEFT JOIN casms_core.booking b ON b.id = pr.booking_id"
                + " WHERE pr.exception_type IN ('UNMATCHED', 'UNDERPAID', 'LATE_AFTER_EXPIRY', 'BOOKING_CANCELLED', 'DUPLICATE_PAYMENT', 'CRUISE_CANCELLED_PAID', 'OVERPAID')"
                + "   AND (CAST(? AS uuid) IS NULL OR b.cruise_id = CAST(? AS uuid))"
                + "   AND (CAST(? AS timestamptz) IS NULL OR pr.created_at >= CAST(? AS timestamptz))"
                + "   AND (CAST(? AS timestamptz) IS NULL OR pr.created_at < CAST(? AS timestamptz))",
                cruiseId, cruiseId, fromTs, fromTs, toTs, toTs);

        long companyRevenue = totalRoomRev + totalComm;
        Long verifiedMgmtOut = allCompletedAndVerified ? totalVerMgmt : null;
        Long verifiedOpsOut = allCompletedAndVerified ? totalVerOps : null;
        Long realizedProfitOut = allCompletedAndVerified ? (companyRevenue - (totalVerMgmt + totalVerOps)) : null;
        Long completedProfitSubtotal = completeCruiseCount > 0
                ? (completedCompRevSubtotal - (totalVerMgmt + totalVerOps)) : null;
        Long verifiedMgmtSubtotal = completeCruiseCount > 0 ? totalVerMgmt : null;
        Long verifiedOpsSubtotal = completeCruiseCount > 0 ? totalVerOps : null;

        // BE-15 + BE-28: Single-query cabin revenue scoped to exact filteredCruiseIds (no N+1, no passenger fan-out!)
        List<CabinTypeRevenueRow> byCabin = filteredCruiseIds.isEmpty() ? List.of() : store.jdbc.queryForList(
                "SELECT ct.id, ct.code, count(br.id)::int AS rooms,"
                + " coalesce(sum(p.pax_cnt), 0)::int AS pax,"
                + " coalesce(sum(br.room_price_snapshot_vnd), 0) AS room_rev"
                + " FROM casms_core.booking_room br"
                + " JOIN casms_core.booking b ON b.id = br.booking_id"
                + " JOIN casms_core.cruise_cabin cc ON cc.id = br.cruise_cabin_id"
                + " JOIN casms_core.cabin_type ct ON ct.id = cc.cabin_type_id"
                + " LEFT JOIN ("
                + "     SELECT booking_room_id, count(*)::int AS pax_cnt"
                + "     FROM casms_core.booking_passenger GROUP BY booking_room_id"
                + " ) p ON p.booking_room_id = br.id"
                + " WHERE b.booking_status = 'CONFIRMED' AND br.allocation_status = 'CONFIRMED'"
                + " AND b.cruise_id IN (" + cohortIn + ")"
                + " GROUP BY ct.id, ct.code"
                + " ORDER BY ct.code", cohortArgs).stream()
                .map(r -> new CabinTypeRevenueRow(uuid(r, "id"), string(r, "code"),
                        intVal(r, "rooms"), intVal(r, "pax"), longVal(r, "room_rev")))
                .toList();

        List<SupplierCommissionRow> bySup = filteredCruiseIds.isEmpty() ? List.of() : store.jdbc.queryForList(
                "SELECT s.id, s.name,"
                + " coalesce(sum(bos.gross_total_vnd), 0) AS g,"
                + " coalesce(sum(bos.commission_total_vnd), 0) AS cm,"
                + " coalesce(sum(bos.supplier_payable_total_vnd), 0) AS p"
                + " FROM casms_core.booking_offering_snapshot bos"
                + " JOIN casms_core.booking b ON b.id = bos.booking_id"
                + " JOIN casms_core.supplier s ON s.id = bos.supplier_id"
                + " WHERE b.booking_status = 'CONFIRMED'"
                + " AND b.cruise_id IN (" + cohortIn + ")"
                + " GROUP BY s.id, s.name"
                + " ORDER BY cm DESC, s.name", cohortArgs).stream()
                .map(r -> new SupplierCommissionRow(uuid(r, "id"), string(r, "name"),
                        longVal(r, "g"), longVal(r, "cm"), longVal(r, "p")))
                .toList();

        Map<String, Long> reconCounts = new LinkedHashMap<>();
        for (var r : store.jdbc.queryForList("SELECT exception_type, count(*) AS cnt FROM casms_core.payment_reconciliation GROUP BY exception_type")) {
            reconCounts.put(string(r, "exception_type"), longVal(r, "cnt"));
        }
        Map<String, Long> settleCounts = new LinkedHashMap<>();
        for (var r : store.jdbc.queryForList("SELECT status, count(*) AS cnt FROM casms_core.supplier_settlement GROUP BY status")) {
            settleCounts.put(string(r, "status"), longVal(r, "cnt"));
        }

        // BE-15: Per-block scope metadata so FE always displays exact applied/ignored filters
        List<String> reqFilters = new ArrayList<>();
        if (from != null) reqFilters.add("from");
        if (to != null) reqFilters.add("to");
        if (cruiseId != null) reqFilters.add("cruiseId");
        if (shipId != null) reqFilters.add("shipId");
        if (normalizedStatus != null) reqFilters.add("status");
        if (dateBasis != null && !dateBasis.isBlank()) reqFilters.add("dateBasis");

        List<String> reconApplied = new ArrayList<>();
        List<String> reconIgnored = new ArrayList<>();
        if (from != null) reconApplied.add("from");
        if (to != null) reconApplied.add("to");
        if (cruiseId != null) reconApplied.add("cruiseId");
        if (shipId != null) reconIgnored.add("shipId");
        if (normalizedStatus != null) reconIgnored.add("status");
        if (dateBasis != null && !dateBasis.isBlank()) reconIgnored.add("dateBasis");

        Map<String, MetricScopeInfo> scopes = new LinkedHashMap<>();
        scopes.put("revenueAndCruises", new MetricScopeInfo("FILTERED_CRUISE_COHORT", basis,
                List.copyOf(reqFilters), List.of(), "Aggregated across full filtered cruise cohort."));
        scopes.put("cabinAndCommission", new MetricScopeInfo("FILTERED_CRUISE_COHORT", basis,
                List.copyOf(reqFilters), List.of(), "Scoped to identical filtered cruise cohort as revenueByCruise."));
        scopes.put("matchedReceipts", new MetricScopeInfo(
                "PAYMENT_RECEIVED".equals(basis) ? "BANK_VERIFIED_AT_FILTERED" : "FILTERED_CRUISE_COHORT",
                "PAYMENT_RECEIVED".equals(basis) ? "PAYMENT_RECEIVED" : basis,
                List.copyOf(reqFilters), List.of(),
                "PAYMENT_RECEIVED".equals(basis)
                        ? "Verified bank transactions by verified_at within filtered ship/cruise/status."
                        : "Verified bank transactions belonging to the filtered cruise cohort."));
        scopes.put("reconciliations", new MetricScopeInfo(
                cruiseId != null ? "CRUISE_SCOPED_BY_RECONCILIATION_CREATED_AT" : "SYSTEM_WIDE_BY_RECONCILIATION_CREATED_AT",
                "RECONCILIATION_CREATED_AT", List.copyOf(reconApplied), List.copyOf(reconIgnored),
                "Unallocated/overpaid/underpaid amounts by reconciliation created_at; shipId/status/dateBasis do not filter unlinked bank exceptions."));
        scopes.put("statusCounters", new MetricScopeInfo("SYSTEM_WIDE_ALL_TIME", "ALL_TIME",
                List.of(), List.copyOf(reqFilters),
                "System-wide reconciliationCounts and settlementStatusCounts across all time."));

        String completeness = (cruises.isEmpty() || allCompletedAndVerified) ? "COMPLETE" : "INCOMPLETE";
        return new FinanceDashboardView(
                meta(basis, from, to, completeness,
                        "COMPANY_REVENUE=ROOM+COMMISSION;VERIFIED_RECEIPTS_FROM_BANK_TX;ACTUAL_PROFIT_REQUIRES_COMPLETED_AND_VERIFIED_COSTS"),
                totalBookings, totalPax, totalCabins,
                verifiedReceipts, unallocatedReceipts,
                totalRoomRev, totalPkgGross, totalComm, companyRevenue,
                totalCommPayable, totalCrewPayable,
                totalEstMgmt, totalEstOps, verifiedMgmtOut, verifiedOpsOut, realizedProfitOut,
                byCabin, bySup, cruiseRows, reconCounts, settleCounts,
                confirmedBookingValue, matchedReceipts, unallocatedReceipts,
                underpaidAmount, overpaymentExcess,
                completeCruiseCount, incompleteCruiseCount, completedProfitSubtotal,
                verifiedMgmtSubtotal, verifiedOpsSubtotal,
                Map.copyOf(scopes));
    }

    @Transactional(readOnly = true)
    SupplierFinancialStatement supplierFinancialStatement(CorePrincipal actor, UUID supplierId,
                                                          LocalDate from, LocalDate to, String dateBasis) {
        store.authorize(actor, FINANCE_OFFICER, SUPPLIER);
        if (actor.role() == SUPPLIER && !supplierId.equals(actor.supplierId())) {
            throw error(NOT_FOUND);
        }
        validateDateRange(from, to);
        String basis = normalizeDateBasis(dateBasis, "PLANNED_DEPARTURE", SUPPLIER_DATE_BASES);
        var d = computeSupplierDetailedDashboard(supplierId, from, to, basis);
        Timestamp fromTs = toStartTimestamp(from);
        Timestamp toTs = toEndTimestamp(to);
        // C06-F10 + BE-W2-08: Filter settlements to the exact same cruise cohort as the statement metrics!
        List<SupplierSettlementView> settlements;
        if ("USAGE_OCCURRED".equals(basis)) {
            List<UUID> stmtCruiseIds = d.cruiseBreakdown().stream().map(SupplierCruiseSummary::cruiseId).toList();
            if (stmtCruiseIds.isEmpty()) {
                settlements = List.of();
            } else {
                String inC = String.join(", ", Collections.nCopies(stmtCruiseIds.size(), "?"));
                Object[] sArgs = new Object[1 + stmtCruiseIds.size()];
                sArgs[0] = supplierId;
                for (int i = 0; i < stmtCruiseIds.size(); i++) sArgs[1 + i] = stmtCruiseIds.get(i);
                settlements = store.jdbc.queryForList(
                        "SELECT s.id FROM casms_core.supplier_settlement s"
                        + " WHERE s.supplier_id = ? AND s.cruise_id IN (" + inC + ")"
                        + " ORDER BY s.created_at DESC",
                        sArgs).stream().map(r -> loadSettlement(uuid(r, "id"))).toList();
            }
        } else {
            settlements = store.jdbc.queryForList("""
                    SELECT s.id FROM casms_core.supplier_settlement s
                    JOIN casms_core.cruise c ON c.id = s.cruise_id
                    WHERE s.supplier_id = ?
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at >= CAST(? AS timestamptz))
                      AND (CAST(? AS timestamptz) IS NULL OR c.departure_at < CAST(? AS timestamptz))
                    ORDER BY s.created_at DESC
                    """, supplierId, fromTs, fromTs, toTs, toTs).stream().map(r -> loadSettlement(uuid(r, "id"))).toList();
        }
        long approvedSum = d.finalizedApprovedVnd();
        return new SupplierFinancialStatement(
                d.meta(), supplierId, d.supplierName(),
                d.commercialGrossVnd(), d.commercialCommissionVnd(), d.commercialPayableVnd(),
                d.crewRentalPayableVnd(), d.totalPayableVnd(), approvedSum,
                d.settledPaidVnd(), d.totalOpenObligationVnd(), settlements,
                d.plannedCommittedVnd(), d.inProgressVnd(), d.pendingSettlementVnd(),
                d.outstandingFinalizedVnd(), d.totalOpenObligationVnd(),
                d.adjustmentVnd(), d.discrepancyVnd(), d.obligationBreakdown(),
                d.overdueFinalizedVnd(), d.unknownDueDateOutstandingVnd());
    }

    @Transactional(readOnly = true)
    SupplierPayablesPage supplierPayables(CorePrincipal actor, int page, int size,
                                          String supplierKind, String settlementStatus, String q) {
        store.authorize(actor, FINANCE_OFFICER);
        if (page < 0 || size < 1 || size > 100) throw error(BAD_REQUEST);
        StringBuilder supSql = new StringBuilder("SELECT id, name, kind FROM casms_core.supplier WHERE true");
        List<Object> supParams = new ArrayList<>();
        if (supplierKind != null && !supplierKind.isBlank()) {
            supSql.append(" AND kind = ?");
            supParams.add(supplierKind.trim().toUpperCase(Locale.ROOT));
        }
        if (q != null && !q.isBlank()) {
            String escaped = q.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            supSql.append(" AND (lower(name) LIKE ? ESCAPE '\\' OR lower(code) LIKE ? ESCAPE '\\')");
            String like = "%" + escaped + "%";
            supParams.add(like); supParams.add(like);
        }
        supSql.append(" ORDER BY name, id");
        var allSuppliers = store.jdbc.queryForList(supSql.toString(), supParams.toArray());
        String wantedSt = (settlementStatus == null || settlementStatus.isBlank())
                ? null : settlementStatus.trim().toUpperCase(Locale.ROOT);

        // BE-01: Single pre-aggregated canonical grain query across all suppliers (zero N+1, zero cross-grain clamping)
        List<SupplierObligationGrain> allGrains = computeCanonicalObligationGrains(null, null, null, null);
        Map<UUID, List<SupplierObligationGrain>> grainsBySupplier = new HashMap<>();
        for (var g : allGrains) {
            grainsBySupplier.computeIfAbsent(g.supplierId(), k -> new ArrayList<>()).add(g);
        }
        Set<UUID> suppliersWithWantedStatus = null;
        if (wantedSt != null) {
            suppliersWithWantedStatus = new HashSet<>();
            for (var r : store.jdbc.queryForList(
                    "SELECT DISTINCT supplier_id FROM casms_core.supplier_settlement WHERE status = ?", wantedSt)) {
                suppliersWithWantedStatus.add(uuid(r, "supplier_id"));
            }
        }

        List<SupplierPayableSummaryRow> allRows = new ArrayList<>();
        long grandAccrued = 0L, grandPaid = 0L, grandOut = 0L;
        long grandFinApproved = 0L, grandFinOut = 0L, grandPending = 0L, grandPlanned = 0L, grandInProg = 0L, grandOpen = 0L, grandDisc = 0L;
        long grandOverdue = 0L, grandUnknownDue = 0L;
        for (var s : allSuppliers) {
            UUID sid = uuid(s, "id");
            if (suppliersWithWantedStatus != null && !suppliersWithWantedStatus.contains(sid)) {
                continue;
            }
            ObligationTotals t = aggregateObligations(grainsBySupplier.getOrDefault(sid, List.of()));
            grandAccrued += t.baseVnd();
            grandPaid += t.paidVnd();
            grandOut += t.totalOpenObligationVnd();
            grandFinApproved += t.finalizedApprovedVnd();
            grandFinOut += t.outstandingFinalizedVnd();
            grandPending += t.pendingSettlementVnd();
            grandPlanned += t.plannedCommittedVnd();
            grandInProg += t.inProgressVnd();
            grandOpen += t.totalOpenObligationVnd();
            grandDisc += t.discrepancyVnd();
            grandOverdue += t.overdueFinalizedVnd();
            grandUnknownDue += t.unknownDueDateOutstandingVnd();
            allRows.add(new SupplierPayableSummaryRow(
                    sid, string(s, "name"), string(s, "kind"),
                    t.baseVnd(), t.finalizedApprovedVnd(), t.paidVnd(),
                    t.totalOpenObligationVnd(), t.unsettledAccruedVnd(), t.discrepancyVnd(),
                    t.plannedCommittedVnd(), t.inProgressVnd(), t.pendingSettlementVnd(),
                    t.outstandingFinalizedVnd(), t.totalOpenObligationVnd(), t.adjustmentVnd(),
                    t.overdueFinalizedVnd(), t.unknownDueDateOutstandingVnd()));
        }
        int start = Math.min(page * size, allRows.size());
        int end = Math.min(start + size, allRows.size());
        return new SupplierPayablesPage(
                meta("ALL_TIME", null, null, "COMPLETE", "CANONICAL_PER_GRAIN_OBLIGATIONS_NO_CROSS_GRAIN_CLAMP"),
                grandAccrued, grandPaid, grandOut, allRows.size(), page, size, allRows.subList(start, end),
                grandFinApproved, grandFinOut, grandPending, grandPlanned, grandInProg, grandOpen, grandDisc,
                grandOverdue, grandUnknownDue);
    }

    private record DueDateEvaluation(String status, Boolean isOverdue, Integer overdueDays) {}

    private static DueDateEvaluation evaluateDueDate(String settlementStatus, long outstandingFinalizedVnd,
                                                     LocalDate dueDate, LocalDate todayVn) {
        if (!"FINALIZED".equals(settlementStatus) || outstandingFinalizedVnd <= 0L) {
            return new DueDateEvaluation("NOT_APPLICABLE", Boolean.FALSE, 0);
        }
        if (dueDate == null) {
            return new DueDateEvaluation("UNKNOWN", null, null);
        }
        if (todayVn.isAfter(dueDate)) {
            int days = (int) java.time.temporal.ChronoUnit.DAYS.between(dueDate, todayVn);
            return new DueDateEvaluation("OVERDUE", Boolean.TRUE, days);
        }
        if (todayVn.isEqual(dueDate)) {
            return new DueDateEvaluation("DUE_TODAY", Boolean.FALSE, 0);
        }
        return new DueDateEvaluation("NOT_DUE", Boolean.FALSE, 0);
    }

    private record ObligationTotals(
            long baseVnd, long plannedCommittedVnd, long inProgressVnd, long pendingSettlementVnd,
            long finalizedApprovedVnd, long paidVnd, long outstandingFinalizedVnd,
            long totalOpenObligationVnd, long adjustmentVnd, long discrepancyVnd, long unsettledAccruedVnd,
            long overdueFinalizedVnd, long unknownDueDateOutstandingVnd) {}

    private static ObligationTotals aggregateObligations(List<SupplierObligationGrain> grains) {
        long base = 0L, planned = 0L, inProg = 0L, pending = 0L, finApp = 0L, paid = 0L, finOut = 0L, open = 0L, adj = 0L, disc = 0L;
        long overdue = 0L, unknownDue = 0L;
        for (var g : grains) {
            base += g.baseAmountVnd();
            planned += g.plannedCommittedVnd();
            inProg += g.inProgressVnd();
            pending += g.pendingSettlementVnd();
            finApp += g.finalizedApprovedVnd();
            paid += g.paidVnd();
            finOut += g.outstandingFinalizedVnd();
            open += g.totalOpenObligationVnd();
            adj += g.adjustmentVnd();
            disc += g.discrepancyVnd();
            overdue += g.overdueFinalizedVnd();
            unknownDue += g.unknownDueDateOutstandingVnd();
        }
        long unsettledAccrued = planned + inProg + pending;
        return new ObligationTotals(base, planned, inProg, pending, finApp, paid, finOut, open, adj, disc,
                unsettledAccrued, overdue, unknownDue);
    }

    private List<SupplierObligationGrain> computeCanonicalObligationGrains(
            UUID supplierId, Timestamp fromTs, Timestamp toTs, List<UUID> cruiseIds) {
        StringBuilder cruiseFilter = new StringBuilder();
        List<Object> params = new ArrayList<>();
        if (supplierId != null) {
            params.add(supplierId);
        }
        String supWhereBos = supplierId != null ? "AND bos.supplier_id = ? " : "";
        String supWhereCt = supplierId != null ? "AND ct.supplier_id = ? " : "";
        String supWhereSs = supplierId != null ? "AND ss.supplier_id = ? " : "";

        // Build unified positional parameters for CTEs: comm_base, crew_base, settlements
        List<Object> sqlParams = new ArrayList<>();
        String cruiseClause;
        if (cruiseIds != null) {
            if (cruiseIds.isEmpty()) return List.of();
            String inC = String.join(", ", Collections.nCopies(cruiseIds.size(), "?"));
            cruiseClause = "AND c.id IN (" + inC + ") ";
        } else {
            cruiseClause = "AND (CAST(? AS timestamptz) IS NULL OR c.departure_at >= CAST(? AS timestamptz)) "
                    + "AND (CAST(? AS timestamptz) IS NULL OR c.departure_at < CAST(? AS timestamptz)) ";
        }

        Runnable appendFilterParams = () -> {
            if (supplierId != null) sqlParams.add(supplierId);
            if (cruiseIds != null) {
                sqlParams.addAll(cruiseIds);
            } else {
                sqlParams.add(fromTs); sqlParams.add(fromTs); sqlParams.add(toTs); sqlParams.add(toTs);
            }
        };
        appendFilterParams.run(); // comm_base
        appendFilterParams.run(); // crew_base
        appendFilterParams.run(); // settlements

        String sql = """
                WITH comm_base AS (
                    SELECT bos.supplier_id, b.cruise_id, 'COMMERCIAL'::text AS settlement_type,
                           coalesce(sum(bos.supplier_payable_total_vnd), 0)::bigint AS base_vnd
                    FROM casms_core.booking_offering_snapshot bos
                    JOIN casms_core.booking b ON b.id = bos.booking_id
                    JOIN casms_core.cruise c ON c.id = b.cruise_id
                    WHERE b.booking_status = 'CONFIRMED' AND bos.supplier_id IS NOT NULL
                      AND c.status IN ('APPROVED','IN_PROGRESS','COMPLETED')
                """ + supWhereBos + cruiseClause + """
                    GROUP BY bos.supplier_id, b.cruise_id
                ),
                crew_base AS (
                    SELECT ct.supplier_id, ct.cruise_id, 'CREW_RENTAL'::text AS settlement_type,
                           coalesce(sum(ct.total_cost_vnd), 0)::bigint AS base_vnd
                    FROM casms_core.cruise_team ct
                    JOIN casms_core.cruise c ON c.id = ct.cruise_id
                    WHERE c.status IN ('APPROVED','IN_PROGRESS','COMPLETED')
                """ + supWhereCt + cruiseClause + """
                    GROUP BY ct.supplier_id, ct.cruise_id
                ),
                base_grains AS (
                    SELECT supplier_id, cruise_id, settlement_type, base_vnd FROM comm_base
                    UNION ALL
                    SELECT supplier_id, cruise_id, settlement_type, base_vnd FROM crew_base
                ),
                pay_agg AS (
                    SELECT settlement_id, coalesce(sum(amount_vnd), 0)::bigint AS paid_vnd
                    FROM casms_core.supplier_settlement_payment
                    GROUP BY settlement_id
                ),
                ss_grains AS (
                    SELECT ss.id AS settlement_id, ss.settlement_code, ss.supplier_id, ss.cruise_id,
                           ss.settlement_type::text AS settlement_type, ss.status AS settlement_status,
                           ss.due_date AS due_date,
                           ss.payable_amount_vnd::bigint AS payable_amount_vnd,
                           ss.adjustment_amount_vnd::bigint AS adjustment_amount_vnd,
                           ss.approved_amount_vnd::bigint AS approved_amount_vnd,
                           coalesce(pa.paid_vnd, 0)::bigint AS paid_vnd
                    FROM casms_core.supplier_settlement ss
                    JOIN casms_core.cruise c ON c.id = ss.cruise_id
                    LEFT JOIN pay_agg pa ON pa.settlement_id = ss.id
                    WHERE true
                """ + supWhereSs + cruiseClause + """
                )
                SELECT coalesce(b.supplier_id, s.supplier_id) AS supplier_id,
                       coalesce(b.cruise_id, s.cruise_id) AS cruise_id,
                       c.code AS cruise_code,
                       c.status AS cruise_status,
                       coalesce(b.settlement_type, s.settlement_type) AS settlement_type,
                       coalesce(b.base_vnd, 0)::bigint AS base_vnd,
                       s.settlement_id, s.settlement_code, s.settlement_status, s.due_date,
                       coalesce(s.adjustment_amount_vnd, 0)::bigint AS adjustment_vnd,
                       coalesce(s.approved_amount_vnd, 0)::bigint AS approved_vnd,
                       coalesce(s.paid_vnd, 0)::bigint AS paid_vnd
                FROM base_grains b
                FULL OUTER JOIN ss_grains s
                  ON b.supplier_id = s.supplier_id
                 AND b.cruise_id = s.cruise_id
                 AND b.settlement_type = s.settlement_type
                JOIN casms_core.cruise c ON c.id = coalesce(b.cruise_id, s.cruise_id)
                ORDER BY c.departure_at DESC, c.code, coalesce(b.settlement_type, s.settlement_type)
                """;

        var rows = store.jdbc.queryForList(sql, sqlParams.toArray());
        LocalDate todayVn = clock.now().atZone(VN_ZONE).toLocalDate();
        Map<UUID, SettlementReadinessView> readinessCache = new HashMap<>();
        List<SupplierObligationGrain> out = new ArrayList<>(rows.size());
        for (var r : rows) {
            UUID sid = uuid(r, "supplier_id");
            UUID cid = uuid(r, "cruise_id");
            String cCode = string(r, "cruise_code");
            String cStatus = string(r, "cruise_status");
            String sType = string(r, "settlement_type");
            long baseVnd = longVal(r, "base_vnd");
            UUID settlementId = uuid(r, "settlement_id");
            String sCode = string(r, "settlement_code");
            String sStatus = string(r, "settlement_status");
            LocalDate dueDate = r.get("due_date") instanceof Date d ? d.toLocalDate() : null;
            long adjVnd = longVal(r, "adjustment_vnd");
            long approvedVnd = longVal(r, "approved_vnd");
            long paidVnd = longVal(r, "paid_vnd");

            long planned = 0L, inProg = 0L, pending = 0L, finApp = 0L, finOut = 0L, disc = 0L;
            String obligationStatus;
            String progress;
            boolean canPay = false;
            String blocker = null;

            if ("FINALIZED".equals(sStatus) || "PAID".equals(sStatus)) {
                finApp = approvedVnd;
                finOut = Math.max(0L, approvedVnd - paidVnd);
                disc = paidVnd > approvedVnd ? (paidVnd - approvedVnd) : 0L;
                if (approvedVnd == 0L) {
                    obligationStatus = "ZERO_OBLIGATION";
                    progress = "PAID";
                    canPay = false;
                } else if (paidVnd <= 0L) {
                    obligationStatus = "FINALIZED_UNPAID";
                    progress = "UNPAID";
                    canPay = "FINALIZED".equals(sStatus) && finOut > 0L;
                } else if (paidVnd < approvedVnd) {
                    obligationStatus = "FINALIZED_PARTIALLY_PAID";
                    progress = "PARTIALLY_PAID";
                    canPay = "FINALIZED".equals(sStatus) && finOut > 0L;
                } else {
                    obligationStatus = "FINALIZED_PAID";
                    progress = "PAID";
                    canPay = false;
                }
            } else if ("DRAFT".equals(sStatus) || "READY_FOR_REVIEW".equals(sStatus)) {
                pending = Math.max(0L, approvedVnd);
                obligationStatus = "READY_FOR_REVIEW".equals(sStatus)
                        ? "SETTLEMENT_READY_FOR_REVIEW" : "SETTLEMENT_DRAFT";
                progress = "NOT_PAYABLE";
                canPay = false;
            } else if (baseVnd == 0L) {
                obligationStatus = "NO_OBLIGATION";
                progress = "NOT_APPLICABLE";
            } else if ("APPROVED".equals(cStatus)) {
                planned = baseVnd;
                obligationStatus = "PLANNED_COMMITMENT";
                progress = "NOT_PAYABLE";
            } else if ("IN_PROGRESS".equals(cStatus)) {
                inProg = baseVnd;
                obligationStatus = "IN_PROGRESS_COMMITMENT";
                progress = "NOT_PAYABLE";
            } else if ("COMPLETED".equals(cStatus)) {
                pending = baseVnd;
                progress = "NOT_PAYABLE";
                // R02: Single canonical settlement readiness source of truth (expected offline sources,
                // zero-source confirmation, sync closure, offline reviews, payment recons, mandatory/unverified costs)
                SettlementReadinessView readiness = readinessCache.computeIfAbsent(
                        cid, this::evaluateSettlementReadinessInternal);
                if (readiness.ready()) {
                    obligationStatus = "ELIGIBLE_UNSETTLED";
                } else {
                    String firstBlocker = readiness.blockingIssues().getFirst();
                    blocker = firstBlocker;
                    boolean syncBlocker = firstBlocker.startsWith("MISSING_EXPECTED_OFFLINE_SOURCES")
                            || firstBlocker.startsWith("MISSING_SYNC_STATE")
                            || firstBlocker.startsWith("ZERO_SOURCES_NOT_CONFIRMED")
                            || firstBlocker.startsWith("VOYAGE_SYNC_NOT_CLOSED");
                    obligationStatus = syncBlocker ? "AWAITING_SYNC" : "REVIEW_BLOCKED";
                }
            } else {
                obligationStatus = "CANCELLED_NO_NEW_OBLIGATION";
                progress = "NOT_APPLICABLE";
            }

            long totalOpen = planned + inProg + pending + finOut;
            DueDateEvaluation dueEval = evaluateDueDate(sStatus, finOut, dueDate, todayVn);
            long overdueAmt = "OVERDUE".equals(dueEval.status()) ? finOut : 0L;
            long unknownDueAmt = "UNKNOWN".equals(dueEval.status()) ? finOut : 0L;
            out.add(new SupplierObligationGrain(
                    sid, cid, cCode, cStatus, sType,
                    settlementId, sCode, sStatus, obligationStatus, progress,
                    canPay, blocker, baseVnd, adjVnd, finApp,
                    planned, inProg, pending, paidVnd, finOut, totalOpen, disc,
                    dueDate, dueEval.status(), dueEval.isOverdue(), dueEval.overdueDays(),
                    overdueAmt, unknownDueAmt));
        }
        return out;
    }

    // ========================================================================
    // BE07-08..14: Remaining 6 Role Dashboards
    // ========================================================================

    @Transactional(readOnly = true)
    CruiseManagerDashboardView cruiseManagerDashboard(CorePrincipal actor) {
        store.authorize(actor, CRUISE_MANAGER);
        var rows = store.jdbc.queryForList("""
                SELECT c.id, c.code, c.title, c.status, c.sale_control, c.departure_at, c.return_at,
                       c.sale_open_at, c.sale_close_at, c.ship_id, s.code AS ship_code, c.max_passengers
                FROM casms_core.cruise c
                JOIN casms_core.ship s ON s.id = c.ship_id
                JOIN casms_core.cruise_manager cm ON cm.cruise_id = c.id
                WHERE cm.manager_user_id = ? AND cm.assignment_type = 'CRUISE_MANAGER' AND cm.active = true
                ORDER BY c.departure_at DESC
                """, actor.id());
        Instant now = clock.now();
        int draft = 0, pending = 0, approved = 0, inProg = 0, completed = 0;
        int returned = 0, openSale = 0, upcoming = 0;
        List<CruiseManagerItem> items = new ArrayList<>();
        for (var r : rows) {
            UUID cid = uuid(r, "id");
            String st = string(r, "status");
            String sc = string(r, "sale_control");
            Instant dep = instant(r, "departure_at");
            switch (st) {
                case "DRAFT" -> draft++;
                case "PENDING_APPROVAL" -> pending++;
                case "APPROVED" -> approved++;
                case "IN_PROGRESS" -> inProg++;
                case "COMPLETED" -> completed++;
                default -> {}
            }
            Instant saleOpenAt = instant(r, "sale_open_at");
            Instant saleCloseAt = instant(r, "sale_close_at");
            boolean effectivelyOpenSale = "OPEN".equals(sc) && "APPROVED".equals(st)
                    && (saleOpenAt == null || !now.isBefore(saleOpenAt))
                    && (saleCloseAt == null || now.isBefore(saleCloseAt));
            if (effectivelyOpenSale) openSale++;
            if (dep.isAfter(now) && List.of("DRAFT", "PENDING_APPROVAL", "APPROVED").contains(st)) upcoming++;

            var revRows = store.jdbc.queryForList("""
                    SELECT decision, reason FROM casms_core.cruise_review_event
                    WHERE cruise_id = ? ORDER BY created_at DESC, id DESC LIMIT 1
                    """, cid);
            String latestDec = revRows.isEmpty() ? null : string(revRows.getFirst(), "decision");
            String latestReason = revRows.isEmpty() ? null : string(revRows.getFirst(), "reason");
            if ("DRAFT".equals(st) && "RETURNED".equals(latestDec)) returned++;

            int cabinTypesTotal = countInt("SELECT count(DISTINCT cabin_type_id) FROM casms_core.cruise_cabin WHERE cruise_id = ?", cid);
            int cabinTypesPriced = countInt("""
                    SELECT count(DISTINCT cc.cabin_type_id)
                    FROM casms_core.cruise_cabin cc
                    JOIN casms_core.cruise_cabin_price cp ON cp.cruise_id = cc.cruise_id AND cp.cabin_type_id = cc.cabin_type_id
                    WHERE cc.cruise_id = ? AND cp.room_price_vnd > 0
                    """, cid);
            boolean missingPricing = cabinTypesTotal == 0 || cabinTypesPriced < cabinTypesTotal;
            int teamCount = countInt("SELECT count(DISTINCT team_role) FROM casms_core.cruise_team WHERE cruise_id = ?", cid);
            boolean missingTeams = teamCount < 2;
            int portCount = countInt("SELECT count(*) FROM casms_core.cruise_port WHERE cruise_id = ?", cid);
            boolean missingItinerary = portCount == 0;
            // BE-R3-18 (S1-04): Reflect all core readiness blocker categories in blockerCount
            int activePkgCount = countInt(
                    "SELECT count(*) FROM casms_core.service_package WHERE cruise_id = ? AND status = 'ACTIVE'", cid);
            boolean missingPackages = activePkgCount == 0;
            int asmCount = countInt("""
                    SELECT count(*) FROM casms_core.cruise_manager
                    WHERE cruise_id = ? AND assignment_type = 'ACTIVITY_SERVICE_MANAGER' AND active = true
                    """, cid);
            boolean missingAsm = asmCount == 0;
            int mandatoryCostCount = countInt("""
                    SELECT count(DISTINCT cost_type) FROM casms_core.cruise_cost
                    WHERE cruise_id = ? AND cost_type IN ('SHIP_CREW_RENTAL','HOUSEKEEPING_RENTAL','FUEL','SHIP_PORT_FEE')
                    """, cid);
            boolean missingMandatoryCosts = mandatoryCostCount < MANDATORY_COST_TYPES.size();
            int blockers = (missingPricing ? 1 : 0) + (missingTeams ? 1 : 0) + (missingItinerary ? 1 : 0)
                    + (missingPackages ? 1 : 0) + (missingAsm ? 1 : 0) + (missingMandatoryCosts ? 1 : 0);

            // Never fabricate estimated revenue when pricing is incomplete!
            Long estRoomRev = missingPricing ? null : countLong("""
                    SELECT coalesce(sum(cp.room_price_vnd), 0)
                    FROM casms_core.cruise_cabin cc
                    JOIN casms_core.cruise_cabin_price cp ON cp.cruise_id = cc.cruise_id AND cp.cabin_type_id = cc.cabin_type_id
                    WHERE cc.cruise_id = ?
                    """, cid);
            long estCost = countLong("SELECT coalesce(sum(estimated_vnd), 0) FROM casms_core.cruise_cost WHERE cruise_id = ?", cid);
            long roomRev = countLong("SELECT coalesce(sum(room_total_vnd), 0) FROM casms_core.booking WHERE cruise_id = ? AND booking_status = 'CONFIRMED'", cid);
            long commRev = countLong("""
                    SELECT coalesce(sum(bos.commission_total_vnd), 0)
                    FROM casms_core.booking_offering_snapshot bos
                    JOIN casms_core.booking b ON b.id = bos.booking_id
                    WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED'
                    """, cid);
            int confPax = countInt("SELECT coalesce(sum(passenger_count), 0) FROM casms_core.booking WHERE cruise_id = ? AND booking_status = 'CONFIRMED'", cid);
            items.add(new CruiseManagerItem(cid, string(r, "code"), string(r, "title"), st, dep,
                    estCost, roomRev, commRev, sc, instant(r, "return_at"),
                    instant(r, "sale_open_at"), instant(r, "sale_close_at"),
                    uuid(r, "ship_id"), string(r, "ship_code"), ((Number) r.get("max_passengers")).intValue(),
                    confPax, missingPricing, missingTeams, missingItinerary, blockers,
                    latestDec, latestReason, estRoomRev));
        }
        return new CruiseManagerDashboardView(
                meta("PLANNED_DEPARTURE", null, null, "COMPLETE", "OWN_ASSIGNED_CRUISES_ONLY"),
                draft, pending, approved, inProg, completed, returned, openSale, upcoming, items);
    }

    @Transactional(readOnly = true)
    OperationsDashboardView operationsDashboard(CorePrincipal actor, LocalDate from, LocalDate to,
                                                Instant windowFrom, Instant windowToExclusive,
                                                String status, String saleControl, UUID planningOwnerId,
                                                UUID shipId, String blockerCategory) {
        store.authorize(actor, OPERATIONS_MANAGER);
        boolean hasLegacyDate = (from != null || to != null);
        boolean hasWindow = (windowFrom != null || windowToExclusive != null);
        if (hasLegacyDate && hasWindow) {
            throw error(BAD_REQUEST);
        }
        if ((windowFrom != null) != (windowToExclusive != null)) {
            throw error(BAD_REQUEST);
        }
        if (windowFrom != null && !windowFrom.isBefore(windowToExclusive)) {
            throw error(BAD_REQUEST);
        }
        validateDateRange(from, to);

        StringBuilder sql = new StringBuilder("""
                SELECT c.id, c.code, c.title, c.status, c.sale_control, c.departure_at, c.return_at,
                       c.sale_open_at, c.sale_close_at, c.max_passengers,
                       c.ship_id, s.code AS ship_code, s.name AS ship_name,
                       s.status AS ship_status, s.operating_capacity AS ship_operating_capacity,
                       EXISTS (
                           SELECT 1 FROM casms_core.ship_manager_assignment sma
                           WHERE sma.ship_id = c.ship_id AND sma.assignment_status = 'ACTIVE'
                       ) AS has_active_ship_mgr
                FROM casms_core.cruise c
                JOIN casms_core.ship s ON s.id = c.ship_id
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (windowFrom != null) {
            sql.append(" AND c.departure_at < ? AND c.return_at > ?");
            params.add(Timestamp.from(windowToExclusive));
            params.add(Timestamp.from(windowFrom));
        } else {
            if (from != null) {
                sql.append(" AND c.departure_at >= ?");
                params.add(Timestamp.from(from.atStartOfDay(VN_ZONE).toInstant()));
            }
            if (to != null) {
                sql.append(" AND c.departure_at < ?");
                params.add(Timestamp.from(to.plusDays(1).atStartOfDay(VN_ZONE).toInstant()));
            }
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND c.status = ?");
            params.add(status.trim().toUpperCase(Locale.ROOT));
        }
        if (saleControl != null && !saleControl.isBlank()) {
            sql.append(" AND c.sale_control = ?");
            params.add(saleControl.trim().toUpperCase(Locale.ROOT));
        }
        if (shipId != null) {
            sql.append(" AND c.ship_id = ?");
            params.add(shipId);
        }
        sql.append(" ORDER BY c.departure_at DESC");
        var rows = store.jdbc.queryForList(sql.toString(), params.toArray());

        ReportMetadata reportMeta = windowFrom != null
                ? new ReportMetadata("SCHEDULE_WINDOW_OVERLAP", windowFrom.toString(), windowToExclusive.toString(),
                        "Asia/Ho_Chi_Minh", "VND", clock.now(), "COMPLETE", "OVERLAPPING_SCHEDULE_WINDOW")
                : meta("PLANNED_DEPARTURE", from, to, "COMPLETE", "OPERATIONAL_OVERSIGHT");

        if (rows.isEmpty()) {
            return new OperationsDashboardView(reportMeta, 0, 0, 0, 0, 0, List.of(), 0, 0);
        }

        // Batch-load all supporting facts in O(1) SQL queries (zero N+1 regardless of 1 vs 20+ cruises)
        Object[] cidParams = rows.stream().map(r -> uuid(r, "id")).toArray();
        String inClause = String.join(", ", Collections.nCopies(cidParams.length, "?"));
        Object[] doubleCidParams = new Object[cidParams.length * 2];
        System.arraycopy(cidParams, 0, doubleCidParams, 0, cidParams.length);
        System.arraycopy(cidParams, 0, doubleCidParams, cidParams.length, cidParams.length);

        // 1. Active manager assignments + minimal username (no full account profile)
        Map<UUID, UUID> ownerIdByCruise = new HashMap<>();
        Map<UUID, String> ownerNameByCruise = new HashMap<>();
        Map<UUID, UUID> asmIdByCruise = new HashMap<>();
        Map<UUID, String> asmNameByCruise = new HashMap<>();
        Map<UUID, Integer> activeValidAsmCountByCruise = new HashMap<>();
        Map<UUID, UUID> staffIdByCruise = new HashMap<>();
        Map<UUID, String> staffNameByCruise = new HashMap<>();
        for (var r : store.jdbc.queryForList("""
                SELECT cm.cruise_id, cm.assignment_type, cm.manager_user_id,
                       u.username, u.status AS user_status, u.role AS user_role
                FROM casms_core.cruise_manager cm
                JOIN casms_core.app_user u ON u.id = cm.manager_user_id
                WHERE cm.cruise_id IN (""" + inClause + ") AND cm.active = true ORDER BY cm.assigned_at DESC, cm.id DESC", cidParams)) {
            UUID cid = uuid(r, "cruise_id");
            String atype = string(r, "assignment_type");
            UUID uid = uuid(r, "manager_user_id");
            String uname = string(r, "username");
            if ("CRUISE_MANAGER".equals(atype)) {
                ownerIdByCruise.putIfAbsent(cid, uid);
                ownerNameByCruise.putIfAbsent(cid, uname);
            } else if ("ACTIVITY_SERVICE_MANAGER".equals(atype)) {
                asmIdByCruise.putIfAbsent(cid, uid);
                asmNameByCruise.putIfAbsent(cid, uname);
                if ("ACTIVE".equals(string(r, "user_status"))
                        && "ACTIVITY_SERVICE_MANAGER".equals(string(r, "user_role"))) {
                    activeValidAsmCountByCruise.merge(cid, 1, Integer::sum);
                }
            } else if ("STAFF_MANAGER".equals(atype)) {
                staffIdByCruise.putIfAbsent(cid, uid);
                staffNameByCruise.putIfAbsent(cid, uname);
            }
        }

        // 2. Ship inspection status
        Map<UUID, String> inspByCruise = new HashMap<>();
        for (var r : store.jdbc.queryForList(
                "SELECT cruise_id, status FROM casms_core.ship_inspection WHERE cruise_id IN (" + inClause + ")",
                cidParams)) {
            inspByCruise.put(uuid(r, "cruise_id"), string(r, "status"));
        }

        // 3. Open offline reviews
        Map<UUID, Integer> reviewsByCruise = new HashMap<>();
        for (var r : store.jdbc.queryForList("""
                SELECT cruise_id, count(*)::int AS cnt
                FROM casms_core.offline_event_inbox
                WHERE cruise_id IN (""" + inClause + ") AND status = 'NEEDS_REVIEW' GROUP BY cruise_id", cidParams)) {
            reviewsByCruise.put(uuid(r, "cruise_id"), intVal(r, "cnt"));
        }

        // 4. Cabin types total vs priced + total cabin capacity + min available cabin occupancy
        Map<UUID, Integer> cabinTypesTotalMap = new HashMap<>();
        Map<UUID, Integer> cabinTypesPricedMap = new HashMap<>();
        Map<UUID, Integer> totalCabinCapMap = new HashMap<>();
        Map<UUID, Integer> minAvailOccMap = new HashMap<>();
        for (var r : store.jdbc.queryForList("""
                SELECT cc.cruise_id,
                       count(DISTINCT cc.cabin_type_id)::int AS total_types,
                       count(DISTINCT CASE WHEN cp.room_price_vnd > 0 THEN cc.cabin_type_id END)::int AS priced_types,
                       coalesce(sum(cc.max_occupancy), 0)::int AS total_cabin_cap,
                       min(CASE WHEN NOT EXISTS (
                           SELECT 1 FROM casms_core.booking_room br
                           WHERE br.cruise_cabin_id = cc.id AND br.allocation_status IN ('HELD','CONFIRMED')
                       ) THEN cc.min_occupancy END) AS min_avail_occ
                FROM casms_core.cruise_cabin cc
                LEFT JOIN casms_core.cruise_cabin_price cp
                       ON cp.cruise_id = cc.cruise_id AND cp.cabin_type_id = cc.cabin_type_id
                WHERE cc.cruise_id IN (""" + inClause + ") GROUP BY cc.cruise_id", cidParams)) {
            UUID cid = uuid(r, "cruise_id");
            cabinTypesTotalMap.put(cid, intVal(r, "total_types"));
            cabinTypesPricedMap.put(cid, intVal(r, "priced_types"));
            totalCabinCapMap.put(cid, intVal(r, "total_cabin_cap"));
            if (r.get("min_avail_occ") != null) {
                minAvailOccMap.put(cid, intVal(r, "min_avail_occ"));
            }
        }

        // 5. Teams count + ports count + active passengers
        Map<UUID, Integer> teamRolesMap = new HashMap<>();
        for (var r : store.jdbc.queryForList(
                "SELECT cruise_id, count(DISTINCT team_role)::int AS cnt FROM casms_core.cruise_team WHERE cruise_id IN ("
                + inClause + ") GROUP BY cruise_id", cidParams)) {
            teamRolesMap.put(uuid(r, "cruise_id"), intVal(r, "cnt"));
        }

        Map<UUID, Integer> portsMap = new HashMap<>();
        for (var r : store.jdbc.queryForList(
                "SELECT cruise_id, count(*)::int AS cnt FROM casms_core.cruise_port WHERE cruise_id IN ("
                + inClause + ") GROUP BY cruise_id", cidParams)) {
            portsMap.put(uuid(r, "cruise_id"), intVal(r, "cnt"));
        }

        Map<UUID, Integer> activePaxMap = new HashMap<>();
        for (var r : store.jdbc.queryForList("""
                SELECT cruise_id, coalesce(sum(passenger_count), 0)::int AS pax
                FROM casms_core.booking
                WHERE cruise_id IN (""" + inClause + ") AND booking_status IN ('PENDING_PAYMENT','CONFIRMED') GROUP BY cruise_id",
                cidParams)) {
            activePaxMap.put(uuid(r, "cruise_id"), intVal(r, "pax"));
        }

        // 6. Latest review decision per cruise
        Map<UUID, String> latestDecMap = new HashMap<>();
        Map<UUID, Instant> latestAtMap = new HashMap<>();
        for (var r : store.jdbc.queryForList("""
                SELECT DISTINCT ON (cruise_id) cruise_id, decision, created_at
                FROM casms_core.cruise_review_event
                WHERE cruise_id IN (""" + inClause + ") ORDER BY cruise_id, created_at DESC, id DESC", cidParams)) {
            UUID cid = uuid(r, "cruise_id");
            latestDecMap.put(cid, string(r, "decision"));
            latestAtMap.put(cid, instant(r, "created_at"));
        }

        // 7. Active service packages + shared-offering remaining capacity per cruise (for transactionReady parity)
        Map<UUID, List<UUID>> activePackagesByCruise = new HashMap<>();
        for (var r : store.jdbc.queryForList(
                "SELECT id, cruise_id FROM casms_core.service_package WHERE cruise_id IN ("
                + inClause + ") AND status = 'ACTIVE'", cidParams)) {
            activePackagesByCruise.computeIfAbsent(uuid(r, "cruise_id"), k -> new ArrayList<>()).add(uuid(r, "id"));
        }
        Map<UUID, Integer> pkgMinRemainingCap = new HashMap<>();
        for (var r : store.jdbc.queryForList("""
                SELECT sp.id AS pkg_id,
                       min(co.offering_capacity_limit - coalesce(u.used_pax, 0))::int AS min_rem
                FROM casms_core.service_package sp
                JOIN casms_core.service_package_offering spo ON spo.package_id = sp.id
                JOIN casms_core.cruise_offering co ON co.id = spo.cruise_offering_id
                LEFT JOIN (
                    SELECT b.cruise_id, spo2.cruise_offering_id, sum(b.passenger_count) AS used_pax
                    FROM casms_core.booking b
                    JOIN casms_core.service_package_offering spo2 ON spo2.package_id = b.service_package_id
                    WHERE b.cruise_id IN (""" + inClause + """
                    ) AND b.booking_status IN ('PENDING_PAYMENT','CONFIRMED')
                    GROUP BY b.cruise_id, spo2.cruise_offering_id
                ) u ON u.cruise_id = sp.cruise_id AND u.cruise_offering_id = co.id
                WHERE sp.cruise_id IN (""" + inClause + ") AND sp.status = 'ACTIVE' AND co.offering_capacity_limit IS NOT NULL GROUP BY sp.id",
                doubleCidParams)) {
            pkgMinRemainingCap.put(uuid(r, "pkg_id"), intVal(r, "min_rem"));
        }

        boolean payInfra = bookingPaymentService.isPaymentInfrastructureReady();
        Instant now = clock.now();
        String wantedBlocker = blockerCategory == null || blockerCategory.isBlank()
                ? null : blockerCategory.trim().toUpperCase(Locale.ROOT);
        int queue = 0, openSale = 0, inProg = 0, completed = 0, totalReviews = 0;
        int sellableTxReady = 0, openSaleNotTxReady = 0;
        List<OperationsCruiseItem> items = new ArrayList<>();

        for (var r : rows) {
            UUID cid = uuid(r, "id");
            UUID ownerId = ownerIdByCruise.get(cid);
            if (planningOwnerId != null && !planningOwnerId.equals(ownerId)) continue;

            String st = string(r, "status");
            String sc = string(r, "sale_control");
            Instant saleOpenAt = instant(r, "sale_open_at");
            Instant saleCloseAt = instant(r, "sale_close_at");
            String inspStatus = inspByCruise.getOrDefault(cid, "NONE");
            UUID asmId = asmIdByCruise.get(cid);
            UUID staffId = staffIdByCruise.get(cid);
            boolean hasAsm = asmId != null;
            boolean hasStaff = staffId != null;
            int reviews = reviewsByCruise.getOrDefault(cid, 0);

            List<String> bCats = new ArrayList<>();
            if (!hasAsm) bCats.add("ASSIGNMENT");
            int cabinTypesTotal = cabinTypesTotalMap.getOrDefault(cid, 0);
            int cabinTypesPriced = cabinTypesPricedMap.getOrDefault(cid, 0);
            if (cabinTypesTotal == 0 || cabinTypesPriced < cabinTypesTotal) bCats.add("PRICING");
            if (teamRolesMap.getOrDefault(cid, 0) < 2) bCats.add("TEAMS");
            if (portsMap.getOrDefault(cid, 0) == 0) bCats.add("ITINERARY");
            if (!"READY".equals(inspStatus)) bCats.add("INSPECTION");
            if (wantedBlocker != null && !bCats.contains(wantedBlocker)) continue;

            // Compute saleState matching CruisePlanningService.evaluateReadiness()
            String saleState;
            if (!"APPROVED".equals(st)) {
                saleState = "CANCELLED".equals(st) ? "CLOSED" : "NOT_YET_OPEN";
            } else if ("SUSPENDED".equals(sc)) {
                saleState = "SUSPENDED";
            } else if ("CLOSED".equals(sc) || (saleCloseAt != null && now.isAfter(saleCloseAt))) {
                saleState = "CLOSED";
            } else if ("NOT_OPEN".equals(sc) || (saleOpenAt != null && now.isBefore(saleOpenAt))) {
                saleState = "NOT_YET_OPEN";
            } else {
                saleState = "OPEN";
            }

            int cruiseMax = intVal(r, "max_passengers");
            boolean shipActive = "ACTIVE".equals(string(r, "ship_status"));
            int shipOpCap = r.get("ship_operating_capacity") == null ? cruiseMax : intVal(r, "ship_operating_capacity");
            boolean hasActiveShipMgr = !Boolean.FALSE.equals(r.get("has_active_ship_mgr"));
            int validAsmCount = activeValidAsmCountByCruise.getOrDefault(cid, 0);
            int totalCabinCap = totalCabinCapMap.getOrDefault(cid, 0);
            List<UUID> activePkgs = activePackagesByCruise.getOrDefault(cid, List.of());
            boolean hasInspectionScaffold = inspByCruise.containsKey(cid);

            // Parity with CruisePlanningService.evaluateReadiness() for APPROVED cruises
            boolean planningReady = shipActive
                    && cruiseMax <= shipOpCap
                    && hasActiveShipMgr
                    && validAsmCount == 1
                    && totalCabinCap > 0 && cruiseMax <= totalCabinCap
                    && cabinTypesTotal > 0 && cabinTypesPriced >= cabinTypesTotal
                    && teamRolesMap.getOrDefault(cid, 0) >= 2
                    && portsMap.getOrDefault(cid, 0) > 0
                    && !activePkgs.isEmpty()
                    && hasInspectionScaffold;
            boolean sellable = "APPROVED".equals(st) && planningReady && "OPEN".equals(saleState);

            boolean txReady = false;
            String txReason = null;
            if (!"APPROVED".equals(st)) {
                txReason = "CRUISE_NOT_APPROVED";
            } else if (!"OPEN".equals(saleState)) {
                txReason = "SALE_" + saleState;
            } else if (!planningReady) {
                txReason = "APPROVAL_BLOCKERS_PRESENT";
            } else if (!payInfra) {
                txReason = "PAYMENT_INFRASTRUCTURE_UNAVAILABLE";
            } else {
                int remPax = cruiseMax - activePaxMap.getOrDefault(cid, 0);
                Integer minOcc = minAvailOccMap.get(cid);
                if (minOcc == null || remPax < minOcc) {
                    txReason = "NO_AVAILABLE_CABIN_OR_CAPACITY";
                } else {
                    boolean feasiblePkg = false;
                    for (UUID pid : activePkgs) {
                        Integer minRem = pkgMinRemainingCap.get(pid);
                        if (minRem == null || minRem >= minOcc) {
                            feasiblePkg = true;
                            break;
                        }
                    }
                    if (!feasiblePkg) {
                        txReason = "NO_FEASIBLE_SERVICE_PACKAGE";
                    } else {
                        txReady = true;
                    }
                }
            }

            if ("PENDING_APPROVAL".equals(st)) queue++;
            if ("OPEN".equals(saleState)) {
                openSale++;
                if (txReady) sellableTxReady++; else openSaleNotTxReady++;
            }
            if ("IN_PROGRESS".equals(st)) inProg++;
            if ("COMPLETED".equals(st)) completed++;
            totalReviews += reviews;

            items.add(new OperationsCruiseItem(
                    cid, string(r, "code"), st, sc, instant(r, "departure_at"),
                    inspStatus, hasAsm, hasStaff, reviews, string(r, "title"),
                    uuid(r, "ship_id"), string(r, "ship_code"), ownerId, instant(r, "return_at"),
                    bCats.size(), List.copyOf(bCats), latestDecMap.get(cid), latestAtMap.get(cid),
                    string(r, "ship_name"), ownerNameByCruise.get(cid),
                    asmId, asmNameByCruise.get(cid),
                    staffId, staffNameByCruise.get(cid),
                    saleOpenAt, saleCloseAt, saleState, sellable, txReady, txReason));
        }
        return new OperationsDashboardView(
                reportMeta, queue, openSale, inProg, completed, totalReviews, items,
                sellableTxReady, openSaleNotTxReady);
    }

    @Transactional(readOnly = true)
    ShipManagerDashboardView shipManagerDashboard(CorePrincipal actor) {
        store.authorize(actor, SHIP_MANAGER);
        var ships = store.jdbc.queryForList("""
                SELECT s.id, s.code, s.name, s.status, s.model_version_id, s.operating_capacity,
                       EXISTS (SELECT 1 FROM casms_core.ship_model_version_asset va
                               WHERE va.model_version_id = s.model_version_id) AS binary_asset_available
                FROM casms_core.ship s
                WHERE casms_core.manages_ship(?, s.id)
                ORDER BY s.name
                """, actor.id());
        int totalCabins = 0, totalPos = 0, totalPendingInsp = 0;
        List<ShipManagerShipItem> items = new ArrayList<>();
        for (var s : ships) {
            UUID sid = uuid(s, "id");
            String shipStatus = string(s, "status");
            boolean binaryAsset = Boolean.TRUE.equals(s.get("binary_asset_available"));
            int cabs = countInt("""
                    SELECT count(*) FROM casms_core.ship_cabin sc
                    JOIN casms_core.ship s ON s.id = sc.ship_id AND s.model_version_id = sc.model_version_id
                    WHERE sc.ship_id = ? AND sc.status = 'ACTIVE'
                    """, sid);
            int inactiveCabs = countInt("""
                    SELECT count(*) FROM casms_core.ship_cabin sc
                    JOIN casms_core.ship s ON s.id = sc.ship_id AND s.model_version_id = sc.model_version_id
                    WHERE sc.ship_id = ? AND sc.status <> 'ACTIVE'
                    """, sid);
            Map<String, Integer> cabinByType = new LinkedHashMap<>();
            for (var r : store.jdbc.queryForList("""
                    SELECT ct.code, count(*) AS cnt
                    FROM casms_core.ship_cabin sc
                    JOIN casms_core.ship s ON s.id = sc.ship_id AND s.model_version_id = sc.model_version_id
                    JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                    WHERE sc.ship_id = ?
                    GROUP BY ct.code ORDER BY ct.code
                    """, sid)) {
                cabinByType.put(string(r, "code"), ((Number) r.get("cnt")).intValue());
            }
            int activeAreas = countInt("""
                    SELECT count(*) FROM casms_core.ship_area sa
                    JOIN casms_core.ship s ON s.id = sa.ship_id AND s.model_version_id = sa.model_version_id
                    WHERE sa.ship_id = ? AND sa.status = 'ACTIVE'
                    """, sid);
            int inactiveAreas = countInt("""
                    SELECT count(*) FROM casms_core.ship_area sa
                    JOIN casms_core.ship s ON s.id = sa.ship_id AND s.model_version_id = sa.model_version_id
                    WHERE sa.ship_id = ? AND sa.status <> 'ACTIVE'
                    """, sid);
            int pos = countInt("SELECT count(*) FROM casms_core.pos_device WHERE ship_id = ? AND status = 'ACTIVE'", sid);
            int inactivePos = countInt("SELECT count(*) FROM casms_core.pos_device WHERE ship_id = ? AND status = 'INACTIVE'", sid);
            int retiredPos = countInt("SELECT count(*) FROM casms_core.pos_device WHERE ship_id = ? AND status = 'RETIRED'", sid);
            int pInsp = countInt("""
                    SELECT count(*) FROM casms_core.ship_inspection si
                    JOIN casms_core.cruise c ON c.id = si.cruise_id
                    WHERE si.ship_id = ? AND si.status <> 'READY'
                      AND c.status NOT IN ('CANCELLED', 'COMPLETED')
                    """, sid);
            int upcomingCruises = countInt("""
                    SELECT count(*) FROM casms_core.cruise
                    WHERE ship_id = ? AND status IN ('DRAFT','PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                    """, sid);
            int schedMaint = countInt("""
                    SELECT count(*) FROM casms_core.fleet_maintenance_block
                    WHERE ship_id = ? AND status = 'SCHEDULED' AND ends_at > ?
                    """, sid, Timestamp.from(clock.now()));
            List<String> resourceBlockers = new ArrayList<>();
            if (!"ACTIVE".equals(shipStatus)) resourceBlockers.add("SHIP_NOT_ACTIVE:" + shipStatus);
            if (!binaryAsset) resourceBlockers.add("BINARY_3D_ASSET_MISSING");
            if (cabs == 0) resourceBlockers.add("NO_ACTIVE_CABINS");
            if (pInsp > 0) resourceBlockers.add("PENDING_INSPECTIONS:" + pInsp);
            if (schedMaint > 0) resourceBlockers.add("SCHEDULED_MAINTENANCE:" + schedMaint);

            totalCabins += cabs;
            totalPos += pos;
            totalPendingInsp += pInsp;
            items.add(new ShipManagerShipItem(sid, string(s, "code"), string(s, "name"), shipStatus,
                    cabs, pos, pInsp, uuid(s, "model_version_id"), ((Number) s.get("operating_capacity")).intValue(), binaryAsset,
                    inactiveCabs, cabinByType, activeAreas, inactiveAreas, inactivePos, retiredPos,
                    upcomingCruises, schedMaint, List.copyOf(resourceBlockers)));
        }
        return new ShipManagerDashboardView(
                meta("AS_OF", null, null, "COMPLETE", "ASSIGNED_SHIPS_ONLY"),
                items.size(), totalCabins, totalPos, totalPendingInsp, items);
    }

    @Transactional(readOnly = true)
    StaffManagerDashboardView staffManagerDashboard(CorePrincipal actor) {
        store.authorize(actor, STAFF_MANAGER);
        var cruises = store.jdbc.queryForList("""
                SELECT c.id, c.code, c.title, c.status
                FROM casms_core.cruise c
                JOIN casms_core.cruise_manager cm ON cm.cruise_id = c.id
                WHERE cm.manager_user_id = ? AND cm.assignment_type = 'STAFF_MANAGER' AND cm.active = true
                ORDER BY c.departure_at DESC
                """, actor.id());
        int totConf = 0, totIn = 0, totRev = 0;
        List<StaffManagerCruiseItem> items = new ArrayList<>();
        for (var c : cruises) {
            UUID cid = uuid(c, "id");
            int conf = countInt("SELECT coalesce(sum(passenger_count), 0) FROM casms_core.booking WHERE cruise_id = ? AND booking_status = 'CONFIRMED'", cid);
            int checkedIn = countInt("""
                    SELECT count(*) FROM casms_core.booking_passenger bp
                    JOIN casms_core.booking b ON b.id = bp.booking_id
                    WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND bp.checkin_status = 'CHECKED_IN'
                    """, cid);
            int usage = countInt("SELECT count(*) FROM casms_core.service_usage_event WHERE cruise_id = ? AND reversed = false", cid);
            int att = countInt("SELECT count(*) FROM casms_core.activity_attendance WHERE cruise_id = ? AND attendance_status = 'ATTENDED'", cid);
            int rev = countInt("SELECT count(*) FROM casms_core.offline_event_inbox WHERE cruise_id = ? AND status = 'NEEDS_REVIEW'", cid);
            totConf += conf;
            totIn += checkedIn;
            totRev += rev;
            items.add(new StaffManagerCruiseItem(cid, string(c, "code"), string(c, "title"), string(c, "status"),
                    conf, checkedIn, Math.max(0, conf - checkedIn), usage, att, rev));
        }
        return new StaffManagerDashboardView(
                meta("AS_OF", null, null, "COMPLETE", "ASSIGNED_CRUISES_ONBOARD_OPS_ONLY"),
                items.size(), totConf, totIn, totRev, items);
    }

    @Transactional(readOnly = true)
    AdminDashboardView adminDashboard(CorePrincipal actor) {
        store.authorize(actor, ADMIN);
        long total = countLong("SELECT count(*) FROM casms_core.app_user");
        Map<String, Long> byRole = new LinkedHashMap<>();
        for (HumanRole r : HumanRole.values()) byRole.put(r.name(), 0L);
        for (var row : store.jdbc.queryForList("SELECT role, count(*) AS cnt FROM casms_core.app_user GROUP BY role")) {
            byRole.put(string(row, "role"), longVal(row, "cnt"));
        }
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (var row : store.jdbc.queryForList("SELECT status, count(*) AS cnt FROM casms_core.app_user GROUP BY status")) {
            byStatus.put(string(row, "status"), longVal(row, "cnt"));
        }
        long activeCruiseAssign = countLong("""
                SELECT count(*) FROM casms_core.cruise_manager cm
                JOIN casms_core.cruise c ON c.id = cm.cruise_id
                WHERE cm.active = true AND c.status NOT IN ('COMPLETED', 'CANCELLED')
                """);
        long activeShipAssign = countLong("SELECT count(*) FROM casms_core.ship_manager_assignment WHERE assignment_status = 'ACTIVE'");
        return new AdminDashboardView(
                meta("AS_OF", null, null, "COMPLETE", "IAM_AND_SYSTEM_ADMIN_ONLY_NO_SECRETS"),
                total, byRole, byStatus, activeCruiseAssign, activeShipAssign, "AUTH_VERSION_TRACKED_NO_LOGIN_HISTORY_TABLE");
    }

    @Transactional(readOnly = true)
    PassengerWorkspaceView passengerWorkspace(CorePrincipal actor) {
        return passengerWorkspace(actor, null, null);
    }

    @Transactional(readOnly = true)
    PassengerWorkspaceView passengerWorkspace(CorePrincipal actor, String bookingStatus, String cruisePhase) {
        store.authorize(actor, PASSENGER);
        String normBStatus = (bookingStatus == null || bookingStatus.isBlank()) ? null : bookingStatus.trim().toUpperCase(Locale.ROOT);
        if (normBStatus != null && !Set.of("PENDING_PAYMENT", "CONFIRMED", "CANCELLED", "EXPIRED").contains(normBStatus)) {
            throw error(BAD_REQUEST);
        }
        String normPhase = (cruisePhase == null || cruisePhase.isBlank()) ? null : cruisePhase.trim().toUpperCase(Locale.ROOT);
        if (normPhase != null && !Set.of("UPCOMING", "COMPLETED").contains(normPhase)) {
            throw error(BAD_REQUEST);
        }
        Timestamp nowTs = Timestamp.from(clock.now());
        StringBuilder sql = new StringBuilder("""
                SELECT b.id, b.booking_code, b.cruise_id, c.code AS cruise_code, c.title AS cruise_title,
                       c.status AS cruise_status, c.departure_at, c.return_at,
                       CASE WHEN b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ?
                            THEN 'EXPIRED' ELSE b.booking_status END AS effective_booking_status,
                       b.payment_status, b.passenger_count, b.total_amount_vnd,
                       b.hold_expires_at, bps.package_name_snapshot
                FROM casms_core.booking b
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                JOIN casms_core.booking_package_snapshot bps ON bps.booking_id = b.id
                WHERE b.booker_user_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(nowTs);
        params.add(actor.id());
        if (normBStatus != null) {
            sql.append(" AND (CASE WHEN b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ? THEN 'EXPIRED' ELSE b.booking_status END) = ?");
            params.add(nowTs);
            params.add(normBStatus);
        }
        if ("UPCOMING".equals(normPhase)) {
            sql.append(" AND c.status IN ('APPROVED','IN_PROGRESS')");
        } else if ("COMPLETED".equals(normPhase)) {
            sql.append(" AND c.status = 'COMPLETED'");
        }
        sql.append(" ORDER BY c.departure_at DESC, b.created_at DESC");

        var rows = store.jdbc.queryForList(sql.toString(), params.toArray());
        int upcoming = 0, completed = 0;
        List<PassengerBookingSummary> items = new ArrayList<>();
        for (var r : rows) {
            UUID bid = uuid(r, "id");
            String cst = string(r, "cruise_status");
            if ("COMPLETED".equals(cst)) completed++;
            else if (List.of("APPROVED", "IN_PROGRESS").contains(cst)) upcoming++;
            int ents = countInt("SELECT count(*) FROM casms_core.passenger_entitlement WHERE booking_id = ? AND status = 'ACTIVE'", bid);
            String bst = string(r, "effective_booking_status");
            String pst = string(r, "payment_status");
            boolean paidBooking = "CONFIRMED".equals(bst) && "PAID".equals(pst);
            boolean qrAvail = paidBooking && PassengerQrPolicy.activeVoyage(cst);
            List<String> actions;
            if ("PENDING_PAYMENT".equals(bst)) {
                actions = "UNPAID".equals(pst) ? List.of("PAY", "CANCEL") : List.of();
            } else if (paidBooking) {
                actions = qrAvail ? List.of("VIEW_ENTITLEMENTS", "ISSUE_QR") : List.of("VIEW_ENTITLEMENTS");
            } else {
                actions = List.of();
            }
            items.add(new PassengerBookingSummary(
                    bid, string(r, "booking_code"), uuid(r, "cruise_id"), string(r, "cruise_code"),
                    string(r, "cruise_title"), cst, instant(r, "departure_at"), instant(r, "return_at"),
                    bst, pst, intVal(r, "passenger_count"),
                    longVal(r, "total_amount_vnd"), string(r, "package_name_snapshot"), ents,
                    instant(r, "hold_expires_at"), qrAvail, actions));
        }
        return new PassengerWorkspaceView(
                meta("PLANNED_DEPARTURE", null, null, "COMPLETE", "OWN_BOOKINGS_NO_INTERNAL_FINANCIALS"),
                upcoming, completed, items);
    }

    // ========================================================================
    // Helpers
    // ========================================================================

    private List<SupplierSettlementView> loadSettlementsBatch(List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        String inIds = String.join(", ", Collections.nCopies(ids.size(), "?"));
        Object[] args = ids.toArray();
        Map<UUID, Map<String, Object>> headerById = new HashMap<>();
        for (var r : store.jdbc.queryForList("""
                SELECT ss.*, sup.name AS supplier_name, c.code AS cruise_code
                FROM casms_core.supplier_settlement ss
                LEFT JOIN casms_core.supplier sup ON sup.id = ss.supplier_id
                LEFT JOIN casms_core.cruise c ON c.id = ss.cruise_id
                WHERE ss.id IN (""" + inIds + ")", args)) {
            headerById.put(uuid(r, "id"), r);
        }
        Map<UUID, List<SettlementLineView>> linesBySettlement = new HashMap<>();
        for (var r : store.jdbc.queryForList(
                "SELECT * FROM casms_core.supplier_settlement_line WHERE settlement_id IN (" + inIds + ") ORDER BY created_at, id", args)) {
            linesBySettlement.computeIfAbsent(uuid(r, "settlement_id"), k -> new ArrayList<>())
                    .add(toSettlementLineView(r));
        }
        Map<UUID, List<SettlementPaymentView>> paymentsBySettlement = new HashMap<>();
        for (var r : store.jdbc.queryForList(
                "SELECT * FROM casms_core.supplier_settlement_payment WHERE settlement_id IN (" + inIds + ") ORDER BY payment_date, recorded_at", args)) {
            paymentsBySettlement.computeIfAbsent(uuid(r, "settlement_id"), k -> new ArrayList<>())
                    .add(toSettlementPaymentView(r));
        }
        LocalDate todayVn = clock.now().atZone(VN_ZONE).toLocalDate();
        List<SupplierSettlementView> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            var s = headerById.get(id);
            if (s != null) {
                out.add(buildSettlementView(id, s,
                        linesBySettlement.getOrDefault(id, List.of()),
                        paymentsBySettlement.getOrDefault(id, List.of()),
                        todayVn));
            }
        }
        return out;
    }

    private SupplierSettlementView loadSettlement(UUID id) {
        var s = store.one("""
                SELECT ss.*, sup.name AS supplier_name, c.code AS cruise_code
                FROM casms_core.supplier_settlement ss
                LEFT JOIN casms_core.supplier sup ON sup.id = ss.supplier_id
                LEFT JOIN casms_core.cruise c ON c.id = ss.cruise_id
                WHERE ss.id = ?
                """, id);
        var lines = store.jdbc.queryForList(
                "SELECT * FROM casms_core.supplier_settlement_line WHERE settlement_id = ? ORDER BY created_at, id", id)
                .stream().map(this::toSettlementLineView).toList();
        var payments = store.jdbc.queryForList(
                "SELECT * FROM casms_core.supplier_settlement_payment WHERE settlement_id = ? ORDER BY payment_date, recorded_at", id)
                .stream().map(this::toSettlementPaymentView).toList();
        LocalDate todayVn = clock.now().atZone(VN_ZONE).toLocalDate();
        return buildSettlementView(id, s, lines, payments, todayVn);
    }

    private SettlementLineView toSettlementLineView(Map<String, Object> r) {
        return new SettlementLineView(
                uuid(r, "id"), string(r, "source_type"), uuid(r, "source_ref_id"), string(r, "description"),
                longVal(r, "gross_vnd"), longVal(r, "commission_vnd"), longVal(r, "payable_vnd"),
                string(r, "adjustment_reason"), uuid(r, "created_by"), instant(r, "created_at"));
    }

    private SettlementPaymentView toSettlementPaymentView(Map<String, Object> r) {
        return new SettlementPaymentView(
                uuid(r, "id"), uuid(r, "client_payment_id"), longVal(r, "amount_vnd"),
                ((Date) r.get("payment_date")).toLocalDate(), string(r, "evidence_ref"),
                string(r, "note"), uuid(r, "recorded_by"), instant(r, "recorded_at"));
    }

    private SupplierSettlementView buildSettlementView(UUID id, Map<String, Object> s,
                                                       List<SettlementLineView> lines,
                                                       List<SettlementPaymentView> payments,
                                                       LocalDate todayVn) {
        long approved = longVal(s, "approved_amount_vnd");
        long paid = payments.stream().mapToLong(SettlementPaymentView::amountVnd).sum();
        long out = Math.max(0L, approved - paid);
        String st = string(s, "status");
        String progress;
        String oblStatus;
        boolean canPay;
        if ("FINALIZED".equals(st) || "PAID".equals(st)) {
            if (approved == 0L) {
                progress = "PAID";
                oblStatus = "ZERO_OBLIGATION";
                canPay = false;
            } else if (paid <= 0L) {
                progress = "UNPAID";
                oblStatus = "FINALIZED_UNPAID";
                canPay = "FINALIZED".equals(st) && out > 0L;
            } else if (paid < approved) {
                progress = "PARTIALLY_PAID";
                oblStatus = "FINALIZED_PARTIALLY_PAID";
                canPay = "FINALIZED".equals(st) && out > 0L;
            } else {
                progress = "PAID";
                oblStatus = "FINALIZED_PAID";
                canPay = false;
            }
        } else {
            progress = "NOT_PAYABLE";
            oblStatus = "READY_FOR_REVIEW".equals(st) ? "SETTLEMENT_READY_FOR_REVIEW" : "SETTLEMENT_DRAFT";
            canPay = false;
        }
        LocalDate dueDate = s.get("due_date") instanceof Date d ? d.toLocalDate() : null;
        DueDateEvaluation dueEval = evaluateDueDate(st, out, dueDate, todayVn);
        return new SupplierSettlementView(
                id, string(s, "settlement_code"), uuid(s, "cruise_id"), uuid(s, "supplier_id"),
                string(s, "settlement_type"), st, progress,
                longVal(s, "gross_amount_vnd"), longVal(s, "commission_amount_vnd"),
                longVal(s, "payable_amount_vnd"), longVal(s, "adjustment_amount_vnd"), approved,
                paid, out, longVal(s, "revision"), uuid(s, "created_by"), instant(s, "created_at"),
                uuid(s, "finalized_by"), instant(s, "finalized_at"), lines, payments,
                string(s, "supplier_name"), string(s, "cruise_code"), oblStatus, canPay,
                dueDate, dueEval.status(), dueEval.isOverdue(), dueEval.overdueDays());
    }

    private void recordCostHistory(UUID costId, UUID cruiseId, String action, Long prevActual, Long newActual,
                                   String prevStatus, String newStatus, String evidenceRef, String note,
                                   UUID actorId, Instant occurredAt) {
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_cost_history(
                    id, cruise_cost_id, cruise_id, action, previous_actual_vnd, new_actual_vnd,
                    previous_status, new_status, evidence_ref, note, actor_user_id, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), costId, cruiseId, action, prevActual, newActual,
                prevStatus, newStatus, evidenceRef, note, actorId, Timestamp.from(occurredAt));
    }

    private CruiseCostVerificationView loadCostVerificationView(UUID costId) {
        return toCostVerificationView(store.one("""
                SELECT cc.*, c.code AS cruise_code, c.title AS cruise_title
                FROM casms_core.cruise_cost cc
                JOIN casms_core.cruise c ON c.id = cc.cruise_id
                WHERE cc.id = ?
                """, costId));
    }

    private CruiseCostVerificationView toCostVerificationView(Map<String, Object> r) {
        return new CruiseCostVerificationView(
                uuid(r, "id"), uuid(r, "cruise_id"), string(r, "cost_group"), string(r, "cost_type"),
                string(r, "description"), longVal(r, "estimated_vnd"), longOrNull(r, "actual_vnd"),
                string(r, "verification_status"), string(r, "evidence_ref"),
                uuid(r, "submitted_by"), instant(r, "submitted_at"),
                uuid(r, "verified_by"), instant(r, "verified_at"),
                string(r, "return_reason"), longVal(r, "revision"),
                string(r, "cruise_code"), string(r, "cruise_title"));
    }

    private ReportMetadata meta(String basis, LocalDate from, LocalDate to, String completeness, String semantics) {
        return new ReportMetadata(basis, from == null ? null : from.toString(), to == null ? null : to.toString(),
                "Asia/Ho_Chi_Minh", "VND", clock.now(), completeness, semantics);
    }

    private static void validateDateRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw error(BAD_REQUEST);
        }
    }

    private static String normalizeDateBasis(String basis, String def, Set<String> allowed) {
        String normalized = (basis == null || basis.isBlank()) ? def : basis.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw error(BAD_REQUEST);
        }
        return normalized;
    }

    private static Timestamp toStartTimestamp(LocalDate d) {
        return d == null ? null : Timestamp.from(d.atStartOfDay(VN_ZONE).toInstant());
    }

    private static Timestamp toEndTimestamp(LocalDate d) {
        // C06-F03: Inclusive calendar end date -> exclusive next-day start in Asia/Ho_Chi_Minh!
        return d == null ? null : Timestamp.from(d.plusDays(1).atStartOfDay(VN_ZONE).toInstant());
    }

    private static BigDecimal ratioPct(int num, int den) {
        if (den == 0) return null;
        return BigDecimal.valueOf(num).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(den), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal ratioAvg(long num, int den) {
        if (den == 0) return null;
        return BigDecimal.valueOf(num).divide(BigDecimal.valueOf(den), 2, RoundingMode.HALF_UP);
    }

    private int countInt(String sql, Object... args) {
        Integer v = store.jdbc.queryForObject(sql, Integer.class, args);
        return v == null ? 0 : v;
    }

    private long countLong(String sql, Object... args) {
        Long v = store.jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0L : v;
    }

    private static String trimOrNull(String v) { return (v == null || v.isBlank()) ? null : v.trim(); }
    private static UUID uuid(Map<String, Object> r, String k) { return (UUID) r.get(k); }
    private static String string(Map<String, Object> r, String k) { return r.get(k) == null ? null : r.get(k).toString(); }
    private static int intVal(Map<String, Object> r, String k) { return ((Number) r.get(k)).intValue(); }
    private static long longVal(Map<String, Object> r, String k) { return ((Number) r.get(k)).longValue(); }
    private static Long longOrNull(Map<String, Object> r, String k) { return r.get(k) == null ? null : ((Number) r.get(k)).longValue(); }
    private static Instant instant(Map<String, Object> r, String k) {
        Object v = r.get(k);
        return v == null ? null : ((Timestamp) v).toInstant();
    }
}
