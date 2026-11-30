package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.ship.dto.response.PublicShipModelResponse;
import com.casms.ship.service.ShipModelAssetService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.UUID;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
@RequestMapping("/ships/{shipId}/public-model")
public class PublicShipModelController {
    private final ShipModelAssetService assets;

    @GetMapping
    @PreAuthorize("permitAll()")
    public ResponseEntity<ApiResponse<PublicShipModelResponse>> model(@PathVariable UUID shipId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(assets.publicModel(shipId)));
    }

    @GetMapping("/{modelId}/assets/{*assetPath}")
    @PreAuthorize("permitAll()")
    public ResponseEntity<StreamingResponseBody> asset(
            @PathVariable UUID shipId, @PathVariable UUID modelId, @PathVariable String assetPath,
            HttpServletResponse response) {
        String name = assetPath.startsWith("/") ? assetPath.substring(1) : assetPath;
        var download = assets.publicAsset(shipId, modelId, name);
        StreamingResponseBody body =
                output -> {
                    try { assets.writePublicAsset(shipId, modelId, name, output); }
                    catch (ResponseStatusException unavailable) {
                        if (!response.isCommitted()) {
                            response.resetBuffer(); response.setStatus(404); response.setContentLength(0);
                            response.setHeader("Cache-Control", "no-store");
                        }
                        // No asset bytes are written when publication changed before streaming.
                    }
                };
        // Recheck publication on every request, including after archive/deactivation.
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("model/gltf-binary"))
                .contentLength(download.metadata().size())
                .cacheControl(CacheControl.noStore())
                .body(body);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Void> unavailable() {
        return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
    }
}
