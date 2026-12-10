package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.response.CruiseStaffResponse;
import com.casms.ship.service.CruiseSupplierWorkforceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
public class CruiseSupplierWorkforceController {
    private final CruiseSupplierWorkforceService service;

    public record Selection(UUID offeringId, Integer quantity, Long expectedPackageRevision,
                            CruiseSupplierWorkforceService.Duty duty,
                            @Size(max=200) Set<@NotNull UUID> memberIds,
                            UUID teamId, Long expectedTeamRevision,
                            Boolean allowPlanningEstimate) {}
    public record ManagersSelection(@NotNull UUID financeOfficerId, @NotNull UUID shipManagerId,
                                    @NotNull UUID operationsManagerId) {}
    public record CompanyStaffSelection(@NotNull UUID userId, @NotBlank String roleInCruise) {}

    @GetMapping("/options")
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public ApiResponse<CruiseSupplierWorkforceService.Options> options(
            @PathVariable UUID cruiseId,
            @RequestParam(defaultValue = "false") boolean includePlanning,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.options(cruiseId, includePlanning, actor));
    }

    @GetMapping
    @PreAuthorize("(hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')) or hasAnyRole('OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<CruiseSupplierWorkforceService.WorkforceSummary> summary(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.summary(cruiseId, actor));
    }

    @PutMapping("/managers")
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public ApiResponse<CruiseSupplierWorkforceService.WorkforceSummary> updateManagers(
            @PathVariable UUID cruiseId, @Valid @RequestBody ManagersSelection input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.updateManagers(
                cruiseId, input.financeOfficerId(), input.shipManagerId(), input.operationsManagerId(), actor));
    }

    @PostMapping("/company-staff")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public ApiResponse<CruiseStaffResponse> selectCompanyStaff(
            @PathVariable UUID cruiseId, @Valid @RequestBody CompanyStaffSelection input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.selectCompanyStaff(cruiseId, input.userId(), input.roleInCruise(), actor));
    }

    @DeleteMapping("/company-staff/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public void removeCompanyStaff(
            @PathVariable UUID cruiseId, @PathVariable UUID userId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        service.removeCompanyStaff(cruiseId, userId, actor);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public ApiResponse<CruiseSupplierWorkforceService.Assignment> select(@PathVariable UUID cruiseId,
            @Valid @RequestBody Selection input, @AuthenticationPrincipal CasmsPrincipal actor) {
        if (input.offeringId() != null && input.teamId() != null) {
            throw new com.casms.common.exception.BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "CRUISE_WORKFORCE_SELECTION_AMBIGUOUS",
                    "Không truyền đồng thời offeringId và teamId trong cùng yêu cầu.");
        }
        boolean hasLegacyMembers = input.memberIds() != null && !input.memberIds().isEmpty();
        if (input.quantity() != null && input.quantity() <= 0) {
            throw new com.casms.common.exception.BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "WORKFORCE_QUANTITY_INVALID",
                    "Số lượng gói đặt mua phải là số nguyên dương.");
        }
        if (hasLegacyMembers && input.quantity() != null && input.quantity() != input.memberIds().size()) {
            throw new com.casms.common.exception.BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "CRUISE_WORKFORCE_SELECTION_CONTRADICTORY",
                    "Số lượng gói và danh sách memberIds không khớp nhau.");
        }
        Long expectedRev = input.expectedPackageRevision() != null
                ? input.expectedPackageRevision() : input.expectedTeamRevision();
        if (input.offeringId() != null) {
            if (hasLegacyMembers && input.quantity() == null) {
                return ApiResponse.success(service.selectLegacyIndividualAsPackage(
                        cruiseId, input.offeringId(), input.duty(), input.memberIds(), expectedRev,
                        Boolean.TRUE.equals(input.allowPlanningEstimate()), actor));
            }
            int qty = input.quantity() == null ? 1 : input.quantity();
            return ApiResponse.success(service.selectPackage(
                    cruiseId, input.offeringId(), qty, expectedRev,
                    Boolean.TRUE.equals(input.allowPlanningEstimate()), actor));
        }
        if (input.teamId() != null) {
            int qty = input.quantity() == null ? 1 : input.quantity();
            return ApiResponse.success(service.selectTeam(
                    cruiseId, input.teamId(), qty, expectedRev,
                    Boolean.TRUE.equals(input.allowPlanningEstimate()), actor));
        }
        throw new com.casms.common.exception.BusinessException(
                HttpStatus.UNPROCESSABLE_ENTITY, "CRUISE_WORKFORCE_SELECTION_INVALID",
                "Cần cung cấp offeringId (và quantity) hoặc teamId để đặt gói dịch vụ nhân lực.");
    }

    @DeleteMapping("/{assignmentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public void cancel(@PathVariable UUID cruiseId,@PathVariable UUID assignmentId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        service.cancel(cruiseId,assignmentId,actor);
    }
}
