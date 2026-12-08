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
import java.util.*;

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
                                       UUID serviceId, UUID supplierId, String supplierName, UUID offeringId,
                                       UUID menuId, String menuCode, long menuVersionSnapshot,
                                       UUID menuItemId, UUID productId, String productCode, String itemCode,
                                       String displayName, String portionDescription, String unitCode,
                                       BigDecimal unitCostSnapshotVnd, BigDecimal proposedSaleAmountVnd,
                                       String proposedSaleReason, Integer plannedQuantity, Integer stockLimit,
                                       String taxCode, boolean taxIncluded, long revision, String status,
                                       UUID areaId, UUID terminalId) {}

    public record MenuOptionsView(UUID cruiseId, UUID scheduleId, UUID serviceId,
                                  UUID assignmentId, long assignmentRevision,
                                  UUID supplierId, String supplierName, UUID offeringId,
                                  String fulfillmentMode, List<MenuOption> menus,
                                  List<SelectedMenuItemView> selectedItems) {}

    public record SelectionItemInput(UUID menuItemId, BigDecimal proposedSaleAmountVnd,
                                     String proposedSaleReason, Integer plannedQuantity, Integer stockLimit) {}

    public record SelectMenuInput(UUID assignmentId, UUID menuId, long expectedMenuVersion,
                                  long expectedAssignmentRevision, List<SelectionItemInput> items,
                                  Boolean allowPlanningEstimate) {
        public SelectMenuInput(UUID assignmentId, UUID menuId, long expectedMenuVersion,
                               long expectedAssignmentRevision, List<SelectionItemInput> items) {
            this(assignmentId, menuId, expectedMenuVersion, expectedAssignmentRevision, items, Boolean.FALSE);
        }
    }

    @Transactional(readOnly = true)
    public MenuOptionsView menuOptions(UUID cruiseId, UUID scheduleId, CasmsPrincipal actor) {
        return loadMenuOptions(cruiseId, scheduleId, false, false, actor);
    }

    @Transactional(readOnly = true)
    public MenuOptionsView menuOptions(UUID cruiseId, UUID scheduleId, boolean includePlanning, CasmsPrincipal actor) {
        return loadMenuOptions(cruiseId, scheduleId, false, includePlanning, actor);
    }

    @Transactional(readOnly = true)
    public MenuOptionsView activityMenuOptions(UUID cruiseId, UUID activityId, boolean includePlanning, CasmsPrincipal actor) {
        return loadMenuOptions(cruiseId, activityId, true, includePlanning, actor);
    }

    @Transactional
    public List<SelectedMenuItemView> saveMenuSelection(UUID cruiseId, UUID scheduleId,
                                                        SelectMenuInput input, CasmsPrincipal actor) {
        return saveSelectionForContext(cruiseId, scheduleId, false, input, actor);
    }

    @Transactional
    public List<SelectedMenuItemView> saveActivityMenuSelection(UUID cruiseId, UUID activityId,
                                                                SelectMenuInput input, CasmsPrincipal actor) {
        return saveSelectionForContext(cruiseId, activityId, true, input, actor);
    }

    private MenuOptionsView loadMenuOptions(UUID cruiseId, UUID occurrenceId, boolean isActivity,
                                            boolean includePlanning, CasmsPrincipal actor) {
        requireReadScope(cruiseId, actor);
        String sql = isActivity ? """
                SELECT a.assignment_id, a.revision, a.supplier_id, s.supplier_name, a.offering_id,
                       o.fulfillment_mode, o.retired_at, oa.source_activity_id AS context_id,
                       c.status::text AS cruise_status,
                       (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date,
                       ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret_date,
                       s.status::text AS sup_status, s.verification_status AS sup_verif,
                       COALESCE(s.supplier_type,'') AS sup_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" sis WHERE sis.supplier_id=s.supplier_id) AS is_internal_ship,
                       k.status AS ctr_status, k.valid_from AS ctr_from, k.valid_to AS ctr_to
                FROM "CruiseSupplyAssignment" a
                JOIN "OnboardActivity" oa ON oa.onboard_activity_id=a.activity_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE a.cruise_id=? AND a.activity_id=? AND a.status IN ('DRAFT','CONFIRMED')
                ORDER BY a.created_at DESC LIMIT 1
                """ : """
                SELECT a.assignment_id, a.revision, a.supplier_id, s.supplier_name, a.offering_id,
                       o.fulfillment_mode, o.retired_at, ss.service_id AS context_id,
                       c.status::text AS cruise_status,
                       (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date,
                       ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret_date,
                       s.status::text AS sup_status, s.verification_status AS sup_verif,
                       COALESCE(s.supplier_type,'') AS sup_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" sis WHERE sis.supplier_id=s.supplier_id) AS is_internal_ship,
                       k.status AS ctr_status, k.valid_from AS ctr_from, k.valid_to AS ctr_to
                FROM "CruiseSupplyAssignment" a
                JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE a.cruise_id=? AND a.service_schedule_id=? AND a.status IN ('DRAFT','CONFIRMED')
                ORDER BY a.created_at DESC LIMIT 1
                """;
        var assignRows = jdbc.queryForList(sql, cruiseId, occurrenceId);
        if (assignRows.isEmpty()) {
            throw new ResourceNotFoundException(
                    isActivity ? "Active supply assignment for onboard activity" : "Service supply assignment for schedule",
                    occurrenceId);
        }
        var a = assignRows.getFirst();
        UUID assignmentId = (UUID) a.get("assignment_id");
        long assignmentRev = ((Number) a.get("revision")).longValue();
        UUID supplierId = (UUID) a.get("supplier_id");
        String supplierName = String.valueOf(a.get("supplier_name"));
        UUID offeringId = (UUID) a.get("offering_id");
        String fulfillmentMode = String.valueOf(a.get("fulfillment_mode"));
        UUID contextId = (UUID) a.get("context_id");
        boolean allowPlan = includePlanning && "DRAFT".equals(String.valueOf(a.get("cruise_status")));
        java.sql.Date depDate = (java.sql.Date) a.get("dep_date");
        java.sql.Date retDate = (java.sql.Date) a.get("ret_date");

        List<MenuOption> menus = List.of();
        boolean offeringActive = a.get("retired_at") == null;
        boolean contractWindowOk = isContractWindowValid(a, depDate.toLocalDate(), retDate.toLocalDate());
        boolean supplierEligible = isSupplierEligibleForMenu(a, allowPlan);

        if (offeringActive && contractWindowOk && supplierEligible && !"SERVICE_ONLY".equals(fulfillmentMode)) {
            String ctxCol = isActivity ? "m.activity_id" : "m.service_id";
            String otherCtxCol = isActivity ? "m.service_id" : "m.activity_id";
            String poCtxCol = isActivity ? "po.activity_id" : "po.service_id";
            List<Map<String, Object>> menuRows = jdbc.queryForList("""
                    SELECT m.menu_id, m.menu_code, m.menu_name, m.version, m.status, m.effective_from, m.effective_to
                    FROM "SupplierMenu" m
                    WHERE m.supplier_id=?
                      AND (
                          m.offering_id=?
                          OR EXISTS (
                              SELECT 1 FROM "SupplierMenuProgramItem" pi
                              JOIN "SupplierContractOffering" po ON po.offering_id=pi.offering_id
                              WHERE pi.menu_id=m.menu_id AND pi.offering_id=? AND po.retired_at IS NULL
                                AND %s=%s
                          )
                      )
                      AND %s=? AND %s IS NULL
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
                    """.formatted(poCtxCol, ctxCol, ctxCol, otherCtxCol), supplierId, offeringId, offeringId, contextId, allowPlan, depDate, retDate);

            List<MenuOption> loaded = new ArrayList<>();
            for (var m : menuRows) {
                UUID menuId = (UUID) m.get("menu_id");
                String mStatus = String.valueOf(m.get("status"));
                List<MenuOptionItem> items = jdbc.query("""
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
                loaded.add(new MenuOption(
                        menuId, String.valueOf(m.get("menu_code")), String.valueOf(m.get("menu_name")),
                        ((Number) m.get("version")).longValue(), mStatus,
                        toLocalDate(m.get("effective_from")), toLocalDate(m.get("effective_to")), items));
            }
            menus = loaded;
        }
        List<SelectedMenuItemView> selected = listSelectionsForAssignment(cruiseId, assignmentId);
        return new MenuOptionsView(cruiseId, occurrenceId, contextId, assignmentId, assignmentRev,
                supplierId, supplierName, offeringId, fulfillmentMode, menus, selected);
    }

    private List<SelectedMenuItemView> saveSelectionForContext(UUID cruiseId, UUID occurrenceId, boolean isActivity,
                                                               SelectMenuInput input, CasmsPrincipal actor) {
        if (!handoffs.asmAssigned(cruiseId, actor, true) || !handoffs.canChange(cruiseId)) {
            throw forbidden("Tài khoản không có quyền cấu hình menu cho chuyến này hoặc chuyến đã khóa.");
        }
        if (input == null || input.assignmentId() == null || input.menuId() == null) {
            throw invalid("MENU_SELECTION_INVALID", "Thiếu assignmentId hoặc menuId.");
        }

        String lockSql = isActivity ? """
                SELECT a.assignment_id, a.revision, a.supplier_id, a.offering_id, a.status AS assign_status,
                       o.fulfillment_mode, o.retired_at, oa.source_activity_id AS context_id,
                       c.status::text AS cruise_status,
                       (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date,
                       ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret_date,
                       s.status::text AS sup_status, s.verification_status AS sup_verif,
                       COALESCE(s.supplier_type,'') AS sup_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" sis WHERE sis.supplier_id=s.supplier_id) AS is_internal_ship,
                       k.status AS ctr_status, k.valid_from AS ctr_from, k.valid_to AS ctr_to
                FROM "CruiseSupplyAssignment" a
                JOIN "OnboardActivity" oa ON oa.onboard_activity_id=a.activity_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE a.cruise_id=? AND a.activity_id=? AND a.assignment_id=? AND a.status IN ('DRAFT','CONFIRMED')
                FOR UPDATE OF a
                """ : """
                SELECT a.assignment_id, a.revision, a.supplier_id, a.offering_id, a.status AS assign_status,
                       o.fulfillment_mode, o.retired_at, ss.service_id AS context_id,
                       c.status::text AS cruise_status,
                       (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date,
                       ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret_date,
                       s.status::text AS sup_status, s.verification_status AS sup_verif,
                       COALESCE(s.supplier_type,'') AS sup_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" sis WHERE sis.supplier_id=s.supplier_id) AS is_internal_ship,
                       k.status AS ctr_status, k.valid_from AS ctr_from, k.valid_to AS ctr_to
                FROM "CruiseSupplyAssignment" a
                JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE a.cruise_id=? AND a.service_schedule_id=? AND a.assignment_id=? AND a.status IN ('DRAFT','CONFIRMED')
                FOR UPDATE OF a
                """;
        var assignRows = jdbc.queryForList(lockSql, cruiseId, occurrenceId, input.assignmentId());
        if (assignRows.isEmpty()) {
            throw new ResourceNotFoundException("CruiseSupplyAssignment", input.assignmentId());
        }
        var a = assignRows.getFirst();
        if (!"DRAFT".equals(String.valueOf(a.get("cruise_status")))) {
            throw conflict("CRUISE_NOT_EDITABLE", "Chuyến khởi hành không còn ở trạng thái DRAFT.");
        }
        long currentAssignRev = ((Number) a.get("revision")).longValue();
        if (input.expectedAssignmentRevision() != currentAssignRev) {
            throw conflict("MENU_ASSIGNMENT_REVISION_STALE", "Phiên bản phân công nguồn cung đã thay đổi.");
        }
        if (a.get("retired_at") != null) {
            throw invalid("MENU_OFFERING_RETIRED", "Offering đã ngừng áp dụng, vui lòng chọn lại nguồn cung.");
        }
        String fulfillmentMode = String.valueOf(a.get("fulfillment_mode"));
        if ("SERVICE_ONLY".equals(fulfillmentMode)) {
            throw invalid("MENU_NOT_ALLOWED_FOR_SERVICE_ONLY",
                    "Offering này có fulfillment_mode=SERVICE_ONLY, không hỗ trợ bán theo menu.");
        }
        boolean allowPlan = Boolean.TRUE.equals(input.allowPlanningEstimate());
        UUID supplierId = (UUID) a.get("supplier_id");
        UUID offeringId = (UUID) a.get("offering_id");
        UUID contextId = (UUID) a.get("context_id");
        LocalDate dep = ((java.sql.Date) a.get("dep_date")).toLocalDate();
        LocalDate ret = ((java.sql.Date) a.get("ret_date")).toLocalDate();

        if (!isSupplierEligibleForMenu(a, allowPlan)) {
            throw invalid("MENU_SUPPLIER_NOT_ELIGIBLE", "Nhà cung cấp không đủ điều kiện áp dụng menu.");
        }
        if (!isContractWindowValid(a, dep, ret)) {
            throw invalid("MENU_CONTRACT_DATES_INVALID", "Hợp đồng cung ứng không còn hiệu lực trong thời gian chuyến.");
        }

        // Lock and verify ACTIVE menu (or verified PLAN_MENU ESTIMATE when allowPlanningEstimate=true on DRAFT cruise)
        var menuRows = jdbc.queryForList("""
                SELECT m.menu_id, m.menu_code, m.supplier_id, m.offering_id, m.service_id, m.activity_id,
                       m.version, m.status, m.effective_from, m.effective_to
                FROM "SupplierMenu" m
                WHERE m.menu_id=? FOR SHARE OF m
                """, input.menuId());
        if (menuRows.isEmpty()) throw new ResourceNotFoundException("SupplierMenu", input.menuId());
        var m = menuRows.getFirst();
        String menuStatus = String.valueOf(m.get("status"));
        boolean planningMenuAllowed = allowPlan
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
        boolean offeringMatches = offeringId.equals(m.get("offering_id"))
                || Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM "SupplierMenuProgramItem" pi
                            JOIN "SupplierContractOffering" po ON po.offering_id=pi.offering_id
                            WHERE pi.menu_id=? AND pi.offering_id=? AND po.retired_at IS NULL
                              AND ((? AND po.activity_id=?) OR (NOT ? AND po.service_id=?))
                        )
                        """, Boolean.class, input.menuId(), offeringId, isActivity, contextId, isActivity, contextId));
        UUID menuCtxId = (UUID) (isActivity ? m.get("activity_id") : m.get("service_id"));
        UUID menuOtherCtxId = (UUID) (isActivity ? m.get("service_id") : m.get("activity_id"));
        if (!supplierId.equals(m.get("supplier_id")) || !offeringMatches
                || !contextId.equals(menuCtxId) || menuOtherCtxId != null) {
            throw invalid("MENU_ASSIGNMENT_MISMATCH",
                    "Menu không thuộc cùng nhà cung cấp, offering và " + (isActivity ? "hoạt động." : "dịch vụ."));
        }
        LocalDate effFrom = toLocalDate(m.get("effective_from"));
        LocalDate effTo = toLocalDate(m.get("effective_to"));
        if (effFrom == null || effFrom.isAfter(dep) || (effTo != null && effTo.isBefore(ret))) {
            throw invalid("MENU_EFFECTIVE_DATES_INVALID", "Menu không còn hiệu lực trong thời gian chuyến.");
        }

        List<SelectionItemInput> reqItems = input.items() == null ? List.of() : input.items();
        if ("MENU_ONLY".equals(fulfillmentMode) && reqItems.isEmpty()) {
            throw invalid("MENU_ITEMS_REQUIRED", "Offering MENU_ONLY phải chọn ít nhất một mặt hàng từ menu.");
        }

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

        jdbc.update("UPDATE \"CruiseSupplyAssignment\" SET revision=revision+1 WHERE assignment_id=?",
                input.assignmentId());
        return listSelectionsForAssignment(cruiseId, input.assignmentId());
    }

    private boolean isSupplierEligibleForMenu(Map<String, Object> a, boolean allowPlan) {
        if (Boolean.TRUE.equals(a.get("is_internal_ship"))) return false;
        if (Set.of("CASMS_SIMULATION_ONLY", "INTERNAL_SHIP", "INTERNAL_FLEET", "UNRESOLVED_SOURCE")
                .contains(String.valueOf(a.get("sup_type")))) return false;
        boolean opOk = "ACTIVE".equals(a.get("sup_status")) && "VERIFIED".equals(a.get("sup_verif"))
                && "ACTIVE".equals(a.get("ctr_status"));
        if (opOk) return true;
        return allowPlan && "DRAFT".equals(a.get("ctr_status"));
    }

    private boolean isContractWindowValid(Map<String, Object> a, LocalDate dep, LocalDate ret) {
        LocalDate vf = toLocalDate(a.get("ctr_from"));
        LocalDate vt = toLocalDate(a.get("ctr_to"));
        return vf != null && vt != null && !vf.isAfter(dep) && !vt.isBefore(ret);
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
        return new BusinessException(HttpStatus.FORBIDDEN, "CRUISE_MENU_FORBIDDEN", msg);
    }

    private static BusinessException invalid(String code, String msg) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code, msg);
    }

    private static BusinessException conflict(String code, String msg) {
        return new BusinessException(HttpStatus.CONFLICT, code, msg);
    }
}
