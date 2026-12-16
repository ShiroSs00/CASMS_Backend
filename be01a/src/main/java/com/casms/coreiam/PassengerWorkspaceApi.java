package com.casms.coreiam;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.casms.coreiam.PassengerWorkspaceDtos.*;

@RestController
@RequestMapping("/api")
class PassengerWorkspaceApi {
    private final PassengerWorkspaceService workspace;

    PassengerWorkspaceApi(PassengerWorkspaceService workspace) {
        this.workspace = workspace;
    }

    @GetMapping("/passenger/me/home")
    PassengerHomeView home(@AuthenticationPrincipal CorePrincipal actor) {
        return workspace.home(actor);
    }

    @GetMapping("/passenger/me/trips/{bookingId}")
    PersonalTripDetailView tripDetail(@AuthenticationPrincipal CorePrincipal actor,
                                      @PathVariable UUID bookingId) {
        return workspace.tripDetail(actor, bookingId);
    }

    @GetMapping("/passenger/me/trips/{bookingId}/ship-map")
    ShipMapView shipMap(@AuthenticationPrincipal CorePrincipal actor,
                        @PathVariable UUID bookingId) {
        return workspace.shipMap(actor, bookingId);
    }

    @GetMapping("/passenger/me/trips/{bookingId}/ship-map/asset")
    ResponseEntity<byte[]> shipMapAsset(@AuthenticationPrincipal CorePrincipal actor,
                                        @PathVariable UUID bookingId) {
        FleetDtos.BinaryAsset asset = workspace.shipMapAsset(actor, bookingId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(asset.mimeType()))
                .contentLength(asset.byteLength())
                .eTag("\"" + asset.sha256() + "\"")
                .header("X-Asset-Sha256", asset.sha256())
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + asset.sha256() + ".glb\"")
                .body(asset.content());
    }
}
