package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackageContracts;
import com.casms.cruisepackage.service.CruisePackageService;
import com.casms.ship.enums.CabinType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CruisePlanPackageSelectionService {
    private final JdbcTemplate jdbc;
    private final CruisePackageService packages;
    private final CruiseMainflowService plans;

    public record Choice(@NotNull UUID offerId, @NotNull UUID priceRevisionId) {}
    public record Write(@NotNull @PositiveOrZero Long expectedSelectionRevision,
                        @NotNull List<@NotNull @Valid Choice> selections) {}
    public record View(UUID cruiseId, long selectionRevision, List<Choice> selections,
                       List<CruisePackageService.PlanCandidate> offers) {}

    public record IntentItem(UUID templateId, UUID templateVersionId, String name, List<CabinType> cabinTypes) {}
    public record WriteIntent(@NotNull @PositiveOrZero Long expectedRevision,
                              @NotNull List<@NotNull UUID> templateVersionIds) {}
    public record IntentView(UUID cruiseId, long revision, List<IntentItem> intents,
                             List<CruisePackageContracts.PublishedShipTemplate> eligibleTemplates) {}

    public IntentView readIntents(UUID cruiseId) {
        List<UUID> shipRows = jdbc.query(
                "SELECT ship_id FROM \"Cruise\" WHERE cruise_id = ?",
                (rs, n) -> rs.getObject(1, UUID.class), cruiseId);
        if (shipRows.isEmpty()) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "CRUISE_NOT_FOUND", "Không tìm thấy chuyến khởi hành.");
        }
        UUID shipId = shipRows.getFirst();
        long rev = intentRevision(cruiseId);
        List<CruisePackageContracts.PublishedShipTemplate> eligible = shipId == null
                ? List.of()
                : packages.publishedShipTemplates(shipId);
        List<IntentItem> intents = jdbc.query("""
                SELECT v.template_id, v.template_version_id, v.name,
                       coalesce(array_agg(DISTINCT c.source_cabin_type ORDER BY c.source_cabin_type)
                           FILTER (WHERE c.source_cabin_type IS NOT NULL), ARRAY[]::varchar[]) AS cabin_types
                FROM "CruisePackageIntent" i
                JOIN "FarePackageTemplateVersion" v ON v.template_version_id = i.template_version_id
                LEFT JOIN "CruisePackageVersionCategory" link ON link.template_version_id = v.template_version_id
                LEFT JOIN "CruisePackageLogicalCategory" c ON c.logical_category_id = link.logical_category_id
                WHERE i.cruise_id = ?
                GROUP BY v.template_id, v.template_version_id, v.name
                ORDER BY v.name, v.template_version_id
                """, (rs, n) -> {
            String[] raw = (String[]) rs.getArray("cabin_types").getArray();
            List<CabinType> types = raw == null
                    ? List.of()
                    : Arrays.stream(raw).map(CabinType::valueOf).toList();
            return new IntentItem(
                    rs.getObject("template_id", UUID.class),
                    rs.getObject("template_version_id", UUID.class),
                    rs.getString("name"),
                    types);
        }, cruiseId);
        return new IntentView(cruiseId, rev, intents, eligible);
    }

    @Transactional
    private void rejectLegacyFareOnV3(UUID cruiseId) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version='V3')
                    OR EXISTS(SELECT 1 FROM "CruiseRoomPriceProposal" WHERE cruise_id=?)
                """, Boolean.class, cruiseId, cruiseId))) {
            throw new BusinessException(HttpStatus.GONE, "LEGACY_FARE_PACKAGE_RETIRED_FOR_V3",
                    "Không thể gắn gói fare cũ lên chuyến V3. Sử dụng gói dịch vụ V3 (service-packages).");
        }
    }

    public IntentView saveIntents(UUID cruiseId, WriteIntent input, UUID actor) {
        rejectLegacyFareOnV3(cruiseId);
        plans.assertEditable(cruiseId);
        List<UUID> shipRows = jdbc.query(
                "SELECT ship_id FROM \"Cruise\" WHERE cruise_id = ? FOR NO KEY UPDATE",
                (rs, n) -> rs.getObject(1, UUID.class), cruiseId);
        if (shipRows.isEmpty()) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "CRUISE_NOT_FOUND", "Không tìm thấy chuyến khởi hành.");
        }
        UUID shipId = shipRows.getFirst();
        if (shipId == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FARE_SHIP_REQUIRED",
                    "Chuyến khởi hành cần chọn tàu trước khi lưu gói dự kiến.");
        }
        long currentRev = intentRevision(cruiseId);
        if (currentRev != input.expectedRevision()) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Lựa chọn gói dự kiến đã thay đổi. Tải lại hồ sơ trước khi lưu.",
                    Map.of("currentRevision", currentRev));
        }
        LinkedHashSet<UUID> uniqueIds = new LinkedHashSet<>(input.templateVersionIds());
        for (UUID templateVersionId : uniqueIds) {
            Boolean valid = jdbc.queryForObject("""
                    SELECT EXISTS(
                        SELECT 1 FROM "FarePackageTemplateVersion" v
                        WHERE v.template_version_id = ?
                          AND v.status = 'PUBLISHED'
                          AND v.source_ship_id = ?
                    )
                    """, Boolean.class, templateVersionId, shipId);
            if (!Boolean.TRUE.equals(valid)) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "TEMPLATE_NOT_PUBLISHED",
                        "Chỉ được chọn phiên bản mẫu gói đã phát hành (PUBLISHED) thuộc đúng tàu của chuyến.");
            }
        }
        jdbc.update("""
                INSERT INTO "CruisePackageIntentRevision"(cruise_id, revision, changed_by)
                VALUES (?, 1, ?)
                ON CONFLICT (cruise_id) DO UPDATE SET
                    revision = "CruisePackageIntentRevision".revision + 1,
                    changed_by = excluded.changed_by,
                    changed_at = now()
                """, cruiseId, actor);
        jdbc.update("DELETE FROM \"CruisePackageIntent\" WHERE cruise_id = ?", cruiseId);
        for (UUID templateVersionId : uniqueIds) {
            jdbc.update("""
                    INSERT INTO "CruisePackageIntent"(cruise_id, template_version_id, created_by)
                    VALUES (?, ?, ?)
                    """, cruiseId, templateVersionId, actor);
        }
        return readIntents(cruiseId);
    }

    private long intentRevision(UUID cruiseId) {
        return jdbc.query(
                "SELECT revision FROM \"CruisePackageIntentRevision\" WHERE cruise_id = ?",
                (rs, n) -> rs.getLong(1), cruiseId).stream().findFirst().orElse(0L);
    }

    public View read(UUID cruiseId) {
        requireUnified(cruiseId);
        return new View(cruiseId, revision(cruiseId), selections(cruiseId), packages.planCandidates(cruiseId));
    }

    @Transactional
    public View save(UUID cruiseId, Write input, UUID actor) {
        rejectLegacyFareOnV3(cruiseId);
        plans.assertEditable(cruiseId);
        requireUnified(cruiseId);
        if (revision(cruiseId) != input.expectedSelectionRevision())
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Lựa chọn gói đã thay đổi. Tải lại hồ sơ trước khi lưu.");
        var ids = new HashSet<UUID>();
        for (var choice : input.selections()) {
            if (!ids.add(choice.offerId()) || !packages.validPlanChoice(cruiseId, choice.offerId(), choice.priceRevisionId()))
                throw new BusinessException("FARE_PLAN_SELECTION_INVALID", "Chọn mỗi gói một lần với phiên bản giá đủ điều kiện.");
        }
        jdbc.update("""
                INSERT INTO "CruisePlanPackageSelection"(cruise_id,revision,changed_by)
                VALUES (?,1,?) ON CONFLICT(cruise_id) DO UPDATE SET
                revision="CruisePlanPackageSelection".revision+1,changed_by=excluded.changed_by,changed_at=now()
                """, cruiseId, actor);
        jdbc.update("DELETE FROM \"CruisePlanPackageSelectionItem\" WHERE cruise_id=?", cruiseId);
        for (var choice : input.selections()) {
            jdbc.update("""
                    INSERT INTO "CruisePlanPackageSelectionItem"
                    (cruise_id,offer_id,price_revision_id,template_version_id,offer_revision,commercial_revision)
                    SELECT cruise_id,offer_id,?,template_version_id,revision,commercial_revision
                    FROM "DepartureFarePackage" WHERE cruise_id=? AND offer_id=?
                    """, choice.priceRevisionId(), cruiseId, choice.offerId());
        }
        return read(cruiseId);
    }

    public List<Choice> selections(UUID cruiseId) {
        return jdbc.query("""
                SELECT offer_id,price_revision_id FROM "CruisePlanPackageSelectionItem"
                WHERE cruise_id=? ORDER BY offer_id
                """, (rs,n) -> new Choice(rs.getObject(1,UUID.class), rs.getObject(2,UUID.class)), cruiseId);
    }

    public List<String> blockers(UUID cruiseId) {
        var choices = selections(cruiseId);
        if (choices.isEmpty()) return List.of("FARE_PLAN_SELECTION_REQUIRED");
        if (choices.stream().anyMatch(choice ->
                !packages.validPlanChoice(cruiseId, choice.offerId(), choice.priceRevisionId())))
            return List.of("FARE_PLAN_SELECTION_STALE");
        return List.of();
    }

    @Transactional
    public void approve(UUID cruiseId, UUID actor) {
        for (var choice : selections(cruiseId))
            packages.approveForPlan(cruiseId, choice.offerId(), choice.priceRevisionId(), actor);
    }

    private long revision(UUID cruiseId) {
        return jdbc.query("""
                SELECT revision FROM "CruisePlanPackageSelection" WHERE cruise_id=?
                """, (rs,n) -> rs.getLong(1), cruiseId).stream().findFirst().orElse(0L);
    }

    private void requireUnified(UUID cruiseId) {
        if (!plans.usesUnifiedPackages(cruiseId))
            throw new BusinessException(HttpStatus.CONFLICT, "FARE_PLAN_SELECTION_UNAVAILABLE",
                    "Chuyến đang sử dụng hồ sơ thương mại theo luồng trước.");
    }
}
