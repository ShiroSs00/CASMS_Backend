package com.casms.cruisepackage.service;

import com.casms.common.exception.BusinessException;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.ItineraryProgramPolicy;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * FLOW-01 (OQ-01, OQ-02, PKG-BR-02..05, G02):
 * Computes RequiredServices (INCLUDED + LIMITED_INCLUDED union across departure package offers),
 * OptionalServices (OPTIONAL, non-blocking), MissingServices vs CruisePlannedService (scheduled + walk-in),
 * and executes idempotent PARTIAL SUCCESS batch supplementation.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PackageCoverageService {
    private final JdbcTemplate jdbc;
    private final ObjectProvider<CruiseWorkHandoffService> handoffs;

    public enum SupplementMode { SELECTED, ALL_ELIGIBLE }

    public record CoverageSummary(
            int requiredCount,
            int plannedCount,
            int missingCount,
            int optionalCount,
            int invalidCount) {}

    public record CoverageItem(
            UUID serviceId,
            String serviceName,
            String serviceType,
            boolean requiresSchedule,
            String serviceStatus,
            String group,
            String status,
            List<UUID> sourceTemplateVersionIds,
            List<String> sourceTemplateNames) {}

    public record CoverageView(
            UUID cruiseId,
            long revision,
            CoverageSummary summary,
            List<CoverageItem> requiredItems,
            List<CoverageItem> optionalItems) {}

    public record SupplementRequest(
            @NotNull @PositiveOrZero Long expectedRevision,
            @NotNull SupplementMode mode,
            List<@NotNull UUID> serviceIds) {}

    public record RowError(UUID serviceId, String code, String message) {}

    public record SupplementResult(
            CoverageView coverage,
            List<UUID> addedServiceIds,
            List<UUID> skippedServiceIds,
            List<RowError> rowErrors) {}

    private static final class ServiceAccumulator {
        final UUID serviceId;
        final String serviceName;
        final String serviceType;
        final boolean requiresSchedule;
        final String serviceStatus;
        boolean required;
        final LinkedHashSet<UUID> templateVersionIds = new LinkedHashSet<>();
        final LinkedHashSet<String> templateNames = new LinkedHashSet<>();

        ServiceAccumulator(UUID serviceId, String serviceName, String serviceType,
                           boolean requiresSchedule, String serviceStatus) {
            this.serviceId = serviceId;
            this.serviceName = serviceName;
            this.serviceType = serviceType;
            this.requiresSchedule = requiresSchedule;
            this.serviceStatus = serviceStatus;
        }
    }

    public CoverageView coverage(UUID cruiseId) {
        requireCruiseExists(cruiseId);
        long rev = currentRevision(cruiseId);
        Map<UUID, ServiceAccumulator> byService = new LinkedHashMap<>();
        jdbc.query("""
                SELECT b.service_id, s.service_name, s.service_type, s.requires_schedule, s.status,
                       b.inclusion, i.template_version_id, v.name AS template_name
                FROM "DepartureFarePackage" i
                JOIN "FarePackageTemplateVersion" v ON v.template_version_id = i.template_version_id
                JOIN "FarePackageBenefit" b ON b.template_version_id = i.template_version_id
                JOIN "Service" s ON s.service_id = b.service_id
                WHERE i.cruise_id = ? AND i.status <> 'RETIRED'
                  AND b.service_id IS NOT NULL
                  AND b.inclusion <> 'NOT_INCLUDED'
                ORDER BY s.service_name, b.service_id, v.name
                """, rs -> {
            UUID serviceId = rs.getObject("service_id", UUID.class);
            String serviceName = rs.getString("service_name");
            String serviceType = rs.getString("service_type");
            boolean requiresSchedule = rs.getBoolean("requires_schedule");
            String serviceStatus = rs.getString("status");
            String inclusion = rs.getString("inclusion");
            UUID templateVersionId = rs.getObject("template_version_id", UUID.class);
            String templateName = rs.getString("template_name");

            ServiceAccumulator acc = byService.computeIfAbsent(serviceId,
                    id -> new ServiceAccumulator(id, serviceName, serviceType, requiresSchedule, serviceStatus));
            if ("INCLUDED".equals(inclusion) || "LIMITED_INCLUDED".equals(inclusion)) {
                acc.required = true;
            }
            acc.templateVersionIds.add(templateVersionId);
            if (templateName != null && !templateName.isBlank()) {
                acc.templateNames.add(templateName);
            }
        }, cruiseId);

        Set<UUID> plannedIds = new HashSet<>(jdbc.queryForList("""
                SELECT service_id FROM "CruisePlannedService" WHERE cruise_id = ?
                UNION
                SELECT service_id FROM "CruiseAvailablePackageService" WHERE cruise_id = ?
                UNION
                SELECT r.service_id
                FROM "CruiseServiceLocationRequest" r
                JOIN "Cruise" c USING (cruise_id)
                JOIN "Deck" d ON d.deck_id=r.deck_id AND d.ship_id=c.ship_id
                JOIN "Service" s USING (service_id)
                WHERE r.cruise_id = ? AND r.status='PENDING' AND s.status='ACTIVE' AND NOT s.requires_schedule
                UNION
                SELECT DISTINCT w.service_id
                FROM "ServiceSchedule" w
                LEFT JOIN "CruiseStop" stop USING (cruise_stop_id)
                LEFT JOIN "Itinerary" it USING (itinerary_id)
                WHERE (w.cruise_id = ? OR it.cruise_id = ?) AND w.status <> 'CANCELLED'
                """, UUID.class, cruiseId, cruiseId, cruiseId, cruiseId, cruiseId));

        List<CoverageItem> requiredItems = new ArrayList<>();
        List<CoverageItem> optionalItems = new ArrayList<>();
        int plannedCount = 0;
        int missingCount = 0;
        int invalidCount = 0;

        for (ServiceAccumulator acc : byService.values()) {
            String itemStatus;
            if (!"ACTIVE".equals(acc.serviceStatus)) {
                itemStatus = "INVALID";
                if (acc.required) {
                    invalidCount++;
                }
            } else if (plannedIds.contains(acc.serviceId)) {
                itemStatus = "PLANNED";
                if (acc.required) {
                    plannedCount++;
                }
            } else {
                itemStatus = "MISSING";
                if (acc.required) {
                    missingCount++;
                }
            }
            CoverageItem item = new CoverageItem(
                    acc.serviceId,
                    acc.serviceName,
                    acc.serviceType,
                    acc.requiresSchedule,
                    acc.serviceStatus,
                    acc.required ? "REQUIRED" : "OPTIONAL",
                    itemStatus,
                    List.copyOf(acc.templateVersionIds),
                    List.copyOf(acc.templateNames));
            if (acc.required) {
                requiredItems.add(item);
            } else {
                optionalItems.add(item);
            }
        }

        CoverageSummary summary = new CoverageSummary(
                requiredItems.size(),
                plannedCount,
                missingCount,
                optionalItems.size(),
                invalidCount);
        return new CoverageView(cruiseId, rev, summary, List.copyOf(requiredItems), List.copyOf(optionalItems));
    }

    /**
     * PO-AUTH-2026-12-02-FLOW01 (PARTIAL SUCCESS):
     * Persists valid ACTIVE services into CruisePlannedService (UNIQUE(cruise_id, service_id), idempotent)
     * and returns rowErrors[] for invalid or INACTIVE services without rolling back valid rows.
     */
    @Transactional
    public SupplementResult supplement(UUID cruiseId, SupplementRequest input, CasmsPrincipal actor) {
        CruiseWorkHandoffService handoffService = handoffs.getIfAvailable();
        if (handoffService != null && !handoffService.mayConfigurePrograms(cruiseId, actor)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                    "Chưa có quyền bổ sung dịch vụ cho chương trình chuyến này.");
        }
        lockCruiseForNoKeyUpdate(cruiseId);
        long actualRevision = currentRevision(cruiseId);
        if (actualRevision != input.expectedRevision()) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Dữ liệu phủ dịch vụ gói đã thay đổi. Tải lại trước khi bổ sung.",
                    Map.of("currentRevision", actualRevision));
        }

        List<UUID> candidateIds = new ArrayList<>();
        List<RowError> rowErrors = new ArrayList<>();

        CoverageView current = coverage(cruiseId);
        if (input.mode() == SupplementMode.ALL_ELIGIBLE) {
            for (CoverageItem item : current.requiredItems()) {
                if ("MISSING".equals(item.status())) {
                    candidateIds.add(item.serviceId());
                } else if ("INVALID".equals(item.status())) {
                    rowErrors.add(new RowError(
                            item.serviceId(),
                            "SERVICE_INACTIVE_OR_INVALID",
                            "Dịch vụ đã ngừng hoạt động hoặc không hợp lệ: " + item.serviceName()));
                }
            }
        } else {
            if (input.serviceIds() == null || input.serviceIds().isEmpty()) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SUPPLEMENT_SERVICES_REQUIRED",
                        "Chọn ít nhất một dịch vụ cần bổ sung.");
            }
            candidateIds.addAll(new LinkedHashSet<>(input.serviceIds()));
        }

        Map<UUID, String> serviceStatuses = new HashMap<>();
        if (!candidateIds.isEmpty()) {
            String placeholders = String.join(",", candidateIds.stream().map(id -> "?").toList());
            jdbc.query("SELECT service_id, status FROM \"Service\" WHERE service_id IN (" + placeholders + ")",
                    rs -> {
                        serviceStatuses.put(rs.getObject("service_id", UUID.class), rs.getString("status"));
                    },
                    candidateIds.toArray());
        }

        List<UUID> addedServiceIds = new ArrayList<>();
        List<UUID> skippedServiceIds = new ArrayList<>();

        Set<UUID> coveredIds = new HashSet<>();
        Set<UUID> plannedIds = new HashSet<>();
        java.util.stream.Stream.concat(current.requiredItems().stream(), current.optionalItems().stream())
                .forEach(item -> {
                    coveredIds.add(item.serviceId());
                    if ("PLANNED".equals(item.status())) plannedIds.add(item.serviceId());
                });
        for (UUID serviceId : candidateIds) {
            if (!coveredIds.contains(serviceId)) {
                rowErrors.add(new RowError(serviceId, "SERVICE_NOT_IN_APPLIED_PACKAGE",
                        "Dịch vụ không thuộc gói đã gắn vào chuyến."));
                continue;
            }
            if (plannedIds.contains(serviceId)) {
                skippedServiceIds.add(serviceId);
                continue;
            }
            String status = serviceStatuses.get(serviceId);
            if (!"ACTIVE".equals(status)) {
                rowErrors.add(new RowError(
                        serviceId,
                        "SERVICE_INACTIVE_OR_INVALID",
                        status == null
                                ? "Không tìm thấy dịch vụ trong danh mục."
                                : "Dịch vụ không ở trạng thái hoạt động (ACTIVE)."));
                continue;
            }
            if (insertPlannedService(cruiseId, serviceId, actor.getUserId())) {
                addedServiceIds.add(serviceId);
            } else {
                skippedServiceIds.add(serviceId);
            }
        }

        if (!addedServiceIds.isEmpty()) {
            bumpPlannedServiceRevision(cruiseId, actor.getUserId());
        }

        return new SupplementResult(
                coverage(cruiseId),
                List.copyOf(addedServiceIds),
                List.copyOf(skippedServiceIds),
                List.copyOf(rowErrors));
    }

    @Transactional
    void registerProgramSupplements(UUID cruiseId, List<UUID> serviceIds, UUID actorId) {
        boolean changed = false;
        for (var serviceId : serviceIds) {
            if (insertPlannedService(cruiseId, serviceId, actorId)) {
                changed = true;
            }
        }
        if (changed) {
            bumpPlannedServiceRevision(cruiseId, actorId);
        }
    }

    private boolean insertPlannedService(UUID cruiseId, UUID serviceId, UUID actorId) {
        return jdbc.update("""
                INSERT INTO "CruisePlannedService"(cruise_id, service_id, created_by)
                VALUES (?, ?, ?)
                ON CONFLICT (cruise_id, service_id) DO NOTHING
                """, cruiseId, serviceId, actorId) > 0;
    }

    private void bumpPlannedServiceRevision(UUID cruiseId, UUID actorId) {
        jdbc.update("""
                INSERT INTO "CruisePlannedServiceRevision"(cruise_id, revision, changed_by)
                VALUES (?, 1, ?)
                ON CONFLICT (cruise_id) DO UPDATE SET
                    revision = "CruisePlannedServiceRevision".revision + 1,
                    changed_by = excluded.changed_by,
                    changed_at = now()
                """, cruiseId, actorId);
    }

    /** Gate G02 helper: returns blocking issues for any MISSING or INVALID required service (scheduled or walk-in). */
    public List<ItineraryProgramPolicy.Issue> missingIssues(UUID cruiseId) {
        CoverageView view = coverage(cruiseId);
        List<ItineraryProgramPolicy.Issue> issues = new ArrayList<>();
        for (CoverageItem item : view.requiredItems()) {
            if ("MISSING".equals(item.status())) {
                issues.add(new ItineraryProgramPolicy.Issue(
                        "PACKAGE_COVERAGE_INCOMPLETE",
                        "SERVICE_COVERAGE",
                        item.serviceId(),
                        "Thiếu dịch vụ bắt buộc trong gói đã gắn: " + item.serviceName()));
            } else if ("INVALID".equals(item.status())) {
                issues.add(new ItineraryProgramPolicy.Issue(
                        "PACKAGE_COVERAGE_INCOMPLETE",
                        "SERVICE_COVERAGE",
                        item.serviceId(),
                        "Dịch vụ bắt buộc trong gói đã gắn không còn hoạt động: " + item.serviceName()));
            }
        }
        return List.copyOf(issues);
    }

    public long currentRevision(UUID cruiseId) {
        long offerRev = jdbc.queryForObject("""
                SELECT count(*) + coalesce(sum(revision), 0)
                FROM "DepartureFarePackage" WHERE cruise_id = ?
                """, Long.class, cruiseId);
        long plannedRev = jdbc.query(
                "SELECT revision FROM \"CruisePlannedServiceRevision\" WHERE cruise_id = ?",
                (rs, n) -> rs.getLong(1), cruiseId).stream().findFirst().orElse(0L);
        return offerRev + plannedRev;
    }

    private void requireCruiseExists(UUID cruiseId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"Cruise\" WHERE cruise_id = ?)",
                Boolean.class, cruiseId);
        if (!Boolean.TRUE.equals(exists)) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "CRUISE_NOT_FOUND", "Không tìm thấy chuyến khởi hành.");
        }
    }

    private void lockCruiseForNoKeyUpdate(UUID cruiseId) {
        List<UUID> locked = jdbc.queryForList(
                "SELECT cruise_id FROM \"Cruise\" WHERE cruise_id = ? FOR NO KEY UPDATE",
                UUID.class, cruiseId);
        if (locked.isEmpty()) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "CRUISE_NOT_FOUND", "Không tìm thấy chuyến khởi hành.");
        }
    }
}
