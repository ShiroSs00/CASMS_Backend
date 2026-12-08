package com.casms.activity.controller;

import com.casms.activity.service.InsuranceReferencePlanService;
import com.casms.common.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

/** OPS catalogue administration. Finance reads via the existing cruise-scoped insurance controller. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/suppliers/{supplierId}/insurance-plans")
public class InsuranceReferencePlanController {
    private final InsuranceReferencePlanService service;
    private static final String READ="hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_READ')";
    private static final String WRITE="hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')";
    public record RevisionInput(int expectedRevision) {}

    @GetMapping @PreAuthorize(READ)
    public ApiResponse<List<InsuranceReferencePlanService.Plan>> list(@PathVariable UUID supplierId){
        return ApiResponse.success(service.list(supplierId));
    }
    @GetMapping("/{planCode}") @PreAuthorize(READ)
    public ApiResponse<InsuranceReferencePlanService.Plan> detail(@PathVariable UUID supplierId,@PathVariable String planCode){
        return ApiResponse.success(service.detail(supplierId,planCode));
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize(WRITE)
    public ApiResponse<InsuranceReferencePlanService.Plan> create(@PathVariable UUID supplierId,@RequestBody InsuranceReferencePlanService.Input body){
        return ApiResponse.success(service.create(supplierId,body));
    }
    @PutMapping("/{planCode}") @PreAuthorize(WRITE)
    public ApiResponse<InsuranceReferencePlanService.Plan> update(@PathVariable UUID supplierId,@PathVariable String planCode,@RequestBody InsuranceReferencePlanService.Input body){
        return ApiResponse.success(service.update(supplierId,planCode,body));
    }
    @PostMapping("/{planCode}/retire") @PreAuthorize(WRITE)
    public ApiResponse<InsuranceReferencePlanService.Plan> retire(@PathVariable UUID supplierId,@PathVariable String planCode,@RequestBody RevisionInput body){
        return ApiResponse.success(service.retire(supplierId,planCode,body.expectedRevision()));
    }
    @DeleteMapping("/{planCode}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize(WRITE)
    public void deleteUnused(@PathVariable UUID supplierId,@PathVariable String planCode,@RequestParam int expectedRevision){
        service.deleteUnused(supplierId,planCode,expectedRevision);
    }
}
