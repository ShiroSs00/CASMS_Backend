package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseServiceLocationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/cruise")
public class CruiseServiceLocationController {
    private final CruiseServiceLocationService service;

    public record Proposal(@NotNull UUID serviceId, UUID deckId,
                           @NotBlank @Size(max = 500) String note) {}
    public record UpdateProposal(@NotNull @PositiveOrZero Long expectedRevision, UUID deckId,
                                 @NotBlank @Size(max = 500) String note) {}
    public record BatchProposal(
            @PositiveOrZero Long expectedCruiseRevision,
            @Size(max = 120) String idempotencyKey,
            @NotEmpty @Size(max = 50) List<@NotNull @Valid Proposal> items) {}
    public record Review(@NotNull Long revision, @NotNull Boolean confirm, @Size(max = 500) String note) {}
    public record EditProposal(@NotNull @PositiveOrZero Long expectedRevision, UUID deckId,
                               @NotBlank @Size(max = 500) String note) {}

    @GetMapping("/service-locations/inbox")
    @PreAuthorize("hasRole('SHIP_MANAGER') and hasAuthority('CRUISE_PREPARATION_READ')")
    public ApiResponse<List<CruiseServiceLocationService.InboxItem>> inbox(
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.inbox(actor.getUserId()));
    }

    @GetMapping("/{cruiseId}/service-locations")
    @PreAuthorize("hasAuthority('CRUISE_READ')")
    public ApiResponse<CruiseServiceLocationService.View> view(
            @PathVariable UUID cruiseId, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.view(cruiseId, actor));
    }

    @GetMapping("/{cruiseId}/service-locations/options")
    @PreAuthorize("hasAuthority('CRUISE_READ') and hasAuthority('TOUR_PACKAGE_MANAGE')")
    public ApiResponse<CruiseServiceLocationService.ServiceOptions> options(@PathVariable UUID cruiseId,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="10") int size,
            @RequestParam(required=false) String keyword, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.serviceOptions(cruiseId,page,size,keyword,actor));
    }

    @PostMapping("/{cruiseId}/service-locations")
    @PreAuthorize("hasAuthority('CRUISE_READ') and hasAuthority('TOUR_PACKAGE_MANAGE')")
    public ApiResponse<CruiseServiceLocationService.View> propose(
            @PathVariable UUID cruiseId, @Valid @RequestBody Proposal proposal,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.propose(cruiseId, proposal.serviceId(),
                proposal.deckId(), proposal.note().strip(), actor));
    }

    @PostMapping("/{cruiseId}/service-locations/batch")
    @PreAuthorize("hasAuthority('CRUISE_READ') and hasAuthority('TOUR_PACKAGE_MANAGE')")
    public ApiResponse<CruiseServiceLocationService.BatchResult> proposeBatch(
            @PathVariable UUID cruiseId, @Valid @RequestBody BatchProposal batch,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        var items = batch.items().stream()
                .map(p -> new CruiseServiceLocationService.BatchItem(p.serviceId(), p.deckId(), p.note().strip()))
                .toList();
        return ApiResponse.success(service.proposeBatch(
                cruiseId, batch.expectedCruiseRevision(), batch.idempotencyKey(), items, actor));
    }

    @PutMapping("/{cruiseId}/service-locations/{serviceId}")
    @PreAuthorize("hasAuthority('CRUISE_READ') and hasAuthority('TOUR_PACKAGE_MANAGE')")
    public ApiResponse<CruiseServiceLocationService.View> edit(
            @PathVariable UUID cruiseId, @PathVariable UUID serviceId, @Valid @RequestBody EditProposal input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.edit(cruiseId, serviceId, input.expectedRevision(), input.deckId(),
                input.note().strip(), actor));
    }

    @DeleteMapping("/{cruiseId}/service-locations/{serviceId}")
    @PreAuthorize("hasAuthority('CRUISE_READ') and hasAuthority('TOUR_PACKAGE_MANAGE')")
    public ApiResponse<Void> remove(
            @PathVariable UUID cruiseId, @PathVariable UUID serviceId,
            @RequestParam @PositiveOrZero long expectedRevision, @AuthenticationPrincipal CasmsPrincipal actor) {
        service.remove(cruiseId, serviceId, expectedRevision, actor);
        return ApiResponse.success(null);
    }

    @PostMapping("/{cruiseId}/service-locations/{serviceId}/review")
    @PreAuthorize("hasAuthority('CRUISE_READ') and hasAuthority('CRUISE_PREPARATION_READ')")
    public ApiResponse<CruiseServiceLocationService.View> review(
            @PathVariable UUID cruiseId, @PathVariable UUID serviceId,
            @Valid @RequestBody Review input, @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.review(cruiseId, serviceId, input.revision(), input.confirm(),
                input.note() == null ? null : input.note().strip(), actor));
    }
}
