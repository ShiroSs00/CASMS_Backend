package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseSupplierWorkforceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Set;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/cruise-plans/{cruiseId}/supplier-workforce")
@PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
public class CruiseSupplierWorkforceController {
    private final CruiseSupplierWorkforceService service;
    public record Selection(@NotNull UUID offeringId, @NotNull CruiseSupplierWorkforceService.Duty duty,
                            @NotEmpty @Size(max=200) Set<@NotNull UUID> memberIds) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CruiseSupplierWorkforceService.Assignment> select(@PathVariable UUID cruiseId,
            @Valid @RequestBody Selection input,@AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.select(cruiseId,input.offeringId(),input.duty(),input.memberIds(),actor));
    }

    @DeleteMapping("/{assignmentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID cruiseId,@PathVariable UUID assignmentId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        service.cancel(cruiseId,assignmentId,actor);
    }
}
