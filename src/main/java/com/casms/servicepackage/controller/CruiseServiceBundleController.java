package com.casms.servicepackage.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.service.CruiseServiceBundleService;
import com.casms.trip.service.IdempotencyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class CruiseServiceBundleController {
    private final CruiseServiceBundleService service;
    private final IdempotencyService idempotencyService;

    @GetMapping("/cruise-plans/{cruiseId}/service-packages")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<List<CruiseServiceBundleService.BundleView>> list(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.listForCruise(cruiseId, actor));
    }

    @GetMapping("/cruise-plans/{cruiseId}/service-packages/component-options")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<List<CruiseServiceBundleService.BundleComponentOption>> componentOptions(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.listComponentOptions(cruiseId, actor));
    }

    @GetMapping("/cruise-plans/{cruiseId}/service-packages/catalog-templates")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<List<CruiseServiceBundleService.CatalogTemplateOption>> catalogTemplates(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.listCatalogTemplates(cruiseId, actor));
    }

    @PostMapping("/cruise-plans/{cruiseId}/service-packages/from-template/{templatePackageId}")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> createFromTemplate(
            @PathVariable UUID cruiseId,
            @PathVariable UUID templatePackageId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) CruiseServiceBundleService.ApplyTemplateInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            return ApiResponse.success(idempotencyService.execute(
                    idempotencyKey, actor.getUserId(),
                    "CREATE_SERVICE_BUNDLE_TEMPLATE:" + cruiseId + ":" + templatePackageId,
                    input, CruiseServiceBundleService.BundleView.class,
                    () -> service.createFromTemplate(cruiseId, templatePackageId, input, actor)));
        }
        return ApiResponse.success(service.createFromTemplate(cruiseId, templatePackageId, input, actor));
    }

    @GetMapping("/cruise-plans/{cruiseId}/service-packages/{packageId}")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> get(
            @PathVariable UUID cruiseId, @PathVariable UUID packageId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.getBundleForActor(cruiseId, packageId, actor));
    }

    @PostMapping("/cruise-plans/{cruiseId}/service-packages")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> create(
            @PathVariable UUID cruiseId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CruiseServiceBundleService.BundleInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            return ApiResponse.success(idempotencyService.execute(
                    idempotencyKey, actor.getUserId(), "CREATE_SERVICE_BUNDLE:" + cruiseId,
                    input, CruiseServiceBundleService.BundleView.class,
                    () -> service.create(cruiseId, input, actor)));
        }
        return ApiResponse.success(service.create(cruiseId, input, actor));
    }

    @PutMapping("/cruise-plans/{cruiseId}/service-packages/{packageId}")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> update(
            @PathVariable UUID cruiseId, @PathVariable UUID packageId,
            @Valid @RequestBody CruiseServiceBundleService.BundleInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.update(cruiseId, packageId, input, actor));
    }

    public record LifecycleRequest(@jakarta.validation.constraints.NotNull Long expectedRevision) {}

    @PostMapping("/cruise-plans/{cruiseId}/service-packages/{packageId}/activate")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER','ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> activate(
            @PathVariable UUID cruiseId, @PathVariable UUID packageId,
            @Valid @RequestBody LifecycleRequest input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.activate(cruiseId, packageId, input.expectedRevision(), actor));
    }

    @PostMapping("/cruise-plans/{cruiseId}/service-packages/{packageId}/archive")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER','ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> archive(
            @PathVariable UUID cruiseId, @PathVariable UUID packageId,
            @Valid @RequestBody LifecycleRequest input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.archive(cruiseId, packageId, input.expectedRevision(), actor));
    }

    @GetMapping("/cruise/{cruiseId}/service-packages/available")
    public ApiResponse<List<CruiseServiceBundleService.PublicBundleView>> available(@PathVariable UUID cruiseId) {
        return ApiResponse.success(service.listAvailablePublic(cruiseId));
    }
}
