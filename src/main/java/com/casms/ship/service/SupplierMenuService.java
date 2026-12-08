package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class SupplierMenuService {
    private final JdbcTemplate jdbc;

    public record MenuItemView(UUID menuItemId, UUID menuId, UUID productId, String productCode,
                               String itemCode, String displayName, String portionDescription, String unitCode,
                               BigDecimal unitCostVnd, BigDecimal referenceSalePriceVnd, String currency,
                               String taxCode, boolean taxIncluded, boolean enabled, String evidence) {}

    public record ProgramItemView(UUID offeringId, String offeringCode, UUID serviceId, UUID activityId,
                                  String fulfillmentMode, BigDecimal unitCost, String currency,
                                  String unit, int sortOrder) {}

    public record MenuView(UUID menuId, UUID supplierId, String supplierName, UUID offeringId,
                           UUID serviceId, String serviceCode, String serviceName,
                           UUID activityId, String activityCode, String activityName,
                           String menuCode, String menuName, long version, String status,
                           LocalDate effectiveFrom, LocalDate effectiveTo, String evidence,
                           Instant createdAt, List<MenuItemView> items, List<ProgramItemView> programItems,
                           boolean planningReady, boolean operationalReady, String dataOrigin,
                           List<String> operationalBlockers) {
        public MenuView(UUID menuId, UUID supplierId, String supplierName, UUID offeringId,
                        UUID serviceId, String serviceCode, String serviceName,
                        String menuCode, String menuName, long version, String status,
                        LocalDate effectiveFrom, LocalDate effectiveTo, String evidence,
                        Instant createdAt, List<MenuItemView> items,
                        boolean planningReady, boolean operationalReady, String dataOrigin,
                        List<String> operationalBlockers) {
            this(menuId, supplierId, supplierName, offeringId, serviceId, serviceCode, serviceName,
                    null, null, null, menuCode, menuName, version, status, effectiveFrom, effectiveTo,
                    evidence, createdAt, items, List.of(), planningReady, operationalReady, dataOrigin,
                    operationalBlockers);
        }
    }

    public record MenuInput(UUID offeringId, UUID serviceId, UUID activityId, String menuCode, String menuName,
                            LocalDate effectiveFrom, LocalDate effectiveTo, String evidence,
                            Long expectedVersion) {
        public MenuInput(UUID offeringId, UUID serviceId, String menuCode, String menuName,
                         LocalDate effectiveFrom, LocalDate effectiveTo, String evidence,
                         Long expectedVersion) {
            this(offeringId, serviceId, null, menuCode, menuName, effectiveFrom, effectiveTo, evidence, expectedVersion);
        }
    }

    public record MenuItemInput(UUID productId, String itemCode, String displayName,
                                String portionDescription, String unitCode,
                                BigDecimal unitCostVnd, BigDecimal referenceSalePriceVnd,
                                String taxCode, boolean taxIncluded, Boolean enabled, String evidence) {}

    public record ProgramItemInput(UUID offeringId, Integer sortOrder) {}

    public record DraftOfferingInput(UUID contractId, String offeringCode, String unit,
                                     BigDecimal unitCost, String currency, Integer maxQuantity,
                                     String costComponent, String fulfillmentMode,
                                     Boolean menuGoodsIncludedInContract, String terms) {}

    public record AggregateMenuInput(UUID menuId, UUID contractId, UUID offeringId, UUID serviceId, UUID activityId,
                                     String menuCode, String menuName, LocalDate effectiveFrom, LocalDate effectiveTo,
                                     String evidence, Long expectedVersion,
                                     DraftOfferingInput createDraftOffering,
                                     List<ProgramItemInput> programItems,
                                     List<MenuItemInput> items,
                                     Boolean activate) {}

    private record Context(UUID serviceId, UUID activityId, UUID offeringId, String fulfillmentMode) {}

    @Transactional(readOnly = true)
    public List<MenuView> listMenus(UUID supplierId, UUID serviceId, String menuCode, String status) {
        return listMenus(supplierId, serviceId, null, menuCode, status);
    }

    @Transactional(readOnly = true)
    public List<MenuView> listMenus(UUID supplierId, UUID serviceId, UUID activityId, String menuCode, String status) {
        requireSupplierExists(supplierId);
        StringBuilder sql = new StringBuilder("SELECT menu_id FROM \"SupplierMenu\" WHERE supplier_id=?");
        List<Object> params = new ArrayList<>();
        params.add(supplierId);
        if (serviceId != null) { sql.append(" AND service_id=?"); params.add(serviceId); }
        if (activityId != null) { sql.append(" AND activity_id=?"); params.add(activityId); }
        if (menuCode != null && !menuCode.isBlank()) { sql.append(" AND menu_code=?"); params.add(menuCode.trim()); }
        if (status != null && !status.isBlank()) { sql.append(" AND status=?"); params.add(status.trim().toUpperCase(Locale.ROOT)); }
        sql.append(" ORDER BY menu_code, version DESC");
        List<UUID> ids = jdbc.queryForList(sql.toString(), UUID.class, params.toArray());
        List<MenuView> out = new ArrayList<>(ids.size());
        for (UUID id : ids) out.add(readMenu(supplierId, id));
        return out;
    }

    @Transactional(readOnly = true)
    public MenuView getMenu(UUID supplierId, UUID menuId) {
        return readMenu(supplierId, menuId);
    }

    @Transactional
    public MenuView createMenu(UUID supplierId, MenuInput input) {
        requireSupplierExists(supplierId);
        validateMenuInput(input, true);
        Context ctx = resolveAndValidateContext(supplierId, input.offeringId(), input.serviceId(), input.activityId(), false);
        String code = (input.menuCode() == null || input.menuCode().isBlank())
                ? "MENU-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT)
                : input.menuCode().trim();
        Long nextVer = jdbc.queryForObject("""
                SELECT COALESCE(MAX(version), 0) + 1 FROM "SupplierMenu"
                WHERE supplier_id=? AND menu_code=?
                """, Long.class, supplierId, code);
        UUID menuId = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO "SupplierMenu" (
                        menu_id, supplier_id, offering_id, service_id, activity_id, menu_code, menu_name,
                        version, status, effective_from, effective_to, evidence
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?)
                    """,
                    menuId, supplierId, ctx.offeringId(), ctx.serviceId(), ctx.activityId(),
                    code, input.menuName().trim(), nextVer == null ? 1L : nextVer,
                    Date.valueOf(input.effectiveFrom()),
                    input.effectiveTo() == null ? null : Date.valueOf(input.effectiveTo()),
                    input.evidence().trim());
        } catch (DataIntegrityViolationException e) {
            throw conflict("SUPPLIER_MENU_DUPLICATE", "Mã menu hoặc phiên bản đã tồn tại.");
        }
        return readMenu(supplierId, menuId);
    }

    @Transactional
    public MenuView updateMenu(UUID supplierId, UUID menuId, MenuInput input) {
        requireSupplierExists(supplierId);
        validateMenuInput(input, false);
        var row = lockMenuRow(supplierId, menuId);
        String status = String.valueOf(row.get("status"));
        long currentVer = ((Number) row.get("version")).longValue();
        if ("ACTIVE".equals(status) || "RETIRED".equals(status)) {
            throw conflict("SUPPLIER_MENU_IMMUTABLE",
                    "Menu ở trạng thái " + status + " không thể chỉnh sửa trực tiếp. Hãy tạo version mới.");
        }
        if (input.expectedVersion() != null && input.expectedVersion() != currentVer) {
            throw conflict("SUPPLIER_MENU_VERSION_STALE", "Phiên bản menu đã thay đổi; vui lòng tải lại.");
        }
        Context ctx = resolveAndValidateContext(supplierId, input.offeringId(), input.serviceId(), input.activityId(), false);
        jdbc.update("""
                UPDATE "SupplierMenu"
                SET offering_id=?, service_id=?, activity_id=?, menu_name=?, effective_from=?, effective_to=?, evidence=?,
                    status=CASE WHEN status='ESTIMATE' THEN 'DRAFT' ELSE status END
                WHERE supplier_id=? AND menu_id=?
                """,
                ctx.offeringId(), ctx.serviceId(), ctx.activityId(), input.menuName().trim(),
                Date.valueOf(input.effectiveFrom()),
                input.effectiveTo() == null ? null : Date.valueOf(input.effectiveTo()),
                input.evidence().trim(), supplierId, menuId);
        return readMenu(supplierId, menuId);
    }

    @Transactional
    public MenuView replaceItems(UUID supplierId, UUID menuId, long expectedVersion, List<MenuItemInput> items) {
        requireSupplierExists(supplierId);
        var row = lockMenuRow(supplierId, menuId);
        String status = String.valueOf(row.get("status"));
        long currentVer = ((Number) row.get("version")).longValue();
        if ("ACTIVE".equals(status) || "RETIRED".equals(status)) {
            throw conflict("SUPPLIER_MENU_IMMUTABLE",
                    "Menu ở trạng thái " + status + " không thể chỉnh sửa dòng hàng. Hãy tạo version mới.");
        }
        if (expectedVersion != currentVer) {
            throw conflict("SUPPLIER_MENU_VERSION_STALE", "Phiên bản menu không khớp.");
        }
        UUID offeringId = (UUID) row.get("offering_id");
        UUID serviceId = (UUID) row.get("service_id");
        UUID activityId = (UUID) row.get("activity_id");
        Context ctx = resolveAndValidateContext(supplierId, offeringId, serviceId, activityId, false);
        if (items == null || items.isEmpty()) {
            throw invalid("SUPPLIER_MENU_ITEMS_REQUIRED", "Menu cần ít nhất một mặt hàng.");
        }
        if ("SERVICE_ONLY".equals(ctx.fulfillmentMode())) {
            throw invalid("SUPPLIER_MENU_PRODUCT_NOT_ALLOWED_FOR_SERVICE_ONLY",
                    "Offering ở chế độ SERVICE_ONLY không cho phép gắn sản phẩm bán kèm.");
        }
        writeMenuItems(menuId, items, false);
        if ("ESTIMATE".equals(status)) {
            jdbc.update("UPDATE \"SupplierMenu\" SET status='DRAFT' WHERE menu_id=?", menuId);
        }
        return readMenu(supplierId, menuId);
    }

    @Transactional
    public MenuView saveAggregateMenu(UUID supplierId, AggregateMenuInput input) {
        requireSupplierExists(supplierId);
        if (input == null) throw invalid("SUPPLIER_MENU_INVALID", "Thiếu dữ liệu lưu danh mục/menu tổng hợp.");
        if (input.menuName() == null || input.menuName().isBlank()) {
            throw invalid("SUPPLIER_MENU_NAME_REQUIRED", "Tên menu/danh mục không được để trống.");
        }
        if (input.effectiveFrom() == null) {
            throw invalid("SUPPLIER_MENU_DATES_REQUIRED", "Thiếu ngày hiệu lực của menu.");
        }
        if (input.effectiveTo() != null && input.effectiveTo().isBefore(input.effectiveFrom())) {
            throw invalid("SUPPLIER_MENU_DATES_INVALID", "effectiveTo không được trước effectiveFrom.");
        }
        if (input.evidence() == null || input.evidence().isBlank()) {
            throw invalid("SUPPLIER_MENU_EVIDENCE_REQUIRED", "Thiếu căn cứ/chứng cứ menu.");
        }

        UUID resolvedOfferingId = input.offeringId();
        UUID resolvedServiceId = input.serviceId();
        UUID resolvedActivityId = input.activityId();

        // Optional: create DRAFT offering inside the same transaction when offeringId is absent
        if (resolvedOfferingId == null && input.createDraftOffering() != null) {
            DraftOfferingInput d = input.createDraftOffering();
            UUID contractId = d.contractId() != null ? d.contractId() : input.contractId();
            if (contractId == null) {
                throw invalid("SUPPLIER_MENU_CONTRACT_REQUIRED", "Cần chọn hợp đồng để tạo offering mới.");
            }
            if ((resolvedServiceId == null) == (resolvedActivityId == null)) {
                throw invalid("SUPPLIER_MENU_CONTEXT_INVALID", "Chọn đúng một ngữ cảnh dịch vụ hoặc hoạt động.");
            }
            requireMenuCapability(supplierId, resolvedServiceId, resolvedActivityId);
            if (resolvedServiceId != null) requireServiceExists(resolvedServiceId);
            if (resolvedActivityId != null) requireActivityCatalogExists(resolvedActivityId);

            var cRows = jdbc.queryForList(
                    "SELECT status FROM \"SupplierContract\" WHERE supplier_id=? AND contract_id=? FOR UPDATE",
                    supplierId, contractId);
            if (cRows.isEmpty()) throw new ResourceNotFoundException("SupplierContract", contractId);
            String cStatus = String.valueOf(cRows.getFirst().get("status"));
            if (!"DRAFT".equals(cStatus)) {
                throw conflict("SUPPLIER_CONTRACT_IMMUTABLE",
                        "Hợp đồng đã " + cStatus + ". Hãy tạo version hợp đồng mới thay vì ghi đè phạm vi.");
            }
            String mode = d.fulfillmentMode() == null || d.fulfillmentMode().isBlank()
                    ? ((input.items() != null && !input.items().isEmpty()) ? "HYBRID" : "SERVICE_ONLY")
                    : d.fulfillmentMode().trim().toUpperCase(Locale.ROOT);
            if (!Set.of("SERVICE_ONLY", "MENU_ONLY", "HYBRID").contains(mode)) {
                throw invalid("SUPPLIER_OFFERING_FULFILLMENT_MODE_INVALID", "fulfillmentMode không hợp lệ.");
            }
            String code = (d.offeringCode() == null || d.offeringCode().isBlank())
                    ? "OFF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT)
                    : d.offeringCode().trim();
            String unit = (d.unit() == null || d.unit().isBlank()) ? "SESSION" : d.unit().trim();
            BigDecimal cost = d.unitCost() == null ? BigDecimal.ZERO : d.unitCost();
            if (cost.signum() < 0) throw invalid("SUPPLIER_OFFERING_COST_INVALID", "Đơn giá vốn không hợp lệ.");
            String currency = (d.currency() == null || d.currency().isBlank()) ? "VND" : d.currency().trim().toUpperCase(Locale.ROOT);
            String comp = (d.costComponent() == null || d.costComponent().isBlank()) ? "DIRECT_NON_LABOR" : d.costComponent().trim().toUpperCase(Locale.ROOT);
            boolean goodsIncl = Boolean.TRUE.equals(d.menuGoodsIncludedInContract()) && !"SERVICE_ONLY".equals(mode);

            resolvedOfferingId = jdbc.queryForObject("""
                    INSERT INTO "SupplierContractOffering" (
                        contract_id, offering_code, service_id, activity_id,
                        unit, unit_cost, currency, max_quantity, terms, cost_component,
                        fulfillment_mode, menu_goods_included_in_contract
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    RETURNING offering_id
                    """, UUID.class, contractId, code, resolvedServiceId, resolvedActivityId,
                    unit, cost, currency, d.maxQuantity(), blankToNull(d.terms()), comp, mode, goodsIncl);
        }

        Context ctx = resolveAndValidateContext(supplierId, resolvedOfferingId, resolvedServiceId, resolvedActivityId, false);
        if ("SERVICE_ONLY".equals(ctx.fulfillmentMode()) && input.items() != null && !input.items().isEmpty()) {
            throw invalid("SUPPLIER_MENU_PRODUCT_NOT_ALLOWED_FOR_SERVICE_ONLY",
                    "Offering ở chế độ SERVICE_ONLY không cho phép gắn sản phẩm bán kèm.");
        }

        UUID menuId = input.menuId();
        if (menuId == null) {
            String code = (input.menuCode() == null || input.menuCode().isBlank())
                    ? "MENU-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT)
                    : input.menuCode().trim();
            Long nextVer = jdbc.queryForObject("""
                    SELECT COALESCE(MAX(version), 0) + 1 FROM "SupplierMenu"
                    WHERE supplier_id=? AND menu_code=?
                    """, Long.class, supplierId, code);
            menuId = UUID.randomUUID();
            try {
                jdbc.update("""
                        INSERT INTO "SupplierMenu" (
                            menu_id, supplier_id, offering_id, service_id, activity_id, menu_code, menu_name,
                            version, status, effective_from, effective_to, evidence
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?)
                        """,
                        menuId, supplierId, ctx.offeringId(), ctx.serviceId(), ctx.activityId(),
                        code, input.menuName().trim(), nextVer == null ? 1L : nextVer,
                        Date.valueOf(input.effectiveFrom()),
                        input.effectiveTo() == null ? null : Date.valueOf(input.effectiveTo()),
                        input.evidence().trim());
            } catch (DataIntegrityViolationException e) {
                throw conflict("SUPPLIER_MENU_DUPLICATE", "Mã menu hoặc phiên bản đã tồn tại.");
            }
        } else {
            var row = lockMenuRow(supplierId, menuId);
            String status = String.valueOf(row.get("status"));
            long currentVer = ((Number) row.get("version")).longValue();
            if ("ACTIVE".equals(status) || "RETIRED".equals(status)) {
                throw conflict("SUPPLIER_MENU_IMMUTABLE",
                        "Menu ở trạng thái " + status + " không thể chỉnh sửa trực tiếp. Hãy tạo version mới.");
            }
            if (input.expectedVersion() != null && input.expectedVersion() != currentVer) {
                throw conflict("SUPPLIER_MENU_VERSION_STALE", "Phiên bản menu đã thay đổi; vui lòng tải lại.");
            }
            jdbc.update("""
                    UPDATE "SupplierMenu"
                    SET offering_id=?, service_id=?, activity_id=?, menu_name=?, effective_from=?, effective_to=?, evidence=?,
                        status=CASE WHEN status='ESTIMATE' THEN 'DRAFT' ELSE status END
                    WHERE supplier_id=? AND menu_id=?
                    """,
                    ctx.offeringId(), ctx.serviceId(), ctx.activityId(), input.menuName().trim(),
                    Date.valueOf(input.effectiveFrom()),
                    input.effectiveTo() == null ? null : Date.valueOf(input.effectiveTo()),
                    input.evidence().trim(), supplierId, menuId);
        }

        // Write program items (SupplierMenuProgramItem) if provided, or auto-link primary offering if SERVICE_ONLY/HYBRID
        List<ProgramItemInput> progItems = input.programItems();
        if (progItems != null) {
            writeProgramItems(supplierId, menuId, ctx, progItems);
        } else if (ctx.offeringId() != null && !"MENU_ONLY".equals(ctx.fulfillmentMode())) {
            writeProgramItems(supplierId, menuId, ctx, List.of(new ProgramItemInput(ctx.offeringId(), 0)));
        }

        // Write product items (SupplierMenuItem) if provided
        if (input.items() != null) {
            if (input.items().isEmpty()) {
                jdbc.update("DELETE FROM \"SupplierMenuItem\" WHERE menu_id=?", menuId);
            } else {
                writeMenuItems(menuId, input.items(), false);
            }
        }

        if (Boolean.TRUE.equals(input.activate())) {
            return activateMenu(supplierId, menuId, null);
        }
        return readMenu(supplierId, menuId);
    }

    @Transactional
    public MenuView createNewVersion(UUID supplierId, UUID sourceMenuId) {
        requireSupplierExists(supplierId);
        var src = lockMenuRow(supplierId, sourceMenuId);
        UUID serviceId = (UUID) src.get("service_id");
        UUID activityId = (UUID) src.get("activity_id");
        requireMenuCapability(supplierId, serviceId, activityId);
        String menuCode = String.valueOf(src.get("menu_code"));
        Long nextVer = jdbc.queryForObject("""
                SELECT COALESCE(MAX(version), 0) + 1 FROM "SupplierMenu"
                WHERE supplier_id=? AND menu_code=?
                """, Long.class, supplierId, menuCode);
        UUID newMenuId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierMenu" (
                    menu_id, supplier_id, offering_id, service_id, activity_id, menu_code, menu_name,
                    version, status, effective_from, effective_to, evidence
                )
                SELECT ?, supplier_id, offering_id, service_id, activity_id, menu_code, menu_name,
                       ?, 'DRAFT', effective_from, effective_to, evidence
                FROM "SupplierMenu" WHERE menu_id=?
                """, newMenuId, nextVer == null ? 1L : nextVer, sourceMenuId);
        jdbc.update("""
                INSERT INTO "SupplierMenuItem" (
                    menu_item_id, menu_id, product_id, item_code, display_name, portion_description,
                    unit_code, unit_cost_vnd, reference_sale_price_vnd, currency,
                    tax_code, tax_included, enabled, evidence
                )
                SELECT gen_random_uuid(), ?, product_id, item_code, display_name, portion_description,
                       unit_code, unit_cost_vnd, reference_sale_price_vnd, currency,
                       tax_code, tax_included, enabled, evidence
                FROM "SupplierMenuItem" WHERE menu_id=?
                """, newMenuId, sourceMenuId);
        jdbc.update("""
                INSERT INTO "SupplierMenuProgramItem" (menu_id, offering_id, sort_order)
                SELECT ?, offering_id, sort_order
                FROM "SupplierMenuProgramItem" WHERE menu_id=?
                """, newMenuId, sourceMenuId);
        return readMenu(supplierId, newMenuId);
    }

    @Transactional
    public MenuView activateMenu(UUID supplierId, UUID menuId, Long expectedVersion) {
        requireSupplierExists(supplierId);
        var row = lockMenuRow(supplierId, menuId);
        String status = String.valueOf(row.get("status"));
        long currentVer = ((Number) row.get("version")).longValue();
        if ("RETIRED".equals(status)) {
            throw conflict("SUPPLIER_MENU_RETIRED", "Không thể kích hoạt menu đã RETIRED.");
        }
        if ("ESTIMATE".equals(status)) {
            throw invalid("SUPPLIER_MENU_ESTIMATE_NOT_ACTIVATABLE",
                    "Menu dự toán ESTIMATE không thể tự kích hoạt; phải gắn offering hợp đồng ACTIVE và kiểm tra mặt hàng.");
        }
        if (expectedVersion != null && expectedVersion != currentVer) {
            throw conflict("SUPPLIER_MENU_VERSION_STALE", "Phiên bản menu đã thay đổi.");
        }
        var sRow = jdbc.queryForMap("""
                SELECT s.status, s.verification_status, COALESCE(s.supplier_type,'') AS supplier_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id) AS is_internal_ship
                FROM "Supplier" s WHERE s.supplier_id=?
                """, supplierId);
        if (!"ACTIVE".equals(sRow.get("status")) || !"VERIFIED".equals(sRow.get("verification_status"))
                || Set.of("CASMS_SIMULATION_ONLY", "INTERNAL_SHIP", "INTERNAL_FLEET", "UNRESOLVED_SOURCE")
                        .contains(String.valueOf(sRow.get("supplier_type")))
                || Boolean.TRUE.equals(sRow.get("is_internal_ship"))) {
            throw invalid("SUPPLIER_MENU_SUPPLIER_NOT_VERIFIED",
                    "Nhà cung cấp phải ở trạng thái ACTIVE và VERIFIED trước khi kích hoạt menu.");
        }
        UUID offeringId = (UUID) row.get("offering_id");
        UUID serviceId = (UUID) row.get("service_id");
        UUID activityId = (UUID) row.get("activity_id");
        if (offeringId == null) {
            throw invalid("SUPPLIER_MENU_OFFERING_REQUIRED",
                    "Menu phải gắn offering hợp đồng ACTIVE trước khi kích hoạt.");
        }
        Context ctx = resolveAndValidateContext(supplierId, offeringId, serviceId, activityId, true);

        var items = jdbc.queryForList("""
                SELECT i.menu_item_id, i.item_code, i.product_id, p.status::text AS product_status,
                       i.unit_cost_vnd, i.reference_sale_price_vnd, i.tax_code, i.enabled, i.evidence
                FROM "SupplierMenuItem" i
                JOIN "Product" p ON p.product_id=i.product_id
                WHERE i.menu_id=?
                """, menuId);
        long enabledProductCount = items.stream().filter(i -> Boolean.TRUE.equals(i.get("enabled"))).count();
        Integer programItemCountObj = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"SupplierMenuProgramItem\" WHERE menu_id=?", Integer.class, menuId);
        int programItemCount = programItemCountObj == null ? 0 : programItemCountObj;

        if ("SERVICE_ONLY".equals(ctx.fulfillmentMode())) {
            if (!items.isEmpty()) {
                throw invalid("SUPPLIER_MENU_PRODUCT_NOT_ALLOWED_FOR_SERVICE_ONLY",
                        "Menu SERVICE_ONLY không được chứa sản phẩm bán lẻ.");
            }
            if (programItemCount == 0) {
                throw invalid("SUPPLIER_MENU_PROGRAM_ITEMS_REQUIRED",
                        "Danh mục SERVICE_ONLY phải có ít nhất một offering dịch vụ/hoạt động.");
            }
        } else if ("MENU_ONLY".equals(ctx.fulfillmentMode())) {
            if (enabledProductCount == 0) {
                throw invalid("SUPPLIER_MENU_NO_ENABLED_ITEMS", "Menu MENU_ONLY phải có ít nhất một mặt hàng đang bật.");
            }
        } else {
            if (enabledProductCount == 0 && programItemCount == 0) {
                throw invalid("SUPPLIER_MENU_NO_ENABLED_ITEMS", "Menu phải có ít nhất một dịch vụ/hoạt động hoặc mặt hàng đang bật.");
            }
        }

        for (var i : items) {
            if (!Boolean.TRUE.equals(i.get("enabled"))) continue;
            if (!"ACTIVE".equals(i.get("product_status"))) {
                throw invalid("SUPPLIER_MENU_PRODUCT_INACTIVE",
                        "Sản phẩm của mục " + i.get("item_code") + " chưa ở trạng thái ACTIVE.");
            }
            BigDecimal cost = (BigDecimal) i.get("unit_cost_vnd");
            BigDecimal price = (BigDecimal) i.get("reference_sale_price_vnd");
            if (cost == null || cost.signum() < 0 || price == null || price.signum() <= 0) {
                throw invalid("SUPPLIER_MENU_ITEM_PRICE_INVALID", "Giá vốn/giá bán tham chiếu không hợp lệ.");
            }
            String taxCode = i.get("tax_code") == null ? null : String.valueOf(i.get("tax_code")).trim();
            if (taxCode != null && !taxCode.isEmpty()) {
                requireValidTaxCode(taxCode);
            }
        }
        jdbc.update("UPDATE \"SupplierMenu\" SET status='ACTIVE' WHERE menu_id=?", menuId);
        return readMenu(supplierId, menuId);
    }

    @Transactional
    public MenuView retireMenu(UUID supplierId, UUID menuId) {
        requireSupplierExists(supplierId);
        lockMenuRow(supplierId, menuId);
        jdbc.update("UPDATE \"SupplierMenu\" SET status='RETIRED' WHERE supplier_id=? AND menu_id=?", supplierId, menuId);
        return readMenu(supplierId, menuId);
    }

    private Context resolveAndValidateContext(UUID supplierId, UUID offeringId, UUID serviceId, UUID activityId,
                                              boolean requireActiveContract) {
        UUID resolvedService = serviceId;
        UUID resolvedActivity = activityId;
        String fulfillmentMode = null;

        if (offeringId != null) {
            var rows = jdbc.queryForList("""
                    SELECT k.supplier_id, k.status AS contract_status, o.service_id, o.activity_id,
                           o.fulfillment_mode, o.retired_at
                    FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                    WHERE o.offering_id=?
                    """, offeringId);
            if (rows.isEmpty()) throw invalid("SUPPLIER_MENU_OFFERING_NOT_FOUND", "Không tìm thấy offering.");
            var o = rows.getFirst();
            if (!supplierId.equals(o.get("supplier_id"))) {
                throw invalid("SUPPLIER_MENU_OFFERING_SUPPLIER_MISMATCH", "Offering không thuộc nhà cung cấp này.");
            }
            if (o.get("retired_at") != null) {
                throw invalid("SUPPLIER_MENU_OFFERING_RETIRED", "Offering đã ngừng áp dụng, không thể gắn menu mới.");
            }
            UUID offSvc = (UUID) o.get("service_id");
            UUID offAct = (UUID) o.get("activity_id");
            if (offSvc == null && offAct == null) {
                throw invalid("SUPPLIER_MENU_OFFERING_CONTEXT_INVALID",
                        "Offering không thuộc phạm vi dịch vụ onboard hoặc hoạt động onboard.");
            }
            if (resolvedService == null && resolvedActivity == null) {
                resolvedService = offSvc;
                resolvedActivity = offAct;
            } else {
                if (resolvedService != null && !resolvedService.equals(offSvc)) {
                    throw invalid("SUPPLIER_MENU_OFFERING_SERVICE_MISMATCH", "Offering không khớp với dịch vụ của menu.");
                }
                if (resolvedActivity != null && !resolvedActivity.equals(offAct)) {
                    throw invalid("SUPPLIER_MENU_OFFERING_ACTIVITY_MISMATCH", "Offering không khớp với hoạt động của menu.");
                }
            }
            if (requireActiveContract && !"ACTIVE".equals(o.get("contract_status"))) {
                throw invalid("SUPPLIER_MENU_CONTRACT_NOT_ACTIVE", "Hợp đồng của offering phải ACTIVE.");
            }
            fulfillmentMode = o.get("fulfillment_mode") == null ? "SERVICE_ONLY" : String.valueOf(o.get("fulfillment_mode"));
        }

        if ((resolvedService == null) == (resolvedActivity == null)) {
            throw invalid("SUPPLIER_MENU_CONTEXT_INVALID",
                    "Menu phải gắn đúng một ngữ cảnh: dịch vụ (serviceId) hoặc hoạt động (activityId).");
        }
        requireMenuCapability(supplierId, resolvedService, resolvedActivity);
        if (resolvedService != null) requireServiceExists(resolvedService);
        if (resolvedActivity != null) requireActivityCatalogExists(resolvedActivity);
        return new Context(resolvedService, resolvedActivity, offeringId, fulfillmentMode);
    }

    private void requireMenuCapability(UUID supplierId, UUID serviceId, UUID activityId) {
        String requiredCap = serviceId != null ? "ONBOARD_SERVICE" : "ONBOARD_ACTIVITY";
        boolean hasCap = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "SupplierCapability"
                    WHERE supplier_id=? AND capability=?
                )
                """, Boolean.class, supplierId, requiredCap));
        if (!hasCap) {
            throw invalid("SUPPLIER_MENU_CAPABILITY_MISSING",
                    "Nhà cung cấp không có năng lực " + requiredCap + " để quản lý danh mục/menu này.");
        }
    }

    private void writeProgramItems(UUID supplierId, UUID menuId, Context ctx, List<ProgramItemInput> items) {
        jdbc.update("DELETE FROM \"SupplierMenuProgramItem\" WHERE menu_id=?", menuId);
        Set<UUID> seen = new HashSet<>();
        int idx = 0;
        for (ProgramItemInput item : items) {
            if (item == null || item.offeringId() == null) {
                throw invalid("SUPPLIER_MENU_PROGRAM_ITEM_INVALID", "Thiếu offeringId trong danh mục dịch vụ/hoạt động.");
            }
            if (!seen.add(item.offeringId())) continue;
            var rows = jdbc.queryForList("""
                    SELECT k.supplier_id, o.service_id, o.activity_id, o.retired_at
                    FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                    WHERE o.offering_id=?
                    """, item.offeringId());
            if (rows.isEmpty()) throw invalid("SUPPLIER_MENU_OFFERING_NOT_FOUND", "Offering không tồn tại.");
            var r = rows.getFirst();
            if (!supplierId.equals(r.get("supplier_id"))) {
                throw invalid("SUPPLIER_MENU_OFFERING_SUPPLIER_MISMATCH", "Offering không thuộc nhà cung cấp này.");
            }
            if (r.get("retired_at") != null) {
                throw invalid("SUPPLIER_MENU_OFFERING_RETIRED", "Offering đã ngừng áp dụng.");
            }
            if (ctx.serviceId() != null && r.get("service_id") == null) {
                throw invalid("SUPPLIER_MENU_OFFERING_SERVICE_MISMATCH", "Menu dịch vụ chỉ liên kết offering dịch vụ.");
            }
            if (ctx.activityId() != null && r.get("activity_id") == null) {
                throw invalid("SUPPLIER_MENU_OFFERING_ACTIVITY_MISMATCH", "Menu hoạt động chỉ liên kết offering hoạt động.");
            }
            int order = item.sortOrder() == null ? idx : Math.max(0, item.sortOrder());
            jdbc.update("INSERT INTO \"SupplierMenuProgramItem\" (menu_id, offering_id, sort_order) VALUES (?, ?, ?)",
                    menuId, item.offeringId(), order);
            idx++;
        }
    }

    private void writeMenuItems(UUID menuId, List<MenuItemInput> items, boolean requireActiveProduct) {
        Set<String> seenItemCodes = new HashSet<>();
        for (MenuItemInput item : items) {
            validateItemInput(item, seenItemCodes, requireActiveProduct);
        }
        jdbc.update("DELETE FROM \"SupplierMenuItem\" WHERE menu_id=?", menuId);
        for (MenuItemInput item : items) {
            jdbc.update("""
                    INSERT INTO "SupplierMenuItem" (
                        menu_item_id, menu_id, product_id, item_code, display_name, portion_description,
                        unit_code, unit_cost_vnd, reference_sale_price_vnd, currency,
                        tax_code, tax_included, enabled, evidence
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'VND', ?, ?, ?, ?)
                    """,
                    UUID.randomUUID(), menuId, item.productId(), item.itemCode().trim(),
                    item.displayName().trim(), item.portionDescription().trim(),
                    item.unitCode().trim().toUpperCase(Locale.ROOT),
                    item.unitCostVnd(), item.referenceSalePriceVnd(),
                    blankToNull(item.taxCode()), item.taxIncluded(),
                    item.enabled() == null || item.enabled(), item.evidence().trim());
        }
    }

    private void validateItemInput(MenuItemInput item, Set<String> seenCodes, boolean requireActiveProduct) {
        if (item == null || item.productId() == null) {
            throw invalid("SUPPLIER_MENU_ITEM_PRODUCT_REQUIRED", "Mỗi dòng menu phải gắn productId hợp lệ.");
        }
        if (item.itemCode() == null || item.itemCode().isBlank()) {
            throw invalid("SUPPLIER_MENU_ITEM_CODE_REQUIRED", "Thiếu mã mặt hàng trong menu.");
        }
        if (!seenCodes.add(item.itemCode().trim().toUpperCase(Locale.ROOT))) {
            throw invalid("SUPPLIER_MENU_ITEM_CODE_DUPLICATE", "Trùng mã mặt hàng " + item.itemCode() + " trong menu.");
        }
        if (item.displayName() == null || item.displayName().isBlank()
                || item.portionDescription() == null || item.portionDescription().isBlank()
                || item.unitCode() == null || item.unitCode().isBlank()
                || item.evidence() == null || item.evidence().isBlank()) {
            throw invalid("SUPPLIER_MENU_ITEM_FIELDS_REQUIRED", "Thiếu tên hiển thị, khẩu phần, đơn vị hoặc căn cứ.");
        }
        if (item.unitCostVnd() == null || item.unitCostVnd().signum() < 0
                || item.referenceSalePriceVnd() == null || item.referenceSalePriceVnd().signum() <= 0) {
            throw invalid("SUPPLIER_MENU_ITEM_PRICE_INVALID", "Giá vốn (>=0) và giá bán tham chiếu (>0) không hợp lệ.");
        }
        var pRows = jdbc.queryForList("SELECT status::text AS status FROM \"Product\" WHERE product_id=?", item.productId());
        if (pRows.isEmpty()) {
            throw invalid("SUPPLIER_MENU_PRODUCT_NOT_FOUND", "Sản phẩm không tồn tại.");
        }
        if (requireActiveProduct && !"ACTIVE".equals(pRows.getFirst().get("status"))) {
            throw invalid("SUPPLIER_MENU_PRODUCT_INACTIVE", "Sản phẩm chưa ở trạng thái ACTIVE.");
        }
        String taxCode = blankToNull(item.taxCode());
        if (taxCode != null) {
            requireValidTaxCode(taxCode);
        }
    }

    private void requireValidTaxCode(String taxCode) {
        boolean ok = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"TaxRateCatalog\" WHERE tax_code=? AND active)",
                Boolean.class, taxCode));
        if (!ok) {
            throw invalid("SUPPLIER_MENU_TAX_CODE_INVALID", "Mã thuế " + taxCode + " không có trong TaxRateCatalog đang hoạt động.");
        }
    }

    private void validateMenuInput(MenuInput input, boolean creating) {
        if (input == null) throw invalid("SUPPLIER_MENU_INVALID", "Thiếu thông tin menu.");
        if (input.offeringId() == null && input.serviceId() == null && input.activityId() == null) {
            throw invalid("SUPPLIER_MENU_CONTEXT_REQUIRED", "Cần chọn offeringId hoặc serviceId/activityId.");
        }
        if (input.menuName() == null || input.menuName().isBlank()) {
            throw invalid("SUPPLIER_MENU_NAME_REQUIRED", "Tên menu không được để trống.");
        }
        if (input.effectiveFrom() == null) {
            throw invalid("SUPPLIER_MENU_DATES_REQUIRED", "Thiếu ngày hiệu lực của menu.");
        }
        if (input.effectiveTo() != null && input.effectiveTo().isBefore(input.effectiveFrom())) {
            throw invalid("SUPPLIER_MENU_DATES_INVALID", "effectiveTo không được trước effectiveFrom.");
        }
        if (input.evidence() == null || input.evidence().isBlank()) {
            throw invalid("SUPPLIER_MENU_EVIDENCE_REQUIRED", "Thiếu căn cứ/chứng cứ menu.");
        }
    }

    private Map<String, Object> lockMenuRow(UUID supplierId, UUID menuId) {
        var rows = jdbc.queryForList("""
                SELECT menu_id, menu_code, service_id, activity_id, offering_id, version, status
                FROM "SupplierMenu"
                WHERE supplier_id=? AND menu_id=? FOR UPDATE
                """, supplierId, menuId);
        if (rows.isEmpty()) throw new ResourceNotFoundException("SupplierMenu", menuId);
        return rows.getFirst();
    }

    private MenuView readMenu(UUID supplierId, UUID menuId) {
        List<MenuItemView> items = jdbc.query("""
                SELECT i.menu_item_id, i.menu_id, i.product_id, p.product_code,
                       i.item_code, i.display_name, i.portion_description, i.unit_code,
                       i.unit_cost_vnd, i.reference_sale_price_vnd, i.currency,
                       i.tax_code, i.tax_included, i.enabled, i.evidence
                FROM "SupplierMenuItem" i
                JOIN "Product" p ON p.product_id=i.product_id
                WHERE i.menu_id=?
                ORDER BY i.item_code, i.menu_item_id
                """, (rs, idx) -> new MenuItemView(
                rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8),
                rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getString(11),
                rs.getString(12), rs.getBoolean(13), rs.getBoolean(14), rs.getString(15)
        ), menuId);

        List<ProgramItemView> programItems = jdbc.query("""
                SELECT pi.offering_id, o.offering_code, o.service_id, o.activity_id,
                       o.fulfillment_mode, o.unit_cost, o.currency, o.unit, pi.sort_order
                FROM "SupplierMenuProgramItem" pi
                JOIN "SupplierContractOffering" o ON o.offering_id=pi.offering_id
                WHERE pi.menu_id=?
                ORDER BY pi.sort_order, o.offering_code
                """, (rs, idx) -> new ProgramItemView(
                rs.getObject(1, UUID.class), rs.getString(2),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class),
                rs.getString(5), rs.getBigDecimal(6), rs.getString(7), rs.getString(8),
                rs.getInt(9)
        ), menuId);

        return jdbc.query("""
                SELECT m.menu_id, m.supplier_id, s.supplier_name, m.offering_id,
                       m.service_id, sv.service_code, sv.service_name,
                       m.activity_id, act.activity_code, act.activity_name,
                       m.menu_code, m.menu_name, m.version, m.status,
                       m.effective_from, m.effective_to, m.evidence, m.created_at,
                       EXISTS (
                           SELECT 1 FROM "MasterDataSourceEvidence" e
                           WHERE e.entity_kind='PLAN_MENU' AND e.source_kind='ESTIMATE' AND e.entity_code=m.menu_code
                       ) AS has_plan_marker
                FROM "SupplierMenu" m
                JOIN "Supplier" s ON s.supplier_id=m.supplier_id
                LEFT JOIN "Service" sv ON sv.service_id=m.service_id
                LEFT JOIN "OnboardActivity" act ON act.onboard_activity_id=m.activity_id
                WHERE m.supplier_id=? AND m.menu_id=?
                """, (rs, idx) -> {
            String st = rs.getString(14);
            UUID offId = rs.getObject(4, UUID.class);
            boolean opReady = "ACTIVE".equals(st);
            boolean planReady = opReady || (rs.getBoolean(19) && offId != null && (!items.isEmpty() || !programItems.isEmpty()));
            List<String> blockers = opReady ? List.of() : List.of("MENU_NOT_ACTIVE");
            return new MenuView(
                    rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                    offId,
                    rs.getObject(5, UUID.class), rs.getString(6), rs.getString(7),
                    rs.getObject(8, UUID.class), rs.getString(9), rs.getString(10),
                    rs.getString(11), rs.getString(12),
                    rs.getLong(13), st,
                    rs.getObject(15, LocalDate.class), rs.getObject(16, LocalDate.class),
                    rs.getString(17),
                    rs.getTimestamp(18) == null ? null : rs.getTimestamp(18).toInstant(),
                    items, programItems, planReady, opReady, "ESTIMATE".equals(st) ? "ESTIMATE" : "OPERATIONAL", blockers);
        }, supplierId, menuId).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("SupplierMenu", menuId));
    }

    private void requireSupplierExists(UUID supplierId) {
        if (jdbc.queryForList("SELECT supplier_id FROM \"Supplier\" WHERE supplier_id=?", UUID.class, supplierId).isEmpty()) {
            throw new ResourceNotFoundException("Supplier", supplierId);
        }
    }

    private void requireServiceExists(UUID serviceId) {
        if (jdbc.queryForList("SELECT service_id FROM \"Service\" WHERE service_id=?", UUID.class, serviceId).isEmpty()) {
            throw new ResourceNotFoundException("Service", serviceId);
        }
    }

    private void requireActivityCatalogExists(UUID activityId) {
        if (jdbc.queryForList(
                "SELECT onboard_activity_id FROM \"OnboardActivity\" WHERE onboard_activity_id=? AND catalog_entry",
                UUID.class, activityId).isEmpty()) {
            throw new ResourceNotFoundException("OnboardActivity catalog", activityId);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static BusinessException invalid(String code, String msg) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code, msg);
    }

    private static BusinessException conflict(String code, String msg) {
        return new BusinessException(HttpStatus.CONFLICT, code, msg);
    }
}
