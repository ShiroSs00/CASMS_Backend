package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.PassengerChargeCatalogService;
import com.casms.ship.service.PassengerChargeCatalogService.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class PassengerChargeCatalogController {
    private final PassengerChargeCatalogService catalog;

    @GetMapping("/tax-rates")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('PORT_READ')")
    public ApiResponse<List<Tax>> taxes(@RequestParam(required=false) String countryCode,
            @RequestParam(required=false) String taxCode, @RequestParam(required=false) LocalDate effectiveOn,
            @RequestParam(required=false) Boolean active) {
        return ApiResponse.success(catalog.taxes(countryCode,taxCode,effectiveOn,active));
    }

    @PostMapping("/tax-rates")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('PORT_UPDATE')")
    public ApiResponse<Tax> createTax(@Valid @RequestBody TaxInput input, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(catalog.saveTax(null,input,actor.getUserId()));
    }

    @PutMapping("/tax-rates/{id}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('PORT_UPDATE')")
    public ApiResponse<Tax> updateTax(@PathVariable UUID id, @Valid @RequestBody TaxInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(catalog.saveTax(id,input,actor.getUserId()));
    }

    @GetMapping("/port-passenger-fees")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('PORT_READ')")
    public ApiResponse<List<Fee>> fees(@RequestParam(required=false) UUID portId,
            @RequestParam(required=false) String countryCode, @RequestParam(required=false) Traffic trafficScope,
            @RequestParam(required=false) Passenger passengerScope, @RequestParam(required=false) Event chargeEvent,
            @RequestParam(required=false) LocalDate effectiveOn, @RequestParam(required=false) Boolean active,
            @RequestParam(required=false) String keyword) {
        return ApiResponse.success(catalog.fees(portId,countryCode,trafficScope,passengerScope,chargeEvent,
                effectiveOn,active,keyword));
    }

    @PostMapping("/port-passenger-fees")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('PORT_UPDATE')")
    public ApiResponse<Fee> createFee(@Valid @RequestBody FeeInput input, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(catalog.saveFee(null,input,actor.getUserId()));
    }

    @PutMapping("/port-passenger-fees/{id}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('PORT_UPDATE')")
    public ApiResponse<Fee> updateFee(@PathVariable UUID id, @Valid @RequestBody FeeInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(catalog.saveFee(id,input,actor.getUserId()));
    }
}
