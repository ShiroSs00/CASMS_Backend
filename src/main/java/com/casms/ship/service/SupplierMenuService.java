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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SupplierMenuService {
    private final JdbcTemplate jdbc;

    public record MenuItemView(UUID menuItemId, UUID menuId, UUID productId, String productCode,
                               String itemCode, String displayName, String portionDescription, String unitCode,
                               BigDecimal unitCostVnd, BigDecimal referenceSalePriceVnd, String currency,
                               String taxCode, boolean taxIncluded, boolean enabled, String evidence) {}

    public record MenuView(UUID menuId, UUID supplierId, String supplierName, UUID offeringId,
                           UUID serviceId, String serviceCode, String serviceName,
                           String menuCode, String menuName, long version, String status,
                           LocalDate effectiveFrom, LocalDate effectiveTo, String evidence,
                           Instant createdAt, List<MenuItemView> items,
                           boolean planningReady, boolean operationalReady, String dataOrigin,
                           List<String> operationalBlockers) {}

    public record MenuInput(UUID offeringId, UUID serviceId, String menuCode, String menuName,
                            LocalDate effectiveFrom, LocalDate effectiveTo, String evidence,
                            Long expectedVersion) {}

    public record MenuItemInput(UUID productId, String itemCode, String displayName,
                                String portionDescription, String unitCode,
                                BigDecimal unitCostVnd, BigDecimal referenceSalePriceVnd,
                                String taxCode, boolean taxIncluded, Boolean enabled, String evidence) {}

    @Transactional(readOnly = true)
    public List<MenuView> listMenus(UUID supplierId, UUID serviceId, String menuCode, String status) {
        requireSupplierExists(supplierId);
        StringBuilder sql = new StringBuilder("SELECT menu_id FROM \"SupplierMenu\" WHERE supplier_id=?");
        List<Object> params = new ArrayList<>();
        params.add(supplierId);
        if (serviceId != null) { sql.append(" AND service_id=?"); params.add(serviceId); }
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
        requireServiceExists(input.serviceId());
        if (input.offeringId() != null) {
            validateOffering(supplierId, input.offeringId(), input.serviceId(), false);
        }
        String code = input.menuCode().trim();
        Long nextVer = jdbc.queryForObject("""
                SELECT COALESCE(MAX(version), 0) + 1 FROM "SupplierMenu"
                WHERE supplier_id=? AND menu_code=?
                """, Long.class, supplierId, code);
        UUID menuId = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO "SupplierMenu" (
                        menu_id, supplier_id, offering_id, service_id, menu_code, menu_name,
                        version, status, effective_from, effective_to, evidence
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?)
                    """,
                    menuId, supplierId, input.offeringId(), input.serviceId(),
                    code, input.menuName().trim(), nextVer == null ? 1L : nextVer,
                    Date.valueOf(input.effectiveFrom()),
                    input.effectiveTo() == null ? null : Date.valueOf(input.effectiveTo()),
                    input.evidence().trim());
        } catch (DataIntegrityViolationException e) {
            throw conflict("SUPPLIER_MENU_CONFLICT", "Phiên bản menu đã tồn tại.");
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
                    "Menu ở trạng thái " + status + " là bất biến. Vui lòng tạo version mới.");
        }
        if (input.expectedVersion() != null && input.expectedVersion() != currentVer) {
            throw conflict("SUPPLIER_MENU_VERSION_STALE", "Phiên bản menu đã thay đổi.");
        }
        UUID serviceId = input.serviceId() != null ? input.serviceId() : (UUID) row.get("service_id");
        requireServiceExists(serviceId);
        if (input.offeringId() != null) {
            validateOffering(supplierId, input.offeringId(), serviceId, false);
        }
        jdbc.update("""
                UPDATE "SupplierMenu"
                SET offering_id=?, service_id=?, menu_name=?, effective_from=?, effective_to=?,
                    evidence=?, status=CASE WHEN status='ESTIMATE' THEN 'DRAFT' ELSE status END
                WHERE supplier_id=? AND menu_id=?
                """,
                input.offeringId(), serviceId, input.menuName().trim(),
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
        if (items == null || items.isEmpty()) {
            throw invalid("SUPPLIER_MENU_ITEMS_REQUIRED", "Menu cần ít nhất một mặt hàng.");
        }
        Set<String> seenItemCodes = new HashSet<>();
        for (MenuItemInput item : items) {
            validateItemInput(item, seenItemCodes, false);
        }
        // Check if any existing menu_item_id is referenced by CruiseSupplierMenuItem (keep safe if draft)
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
        if ("ESTIMATE".equals(status)) {
            jdbc.update("UPDATE \"SupplierMenu\" SET status='DRAFT' WHERE menu_id=?", menuId);
        }
        return readMenu(supplierId, menuId);
    }

    @Transactional
    public MenuView createNewVersion(UUID supplierId, UUID sourceMenuId) {
        requireSupplierExists(supplierId);
        var src = lockMenuRow(supplierId, sourceMenuId);
        String menuCode = String.valueOf(src.get("menu_code"));
        Long nextVer = jdbc.queryForObject("""
                SELECT COALESCE(MAX(version), 0) + 1 FROM "SupplierMenu"
                WHERE supplier_id=? AND menu_code=?
                """, Long.class, supplierId, menuCode);
        UUID newMenuId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierMenu" (
                    menu_id, supplier_id, offering_id, service_id, menu_code, menu_name,
                    version, status, effective_from, effective_to, evidence
                )
                SELECT ?, supplier_id, offering_id, service_id, menu_code, menu_name,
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
        // Verify supplier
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
        if (offeringId == null) {
            throw invalid("SUPPLIER_MENU_OFFERING_REQUIRED",
                    "Menu phải gắn offering hợp đồng ACTIVE trước khi kích hoạt.");
        }
        validateOffering(supplierId, offeringId, serviceId, true);

        var items = jdbc.queryForList("""
                SELECT i.menu_item_id, i.item_code, i.product_id, p.status::text AS product_status,
                       i.unit_cost_vnd, i.reference_sale_price_vnd, i.tax_code, i.enabled, i.evidence
                FROM "SupplierMenuItem" i
                JOIN "Product" p ON p.product_id=i.product_id
                WHERE i.menu_id=?
                """, menuId);
        long enabledCount = items.stream().filter(i -> Boolean.TRUE.equals(i.get("enabled"))).count();
        if (enabledCount == 0) {
            throw invalid("SUPPLIER_MENU_NO_ENABLED_ITEMS", "Menu phải có ít nhất một mặt hàng đang bật.");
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
        jdbc.update("UPDATE \"SupplierMenu\" SET status='RETIRED' WHERE menu_id=?", menuId);
        return readMenu(supplierId, menuId);
    }

    private void validateOffering(UUID supplierId, UUID offeringId, UUID serviceId, boolean requireActiveContract) {
        var rows = jdbc.queryForList("""
                SELECT k.supplier_id, k.status AS contract_status, o.service_id, o.fulfillment_mode
                FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE o.offering_id=?
                """, offeringId);
        if (rows.isEmpty()) throw invalid("SUPPLIER_MENU_OFFERING_NOT_FOUND", "Không tìm thấy offering hợp đồng.");
        var o = rows.getFirst();
        if (!supplierId.equals(o.get("supplier_id"))) {
            throw invalid("SUPPLIER_MENU_OFFERING_SUPPLIER_MISMATCH", "Offering không thuộc nhà cung cấp này.");
        }
        if (!serviceId.equals(o.get("service_id"))) {
            throw invalid("SUPPLIER_MENU_OFFERING_SERVICE_MISMATCH", "Offering không khớp serviceId của menu.");
        }
        String fm = String.valueOf(o.get("fulfillment_mode"));
        if (!"MENU_ONLY".equals(fm) && !"HYBRID".equals(fm)) {
            throw invalid("SUPPLIER_MENU_OFFERING_MODE_INVALID",
                    "Offering phải có fulfillment_mode là MENU_ONLY hoặc HYBRID để gắn menu.");
        }
        if (requireActiveContract && !"ACTIVE".equals(o.get("contract_status"))) {
            throw invalid("SUPPLIER_MENU_CONTRACT_NOT_ACTIVE", "Hợp đồng của offering phải đang ACTIVE.");
        }
    }

    private void validateItemInput(MenuItemInput item, Set<String> seenCodes, boolean requireActiveProduct) {
        if (item == null || item.productId() == null) {
            throw invalid("SUPPLIER_MENU_ITEM_PRODUCT_REQUIRED", "Mỗi dòng menu phải gắn productId.");
        }
        if (item.itemCode() == null || item.itemCode().isBlank()) {
            throw invalid("SUPPLIER_MENU_ITEM_CODE_REQUIRED", "itemCode không được trống.");
        }
        String normCode = item.itemCode().trim().toUpperCase(Locale.ROOT);
        if (!seenCodes.add(normCode)) {
            throw invalid("SUPPLIER_MENU_ITEM_CODE_DUPLICATE", "Trùng itemCode trong cùng menu: " + item.itemCode());
        }
        if (item.displayName() == null || item.displayName().isBlank()
                || item.portionDescription() == null || item.portionDescription().isBlank()
                || item.unitCode() == null || item.unitCode().isBlank()
                || item.evidence() == null || item.evidence().isBlank()) {
            throw invalid("SUPPLIER_MENU_ITEM_FIELDS_REQUIRED",
                    "displayName, portionDescription, unitCode và evidence bắt buộc nhập.");
        }
        if (item.unitCostVnd() == null || item.unitCostVnd().signum() < 0
                || item.referenceSalePriceVnd() == null || item.referenceSalePriceVnd().signum() <= 0) {
            throw invalid("SUPPLIER_MENU_ITEM_PRICE_INVALID", "unitCostVnd >= 0 và referenceSalePriceVnd > 0.");
        }
        var prodRows = jdbc.queryForList("SELECT status::text AS status FROM \"Product\" WHERE product_id=?", item.productId());
        if (prodRows.isEmpty()) {
            throw invalid("SUPPLIER_MENU_PRODUCT_NOT_FOUND", "Không tìm thấy Product: " + item.productId());
        }
        if (requireActiveProduct && !"ACTIVE".equals(prodRows.getFirst().get("status"))) {
            throw invalid("SUPPLIER_MENU_PRODUCT_INACTIVE", "Product chưa ở trạng thái ACTIVE.");
        }
        if (item.taxCode() != null && !item.taxCode().isBlank()) {
            requireValidTaxCode(item.taxCode().trim());
        }
    }

    private void requireValidTaxCode(String taxCode) {
        boolean ok = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"TaxRateCatalog\" WHERE tax_code=? AND active)",
                Boolean.class, taxCode));
        if (!ok) {
            throw invalid("SUPPLIER_MENU_TAX_CODE_INVALID",
                    "Mã thuế '" + taxCode + "' không tồn tại hoặc không active trong TaxRateCatalog.");
        }
    }

    private void validateMenuInput(MenuInput input, boolean creating) {
        if (input == null) throw invalid("SUPPLIER_MENU_INVALID", "Thiếu dữ liệu menu.");
        if (creating && (input.menuCode() == null || input.menuCode().isBlank())) {
            throw invalid("SUPPLIER_MENU_CODE_REQUIRED", "menuCode không được trống.");
        }
        if (creating && input.serviceId() == null) {
            throw invalid("SUPPLIER_MENU_SERVICE_REQUIRED", "serviceId không được trống.");
        }
        if (input.menuName() == null || input.menuName().isBlank()) {
            throw invalid("SUPPLIER_MENU_NAME_REQUIRED", "menuName không được trống.");
        }
        if (input.effectiveFrom() == null || (input.effectiveTo() != null && !input.effectiveTo().isAfter(input.effectiveFrom()))) {
            throw invalid("SUPPLIER_MENU_DATES_INVALID", "Ngày hiệu lực menu không hợp lệ.");
        }
        if (input.evidence() == null || input.evidence().isBlank()) {
            throw invalid("SUPPLIER_MENU_EVIDENCE_REQUIRED", "Cần ghi rõ căn cứ/chứng cứ menu.");
        }
    }

    private Map<String, Object> lockMenuRow(UUID supplierId, UUID menuId) {
        var rows = jdbc.queryForList("""
                SELECT menu_id, menu_code, service_id, offering_id, version, status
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

        return jdbc.query("""
                SELECT m.menu_id, m.supplier_id, s.supplier_name, m.offering_id,
                       m.service_id, sv.service_code, sv.service_name,
                       m.menu_code, m.menu_name, m.version, m.status,
                       m.effective_from, m.effective_to, m.evidence, m.created_at,
                       EXISTS (
                           SELECT 1 FROM "MasterDataSourceEvidence" e
                           WHERE e.entity_kind='PLAN_MENU' AND e.source_kind='ESTIMATE' AND e.entity_code=m.menu_code
                       ) AS has_plan_marker
                FROM "SupplierMenu" m
                JOIN "Supplier" s ON s.supplier_id=m.supplier_id
                JOIN "Service" sv ON sv.service_id=m.service_id
                WHERE m.supplier_id=? AND m.menu_id=?
                """, (rs, idx) -> {
            String st = rs.getString(11);
            UUID offId = rs.getObject(4, UUID.class);
            boolean opReady = "ACTIVE".equals(st);
            boolean planReady = opReady || (rs.getBoolean(16) && offId != null && !items.isEmpty());
            List<String> blockers = opReady ? List.of() : List.of("MENU_NOT_ACTIVE");
            return new MenuView(
                    rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                    offId, rs.getObject(5, UUID.class),
                    rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                    rs.getLong(10), st,
                    rs.getObject(12, LocalDate.class), rs.getObject(13, LocalDate.class),
                    rs.getString(14),
                    rs.getTimestamp(15) == null ? null : rs.getTimestamp(15).toInstant(),
                    items, planReady, opReady, "ESTIMATE".equals(st) ? "ESTIMATE" : "OPERATIONAL", blockers);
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
