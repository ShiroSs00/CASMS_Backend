package com.casms.servicepackage.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.ApprovedProgramPriceService;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.staffing.AssignedCruiseManagers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * V3 independent service+activity bundle packages (no cabin, no shore excursion).
 * Reuses TourPackage, TourPackageService, TourPackageActivity, BookingPassengerPackage,
 * BookingServicePackageSnapshot, and shared BookingFareBenefitSnapshot grants.
 */
@Service
@RequiredArgsConstructor
public class CruiseServiceBundleService {
    private final JdbcTemplate jdbc;
    private final ApprovedProgramPriceService approvedPrices;
    private final CruiseWorkHandoffService handoffs;
    private final ObjectMapper objectMapper;
    private final BusinessCodeGenerator codeGenerator;

    public enum ComponentKind { SERVICE, ACTIVITY }
    public enum VoucherType { NONE, PERCENT, FIXED }

    public record ComponentInput(ComponentKind kind, UUID resourceId, UUID occurrenceId,
                                 Integer quantityLimit, String unitCode) {}

    public record BundleInput(
            String packageCode,
            String packageName,
            String description,
            Integer maxSaleQuantity,
            LocalDate startDate,
            LocalDate endDate,
            String status,
            VoucherType voucherType,
            BigDecimal voucherValue,
            String voucherCode,
            BigDecimal voucherMaxDiscount,
            Instant voucherValidFrom,
            Instant voucherValidTo,
            Long expectedRevision,
            List<ComponentInput> components) {}

    public record BundleComponentView(
            String componentKey,
            ComponentKind kind,
            UUID resourceId,
            UUID occurrenceId,
            String resourceName,
            int quantityLimit,
            String unitCode,
            BigDecimal unitPrice,
            String currency,
            BigDecimal lineGrossAmount) {}

    public record PublicBundleView(
            UUID packageId,
            UUID cruiseId,
            String packageCode,
            String packageName,
            String description,
            String status,
            long commercialRevision,
            String currency,
            BigDecimal grossPrice,
            VoucherType voucherType,
            BigDecimal voucherValue,
            boolean requiresVoucherCode,
            BigDecimal voucherMaxDiscount,
            Instant voucherValidFrom,
            Instant voucherValidTo,
            BigDecimal discountAmount,
            BigDecimal netPrice,
            int maxSaleQuantity,
            int soldOrHeldCount,
            int quotaRemaining,
            LocalDate startDate,
            LocalDate endDate,
            List<BundleComponentView> components) {
        public static PublicBundleView from(BundleView b) {
            boolean requiresCode = b.voucherCode() != null && !b.voucherCode().isBlank();
            BigDecimal disc = requiresCode ? BigDecimal.ZERO : b.discountAmount();
            BigDecimal net = requiresCode ? b.grossPrice() : b.netPrice();
            return new PublicBundleView(
                    b.packageId(), b.cruiseId(), b.packageCode(), b.packageName(), b.description(),
                    b.status(), b.commercialRevision(), b.currency(), b.grossPrice(),
                    b.voucherType(), b.voucherValue(), requiresCode,
                    b.voucherMaxDiscount(), b.voucherValidFrom(), b.voucherValidTo(),
                    disc, net, b.maxSaleQuantity(), b.soldOrHeldCount(), b.quotaRemaining(),
                    b.startDate(), b.endDate(), b.components());
        }
    }

    public record BundleComponentOption(
            ComponentKind kind,
            UUID resourceId,
            UUID occurrenceId,
            String code,
            String name,
            String unitCode,
            BigDecimal referenceUnitPrice,
            String currency,
            String fulfillmentMode,
            String status,
            String priceStatus,
            boolean eligible,
            List<String> blockers) {}

    public record TemplateMissingComponent(
            ComponentKind kind,
            UUID resourceId,
            String name,
            String reason) {}

    public record CatalogTemplateOption(
            UUID templatePackageId,
            String packageCode,
            String packageName,
            String description,
            int componentCount,
            int matchedCount,
            boolean compatible,
            List<TemplateMissingComponent> missingComponents,
            List<ComponentInput> resolvedComponents) {}

    public record ApplyTemplateInput(
            String packageName,
            String description,
            Integer maxSaleQuantity,
            LocalDate startDate,
            LocalDate endDate,
            VoucherType voucherType,
            BigDecimal voucherValue,
            String voucherCode,
            BigDecimal voucherMaxDiscount,
            Instant voucherValidFrom,
            Instant voucherValidTo) {}

    public record BundleView(
            UUID packageId,
            UUID cruiseId,
            String packageCode,
            String packageName,
            String description,
            String status,
            long commercialRevision,
            String currency,
            BigDecimal grossPrice,
            VoucherType voucherType,
            BigDecimal voucherValue,
            String voucherCode,
            BigDecimal voucherMaxDiscount,
            Instant voucherValidFrom,
            Instant voucherValidTo,
            BigDecimal discountAmount,
            BigDecimal netPrice,
            int maxSaleQuantity,
            int soldOrHeldCount,
            int quotaRemaining,
            LocalDate startDate,
            LocalDate endDate,
            List<BundleComponentView> components,
            boolean canEdit,
            boolean canActivate,
            boolean canArchive,
            String priceStatus) {
        public BundleView(
                UUID packageId, UUID cruiseId, String packageCode, String packageName, String description,
                String status, long commercialRevision, String currency, BigDecimal grossPrice,
                VoucherType voucherType, BigDecimal voucherValue, String voucherCode,
                BigDecimal voucherMaxDiscount, Instant voucherValidFrom, Instant voucherValidTo,
                BigDecimal discountAmount, BigDecimal netPrice, int maxSaleQuantity, int soldOrHeldCount,
                int quotaRemaining, LocalDate startDate, LocalDate endDate, List<BundleComponentView> components,
                boolean canEdit, boolean canActivate, boolean canArchive) {
            this(packageId, cruiseId, packageCode, packageName, description, status, commercialRevision,
                    currency, grossPrice, voucherType, voucherValue, voucherCode, voucherMaxDiscount,
                    voucherValidFrom, voucherValidTo, discountAmount, netPrice, maxSaleQuantity, soldOrHeldCount,
                    quotaRemaining, startDate, endDate, components, canEdit, canActivate, canArchive, "ESTIMATED");
        }
        public BundleView(
                UUID packageId, UUID cruiseId, String packageCode, String packageName, String description,
                String status, long commercialRevision, String currency, BigDecimal grossPrice,
                VoucherType voucherType, BigDecimal voucherValue, String voucherCode,
                BigDecimal voucherMaxDiscount, Instant voucherValidFrom, Instant voucherValidTo,
                BigDecimal discountAmount, BigDecimal netPrice, int maxSaleQuantity, int soldOrHeldCount,
                int quotaRemaining, LocalDate startDate, LocalDate endDate, List<BundleComponentView> components) {
            this(packageId, cruiseId, packageCode, packageName, description, status, commercialRevision,
                    currency, grossPrice, voucherType, voucherValue, voucherCode, voucherMaxDiscount,
                    voucherValidFrom, voucherValidTo, discountAmount, netPrice, maxSaleQuantity, soldOrHeldCount,
                    quotaRemaining, startDate, endDate, components, false, false, false, "ESTIMATED");
        }
    }

    public record QuotedBundle(
            UUID packageId,
            long commercialRevision,
            String packageCode,
            String packageName,
            String currency,
            BigDecimal grossAmount,
            BigDecimal discountAmount,
            BigDecimal netAmount,
            String appliedVoucherCode,
            VoucherType voucherType,
            BigDecimal voucherValue,
            List<BundleComponentView> components) {}

    @Transactional(readOnly = true)
    public List<BundleComponentOption> listComponentOptions(UUID cruiseId, CasmsPrincipal actor) {
        requireCruiseReadScope(cruiseId, actor);
        return buildComponentOptions(cruiseId);
    }

