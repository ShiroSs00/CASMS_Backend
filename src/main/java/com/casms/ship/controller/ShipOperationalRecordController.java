package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.ship.service.ShipOperationalRecordService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/ships/{shipId}")
@RequiredArgsConstructor
@PreAuthorize("hasRole('SHIP_MANAGER') and hasAuthority('SHIP_READ')")
public class ShipOperationalRecordController {
    private final ShipOperationalRecordService service;

    @GetMapping("/operational-profile/history")
    public ApiResponse<List<ShipOperationalRecordService.ProfileChange>> history(@PathVariable UUID shipId,
            @RequestParam(defaultValue="9223372036854775807") long before) {
        return ApiResponse.success(service.history(shipId,before));
    }
    @GetMapping("/maintenance-records")
    public ApiResponse<List<ShipOperationalRecordService.Maintenance>> maintenance(@PathVariable UUID shipId,
            @RequestParam(required=false) Instant before) {
        return ApiResponse.success(service.maintenance(shipId,before == null ? Instant.now() : before));
    }
    @PutMapping("/maintenance-records/{recordId}")
    public ApiResponse<ShipOperationalRecordService.Maintenance> record(@PathVariable UUID shipId,
            @PathVariable UUID recordId, @Valid @RequestBody ShipOperationalRecordService.MaintenanceRequest request) {
        return ApiResponse.success(service.record(shipId,recordId,request));
    }
}
