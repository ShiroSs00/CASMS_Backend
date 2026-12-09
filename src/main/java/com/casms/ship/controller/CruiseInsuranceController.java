package com.casms.ship.controller;

import com.casms.activity.service.InsuranceReferencePlanService;
import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseInsuranceService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class CruiseInsuranceController {
    private final CruiseInsuranceService service;

    public record ConfirmInput(
            @NotBlank @Pattern(regexp="[a-f0-9]{64}") String expectedFingerprint,
            @NotNull @PositiveOrZero Integer expectedRevision,
            @NotNull UUID supplierId,
            @NotBlank @Size(max=60) String planCode,
            @NotNull @Positive Integer expectedPlanRevision,
            @NotNull CruiseInsuranceService.Risk riskLevel,
            @NotBlank @Size(max=2000) String assessmentNote,
            @PositiveOrZero @Digits(integer=15,fraction=4) BigDecimal premiumPerPersonDayVnd,
            @Positive @Digits(integer=15,fraction=4) BigDecimal sumInsuredVnd,
            @NotNull OffsetDateTime validFrom,
            @NotNull OffsetDateTime validTo,
            @NotBlank @Size(max=2000) String policyReference,
            @Size(max=20000) String coverageTerms,
            @Size(max=20000) String exclusions) {}

    @Operation(
            summary = "Hộp thư bảo hiểm chuyến của Finance Officer",
            description = "Liệt kê toàn bộ chuyến mà Finance Officer hiện tại đang được phân công (bao gồm chuyến đang PENDING_FINANCE "
                    + "và chuyến đã xác nhận bảo hiểm cơ sở để tiếp tục quản lý gói bảo hiểm bổ sung). "
                    + "Mỗi chuyến chỉ xuất hiện tối đa một lần, ưu tiên StaffingRequest V3 hiện hành, không trả dữ liệu hành khách, nhân sự hoặc hồ sơ CRM.")
    @GetMapping("/cruise-plans/insurance/inbox")
    @PreAuthorize("hasRole('FINANCE_OFFICER')")
    public ApiResponse<List<CruiseInsuranceService.InboxItem>> financeInbox(
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.financeInbox(actor));
    }

    @Operation(
            summary = "Danh sách gói bảo hiểm tham chiếu hợp lệ cho chuyến",
            description = "Trả danh sách gói bảo hiểm (BASELINE hoặc OPTIONAL_ADDON) theo nhà cung cấp, phạm vi chuyến, thời hạn và mức rủi ro.")
    @GetMapping("/cruise-plans/{cruiseId}/insurance/plan-options")
    @PreAuthorize("hasRole('FINANCE_OFFICER') and hasAuthority('SUPPLIER_READ')")
    public ApiResponse<List<InsuranceReferencePlanService.Plan>> planOptions(
            @PathVariable UUID cruiseId,
            @RequestParam UUID supplierId,
            @RequestParam String coverageKind,
            @RequestParam String riskLevel,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.planOptions(cruiseId, supplierId, coverageKind, riskLevel, actor));
    }

    @Operation(
            summary = "Xem chi tiết bảo hiểm và ngữ cảnh workflow của chuyến",
            description = "Trả thông tin bảo hiểm cơ sở (BASELINE), danh sách gói bổ sung (OPTIONAL_ADDON), ngữ cảnh tối thiểu của chuyến "
                    + "(context: plannedScope, departureAt, returnAt, workflowStatus, workflowRevision, asmHandoffStatus) "
                    + "và khả năng thao tác/blocker (capabilities) cho Finance được phân công, CRM coordinator hoặc OPS được phân công.")
    @GetMapping("/cruise-plans/{cruiseId}/insurance")
    @PreAuthorize("hasAnyRole('FINANCE_OFFICER','CRUISE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<CruiseInsuranceService.View> current(@PathVariable UUID cruiseId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.current(cruiseId, actor));
    }

    @Operation(
            summary = "Xác nhận phương án bảo hiểm cơ sở (BASELINE) của chuyến",
            description = "Finance Officer được phân công xác nhận gói bảo hiểm cơ sở theo programFingerprint, expectedRevision và expectedPlanRevision. "
                    + "Trong cùng transaction, StaffingRequest V3 chuyển từ PENDING_FINANCE sang PENDING_SHIP_REVIEW, ghi StaffingDecision và gửi thông báo cho Ship Manager. "
                    + "Response trả ngay context (workflowStatus, workflowRevision) và capabilities mới nhất.")
    @PutMapping("/cruise-plans/{cruiseId}/insurance/baseline")
    @PreAuthorize("hasRole('FINANCE_OFFICER')")
    public ApiResponse<CruiseInsuranceService.View> confirm(@PathVariable UUID cruiseId,
            @Valid @RequestBody ConfirmInput input, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.confirm(cruiseId, new CruiseInsuranceService.Confirmation(
                input.expectedFingerprint(), input.expectedRevision(), input.supplierId(),
                input.planCode(), input.expectedPlanRevision(),
                input.riskLevel(), input.assessmentNote(),
                input.premiumPerPersonDayVnd(), input.sumInsuredVnd(), input.validFrom(), input.validTo(),
                input.policyReference(), input.coverageTerms(), input.exclusions()), actor));
    }

    public record OptionalAddonRequest(
            @NotNull UUID supplierId,
            @NotBlank @Size(max=60) String planCode,
            @NotNull @Positive Integer expectedPlanRevision,
            @Positive @Digits(integer=15,fraction=4) BigDecimal premiumPerPersonDayVnd,
            @Positive @Digits(integer=15,fraction=4) BigDecimal sumInsuredVnd,
            @NotNull OffsetDateTime validFrom,
            @NotNull OffsetDateTime validTo,
            @NotBlank @Size(max=2000) String policyReference,
            @Size(max=20000) String coverageTerms,
            @Size(max=20000) String exclusions) {}

    public record UpdateOptionalAddonRequest(
            @NotNull @Positive Integer expectedRevision,
            @NotNull UUID supplierId,
            @NotBlank @Size(max=60) String planCode,
            @NotNull @Positive Integer expectedPlanRevision,
            @Positive @Digits(integer=15,fraction=4) BigDecimal premiumPerPersonDayVnd,
            @Positive @Digits(integer=15,fraction=4) BigDecimal sumInsuredVnd,
            @NotNull OffsetDateTime validFrom,
            @NotNull OffsetDateTime validTo,
            @NotBlank @Size(max=2000) String policyReference,
            @Size(max=20000) String coverageTerms,
            @Size(max=20000) String exclusions) {}

    public record RetireOptionalAddonRequest(@NotNull @Positive Integer expectedRevision) {}

    @GetMapping("/cruise-plans/{cruiseId}/insurance/optional-addons")
    @PreAuthorize("hasAnyRole('FINANCE_OFFICER','CRUISE_MANAGER','OPERATIONS_MANAGER')")
    public ApiResponse<List<CruiseInsuranceService.OptionalAddonView>> listOptionalAddonsForManagement(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.listOptionalAddonsForManagement(cruiseId, actor));
    }

    @PostMapping("/cruise-plans/{cruiseId}/insurance/optional-addons")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    @PreAuthorize("hasRole('FINANCE_OFFICER')")
    public ApiResponse<CruiseInsuranceService.OptionalAddonView> createOptionalAddon(
            @PathVariable UUID cruiseId, @Valid @RequestBody OptionalAddonRequest input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.createOptionalAddon(cruiseId,
                new CruiseInsuranceService.OptionalAddonInput(
                        input.supplierId(), input.planCode(), input.expectedPlanRevision(),
                        input.premiumPerPersonDayVnd(), input.sumInsuredVnd(),
                        input.validFrom(), input.validTo(), input.policyReference(),
                        input.coverageTerms(), input.exclusions()), actor));
    }

    @PutMapping("/cruise-plans/{cruiseId}/insurance/optional-addons/{selectionId}")
    @PreAuthorize("hasRole('FINANCE_OFFICER')")
    public ApiResponse<CruiseInsuranceService.OptionalAddonView> updateOptionalAddon(
            @PathVariable UUID cruiseId, @PathVariable UUID selectionId,
            @Valid @RequestBody UpdateOptionalAddonRequest input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.updateOptionalAddon(cruiseId, selectionId, input.expectedRevision(),
                new CruiseInsuranceService.OptionalAddonInput(
                        input.supplierId(), input.planCode(), input.expectedPlanRevision(),
                        input.premiumPerPersonDayVnd(), input.sumInsuredVnd(),
                        input.validFrom(), input.validTo(), input.policyReference(),
                        input.coverageTerms(), input.exclusions()), actor));
    }

    @PostMapping("/cruise-plans/{cruiseId}/insurance/optional-addons/{selectionId}/retire")
    @PreAuthorize("hasRole('FINANCE_OFFICER')")
    public ApiResponse<CruiseInsuranceService.OptionalAddonView> retireOptionalAddon(
            @PathVariable UUID cruiseId, @PathVariable UUID selectionId,
            @Valid @RequestBody RetireOptionalAddonRequest input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.retireOptionalAddon(cruiseId, selectionId, input.expectedRevision(), actor));
    }

    @GetMapping("/cruise/{cruiseId}/insurance/optional-addons")
    public ApiResponse<List<CruiseInsuranceService.OptionalAddonView>> listOptionalAddons(
            @PathVariable UUID cruiseId) {
        return ApiResponse.success(service.listOptionalAddons(cruiseId));
    }
}
