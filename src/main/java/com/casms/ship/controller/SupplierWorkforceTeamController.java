package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.SupplierWorkforceTeamService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class SupplierWorkforceTeamController {
    private final SupplierWorkforceTeamService service;

    public record TeamRequest(
            String teamCode,
            @NotBlank String teamName,
            @NotBlank String teamType,
            UUID offeringId,
            UUID shipTypeId,
            UUID shipId,
            @NotBlank String trafficScope,
            @PositiveOrZero int minPassengers,
            @Positive int maxPassengers,
            Integer maxCabins,
            @Positive int minTripDays,
            @Positive int maxTripDays,
            @Positive int plannedHeadcount,
            @NotEmpty Map<String, Integer> roleCounts,
            @NotBlank String pricingUnit,
            @NotNull @Positive BigDecimal referenceUnitCostVnd,
            String costComponent,
            @NotBlank String evidence,
            String sourceUrl,
            Long expectedRevision) {
        SupplierWorkforceTeamService.TeamInput toInput() {
            return new SupplierWorkforceTeamService.TeamInput(
                    teamCode, teamName, teamType, offeringId, shipTypeId, shipId, trafficScope,
                    minPassengers, maxPassengers, maxCabins, minTripDays, maxTripDays,
                    plannedHeadcount, roleCounts, pricingUnit, referenceUnitCostVnd,
                    costComponent, evidence, sourceUrl, expectedRevision);
        }
    }

    public record ReplaceMembersRequest(
            @NotNull List<@NotNull UUID> memberIds,
            @NotNull @Positive Long expectedRevision) {}

    public record RevisionActionRequest(Long expectedRevision) {}

    public record RequirementRequest(
            @NotBlank String requirementCode,
            UUID shipTypeId,
            UUID shipId,
            @NotBlank String trafficScope,
            @Positive int maxServicePassengers,
            @Positive int minCrew,
            @Positive int minHousekeeping,
            @NotEmpty Map<String, Integer> minimumRoleCounts,
            Map<String, Object> credentialRequirements,
            @NotBlank String evidence,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            Long expectedRevision,
            SupplierWorkforceTeamService.SaveIntent intent) {
        SupplierWorkforceTeamService.RequirementInput toInput() {
            return new SupplierWorkforceTeamService.RequirementInput(
                    requirementCode, shipTypeId, shipId, trafficScope, maxServicePassengers,
                    minCrew, minHousekeeping, minimumRoleCounts, credentialRequirements,
                    evidence, effectiveFrom, effectiveTo, expectedRevision);
        }
    }

    @GetMapping("/suppliers/{supplierId}/workforce-teams")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER','CRUISE_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<List<SupplierWorkforceTeamService.TeamView>> listTeams(@PathVariable UUID supplierId) {
        return ApiResponse.success(service.listTeams(supplierId));
    }

    @GetMapping("/suppliers/{supplierId}/workforce-teams/{teamId}")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER','CRUISE_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<SupplierWorkforceTeamService.TeamView> getTeam(
            @PathVariable UUID supplierId, @PathVariable UUID teamId) {
        return ApiResponse.success(service.getTeam(supplierId, teamId));
    }

    @PostMapping("/suppliers/{supplierId}/workforce-teams")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierWorkforceTeamService.TeamView> createTeam(
            @PathVariable UUID supplierId, @Valid @RequestBody TeamRequest request) {
        return ApiResponse.success(service.createTeam(supplierId, request.toInput()));
    }

    @PutMapping("/suppliers/{supplierId}/workforce-teams/{teamId}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierWorkforceTeamService.TeamView> updateTeam(
            @PathVariable UUID supplierId, @PathVariable UUID teamId, @Valid @RequestBody TeamRequest request) {
        return ApiResponse.success(service.updateTeam(supplierId, teamId, request.toInput()));
    }

    @PutMapping("/suppliers/{supplierId}/workforce-teams/{teamId}/members")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierWorkforceTeamService.TeamView> replaceMembers(
            @PathVariable UUID supplierId, @PathVariable UUID teamId,
            @Valid @RequestBody ReplaceMembersRequest request) {
        return ApiResponse.success(service.replaceMembers(supplierId, teamId, request.memberIds(), request.expectedRevision()));
    }

    @PostMapping("/suppliers/{supplierId}/workforce-teams/{teamId}/activate")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierWorkforceTeamService.TeamView> activateTeam(
            @PathVariable UUID supplierId, @PathVariable UUID teamId,
            @RequestBody(required = false) RevisionActionRequest request) {
        return ApiResponse.success(service.activateTeam(supplierId, teamId,
                request == null ? null : request.expectedRevision()));
    }

    @PostMapping("/suppliers/{supplierId}/workforce-teams/{teamId}/retire")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('SUPPLIER_UPDATE')")
    public ApiResponse<SupplierWorkforceTeamService.TeamView> retireTeam(
            @PathVariable UUID supplierId, @PathVariable UUID teamId) {
        return ApiResponse.success(service.retireTeam(supplierId, teamId));
    }

    // ---- ShipWorkforceRequirement endpoints ----

    @GetMapping("/workforce-requirements")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER','CRUISE_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<List<SupplierWorkforceTeamService.RequirementView>> listRequirements(
            @RequestParam(required = false) UUID shipId,
            @RequestParam(required = false) UUID shipTypeId,
            @RequestParam(required = false) String status) {
        return ApiResponse.success(service.listRequirements(shipId, shipTypeId, status));
    }

    @GetMapping("/workforce-requirements/{requirementId}")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER','CRUISE_MANAGER','SHIP_MANAGER','FINANCE_OFFICER')")
    public ApiResponse<SupplierWorkforceTeamService.RequirementView> getRequirement(
            @PathVariable UUID requirementId) {
        return ApiResponse.success(service.getRequirement(requirementId));
    }

    @PostMapping("/workforce-requirements")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER')")
    public ApiResponse<SupplierWorkforceTeamService.RequirementView> createRequirement(
            @Valid @RequestBody RequirementRequest request, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.saveRequirement(null, request.toInput(), request.intent(), actor));
    }

    @PutMapping("/workforce-requirements/{requirementId}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER')")
    public ApiResponse<SupplierWorkforceTeamService.RequirementView> updateRequirement(
            @PathVariable UUID requirementId, @Valid @RequestBody RequirementRequest request,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.saveRequirement(requirementId, request.toInput(), request.intent(), actor));
    }

    @PostMapping("/workforce-requirements/{requirementId}/successors")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER')")
    public ApiResponse<SupplierWorkforceTeamService.RequirementView> createSuccessor(
            @PathVariable UUID requirementId, @Valid @RequestBody RequirementRequest request,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.createSuccessor(requirementId, request.toInput(), request.intent(), actor));
    }

    @PostMapping("/workforce-requirements/{requirementId}/approve")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER')")
    public ApiResponse<SupplierWorkforceTeamService.RequirementView> approveRequirement(
            @PathVariable UUID requirementId,
            @RequestBody(required = false) RevisionActionRequest request,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.approveRequirement(requirementId,
                request == null ? null : request.expectedRevision(), actor));
    }

    @PostMapping("/workforce-requirements/{requirementId}/retire")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER')")
    public ApiResponse<SupplierWorkforceTeamService.RequirementView> retireRequirement(
            @PathVariable UUID requirementId) {
        return ApiResponse.success(service.retireRequirement(requirementId));
    }
}
