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

    private void rejectLegacyFarePreparation() {
        throw new BusinessException(HttpStatus.GONE, "LEGACY_FARE_PACKAGE_RETIRED",
                "Không thể gắn gói fare cũ trong quy trình chuẩn bị sản xuất. Sử dụng giá phòng và gói dịch vụ (service-packages).");
    }

    public IntentView saveIntents(UUID cruiseId, WriteIntent input, UUID actor) {
        rejectLegacyFarePreparation();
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
        rejectLegacyFarePreparation();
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
