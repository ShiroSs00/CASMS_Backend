package com.casms.servicepackage.controller;

import com.casms.common.response.ApiResponse;
import com.casms.servicepackage.service.FixedServiceSlotService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots")
@RequiredArgsConstructor
public class FixedServiceSlotController {
    private final FixedServiceSlotService slots;

    public record GenerateSlotsInput(@NotBlank @Size(max = 250) String location) {}

    public record OpenSlotInput(@NotNull Boolean open, @Positive Integer poolCapacity,
            @Positive Integer slotCapacity) {}

    @GetMapping
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ')")
    public ApiResponse<List<FixedServiceSlotService.SlotView>> list(
            @PathVariable UUID cruiseId, @PathVariable UUID windowId) {
        return ApiResponse.success(slots.list(cruiseId, windowId));
    }

    @GetMapping("/preview")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ')")
    public ApiResponse<List<FixedServiceSlotService.SlotView>> preview(
            @PathVariable UUID cruiseId, @PathVariable UUID windowId) {
        return ApiResponse.success(slots.preview(cruiseId, windowId));
    }

    @PostMapping
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_VALIDATE')")
    public ApiResponse<List<FixedServiceSlotService.SlotView>> generate(
            @PathVariable UUID cruiseId, @PathVariable UUID windowId, @Valid @RequestBody GenerateSlotsInput input) {
        return ApiResponse.success(slots.generate(cruiseId, windowId, input.location()));
    }

    @PutMapping("/{slotId}/booking-status")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_VALIDATE')")
    public ApiResponse<FixedServiceSlotService.SlotView> setBookingStatus(
            @PathVariable UUID cruiseId, @PathVariable UUID windowId, @PathVariable UUID slotId,
            @Valid @RequestBody OpenSlotInput input) {
        return ApiResponse.success(slots.setOpen(cruiseId, windowId, slotId, input.open(), input.poolCapacity(),
                input.slotCapacity()));
    }
}
