package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.ship.service.SupplierMenuService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import com.casms.security.principal.CasmsPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/suppliers/{supplierId}/menus")
public class SupplierMenuController {
    private final SupplierMenuService service;

    public record MenuRequest(
            UUID offeringId,
            UUID serviceId,
            UUID activityId,
            String menuCode,
            @NotBlank String menuName,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            @NotBlank String evidence,
            Long expectedVersion) {
        SupplierMenuService.MenuInput toInput() {
            return new SupplierMenuService.MenuInput(
                    offeringId, serviceId, activityId, menuCode, menuName, effectiveFrom, effectiveTo, evidence, expectedVersion);
        }
    }

    public record MenuItemRequest(
            @NotNull UUID productId,
            @NotBlank String itemCode,
            @NotBlank String displayName,
            @NotBlank String portionDescription,
            @NotBlank String unitCode,
            @NotNull @PositiveOrZero BigDecimal unitCostVnd,
            @NotNull @Positive BigDecimal referenceSalePriceVnd,
            String taxCode,
            boolean taxIncluded,
            Boolean enabled,
            @NotBlank String evidence) {
        SupplierMenuService.MenuItemInput toInput() {
            return new SupplierMenuService.MenuItemInput(
                    productId, itemCode, displayName, portionDescription, unitCode,
                    unitCostVnd, referenceSalePriceVnd, taxCode, taxIncluded, enabled, evidence);
        }
    }

    public record ProgramItemRequest(
            UUID offeringId,
            UUID serviceId,
            UUID activityId,
            String offeringCode,
            UUID shipId,
            UUID areaId,
            String unit,
            BigDecimal unitCost,
            String currency,
            Integer maxQuantity,
            String costComponent,
            String fulfillmentMode,
            Boolean menuGoodsIncludedInContract,
            String terms,
            Integer sortOrder) {
        SupplierMenuService.ProgramItemInput toInput() {
            return new SupplierMenuService.ProgramItemInput(
                    offeringId, serviceId, activityId, offeringCode, shipId, areaId, unit, unitCost, currency,
                    maxQuantity, costComponent, fulfillmentMode, menuGoodsIncludedInContract, terms, sortOrder);
        }
    }

    public record DraftOfferingRequest(
            UUID contractId,
            String offeringCode,
            UUID shipId,
            UUID areaId,
            String unit,
            BigDecimal unitCost,
            String currency,
            Integer maxQuantity,
            String costComponent,
            String fulfillmentMode,
            Boolean menuGoodsIncludedInContract,
            String terms) {
        SupplierMenuService.DraftOfferingInput toInput() {
            return new SupplierMenuService.DraftOfferingInput(
                    contractId, offeringCode, shipId, areaId, unit, unitCost, currency, maxQuantity,
                    costComponent, fulfillmentMode, menuGoodsIncludedInContract, terms);
        }
    }

    public record AggregateMenuRequest(
            UUID menuId,
            UUID contractId,
            UUID offeringId,
            UUID serviceId,
            UUID activityId,
            String menuCode,
            String menuName,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String evidence,
            Long expectedVersion,
            @Valid DraftOfferingRequest createDraftOffering,
            List<@Valid ProgramItemRequest> programItems,
            List<@Valid MenuItemRequest> items,
            Boolean activate,
            Boolean retire) {
        SupplierMenuService.AggregateMenuInput toInput() {
            return new SupplierMenuService.AggregateMenuInput(
                    menuId, contractId, offeringId, serviceId, activityId,
                    menuCode, menuName, effectiveFrom, effectiveTo, evidence, expectedVersion,
                    createDraftOffering == null ? null : createDraftOffering.toInput(),
                    programItems == null ? null : programItems.stream().map(ProgramItemRequest::toInput).toList(),
                    items == null ? null : items.stream().map(MenuItemRequest::toInput).toList(),
                    activate,
                    retire);
        }
    }

    public record ReplaceItemsRequest(
            @NotNull @Positive Long expectedVersion,
            @NotEmpty List<@Valid MenuItemRequest> items) {}

    public record ActivateRequest(Long expectedVersion) {}

    @GetMapping
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER','CRUISE_MANAGER','ACTIVITY_SERVICE_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<List<SupplierMenuService.MenuView>> list(
            @PathVariable UUID supplierId,
            @RequestParam(required = false) UUID serviceId,
            @RequestParam(required = false) UUID activityId,
            @RequestParam(required = false) String menuCode,
            @RequestParam(required = false) String status) {
        return ApiResponse.success(service.listMenus(supplierId, serviceId, activityId, menuCode, status));
    }

    @GetMapping("/{menuId}")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER','CRUISE_MANAGER','ACTIVITY_SERVICE_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<SupplierMenuService.MenuView> detail(
            @PathVariable UUID supplierId, @PathVariable UUID menuId) {
        return ApiResponse.success(service.getMenu(supplierId, menuId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierMenuService.MenuView> create(
            @PathVariable UUID supplierId, @Valid @RequestBody MenuRequest request) {
        return ApiResponse.success(service.createMenu(supplierId, request.toInput()));
    }

    @PostMapping("/aggregate")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierMenuService.MenuView> saveAggregate(
            @PathVariable UUID supplierId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody AggregateMenuRequest request,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.saveAggregateMenu(
                supplierId, request.toInput(), idempotencyKey, actor == null ? null : actor.getUserId()));
    }

    @PutMapping("/{menuId}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierMenuService.MenuView> update(
            @PathVariable UUID supplierId, @PathVariable UUID menuId, @Valid @RequestBody MenuRequest request) {
        return ApiResponse.success(service.updateMenu(supplierId, menuId, request.toInput()));
    }

    @PutMapping("/{menuId}/items")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierMenuService.MenuView> replaceItems(
            @PathVariable UUID supplierId, @PathVariable UUID menuId,
            @Valid @RequestBody ReplaceItemsRequest request) {
        return ApiResponse.success(service.replaceItems(supplierId, menuId, request.expectedVersion(),
                request.items().stream().map(MenuItemRequest::toInput).toList()));
    }

    @PostMapping("/{menuId}/new-version")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierMenuService.MenuView> newVersion(
            @PathVariable UUID supplierId, @PathVariable UUID menuId) {
        return ApiResponse.success(service.createNewVersion(supplierId, menuId));
    }

    @PostMapping("/{menuId}/activate")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierMenuService.MenuView> activate(
            @PathVariable UUID supplierId, @PathVariable UUID menuId,
            @RequestBody(required = false) ActivateRequest request) {
        return ApiResponse.success(service.activateMenu(supplierId, menuId,
                request == null ? null : request.expectedVersion()));
    }

    @PostMapping("/{menuId}/retire")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierMenuService.MenuView> retire(
            @PathVariable UUID supplierId, @PathVariable UUID menuId) {
        return ApiResponse.success(service.retireMenu(supplierId, menuId));
    }
}
