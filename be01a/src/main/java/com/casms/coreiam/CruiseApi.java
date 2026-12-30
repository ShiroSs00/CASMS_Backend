package com.casms.coreiam;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.casms.coreiam.CruiseDtos.*;

@RestController
@RequestMapping("/api")
class CruiseApi {
    private final CruisePlanningService service;

    CruiseApi(CruisePlanningService service) {
        this.service = service;
    }

    // --- Cabin Types & Physical Ship Cabins ---
    @GetMapping("/cabin-types")
    List<CabinType> cabinTypes(@AuthenticationPrincipal CorePrincipal actor,
                               @RequestParam(required = false) UUID modelVersionId,
                               @RequestParam(required = false) Boolean activeOnly) {
        return service.listCabinTypes(actor, modelVersionId, activeOnly);
    }

    @PostMapping("/cabin-types")
    @ResponseStatus(HttpStatus.CREATED)
    CabinType createCabinType(@AuthenticationPrincipal CorePrincipal actor, @RequestBody CabinTypeCreate body) {
        return service.createCabinType(actor, body);
    }

    @PatchMapping("/cabin-types/{id}")
    CabinType updateCabinType(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                              @RequestBody CabinTypePatch body) {
        return service.updateCabinType(actor, id, body);
    }

    @GetMapping("/ships/{shipId}/cabins")
    List<ShipCabin> shipCabins(@AuthenticationPrincipal CorePrincipal actor,
                               @PathVariable UUID shipId,
                               @RequestParam(required = false, defaultValue = "false") boolean includeHistorical) {
        return service.listShipCabins(actor, shipId, includeHistorical);
    }

    @PostMapping("/ships/{shipId}/cabins")
    @ResponseStatus(HttpStatus.CREATED)
    ShipCabin createShipCabin(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID shipId,
                              @RequestBody ShipCabinCreate body) {
        return service.createShipCabin(actor, shipId, body);
    }

    @PatchMapping("/ships/{shipId}/cabins/{cabinId}")
    ShipCabin updateShipCabin(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID shipId,
                              @PathVariable UUID cabinId, @RequestBody ShipCabinPatch body) {
        return service.updateShipCabin(actor, shipId, cabinId, body);
    }

    // --- Regulations & Cruise Templates ---
    @GetMapping("/regulations")
    List<Regulation> regulations(@AuthenticationPrincipal CorePrincipal actor) {
        return service.listRegulations(actor);
    }

    @PostMapping("/regulations")
    @ResponseStatus(HttpStatus.CREATED)
    Regulation createRegulation(@AuthenticationPrincipal CorePrincipal actor, @RequestBody RegulationCreate body) {
        return service.createRegulation(actor, body);
    }

    @GetMapping("/cruise-templates")
    List<Template> templates(@AuthenticationPrincipal CorePrincipal actor,
                             @RequestParam(required = false) String status,
                             @RequestParam(required = false) String q) {
        return service.listTemplates(actor, status, q);
    }

    @PostMapping("/cruise-templates")
    @ResponseStatus(HttpStatus.CREATED)
    Template createTemplate(@AuthenticationPrincipal CorePrincipal actor, @RequestBody TemplateCreate body) {
        return service.createTemplate(actor, body);
    }

    @PatchMapping("/cruise-templates/{id}")
    Template updateTemplate(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                            @RequestBody TemplatePatch body) {
        return service.updateTemplate(actor, id, body);
    }

    @PostMapping("/cruise-templates/{id}/retire")
    Template retireTemplate(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.retireTemplate(actor, id);
    }

    @PostMapping("/cruise-templates/{id}/versions/{versionId}/retire")
    ItineraryDtos.TemplateVersionView retireTemplateVersion(@AuthenticationPrincipal CorePrincipal actor,
                                                            @PathVariable UUID id,
                                                            @PathVariable UUID versionId) {
        return service.retireTemplateVersion(actor, id, versionId);
    }

    // --- Cruises, Port Calls, Multi-Cabin-Type Pricing & Inventory ---
    @GetMapping("/cruises")
    List<CruiseDetail> cruises(@AuthenticationPrincipal CorePrincipal actor) {
        return service.listCruises(actor);
    }

