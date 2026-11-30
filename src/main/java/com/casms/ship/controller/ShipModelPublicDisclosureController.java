package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.enums.ShipModelPublicVisibility;
import com.casms.ship.service.ShipModelPublicDisclosureService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/ships/{shipId}/models/{modelId}")
public class ShipModelPublicDisclosureController {
    private final ShipModelPublicDisclosureService disclosure;
    public record AreaInput(@NotNull ShipModelPublicVisibility visibility, @Size(max=200) String publicLabel) {}
    public record Review(@Size(max=1000) String reason) {}

    @GetMapping("/public-disclosure")
    @PreAuthorize("hasAuthority('SHIP_MODEL_READ')")
    public ResponseEntity<ApiResponse<ShipModelPublicDisclosureService.View>> view(
            @PathVariable UUID shipId, @PathVariable UUID modelId, @AuthenticationPrincipal CasmsPrincipal actor) {
        return response(disclosure.view(shipId, modelId, actor));
    }
    @PutMapping("/areas/{areaId}/public-disclosure")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('SHIP_MODEL_PUBLIC_VISIBILITY_UPDATE')")
    public ResponseEntity<ApiResponse<ShipModelPublicDisclosureService.View>> area(
            @PathVariable UUID shipId, @PathVariable UUID modelId, @PathVariable UUID areaId,
            @RequestHeader("If-Match") long revision, @Valid @RequestBody AreaInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return response(disclosure.updateArea(shipId, modelId, areaId, revision, input.visibility(), input.publicLabel(), actor));
    }
    @PostMapping("/public-release/approve")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('SHIP_MODEL_PUBLIC_REVIEW')")
    public ResponseEntity<ApiResponse<ShipModelPublicDisclosureService.View>> approve(
            @PathVariable UUID shipId, @PathVariable UUID modelId, @RequestHeader("If-Match") long revision,
            @Valid @RequestBody(required=false) Review input, @AuthenticationPrincipal CasmsPrincipal actor) {
        return response(disclosure.approve(shipId, modelId, revision, input == null ? null : input.reason(), actor));
    }
    @PostMapping("/public-release/revoke")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('SHIP_MODEL_PUBLIC_REVIEW')")
    public ResponseEntity<ApiResponse<ShipModelPublicDisclosureService.View>> revoke(
            @PathVariable UUID shipId, @PathVariable UUID modelId, @RequestHeader("If-Match") long revision,
            @Valid @RequestBody(required=false) Review input, @AuthenticationPrincipal CasmsPrincipal actor) {
        return response(disclosure.revoke(shipId, modelId, revision, input == null ? null : input.reason(), actor));
    }
    private static ResponseEntity<ApiResponse<ShipModelPublicDisclosureService.View>> response(ShipModelPublicDisclosureService.View view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(view));
    }
}
