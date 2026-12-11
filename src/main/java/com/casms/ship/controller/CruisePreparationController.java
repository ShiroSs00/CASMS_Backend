package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.CruisePreparationConfirmRequest;
import com.casms.ship.dto.request.CruisePreparationReturnRequest;
import com.casms.ship.dto.request.CruisePreparationSubmitRequest;
import com.casms.ship.dto.response.CruisePreparationResponse;
import com.casms.ship.dto.response.CruisePreparationSectionResponse;
import com.casms.ship.service.CruisePreparationService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({
    "/cruises/{cruiseId}/preparation",
    "/cruise/{cruiseId}/preparation",
    "/api/cruises/{cruiseId}/preparation",
    "/api/cruise/{cruiseId}/preparation"
})
@RequiredArgsConstructor
@Tag(
        name = "Cruise Preparation",
        description = "Quản lý chuẩn bị liên phòng ban và ký duyệt sẵn sàng (BE-07 / Mainflow S3)")
public class CruisePreparationController {

    private final CruisePreparationService preparationService;

    public record CoordinatorRequest(
            @NotNull UUID coordinatorUserId,
            @NotNull Long expectedRevision) {}

    public record OperatingBudgetRequest(
            @NotNull Long expectedRevision,
            @NotBlank
            @Pattern(regexp = "[1-9][0-9]{0,17}") String amountVnd) {}

    public record BudgetSubmission(
            @NotNull Long expectedRevision,
            @NotNull Long expectedReviewRevision) {}

    public record BudgetReview(
            @NotNull Long expectedReviewRevision,
            @NotNull CruisePreparationService.BudgetDecision decision,
            @Size(max = 2000) String reason) {}

