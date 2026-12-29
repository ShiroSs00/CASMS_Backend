package com.casms.coreiam;

import com.casms.coreiam.ItineraryDtos.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class ItineraryApi {
    private final ItineraryService service;

    ItineraryApi(ItineraryService service) {
        this.service = service;
    }

    // --- ITX-01: Port Metadata ---
    @GetMapping("/ports/{id}")
    PortDetail getPort(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getPort(actor, id);
    }

    @PatchMapping("/ports/{id}")
    PortDetail patchPort(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                         @RequestBody PortPatch body) {
        return service.patchPort(actor, id, body);
    }

    // --- ITX-02: Directional Versioned Route Legs ---
    @GetMapping("/route-legs")
    List<RouteLegView> listRouteLegs(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestParam(required = false) UUID originPortId,
            @RequestParam(required = false) UUID destinationPortId,
            @RequestParam(required = false) UUID shipId,
            @RequestParam(required = false) UUID modelVersionId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate onDate,
            @RequestParam(required = false) String status) {
        return service.listRouteLegs(actor, originPortId, destinationPortId, shipId, modelVersionId, onDate, status);
    }

    @PostMapping("/route-legs")
    @ResponseStatus(HttpStatus.CREATED)
    RouteLegView createRouteLeg(@AuthenticationPrincipal CorePrincipal actor, @RequestBody RouteLegCreate body) {
        return service.createRouteLeg(actor, body);
    }

    @PostMapping("/route-legs/{id}/retire")
    RouteLegView retireRouteLeg(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.retireRouteLeg(actor, id);
    }

    // --- SC01-F: Pre-Save / Draft Read-Only Leg Preview (CRUISE_MANAGER) ---
    @PostMapping("/itinerary/legs/preview")
    DraftLegsPreviewResponse previewDraftLegs(@AuthenticationPrincipal CorePrincipal actor,
                                              @RequestBody DraftLegsPreviewRequest body) {
        return service.previewDraftLegs(actor, body);
    }

    // --- ITX-03 & P03-02: Cruise Template Detail, Versions & Materialization Preview ---
    @GetMapping("/cruise-templates/{id}")
    CruiseDtos.Template getTemplate(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getTemplate(actor, id);
    }

    @GetMapping("/cruise-templates/{id}/versions")
    List<TemplateVersionView> listTemplateVersions(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listTemplateVersions(actor, id);
    }

    @GetMapping("/cruise-templates/{id}/versions/{versionId}")
    TemplateVersionView getTemplateVersion(@AuthenticationPrincipal CorePrincipal actor,
                                           @PathVariable UUID id,
                                           @PathVariable UUID versionId) {
        return service.getTemplateVersion(actor, id, versionId);
    }

    @PostMapping("/cruise-templates/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    TemplateVersionView createTemplateVersion(@AuthenticationPrincipal CorePrincipal actor,
                                              @PathVariable UUID id,
                                              @RequestBody TemplateVersionCreate body) {
        return service.createTemplateVersion(actor, id, body);
    }

    @PostMapping("/cruise-templates/{id}/materialize-preview")
    TemplateMaterializePreviewResponse materializeTemplatePreview(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestBody TemplateMaterializePreviewRequest body) {
        return service.materializeTemplatePreview(actor, id, body);
    }

    // --- ITX-04 & ITX-07: Itinerary Read, Insert-Stop, Impact Preview & Atomic Commit ---
    @GetMapping("/cruises/{id}/itinerary")
    CruiseItineraryView cruiseItinerary(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getCruiseItinerary(actor, id);
    }

    @PostMapping("/cruises/{id}/itinerary/insert-stop-preview")
    InsertStopPreviewResponse insertStopPreview(@AuthenticationPrincipal CorePrincipal actor,
                                                @PathVariable UUID id,
                                                @RequestBody InsertStopPreviewRequest body) {
        return service.previewInsertStop(actor, id, body);
    }

    @PostMapping("/cruises/{id}/itinerary/preview")
    ItineraryPreviewResponse previewItinerary(@AuthenticationPrincipal CorePrincipal actor,
                                              @PathVariable UUID id,
                                              @RequestBody ItineraryMutationRequest body) {
        return service.previewItineraryChange(actor, id, body);
    }

    @PutMapping("/cruises/{id}/itinerary")
    CruiseItineraryView commitItinerary(@AuthenticationPrincipal CorePrincipal actor,
                                        @PathVariable UUID id,
                                        @RequestBody ItineraryMutationRequest body) {
        return service.commitItineraryChange(actor, id, body);
    }

    // --- ITX-05 & ITX-06: Shore Offering Terms, Tour Eligibility & Window Preview ---
    @GetMapping("/offerings/{offeringId}/shore-terms")
    ShoreTermsView getShoreTerms(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID offeringId) {
        return service.getShoreTerms(actor, offeringId);
    }

    @PutMapping("/supplier/me/offerings/{offeringId}/shore-terms")
    ShoreTermsView upsertShoreTerms(@AuthenticationPrincipal CorePrincipal actor,
                                    @PathVariable UUID offeringId,
                                    @RequestBody ShoreTermsUpsert body) {
        return service.upsertShoreTerms(actor, offeringId, body);
    }

    @GetMapping("/cruises/{id}/stops/{stopId}/eligible-activities")
    EligibleActivitiesResponse eligibleActivities(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @PathVariable UUID stopId,
            @RequestParam(required = false) Instant proposedStartAt,
            @RequestParam(required = false) Integer requestedHeadcount) {
        return service.eligibleActivitiesForStop(actor, id, stopId, proposedStartAt, requestedHeadcount);
    }

    @PostMapping("/cruises/{id}/offering-window-preview")
    OfferingWindowPreviewResponse previewOfferingWindow(@AuthenticationPrincipal CorePrincipal actor,
                                                        @PathVariable UUID id,
                                                        @RequestBody OfferingWindowPreviewRequest body) {
        return service.previewOfferingWindow(actor, id, body);
    }

    @GetMapping("/cruises/{id}/shore-confirmations")
    List<ShoreTripConfirmationView> listShoreConfirmations(@AuthenticationPrincipal CorePrincipal actor,
                                                           @PathVariable UUID id) {
        return service.listShoreConfirmations(actor, id);
    }

    @PostMapping("/cruises/{id}/shore-confirmations")
    @ResponseStatus(HttpStatus.CREATED)
    ShoreTripConfirmationView createShoreConfirmation(@AuthenticationPrincipal CorePrincipal actor,
                                                      @PathVariable UUID id,
                                                      @RequestBody ShoreTripConfirmationCreate body) {
        return service.createShoreConfirmation(actor, id, body);
    }

    @PostMapping("/cruises/{id}/shore-confirmations/{confirmationId}/revoke")
    ShoreTripConfirmationView revokeShoreConfirmation(@AuthenticationPrincipal CorePrincipal actor,
                                                      @PathVariable UUID id,
                                                      @PathVariable UUID confirmationId) {
        return service.revokeShoreConfirmation(actor, id, confirmationId);
    }

    @GetMapping("/supplier/me/shore-confirmation-cruises")
    SupplierScopedCruiseDiscoveryPage supplierShoreConfirmationCruises(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "false") boolean includePortMatchedDrafts,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.listSupplierScopedCruises(actor, status, q, includePortMatchedDrafts, page, size);
    }

    @GetMapping("/cruises/{id}/stops/{stopId}/shore-confirmation-candidates")
    List<ShoreConfirmationCandidateView> shoreConfirmationCandidates(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @PathVariable UUID stopId) {
        return service.listShoreConfirmationCandidates(actor, id, stopId);
    }

    // --- ITX-09: Weather Reference & Decision Review ---
    @GetMapping("/cruises/{id}/weather-references")
    List<WeatherReferenceView> weatherReferences(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listWeatherReferences(actor, id);
    }

    @PostMapping("/cruises/{id}/weather-references/refresh")
    List<WeatherReferenceView> refreshWeatherReferences(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.refreshWeatherReferences(actor, id);
    }

    @GetMapping("/cruises/{id}/weather-reviews")
    List<WeatherReviewView> weatherReviews(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listWeatherReviews(actor, id);
    }

    @PostMapping("/cruises/{id}/weather-reviews")
    @ResponseStatus(HttpStatus.CREATED)
    WeatherReviewView createWeatherReview(@AuthenticationPrincipal CorePrincipal actor,
                                          @PathVariable UUID id,
                                          @RequestBody WeatherReviewCreate body) {
        return service.createWeatherReview(actor, id, body);
    }

    // --- ITX-10: Versioned Inspection Checklist Templates ---
    @GetMapping("/inspection-checklist-templates")
    List<ChecklistTemplateView> listChecklistTemplates(@AuthenticationPrincipal CorePrincipal actor) {
        return service.listChecklistTemplates(actor);
    }

    @PostMapping("/inspection-checklist-templates")
    @ResponseStatus(HttpStatus.CREATED)
    ChecklistTemplateView createChecklistTemplate(@AuthenticationPrincipal CorePrincipal actor,
                                                  @RequestBody ChecklistTemplateCreate body) {
        return service.createChecklistTemplate(actor, body);
    }
}
