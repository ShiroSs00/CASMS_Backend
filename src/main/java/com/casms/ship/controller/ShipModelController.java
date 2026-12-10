package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.ship.dto.request.ShipModelAssetRegisterRequest;
import com.casms.ship.dto.request.ShipModelCabinMappingRequest;
import com.casms.ship.dto.request.ShipModelCreateRequest;
import com.casms.ship.dto.request.ShipModelDeckMappingRequest;
import com.casms.ship.dto.request.ShipModelObjectCreateRequest;
import com.casms.ship.dto.response.ModelImportIssueResponse;
import com.casms.ship.dto.response.ModelImportJobResponse;
import com.casms.ship.dto.response.Ship3dConfigurationResponse;
import com.casms.ship.dto.response.ShipModelAssetResponse;
import com.casms.ship.dto.response.ShipModelAssetUploadResponse;
import com.casms.ship.dto.response.ShipModelManifestRegistrationResponse;
import com.casms.ship.dto.response.ShipModelObjectResponse;
import com.casms.ship.dto.response.ShipModelResponse;
import com.casms.ship.service.ShipModelAssetService;
import com.casms.ship.service.ShipModelAssetStore;
import com.casms.ship.service.ShipModelImportService;
import com.casms.ship.service.ShipModelService;
import com.fasterxml.jackson.databind.JsonNode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.casms.common.exception.BusinessException;
import com.casms.security.principal.CasmsPrincipal;
import jakarta.validation.constraints.Pattern;
import org.springframework.security.core.Authentication;

@Tag(
        name = "Ship 3D Configuration",
        description = "Asset metadata, model node mappings and complete 3D configuration")
@RestController
@RequiredArgsConstructor
@Validated
public class ShipModelController {
    private final ShipModelService service;
    private final ShipModelAssetService assetService;
    private final ShipModelImportService importService;

    @Operation(summary = "Import or update a ship model by code from a ZIP bundle")
    @PreAuthorize("hasAuthority('SHIP_MODEL_UPDATE')")
    @PostMapping(value = "/ships/{shipId}/models/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ModelImportJobResponse> importByCode(
            @PathVariable UUID shipId,
            @RequestParam @Pattern(regexp = "[a-z0-9-]{1,80}") String modelKey,
            @RequestPart("bundle") MultipartFile bundle,
            Authentication authentication) {
        return ApiResponse.success(importService.importByCode(shipId, modelKey, bundle, authentication));
    }

    @Operation(
            summary = "Import physical decks, cabins and areas from a registered model manifest",
            description =
                    "Physical area nodes are stored as FACILITY mappings linked to decks, including"
                        + " spatial metadata. Business service nodes do not create catalogue"
                        + " services or deck-service assignments.")
    @PreAuthorize("hasAuthority('SHIP_MODEL_UPDATE')")
    @PostMapping("/ships/{shipId}/models/{modelId}/imports")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ModelImportJobResponse> importStructure(
            @PathVariable UUID shipId,
            @PathVariable UUID modelId,
            Authentication authentication) {
        return ApiResponse.success(
                importService.importModel(
                        shipId, modelId, authentication == null ? null : authentication.getName()));
    }

    @PreAuthorize("hasAuthority('SHIP_READ')")
    @GetMapping("/ships/{shipId}/models/{modelId}/imports")
    public ApiResponse<List<ModelImportJobResponse>> importHistory(
            @PathVariable UUID shipId, @PathVariable UUID modelId) {
        return ApiResponse.success(importService.history(shipId, modelId));
    }

    @PreAuthorize("hasAuthority('SHIP_READ')")
    @GetMapping("/ships/{shipId}/imports/{jobId}")
    public ApiResponse<ModelImportJobResponse> importJob(
            @PathVariable UUID shipId, @PathVariable UUID jobId) {
        return ApiResponse.success(importService.job(shipId, jobId));
    }

