package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.RegulationDocumentService;
import com.casms.ship.service.RegulationDocumentService.Document;
import com.casms.ship.service.RegulationDocumentService.Input;
import com.casms.ship.service.RegulationDocumentService.Status;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/regulation-documents")
@RequiredArgsConstructor
public class RegulationDocumentController {
    private final RegulationDocumentService service;

    @GetMapping
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_READ')")
    public ApiResponse<List<Document>> documents(@RequestParam(required=false) String documentCode,
            @RequestParam(required=false) Status status, @RequestParam(defaultValue="0") @Min(0) int page,
            @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(service.list(documentCode,status,page,size));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_READ')")
    public ApiResponse<Document> detail(@PathVariable UUID id) {
        return ApiResponse.success(service.detail(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_CREATE')")
    public ApiResponse<Document> create(@Valid @RequestBody Input input,@AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.create(input,actor.getUserId()));
    }

    @PostMapping("/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_CREATE')")
    public ApiResponse<Document> cloneVersion(@PathVariable UUID id,@AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.cloneVersion(id,actor.getUserId()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_UPDATE')")
    public ApiResponse<Document> update(@PathVariable UUID id,@RequestHeader("If-Match") long revision,
            @Valid @RequestBody Input input,@AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.update(id,revision,input,actor.getUserId()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_DELETE')")
    public void delete(@PathVariable UUID id,@RequestHeader("If-Match") long revision,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        service.delete(id,revision,actor.getUserId());
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_ACTIVATE')")
    public ApiResponse<Document> publish(@PathVariable UUID id,@RequestHeader("If-Match") long revision,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.publish(id,revision,actor.getUserId()));
    }

    @PostMapping("/{id}/retire")
    @PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('REGULATION_DEACTIVATE')")
    public ApiResponse<Document> retire(@PathVariable UUID id,@RequestHeader("If-Match") long revision,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(service.retire(id,revision,actor.getUserId()));
    }
}
