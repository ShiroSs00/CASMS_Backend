package com.casms.coreiam;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.Table.*;

@RestController
@RequestMapping("/api")
class CatalogApi {
    private final SupplierCatalog suppliers;
    private final CommercialCatalog commercial;
    private final SupplierContent content;

    CatalogApi(SupplierCatalog suppliers, CommercialCatalog commercial, SupplierContent content) {
        this.suppliers = suppliers;
        this.commercial = commercial;
        this.content = content;
    }

    @GetMapping("/suppliers")
    CatalogStore.Page suppliers(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return suppliers.list(actor, filters);
    }

    @PostMapping("/suppliers")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createSupplier(@AuthenticationPrincipal CorePrincipal actor, @RequestBody Profile body) {
        return suppliers.create(actor, body);
    }

    @GetMapping("/suppliers/{id}")
    Map<String, Object> supplier(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return suppliers.read(actor, id);
    }

    @PatchMapping("/suppliers/{id}")
    Map<String, Object> editSupplier(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody ProfileEdit body) {
        return suppliers.edit(actor, id, body);
    }

    @PutMapping("/suppliers/{id}/capabilities")
    Map<String, Object> updateCapabilities(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Capabilities body) {
        return suppliers.capabilities(actor, id, body);
    }

    @PostMapping("/suppliers/{id}/activate")
    Map<String, Object> activateSupplier(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return suppliers.transition(actor, id, body, true);
    }

    @PostMapping("/suppliers/{id}/deactivate")
    Map<String, Object> deactivateSupplier(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return suppliers.transition(actor, id, body, false);
    }

    @GetMapping("/suppliers/{id}/contracts")
    CatalogStore.Page internalContracts(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return commercial.contracts(actor, id, filters);
    }

    @PostMapping("/suppliers/{id}/contracts")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createContract(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Contract body) {
        return commercial.createContract(actor, id, body);
    }

    @PatchMapping("/suppliers/{id}/contracts/{contractId}")
    Map<String, Object> editContract(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID contractId, @RequestBody ContractEdit body) {
        return commercial.editContract(actor, id, contractId, body);
    }

    @PostMapping("/suppliers/{id}/contracts/{contractId}/submit")
    Map<String, Object> submitContract(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID contractId, @RequestBody Revision body) {
        return commercial.contractTransition(actor, id, contractId, body, "submit");
    }

    @PostMapping("/suppliers/{id}/contracts/{contractId}/approve")
    Map<String, Object> approveContract(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID contractId, @RequestBody Revision body) {
        return commercial.contractTransition(actor, id, contractId, body, "approve");
    }

    @PostMapping("/suppliers/{id}/contracts/{contractId}/terminate")
    Map<String, Object> terminateContract(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID contractId, @RequestBody Revision body) {
        return commercial.contractTransition(actor, id, contractId, body, "terminate");
    }

    @GetMapping("/supplier/me/contracts")
    CatalogStore.Page myContracts(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return commercial.contracts(actor, null, filters);
    }

    @GetMapping("/supplier/me/contracts/{contractId}/rates")
    CatalogStore.Page myRates(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID contractId, @RequestParam Map<String, String> filters) {
        return commercial.rates(actor, null, contractId, filters);
    }

    @PostMapping("/supplier/me/contracts/{contractId}/rates")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> proposeRate(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID contractId, @RequestBody Rate body) {
        return commercial.proposeRate(actor, contractId, body);
    }

    @PatchMapping("/supplier/me/contracts/{contractId}/rates/{rateId}")
    Map<String, Object> editMyRate(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID contractId,
                                   @PathVariable UUID rateId, @RequestBody RateEdit body) {
        return commercial.editRate(actor, contractId, rateId, body);
    }

    @GetMapping("/suppliers/{id}/contracts/{contractId}/rates")
    CatalogStore.Page internalRates(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID contractId, @RequestParam Map<String, String> filters) {
        return commercial.rates(actor, id, contractId, filters);
    }

    @PostMapping("/suppliers/{id}/contracts/{contractId}/rates/{rateId}/approve")
    Map<String, Object> approveRate(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID contractId, @PathVariable UUID rateId, @RequestBody Revision body) {
        return commercial.rateTransition(actor, id, contractId, rateId, body, "approve");
    }

    @PostMapping("/suppliers/{id}/contracts/{contractId}/rates/{rateId}/reject")
    Map<String, Object> rejectRate(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID contractId, @PathVariable UUID rateId, @RequestBody Revision body) {
        return commercial.rateTransition(actor, id, contractId, rateId, body, "reject");
    }

    @PostMapping("/suppliers/{id}/contracts/{contractId}/rates/{rateId}/retire")
    Map<String, Object> retireRate(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID contractId, @PathVariable UUID rateId, @RequestBody Revision body) {
        return commercial.rateTransition(actor, id, contractId, rateId, body, "retire");
    }

    @GetMapping("/supplier/me/offerings")
    CatalogStore.Page myOfferings(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return content.list(actor, OFFERING, null, filters);
    }