    @Transactional(readOnly = true)
    public List<CatalogTemplateOption> listCatalogTemplates(UUID cruiseId, CasmsPrincipal actor) {
        requireCruiseReadScope(cruiseId, actor);
        List<BundleComponentOption> cruiseOptions = buildComponentOptions(cruiseId);
        Map<UUID, BundleComponentOption> eligibleServiceById = new LinkedHashMap<>();
        for (var opt : cruiseOptions) {
            if (opt.kind() == ComponentKind.SERVICE && opt.eligible()) {
                eligibleServiceById.putIfAbsent(opt.resourceId(), opt);
            }
        }
        // Map cruise onboard activities by both onboard_activity_id and source_activity_id (template definition)
        Map<UUID, BundleComponentOption> eligibleActivityById = new LinkedHashMap<>();
        Map<UUID, BundleComponentOption> eligibleActivityBySourceId = new LinkedHashMap<>();
        Map<UUID, UUID> actSourceMap = new LinkedHashMap<>();
        jdbc.query("""
                SELECT onboard_activity_id, source_activity_id
                FROM "OnboardActivity"
                WHERE cruise_id=? AND NOT catalog_entry AND status<>'CANCELLED'
                """, rs -> {
            UUID aid = rs.getObject(1, UUID.class);
            UUID src = rs.getObject(2, UUID.class);
            if (src != null) actSourceMap.put(aid, src);
        }, cruiseId);
        for (var opt : cruiseOptions) {
            if (opt.kind() == ComponentKind.ACTIVITY && opt.eligible()) {
                eligibleActivityById.put(opt.resourceId(), opt);
                UUID src = actSourceMap.get(opt.resourceId());
                if (src != null) eligibleActivityBySourceId.putIfAbsent(src, opt);
            }
        }

        var templates = jdbc.queryForList("""
                SELECT tp.tour_package_id, tp.package_code, tp.package_name, tp.description
                FROM "TourPackage" tp
                WHERE tp.owner_cruise_id IS NULL
                  AND tp.status = 'ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM "TourPackageExcursion" e WHERE e.tour_package_id = tp.tour_package_id)
                ORDER BY tp.package_code, tp.tour_package_id
                """);
        List<CatalogTemplateOption> out = new ArrayList<>();
        for (var t : templates) {
            UUID tid = (UUID) t.get("tour_package_id");
            List<TemplateMissingComponent> missing = new ArrayList<>();
            List<ComponentInput> resolved = new ArrayList<>();

            var svcRows = jdbc.queryForList("""
                    SELECT tps.service_id, tps.quantity_limit, tps.unit_code, s.service_name
                    FROM "TourPackageService" tps
                    JOIN "Service" s USING (service_id)
                    WHERE tps.tour_package_id=?
                    ORDER BY s.service_name, tps.service_id
                    """, tid);
            for (var sr : svcRows) {
                UUID sid = (UUID) sr.get("service_id");
                String sname = String.valueOf(sr.get("service_name"));
                int qty = sr.get("quantity_limit") == null ? 1 : Math.max(1, ((Number) sr.get("quantity_limit")).intValue());
                String unit = sr.get("unit_code") == null ? null : String.valueOf(sr.get("unit_code"));
                BundleComponentOption match = eligibleServiceById.get(sid);
                if (match == null) {
                    missing.add(new TemplateMissingComponent(ComponentKind.SERVICE, sid, sname,
                            "Dịch vụ chưa có trong chương trình hợp lệ của chuyến hoặc là MENU_ONLY."));
                } else {
                    resolved.add(new ComponentInput(ComponentKind.SERVICE, sid, match.occurrenceId(), qty,
                            unit != null && !unit.isBlank() ? unit : match.unitCode()));
                }
            }

            var actRows = jdbc.queryForList("""
                    SELECT tpa.onboard_activity_id, tpa.quantity_limit, tpa.unit_code, a.activity_name
                    FROM "TourPackageActivity" tpa
                    JOIN "OnboardActivity" a USING (onboard_activity_id)
                    WHERE tpa.tour_package_id=?
                    ORDER BY a.activity_name, tpa.onboard_activity_id
                    """, tid);
            for (var ar : actRows) {
                UUID aid = (UUID) ar.get("onboard_activity_id");
                String aname = String.valueOf(ar.get("activity_name"));
                int qty = ar.get("quantity_limit") == null ? 1 : Math.max(1, ((Number) ar.get("quantity_limit")).intValue());
                String unit = ar.get("unit_code") == null ? "PERSON" : String.valueOf(ar.get("unit_code"));
                BundleComponentOption match = eligibleActivityBySourceId.getOrDefault(aid, eligibleActivityById.get(aid));
                if (match == null) {
                    missing.add(new TemplateMissingComponent(ComponentKind.ACTIVITY, aid, aname,
                            "Hoạt động chưa có lịch trình thực tế trong chương trình chuyến."));
                } else {
                    resolved.add(new ComponentInput(ComponentKind.ACTIVITY, match.resourceId(), match.occurrenceId(), qty, unit));
                }
            }

            int total = svcRows.size() + actRows.size();
            if (total == 0) continue;
            out.add(new CatalogTemplateOption(
                    tid,
                    (String) t.get("package_code"),
                    (String) t.get("package_name"),
                    (String) t.get("description"),
                    total,
                    resolved.size(),
                    missing.isEmpty(),
                    List.copyOf(missing),
                    List.copyOf(resolved)));
        }
        return List.copyOf(out);
    }

