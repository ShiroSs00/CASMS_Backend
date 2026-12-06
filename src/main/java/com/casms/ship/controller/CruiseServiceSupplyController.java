package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseServiceSupply;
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

    public record SelectRequest(@NotNull UUID offeringId,
                                @NotNull @Positive @Digits(integer=10,fraction=2) BigDecimal quantity) {}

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
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.options(cruiseId, scheduleId, actor));
    }

    @PostMapping("/{scheduleId}")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceSupply.Selection> select(@PathVariable UUID cruiseId, @PathVariable UUID scheduleId,
            @Valid @RequestBody SelectRequest request, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.select(cruiseId, scheduleId, request.offeringId(), request.quantity(), actor));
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
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.programOptions(cruiseId, kind, programId, actor));
    }

    @PostMapping("/programs/{kind}/{programId}")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceSupply.Selection> selectProgram(@PathVariable UUID cruiseId,
            @PathVariable CruiseServiceSupply.ProgramKind kind, @PathVariable UUID programId,
            @Valid @RequestBody SelectRequest request, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.selectProgram(cruiseId, kind, programId,
                request.offeringId(), request.quantity(), actor));
    }

    @DeleteMapping("/programs/{kind}/{programId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public void cancelProgram(@PathVariable UUID cruiseId, @PathVariable CruiseServiceSupply.ProgramKind kind,
            @PathVariable UUID programId, @AuthenticationPrincipal CasmsPrincipal actor) {
        service.cancelProgram(cruiseId, kind, programId, actor);
    }

    public record InternalGuidanceRequest(@NotNull UUID responsibleUserId) {}

    @PutMapping("/programs/ACTIVITY/{activityId}/internal-guidance")
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER')")
    public ApiResponse<CruiseServiceSupply.InternalGuidanceResult> configureInternalGuidance(
            @PathVariable UUID cruiseId, @PathVariable UUID activityId,
            @Valid @RequestBody InternalGuidanceRequest request, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.configureInternalGuidance(
                cruiseId, activityId, request.responsibleUserId(), actor));
    }
}
