package com.casms.activity.controller;

import com.casms.activity.dto.request.SupplierRequest;
import com.casms.activity.dto.request.SupplierVerificationRequest;
import com.casms.activity.entity.Supplier;
import com.casms.activity.service.SupplierService;
import com.casms.activity.service.SupplierService.Capability;
import com.casms.common.exception.BusinessException;
import com.casms.common.response.ApiResponse;
import com.casms.identity.entity.User;
import com.casms.security.principal.CasmsPrincipal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Tag(
        name = "Supplier Management",
        description = "Quản lý nhà cung cấp dịch vụ và đối tác tour tham quan")
@RestController
@RequestMapping("/suppliers")
public class SupplierController {

    private final SupplierService supplierService;

    public SupplierController(SupplierService supplierService) {
        this.supplierService = supplierService;
    }

    @Operation(
            summary = "Tạo nhà cung cấp mới",
            description = "Đăng ký thông tin nhà cung cấp dịch vụ mới vào hệ thống")
    @PreAuthorize("hasAuthority('SUPPLIER_CREATE')")
    @PostMapping
    public ResponseEntity<ApiResponse<Supplier>> create(
            @Valid @RequestBody SupplierRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(supplierService.create(request)));
    }

    public ResponseEntity<ApiResponse<List<Supplier>>> list() {
        return list(null, false);
    }

    @Operation(
            summary = "Danh sách nhà cung cấp",
            description = "Mặc định trả danh sách nhà cung cấp thương mại bên ngoài (loại trừ INTERNAL_SHIP, INTERNAL_FLEET, "
                    + "CASMS_SIMULATION_ONLY và UNRESOLVED_SOURCE). Quản trị/OPS có thể lọc nhóm nội bộ/chưa xác định qua "
                    + "`supplierType` hoặc `includeInternal=true`. Finance chỉ xem nhà cung cấp bảo hiểm đủ điều kiện.")
    @PreAuthorize("hasAuthority('SUPPLIER_READ')")
    @GetMapping
    public ResponseEntity<ApiResponse<List<Supplier>>> list(
            @Parameter(description = "Lọc theo loại nhà cung cấp (ví dụ INTERNAL_SHIP, INTERNAL_FLEET, CASMS_SIMULATION_ONLY, UNRESOLVED_SOURCE)")
            @RequestParam(required = false) String supplierType,
            @Parameter(description = "Bao gồm cả nhóm nội bộ/mô phỏng/chưa xác định (mặc định false)")
            @RequestParam(defaultValue = "false") boolean includeInternal) {
        if (isFinanceOnlyScope()) {
            return ResponseEntity.ok(ApiResponse.success(supplierService.listInsuranceEligible()));
        }
        if ((supplierType == null || supplierType.isBlank()) && !includeInternal) {
            return ResponseEntity.ok(ApiResponse.success(supplierService.list()));
        }
        return ResponseEntity.ok(ApiResponse.success(supplierService.list(supplierType, includeInternal)));
    }

    @Operation(
            summary = "Chi tiết nhà cung cấp",
            description = "Xem thông tin chi tiết của một nhà cung cấp theo ID")
    @PreAuthorize("hasAuthority('SUPPLIER_READ')")
    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<Supplier>> detail(
            @Parameter(description = "ID nhà cung cấp", required = true) @PathVariable UUID id) {
        if (isFinanceOnlyScope() && !supplierService.isInsuranceEligible(id)) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Finance chỉ được xem nhà cung cấp bảo hiểm đủ điều kiện.");
        }
        return ResponseEntity.ok(ApiResponse.success(supplierService.detail(id)));
    }

    @Operation(
            summary = "Cập nhật thông tin nhà cung cấp",
            description =
                    "Cập nhật thông tin chi tiết của nhà cung cấp (tên, thông tin liên hệ, giấy"
                        + " phép)")
    @PreAuthorize("hasAuthority('SUPPLIER_UPDATE')")
    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<Supplier>> update(
            @Parameter(description = "ID nhà cung cấp", required = true) @PathVariable UUID id,
            @Valid @RequestBody SupplierRequest request) {
        return ResponseEntity.ok(ApiResponse.success(supplierService.update(id, request)));
    }

    @Operation(
            summary = "Xóa nhà cung cấp chưa sử dụng",
            description =
                    "Xóa nhà cung cấp nếu chưa liên kết với bất kỳ tour tham quan hay hợp đồng nào")
    @PreAuthorize("hasAuthority('SUPPLIER_DELETE')")
    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteUnused(
            @Parameter(description = "ID nhà cung cấp cần xóa", required = true) @PathVariable
                    UUID id) {
        supplierService.deleteUnused(id);
        return ResponseEntity.ok(ApiResponse.success("Deleted unused supplier successfully", null));
    }

    @Operation(
            summary = "Kích hoạt nhà cung cấp",
            description = "Chuyển trạng thái nhà cung cấp sang ACTIVE để có thể liên kết tour")
    @PreAuthorize("hasAuthority('SUPPLIER_STATUS_CHANGE')")
    @PatchMapping("/{id}/activate")
    public ResponseEntity<ApiResponse<Supplier>> activate(
            @Parameter(description = "ID nhà cung cấp", required = true) @PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(supplierService.activate(id)));
    }

    @Operation(
            summary = "Ngừng kích hoạt nhà cung cấp",
            description =
                    "Chuyển trạng thái nhà cung cấp sang INACTIVE để tạm dừng sử dụng dịch vụ")
    @PreAuthorize("hasAuthority('SUPPLIER_STATUS_CHANGE')")
    @PatchMapping("/{id}/deactivate")
    public ResponseEntity<ApiResponse<Supplier>> deactivate(
            @Parameter(description = "ID nhà cung cấp", required = true) @PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(supplierService.deactivate(id)));
    }

    @Operation(
            summary = "Ghi nhận xác minh nhà cung cấp",
            description =
                    "Ghi nhận lịch sử kiểm tra, đánh giá và xác minh năng lực nhà cung cấp bởi nhân"
                        + " viên")
    @PreAuthorize("hasAuthority('SUPPLIER_VERIFY')")
    @PostMapping("/{id}/verification")
    public ResponseEntity<ApiResponse<Supplier>> recordVerification(
            @Parameter(description = "ID nhà cung cấp", required = true) @PathVariable UUID id,
            @Valid @RequestBody SupplierVerificationRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        UUID employeeId = getAuthenticatedEmployeeId(principal);

        return ResponseEntity.ok(
                ApiResponse.success(supplierService.recordVerification(id, request, employeeId)));
    }

    @Operation(
            summary = "Kiểm tra tính hợp lệ nhà cung cấp",
            description = "Xác thực tính hợp lệ của hồ sơ và thông tin nhà cung cấp")
    @PreAuthorize("hasAuthority('SUPPLIER_VALIDATE')")
    @PostMapping("/{id}/validate")
    public ResponseEntity<ApiResponse<Map<String, String>>> validate(
            @Parameter(description = "ID nhà cung cấp cần kiểm tra", required = true) @PathVariable
                    UUID id) {
        supplierService.validateSupplier(id);

        return ResponseEntity.ok(
                ApiResponse.success(Map.of("message", "Supplier information is valid")));
    }

    public record ClassificationRequest(
            @jakarta.validation.constraints.NotNull SupplierService.Engagement engagementType,
            @jakarta.validation.constraints.NotEmpty java.util.Set<@jakarta.validation.constraints.NotNull Capability> capabilities) {}

    @GetMapping("/classifications")
    @PreAuthorize("hasAuthority('SUPPLIER_READ')")
    public ApiResponse<List<SupplierService.Classification>> classifications(
            @RequestParam(required = false) SupplierService.Capability capability,
            @RequestParam(required = false) SupplierService.Engagement engagementType) {
        if (isFinanceOnlyScope()) {
            if (capability != null && capability != SupplierService.Capability.INSURANCE) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Finance chỉ được lọc nhà cung cấp bảo hiểm (capability=INSURANCE).");
            }
            return ApiResponse.success(supplierService.classificationsInsuranceEligible(engagementType));
        }
        return ApiResponse.success(supplierService.classifications(capability, engagementType));
    }

    private boolean isFinanceOnlyScope() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof CasmsPrincipal principal)) {
            return false;
        }
        return principal.hasRole(com.casms.identity.enums.Role.FINANCE_OFFICER)
                && !principal.hasAnyRole(
                        com.casms.identity.enums.Role.ADMIN,
                        com.casms.identity.enums.Role.OPERATIONS_MANAGER,
                        com.casms.identity.enums.Role.ACTIVITY_SERVICE_MANAGER);
    }

    @GetMapping("/reference-options")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATIONS_MANAGER','ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<SupplierService.ReferenceOptions> referenceOptions() {
        return ApiResponse.success(supplierService.referenceOptions());
    }

    @GetMapping("/{id}/supply-catalog")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATIONS_MANAGER','ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<SupplierService.SupplyCatalogView> supplyCatalog(
            @PathVariable UUID id,
            @RequestParam(required = false) UUID contractId) {
        if (isFinanceOnlyScope() && !supplierService.isInsuranceEligible(id)) {
            throw new org.springframework.security.access.AccessDeniedException("Finance chỉ được xem nhà cung cấp bảo hiểm đủ điều kiện.");
        }
        return ApiResponse.success(supplierService.supplyCatalog(id, contractId));
    }

    @GetMapping("/{id}/readiness")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATIONS_MANAGER','ACTIVITY_SERVICE_MANAGER','CRUISE_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<SupplierService.SupplierReadiness> readiness(@PathVariable UUID id) {
        if (isFinanceOnlyScope() && !supplierService.isInsuranceEligible(id)) {
            throw new org.springframework.security.access.AccessDeniedException("Finance chỉ được xem nhà cung cấp bảo hiểm đủ điều kiện.");
        }
        return ApiResponse.success(supplierService.readiness(id));
    }

    @PutMapping("/{id}/classification")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.Classification> classify(@PathVariable UUID id,
            @Valid @RequestBody ClassificationRequest request) {
        return ApiResponse.success(supplierService.classify(id, request.engagementType(), request.capabilities()));
    }

    public record ContractRequest(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=80) String code,
            @jakarta.validation.constraints.NotNull SupplierService.Engagement engagementType,
            @jakarta.validation.constraints.NotNull java.time.LocalDate validFrom,
            @jakarta.validation.constraints.NotNull java.time.LocalDate validTo,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=20000) String terms) {}

    public record OfferingRequest(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=80) String code,
            UUID serviceId, UUID activityId, UUID excursionId,
            @jakarta.validation.constraints.Size(max=150) String workforcePosition, UUID shipId, UUID areaId,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=30) String unit,
            @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero
            @jakarta.validation.constraints.Digits(integer=15,fraction=4) java.math.BigDecimal unitCost,
            @jakarta.validation.constraints.NotNull SupplierService.Currency currency,
            @jakarta.validation.constraints.Positive Integer maxQuantity,
            @jakarta.validation.constraints.Size(max=20000) String terms,
            @jakarta.validation.constraints.NotNull SupplierService.CostComponent costComponent,
            SupplierService.FulfillmentMode fulfillmentMode,
            Boolean menuGoodsIncludedInContract) {}

    @GetMapping("/{id}/contracts")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_READ')")
    public ApiResponse<List<SupplierService.Contract>> contracts(@PathVariable UUID id) {
        return ApiResponse.success(supplierService.contracts(id));
    }

    @PostMapping("/{id}/contracts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.Contract> createContract(@PathVariable UUID id,
            @Valid @RequestBody ContractRequest request, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(supplierService.createContract(id,
                new SupplierService.ContractDraft(request.code(), request.engagementType(),
                        request.validFrom(), request.validTo(), request.terms()), principal.getUserId()));
    }

    public record ContractActivationRequest(
            @jakarta.validation.constraints.NotNull java.time.LocalDate signedOn,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=2000) String documentRef) {}

    public record ContractRenewalRequest(
            @jakarta.validation.constraints.NotNull SupplierService.Engagement engagementType,
            @jakarta.validation.constraints.NotNull java.time.LocalDate validFrom,
            @jakarta.validation.constraints.NotNull java.time.LocalDate validTo,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=20000) String terms) {}

    @PostMapping("/{id}/contracts/{contractId}/activate")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.Contract> activateContract(@PathVariable UUID id, @PathVariable UUID contractId,
            @Valid @RequestBody ContractActivationRequest request) {
        return ApiResponse.success(supplierService.activateContract(id, contractId, request.signedOn(), request.documentRef()));
    }

    @PostMapping("/{id}/contracts/{contractId}/renew")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.Contract> renewContract(@PathVariable UUID id, @PathVariable UUID contractId,
            @Valid @RequestBody ContractRenewalRequest request, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(supplierService.renewContract(id, contractId,
                new SupplierService.ContractDraft(null, request.engagementType(), request.validFrom(),
                        request.validTo(), request.terms()), principal.getUserId()));
    }

    @GetMapping("/{id}/contracts/{contractId}/offerings")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_READ')")
    public ApiResponse<List<SupplierService.Offering>> offerings(@PathVariable UUID id, @PathVariable UUID contractId) {
        return ApiResponse.success(supplierService.offerings(id, contractId));
    }

    @PostMapping("/{id}/contracts/{contractId}/offerings")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.Offering> createOffering(@PathVariable UUID id, @PathVariable UUID contractId,
            @Valid @RequestBody OfferingRequest request) {
        return ApiResponse.success(supplierService.createOffering(id, contractId,
                new SupplierService.Offering(null, request.code(), request.serviceId(), request.activityId(),
                        request.excursionId(), request.workforcePosition(), request.shipId(), request.areaId(),
                        request.unit(), request.unitCost(), request.currency().name(), request.maxQuantity(),
                        request.terms(), request.costComponent(), request.fulfillmentMode(),
                        Boolean.TRUE.equals(request.menuGoodsIncludedInContract()))));
    }

    public record StationRequest(@jakarta.validation.constraints.NotNull UUID areaId,
            @jakarta.validation.constraints.NotNull UUID terminalId,
            @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero Long expectedRevision) {}

    @GetMapping("/{id}/contracts/{contractId}/offerings/{offeringId}/stations")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_READ')")
    public ApiResponse<List<SupplierService.ServiceStation>> stations(@PathVariable UUID id,
            @PathVariable UUID contractId, @PathVariable UUID offeringId) {
        return ApiResponse.success(supplierService.stations(id, contractId, offeringId));
    }

    public record RetireOfferingRequest(String reason) {}

    @PutMapping("/{id}/contracts/{contractId}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.Contract> updateDraftContract(
            @PathVariable UUID id, @PathVariable UUID contractId,
            @Valid @RequestBody ContractRequest request) {
        return ApiResponse.success(supplierService.updateDraftContract(id, contractId,
                new SupplierService.ContractDraft(request.code(), request.engagementType(),
                        request.validFrom(), request.validTo(), request.terms())));
    }

    @DeleteMapping("/{id}/contracts/{contractId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public void deleteDraftContract(@PathVariable UUID id, @PathVariable UUID contractId) {
        supplierService.deleteDraftContract(id, contractId);
    }

    @PutMapping("/{id}/contracts/{contractId}/offerings/{offeringId}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.Offering> updateDraftOffering(
            @PathVariable UUID id, @PathVariable UUID contractId, @PathVariable UUID offeringId,
            @Valid @RequestBody OfferingRequest request) {
        return ApiResponse.success(supplierService.updateDraftOffering(id, contractId, offeringId,
                new SupplierService.Offering(offeringId, request.code(), request.serviceId(), request.activityId(),
                        request.excursionId(), request.workforcePosition(), request.shipId(), request.areaId(),
                        request.unit(), request.unitCost(), request.currency() == null ? "VND" : request.currency().name(), request.maxQuantity(), request.terms(),
                        request.costComponent(), request.fulfillmentMode(),
                        Boolean.TRUE.equals(request.menuGoodsIncludedInContract()))));
    }

    @DeleteMapping("/{id}/contracts/{contractId}/offerings/{offeringId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public void deleteDraftOffering(
            @PathVariable UUID id, @PathVariable UUID contractId, @PathVariable UUID offeringId) {
        supplierService.deleteDraftOffering(id, contractId, offeringId);
    }

    @PostMapping("/{id}/contracts/{contractId}/offerings/{offeringId}/retire")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.Offering> retireOffering(
            @PathVariable UUID id, @PathVariable UUID contractId, @PathVariable UUID offeringId,
            @RequestBody(required = false) RetireOfferingRequest request) {
        return ApiResponse.success(supplierService.retireOffering(id, contractId, offeringId,
                request == null ? null : request.reason()));
    }

    @DeleteMapping("/{id}/contracts/{contractId}/offerings/{offeringId}/stations/{shipId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public void removeStation(
            @PathVariable UUID id, @PathVariable UUID contractId, @PathVariable UUID offeringId,
            @PathVariable UUID shipId) {
        supplierService.removeStation(id, contractId, offeringId, shipId);
    }

    @PutMapping("/{id}/contracts/{contractId}/offerings/{offeringId}/stations/{shipId}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.ServiceStation> saveStation(@PathVariable UUID id,
            @PathVariable UUID contractId, @PathVariable UUID offeringId, @PathVariable UUID shipId,
            @Valid @RequestBody StationRequest request, @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(supplierService.saveStation(id, contractId, offeringId, shipId,
                new SupplierService.StationChange(request.areaId(), request.terminalId(), request.expectedRevision()),
                principal.getUserId()));
    }

    public record RosterRequest(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=80) String memberCode,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=180) String fullName,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=80) String positionCode,
            @jakarta.validation.constraints.Size(max=80) String credentialType,
            @jakarta.validation.constraints.Size(max=2000) String credentialReference,
            java.time.LocalDate credentialValidUntil,
            @jakarta.validation.constraints.NotNull SupplierService.MemberStatus status,
            @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero Long expectedRevision) {
        SupplierService.RosterInput toInput() {
            return new SupplierService.RosterInput(memberCode, fullName, positionCode, credentialType,
                    credentialReference, credentialValidUntil, status, expectedRevision);
        }
    }

    @GetMapping("/{id}/workforce")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_READ')")
    public ApiResponse<List<SupplierService.RosterMember>> roster(@PathVariable UUID id,
            @RequestParam(required = false) SupplierService.MemberStatus status) {
        return ApiResponse.success(supplierService.roster(id, status));
    }

    @PostMapping("/{id}/workforce")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.RosterMember> createRosterMember(@PathVariable UUID id,
            @Valid @RequestBody RosterRequest request) {
        return ApiResponse.success(supplierService.createRosterMember(id, request.toInput()));
    }

    @PutMapping("/{id}/workforce/{memberId}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierService.RosterMember> updateRosterMember(@PathVariable UUID id,
            @PathVariable UUID memberId, @Valid @RequestBody RosterRequest request) {
        return ApiResponse.success(supplierService.updateRosterMember(id, memberId, request.toInput()));
    }

    private UUID getAuthenticatedEmployeeId(CasmsPrincipal principal) {
        if (principal != null && principal.getUserId() != null) {
            return principal.getUserId();
        }
        return getAuthenticatedEmployeeId();
    }

    private UUID getAuthenticatedEmployeeId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()) {
            Object principal = authentication.getPrincipal();
            if (principal instanceof CasmsPrincipal casmsPrincipal) {
                return casmsPrincipal.getUserId();
            } else if (principal instanceof User user) {
                return user.getUserId();
            } else if (principal instanceof String str) {
                try {
                    return UUID.fromString(str);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        throw new BusinessException(
                HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Yêu cầu xác thực tài khoản nhân viên");
    }
}
