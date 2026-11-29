package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.ship.dto.request.CruiseRegulationRequest;
import com.casms.ship.dto.request.RegulationPrecheckRequest;
import com.casms.ship.dto.response.CruiseRegulationResponse;
import com.casms.ship.dto.response.RegulationAssignmentSnapshotResponse;
import com.casms.ship.dto.response.RegulationConflictResponse;
import com.casms.ship.service.CruiseRegulationService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.casms.ship.dto.request.CruisePrivateRegulationRequest;
import com.casms.ship.dto.request.CruisePrivateRegulationUpdate;
import com.casms.ship.dto.response.OperationalRegulationResponse;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

@Tag(
        name = "Cruise Regulation Management",
        description =
                "Quản lý và áp dụng quy định vận hành cho chuyến khởi hành du thuyền (Cruise)")
@RestController
@RequestMapping({"/cruises/{cruiseId}/regulations", "/cruise/{cruiseId}/regulations"})
@RequiredArgsConstructor
public class CruiseRegulationController {
    public record PrivateAction(@NotNull @PositiveOrZero Long expectedRevision) {}

    private final CruiseRegulationService cruiseRegulationService;

    @PostMapping("/private")
    @PreAuthorize("hasAnyRole('CRUISE_MANAGER','OPERATIONS_MANAGER') and hasAuthority('CRUISE_REGULATION_ASSIGN')")
    public ApiResponse<OperationalRegulationResponse> createPrivate(@PathVariable UUID cruiseId,
            @Valid @RequestBody CruisePrivateRegulationRequest input) {
        return ApiResponse.success(cruiseRegulationService.createPrivate(cruiseId, input.toRequest()));
    }

    @PutMapping("/private/{regulationId}")
    @PreAuthorize("hasAnyRole('CRUISE_MANAGER','OPERATIONS_MANAGER') and hasAuthority('CRUISE_REGULATION_ASSIGN')")
    public ApiResponse<OperationalRegulationResponse> updatePrivate(@PathVariable UUID cruiseId,
            @PathVariable UUID regulationId, @Valid @RequestBody CruisePrivateRegulationUpdate input) {
        return ApiResponse.success(cruiseRegulationService.updatePrivate(cruiseId, regulationId, input.expectedRevision(), input.regulation().toRequest()));
    }

    @GetMapping("/private")
    @PreAuthorize("hasAuthority('CRUISE_REGULATION_READ')")
    public ApiResponse<CruiseRegulationService.PrivateWorkspace> privateRegulations(@PathVariable UUID cruiseId) {
        return ApiResponse.success(cruiseRegulationService.privateRegulations(cruiseId));
    }

    @PostMapping("/private/{regulationId}/activate")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_ACTIVATE')")
    public ApiResponse<OperationalRegulationResponse> activatePrivate(@PathVariable UUID cruiseId, @PathVariable UUID regulationId, @Valid @RequestBody PrivateAction input) {
        return ApiResponse.success(cruiseRegulationService.activatePrivate(cruiseId, regulationId, input.expectedRevision()));
    }

    @DeleteMapping("/private/{regulationId}")
    @PreAuthorize("hasAnyRole('CRUISE_MANAGER','OPERATIONS_MANAGER') and hasAuthority('CRUISE_REGULATION_REMOVE')")
    public ResponseEntity<Void> deletePrivate(@PathVariable UUID cruiseId, @PathVariable UUID regulationId, @Valid @RequestBody PrivateAction input) {
        cruiseRegulationService.deletePrivate(cruiseId, regulationId, input.expectedRevision());return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Gán quy định cho chuyến khởi hành",
            description = "Áp dụng một quy định vận hành cụ thể vào chuyến khởi hành du thuyền")
    @PreAuthorize("hasAuthority('CRUISE_REGULATION_ASSIGN')")
    @PostMapping
    public ResponseEntity<ApiResponse<CruiseRegulationResponse>> assign(
            @PathVariable UUID cruiseId, @Valid @RequestBody CruiseRegulationRequest request) {

        request.setCruiseId(cruiseId);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(cruiseRegulationService.assign(request)));
    }

    @Operation(
            summary = "Kiểm tra xung đột trước khi gán cho chuyến khởi hành",
            description = "Precheck xung đột quy định trước khi thực hiện gán cho chuyến khởi hành")
    @PreAuthorize("hasAuthority('CRUISE_REGULATION_READ')")
    @PostMapping("/precheck")
    public ResponseEntity<ApiResponse<RegulationConflictResponse>> precheck(
            @PathVariable UUID cruiseId, @Valid @RequestBody RegulationPrecheckRequest request) {
        return ResponseEntity.ok(
                ApiResponse.success(
                        cruiseRegulationService.precheck(cruiseId, request.getRegulationId())));
    }

    @Operation(
            summary = "Danh sách quy định của chuyến khởi hành",
            description = "Lấy danh sách tất cả các quy định đang áp dụng cho chuyến khởi hành")
    @PreAuthorize("hasAuthority('CRUISE_REGULATION_READ')")
    @GetMapping
    public ResponseEntity<ApiResponse<List<CruiseRegulationResponse>>> list(
            @PathVariable UUID cruiseId) {
        return ResponseEntity.ok(ApiResponse.success(cruiseRegulationService.list(cruiseId)));
    }

    @Operation(
            summary = "Snapshot quy định hiệu lực của chuyến khởi hành",
            description =
                    "Lấy snapshot các quy định hiệu lực trực tiếp và kế thừa của chuyến khởi hành")
    @PreAuthorize("hasAuthority('CRUISE_REGULATION_READ')")
    @GetMapping("/effective")
    public ResponseEntity<ApiResponse<RegulationAssignmentSnapshotResponse>> getEffectiveSnapshot(
            @PathVariable UUID cruiseId, @RequestParam(required = false) Instant at) {
        return ResponseEntity.ok(
                ApiResponse.success(cruiseRegulationService.getEffectiveSnapshot(cruiseId, at)));
    }

    @Operation(
            summary = "Gỡ quy định khỏi chuyến khởi hành",
            description = "Gỡ bỏ áp dụng quy định khỏi chuyến khởi hành")
    @PreAuthorize("hasAuthority('CRUISE_REGULATION_REMOVE')")
    @DeleteMapping("/{regulationId}")
    public ResponseEntity<Void> remove(
            @PathVariable UUID cruiseId, @PathVariable UUID regulationId) {
        cruiseRegulationService.remove(cruiseId, regulationId);
        return ResponseEntity.noContent().build();
    }
}
