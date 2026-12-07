package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Single authoritative reader for OPS-approved V3 program sale prices
 * (from CruisePlanReview.snapshot->'programSalePricesV3').
 * Shared by Booking, Package, ServiceRequest, Activity, POS, and Invoice.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ApprovedProgramPriceService {
    private final JdbcTemplate jdbc;

    public record ApprovedProgramPrice(
            String kind,
            UUID resourceId,
            UUID occurrenceId,
            String unitCode,
            String currency,
            BigDecimal amount,
            long approvalRevision) {}

    public record ApprovedMenuPrice(
            UUID selectionId,
            UUID assignmentId,
            UUID menuId,
            String menuCode,
            long menuVersion,
            UUID menuItemId,
            UUID productId,
            String productCode,
            String itemCode,
            String displayName,
            String portionDescription,
            String unitCode,
            UUID supplierId,
            String supplierName,
            UUID offeringId,
            UUID scheduleId,
            UUID serviceId,
            UUID areaId,
            UUID terminalId,
            String currency,
            BigDecimal unitCostVnd,
            BigDecimal saleAmountVnd,
            String taxCode,
            boolean taxIncluded,
            Integer stockLimit,
            long selectionRevision,
            long approvalRevision,
            String costComponent) {}

    public List<ApprovedMenuPrice> listApprovedMenuPrices(UUID cruiseId) {
        if (cruiseId == null) return List.of();
        return jdbc.query("""
                SELECT
                    NULLIF(elem->>'selection_id','')::uuid,
                    NULLIF(elem->>'assignment_id','')::uuid,
                    NULLIF(elem->>'menu_id','')::uuid,
                    elem->>'menu_code',
                    COALESCE((elem->>'menu_version')::bigint, 1),
                    NULLIF(elem->>'menu_item_id','')::uuid,
                    NULLIF(elem->>'product_id','')::uuid,
                    elem->>'product_code',
                    elem->>'item_code',
                    elem->>'display_name',
                    elem->>'portion_description',
                    COALESCE(NULLIF(btrim(elem->>'unit_code'),''), 'ITEM'),
                    NULLIF(elem->>'supplier_id','')::uuid,
                    elem->>'supplier_name',
                    NULLIF(elem->>'offering_id','')::uuid,
                    NULLIF(elem->>'schedule_id','')::uuid,
                    NULLIF(elem->>'service_id','')::uuid,
                    NULLIF(elem->>'area_id','')::uuid,
                    NULLIF(elem->>'terminal_id','')::uuid,
                    upper(btrim(COALESCE(elem->>'currency','VND'))),
                    (elem->>'unit_cost_vnd')::numeric,
                    (elem->>'sale_amount_vnd')::numeric,
                    NULLIF(btrim(elem->>'tax_code'),''),
                    COALESCE((elem->>'tax_included')::boolean, false),
                    NULLIF(elem->>'stock_limit','')::int,
                    COALESCE((elem->>'revision')::bigint, 1),
                    r.revision,
                    elem->>'cost_component'
                FROM "CruisePlanReview" r
                CROSS JOIN LATERAL jsonb_array_elements(
                    CASE WHEN jsonb_typeof(r.snapshot->'menuPricesV3')='array'
                         THEN r.snapshot->'menuPricesV3' ELSE '[]'::jsonb END
                ) AS elem
                WHERE r.cruise_id=? AND r.status='APPROVED'
                  AND NULLIF(elem->>'selection_id','') IS NOT NULL
                  AND NULLIF(elem->>'sale_amount_vnd','') IS NOT NULL
                """, (rs, i) -> new ApprovedMenuPrice(
                rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getString(4), rs.getLong(5),
                rs.getObject(6, UUID.class), rs.getObject(7, UUID.class),
                rs.getString(8), rs.getString(9), rs.getString(10),
                rs.getString(11), rs.getString(12), rs.getObject(13, UUID.class),
                rs.getString(14), rs.getObject(15, UUID.class), rs.getObject(16, UUID.class),
                rs.getObject(17, UUID.class), rs.getObject(18, UUID.class), rs.getObject(19, UUID.class),
                rs.getString(20), rs.getBigDecimal(21), rs.getBigDecimal(22),
                rs.getString(23), rs.getBoolean(24), rs.getObject(25, Integer.class),
                rs.getLong(26), rs.getLong(27), rs.getString(28)
        ), cruiseId);
    }

    public Optional<ApprovedMenuPrice> findApprovedMenuPrice(UUID cruiseId, UUID selectionId) {
        if (cruiseId == null || selectionId == null) return Optional.empty();
        return listApprovedMenuPrices(cruiseId).stream()
                .filter(p -> selectionId.equals(p.selectionId()))
                .findFirst();
    }

    public boolean hasApprovedV3ProgramPrices(UUID cruiseId) {
        if (cruiseId == null) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruisePlanReview"
                    WHERE cruise_id=? AND status='APPROVED'
                      AND jsonb_typeof(snapshot->'programSalePricesV3')='array'
                )
                """, Boolean.class, cruiseId));
    }

    public List<ApprovedProgramPrice> listApprovedPrices(UUID cruiseId) {
        if (cruiseId == null) return List.of();
        return jdbc.query("""
                SELECT
                    elem->>'kind' AS kind,
                    NULLIF(elem->>'service_id', '')::uuid AS service_id,
                    NULLIF(elem->>'occurrence_id', '')::uuid AS occurrence_id,
                    COALESCE(NULLIF(btrim(elem->>'unit_code'), ''), 'UNIT') AS unit_code,
                    upper(btrim(elem->>'currency')) AS currency,
                    (elem->>'amount')::numeric AS amount,
                    r.revision
                FROM "CruisePlanReview" r
                CROSS JOIN LATERAL jsonb_array_elements(
                    CASE WHEN jsonb_typeof(r.snapshot->'programSalePricesV3')='array'
                         THEN r.snapshot->'programSalePricesV3' ELSE '[]'::jsonb END
                ) AS elem
                WHERE r.cruise_id=? AND r.status='APPROVED'
                  AND NULLIF(elem->>'occurrence_id', '') IS NOT NULL
                  AND NULLIF(elem->>'amount', '') IS NOT NULL
                  AND NULLIF(btrim(elem->>'currency'), '') IS NOT NULL
                """, (rs, i) -> {
            String kind = rs.getString(1);
            UUID serviceId = rs.getObject(2, UUID.class);
            UUID occId = rs.getObject(3, UUID.class);
            UUID resourceId = serviceId != null ? serviceId : occId;
            return new ApprovedProgramPrice(
                    kind,
                    resourceId,
                    occId,
                    rs.getString(4),
                    rs.getString(5),
                    rs.getBigDecimal(6),
                    rs.getLong(7));
        }, cruiseId);
    }

    public Optional<ApprovedProgramPrice> findByOccurrence(UUID cruiseId, String kind, UUID occurrenceId) {
        if (cruiseId == null || kind == null || occurrenceId == null) return Optional.empty();
        String normKind = kind.trim().toUpperCase(Locale.ROOT);
        return listApprovedPrices(cruiseId).stream()
                .filter(p -> normKind.equals(p.kind()) && occurrenceId.equals(p.occurrenceId()))
                .findFirst();
    }

    /**
     * Resolves the approved sale price for a ServiceSchedule (either a top-level program schedule
     * or a generated fixed reservation slot with operational_window_id != null).
     * Throws 409 PROGRAM_PRICE_AMBIGUOUS if multiple approved sources match with different price/unit/currency.
     */
    public Optional<ApprovedProgramPrice> resolveServiceSchedulePrice(UUID cruiseId, UUID scheduleId) {
        if (cruiseId == null || scheduleId == null) return Optional.empty();
        var direct = findByOccurrence(cruiseId, "SERVICE", scheduleId);
        if (direct.isPresent()) return direct;

        var slotRows = jdbc.queryForList("""
                SELECT service_id, operational_window_id, source_schedule_id, starts_at, ends_at
                FROM "ServiceSchedule"
                WHERE service_schedule_id=? AND cruise_id=? AND status<>'CANCELLED'
                """, scheduleId, cruiseId);
        if (slotRows.isEmpty()) return Optional.empty();
        var slot = slotRows.getFirst();
        UUID sourceScheduleId = (UUID) slot.get("source_schedule_id");
        if (sourceScheduleId != null) {
            return findByOccurrence(cruiseId, "SERVICE", sourceScheduleId);
        }
        UUID serviceId = (UUID) slot.get("service_id");
        Instant startsAt = ItineraryProgramPolicy.instant(slot.get("starts_at"));
        Instant endsAt = ItineraryProgramPolicy.instant(slot.get("ends_at"));

        // Match approved parent SERVICE schedules for same service covering the slot interval
        List<UUID> coveringParents = jdbc.queryForList("""
                SELECT w.service_schedule_id
                FROM "ServiceSchedule" w
                WHERE w.cruise_id=? AND w.service_id=? AND w.status<>'CANCELLED'
                  AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                  AND (?::timestamptz IS NULL OR w.starts_at <= ?::timestamptz)
                  AND (?::timestamptz IS NULL OR w.ends_at >= ?::timestamptz)
                """, UUID.class, cruiseId, serviceId,
                startsAt == null ? null : java.sql.Timestamp.from(startsAt),
                startsAt == null ? null : java.sql.Timestamp.from(startsAt),
                endsAt == null ? null : java.sql.Timestamp.from(endsAt),
                endsAt == null ? null : java.sql.Timestamp.from(endsAt));

        var allServicePrices = listApprovedPrices(cruiseId).stream()
                .filter(p -> "SERVICE".equals(p.kind()))
                .toList();

        List<ApprovedProgramPrice> matched = coveringParents.isEmpty()
                ? allServicePrices.stream().filter(p -> serviceId.equals(p.resourceId())).toList()
                : allServicePrices.stream().filter(p -> coveringParents.contains(p.occurrenceId())).toList();

        if (matched.isEmpty()) {
            // Fallback match by service_id on approved program schedules in DB if snapshot lacked service_id
            List<UUID> allParents = jdbc.queryForList("""
                    SELECT w.service_schedule_id FROM "ServiceSchedule" w
                    WHERE w.cruise_id=? AND w.service_id=? AND w.status<>'CANCELLED'
                      AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                    """, UUID.class, cruiseId, serviceId);
            matched = allServicePrices.stream().filter(p -> allParents.contains(p.occurrenceId())).toList();
        }
        return requireSingleUnambiguousPrice(matched);
    }

    /**
     * Resolves an approved price for POS when only (cruiseId, serviceId) is provided without scheduleId.
     * Succeeds ONLY if the service has a single unambiguous approved price on the cruise.
     */
    public Optional<ApprovedProgramPrice> resolveSingleServicePrice(UUID cruiseId, UUID serviceId) {
        if (cruiseId == null || serviceId == null) return Optional.empty();
        List<UUID> parentSchedules = jdbc.queryForList("""
                SELECT w.service_schedule_id FROM "ServiceSchedule" w
                WHERE w.cruise_id=? AND w.service_id=? AND w.status<>'CANCELLED'
                  AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                """, UUID.class, cruiseId, serviceId);
        var matched = listApprovedPrices(cruiseId).stream()
                .filter(p -> "SERVICE".equals(p.kind())
                        && (serviceId.equals(p.resourceId()) || parentSchedules.contains(p.occurrenceId())))
                .toList();
        return requireSingleUnambiguousPrice(matched);
    }

    private Optional<ApprovedProgramPrice> requireSingleUnambiguousPrice(List<ApprovedProgramPrice> matched) {
        if (matched.isEmpty()) return Optional.empty();
        ApprovedProgramPrice first = matched.getFirst();
        boolean conflict = matched.stream().anyMatch(other ->
                first.amount().compareTo(other.amount()) != 0
                        || !Objects.equals(first.currency(), other.currency())
                        || !Objects.equals(first.unitCode(), other.unitCode()));
        if (conflict) {
            throw new BusinessException(HttpStatus.CONFLICT, "PROGRAM_PRICE_AMBIGUOUS",
                    "Dịch vụ có nhiều nguồn giá bán đã duyệt khác nhau trên chuyến. Vui lòng chọn lịch cụ thể.");
        }
        return Optional.of(first);
    }
}
