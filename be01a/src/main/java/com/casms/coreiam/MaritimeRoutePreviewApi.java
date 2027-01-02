package com.casms.coreiam;

import com.casms.coreiam.MaritimeRoutePreviewService.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class MaritimeRoutePreviewApi {
    private final MaritimeRoutePreviewService service;

    MaritimeRoutePreviewApi(MaritimeRoutePreviewService service) {
        this.service = service;
    }

    @PostMapping("/itinerary/route-network/preview")
    RouteNetworkPreviewResponse previewRouteNetwork(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestBody RouteNetworkPreviewRequest body) {
        return service.previewRouteNetwork(actor, body);
    }

    @GetMapping("/itinerary/route-network/provenance-audit")
    LegacyRouteProvenanceAuditResponse auditLegacyRouteProvenance(
            @AuthenticationPrincipal CorePrincipal actor) {
        return service.auditLegacyRouteProvenance(actor);
    }
}
