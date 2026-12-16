package com.casms.coreiam;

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
    List<CabinType> cabinTypes(@AuthenticationPrincipal CorePrincipal actor) {
        return service.listCabinTypes(actor);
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
    List<ShipCabin> shipCabins(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID shipId) {
        return service.listShipCabins(actor, shipId);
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
    List<Template> templates(@AuthenticationPrincipal CorePrincipal actor) {
        return service.listTemplates(actor);
    }

    @PostMapping("/cruise-templates")
    @ResponseStatus(HttpStatus.CREATED)
    Template createTemplate(@AuthenticationPrincipal CorePrincipal actor, @RequestBody TemplateCreate body) {
        return service.createTemplate(actor, body);
    }

    // --- Cruises, Port Calls, Multi-Cabin-Type Pricing & Inventory ---
    @GetMapping("/cruises")
    List<CruiseDetail> cruises(@AuthenticationPrincipal CorePrincipal actor) {
        return service.listCruises(actor);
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
                                    @RequestBody CruiseManagerInput body) {
        return service.assignManager(actor, id, body);
    }

    @PutMapping("/cruises/{id}/teams")
    CruiseTeamView assignTeam(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                              @RequestBody CruiseTeamInput body) {
        return service.assignTeam(actor, id, body);
    }

    @PostMapping("/cruises/{id}/offerings")
    @ResponseStatus(HttpStatus.CREATED)
    CruiseOfferingView addOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                   @RequestBody CruiseOfferingInput body) {
        return service.addOffering(actor, id, body);
    }

    @PostMapping("/cruises/{id}/offerings/{offeringId}/windows")
    @ResponseStatus(HttpStatus.CREATED)
    OfferingWindowView addOfferingWindow(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                         @PathVariable UUID offeringId, @RequestBody OfferingWindowInput body) {
        return service.addOfferingWindow(actor, id, offeringId, body);
    }

    @PostMapping("/cruises/{id}/packages")
    @ResponseStatus(HttpStatus.CREATED)
    ServicePackageView createPackage(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                     @RequestBody ServicePackageCreate body) {
        return service.createPackage(actor, id, body);
    }

    @PostMapping("/cruises/{id}/costs")
    @ResponseStatus(HttpStatus.CREATED)
    CruiseCostView addOperationCost(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                    @RequestBody CruiseCostInput body) {
        return service.addOperationCost(actor, id, body);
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
    List<PublicCruiseSummary> publicCruises() {
        return service.publicCruises();
    }

    @GetMapping("/public/cruises/{id}")
    PublicCruiseDetail publicCruise(@PathVariable UUID id) {
        return service.publicCruiseDetail(id);
    }
}
