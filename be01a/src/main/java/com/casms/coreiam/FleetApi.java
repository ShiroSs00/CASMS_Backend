package com.casms.coreiam;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import java.util.concurrent.TimeUnit;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetDtos.*;

@RestController
@RequestMapping("/api")
class FleetApi {
    private final FleetModels models;
    private final FleetShips ships;
    private final FleetLocations locations;
    private final FleetDevices devices;
    private final FleetCapacityAndMaintenanceService capacity;
    private final AccountService accounts;
    private final SupplierDashboardService dashboards;
    private final SupplierContent content;

    FleetApi(FleetModels models, FleetShips ships, FleetLocations locations, FleetDevices devices,
             FleetCapacityAndMaintenanceService capacity, AccountService accounts, SupplierDashboardService dashboards,
             SupplierContent content) {
        this.models = models;
        this.ships = ships;
        this.locations = locations;
        this.devices = devices;
        this.capacity = capacity;
        this.accounts = accounts;
        this.dashboards = dashboards;
        this.content = content;
    }

    @GetMapping("/ship-models")
    Page<Model> models(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return models.models(actor, filters);
    }

    @PostMapping("/ship-models")
    @ResponseStatus(HttpStatus.CREATED)
    Model provisionModel(@AuthenticationPrincipal CorePrincipal actor, @RequestBody ModelCreate body) {
        return models.provision(actor, body);
    }