    @GetMapping("/supplier/me/offerings/{id}")
    Map<String, Object> myOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return content.read(actor, OFFERING, id);
    }

    @GetMapping("/suppliers/{id}/offerings")
    CatalogStore.Page internalOfferings(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return content.list(actor, OFFERING, id, filters);
    }

    @GetMapping("/suppliers/{id}/offerings/{resourceId}")
    Map<String, Object> internalOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID resourceId) {
        return content.readInternal(actor, OFFERING, id, resourceId);
    }

    @PostMapping("/supplier/me/offerings")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createOffering(@AuthenticationPrincipal CorePrincipal actor, @RequestBody Offering body) {
        return content.createOffering(actor, body, false);
    }

    @PatchMapping("/supplier/me/offerings/{id}")
    Map<String, Object> editOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody OfferingEdit body) {
        return content.editOffering(actor, id, body, false);
    }

    @GetMapping("/supplier/me/products")
    CatalogStore.Page myProducts(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return content.list(actor, PRODUCT, null, filters);
    }

    @GetMapping("/supplier/me/products/{id}")
    Map<String, Object> myProduct(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return content.read(actor, PRODUCT, id);
    }

    @GetMapping("/suppliers/{id}/products")
    CatalogStore.Page internalProducts(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return content.list(actor, PRODUCT, id, filters);
    }

    @GetMapping("/suppliers/{id}/products/{resourceId}")
    Map<String, Object> internalProduct(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID resourceId) {
        return content.readInternal(actor, PRODUCT, id, resourceId);
    }

    @PostMapping("/supplier/me/products")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createProduct(@AuthenticationPrincipal CorePrincipal actor, @RequestBody Product body) {
        return content.createProduct(actor, body);
    }

    @PatchMapping("/supplier/me/products/{id}")
    Map<String, Object> editProduct(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody ProductEdit body) {
        return content.editProduct(actor, id, body);
    }

    @GetMapping("/supplier/me/menus")
    CatalogStore.Page myMenus(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return content.list(actor, MENU, null, filters);
    }

    @GetMapping("/supplier/me/menus/{id}")
    Map<String, Object> myMenu(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return content.read(actor, MENU, id);
    }

    @GetMapping("/suppliers/{id}/menus")
    CatalogStore.Page internalMenus(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return content.list(actor, MENU, id, filters);
    }

    @GetMapping("/suppliers/{id}/menus/{resourceId}")
    Map<String, Object> internalMenu(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID resourceId) {
        return content.readInternal(actor, MENU, id, resourceId);
    }

    @PostMapping("/supplier/me/menus")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createMenu(@AuthenticationPrincipal CorePrincipal actor, @RequestBody Menu body) {
        return content.createMenu(actor, body);
    }

    @PatchMapping("/supplier/me/menus/{id}")
    Map<String, Object> editMenu(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody MenuEdit body) {
        return content.editMenu(actor, id, body);
    }

    @PostMapping("/supplier/me/offerings/{id}/activate")
    Map<String, Object> activateOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return content.offeringTransition(actor, id, body, false, true);
    }

    @PostMapping("/internal/ship-activities/{id}/activate")
    Map<String, Object> activateShipActivity(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return content.offeringTransition(actor, id, body, true, true);
    }

    @PostMapping("/supplier/me/offerings/{id}/retire")
    Map<String, Object> retireOffering(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return content.offeringTransition(actor, id, body, false, false);
    }

    @PostMapping("/internal/ship-activities/{id}/retire")
    Map<String, Object> retireShipActivity(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return content.offeringTransition(actor, id, body, true, false);
    }

    @GetMapping("/internal/ship-activities")
    CatalogStore.Page shipActivities(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return content.shipActivities(actor, filters);
    }

    @PostMapping("/internal/ship-activities")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createShipActivity(@AuthenticationPrincipal CorePrincipal actor, @RequestBody Offering body) {
        return content.createOffering(actor, body, true);
    }

    @PatchMapping("/internal/ship-activities/{id}")
    Map<String, Object> editShipActivity(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody OfferingEdit body) {
        return content.editOffering(actor, id, body, true);
    }

    @PutMapping("/supplier/me/menus/{id}/items")
    Map<String, Object> replaceItems(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Items body) {
        return content.items(actor, id, body);
    }

    @PostMapping("/supplier/me/menus/{id}/publish")
    Map<String, Object> publishMenu(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return content.menuTransition(actor, id, body, true);
    }

    @PostMapping("/supplier/me/menus/{id}/retire")
    Map<String, Object> retireMenu(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return content.menuTransition(actor, id, body, false);
    }

    @PostMapping("/supplier/me/menus/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> newVersion(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Revision body) {
        return content.version(actor, id, body);
    }

    @GetMapping("/supplier/me/teams")
    CatalogStore.Page myTeams(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return commercial.teams(actor, null, filters);
    }

    @PostMapping("/supplier/me/teams")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> proposeMyTeam(@AuthenticationPrincipal CorePrincipal actor, @RequestBody Team body) {
        return commercial.proposeTeam(actor, null, body);
    }

    @GetMapping("/suppliers/{id}/teams")
    CatalogStore.Page internalTeams(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return commercial.teams(actor, id, filters);
    }

    @PostMapping("/suppliers/{id}/teams")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> proposeTeam(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Team body) {
        return commercial.proposeTeam(actor, id, body);
    }

    @PostMapping("/suppliers/{id}/teams/{teamId}/approve")
    Map<String, Object> approveTeam(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID teamId, @RequestBody Revision body) {
        return commercial.teamTransition(actor, id, teamId, body, true);
    }

    @PostMapping("/suppliers/{id}/teams/{teamId}/retire")
    Map<String, Object> retireTeam(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID teamId, @RequestBody Revision body) {
        return commercial.teamTransition(actor, id, teamId, body, false);
    }
}

