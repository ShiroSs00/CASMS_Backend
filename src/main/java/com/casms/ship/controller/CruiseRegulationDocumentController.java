package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.RegulationDocumentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/cruise-plans/{cruiseId}/regulation-documents")
@RequiredArgsConstructor
public class CruiseRegulationDocumentController {
    private final RegulationDocumentService service;

    public record PrivateRegulation(@Size(max=100_000) String content) {}

    @GetMapping
    @PreAuthorize("@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal)")
    public ApiResponse<RegulationDocumentService.CruiseDocuments> documents(
            @PathVariable UUID cruiseId,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.cruiseDocuments(cruiseId, actor));
    }

    @GetMapping("/versions/{documentVersionId}")
    @PreAuthorize("@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal)")
    public ApiResponse<RegulationDocumentService.Document> versionDetail(
            @PathVariable UUID cruiseId,
            @PathVariable UUID documentVersionId) {
        return ApiResponse.success(service.cruiseDocumentVersion(cruiseId, documentVersionId));
    }

    @PutMapping
    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')")
    public ApiResponse<RegulationDocumentService.CruiseDocuments> save(@PathVariable UUID cruiseId,
            @RequestHeader("If-Match") long revision, @Valid @RequestBody PrivateRegulation input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.saveCruiseDocuments(cruiseId, revision, input.content(), actor));
    }
}
