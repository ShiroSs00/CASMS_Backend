package com.casms.servicepackage.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.service.ServiceRosterService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/servicepackage/cruises/{cruiseId}/schedules/{scheduleId}/requests")
public class ServiceRosterController {
    private final ServiceRosterService roster;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','OPERATIONS_MANAGER','ONBOARD_STAFF') and hasAuthority('SERVICE_REQUEST_READ')")
    public ApiResponse<Page<ServicepackageController.ServiceRequestView>> list(
            @PathVariable UUID cruiseId, @PathVariable UUID scheduleId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(roster.list(cruiseId, scheduleId, actor, page, size)
                .map(ServicepackageController.ServiceRequestView::of));
    }

    @PostMapping("/{requestId}/no-show")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATIONS_MANAGER','ONBOARD_STAFF') and hasAuthority('SERVICE_REQUEST_EXECUTE')")
    public ApiResponse<ServicepackageController.ServiceRequestView> noShow(
            @PathVariable UUID cruiseId, @PathVariable UUID scheduleId, @PathVariable UUID requestId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(ServicepackageController.ServiceRequestView.of(roster.noShow(cruiseId, scheduleId, requestId, actor)));
    }
}