    @Transactional
    public BundleView createFromTemplate(UUID cruiseId, UUID templatePackageId, ApplyTemplateInput input, CasmsPrincipal actor) {
        requireAsmWriteScope(cruiseId, actor);
        CatalogTemplateOption template = listCatalogTemplates(cruiseId, actor).stream()
                .filter(t -> t.templatePackageId().equals(templatePackageId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Catalog package template", templatePackageId));
        if (!template.compatible()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "SERVICE_PACKAGE_TEMPLATE_COMPONENTS_MISSING",
                    "Chuyến chưa có đủ dịch vụ/hoạt động tương ứng với gói mẫu " + template.packageCode() + ".",
                    Map.of("templatePackageId", templatePackageId,
                            "templateCode", template.packageCode(),
                            "missingComponents", template.missingComponents()));
        }
        String name = input != null && input.packageName() != null && !input.packageName().isBlank()
                ? input.packageName().trim() : template.packageName();
        String desc = input != null && input.description() != null
                ? input.description() : template.description();
        Integer maxQty = input != null && input.maxSaleQuantity() != null ? input.maxSaleQuantity() : 50;
        BundleInput bundleInput = new BundleInput(
                null,
                name,
                desc,
                maxQty,
                input == null ? null : input.startDate(),
                input == null ? null : input.endDate(),
                "INACTIVE",
                input == null ? VoucherType.NONE : input.voucherType(),
                input == null ? null : input.voucherValue(),
                input == null ? null : input.voucherCode(),
                input == null ? null : input.voucherMaxDiscount(),
                input == null ? null : input.voucherValidFrom(),
                input == null ? null : input.voucherValidTo(),
                null,
                template.resolvedComponents());
        return create(cruiseId, bundleInput, actor);
    }

    @Transactional(readOnly = true)
    public List<BundleView> listForCruise(UUID cruiseId, CasmsPrincipal actor) {
        requireCruiseReadScope(cruiseId, actor);
        List<UUID> ids = jdbc.queryForList("""
                SELECT tour_package_id FROM "TourPackage"
                WHERE owner_cruise_id=? AND commercial_model='SERVICE_BUNDLE'
                ORDER BY created_at, tour_package_id
                """, UUID.class, cruiseId);
        return ids.stream().map(id -> getBundle(cruiseId, id, false, actor)).toList();
    }

    @Transactional(readOnly = true)
    public BundleView getBundleForActor(UUID cruiseId, UUID packageId, CasmsPrincipal actor) {
        requireCruiseReadScope(cruiseId, actor);
        return getBundle(cruiseId, packageId, false, actor);
    }

    @Transactional(readOnly = true)
    public List<BundleView> listForCruise(UUID cruiseId) {
        List<UUID> ids = jdbc.queryForList("""
                SELECT tour_package_id FROM "TourPackage"
                WHERE owner_cruise_id=? AND commercial_model='SERVICE_BUNDLE'
                ORDER BY created_at, tour_package_id
                """, UUID.class, cruiseId);
        return ids.stream().map(id -> getBundle(cruiseId, id, false, null)).toList();
    }

    @Transactional(readOnly = true)
    public List<PublicBundleView> listAvailablePublic(UUID cruiseId) {
        boolean cruiseOpen = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "Cruise"
                    WHERE cruise_id=? AND opened_for_sale_at IS NOT NULL
                      AND status::text NOT IN ('DRAFT','CANCELLED','COMPLETED')
                )
                """, Boolean.class, cruiseId));
        if (!cruiseOpen) {
            return List.of();
        }
        LocalDate today = LocalDate.now();
        List<UUID> ids = jdbc.queryForList("""
                SELECT tour_package_id FROM "TourPackage"
                WHERE owner_cruise_id=? AND commercial_model='SERVICE_BUNDLE' AND status='ACTIVE'
                  AND (start_date IS NULL OR start_date <= ?)
                  AND (end_date IS NULL OR end_date >= ?)
                ORDER BY package_name, tour_package_id
                """, UUID.class, cruiseId, Date.valueOf(today), Date.valueOf(today));
        return ids.stream()
                .map(id -> getBundle(cruiseId, id, true))
                .filter(b -> b.quotaRemaining() > 0)
                .map(PublicBundleView::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public BundleView getBundle(UUID cruiseId, UUID packageId, boolean approvedOnly) {
        return getBundle(cruiseId, packageId, approvedOnly, null);
    }

    private BundleView getBundle(UUID cruiseId, UUID packageId, boolean approvedOnly, CasmsPrincipal actor) {
        var rows = jdbc.queryForList("""
                SELECT tour_package_id, owner_cruise_id, package_code, package_name, description, status,
                       commercial_revision, currency_code, price, voucher_type, voucher_value, voucher_code,
                       voucher_max_discount, voucher_valid_from, voucher_valid_to, max_sale_quantity,
                       start_date, end_date
                FROM "TourPackage"
                WHERE tour_package_id=? AND owner_cruise_id=? AND commercial_model='SERVICE_BUNDLE'
                """, packageId, cruiseId);
        if (rows.isEmpty()) throw new ResourceNotFoundException("Service bundle package", packageId);
        var row = rows.getFirst();
        String status = (String) row.get("status");
        List<BundleComponentView> components = loadComponents(cruiseId, packageId, approvedOnly);
        BigDecimal gross = components.stream()
                .map(BundleComponentView::lineGrossAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(0, RoundingMode.HALF_UP);
        VoucherType vType = VoucherType.valueOf(String.valueOf(row.get("voucher_type")));
        BigDecimal vVal = row.get("voucher_value") == null ? BigDecimal.ZERO : (BigDecimal) row.get("voucher_value");
        String vCode = (String) row.get("voucher_code");
        BigDecimal vMax = (BigDecimal) row.get("voucher_max_discount");
        Instant vFrom = toInstant(row.get("voucher_valid_from"));
        Instant vTo = toInstant(row.get("voucher_valid_to"));
        // Default preview discount (if voucherCode is null -> auto-applied; if voucherCode set -> shown when applied)
        BigDecimal autoDiscount = (vCode == null || vCode.isBlank())
                ? computeDiscount(gross, vType, vVal, vMax, vFrom, vTo, Instant.now())
                : BigDecimal.ZERO;
        BigDecimal net = gross.subtract(autoDiscount).max(BigDecimal.ZERO);
        int maxQty = row.get("max_sale_quantity") == null ? 0 : ((Number) row.get("max_sale_quantity")).intValue();
        int used = countActiveOrHeld(packageId);

        boolean canEdit = false;
        boolean canActivate = false;
        boolean canArchive = false;
        if (actor != null && isCruiseModifiable(cruiseId)) {
            canEdit = canAsmWrite(cruiseId, actor);
            boolean canLifecycle = canManageLifecycle(cruiseId, actor);
            if (canLifecycle) {
                canArchive = !"ARCHIVED".equals(status);
                if ("INACTIVE".equals(status) && maxQty >= 1 && approvedPrices.hasApprovedV3ProgramPrices(cruiseId)) {
                    canActivate = isActivationEligible(cruiseId, packageId, maxQty, components);
                }
            }
        }

        boolean allApproved = approvedPrices.hasApprovedV3ProgramPrices(cruiseId) && !components.isEmpty();
        boolean anyMissingPrice = components.stream().anyMatch(c -> c.unitPrice() == null || c.unitPrice().signum() < 0);
        String priceStatus = anyMissingPrice ? "MISSING" : (allApproved ? "APPROVED" : "ESTIMATED");

        return new BundleView(
                packageId,
                cruiseId,
                (String) row.get("package_code"),
                (String) row.get("package_name"),
                (String) row.get("description"),
                status,
                ((Number) row.get("commercial_revision")).longValue(),
                (String) row.get("currency_code"),
                gross,
                vType,
                vVal,
                vCode,
                vMax,
                vFrom,
                vTo,
                autoDiscount,
                net,
                maxQty,
                used,
                Math.max(0, maxQty - used),
                row.get("start_date") == null ? null : ((Date) row.get("start_date")).toLocalDate(),
                row.get("end_date") == null ? null : ((Date) row.get("end_date")).toLocalDate(),
                components,
                canEdit,
                canActivate,
                canArchive,
                priceStatus);
    }

    @Transactional
    public BundleView create(UUID cruiseId, BundleInput input, CasmsPrincipal actor) {
        requireAsmWriteScope(cruiseId, actor);
        lockActiveCruise(cruiseId);
        validateInput(cruiseId, input, false);
        String targetStatus = normalizeStatus(input.status(), "INACTIVE");
        boolean requireApproved = "ACTIVE".equals(targetStatus);
        List<ResolvedComponent> resolved = resolveAndValidateComponents(cruiseId, input.components(), requireApproved);
        if (requireApproved) {
            validateSharedResourceCapacity(cruiseId, null, input.maxSaleQuantity(), resolved);
        }
        BigDecimal gross = resolved.stream()
                .map(c -> c.unitPrice().multiply(BigDecimal.valueOf(c.quantityLimit())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(0, RoundingMode.HALF_UP);
        UUID packageId = UUID.randomUUID();
        String code = (input.packageCode() == null || input.packageCode().isBlank())
                ? codeGenerator.next("PK")
                : input.packageCode().trim().toUpperCase(Locale.ROOT);
        VoucherType vType = input.voucherType() == null ? VoucherType.NONE : input.voucherType();
        BigDecimal vVal = vType == VoucherType.NONE ? BigDecimal.ZERO : input.voucherValue();
        String vCode = input.voucherCode() == null || input.voucherCode().isBlank()
                ? null : input.voucherCode().trim().toUpperCase(Locale.ROOT);

        jdbc.update("""
                INSERT INTO "TourPackage" (
                    tour_package_id, package_code, package_name, description, price, currency_code,
                    package_type, status, cabin_selection_policy, owner_cruise_id,
                    commercial_model, max_sale_quantity, commercial_revision,
                    voucher_type, voucher_value, voucher_code, voucher_max_discount,
                    voucher_valid_from, voucher_valid_to, start_date, end_date, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, 'VND', 'ADD_ON', ?, NULL, ?, 'SERVICE_BUNDLE', ?, 1,
                          ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                """,
                packageId, code, input.packageName().trim(), input.description(), gross, targetStatus, cruiseId,
                input.maxSaleQuantity(), vType.name(), vVal, vCode, input.voucherMaxDiscount(),
                toTs(input.voucherValidFrom()), toTs(input.voucherValidTo()),
                input.startDate() == null ? null : Date.valueOf(input.startDate()),
                input.endDate() == null ? null : Date.valueOf(input.endDate()));

        persistComponents(packageId, resolved);
        return getBundle(cruiseId, packageId, requireApproved, actor);
    }

    @Transactional
    public BundleView update(UUID cruiseId, UUID packageId, BundleInput input, CasmsPrincipal actor) {
        if (!canAsmWrite(cruiseId, actor) && !canManageLifecycle(cruiseId, actor)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SERVICE_PACKAGE_FORBIDDEN",
                    "Không có quyền chỉnh sửa gói dịch vụ trên chuyến này.");
        }
        lockActiveCruise(cruiseId);
        validateInput(cruiseId, input, true);
        var existing = jdbc.queryForList("""
                SELECT commercial_revision, status, max_sale_quantity, voucher_type, voucher_value,
                       voucher_code, voucher_max_discount, voucher_valid_from, voucher_valid_to
                FROM "TourPackage"
                WHERE tour_package_id=? AND owner_cruise_id=? AND commercial_model='SERVICE_BUNDLE'
                FOR UPDATE
                """, packageId, cruiseId);
        if (existing.isEmpty()) throw new ResourceNotFoundException("Service bundle package", packageId);
        var exRow = existing.getFirst();
        String currentStatus = String.valueOf(exRow.get("status"));
        if ("ARCHIVED".equals(currentStatus)) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_ARCHIVED",
                    "Không thể chỉnh sửa gói dịch vụ đã lưu trữ.");
        }
        long currentRev = ((Number) exRow.get("commercial_revision")).longValue();
        if (input.expectedRevision() == null || input.expectedRevision() != currentRev) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_STALE_REVISION",
                    "Gói dịch vụ đã thay đổi. Tải lại trước khi cập nhật.");
        }
        String targetStatus = normalizeStatus(input.status(), currentStatus);
        int soldOrHeld = countActiveOrHeld(packageId);
        if (input.maxSaleQuantity() < soldOrHeld) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_QUOTA_BELOW_SOLD",
                    "Hạn mức bán mới (" + input.maxSaleQuantity() + ") nhỏ hơn số lượng đã bán/giữ chỗ (" + soldOrHeld + ").");
        }
        boolean requireApproved = "ACTIVE".equals(targetStatus);
        List<ResolvedComponent> resolved = resolveAndValidateComponents(cruiseId, input.components(), requireApproved);
        if (requireApproved) {
            validateSharedResourceCapacity(cruiseId, packageId, input.maxSaleQuantity(), resolved);
        }
        BigDecimal gross = resolved.stream()
                .map(c -> c.unitPrice().multiply(BigDecimal.valueOf(c.quantityLimit())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(0, RoundingMode.HALF_UP);
        VoucherType vType = input.voucherType() == null ? VoucherType.NONE : input.voucherType();
        BigDecimal vVal = vType == VoucherType.NONE ? BigDecimal.ZERO : input.voucherValue();
        String vCode = input.voucherCode() == null || input.voucherCode().isBlank()
                ? null : input.voucherCode().trim().toUpperCase(Locale.ROOT);

        jdbc.update("""
                UPDATE "TourPackage"
                SET package_name=?, description=?, price=?, status=?, max_sale_quantity=?,
                    commercial_revision=commercial_revision+1,
                    voucher_type=?, voucher_value=?, voucher_code=?, voucher_max_discount=?,
                    voucher_valid_from=?, voucher_valid_to=?, start_date=?, end_date=?, updated_at=now()
                WHERE tour_package_id=? AND owner_cruise_id=?
                """,
                input.packageName().trim(), input.description(), gross, targetStatus, input.maxSaleQuantity(),
                vType.name(), vVal, vCode, input.voucherMaxDiscount(),
                toTs(input.voucherValidFrom()), toTs(input.voucherValidTo()),
                input.startDate() == null ? null : Date.valueOf(input.startDate()),
                input.endDate() == null ? null : Date.valueOf(input.endDate()),
                packageId, cruiseId);

        jdbc.update("DELETE FROM \"TourPackageService\" WHERE tour_package_id=?", packageId);
        jdbc.update("DELETE FROM \"TourPackageActivity\" WHERE tour_package_id=?", packageId);
        persistComponents(packageId, resolved);
        return getBundle(cruiseId, packageId, requireApproved, actor);
    }

    /**
     * Narrowly scoped post-approval activation: enforces cruise-scoped authorization, locks the cruise first
     * to serialize shared component capacity checks across concurrent activations, validates expectedRevision
     * and approved program prices, and transitions INACTIVE -> ACTIVE without reopening full editing.
     */
    @Transactional
    public BundleView activate(UUID cruiseId, UUID packageId, Long expectedRevision, CasmsPrincipal actor) {
        requireLifecycleScope(cruiseId, actor);
        lockActiveCruise(cruiseId);
        var existing = jdbc.queryForList("""
                SELECT commercial_revision, status, max_sale_quantity FROM "TourPackage"
                WHERE tour_package_id=? AND owner_cruise_id=? AND commercial_model='SERVICE_BUNDLE'
                FOR UPDATE
                """, packageId, cruiseId);
        if (existing.isEmpty()) throw new ResourceNotFoundException("Service bundle package", packageId);
        var row = existing.getFirst();
        long currentRev = ((Number) row.get("commercial_revision")).longValue();
        if (expectedRevision == null || expectedRevision != currentRev) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_STALE_REVISION",
                    "Gói dịch vụ đã thay đổi. Tải lại trước khi kích hoạt.");
        }
        String currentStatus = String.valueOf(row.get("status"));
        if (!"INACTIVE".equals(currentStatus)) {
            throw new BusinessException(HttpStatus.CONFLICT,
                    "ARCHIVED".equals(currentStatus) ? "SERVICE_PACKAGE_ARCHIVED" : "SERVICE_PACKAGE_ALREADY_ACTIVE",
                    "ARCHIVED".equals(currentStatus)
                            ? "Không thể kích hoạt gói dịch vụ đã lưu trữ."
                            : "Gói dịch vụ đã ở trạng thái đang mở bán.");
        }
        int maxQty = row.get("max_sale_quantity") == null ? 0 : ((Number) row.get("max_sale_quantity")).intValue();
        if (maxQty < 1) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_QUOTA_INVALID",
                    "Hạn mức bán gói phải là số nguyên dương.");
        }
        BundleView current = getBundle(cruiseId, packageId, false);
        List<ComponentInput> compInputs = current.components().stream()
                .map(c -> new ComponentInput(c.kind(), c.resourceId(), c.occurrenceId(), c.quantityLimit(), c.unitCode()))
                .toList();
        List<ResolvedComponent> resolved = resolveAndValidateComponents(cruiseId, compInputs, true);
        validateSharedResourceCapacity(cruiseId, packageId, maxQty, resolved);
        BigDecimal gross = resolved.stream()
                .map(c -> c.unitPrice().multiply(BigDecimal.valueOf(c.quantityLimit())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(0, RoundingMode.HALF_UP);
        jdbc.update("""
                UPDATE "TourPackage"
                SET status='ACTIVE', price=?, commercial_revision=commercial_revision+1, updated_at=now()
                WHERE tour_package_id=? AND owner_cruise_id=?
                """, gross, packageId, cruiseId);
        return getBundle(cruiseId, packageId, true, actor);
    }

    @Transactional
    public BundleView archive(UUID cruiseId, UUID packageId, Long expectedRevision, CasmsPrincipal actor) {
        requireLifecycleScope(cruiseId, actor);
        lockActiveCruise(cruiseId);
        var existing = jdbc.queryForList("""
                SELECT commercial_revision, status FROM "TourPackage"
                WHERE tour_package_id=? AND owner_cruise_id=? AND commercial_model='SERVICE_BUNDLE'
                FOR UPDATE
                """, packageId, cruiseId);
        if (existing.isEmpty()) throw new ResourceNotFoundException("Service bundle package", packageId);
        var row = existing.getFirst();
        long currentRev = ((Number) row.get("commercial_revision")).longValue();
        if (expectedRevision == null || expectedRevision != currentRev) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_STALE_REVISION",
                    "Gói dịch vụ đã thay đổi. Tải lại trước khi lưu trữ.");
        }
        if ("ARCHIVED".equals(String.valueOf(row.get("status")))) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_ARCHIVED",
                    "Gói dịch vụ đã ở trạng thái lưu trữ.");
        }
        jdbc.update("""
                UPDATE "TourPackage"
                SET status='ARCHIVED', commercial_revision=commercial_revision+1, updated_at=now()
                WHERE tour_package_id=? AND owner_cruise_id=?
                """, packageId, cruiseId);
        return getBundle(cruiseId, packageId, false, actor);
    }

    private boolean isCruiseModifiable(UUID cruiseId) {
        var rows = jdbc.queryForList("SELECT status FROM \"Cruise\" WHERE cruise_id=?", cruiseId);
        if (rows.isEmpty()) return false;
        String status = String.valueOf(rows.getFirst().get("status"));
        return !"CANCELLED".equals(status) && !"COMPLETED".equals(status);
    }

    private boolean isActivationEligible(UUID cruiseId, UUID packageId, int maxQty,
                                         List<BundleComponentView> components) {
        if (components.isEmpty()) return false;
        try {
            List<ComponentInput> compInputs = components.stream()
                    .map(c -> new ComponentInput(c.kind(), c.resourceId(), c.occurrenceId(), c.quantityLimit(), c.unitCode()))
                    .toList();
            List<ResolvedComponent> resolved = resolveAndValidateComponents(cruiseId, compInputs, true);
            validateSharedResourceCapacity(cruiseId, packageId, maxQty, resolved);
            return true;
        } catch (BusinessException ex) {
            return false;
        }
    }

    private void lockActiveCruise(UUID cruiseId) {
        var rows = jdbc.queryForList("SELECT status FROM \"Cruise\" WHERE cruise_id=? FOR UPDATE", cruiseId);
        if (rows.isEmpty()) throw new ResourceNotFoundException("Cruise", cruiseId);
        String status = String.valueOf(rows.getFirst().get("status"));
        if ("CANCELLED".equals(status) || "COMPLETED".equals(status)) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_NOT_MODIFIABLE",
                    "Chuyến khởi hành đã kết thúc hoặc đã hủy.");
        }
    }

    private boolean isAssignedOps(UUID cruiseId, CasmsPrincipal actor) {
        return actor != null
                && actor.hasRole(Role.OPERATIONS_MANAGER)
                && actor.hasAuthority("CRUISE_VALIDATE")
                && (AssignedCruiseManagers.mayReadReceivedDossier(jdbc, cruiseId, actor.getUserId())
                    || Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT " + AssignedCruiseManagers.exists("?", "?", "OPERATIONS_MANAGER"),
                        Boolean.class, cruiseId, actor.getUserId())));
    }

    private boolean canAsmWrite(UUID cruiseId, CasmsPrincipal actor) {
        return actor != null
                && actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)
                && handoffs.mayConfigurePrograms(cruiseId, actor)
                && handoffs.canChange(cruiseId);
    }

    private boolean canManageLifecycle(UUID cruiseId, CasmsPrincipal actor) {
        return actor != null && (
                isAssignedOps(cruiseId, actor)
                || (actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER) && handoffs.asmAssigned(cruiseId, actor, false)));
    }

    private void requireCruiseReadScope(UUID cruiseId, CasmsPrincipal actor) {
        if (actor == null) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SERVICE_PACKAGE_FORBIDDEN",
                    "Không có quyền xem gói dịch vụ của chuyến này.");
        }
        boolean allowed = (actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER) && handoffs.asmAssigned(cruiseId, actor, false))
                || (actor.hasRole(Role.CRUISE_MANAGER) && AssignedCruiseManagers.isCruiseCoordinator(jdbc, cruiseId, actor.getUserId()))
                || isAssignedOps(cruiseId, actor);
        if (!allowed) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SERVICE_PACKAGE_FORBIDDEN",
                    "Bạn không được phân công phụ trách chuyến khởi hành này.");
        }
    }

    private void requireAsmWriteScope(UUID cruiseId, CasmsPrincipal actor) {
        if (!canAsmWrite(cruiseId, actor)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SERVICE_PACKAGE_WRITE_FORBIDDEN",
                    "Chỉ ASM được phân công và đang trong giai đoạn chuẩn bị mới được tạo hoặc chỉnh sửa gói dịch vụ.");
        }
    }

    private void requireLifecycleScope(UUID cruiseId, CasmsPrincipal actor) {
        if (!canManageLifecycle(cruiseId, actor)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SERVICE_PACKAGE_LIFECYCLE_FORBIDDEN",
                    "Chỉ Quản lý vận hành hoặc ASM được phân công của chuyến này mới được kích hoạt hoặc lưu trữ gói dịch vụ.");
        }
    }

    /**
     * Authoritative server-side bundle quote for a passenger during Cabin-first V3 booking.
     * Voucher ONLY discounts the package portion (never cabin, port fee, or insurance).
     */
    @Transactional(readOnly = true)
    public QuotedBundle quoteBundle(UUID cruiseId, UUID packageId, Long expectedRevision, String voucherCode) {
        BundleView bundle = getBundle(cruiseId, packageId, true);
        if (!"ACTIVE".equals(bundle.status())) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_NOT_AVAILABLE",
                    "Gói dịch vụ chưa mở bán.");
        }
        LocalDate today = LocalDate.now();
        if ((bundle.startDate() != null && today.isBefore(bundle.startDate()))
                || (bundle.endDate() != null && today.isAfter(bundle.endDate()))) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_OUTSIDE_SALES_WINDOW",
                    "Gói dịch vụ ngoài thời gian mở bán.");
        }
        if (expectedRevision != null && expectedRevision != bundle.commercialRevision()) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_STALE_REVISION",
                    "Phiên bản gói dịch vụ đã thay đổi. Vui lòng tải lại.");
        }
        if (bundle.quotaRemaining() <= 0) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_QUOTA_EXHAUSTED",
                    "Gói dịch vụ đã hết hạn mức mở bán.");
        }
        Instant now = Instant.now();
        String normInputCode = voucherCode == null || voucherCode.isBlank()
                ? null : voucherCode.trim().toUpperCase(Locale.ROOT);
        BigDecimal discount = BigDecimal.ZERO;
        String appliedCode = null;
        if (bundle.voucherType() != VoucherType.NONE) {
            if (bundle.voucherCode() == null || bundle.voucherCode().isBlank()) {
                // Automatic package discount
                discount = computeDiscount(bundle.grossPrice(), bundle.voucherType(), bundle.voucherValue(),
                        bundle.voucherMaxDiscount(), bundle.voucherValidFrom(), bundle.voucherValidTo(), now);
                appliedCode = null;
            } else if (normInputCode != null) {
                if (!bundle.voucherCode().equalsIgnoreCase(normInputCode)) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PACKAGE_VOUCHER_INVALID",
                            "Mã ưu đãi không khớp với gói dịch vụ đã chọn.");
                }
                if ((bundle.voucherValidFrom() != null && now.isBefore(bundle.voucherValidFrom()))
                        || (bundle.voucherValidTo() != null && now.isAfter(bundle.voucherValidTo()))) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PACKAGE_VOUCHER_EXPIRED",
                            "Mã ưu đãi của gói dịch vụ đã hết hiệu lực.");
                }
                discount = computeDiscount(bundle.grossPrice(), bundle.voucherType(), bundle.voucherValue(),
                        bundle.voucherMaxDiscount(), bundle.voucherValidFrom(), bundle.voucherValidTo(), now);
                appliedCode = bundle.voucherCode();
            }
        } else if (normInputCode != null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PACKAGE_VOUCHER_INVALID",
                    "Gói dịch vụ này không hỗ trợ mã ưu đãi.");
        }
        BigDecimal net = bundle.grossPrice().subtract(discount).max(BigDecimal.ZERO);
        return new QuotedBundle(
                bundle.packageId(),
                bundle.commercialRevision(),
                bundle.packageCode(),
                bundle.packageName(),
                bundle.currency(),
                bundle.grossPrice(),
                discount,
                net,
                appliedCode,
                bundle.voucherType(),
                bundle.voucherValue(),
                bundle.components());
    }

    /**
     * Locks cruise and requested bundle rows in deterministic UUID order inside Booking create transaction,
     * verifying both package sale quota AND shared component capacity against active holds + confirmed bookings.
     */
    @Transactional
    public void verifyAndLockBundleQuota(UUID cruiseId, Map<UUID, Integer> requestedCounts) {
        if (requestedCounts == null || requestedCounts.isEmpty()) return;
        jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id=? FOR UPDATE", UUID.class, cruiseId);
        List<UUID> sortedIds = requestedCounts.keySet().stream().sorted().toList();
        for (UUID packageId : sortedIds) {
            int qty = requestedCounts.get(packageId);
            var rows = jdbc.queryForList("""
                    SELECT max_sale_quantity, status FROM "TourPackage"
                    WHERE tour_package_id=? AND owner_cruise_id=? AND commercial_model='SERVICE_BUNDLE'
                    FOR UPDATE
                    """, packageId, cruiseId);
            if (rows.isEmpty() || !"ACTIVE".equals(rows.getFirst().get("status"))) {
                throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_NOT_AVAILABLE",
                        "Gói dịch vụ không còn mở bán.");
            }
            int maxQty = rows.getFirst().get("max_sale_quantity") == null
                    ? 0 : ((Number) rows.getFirst().get("max_sale_quantity")).intValue();
            int used = countActiveOrHeld(packageId);
            if (used + qty > maxQty) {
                throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_QUOTA_EXHAUSTED",
                        "Không đủ hạn mức gói dịch vụ cho số hành khách đã chọn.");
            }
        }
    }

    /**
     * Captures immutable BookingServicePackageSnapshot and shared BookingFareBenefitSnapshot grants
     * when a Cabin-first V3 booking with optional service bundles transitions to Confirmed.
     */
    @Transactional
    public void captureConfirmedBundles(UUID bookingId, Instant confirmedAt) {
        Instant ts = confirmedAt != null ? confirmedAt : Instant.now();
        var rows = jdbc.queryForList("""
                SELECT bpp.booking_passenger_id, bpp.tour_package_id, bpp.agreed_price, bpp.currency,
                       bpp.commercial_revision, bpp.gross_price, bpp.discount_amount, bpp.voucher_code,
                       tp.package_code, tp.package_name, b.cruise_id
                FROM "BookingPassengerPackage" bpp
                JOIN "BookingPassenger" bp ON bp.booking_passenger_id=bpp.booking_passenger_id
                JOIN "Booking" b ON b.booking_id=bp.booking_id
                JOIN "TourPackage" tp ON tp.tour_package_id=bpp.tour_package_id
                WHERE bp.booking_id=? AND tp.commercial_model='SERVICE_BUNDLE'
                  AND bp.participation_status <> 'Cancelled'
                  AND NOT EXISTS (
                      SELECT 1 FROM "BookingServicePackageSnapshot" s
                      WHERE s.booking_passenger_id=bpp.booking_passenger_id
                  )
                """, bookingId);
        for (var row : rows) {
            UUID bpId = (UUID) row.get("booking_passenger_id");
            UUID pkgId = (UUID) row.get("tour_package_id");
            UUID cruiseId = (UUID) row.get("cruise_id");
            long rev = row.get("commercial_revision") == null ? 1L : ((Number) row.get("commercial_revision")).longValue();
            BigDecimal net = (BigDecimal) row.get("agreed_price");
            BigDecimal gross = row.get("gross_price") == null ? net : (BigDecimal) row.get("gross_price");
            BigDecimal discount = row.get("discount_amount") == null ? BigDecimal.ZERO : (BigDecimal) row.get("discount_amount");
            String currency = String.valueOf(row.get("currency")).trim();
            String pkgCode = (String) row.get("package_code");
            String pkgName = (String) row.get("package_name");
            String vCode = (String) row.get("voucher_code");

            List<BundleComponentView> components = loadComponents(cruiseId, pkgId, false);
            String compJson = toJson(components);
            String voucherJson = vCode == null ? null : toJson(Map.of("voucherCode", vCode, "discountAmount", discount));

            jdbc.update("""
                    INSERT INTO "BookingServicePackageSnapshot" (
                        booking_passenger_id, booking_id, tour_package_id, commercial_revision,
                        package_code, package_name, currency, gross_amount, discount_amount, net_amount,
                        voucher_snapshot, component_snapshot, purchased_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?)
                    """,
                    bpId, bookingId, pkgId, rev, pkgCode, pkgName, currency, gross, discount, net,
                    voucherJson, compJson, Timestamp.from(ts));

            for (var comp : components) {
                UUID grantId = UUID.randomUUID();
                List<Map<String, Object>> bindings = comp.occurrenceId() == null ? List.of() : List.of(
                        Map.of("resourceType", comp.kind().name(),
                                "resourceId", comp.occurrenceId().toString(),
                                "name", comp.resourceName()));
                jdbc.update("""
                        INSERT INTO "BookingFareBenefitSnapshot" (
                            snapshot_benefit_id, booking_passenger_id, legacy_fare_passenger_id,
                            service_package_passenger_id, source_benefit_id, component_key,
                            inclusion, onboard_activity_id, shore_excursion_id, service_id,
                            quantity_limit, eligibility, resource_name, occurrence_bindings,
                            usage_unit, usage_policy, service_unit_code, requires_reservation,
                            entitlement_granted_at
                        ) VALUES (?, ?, NULL, ?, NULL, ?, 'LIMITED_INCLUDED', ?, NULL, ?, ?, 'V3_SERVICE_BUNDLE', ?,
                                  CAST(? AS jsonb), ?, 'LIMITED', ?, ?, ?)
                        """,
                        grantId, bpId, bpId, comp.componentKey(),
                        comp.kind() == ComponentKind.ACTIVITY ? comp.occurrenceId() : null,
                        comp.kind() == ComponentKind.SERVICE ? comp.resourceId() : null,
                        comp.quantityLimit(),
                        comp.resourceName(),
                        toJson(bindings),
                        comp.kind() == ComponentKind.ACTIVITY ? "PARTICIPATION" : "SERVICE_UNIT",
                        comp.kind() == ComponentKind.SERVICE ? comp.unitCode() : null,
                        true,
                        Timestamp.from(ts));
            }
        }
    }

    public String serializeSnapshotPayload(QuotedBundle quoted) {
        return toJson(quoted);
    }

    private record ResolvedComponent(
            ComponentKind kind, UUID resourceId, UUID occurrenceId, String resourceName,
            int quantityLimit, String unitCode, BigDecimal unitPrice, String currency, Integer capacity) {}

    private List<ResolvedComponent> resolveAndValidateComponents(UUID cruiseId, List<ComponentInput> inputs,
                                                                 boolean requireApproved) {
        if (inputs == null || inputs.isEmpty()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_COMPONENTS_REQUIRED",
                    "Gói dịch vụ phải có ít nhất một dịch vụ hoặc hoạt động hợp lệ của chuyến.");
        }
        List<ResolvedComponent> out = new ArrayList<>();
        for (var item : inputs) {
            if (item == null || item.kind() == null || item.quantityLimit() == null || item.quantityLimit() < 1) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_COMPONENT_INVALID",
                        "Thành phần gói phải có loại (SERVICE/ACTIVITY) và số lượng quyền lợi dương.");
            }
            if (item.kind() == ComponentKind.SERVICE) {
                UUID serviceId = item.resourceId();
                UUID scheduleId = item.occurrenceId();
                if (serviceId == null) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_COMPONENT_INVALID",
                            "Thành phần dịch vụ phải có serviceId.");
                }
                var progRows = jdbc.queryForList("""
                        SELECT w.service_schedule_id, s.service_name, s.unit_code,
                               COALESCE(w.proposed_sale_amount, s.price) AS sale_price,
                               COALESCE(w.proposed_sale_currency, s.currency_code) AS currency,
                               COALESCE(w.capacity, s.capacity) AS cap,
                               COALESCE((
                                   SELECT o.fulfillment_mode FROM "CruiseSupplyAssignment" a
                                   JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                                   WHERE a.service_schedule_id=w.service_schedule_id AND a.status IN ('DRAFT','CONFIRMED')
                                   ORDER BY a.created_at DESC LIMIT 1
                               ), 'SERVICE_ONLY') AS fulfillment_mode
                        FROM "ServiceSchedule" w
                        JOIN "Service" s USING (service_id)
                        WHERE w.cruise_id=? AND w.service_id=? AND w.status<>'CANCELLED'
                          AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                          AND (?::uuid IS NULL OR w.service_schedule_id=?::uuid)
                        ORDER BY w.starts_at
                        """, cruiseId, serviceId, scheduleId, scheduleId);
                if (!progRows.isEmpty()) {
                    var eligibleRows = progRows.stream()
                            .filter(r -> !"MENU_ONLY".equals(String.valueOf(r.get("fulfillment_mode"))))
                            .toList();
                    if (eligibleRows.isEmpty()) {
                        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_MENU_ONLY_NOT_PACKAGABLE",
                                "Lịch dịch vụ này chỉ bán sản phẩm theo menu (MENU_ONLY), không thể đưa vào quyền lợi gói dịch vụ.");
                    }
                    var pRow = eligibleRows.getFirst();
                    UUID resolvedScheduleId = (UUID) pRow.get("service_schedule_id");
                    String unitCode = item.unitCode() != null && !item.unitCode().isBlank()
                            ? item.unitCode().trim() : String.valueOf(pRow.get("unit_code"));
                    BigDecimal unitPrice;
                    String currency;
                    if (requireApproved || approvedPrices.hasApprovedV3ProgramPrices(cruiseId)) {
                        var approved = approvedPrices.resolveServiceSchedulePrice(cruiseId, resolvedScheduleId);
                        if (approved.isEmpty()) {
                            throw new BusinessException(HttpStatus.CONFLICT, "PROGRAM_PRICE_NOT_APPROVED",
                                    "Dịch vụ chưa có giá bán chính thức được OPS duyệt trên chuyến.");
                        }
                        unitPrice = approved.get().amount();
                        currency = approved.get().currency();
                        unitCode = approved.get().unitCode();
                    } else {
                        unitPrice = (BigDecimal) pRow.get("sale_price");
                        currency = (String) pRow.get("currency");
                    }
                    if (unitPrice == null || unitPrice.signum() < 0 || currency == null || currency.isBlank()) {
                        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "V3_PROGRAM_PRICE_REQUIRED",
                                "Dịch vụ thiếu giá bán hợp lệ.");
                    }
                    Integer cap = pRow.get("cap") == null ? null : ((Number) pRow.get("cap")).intValue();
                    out.add(new ResolvedComponent(ComponentKind.SERVICE, serviceId, resolvedScheduleId,
                            String.valueOf(pRow.get("service_name")), item.quantityLimit(), unitCode, unitPrice, currency.trim(), cap));
                } else {
                    // Task 7: Allow services selected in the cruise program (CruiseServiceLocationRequest,
                    // CruisePlannedService, CruiseAvailablePackageService, or CruiseSupplyAssignment) even before
                    // downstream ServiceSchedule slots are created by Ship Manager / OPS.
                    if (scheduleId != null) {
                        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_PROGRAM_MISSING",
                                "Lịch phục vụ dịch vụ không nằm trong chương trình hợp lệ của chuyến.");
                    }
                    var plannedRows = jdbc.queryForList("""
                            SELECT s.service_id, s.service_name, s.unit_code, s.price AS sale_price,
                                   s.currency_code AS currency, s.capacity AS cap
                            FROM "Service" s
                            WHERE s.service_id=? AND s.status='ACTIVE'
                              AND (
                                  EXISTS (SELECT 1 FROM "CruiseServiceLocationRequest" r WHERE r.cruise_id=? AND r.service_id=s.service_id AND r.status IN ('PENDING','CONFIRMED'))
                                  OR EXISTS (SELECT 1 FROM "CruisePlannedService" p WHERE p.cruise_id=? AND p.service_id=s.service_id)
                                  OR EXISTS (SELECT 1 FROM "CruiseAvailablePackageService" a WHERE a.cruise_id=? AND a.service_id=s.service_id)
                                  OR EXISTS (SELECT 1 FROM "CruiseSupplyAssignment" csa WHERE csa.cruise_id=? AND csa.service_id=s.service_id AND csa.status IN ('DRAFT','CONFIRMED'))
                              )
                            """, serviceId, cruiseId, cruiseId, cruiseId, cruiseId);
                    if (plannedRows.isEmpty()) {
                        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_PROGRAM_MISSING",
                                "Dịch vụ không nằm trong chương trình hợp lệ của chuyến.");
                    }
                    String fulfillmentMode = resolveServiceFulfillmentMode(cruiseId, serviceId);
                    if ("MENU_ONLY".equals(fulfillmentMode)) {
                        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_MENU_ONLY_NOT_PACKAGABLE",
                                "Dịch vụ này chỉ bán sản phẩm theo menu (MENU_ONLY), không thể đưa vào quyền lợi gói dịch vụ.");
                    }
                    var pRow = plannedRows.getFirst();
                    String unitCode = item.unitCode() != null && !item.unitCode().isBlank()
                            ? item.unitCode().trim() : String.valueOf(pRow.get("unit_code"));
                    BigDecimal unitPrice;
                    String currency;
                    if (requireApproved || approvedPrices.hasApprovedV3ProgramPrices(cruiseId)) {
                        var approved = approvedPrices.resolveSingleServicePrice(cruiseId, serviceId);
                        if (approved.isEmpty()) {
                            throw new BusinessException(HttpStatus.CONFLICT, "PROGRAM_PRICE_NOT_APPROVED",
                                    "Dịch vụ chưa có giá bán chính thức được OPS duyệt trên chuyến.");
                        }
                        unitPrice = approved.get().amount();
                        currency = approved.get().currency();
                        unitCode = approved.get().unitCode();
                    } else {
                        unitPrice = (BigDecimal) pRow.get("sale_price");
                        currency = (String) pRow.get("currency");
                    }
                    if (unitPrice == null || unitPrice.signum() < 0 || currency == null || currency.isBlank()) {
                        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "V3_PROGRAM_PRICE_REQUIRED",
                                "Dịch vụ thiếu giá bán hợp lệ.");
                    }
                    Integer cap = pRow.get("cap") == null ? null : ((Number) pRow.get("cap")).intValue();
                    out.add(new ResolvedComponent(ComponentKind.SERVICE, serviceId, null,
                            String.valueOf(pRow.get("service_name")), item.quantityLimit(), unitCode, unitPrice, currency.trim(), cap));
                }
            } else {
                UUID actId = item.occurrenceId() != null ? item.occurrenceId() : item.resourceId();
                if (actId == null) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_COMPONENT_INVALID",
                            "Thành phần hoạt động phải có occurrenceId.");
                }
                var actRows = jdbc.queryForList("""
                        SELECT onboard_activity_id, activity_name, price, currency_code, capacity
                        FROM "OnboardActivity"
                        WHERE onboard_activity_id=? AND cruise_id=? AND NOT catalog_entry AND status<>'CANCELLED'
                        """, actId, cruiseId);
                if (actRows.isEmpty()) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_PROGRAM_MISSING",
                            "Hoạt động không nằm trong chương trình hợp lệ của chuyến.");
                }
                var aRow = actRows.getFirst();
                BigDecimal unitPrice;
                String currency;
                if (requireApproved || approvedPrices.hasApprovedV3ProgramPrices(cruiseId)) {
                    var approved = approvedPrices.findByOccurrence(cruiseId, "ACTIVITY", actId);
                    if (approved.isEmpty()) {
                        throw new BusinessException(HttpStatus.CONFLICT, "PROGRAM_PRICE_NOT_APPROVED",
                                "Hoạt động chưa có giá bán chính thức được OPS duyệt trên chuyến.");
                    }
                    unitPrice = approved.get().amount();
                    currency = approved.get().currency();
                } else {
                    unitPrice = (BigDecimal) aRow.get("price");
                    currency = (String) aRow.get("currency_code");
                }
                if (unitPrice == null || unitPrice.signum() < 0 || currency == null || currency.isBlank()) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "V3_PROGRAM_PRICE_REQUIRED",
                            "Hoạt động thiếu giá bán hợp lệ.");
                }
                Integer cap = aRow.get("capacity") == null ? null : ((Number) aRow.get("capacity")).intValue();
                out.add(new ResolvedComponent(ComponentKind.ACTIVITY, actId, actId,
                        String.valueOf(aRow.get("activity_name")), item.quantityLimit(), "PERSON", unitPrice, currency.trim(), cap));
            }
        }
        return out;
    }

    private void validateSharedResourceCapacity(UUID cruiseId, UUID excludePackageId, int maxSaleQuantity,
                                                List<ResolvedComponent> components) {
        for (var comp : components) {
            if (comp.capacity() == null || comp.capacity() < 1) continue;
            long existingCommitted = 0L;
            if (comp.kind() == ComponentKind.ACTIVITY) {
                Long otherPkg = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(tp.max_sale_quantity * tpa.quantity_limit), 0)
                        FROM "TourPackage" tp
                        JOIN "TourPackageActivity" tpa ON tpa.tour_package_id=tp.tour_package_id
                        WHERE tp.owner_cruise_id=? AND tp.commercial_model='SERVICE_BUNDLE' AND tp.status='ACTIVE'
                          AND tpa.onboard_activity_id=?
                          AND (?::uuid IS NULL OR tp.tour_package_id<>?::uuid)
                        """, Long.class, cruiseId, comp.occurrenceId(), excludePackageId, excludePackageId);
                existingCommitted = otherPkg == null ? 0L : otherPkg;
            } else {
                Long otherPkg = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(tp.max_sale_quantity * tps.quantity_limit), 0)
                        FROM "TourPackage" tp
                        JOIN "TourPackageService" tps ON tps.tour_package_id=tp.tour_package_id
                        WHERE tp.owner_cruise_id=? AND tp.commercial_model='SERVICE_BUNDLE' AND tp.status='ACTIVE'
                          AND tps.service_id=?
                          AND (?::uuid IS NULL OR tp.tour_package_id<>?::uuid)
                        """, Long.class, cruiseId, comp.resourceId(), excludePackageId, excludePackageId);
                existingCommitted = otherPkg == null ? 0L : otherPkg;
            }
            long totalNeeded = existingCommitted + ((long) maxSaleQuantity * comp.quantityLimit());
            if (totalNeeded > comp.capacity()) {
                throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_CAPACITY_EXCEEDED",
                        "Tổng hạn mức quyền lợi vượt quá sức chứa cấu hình của " + comp.resourceName() + ".");
            }
        }
    }

    private void persistComponents(UUID packageId, List<ResolvedComponent> resolved) {
        for (var comp : resolved) {
            if (comp.kind() == ComponentKind.SERVICE) {
                jdbc.update("""
                        INSERT INTO "TourPackageService" (
                            tour_package_id, service_id, benefit_type, quantity_limit, unit_code,
                            owner_scope, usage_period, overage_policy, source_schedule_id
                        ) VALUES (?, ?, 'INCLUDED', ?, ?, 'PASSENGER', 'PER_PACKAGE', 'BLOCK', ?)
                        """, packageId, comp.resourceId(), comp.quantityLimit(), comp.unitCode(), comp.occurrenceId());
            } else {
                jdbc.update("""
                        INSERT INTO "TourPackageActivity" (
                            tour_package_id, onboard_activity_id, benefit_type, quantity_limit, unit_code,
                            owner_scope, usage_period, overage_policy
                        ) VALUES (?, ?, 'INCLUDED', ?, ?, 'PASSENGER', 'PER_PACKAGE', 'BLOCK')
                        """, packageId, comp.occurrenceId(), comp.quantityLimit(), comp.unitCode());
            }
        }
    }

    private List<BundleComponentView> loadComponents(UUID cruiseId, UUID packageId, boolean approvedOnly) {
        List<BundleComponentView> out = new ArrayList<>();
        var svcRows = jdbc.queryForList("""
                SELECT tps.service_id, tps.source_schedule_id, tps.quantity_limit, tps.unit_code,
                       s.service_name, s.price, s.currency_code
                FROM "TourPackageService" tps
                JOIN "Service" s USING (service_id)
                WHERE tps.tour_package_id=?
                ORDER BY s.service_name, tps.service_id
                """, packageId);
        for (var row : svcRows) {
            UUID svcId = (UUID) row.get("service_id");
            UUID schId = (UUID) row.get("source_schedule_id");
            int qty = row.get("quantity_limit") == null ? 1 : ((Number) row.get("quantity_limit")).intValue();
            String unit = (String) row.get("unit_code");
            BigDecimal unitPrice = (BigDecimal) row.get("price");
            String currency = row.get("currency_code") == null ? "VND" : String.valueOf(row.get("currency_code")).trim();
            var approved = schId != null
                    ? approvedPrices.resolveServiceSchedulePrice(cruiseId, schId)
                    : approvedPrices.resolveSingleServicePrice(cruiseId, svcId);
            if (approved.isPresent()) {
                unitPrice = approved.get().amount();
                currency = approved.get().currency();
                unit = approved.get().unitCode();
            } else if (approvedOnly && approvedPrices.hasApprovedV3ProgramPrices(cruiseId)) {
                throw new BusinessException(HttpStatus.CONFLICT, "PROGRAM_PRICE_NOT_APPROVED",
                        "Dịch vụ trong gói chưa có giá bán chính thức được duyệt.");
            }
            BigDecimal lineGross = unitPrice.multiply(BigDecimal.valueOf(qty)).setScale(0, RoundingMode.HALF_UP);
            out.add(new BundleComponentView("SERVICE:" + svcId, ComponentKind.SERVICE, svcId, schId,
                    String.valueOf(row.get("service_name")), qty, unit, unitPrice, currency, lineGross));
        }
        var actRows = jdbc.queryForList("""
                SELECT tpa.onboard_activity_id, tpa.quantity_limit, tpa.unit_code,
                       a.activity_name, a.price, a.currency_code
                FROM "TourPackageActivity" tpa
                JOIN "OnboardActivity" a USING (onboard_activity_id)
                WHERE tpa.tour_package_id=?
                ORDER BY a.activity_name, tpa.onboard_activity_id
                """, packageId);
        for (var row : actRows) {
            UUID actId = (UUID) row.get("onboard_activity_id");
            int qty = row.get("quantity_limit") == null ? 1 : ((Number) row.get("quantity_limit")).intValue();
            String unit = row.get("unit_code") == null ? "PERSON" : String.valueOf(row.get("unit_code"));
            BigDecimal unitPrice = (BigDecimal) row.get("price");
            String currency = row.get("currency_code") == null ? "VND" : String.valueOf(row.get("currency_code")).trim();
            var approved = approvedPrices.findByOccurrence(cruiseId, "ACTIVITY", actId);
            if (approved.isPresent()) {
                unitPrice = approved.get().amount();
                currency = approved.get().currency();
            } else if (approvedOnly && approvedPrices.hasApprovedV3ProgramPrices(cruiseId)) {
                throw new BusinessException(HttpStatus.CONFLICT, "PROGRAM_PRICE_NOT_APPROVED",
                        "Hoạt động trong gói chưa có giá bán chính thức được duyệt.");
            }
            BigDecimal lineGross = unitPrice.multiply(BigDecimal.valueOf(qty)).setScale(0, RoundingMode.HALF_UP);
            out.add(new BundleComponentView("ACTIVITY:" + actId, ComponentKind.ACTIVITY, actId, actId,
                    String.valueOf(row.get("activity_name")), qty, unit, unitPrice, currency, lineGross));
        }
        return out;
    }

    private int countActiveOrHeld(UUID packageId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*)
                FROM "BookingPassengerPackage" bpp
                JOIN "BookingPassenger" bp ON bp.booking_passenger_id=bpp.booking_passenger_id
                JOIN "Booking" b ON b.booking_id=bp.booking_id
                WHERE bpp.tour_package_id=?
                  AND bp.participation_status <> 'Cancelled'
                  AND (
                      b.booking_status = 'Confirmed'
                      OR (b.booking_status='Draft' AND (b.hold_expires_at IS NULL OR b.hold_expires_at > now()))
                  )
                """, Integer.class, packageId);
        return count == null ? 0 : count;
    }

    public static BigDecimal computeDiscount(BigDecimal gross, VoucherType type, BigDecimal value,
                                             BigDecimal maxDiscount, Instant validFrom, Instant validTo, Instant now) {
        if (gross == null || gross.signum() <= 0 || type == null || type == VoucherType.NONE || value == null) {
            return BigDecimal.ZERO;
        }
        if ((validFrom != null && now.isBefore(validFrom)) || (validTo != null && now.isAfter(validTo))) {
            return BigDecimal.ZERO;
        }
        BigDecimal raw;
        if (type == VoucherType.PERCENT) {
            raw = gross.multiply(value).divide(new BigDecimal("100"), 0, RoundingMode.HALF_UP);
            if (maxDiscount != null && raw.compareTo(maxDiscount) > 0) {
                raw = maxDiscount.setScale(0, RoundingMode.HALF_UP);
            }
        } else {
            raw = value.setScale(0, RoundingMode.HALF_UP);
        }
        if (raw.compareTo(gross) > 0) return gross;
        return raw.max(BigDecimal.ZERO);
    }

    private String resolveServiceFulfillmentMode(UUID cruiseId, UUID serviceId) {
        List<String> modes = jdbc.queryForList("""
                SELECT DISTINCT o.fulfillment_mode
                FROM "CruiseSupplyAssignment" a
                JOIN "SupplierContractOffering" o ON o.offering_id = a.offering_id
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED')
                  AND (a.service_id=? OR o.service_id=?)
                """, String.class, cruiseId, serviceId, serviceId);
        if (modes.isEmpty()) return "SERVICE_ONLY";
        if (modes.stream().anyMatch(m -> "SERVICE_ONLY".equals(m))) return "SERVICE_ONLY";
        if (modes.stream().anyMatch(m -> "HYBRID".equals(m))) return "HYBRID";
        return modes.getFirst();
    }

    private List<BundleComponentOption> buildComponentOptions(UUID cruiseId) {
        List<BundleComponentOption> options = new ArrayList<>();
        boolean hasApproved = approvedPrices.hasApprovedV3ProgramPrices(cruiseId);

        // 1. Canonical cruise services: union of ServiceSchedule, CruiseServiceLocationRequest,
        // CruisePlannedService, CruiseAvailablePackageService, CruiseSupplyAssignment
        var svcRows = jdbc.queryForList("""
                SELECT s.service_id, s.service_code, s.service_name, s.unit_code, s.price, s.currency_code,
                       (SELECT w.service_schedule_id FROM "ServiceSchedule" w
                        WHERE w.cruise_id=? AND w.service_id=s.service_id AND w.status<>'CANCELLED'
                          AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                        ORDER BY w.starts_at LIMIT 1) AS schedule_id,
                       (SELECT w.proposed_sale_amount FROM "ServiceSchedule" w
                        WHERE w.cruise_id=? AND w.service_id=s.service_id AND w.status<>'CANCELLED'
                          AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                        ORDER BY w.starts_at LIMIT 1) AS proposed_price,
                       (SELECT w.proposed_sale_currency FROM "ServiceSchedule" w
                        WHERE w.cruise_id=? AND w.service_id=s.service_id AND w.status<>'CANCELLED'
                          AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                        ORDER BY w.starts_at LIMIT 1) AS proposed_currency,
                       (SELECT r.status FROM "CruiseServiceLocationRequest" r
                        WHERE r.cruise_id=? AND r.service_id=s.service_id AND r.status IN ('PENDING','CONFIRMED')
                        ORDER BY r.requested_at DESC LIMIT 1) AS location_status
                FROM "Service" s
                WHERE s.status='ACTIVE'
                  AND (
                      EXISTS (SELECT 1 FROM "ServiceSchedule" w WHERE w.cruise_id=? AND w.service_id=s.service_id AND w.status<>'CANCELLED' AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL)
                      OR EXISTS (SELECT 1 FROM "CruiseServiceLocationRequest" r WHERE r.cruise_id=? AND r.service_id=s.service_id AND r.status IN ('PENDING','CONFIRMED'))
                      OR EXISTS (SELECT 1 FROM "CruisePlannedService" p WHERE p.cruise_id=? AND p.service_id=s.service_id)
                      OR EXISTS (SELECT 1 FROM "CruiseAvailablePackageService" a WHERE a.cruise_id=? AND a.service_id=s.service_id)
                      OR EXISTS (SELECT 1 FROM "CruiseSupplyAssignment" csa WHERE csa.cruise_id=? AND csa.service_id=s.service_id AND csa.status IN ('DRAFT','CONFIRMED'))
                  )
                ORDER BY s.service_name, s.service_id
                """, cruiseId, cruiseId, cruiseId, cruiseId, cruiseId, cruiseId, cruiseId, cruiseId, cruiseId);

        for (var r : svcRows) {
            UUID svcId = (UUID) r.get("service_id");
            UUID schId = (UUID) r.get("schedule_id");
            String fulfillmentMode = resolveServiceFulfillmentMode(cruiseId, svcId);
            String unitCode = r.get("unit_code") == null ? "UNIT" : String.valueOf(r.get("unit_code"));
            BigDecimal refPrice = r.get("proposed_price") != null ? (BigDecimal) r.get("proposed_price") : (BigDecimal) r.get("price");
            String currency = r.get("proposed_currency") != null ? String.valueOf(r.get("proposed_currency"))
                    : (r.get("currency_code") == null ? "VND" : String.valueOf(r.get("currency_code")));
            String priceStatus = "ESTIMATED";
            var approved = schId != null
                    ? approvedPrices.resolveServiceSchedulePrice(cruiseId, schId)
                    : approvedPrices.resolveSingleServicePrice(cruiseId, svcId);
            if (approved.isPresent()) {
                refPrice = approved.get().amount();
                currency = approved.get().currency();
                unitCode = approved.get().unitCode();
                priceStatus = "APPROVED";
            } else if (refPrice == null || refPrice.signum() < 0) {
                priceStatus = "MISSING";
            }

            List<String> blockers = new ArrayList<>();
            if ("MENU_ONLY".equals(fulfillmentMode)) {
                blockers.add("SERVICE_MENU_ONLY_NOT_PACKAGABLE");
            }
            if ("MISSING".equals(priceStatus)) {
                blockers.add("V3_PROGRAM_PRICE_REQUIRED");
            } else if (hasApproved && !"APPROVED".equals(priceStatus)) {
                blockers.add("PROGRAM_PRICE_NOT_APPROVED");
            }
            String st = schId != null ? "SCHEDULED"
                    : (r.get("location_status") != null ? String.valueOf(r.get("location_status")) : "PLANNED");
            options.add(new BundleComponentOption(
                    ComponentKind.SERVICE, svcId, schId,
                    (String) r.get("service_code"), String.valueOf(r.get("service_name")),
                    unitCode, refPrice, currency.trim(), fulfillmentMode, st, priceStatus,
                    blockers.isEmpty(), List.copyOf(blockers)));
        }

        // 2. Canonical cruise onboard activities (occurrences only, never catalog definitions)
        var actRows = jdbc.queryForList("""
                SELECT onboard_activity_id, activity_code, activity_name, price, currency_code, status
                FROM "OnboardActivity"
                WHERE cruise_id=? AND NOT catalog_entry AND status<>'CANCELLED'
                ORDER BY start_time NULLS LAST, activity_name, onboard_activity_id
                """, cruiseId);
        for (var a : actRows) {
            UUID actId = (UUID) a.get("onboard_activity_id");
            BigDecimal refPrice = (BigDecimal) a.get("price");
            String currency = a.get("currency_code") == null ? "VND" : String.valueOf(a.get("currency_code"));
            String priceStatus = "ESTIMATED";
            var approved = approvedPrices.findByOccurrence(cruiseId, "ACTIVITY", actId);
            if (approved.isPresent()) {
                refPrice = approved.get().amount();
                currency = approved.get().currency();
                priceStatus = "APPROVED";
            } else if (refPrice == null || refPrice.signum() < 0) {
                priceStatus = "MISSING";
            }
            List<String> blockers = new ArrayList<>();
            if ("MISSING".equals(priceStatus)) {
                blockers.add("V3_PROGRAM_PRICE_REQUIRED");
            } else if (hasApproved && !"APPROVED".equals(priceStatus)) {
                blockers.add("PROGRAM_PRICE_NOT_APPROVED");
            }
            options.add(new BundleComponentOption(
                    ComponentKind.ACTIVITY, actId, actId,
                    (String) a.get("activity_code"), String.valueOf(a.get("activity_name")),
                    "PERSON", refPrice, currency.trim(), "ONBOARD_ACTIVITY",
                    String.valueOf(a.get("status")), priceStatus,
                    blockers.isEmpty(), List.copyOf(blockers)));
        }
        return List.copyOf(options);
    }

    private void validateInput(UUID cruiseId, BundleInput input, boolean updating) {
        if (input == null) throw new BusinessException(HttpStatus.BAD_REQUEST, "SERVICE_PACKAGE_INVALID", "Thiếu thông tin gói.");
        if (input.packageName() == null || input.packageName().isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "SERVICE_PACKAGE_NAME_REQUIRED", "Tên gói là bắt buộc.");
        }
        if (input.maxSaleQuantity() == null || input.maxSaleQuantity() < 1) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_PACKAGE_QUOTA_INVALID",
                    "Hạn mức bán gói phải là số nguyên dương.");
        }
        VoucherType vType = input.voucherType() == null ? VoucherType.NONE : input.voucherType();
        if (vType == VoucherType.PERCENT) {
            if (input.voucherValue() == null || input.voucherValue().signum() <= 0
                    || input.voucherValue().compareTo(new BigDecimal("100")) > 0) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PACKAGE_VOUCHER_INVALID",
                        "Ưu đãi phần trăm phải lớn hơn 0 và không vượt quá 100%.");
            }
        } else if (vType == VoucherType.FIXED) {
            if (input.voucherValue() == null || input.voucherValue().signum() <= 0) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PACKAGE_VOUCHER_INVALID",
                        "Ưu đãi số tiền cố định phải lớn hơn 0.");
            }
        }
        if (input.voucherMaxDiscount() != null && input.voucherMaxDiscount().signum() < 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PACKAGE_VOUCHER_INVALID",
                    "Giới hạn giảm tối đa không được âm.");
        }
        if (input.voucherValidFrom() != null && input.voucherValidTo() != null
                && !input.voucherValidTo().isAfter(input.voucherValidFrom())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PACKAGE_VOUCHER_INVALID",
                    "Thời gian hiệu lực ưu đãi không hợp lệ.");
        }
    }

    private String normalizeStatus(String status, String fallback) {
        if (status == null || status.isBlank()) return fallback;
        String norm = status.trim().toUpperCase(Locale.ROOT);
        if (!java.util.Set.of("ACTIVE", "INACTIVE", "ARCHIVED").contains(norm)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "SERVICE_PACKAGE_STATUS_INVALID", "Trạng thái gói không hợp lệ.");
        }
        return norm;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize service bundle snapshot", e);
        }
    }

    private static Timestamp toTs(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Object val) {
        if (val instanceof Timestamp ts) return ts.toInstant();
        if (val instanceof Instant ins) return ins;
        return null;
    }
}
