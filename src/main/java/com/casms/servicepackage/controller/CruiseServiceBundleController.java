package com.casms.servicepackage.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.service.CruiseServiceBundleService;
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

    @GetMapping("/cruise-plans/{cruiseId}/service-packages")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<List<CruiseServiceBundleService.BundleView>> list(@PathVariable UUID cruiseId) {
        return ApiResponse.success(service.listForCruise(cruiseId));
    }

    @GetMapping("/cruise-plans/{cruiseId}/service-packages/{packageId}")
    @PreAuthorize("hasAnyRole('ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> get(
            @PathVariable UUID cruiseId, @PathVariable UUID packageId) {
        return ApiResponse.success(service.getBundle(cruiseId, packageId, false));
    }

    @PostMapping("/cruise-plans/{cruiseId}/service-packages")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> create(
            @PathVariable UUID cruiseId, @Valid @RequestBody CruiseServiceBundleService.BundleInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.create(cruiseId, input, actor));
    }

    @PutMapping("/cruise-plans/{cruiseId}/service-packages/{packageId}")
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceBundleService.BundleView> update(
            @PathVariable UUID cruiseId, @PathVariable UUID packageId,
            @Valid @RequestBody CruiseServiceBundleService.BundleInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.update(cruiseId, packageId, input, actor));
    }

    @GetMapping("/cruise/{cruiseId}/service-packages/available")
    public ApiResponse<List<CruiseServiceBundleService.BundleView>> available(@PathVariable UUID cruiseId) {
        return ApiResponse.success(service.listAvailablePublic(cruiseId));
    }
}