    @PreAuthorize("hasAuthority('SHIP_READ')")
    @GetMapping("/ships/{shipId}/imports/{jobId}/issues")
    public ApiResponse<List<ModelImportIssueResponse>> importIssues(
            @PathVariable UUID shipId, @PathVariable UUID jobId) {
        return ApiResponse.success(importService.issues(shipId, jobId));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_CREATE') and hasAuthority('SHIP_CREATE')")
    @GetMapping("/ship-model-assets")
    public ApiResponse<List<ShipModelAssetStore.StoredBundle>>
            storedAssets() {
        return ApiResponse.success(assetService.listStoredBundles());
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_CREATE') and hasAuthority('SHIP_CREATE')")
    @GetMapping("/ship-model-assets/{modelKey}/preview")
    public ApiResponse<JsonNode> previewStoredAsset(
            @PathVariable String modelKey,
            @RequestParam(required = false) String assetVersion) {
        return ApiResponse.success(assetVersion == null ? assetService.previewStoredBundle(modelKey)
                : assetService.previewStoredBundle(modelKey, assetVersion));
    }

    @PreAuthorize("hasRole('ADMIN') and hasAuthority('SHIP_MODEL_READ')")
    @GetMapping("/ship-model-assets/{modelKey}/versions/{assetVersion}/assets/{*assetPath}")
    public ResponseEntity<StreamingResponseBody> storedAsset(
            @PathVariable String modelKey, @PathVariable String assetVersion,
            @PathVariable String assetPath) {
        String name = assetPath.startsWith("/") ? assetPath.substring(1) : assetPath;
        return streamAsset(assetService.storedAsset(modelKey, assetVersion, name), name);
    }

    @Operation(
            summary = "Upload or update a stored ship model by code",
            description =
                    "At most two stored bundles may contain byte-identical full-model GLB content,"
                        + " across stored bundles. Existing uploads count toward"
                        + " this limit; invalid or rolled-back uploads do not. Creating ships from"
                        + " stored models does not upload another copy.")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('SHIP_MODEL_CREATE')")
    @PostMapping(value = "/ship-model-assets", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ShipModelAssetUploadResponse> uploadAssets(
            @RequestParam @Pattern(regexp = "[a-z0-9-]{1,80}") String modelKey,
            @RequestPart("bundle") MultipartFile bundle) {
        return ApiResponse.success(assetService.uploadBundle(modelKey, bundle));
    }

    @Operation(summary = "Apply a stored model by code to an existing ship")
    @PreAuthorize("hasAnyAuthority('SHIP_MODEL_CREATE', 'SHIP_MODEL_UPDATE')")
    @PostMapping("/ships/{shipId}/models")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Map<String, UUID>> create(
            @PathVariable UUID shipId, @Valid @RequestBody ShipModelAssetRegisterRequest request,
            Authentication authentication) {
        var job = importService.importStoredByCode(shipId, request.modelKey(), authentication);
        return ApiResponse.success(Map.of("id", job.modelId()));
    }

    @Operation(summary = "Retired model registration endpoint", deprecated = true)
    @PreAuthorize("hasAuthority('SHIP_MODEL_CREATE') and hasAuthority('SHIP_CREATE')")
    @PostMapping("/ship-model-assets/{modelKey}/register")
    public ApiResponse<ShipModelManifestRegistrationResponse> registerFromManifest(
            @PathVariable String modelKey) {
        throw new BusinessException(HttpStatus.GONE,
                "SHIP_TYPE_IMPORT_REQUIRED", "Upload the type model using POST /ship-types");
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_READ')")
    @GetMapping("/ships/{shipId}/models")
    public ApiResponse<List<ShipModelResponse>> list(@PathVariable UUID shipId) {
        return ApiResponse.success(service.list(shipId));
    }

    @PreAuthorize("hasAuthority('SHIP_READ')")
    @GetMapping("/ships/{shipId}/models/{modelId}")
    public ApiResponse<ShipModelAssetResponse> detail(
            @PathVariable UUID shipId, @PathVariable UUID modelId, HttpServletRequest request) {
        return ApiResponse.success(assetService.detail(shipId, modelId, request.getContextPath()));
    }

    @PreAuthorize("hasAuthority('SHIP_READ')")
    @GetMapping("/ships/{shipId}/model")
    public ApiResponse<ShipModelAssetResponse> active(
            @PathVariable UUID shipId, HttpServletRequest request) {
        return ApiResponse.success(assetService.active(shipId, request.getContextPath()));
    }

    @PreAuthorize("hasAuthority('SHIP_READ')")
    @GetMapping("/ships/{shipId}/models/{modelId}/deck-mappings")
    public ApiResponse<List<ShipModelDeckMappingRequest>> deckMappings(
            @PathVariable UUID shipId, @PathVariable UUID modelId) {
        return ApiResponse.success(assetService.deckMappings(shipId, modelId));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_UPDATE')")
    @PutMapping("/ships/{shipId}/models/{modelId}/deck-mappings")
    public ApiResponse<String> replaceDeckMappings(
            @PathVariable UUID shipId,
            @PathVariable UUID modelId,
            @RequestBody @Size(max = 100)
                    List<@NotNull @Valid ShipModelDeckMappingRequest> mappings) {
        assetService.replaceDeckMappings(shipId, modelId, mappings);
        return ApiResponse.success("Deck mappings replaced", "Deck mappings replaced");
    }

    @PreAuthorize("hasAuthority('SHIP_READ')")
    @GetMapping("/ships/{shipId}/models/{modelId}/cabin-mappings")
    public ApiResponse<List<ShipModelCabinMappingRequest>> cabinMappings(
            @PathVariable UUID shipId, @PathVariable UUID modelId) {
        return ApiResponse.success(assetService.cabinMappings(shipId, modelId));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_UPDATE')")
    @PutMapping("/ships/{shipId}/models/{modelId}/cabin-mappings")
    public ApiResponse<String> replaceCabinMappings(
            @PathVariable UUID shipId,
            @PathVariable UUID modelId,
            @RequestBody @Size(max = 5000)
                    List<@NotNull @Valid ShipModelCabinMappingRequest> mappings) {
        assetService.replaceCabinMappings(shipId, modelId, mappings);
        return ApiResponse.success("Cabin mappings replaced", "Cabin mappings replaced");
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_PUBLISH')")
    @PostMapping("/ships/{shipId}/models/{modelId}/activate")
    public ApiResponse<String> activate(@PathVariable UUID shipId, @PathVariable UUID modelId) {
        assetService.activate(shipId, modelId);
        return ApiResponse.success("Model activated", "Model activated");
    }

    @Operation(summary = "Reopen an unreferenced READY ship model to DRAFT for area classification")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('SHIP_MODEL_PUBLISH')")
    @PostMapping("/ships/{shipId}/models/{modelId}/reopen-draft")
    public ApiResponse<String> reopenDraft(
            @PathVariable UUID shipId, @PathVariable UUID modelId, Authentication authentication) {
        UUID actorId = authentication != null && authentication.getPrincipal() instanceof CasmsPrincipal p
                ? p.getUserId()
                : null;
        assetService.reopenDraft(shipId, modelId, actorId);
        return ApiResponse.success("Model reopened as draft", "Model reopened as draft");
    }

    @PreAuthorize("hasAuthority('SHIP_READ')")
    @GetMapping("/ships/{shipId}/models/{modelId}/assets/{*assetPath}")
    public ResponseEntity<StreamingResponseBody> asset(
            @PathVariable UUID shipId, @PathVariable UUID modelId, @PathVariable String assetPath) {
        String name = assetPath.startsWith("/") ? assetPath.substring(1) : assetPath;
        return streamAsset(assetService.asset(shipId, modelId, name), name);
    }

    private ResponseEntity<StreamingResponseBody> streamAsset(
            ShipModelAssetService.AssetDownload download, String name) {
        MediaType mediaType =
                name.endsWith(".glb")
                        ? MediaType.parseMediaType("model/gltf-binary")
                        : MediaType.APPLICATION_JSON;
        StreamingResponseBody body =
                output -> assetService.writeAsset(download, output);
        return ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(download.metadata().size())
                .cacheControl(CacheControl.noCache().cachePrivate())
                .body(body);
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_UPDATE')")
    @PutMapping("/ships/{shipId}/models/{modelId}")
    public ApiResponse<ShipModelResponse> update(
            @PathVariable UUID shipId,
            @PathVariable UUID modelId,
            @Valid @RequestBody ShipModelCreateRequest request) {
        return ApiResponse.success(service.update(shipId, modelId, request));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_CREATE')")
    @PostMapping("/ships/{shipId}/models/metadata")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ShipModelResponse> createMetadataReference(
            @PathVariable UUID shipId, @Valid @RequestBody ShipModelCreateRequest request) {
        return ApiResponse.success(service.create(shipId, request));
    }

    @Operation(summary = "Validate and publish a model metadata reference")
    @PreAuthorize("hasAuthority('SHIP_MODEL_PUBLISH')")
    @PostMapping("/ships/{shipId}/models/{modelId}/ready")
    public ApiResponse<ShipModelResponse> ready(
            @PathVariable UUID shipId, @PathVariable UUID modelId) {
        return ApiResponse.success(service.setReady(shipId, modelId));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_PUBLISH')")
    @PostMapping("/ships/{shipId}/models/{modelId}/archive")
    public ApiResponse<ShipModelResponse> archive(
            @PathVariable UUID shipId, @PathVariable UUID modelId) {
        return ApiResponse.success(service.archive(shipId, modelId));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_DELETE')")
    @DeleteMapping("/ships/{shipId}/models/{modelId}/unused")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ApiResponse<Void> deleteDraft(@PathVariable UUID shipId, @PathVariable UUID modelId) {
        service.deleteDraft(shipId, modelId);
        return ApiResponse.success("Draft model deleted", null);
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_OBJECT_CREATE')")
    @PostMapping("/ships/{shipId}/models/{modelId}/objects")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ShipModelObjectResponse> createObject(
            @PathVariable UUID shipId,
            @PathVariable UUID modelId,
            @Valid @RequestBody ShipModelObjectCreateRequest request) {
        return ApiResponse.success(service.createObject(shipId, modelId, request));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_READ')")
    @GetMapping("/ships/{shipId}/models/{modelId}/objects")
    public ApiResponse<List<ShipModelObjectResponse>> listObjects(
            @PathVariable UUID shipId, @PathVariable UUID modelId) {
        return ApiResponse.success(service.listObjects(shipId, modelId));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_OBJECT_UPDATE')")
    @PutMapping("/ships/{shipId}/models/{modelId}/objects/{objectId}")
    public ApiResponse<ShipModelObjectResponse> updateObject(
            @PathVariable UUID shipId,
            @PathVariable UUID modelId,
            @PathVariable UUID objectId,
            @Valid @RequestBody ShipModelObjectCreateRequest request) {
        return ApiResponse.success(service.updateObject(shipId, modelId, objectId, request));
    }

    @PreAuthorize("hasAuthority('SHIP_MODEL_OBJECT_DELETE')")
    @DeleteMapping("/ships/{shipId}/models/{modelId}/objects/{objectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ApiResponse<Void> deleteObject(
            @PathVariable UUID shipId, @PathVariable UUID modelId, @PathVariable UUID objectId) {
        service.deleteObject(shipId, modelId, objectId);
        return ApiResponse.success("Model object mapping deleted", null);
    }

    @Operation(
            summary =
                    "Get ship, model, deck, cabin, facility and BLE anchor configuration for 3D"
                        + " clients",
            description =
                    "Each deck includes physical facilities with transforms, dimensions and"
                        + " original model metadata. Catalogue services are managed separately.")
    @PreAuthorize("hasAuthority('SHIP_CONFIGURATION_READ')")
    @GetMapping("/ships/{shipId}/3d-configuration")
    public ApiResponse<Ship3dConfigurationResponse> configuration(@PathVariable UUID shipId) {
        return ApiResponse.success(service.configuration(shipId));
    }

    @Operation(summary = "Validate the ship's 3D configuration before clients use it")
    @PreAuthorize("hasAuthority('SHIP_CONFIGURATION_VALIDATE')")
    @PostMapping("/ships/{shipId}/3d-configuration/validate")
    public ApiResponse<Void> validate(@PathVariable UUID shipId) {
        service.validateConfiguration(shipId);
        return ApiResponse.success("3D configuration is valid", null);
    }
}