    @GetMapping("/operating-budget")
    @PreAuthorize("hasAnyAuthority('CRUISE_PREPARATION_SUBMIT','CRUISE_PREPARATION_CONFIRM')")
    public ApiResponse<CruisePreparationService.OperatingBudget> operatingBudget(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.operatingBudget(cruiseId, principal));
    }

    public record CostLineRequest(
            UUID lineKey, @NotNull @jakarta.validation.constraints.PositiveOrZero Integer expectedRevision,
            @NotBlank @Size(max=30) String category, @NotBlank @Size(max=2000) String description,
            @NotBlank @Size(max=30) String unit, @NotNull CruisePreparationService.CostBasis basis,
            @NotNull @jakarta.validation.constraints.PositiveOrZero @jakarta.validation.constraints.Digits(integer=10,fraction=4)
            BigDecimal quantity,
            @NotNull @jakarta.validation.constraints.PositiveOrZero @jakarta.validation.constraints.Digits(integer=15,fraction=4)
            BigDecimal unitCost,
            @NotBlank @Size(max=2000) String estimateBasis, @Size(max=2000) String changeReason) {}

    @GetMapping("/cost-lines")
    @PreAuthorize("hasAnyAuthority('CRUISE_PREPARATION_SUBMIT','CRUISE_PREPARATION_CONFIRM')")
    public ApiResponse<List<CruisePreparationService.CostLine>> costLines(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.costLines(cruiseId, principal));
    }

    @PutMapping("/cost-lines")
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public ApiResponse<CruisePreparationService.CostLine> saveCostLine(
            @PathVariable UUID cruiseId, @Valid @RequestBody CostLineRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.saveCostLine(cruiseId,
                new CruisePreparationService.CostLine(request.lineKey(), request.expectedRevision(), null,
                        request.category(), request.description(), request.unit(), request.basis(), request.quantity(),
                        request.unitCost(), null, null, request.estimateBasis(), request.changeReason()), principal));
    }

    public record ForecastAssumptionRequest(
            @NotNull @jakarta.validation.constraints.PositiveOrZero Long expectedRevision,
            @io.swagger.v3.oas.annotations.media.Schema(
                    deprecated = true,
                    description = "Deprecated — BE tự tính tự động từ điểm hòa vốn, giá trị client gửi lên sẽ bị bỏ qua.")
            Integer minimumOperationalPassengers,
            @io.swagger.v3.oas.annotations.media.Schema(
                    deprecated = true,
                    description = "Deprecated — BE tự tính tự động từ giá phòng và cơ cấu phòng, giá trị client gửi lên sẽ bị bỏ qua.")
            BigDecimal forecastNetFareVnd,
            @io.swagger.v3.oas.annotations.media.Schema(
                    deprecated = true,
                    description = "Deprecated — BE tự tính tự động từ menu và dịch vụ phụ trợ, giá trị client gửi lên sẽ bị bỏ qua.")
            BigDecimal forecastAncillaryNetVnd,
            @Size(max = 2000)
            @io.swagger.v3.oas.annotations.media.Schema(
                    deprecated = true,
                    description = "Deprecated — BE tự sinh calculationEvidence và calculationFingerprint, không còn bắt buộc.")
            String assumptionNote,
            java.util.Map<String, Integer> forecastRoomsByType,
            @io.swagger.v3.oas.annotations.media.Schema(
                    deprecated = true,
                    description = "Deprecated — BE tự tính tự động từ quy mô khách và gói dịch vụ hợp lệ, giá trị client gửi lên sẽ bị bỏ qua.")
            Integer forecastPackageCount,
            @io.swagger.v3.oas.annotations.media.Schema(
                    deprecated = true,
                    description = "Deprecated — BE tự tính tự động từ giá thuần gói dịch vụ hợp lệ, giá trị client gửi lên sẽ bị bỏ qua.")
            BigDecimal forecastPackageNetVnd,
            @io.swagger.v3.oas.annotations.media.Schema(
                    deprecated = true,
                    description = "Deprecated — BE tự tính từ expectedPassengerCount / tổng số phòng dự kiến có khách.")
            BigDecimal forecastAvgOccupancy) {}

    @GetMapping("/economics-assumption")
    @PreAuthorize("hasAnyAuthority('CRUISE_PREPARATION_SUBMIT','CRUISE_PREPARATION_CONFIRM')")
    public ApiResponse<CruisePreparationService.ForecastAssumption> forecastAssumption(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.forecastAssumption(cruiseId, principal));
    }

    @PutMapping("/economics-assumption")
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public ApiResponse<CruisePreparationService.ForecastAssumption> saveForecastAssumption(
            @PathVariable UUID cruiseId, @Valid @RequestBody ForecastAssumptionRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.saveForecastAssumption(cruiseId,
                new CruisePreparationService.ForecastAssumption(request.expectedRevision(),
                        request.minimumOperationalPassengers(), request.forecastNetFareVnd(),
                        request.forecastAncillaryNetVnd(), request.assumptionNote(),
                        request.forecastRoomsByType(), request.forecastPackageCount(),
                        request.forecastPackageNetVnd(), request.forecastAvgOccupancy()), principal));
    }

    @GetMapping("/supply-costs")
    @PreAuthorize("hasAnyAuthority('CRUISE_PREPARATION_SUBMIT','CRUISE_PREPARATION_CONFIRM')")
    public ApiResponse<CruisePreparationService.SupplyCostSummary> supplyCosts(@PathVariable UUID cruiseId,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.supplyCosts(cruiseId,principal));
    }

    @GetMapping("/economics-forecast")
    @PreAuthorize("hasAnyAuthority('CRUISE_PREPARATION_SUBMIT','CRUISE_PREPARATION_CONFIRM')")
    public ApiResponse<CruisePreparationService.EconomicsForecast> economicsForecast(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.economicsForecast(cruiseId, principal));
    }

    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    @PostMapping("/operating-budget/submit")
    public ApiResponse<CruisePreparationService.OperatingBudget> submitBudget(
            @PathVariable UUID cruiseId, @Valid @RequestBody BudgetSubmission request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.submitOperatingBudget(cruiseId,
                request.expectedRevision(), request.expectedReviewRevision(), principal.getUserId()));
    }

    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_PREPARATION_CONFIRM')")
    @PostMapping("/operating-budget/review")
    public ApiResponse<CruisePreparationService.OperatingBudget> reviewBudget(
            @PathVariable UUID cruiseId, @Valid @RequestBody BudgetReview request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.reviewOperatingBudget(cruiseId,
                request.expectedReviewRevision(), request.decision(), request.reason(), principal.getUserId()));
    }

    @PutMapping("/operating-budget")
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public ApiResponse<CruisePreparationService.OperatingBudget> saveOperatingBudget(
            @PathVariable UUID cruiseId, @Valid @RequestBody OperatingBudgetRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.saveOperatingBudget(
                cruiseId, request.expectedRevision(), new BigDecimal(request.amountVnd()), principal));
    }

    @PutMapping("/coordinator")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_STAFF_ASSIGN')")
    public ApiResponse<CruisePreparationResponse> assignCoordinator(
            @PathVariable UUID cruiseId,
            @Valid @RequestBody CoordinatorRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(
                preparationService.assignCoordinator(
                        cruiseId,
                        request.coordinatorUserId(),
                        request.expectedRevision(),
                        principal.getUserId()));
    }

    @GetMapping("/coordinator-candidates")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_STAFF_ASSIGN')")
    public ApiResponse<List<Map<String, Object>>> coordinatorCandidates(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.coordinatorCandidates(cruiseId, principal));
    }

    @GetMapping("/events")
    @PreAuthorize("hasAuthority('CRUISE_PREPARATION_READ')")
    public ApiResponse<List<Map<String, Object>>> events(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.events(cruiseId, principal));
    }

    @Operation(
            summary = "Xem báo cáo chuẩn bị liên phòng ban",
            description =
                    "Truy xuất danh sách các phân hệ chuẩn bị, trạng thái công việc và bằng chứng")
    @PreAuthorize("hasAuthority('CRUISE_PREPARATION_READ')")
    @GetMapping
    public ApiResponse<CruisePreparationResponse> getPreparation(
            @Parameter(description = "ID chuyến khởi hành", required = true) @PathVariable
                    UUID cruiseId,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.getPreparationDashboard(cruiseId, principal));
    }

    @Operation(
            summary = "Gửi hồ sơ chuẩn bị",
            description = "Người phụ trách nộp riêng hồ sơ của phần việc được giao")
    @PreAuthorize("hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    @PostMapping("/{sectionCode}/submit")
    public ApiResponse<CruisePreparationSectionResponse> submitSection(
            @Parameter(description = "ID chuyến khởi hành", required = true) @PathVariable
                    UUID cruiseId,
            @Parameter(description = "Mã phân hệ chuẩn bị", required = true) @PathVariable
                    String sectionCode,
            @RequestBody @Valid CruisePreparationSubmitRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        UUID actorId = principal != null ? principal.getUserId() : null;
        Set<String> roles =
                (principal != null
                                && principal.getUser() != null
                                && principal.getUser().getRoles() != null)
                        ? principal.getUser().getRoles().stream()
                                .map(Enum::name)
                                .collect(Collectors.toSet())
                        : Set.of();
        return ApiResponse.success(
                "Nộp bằng chứng chuẩn bị thành công",
                preparationService.submitSection(cruiseId, sectionCode, request, actorId, roles));
    }

    @Operation(
            summary = "Phê duyệt ký nhận phân hệ chuẩn bị",
            description = "Ban Vận hành xác nhận ký nhận (Sign-off) đạt yêu cầu cho phân hệ")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_PREPARATION_CONFIRM')")
    @PostMapping("/{sectionCode}/confirm")
    public ApiResponse<CruisePreparationSectionResponse> confirmSection(
            @Parameter(description = "ID chuyến khởi hành", required = true) @PathVariable
                    UUID cruiseId,
            @Parameter(description = "Mã phân hệ chuẩn bị", required = true) @PathVariable
                    String sectionCode,
            @RequestBody(required = false) CruisePreparationConfirmRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        UUID actorId = principal != null ? principal.getUserId() : null;
        String username = principal != null ? principal.getUsername() : "SYSTEM";
        return ApiResponse.success(
                "Phê duyệt ký nhận phân hệ thành công",
                preparationService.confirmSection(
                        cruiseId, sectionCode, request, actorId, username));
    }

    @Operation(
            summary = "Trả lại yêu cầu bổ sung bằng chứng",
            description =
                    "Ban Vận hành trả lại phân hệ kèm lý do yêu cầu bộ phận liên quan bổ sung")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_PREPARATION_CONFIRM')")
    @PostMapping("/{sectionCode}/return")
    public ApiResponse<CruisePreparationSectionResponse> returnSection(
            @Parameter(description = "ID chuyến khởi hành", required = true) @PathVariable
                    UUID cruiseId,
            @Parameter(description = "Mã phân hệ chuẩn bị", required = true) @PathVariable
                    String sectionCode,
            @RequestBody @Valid CruisePreparationReturnRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        UUID actorId = principal != null ? principal.getUserId() : null;
        return ApiResponse.success(
                "Đã trả lại phân hệ yêu cầu bổ sung",
                preparationService.returnSection(cruiseId, sectionCode, request, actorId));
    }

    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_PREPARATION_CONFIRM')")
    @PostMapping("/{sectionCode}/reject")
    public ApiResponse<CruisePreparationSectionResponse> rejectSection(
            @PathVariable UUID cruiseId, @PathVariable String sectionCode,
            @RequestBody @Valid CruisePreparationReturnRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparationService.rejectSection(
                cruiseId, sectionCode, request, principal.getUserId()));
    }
}
