package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseServiceSupply;
import com.casms.ship.service.CruiseSupplierMenuService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/cruise-plans/{cruiseId}/service-supply")
public class CruiseServiceSupplyController {
    private final CruiseServiceSupply service;
    private final CruiseSupplierMenuService menuService;

    public record SelectRequest(@NotNull UUID offeringId,
                                @NotNull @Positive @Digits(integer=10,fraction=2) BigDecimal quantity,
                                Boolean allowPlanningEstimate) {}

    @GetMapping
    @PreAuthorize("hasAnyRole('CRUISE_MANAGER','ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<List<CruiseServiceSupply.Selection>> list(@PathVariable UUID cruiseId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.list(cruiseId, actor));
    }

    @GetMapping("/{scheduleId}/options")
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<List<CruiseServiceSupply.OfferingOption>> options(
            @PathVariable UUID cruiseId, @PathVariable UUID scheduleId,
            @RequestParam(defaultValue = "false") boolean includePlanning,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.options(cruiseId, scheduleId, includePlanning, actor));
    }

    @PostMapping("/{scheduleId}")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceSupply.Selection> select(@PathVariable UUID cruiseId, @PathVariable UUID scheduleId,
            @Valid @RequestBody SelectRequest request, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.select(cruiseId, scheduleId, request.offeringId(), request.quantity(),
                Boolean.TRUE.equals(request.allowPlanningEstimate()), actor));
    }

    @DeleteMapping("/{scheduleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public void cancel(@PathVariable UUID cruiseId, @PathVariable UUID scheduleId,
                       @AuthenticationPrincipal CasmsPrincipal actor) {
        service.cancel(cruiseId, scheduleId, actor);
    }

    @GetMapping("/programs/{kind}/{programId}/options")
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<List<CruiseServiceSupply.OfferingOption>> programOptions(@PathVariable UUID cruiseId,
            @PathVariable CruiseServiceSupply.ProgramKind kind, @PathVariable UUID programId,
            @RequestParam(defaultValue = "false") boolean includePlanning,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.programOptions(cruiseId, kind, programId, includePlanning, actor));
    }

    @PostMapping("/programs/{kind}/{programId}")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceSupply.Selection> selectProgram(@PathVariable UUID cruiseId,
            @PathVariable CruiseServiceSupply.ProgramKind kind, @PathVariable UUID programId,
            @Valid @RequestBody SelectRequest request, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.selectProgram(cruiseId, kind, programId,
                request.offeringId(), request.quantity(), Boolean.TRUE.equals(request.allowPlanningEstimate()), actor));
    }

    @DeleteMapping("/programs/{kind}/{programId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public void cancelProgram(@PathVariable UUID cruiseId, @PathVariable CruiseServiceSupply.ProgramKind kind,
            @PathVariable UUID programId, @AuthenticationPrincipal CasmsPrincipal actor) {
        service.cancelProgram(cruiseId, kind, programId, actor);
    }

    public record InternalGuidanceRequest(@NotNull UUID responsibleUserId) {}

    @GetMapping("/programs/ACTIVITY/{activityId}")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<CruiseServiceSupply.ActivitySupplyReadback> readActivitySupply(
            @PathVariable UUID cruiseId, @PathVariable UUID activityId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.activitySupplyReadback(cruiseId, activityId, actor));
    }

    @PutMapping("/programs/ACTIVITY/{activityId}/internal-guidance")
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceSupply.InternalGuidanceResult> configureInternalGuidance(
            @PathVariable UUID cruiseId, @PathVariable UUID activityId,
            @Valid @RequestBody InternalGuidanceRequest request, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.configureInternalGuidance(
                cruiseId, activityId, request.responsibleUserId(), actor));
    }

    @GetMapping("/menus")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<List<CruiseSupplierMenuService.SelectedMenuItemView>> listMenus(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(menuService.listCruiseMenus(cruiseId, actor));
    }

    @GetMapping("/{scheduleId}/menu-options")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<CruiseSupplierMenuService.MenuOptionsView> menuOptions(
            @PathVariable UUID cruiseId, @PathVariable UUID scheduleId,
            @RequestParam(defaultValue = "false") boolean includePlanning,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(menuService.menuOptions(cruiseId, scheduleId, includePlanning, actor));
    }

    @PutMapping("/{scheduleId}/menu")
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<List<CruiseSupplierMenuService.SelectedMenuItemView>> saveMenu(
            @PathVariable UUID cruiseId, @PathVariable UUID scheduleId,
            @Valid @RequestBody CruiseSupplierMenuService.SelectMenuInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(menuService.saveMenuSelection(cruiseId, scheduleId, input, actor));
    }
}