    @PostMapping(value = "/ship-models/import-bundle", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Model importModelBundle(@AuthenticationPrincipal CorePrincipal actor,
                            @RequestParam String code,
                            @RequestParam String name,
                            @RequestPart("file") MultipartFile file) {
        return models.provisionFromBundle(actor, code, name, readBytes(file));
    }

    @GetMapping("/ship-models/{id}")
    ModelDetail modelDetail(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return models.detail(actor, id);
    }

    @PostMapping("/ship-models/{id}/retire")
    Model retireModel(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return models.retire(actor, id);
    }

    @GetMapping("/ship-models/{id}/versions")
    Page<ModelVersion> modelVersions(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return models.versions(actor, id, filters);
    }

    @PostMapping("/ship-models/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    ModelVersion newModelVersion(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody ModelVersionCreate body) {
        return models.newVersion(actor, id, body);
    }

    @PostMapping(value = "/ship-models/{id}/versions/import-bundle", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    ModelVersion importModelVersionBundle(@AuthenticationPrincipal CorePrincipal actor,
                                          @PathVariable UUID id,
                                          @RequestPart("file") MultipartFile file) {
        return models.newVersionFromBundle(actor, id, readBytes(file));
    }

    @GetMapping("/ship-models/{id}/versions/{versionId}")
    ModelVersion modelVersion(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID versionId) {
        return models.version(actor, id, versionId);
    }

    @GetMapping("/ship-models/{id}/versions/{versionId}/cabin-profiles")
    List<ModelCabinProfileView> modelVersionCabinProfiles(@AuthenticationPrincipal CorePrincipal actor,
                                                          @PathVariable UUID id,
                                                          @PathVariable UUID versionId) {
        return models.cabinProfiles(actor, id, versionId);
    }

    @PutMapping("/ship-models/{id}/versions/{versionId}/cabin-profiles")
    List<ModelCabinProfileView> upsertModelVersionCabinProfiles(@AuthenticationPrincipal CorePrincipal actor,
                                                                @PathVariable UUID id,
                                                                @PathVariable UUID versionId,
                                                                @RequestBody ModelCabinProfileUpsertRequest body) {
        return models.upsertCabinProfiles(actor, id, versionId, body);
    }

    @PostMapping("/ship-models/{id}/versions/{versionId}/standard-eligibility")
    StandardEligibilityView updateModelVersionStandardEligibility(@AuthenticationPrincipal CorePrincipal actor,
                                                                  @PathVariable UUID id,
                                                                  @PathVariable UUID versionId,
                                                                  @RequestBody StandardEligibilityUpdateRequest body) {
        return models.updateStandardEligibility(actor, id, versionId, body);
    }

    @GetMapping("/ship-models/{id}/versions/{versionId}/asset")
    ResponseEntity<byte[]> modelVersionAsset(@AuthenticationPrincipal CorePrincipal actor,
                                             @PathVariable UUID id,
                                             @PathVariable UUID versionId) {
        BinaryAsset asset = models.versionAsset(actor, id, versionId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(asset.mimeType()))
                .contentLength(asset.byteLength())
                .eTag("\"" + asset.sha256() + "\"")
                .cacheControl(CacheControl.maxAge(365, TimeUnit.DAYS).cachePrivate().immutable())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + asset.sha256() + ".glb\"")
                .body(asset.content());
    }

    @GetMapping("/ships")
    Page<Ship> ships(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return ships.list(actor, filters);
    }

    @PostMapping("/ships")
    @ResponseStatus(HttpStatus.CREATED)
    Ship provisionShip(@AuthenticationPrincipal CorePrincipal actor, @RequestBody ShipCreate body) {
        return ships.provision(actor, body);
    }

    @GetMapping("/ships/availability")
    List<ShipAvailabilityView> shipsAvailability(@AuthenticationPrincipal CorePrincipal actor,
                                                 @RequestParam Instant departureAt,
                                                 @RequestParam Instant returnAt) {
        return capacity.listShipsAvailability(actor, departureAt, returnAt);
    }

    @GetMapping("/ships/{id}")
    Ship ship(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return ships.read(actor, id);
    }

    @PatchMapping("/ships/{id}/planning-speed")
    Ship updateShipPlanningSpeed(@AuthenticationPrincipal CorePrincipal actor,
                                 @PathVariable UUID id,
                                 @RequestBody ShipPlanningSpeedPatch body) {
        return ships.updatePlanningSpeed(actor, id, body);
    }

    @GetMapping("/ships/{id}/availability")
    ShipAvailabilityView shipAvailability(@AuthenticationPrincipal CorePrincipal actor,
                                          @PathVariable UUID id,
                                          @RequestParam Instant departureAt,
                                          @RequestParam Instant returnAt) {
        return capacity.getShipAvailability(actor, id, departureAt, returnAt);
    }

    @GetMapping("/ships/{id}/model-binding")
    ShipModelBinding shipModelBinding(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return ships.modelBinding(actor, id);
    }

    @GetMapping("/ships/{id}/model-bindings")
    List<ShipModelBindingHistoryEntry> shipModelBindingHistory(@AuthenticationPrincipal CorePrincipal actor,
                                                               @PathVariable UUID id) {
        return ships.bindingHistory(actor, id);
    }

    @PostMapping("/ships/{id}/model-cutover/dry-run")
    ShipModelCutoverDryRun dryRunShipModelCutover(@AuthenticationPrincipal CorePrincipal actor,
                                                  @PathVariable UUID id,
                                                  @RequestBody ShipModelCutoverDryRunRequest body) {
        return ships.dryRunModelCutover(actor, id, body);
    }

    @PostMapping("/ships/{id}/model-cutover/apply")
    ShipModelCutoverResult applyShipModelCutover(@AuthenticationPrincipal CorePrincipal actor,
                                                 @PathVariable UUID id,
                                                 @RequestBody ShipModelCutoverApplyRequest body) {
        return ships.applyModelCutover(actor, id, body);
    }

    @GetMapping("/ships/{id}/model-cabin-candidates")
    java.util.List<ModelCabinCandidate> modelCabinCandidates(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return ships.modelCabinCandidates(actor, id);
    }

    @GetMapping("/ships/{id}/maintenance-blocks")
    List<MaintenanceBlock> maintenanceBlocks(@AuthenticationPrincipal CorePrincipal actor,
                                             @PathVariable UUID id,
                                             @RequestParam(required = false) String status) {
        return capacity.listMaintenanceBlocks(actor, id, status);
    }

    @PostMapping("/ships/{id}/maintenance-blocks")
    @ResponseStatus(HttpStatus.CREATED)
    MaintenanceBlock createMaintenanceBlock(@AuthenticationPrincipal CorePrincipal actor,
                                            @PathVariable UUID id,
                                            @RequestBody MaintenanceCreate body) {
        return capacity.createMaintenanceBlock(actor, id, body);
    }

    @PostMapping("/ships/{id}/maintenance-blocks/{blockId}/cancel")
    MaintenanceBlock cancelMaintenanceBlock(@AuthenticationPrincipal CorePrincipal actor,
                                            @PathVariable UUID id,
                                            @PathVariable UUID blockId,
                                            @RequestParam(required = false) Long revision,
                                            @RequestBody(required = false) Map<String, Object> body) {
        Long expectedRev = revision;
        if (expectedRev == null && body != null && body.get("revision") instanceof Number n) {
            expectedRev = n.longValue();
        }
        return capacity.cancelMaintenanceBlock(actor, id, blockId, expectedRev);
    }

    @PatchMapping("/ships/{id}")
    Ship editShip(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody ShipPatch body) {
        return ships.edit(actor, id, body);
    }

    @PostMapping("/ships/{id}/manager/reassign")
    Ship reassignManager(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody ManagerChange body) {
        return ships.reassign(actor, id, body);
    }

    @PostMapping("/ships/{id}/decommission")
    Ship decommission(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody Decommission body) {
        return ships.decommission(actor, id, body);
    }

    @GetMapping("/ships/{id}/manager/history")
    Page<Assignment> managerHistory(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return ships.history(actor, id, filters);
    }

    @GetMapping("/ships/{id}/decks")
    List<ModelDeck> decks(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return ships.decks(actor, id);
    }

    @GetMapping("/ships/{id}/areas")
    Page<Area> areas(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return ships.areas(actor, id, filters);
    }

    @GetMapping("/ships/{id}/areas/{areaId}")
    AreaDetail areaDetail(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID areaId) {
        return ships.readArea(actor, id, areaId);
    }

    @PatchMapping("/ships/{id}/areas/{areaId}")
    Area editArea(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID areaId, @RequestBody AreaPatch body) {
        return ships.editArea(actor, id, areaId, body);
    }

    @GetMapping("/ports")
    Page<Port> ports(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return locations.ports(actor, filters);
    }

    @PostMapping("/ports")
    @ResponseStatus(HttpStatus.CREATED)
    Port createPort(@AuthenticationPrincipal CorePrincipal actor, @RequestBody PortCreate body) {
        return locations.createPort(actor, body);
    }

    @GetMapping("/ports/{id}/destinations")
    Page<Destination> destinations(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return locations.destinations(actor, id, filters);
    }

    @PostMapping("/ports/{id}/destinations")
    @ResponseStatus(HttpStatus.CREATED)
    Destination createDestination(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody DestinationCreate body) {
        return locations.createDestination(actor, id, body);
    }

    @GetMapping("/supplier/me/offerings/{id}/shore-location")
    Location shoreLocation(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return locations.shore(actor, id);
    }

    @PutMapping("/supplier/me/offerings/{id}/shore-location")
    Location putShoreLocation(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody ShoreLocation body) {
        return locations.putShore(actor, id, body);
    }

    @GetMapping("/ships/{id}/offering-placements")
    Page<Location> onboardPlacements(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return locations.onboard(actor, id, filters);
    }

    @GetMapping("/ships/{id}/offering-placement-candidates")
    Page<OfferingPlacementCandidate> onboardPlacementCandidates(@AuthenticationPrincipal CorePrincipal actor,
                                                                @PathVariable UUID id,
                                                                @RequestParam UUID modelVersionId,
                                                                @RequestParam UUID shipAreaId,
                                                                @RequestParam Map<String, String> filters) {
        return locations.onboardCandidates(actor, id, modelVersionId, shipAreaId, filters);
    }

    @PostMapping("/ships/{id}/offering-placements")
    @ResponseStatus(HttpStatus.CREATED)
    Location placeOnboard(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody OnboardPlacement body) {
        return locations.placeOnboard(actor, id, body);
    }

    @GetMapping("/ships/{id}/offering-placements/{placementId}")
    PlacementDetail offeringPlacementDetail(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                            @PathVariable UUID placementId) {
        return locations.placementDetail(actor, id, placementId);
    }

    @PatchMapping("/ships/{id}/offering-placements/{placementId}")
    PlacementDetail updateOfferingPlacement(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                            @PathVariable UUID placementId, @RequestBody PlacementPatch body) {
        return locations.updateOnboardPlacement(actor, id, placementId, body);
    }

    @PostMapping("/ships/{id}/offering-placements/{placementId}/retire")
    PlacementDetail retireOfferingPlacement(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                            @PathVariable UUID placementId, @RequestBody PlacementRetire body) {
        return locations.retireOnboardPlacement(actor, id, placementId, body);
    }

    @DeleteMapping("/ships/{id}/offering-placements/{placementId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteOfferingPlacement(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                 @PathVariable UUID placementId) {
        locations.deleteOnboardPlacement(actor, id, placementId);
    }

    @GetMapping("/pos-device-types")
    java.util.List<DeviceTypeReference> posDeviceTypes(@AuthenticationPrincipal CorePrincipal actor) {
        return devices.deviceTypeReferences(actor);
    }

    @GetMapping("/ships/{id}/pos-devices")
    Page<Device> devices(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestParam Map<String, String> filters) {
        return devices.list(actor, id, filters);
    }

    @PostMapping("/ships/{id}/pos-devices")
    @ResponseStatus(HttpStatus.CREATED)
    Device registerDevice(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @RequestBody DeviceCreate body) {
        return devices.register(actor, id, body);
    }

    @GetMapping("/ships/{id}/pos-devices/{deviceId}")
    Device device(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID deviceId) {
        return devices.read(actor, id, deviceId);
    }

    @PatchMapping("/ships/{id}/pos-devices/{deviceId}")
    Device changeDeviceStatus(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID deviceId, @RequestBody DevicePatch body) {
        return devices.setStatus(actor, id, deviceId, body);
    }

    @GetMapping("/ships/{id}/pos-devices/{deviceId}/placements")
    Page<Position> positionHistory(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID deviceId, @RequestParam Map<String, String> filters) {
        return devices.history(actor, id, deviceId, filters);
    }

    @PostMapping("/ships/{id}/pos-devices/{deviceId}/placements")
    @ResponseStatus(HttpStatus.CREATED)
    Position moveDevice(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID deviceId, @RequestBody PositionChange body) {
        return devices.move(actor, id, deviceId, body);
    }

    @GetMapping("/ships/{id}/pos-placements/{placementId}")
    Position placement(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id, @PathVariable UUID placementId) {
        return devices.placement(actor, id, placementId);
    }

    private static byte[] readBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw error(HttpStatus.BAD_REQUEST);
        }
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw error(HttpStatus.BAD_REQUEST);
        }
    }

    @PostMapping("/fleet-capabilities/{userId}")
    AccountService.FleetCapabilityGrantView grantFleetCapability(@AuthenticationPrincipal CorePrincipal actor,
                                                                 @PathVariable UUID userId,
                                                                 @RequestBody Map<String, String> body) {
        return accounts.grantFleetCapability(actor, userId, body == null ? null : body.get("capability"));
    }

    @DeleteMapping("/fleet-capabilities/{userId}/{capability}")
    AccountService.FleetCapabilityGrantView revokeFleetCapability(@AuthenticationPrincipal CorePrincipal actor,
                                                                  @PathVariable UUID userId,
                                                                  @PathVariable String capability) {
        return accounts.revokeFleetCapability(actor, userId, capability);
    }

    @GetMapping("/supplier/me/dashboard")
    SupplierDashboard supplierDashboard(@AuthenticationPrincipal CorePrincipal actor) {
        return dashboards.own(actor);
    }

    @GetMapping("/internal/supplier-dashboards")
    DashboardAggregate supplierDashboards(@AuthenticationPrincipal CorePrincipal actor, @RequestParam Map<String, String> filters) {
        return dashboards.aggregate(actor, filters);
    }

    @GetMapping("/internal/ship-activities/{id}")
    Map<String, Object> shipActivity(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return content.readShipActivity(actor, id);
    }
}

