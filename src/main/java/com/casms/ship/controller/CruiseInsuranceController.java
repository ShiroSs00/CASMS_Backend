package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseInsuranceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/cruise-plans/{cruiseId}/insurance")
@PreAuthorize("hasRole('FINANCE_OFFICER')")
public class CruiseInsuranceController {
    private final CruiseInsuranceService service;

    public record ConfirmInput(@NotBlank @Pattern(regexp="[a-f0-9]{64}") String expectedFingerprint,
            @NotNull @PositiveOrZero Integer expectedRevision, @NotNull UUID supplierId, @NotNull CruiseInsuranceService.Risk riskLevel,
            @NotBlank @Size(max=2000) String assessmentNote,
            @NotNull @PositiveOrZero @Digits(integer=15,fraction=4) BigDecimal premiumPerPersonDayVnd,
            @NotNull @Positive @Digits(integer=15,fraction=4) BigDecimal sumInsuredVnd,
            @NotNull OffsetDateTime validFrom, @NotNull OffsetDateTime validTo,
            @NotBlank @Size(max=2000) String policyReference, @NotBlank @Size(max=20000) String coverageTerms,
            @NotNull @Size(max=20000) String exclusions) {}

    @GetMapping
    public ApiResponse<CruiseInsuranceService.View> current(@PathVariable UUID cruiseId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.current(cruiseId,actor));
    }

    @PutMapping("/baseline")
    public ApiResponse<CruiseInsuranceService.View> confirm(@PathVariable UUID cruiseId,
            @Valid @RequestBody ConfirmInput input,@AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.confirm(cruiseId,new CruiseInsuranceService.Confirmation(
                input.expectedFingerprint(),input.expectedRevision(),input.supplierId(),input.riskLevel(),input.assessmentNote(),
                input.premiumPerPersonDayVnd(),input.sumInsuredVnd(),input.validFrom(),input.validTo(),
                input.policyReference(),input.coverageTerms(),input.exclusions()),actor));
    }
}
