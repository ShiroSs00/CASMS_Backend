package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.staffing.AssignedCruiseManagers;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseSupplierMenuService {
    private final JdbcTemplate jdbc;
    private final CruiseWorkHandoffService handoffs;

    public record MenuOptionItem(UUID menuItemId, UUID productId, String productCode, String itemCode,
                                 String displayName, String portionDescription, String unitCode,
                                 BigDecimal unitCostVnd, BigDecimal referenceSalePriceVnd, String currency,
                                 String taxCode, boolean taxIncluded, boolean enabled) {}

    public record MenuOption(UUID menuId, String menuCode, String menuName, long version, String status,
                             LocalDate effectiveFrom, LocalDate effectiveTo, List<MenuOptionItem> items,
                             boolean planningReady, boolean operationalReady, String dataOrigin,
                             List<String> operationalBlockers) {
        public MenuOption(UUID menuId, String menuCode, String menuName, long version, String status,
                          LocalDate effectiveFrom, LocalDate effectiveTo, List<MenuOptionItem> items) {
            this(menuId, menuCode, menuName, version, status, effectiveFrom, effectiveTo, items,
                    true, "ACTIVE".equals(status), "ESTIMATE".equals(status) ? "ESTIMATE" : "OPERATIONAL",
                    "ACTIVE".equals(status) ? List.of() : List.of("MENU_NOT_ACTIVE"));
        }
    }

    public record SelectedMenuItemView(UUID selectionId, UUID supplyAssignmentId, UUID scheduleId,
                                       UUID serviceId, UUID supplierId, String supplierName,
                                       UUID offeringId, UUID menuId, String menuCode, long menuVersionSnapshot,
                                       UUID menuItemId, UUID productId, String productCode, String itemCode,
                                       String displayName, String portionDescription, String unitCode,
                                       BigDecimal unitCostSnapshotVnd, BigDecimal proposedSaleAmountVnd,
                                       String proposedSaleReason, Integer plannedQuantity, Integer stockLimit,
                                       String taxCode, boolean taxIncluded, long revision, String status,
                                       UUID areaId, UUID terminalId) {}

    public record MenuOptionsView(UUID cruiseId, UUID scheduleId, UUID serviceId,
                                  UUID assignmentId, long assignmentRevision,
                                  UUID supplierId, String supplierName, UUID offeringId,
                                  String fulfillmentMode,
                                  List<MenuOption> menus,
                                  List<SelectedMenuItemView> currentSelections) {}

    public record SelectionItemInput(UUID menuItemId, BigDecimal proposedSaleAmountVnd,
                                     String proposedSaleReason, Integer plannedQuantity, Integer stockLimit) {}

    public record SelectMenuInput(UUID assignmentId, UUID menuId, long expectedMenuVersion,
                                  long expectedAssignmentRevision, List<SelectionItemInput> items,
                                  Boolean allowPlanningEstimate) {
        public SelectMenuInput(UUID assignmentId, UUID menuId, long expectedMenuVersion,
                               long expectedAssignmentRevision, List<SelectionItemInput> items) {
            this(assignmentId, menuId, expectedMenuVersion, expectedAssignmentRevision, items, false);
        }
    }

    @Transactional(readOnly = true)
    public MenuOptionsView menuOptions(UUID cruiseId, UUID scheduleId, CasmsPrincipal actor) {
        return menuOptions(cruiseId, scheduleId, false, actor);
    }

    @Transactional(readOnly = true)
    public MenuOptionsView menuOptions(UUID cruiseId, UUID scheduleId, boolean includePlanning, CasmsPrincipal actor) {
        requireReadScope(cruiseId, actor);
        var assignRows = jdbc.queryForList("""
                SELECT a.assignment_id, a.revision, a.supplier_id, s.supplier_name, a.offering_id,
                       o.fulfillment_mode, ss.service_id, c.status::text AS cruise_status,
                       (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date,
                       ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret_date
                FROM "CruiseSupplyAssignment" a
                JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                WHERE a.cruise_id=? AND a.service_schedule_id=? AND a.status IN ('DRAFT','CONFIRMED')
                ORDER BY a.created_at DESC LIMIT 1
                """, cruiseId, scheduleId);
        if (assignRows.isEmpty()) {
            throw new ResourceNotFoundException("Service supply assignment for schedule", scheduleId);
        }
        var a = assignRows.getFirst();
        UUID assignmentId = (UUID) a.get("assignment_id");
        long assignmentRev = ((Number) a.get("revision")).longValue();
        UUID supplierId = (UUID) a.get("supplier_id");
        String supplierName = String.valueOf(a.get("supplier_name"));
        UUID offeringId = (UUID) a.get("offering_id");
        String fulfillmentMode = String.valueOf(a.get("fulfillment_mode"));
        UUID serviceId = (UUID) a.get("service_id");
        boolean allowPlan = includePlanning && "DRAFT".equals(String.valueOf(a.get("cruise_status")));
        java.sql.Date depDate = (java.sql.Date) a.get("dep_date");
        java.sql.Date retDate = (java.sql.Date) a.get("ret_date");

        List<Map<String, Object>> menuRows = jdbc.queryForList("""
                SELECT m.menu_id, m.menu_code, m.menu_name, m.version, m.status, m.effective_from, m.effective_to
                FROM "SupplierMenu" m
                WHERE m.supplier_id=? AND m.offering_id=? AND m.service_id=?
                  AND (
                      m.status='ACTIVE'
                      OR (? AND m.status='ESTIMATE' AND EXISTS (
                          SELECT 1 FROM "MasterDataSourceEvidence" e
                          WHERE e.entity_kind='PLAN_MENU' AND e.source_kind='ESTIMATE' AND e.entity_code=m.menu_code
                      ))
                  )
                  AND m.effective_from <= ?
                  AND (m.effective_to IS NULL OR m.effective_to >= ?)
                ORDER BY (m.status='ACTIVE') DESC, m.menu_code, m.version DESC
                """, supplierId, offeringId, serviceId, allowPlan, depDate, retDate);

        List<MenuOption> menus = new ArrayList<>();
        for (var m : menuRows) {
            UUID menuId = (UUID) m.get("menu_id");
            List<MenuOptionItem> items = jdbc.query("""
                    SELECT i.menu_item_id, i.product_id, p.product_code, i.item_code,
                           i.display_name, i.portion_description, i.unit_code,
                           i.unit_cost_vnd, i.reference_sale_price_vnd, i.currency,
                           i.tax_code, i.tax_included, i.enabled
                    FROM "SupplierMenuItem" i
                    JOIN "Product" p ON p.product_id=i.product_id
                    WHERE i.menu_id=? AND i.enabled AND p.status='ACTIVE'
                    ORDER BY i.item_code
                    """, (rs, idx) -> new MenuOptionItem(
                    rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                    rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                    rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10),
                    rs.getString(11), rs.getBoolean(12), rs.getBoolean(13)
            ), menuId);
            menus.add(new MenuOption(
                    menuId, String.valueOf(m.get("menu_code")), String.valueOf(m.get("menu_name")),
                    ((Number) m.get("version")).longValue(), String.valueOf(m.get("status")),
                    toLocalDate(m.get("effective_from")), toLocalDate(m.get("effective_to")), items));
        }

        List<SelectedMenuItemView> current = listSelectionsForAssignment(cruiseId, assignmentId);
        return new MenuOptionsView(cruiseId, scheduleId, serviceId, assignmentId, assignmentRev,
                supplierId, supplierName, offeringId, fulfillmentMode, menus, current);
    }

    @Transactional
    public List<SelectedMenuItemView> saveMenuSelection(UUID cruiseId, UUID scheduleId,
                                                        SelectMenuInput input, CasmsPrincipal actor) {
        if (!actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER) || !handoffs.mayConfigurePrograms(cruiseId, actor)) {
            throw forbidden("Chỉ ASM được phân công chương trình mới được chọn menu.");
        }
        if (jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id=? FOR UPDATE", UUID.class, cruiseId).isEmpty()
                || !handoffs.canChange(cruiseId)) {
            throw forbidden("Chuyến không ở trạng thái cho phép chỉnh sửa chương trình.");
        }
        if (input == null || input.assignmentId() == null || input.menuId() == null) {
            throw invalid("MENU_SELECTION_INVALID", "Thiếu assignmentId hoặc menuId.");
        }
        var assignRows = jdbc.queryForList("""
                SELECT a.assignment_id, a.revision, a.status, a.supplier_id, a.offering_id,
                       o.fulfillment_mode, ss.service_id,
                       (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date,
                       ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret_date
                FROM "CruiseSupplyAssignment" a
                JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                WHERE a.assignment_id=? AND a.cruise_id=? AND a.service_schedule_id=?
                FOR UPDATE OF a
                """, input.assignmentId(), cruiseId, scheduleId);
        if (assignRows.isEmpty()) {
            throw new ResourceNotFoundException("CruiseSupplyAssignment", input.assignmentId());
        }
        var a = assignRows.getFirst();
        if (!"DRAFT".equals(a.get("status"))) {
            throw conflict("MENU_ASSIGNMENT_NOT_DRAFT", "Chỉ được cập nhật menu khi phân công nguồn cung đang DRAFT.");
        }
        long currentAssignRev = ((Number) a.get("revision")).longValue();
        if (input.expectedAssignmentRevision() != currentAssignRev) {
            throw conflict("MENU_ASSIGNMENT_REVISION_STALE", "Phiên bản phân công nguồn cung đã thay đổi.");
        }
        String fulfillmentMode = String.valueOf(a.get("fulfillment_mode"));
        if ("SERVICE_ONLY".equals(fulfillmentMode)) {
            throw invalid("MENU_NOT_ALLOWED_FOR_SERVICE_ONLY",
                    "Offering này có fulfillment_mode=SERVICE_ONLY, không hỗ trợ bán theo menu.");
        }
        UUID supplierId = (UUID) a.get("supplier_id");
        UUID offeringId = (UUID) a.get("offering_id");
        UUID serviceId = (UUID) a.get("service_id");
        java.sql.Date depDate = (java.sql.Date) a.get("dep_date");
        java.sql.Date retDate = (java.sql.Date) a.get("ret_date");

        // Lock and verify ACTIVE menu (or verified PLAN_MENU ESTIMATE when allowPlanningEstimate=true on DRAFT cruise)
        var menuRows = jdbc.queryForList("""
                SELECT m.menu_id, m.menu_code, m.supplier_id, m.offering_id, m.service_id, m.version, m.status,
                       m.effective_from, m.effective_to
                FROM "SupplierMenu" m
                WHERE m.menu_id=? FOR SHARE OF m
                """, input.menuId());
        if (menuRows.isEmpty()) throw new ResourceNotFoundException("SupplierMenu", input.menuId());
        var m = menuRows.getFirst();
        String menuStatus = String.valueOf(m.get("status"));
        boolean planningMenuAllowed = Boolean.TRUE.equals(input.allowPlanningEstimate())
                && "ESTIMATE".equals(menuStatus)
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM "MasterDataSourceEvidence" e
                            WHERE e.entity_kind='PLAN_MENU' AND e.source_kind='ESTIMATE' AND e.entity_code=?
                        ) AND EXISTS (SELECT 1 FROM "Cruise" WHERE cruise_id=? AND status='DRAFT')
                        """, Boolean.class, String.valueOf(m.get("menu_code")), cruiseId));
        if (!"ACTIVE".equals(menuStatus) && !planningMenuAllowed) {
            throw invalid("MENU_NOT_ACTIVE", "Chỉ được chọn menu ở trạng thái ACTIVE.");
        }
        long menuVer = ((Number) m.get("version")).longValue();
        if (input.expectedMenuVersion() != menuVer) {
            throw conflict("MENU_VERSION_STALE", "Phiên bản menu đã thay đổi.");
        }
        if (!supplierId.equals(m.get("supplier_id")) || !offeringId.equals(m.get("offering_id"))
                || !serviceId.equals(m.get("service_id"))) {
            throw invalid("MENU_ASSIGNMENT_MISMATCH", "Menu không thuộc cùng nhà cung cấp, offering và dịch vụ.");
        }
        LocalDate effFrom = toLocalDate(m.get("effective_from"));
        LocalDate effTo = toLocalDate(m.get("effective_to"));
        LocalDate dep = depDate.toLocalDate();
        LocalDate ret = retDate.toLocalDate();
        if (effFrom == null || effFrom.isAfter(dep) || (effTo != null && effTo.isBefore(ret))) {
            throw invalid("MENU_EFFECTIVE_DATES_INVALID", "Menu không còn hiệu lực trong thời gian chuyến.");
        }

        List<SelectionItemInput> reqItems = input.items() == null ? List.of() : input.items();
        if ("MENU_ONLY".equals(fulfillmentMode) && reqItems.isEmpty()) {
            throw invalid("MENU_ITEMS_REQUIRED", "Offering MENU_ONLY phải chọn ít nhất một mặt hàng từ menu.");
        }

        // Load all valid enabled items of this single menu
        Map<UUID, Map<String, Object>> validMenuItems = new LinkedHashMap<>();
        for (var row : jdbc.queryForList("""
                SELECT i.menu_item_id, i.unit_cost_vnd, i.reference_sale_price_vnd, i.enabled, p.status::text AS p_status
                FROM "SupplierMenuItem" i
                JOIN "Product" p ON p.product_id=i.product_id
                WHERE i.menu_id=?
                """, input.menuId())) {
            validMenuItems.put((UUID) row.get("menu_item_id"), row);
        }

        Set<UUID> keepMenuItemIds = new HashSet<>();
        for (SelectionItemInput item : reqItems) {
            if (item == null || item.menuItemId() == null) {
                throw invalid("MENU_ITEM_INVALID", "menuItemId không được trống.");
            }
            if (!keepMenuItemIds.add(item.menuItemId())) {
                throw invalid("MENU_ITEM_DUPLICATE", "Trùng menuItemId trong danh sách chọn.");
            }
            var mi = validMenuItems.get(item.menuItemId());
            if (mi == null || !Boolean.TRUE.equals(mi.get("enabled")) || !"ACTIVE".equals(mi.get("p_status"))) {
                throw invalid("MENU_ITEM_UNAVAILABLE",
                        "Mặt hàng " + item.menuItemId() + " không thuộc menu này, đang tắt hoặc sản phẩm không ACTIVE.");
            }
            if (item.proposedSaleAmountVnd() == null || item.proposedSaleAmountVnd().signum() <= 0) {
                throw invalid("MENU_ITEM_PRICE_INVALID", "Giá bán đề xuất phải > 0.");
            }
            BigDecimal refPrice = (BigDecimal) mi.get("reference_sale_price_vnd");
            if (refPrice != null && item.proposedSaleAmountVnd().compareTo(refPrice) != 0
                    && (item.proposedSaleReason() == null || item.proposedSaleReason().isBlank())) {
                throw invalid("MENU_ITEM_PRICE_REASON_REQUIRED",
                        "Cần nhập lý do (proposedSaleReason) khi giá đề xuất khác giá tham chiếu.");
            }
            if (item.plannedQuantity() != null && item.plannedQuantity() < 0) {
                throw invalid("MENU_ITEM_QUANTITY_INVALID", "plannedQuantity phải >= 0.");
            }
            if (item.stockLimit() != null && item.stockLimit() < 0) {
                throw invalid("MENU_ITEM_STOCK_INVALID", "stockLimit phải >= 0.");
            }
        }

        // Safely cancel selections from other menus or removed items (never hard-delete to preserve history)
        List<UUID> existingItemIds = jdbc.queryForList("""
                SELECT menu_item_id FROM "CruiseSupplierMenuItem"
                WHERE supply_assignment_id=? AND status<>'CANCELLED'
                """, UUID.class, input.assignmentId());
        for (UUID existingMi : existingItemIds) {
            if (!keepMenuItemIds.contains(existingMi)) {
                jdbc.update("""
                        UPDATE "CruiseSupplierMenuItem"
                        SET status='CANCELLED', revision=revision+1
                        WHERE supply_assignment_id=? AND menu_item_id=? AND status<>'CANCELLED'
                        """, input.assignmentId(), existingMi);
            }
        }

        // Upsert selected items
        for (SelectionItemInput item : reqItems) {
            var mi = validMenuItems.get(item.menuItemId());
            BigDecimal unitCost = (BigDecimal) mi.get("unit_cost_vnd");
            String reason = item.proposedSaleReason() == null || item.proposedSaleReason().isBlank()
                    ? null : item.proposedSaleReason().trim();
            jdbc.update("""
                    INSERT INTO "CruiseSupplierMenuItem" (
                        selection_id, supply_assignment_id, menu_item_id,
                        proposed_sale_amount_vnd, unit_cost_snapshot_vnd, menu_version_snapshot,
                        proposed_sale_reason, planned_quantity, stock_limit, revision, status
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, 'DRAFT')
                    ON CONFLICT (supply_assignment_id, menu_item_id) DO UPDATE SET
                        proposed_sale_amount_vnd = EXCLUDED.proposed_sale_amount_vnd,
                        unit_cost_snapshot_vnd = EXCLUDED.unit_cost_snapshot_vnd,
                        menu_version_snapshot = EXCLUDED.menu_version_snapshot,
                        proposed_sale_reason = EXCLUDED.proposed_sale_reason,
                        planned_quantity = EXCLUDED.planned_quantity,
                        stock_limit = EXCLUDED.stock_limit,
                        status = 'DRAFT',
                        revision = "CruiseSupplierMenuItem".revision + 1
                    """,
                    UUID.randomUUID(), input.assignmentId(), item.menuItemId(),
                    item.proposedSaleAmountVnd(), unitCost, menuVer,
                    reason, item.plannedQuantity(), item.stockLimit());
        }

        jdbc.update("UPDATE \"CruiseSupplyAssignment\" SET revision=revision+1 WHERE assignment_id=?", input.assignmentId());
        return listSelectionsForAssignment(cruiseId, input.assignmentId());
    }

    @Transactional(readOnly = true)
    public MenuOptionsView activityMenuOptions(UUID cruiseId, UUID activityId, boolean includePlanning, CasmsPrincipal actor) {
        requireReadScope(cruiseId, actor);
        var assignRows = jdbc.queryForList("""
                SELECT a.assignment_id, a.revision AS assignment_revision, a.supplier_id, s.supplier_name, a.offering_id,
                       oa.source_activity_id AS catalog_activity_id, o.fulfillment_mode,
                       oa.start_time, oa.end_time, c.status AS cruise_status
                FROM "CruiseSupplyAssignment" a
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "OnboardActivity" oa ON oa.onboard_activity_id=a.activity_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                WHERE a.cruise_id=? AND a.activity_id=? AND a.status IN ('DRAFT','CONFIRMED')
                ORDER BY a.created_at DESC LIMIT 1
                """, cruiseId, activityId);
        if (assignRows.isEmpty()) {
            throw new ResourceNotFoundException("Active supply assignment for onboard activity", activityId);
        }
        var ar = assignRows.getFirst();
        UUID assignmentId = (UUID) ar.get("assignment_id");
        UUID supplierId = (UUID) ar.get("supplier_id");
        String supplierName = String.valueOf(ar.get("supplier_name"));
        UUID offeringId = (UUID) ar.get("offering_id");
        UUID catalogActivityId = (UUID) ar.get("catalog_activity_id");
        String fulfillmentMode = String.valueOf(ar.get("fulfillment_mode"));
        boolean allowPlan = includePlanning && "DRAFT".equals(String.valueOf(ar.get("cruise_status")));

        List<Map<String, Object>> menuRows = jdbc.queryForList("""
                SELECT m.menu_id, m.menu_code, m.menu_name, m.version, m.status, m.effective_from, m.effective_to
                FROM "SupplierMenu" m
                WHERE m.supplier_id=? AND m.offering_id=? AND m.activity_id=?
                  AND (m.status='ACTIVE' OR (? AND m.status='ESTIMATE'))
                ORDER BY (m.status='ACTIVE') DESC, m.menu_code, m.version DESC
                """, supplierId, offeringId, catalogActivityId, allowPlan);

        List<MenuOption> options = new ArrayList<>();
        for (var mr : menuRows) {
            UUID menuId = (UUID) mr.get("menu_id");
            String mStatus = String.valueOf(mr.get("status"));
            boolean opReady = "ACTIVE".equals(mStatus);
            List<MenuOptionItem> optItems = jdbc.query("""
                    SELECT i.menu_item_id, i.product_id, p.product_code, i.item_code,
                           i.display_name, i.portion_description, i.unit_code,
                           i.unit_cost_vnd, i.reference_sale_price_vnd, i.currency,
                           i.tax_code, i.tax_included, i.enabled
                    FROM "SupplierMenuItem" i
                    JOIN "Product" p ON p.product_id=i.product_id
                    WHERE i.menu_id=? AND i.enabled AND p.status='ACTIVE'
                    ORDER BY i.item_code, i.menu_item_id
                    """, (rs, idx) -> new MenuOptionItem(
                    rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                    rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                    rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10),
                    rs.getString(11), rs.getBoolean(12), rs.getBoolean(13)
            ), menuId);
            options.add(new MenuOption(
                    menuId, String.valueOf(mr.get("menu_code")), String.valueOf(mr.get("menu_name")),
                    ((Number) mr.get("version")).longValue(), mStatus,
                    toLocalDate(mr.get("effective_from")), toLocalDate(mr.get("effective_to")), optItems,
                    true, opReady, "ESTIMATE".equals(mStatus) ? "ESTIMATE" : "OPERATIONAL",
                    opReady ? List.of() : List.of("MENU_NOT_ACTIVE")));
        }
        List<SelectedMenuItemView> selected = listSelectionsForAssignment(cruiseId, assignmentId);
        long assignmentRev = ((Number) ar.get("assignment_revision")).longValue();
        return new MenuOptionsView(cruiseId, activityId, catalogActivityId, assignmentId, assignmentRev, supplierId, supplierName,
                offeringId, fulfillmentMode, options, selected);
    }

    @Transactional
    public List<SelectedMenuItemView> saveActivityMenuSelection(UUID cruiseId, UUID activityId,
                                                                SelectMenuInput input, CasmsPrincipal actor) {
        if (!handoffs.asmAssigned(cruiseId, actor, true) || !handoffs.canChange(cruiseId)) {
            throw forbidden("Tài khoản không có quyền cấu hình menu hoạt động cho chuyến này.");
        }
        if (input == null || input.assignmentId() == null || input.menuId() == null) {
            throw invalid("CRUISE_MENU_INPUT_INVALID", "Thiếu assignmentId hoặc menuId.");
        }
        var assignRows = jdbc.queryForList("""
                SELECT a.assignment_id, a.supplier_id, a.offering_id, a.status,
                       oa.source_activity_id AS catalog_activity_id, oa.start_time, oa.end_time,
                       o.fulfillment_mode, k.status AS contract_status, k.valid_from, k.valid_to,
                       s.status AS supplier_status, s.verification_status, c.status AS cruise_status
                FROM "CruiseSupplyAssignment" a
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "OnboardActivity" oa ON oa.onboard_activity_id=a.activity_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                WHERE a.assignment_id=? AND a.cruise_id=? AND a.activity_id=? AND a.status IN ('DRAFT','CONFIRMED')
                FOR UPDATE OF a
                """, input.assignmentId(), cruiseId, activityId);
        if (assignRows.isEmpty()) {
            throw new ResourceNotFoundException("CruiseSupplyAssignment for activity", input.assignmentId());
        }
        var ar = assignRows.getFirst();
        String mode = String.valueOf(ar.get("fulfillment_mode"));
        if ("SERVICE_ONLY".equals(mode)) {
            throw invalid("CRUISE_MENU_NOT_ALLOWED_FOR_SERVICE_ONLY",
                    "Offering hoạt động ở chế độ SERVICE_ONLY không dùng menu sản phẩm.");
        }
        boolean allowPlan = input.allowPlanningEstimate() && "DRAFT".equals(String.valueOf(ar.get("cruise_status")));
        var menuRows = jdbc.queryForList("""
                SELECT m.menu_id, m.supplier_id, m.offering_id, m.activity_id, m.version, m.status,
                       m.effective_from, m.effective_to
                FROM "SupplierMenu" m
                WHERE m.menu_id=?
                """, input.menuId());
        if (menuRows.isEmpty()) throw new ResourceNotFoundException("SupplierMenu", input.menuId());
        var mr = menuRows.getFirst();
        String mStatus = String.valueOf(mr.get("status"));
        if (!"ACTIVE".equals(mStatus) && !(allowPlan && "ESTIMATE".equals(mStatus))) {
            throw invalid("CRUISE_MENU_NOT_ACTIVE", "Menu phải ở trạng thái ACTIVE.");
        }
        long ver = ((Number) mr.get("version")).longValue();
        if (input.expectedMenuVersion() != ver) {
            throw conflict("CRUISE_MENU_VERSION_STALE", "Phiên bản menu không khớp.");
        }
        if (!ar.get("supplier_id").equals(mr.get("supplier_id"))
                || !ar.get("offering_id").equals(mr.get("offering_id"))
                || !ar.get("catalog_activity_id").equals(mr.get("activity_id"))) {
            throw invalid("CRUISE_MENU_SCOPE_MISMATCH", "Menu không khớp với nhà cung cấp, offering hoặc hoạt động đã chọn.");
        }
        List<SelectionItemInput> items = input.items() == null ? List.of() : input.items();
        if ("MENU_ONLY".equals(mode) && items.isEmpty()) {
            throw invalid("CRUISE_MENU_ITEMS_REQUIRED", "Offering MENU_ONLY phải chọn ít nhất một mặt hàng.");
        }
        Set<UUID> keepMenuItemIds = new HashSet<>();
        for (SelectionItemInput sel : items) {
            if (sel == null || sel.menuItemId() == null || sel.proposedSaleAmountVnd() == null
                    || sel.proposedSaleAmountVnd().signum() <= 0 || sel.plannedQuantity() <= 0) {
                throw invalid("CRUISE_MENU_ITEM_INVALID", "Thông tin mặt hàng menu không hợp lệ.");
            }
            var itemRows = jdbc.queryForList("""
                    SELECT i.menu_item_id, i.unit_cost_vnd, i.enabled, p.status::text AS product_status
                    FROM "SupplierMenuItem" i
                    JOIN "Product" p ON p.product_id=i.product_id
                    WHERE i.menu_item_id=? AND i.menu_id=?
                    """, sel.menuItemId(), input.menuId());
            if (itemRows.isEmpty()) {
                throw invalid("CRUISE_MENU_ITEM_NOT_IN_MENU", "Mặt hàng không thuộc menu đã chọn.");
            }
            var ir = itemRows.getFirst();
            if (!Boolean.TRUE.equals(ir.get("enabled")) || !"ACTIVE".equals(ir.get("product_status"))) {
                throw invalid("CRUISE_MENU_ITEM_DISABLED", "Mặt hàng hoặc sản phẩm không ở trạng thái ACTIVE.");
            }
            keepMenuItemIds.add(sel.menuItemId());
            BigDecimal cost = (BigDecimal) ir.get("unit_cost_vnd");
            jdbc.update("""
                    INSERT INTO "CruiseSupplierMenuItem" (
                        selection_id, supply_assignment_id, menu_item_id, menu_version_snapshot,
                        unit_cost_snapshot_vnd, proposed_sale_amount_vnd, proposed_sale_reason,
                        planned_quantity, stock_limit, status, revision
                    ) VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?, 'DRAFT', 1)
                    ON CONFLICT (supply_assignment_id, menu_item_id) DO UPDATE SET
                        menu_version_snapshot=EXCLUDED.menu_version_snapshot,
                        unit_cost_snapshot_vnd=EXCLUDED.unit_cost_snapshot_vnd,
                        proposed_sale_amount_vnd=EXCLUDED.proposed_sale_amount_vnd,
                        proposed_sale_reason=EXCLUDED.proposed_sale_reason,
                        planned_quantity=EXCLUDED.planned_quantity,
                        stock_limit=EXCLUDED.stock_limit,
                        status='DRAFT',
                        revision="CruiseSupplierMenuItem".revision + 1
                    """, input.assignmentId(), sel.menuItemId(), ver, cost,
                    sel.proposedSaleAmountVnd(),
                    sel.proposedSaleReason() == null ? null : sel.proposedSaleReason().trim(),
                    sel.plannedQuantity(), sel.stockLimit());
        }
        var existing = jdbc.queryForList(
                "SELECT menu_item_id FROM \"CruiseSupplierMenuItem\" WHERE supply_assignment_id=? AND status<>'CANCELLED'",
                UUID.class, input.assignmentId());
        for (UUID oldItemId : existing) {
            if (!keepMenuItemIds.contains(oldItemId)) {
                jdbc.update("""
                        UPDATE "CruiseSupplierMenuItem" SET status='CANCELLED', revision=revision+1
                        WHERE supply_assignment_id=? AND menu_item_id=?
                        """, input.assignmentId(), oldItemId);
            }
        }
        return listSelectionsForAssignment(cruiseId, input.assignmentId());
    }

    @Transactional(readOnly = true)
    public List<SelectedMenuItemView> listCruiseMenus(UUID cruiseId, CasmsPrincipal actor) {
        requireReadScope(cruiseId, actor);
        return listSelectionsForAssignment(cruiseId, null);
    }

    @Transactional
    public void cancelMenuSelectionsForAssignment(UUID supplyAssignmentId) {
        jdbc.update("""
                UPDATE "CruiseSupplierMenuItem"
                SET status='CANCELLED', revision=revision+1
                WHERE supply_assignment_id=? AND status<>'CANCELLED'
                """, supplyAssignmentId);
    }

    private List<SelectedMenuItemView> listSelectionsForAssignment(UUID cruiseId, UUID assignmentId) {
        StringBuilder sql = new StringBuilder("""
                SELECT cmi.selection_id, cmi.supply_assignment_id, COALESCE(a.service_schedule_id, a.activity_id),
                       COALESCE(ss.service_id, oa.source_activity_id), a.supplier_id, s.supplier_name, a.offering_id,
                       m.menu_id, m.menu_code, cmi.menu_version_snapshot,
                       cmi.menu_item_id, smi.product_id, p.product_code, smi.item_code,
                       smi.display_name, smi.portion_description, smi.unit_code,
                       cmi.unit_cost_snapshot_vnd, cmi.proposed_sale_amount_vnd,
                       cmi.proposed_sale_reason, cmi.planned_quantity, cmi.stock_limit,
                       smi.tax_code, smi.tax_included, cmi.revision, cmi.status,
                       COALESCE(a.area_id, oa.area_object_id, st.area_id, single_pl.area_id) AS area_id,
                       COALESCE(a.terminal_id, oa.pos_terminal_id, st.terminal_id, single_pl.terminal_id) AS terminal_id
                FROM "CruiseSupplierMenuItem" cmi
                JOIN "CruiseSupplyAssignment" a ON a.assignment_id=cmi.supply_assignment_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                LEFT JOIN "OnboardActivity" oa ON oa.onboard_activity_id=a.activity_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                JOIN "SupplierMenuItem" smi ON smi.menu_item_id=cmi.menu_item_id
                JOIN "SupplierMenu" m ON m.menu_id=smi.menu_id
                JOIN "Product" p ON p.product_id=smi.product_id
                LEFT JOIN "SupplierServiceStation" st
                    ON st.offering_id=a.offering_id AND st.ship_id=c.ship_id AND st.active
                LEFT JOIN LATERAL (
                    SELECT sp.area_id, aa.terminal_id
                    FROM "StaffingRequest" sr
                    JOIN "StaffingServicePlacement" sp ON sp.request_id=sr.request_id AND sp.service_id=ss.service_id
                    JOIN "StaffingActiveArea" aa ON aa.request_id=sr.request_id AND aa.area_id=sp.area_id
                    WHERE sr.cruise_id=a.cruise_id AND sr.status NOT IN ('CANCELLED','RETURNED')
                      AND ss.service_id IS NOT NULL
                      AND (SELECT count(*) FROM "CruiseSupplyAssignment" a2
                           JOIN "ServiceSchedule" ss2 ON ss2.service_schedule_id=a2.service_schedule_id
                           WHERE a2.cruise_id=a.cruise_id AND ss2.service_id=ss.service_id
                             AND a2.status IN ('DRAFT','CONFIRMED')) = 1
                    ORDER BY sr.requested_at DESC LIMIT 1
                ) single_pl ON a.area_id IS NULL AND oa.area_object_id IS NULL AND st.area_id IS NULL AND ss.service_id IS NOT NULL
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED') AND cmi.status<>'CANCELLED'
                  AND (ss.service_schedule_id IS NOT NULL OR oa.onboard_activity_id IS NOT NULL)
                """);
        List<Object> params = new ArrayList<>();
        params.add(cruiseId);
        if (assignmentId != null) {
            sql.append(" AND cmi.supply_assignment_id=?");
            params.add(assignmentId);
        }
        sql.append(" ORDER BY m.menu_code, smi.item_code, cmi.selection_id");
        return jdbc.query(sql.toString(), (rs, i) -> new SelectedMenuItemView(
                rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getString(6),
                rs.getObject(7, UUID.class), rs.getObject(8, UUID.class), rs.getString(9), rs.getLong(10),
                rs.getObject(11, UUID.class), rs.getObject(12, UUID.class), rs.getString(13), rs.getString(14),
                rs.getString(15), rs.getString(16), rs.getString(17),
                rs.getBigDecimal(18), rs.getBigDecimal(19), rs.getString(20),
                rs.getObject(21, Integer.class), rs.getObject(22, Integer.class),
                rs.getString(23), rs.getBoolean(24), rs.getLong(25), rs.getString(26),
                rs.getObject(27, UUID.class), rs.getObject(28, UUID.class)
        ), params.toArray());
    }

    private void requireReadScope(UUID cruiseId, CasmsPrincipal actor) {
        if (actor == null) throw forbidden("Yêu cầu đăng nhập.");
        if (actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER) && handoffs.mayReadPrograms(cruiseId, actor)) return;
        if (actor.hasRole(Role.CRUISE_MANAGER) && AssignedCruiseManagers.isCruiseCoordinator(jdbc, cruiseId, actor.getUserId())) return;
        if (actor.hasRole(Role.OPERATIONS_MANAGER)
                && (AssignedCruiseManagers.mayReadReceivedDossier(jdbc, cruiseId, actor.getUserId())
                    || Boolean.TRUE.equals(jdbc.queryForObject("SELECT " + AssignedCruiseManagers.exists("?", "?", "OPERATIONS_MANAGER"),
                        Boolean.class, cruiseId, actor.getUserId())))) return;
        if (actor.hasRole(Role.SHIP_MANAGER)
                && Boolean.TRUE.equals(jdbc.queryForObject("SELECT " + AssignedCruiseManagers.exists("?", "?", "SHIP_MANAGER"),
                        Boolean.class, cruiseId, actor.getUserId()))) return;
        if (actor.hasRole(Role.FINANCE_OFFICER)
                && Boolean.TRUE.equals(jdbc.queryForObject("SELECT " + AssignedCruiseManagers.exists("?", "?", "FINANCE_OFFICER"),
                        Boolean.class, cruiseId, actor.getUserId()))) return;
        throw forbidden("Không có quyền xem menu của chuyến này.");
    }

    private static LocalDate toLocalDate(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate ld) return ld;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        return LocalDate.parse(v.toString());
    }

    private static BusinessException forbidden(String msg) {
        return new BusinessException(HttpStatus.FORBIDDEN, "CRUISE_MENU_SCOPE_FORBIDDEN", msg);
    }
    private static BusinessException invalid(String code, String msg) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code, msg);
    }
    private static BusinessException conflict(String code, String msg) {
        return new BusinessException(HttpStatus.CONFLICT, code, msg);
    }
}