    @GetMapping("/cruises/summary")
    CruiseSummaryPage cruiseSummaries(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String saleState,
            @RequestParam(required = false) UUID shipId,
            @RequestParam(required = false) LocalDate departureFrom,
            @RequestParam(required = false) LocalDate departureTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "DEPARTURE_DESC") String sort) {
        return service.listCruiseSummaries(actor, q, status, saleState, shipId, departureFrom, departureTo, page, size, sort);
    }

    @PostMapping("/cruises")
    @ResponseStatus(HttpStatus.CREATED)
    CruiseDetail createCruise(@AuthenticationPrincipal CorePrincipal actor, @RequestBody CruiseCreate body) {
        return service.createCruise(actor, body);
    }

    @GetMapping("/cruises/{id}")
    CruiseDetail cruise(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getCruise(actor, id);
    }

    @PatchMapping("/cruises/{id}")
    CruiseDetail patchCruiseDraft(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                  @RequestBody CruiseDraftPatch body) {
        return service.patchCruiseDraft(actor, id, body);
    }

    @PostMapping("/cruises/{id}/ship-replacement/preview")
    ShipReplacementPreview previewShipReplacement(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                                  @RequestBody ShipReplacementRequest body) {
        return service.previewShipReplacement(actor, id, body);
    }

    @PostMapping("/cruises/{id}/ship-replacement")
    CruiseDetail replaceShip(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                             @RequestBody ShipReplacementRequest body) {
        return service.replaceShip(actor, id, body);
    }

    @PostMapping("/cruises/{id}/cabins/reconcile")
    CabinReconcileResult reconcileCabins(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.reconcileCabins(actor, id);
    }

    @GetMapping("/cruises/{id}/regulations")
    List<CruiseRegulationView> cruiseRegulations(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listCruiseRegulations(actor, id);
    }

    @PutMapping("/cruises/{id}/ports")
    List<CruisePortView> putPorts(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                  @RequestBody List<CruisePortInput> body) {
        return service.putPorts(actor, id, body);
    }

    @PutMapping("/cruises/{id}/cabin-prices")
    CruiseCabinTypeSummary putCabinPrice(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                         @RequestBody CruiseCabinPriceInput body) {
        return service.putCabinPrice(actor, id, body);
    }

    @DeleteMapping("/cruises/{id}/cabin-prices/{cabinTypeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteCabinPrice(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                          @PathVariable UUID cabinTypeId) {
        service.deleteCabinPrice(actor, id, cabinTypeId);
    }

    @GetMapping("/cruises/{id}/cabins")
    List<CruiseCabinView> cruiseCabins(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listCruiseCabins(actor, id);
    }

    // --- Commercial Setup: Manager/Role Assignments, Rental Teams, Offerings, Windows, Packages, Costs ---
    @GetMapping("/cruises/{id}/assignments")
    List<CruiseManagerView> listAssignments(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listAssignments(actor, id);
    }

    @PutMapping("/cruises/{id}/manager")
    CruiseManagerView assignManager(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                    @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                    @RequestBody CruiseManagerInput body) {
        return service.assignManager(actor, id, body, parseOptionalRevision(ifMatch));
    }

    @PutMapping("/cruises/{id}/teams")
    CruiseTeamView assignTeam(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                              @RequestBody CruiseTeamInput body) {
        return service.assignTeam(actor, id, body);
    }

    @PutMapping("/cruises/{id}/teams/batch")
    List<CruiseTeamView> assignTeamsBatch(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                          @RequestBody List<CruiseTeamInput> body) {
        return service.assignTeamsBatch(actor, id, body);
    }

    @DeleteMapping("/cruises/{id}/teams/{teamRole}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteTeam(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                    @PathVariable TeamRole teamRole) {
        service.deleteTeam(actor, id, teamRole);
    }

    @GetMapping("/cruises/{id}/offerings")
    List<CruiseOfferingView> listOfferings(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listOfferingsApi(actor, id);
    }

    @GetMapping("/cruises/{id}/offerings/{offeringId}")
    CruiseOfferingView getOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                   @PathVariable UUID offeringId) {
        return service.getOfferingApi(actor, id, offeringId);
    }

    @PostMapping("/cruises/{id}/offerings")
    @ResponseStatus(HttpStatus.CREATED)
    CruiseOfferingView addOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                   @RequestBody CruiseOfferingInput body) {
        return service.addOffering(actor, id, body);
    }

    @PatchMapping("/cruises/{id}/offerings/{offeringId}")
    CruiseOfferingView updateOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                      @PathVariable UUID offeringId, @RequestBody CruiseOfferingPatch body) {
        return service.updateOffering(actor, id, offeringId, body);
    }

    @DeleteMapping("/cruises/{id}/offerings/{offeringId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                        @PathVariable UUID offeringId) {
        service.deleteOffering(actor, id, offeringId);
    }

    @GetMapping("/cruises/{id}/windows")
    List<OfferingWindowView> listWindows(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listWindowsApi(actor, id);
    }

    @PostMapping("/cruises/{id}/offerings/{offeringId}/windows")
    @ResponseStatus(HttpStatus.CREATED)
    OfferingWindowView addOfferingWindow(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                         @PathVariable UUID offeringId, @RequestBody OfferingWindowInput body) {
        return service.addOfferingWindow(actor, id, offeringId, body);
    }

    @PatchMapping("/cruises/{id}/windows/{windowId}")
    OfferingWindowView updateOfferingWindow(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                            @PathVariable UUID windowId, @RequestBody OfferingWindowPatch body) {
        return service.updateOfferingWindow(actor, id, windowId, body);
    }

    @DeleteMapping("/cruises/{id}/windows/{windowId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteOfferingWindow(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                              @PathVariable UUID windowId) {
        service.deleteOfferingWindow(actor, id, windowId);
    }

    @GetMapping("/cruises/{id}/packages")
    List<ServicePackageView> listPackages(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listPackagesApi(actor, id);
    }

    @GetMapping("/cruises/{id}/packages/{packageId}")
    ServicePackageView getPackage(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                  @PathVariable UUID packageId) {
        return service.getPackageApi(actor, id, packageId);
    }

    @PostMapping("/cruises/{id}/packages")
    @ResponseStatus(HttpStatus.CREATED)
    ServicePackageView createPackage(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                     @RequestBody ServicePackageCreate body) {
        return service.createPackage(actor, id, body);
    }

    @PatchMapping("/cruises/{id}/packages/{packageId}")
    ServicePackageView updatePackage(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                     @PathVariable UUID packageId, @RequestBody ServicePackagePatch body) {
        return service.updatePackage(actor, id, packageId, body);
    }

    @DeleteMapping("/cruises/{id}/packages/{packageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deletePackage(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                       @PathVariable UUID packageId) {
        service.deletePackage(actor, id, packageId);
    }

    @GetMapping("/cruises/{id}/costs")
    List<CruiseCostView> listCosts(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listCostsApi(actor, id);
    }

    @GetMapping("/cruises/{id}/costs/{costId}")
    CruiseCostView getCost(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                           @PathVariable UUID costId) {
        return service.getCostApi(actor, id, costId);
    }

    @PostMapping("/cruises/{id}/costs")
    @ResponseStatus(HttpStatus.CREATED)
    CruiseCostView addOperationCost(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                    @RequestBody CruiseCostInput body) {
        return service.addOperationCost(actor, id, body);
    }

    @PatchMapping("/cruises/{id}/costs/{costId}")
    CruiseCostView updateOperationCost(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                       @PathVariable UUID costId, @RequestBody CruiseCostPatch body) {
        return service.updateOperationCost(actor, id, costId, body);
    }

    @DeleteMapping("/cruises/{id}/costs/{costId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteOperationCost(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                             @PathVariable UUID costId) {
        service.deleteOperationCost(actor, id, costId);
    }

    @GetMapping("/cruises/{id}/review-history")
    List<CruiseReviewEventView> reviewHistory(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listReviewHistory(actor, id);
    }

    // --- T-3 Ship Inspection Scaffold ---
    @GetMapping("/cruises/{id}/inspection")
    ShipInspectionView inspection(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getInspection(actor, id);
    }

    @PutMapping("/cruises/{id}/inspection/items")
    ShipInspectionView upsertInspectionItem(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                            @RequestBody InspectionItemInput body) {
        return service.upsertInspectionItem(actor, id, body);
    }

    // --- Readiness, Lifecycle, Sale Control & Economics ---
    @GetMapping("/cruises/{id}/readiness")
    CruiseReadiness readiness(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.readiness(actor, id);
    }

    @PostMapping("/cruises/{id}/submit")
    CruiseDetail submit(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                        @RequestBody CruiseAction body) {
        return service.submit(actor, id, body);
    }

    @PostMapping("/cruises/{id}/approve")
    CruiseDetail approve(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                         @RequestBody CruiseAction body) {
        return service.approve(actor, id, body);
    }

    @PostMapping("/cruises/{id}/reject")
    CruiseDetail reject(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                        @RequestBody CruiseAction body) {
        return service.reject(actor, id, body);
    }

    @PostMapping("/cruises/{id}/cancel")
    CruiseDetail cancel(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                        @RequestBody CruiseAction body) {
        return service.cancel(actor, id, body);
    }

    @PostMapping("/cruises/{id}/sale/open")
    CruiseDetail openSale(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                          @RequestBody CruiseAction body) {
        return service.setSaleControl(actor, id, SaleControl.OPEN, body);
    }

    @PostMapping("/cruises/{id}/sale/suspend")
    CruiseDetail suspendSale(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                             @RequestBody CruiseAction body) {
        return service.setSaleControl(actor, id, SaleControl.SUSPENDED, body);
    }

    @PostMapping("/cruises/{id}/sale/close")
    CruiseDetail closeSale(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                           @RequestBody CruiseAction body) {
        return service.setSaleControl(actor, id, SaleControl.CLOSED, body);
    }

    @PostMapping("/cruises/{id}/economics")
    CruiseEconomicsReport economics(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                    @RequestBody(required = false) EconomicsRequest body) {
        return service.economics(actor, id, body);
    }

    // --- Public Catalogue (Anonymous + Authenticated, Zero Internal Cost/Commission) ---
    @GetMapping("/public/cruises")
    List<PublicCruiseSummary> publicCruises(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) LocalDate departureFrom,
            @RequestParam(required = false) LocalDate departureTo,
            @RequestParam(required = false) Integer minDays,
            @RequestParam(required = false) Integer maxDays,
            @RequestParam(required = false) String originPortCode,
            @RequestParam(required = false) String destinationPortCode,
            @RequestParam(required = false) String country,
            @RequestParam(required = false) Long minPriceVnd,
            @RequestParam(required = false) Long maxPriceVnd,
            @RequestParam(required = false) SaleState saleState,
            @RequestParam(required = false) Integer passengers,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.publicCruises(q, departureFrom, departureTo, minDays, maxDays,
                originPortCode, destinationPortCode, country, minPriceVnd, maxPriceVnd,
                saleState, passengers, sort, page, size);
    }

    @GetMapping("/public/cruises/{id}")
    PublicCruiseDetail publicCruise(@PathVariable UUID id) {
        return service.publicCruiseDetail(id);
    }

    @GetMapping("/public/cruises/{id}/available-cabins")
    PublicAvailableCabinsResponse publicAvailableCabins(
            @PathVariable UUID id,
            @RequestParam(required = false) UUID cabinTypeId,
            @RequestParam(required = false) Integer requestedOccupancy) {
        return service.publicAvailableCabins(id, cabinTypeId, requestedOccupancy);
    }

    private static Long parseOptionalRevision(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        String cleaned = ifMatch.trim();
        if (cleaned.startsWith("W/")) {
            cleaned = cleaned.substring(2).trim();
        }
        if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length() >= 2) {
            cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
        }
        try {
            return Long.parseLong(cleaned);
        } catch (NumberFormatException ex) {
            throw CatalogStore.error(HttpStatus.BAD_REQUEST, "INVALID_IF_MATCH", "If-Match",
                    "Invalid If-Match revision header.");
        }
    }
}
