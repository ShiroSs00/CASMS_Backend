package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class FleetDtos {
    enum AreaType { SERVICE, ACTIVITY_SPACE, OTHER }
    enum AreaStatus { ACTIVE, INACTIVE }
    enum ShipOperationalStatus { ACTIVE, INACTIVE, MAINTENANCE }
    enum DeviceStatus { ACTIVE, INACTIVE, RETIRED }
    enum Capability {
        FLEET_MODEL_PROVISION, FLEET_MODEL_VERSION, SHIP_PROVISION, SHIP_MANAGER_ASSIGN,
        SHIP_MANAGER_REASSIGN, SHIP_DECOMMISSION
    }

    record Geometry(List<BigDecimal> worldMatrix, List<BigDecimal> boundsMin, List<BigDecimal> boundsMax) {}
    record ModelDeck(String code, String name, Integer ordinal) {}
    record ModelArea(String code, String deckCode, String name, AreaType areaType, Integer capacity,
                     String parentAreaCode, Geometry geometry) {}
    record ModelCabin(String code, String deckCode, String name, Geometry geometry) {}
    record Manifest(Integer schemaVersion, String manufacturer, BigDecimal lengthMeters, BigDecimal beamMeters,
                    BigDecimal grossTonnage, Integer capacity, String coordinateSystem, String coordinateUnit,
                    BigDecimal modelUnitsPerMeter, String assetReference, String assetSha256, List<ModelDeck> decks,
                    List<ModelArea> areas, List<ModelCabin> cabins) {}
    record ModelCreate(String code, String name, Manifest manifest) {}
    record ModelVersionCreate(Manifest manifest) {}
    record Model(UUID id, String code, String name, String status, ModelVersion version) {}
    record ModelVersion(UUID id, UUID modelId, int version, String manifestSha256, JsonNode manifest,
                        boolean binaryAssetAvailable) {}
    record BinaryAsset(String assetReference, String sha256, String mimeType, long byteLength, byte[] content) {}

    record ShipCreate(String code, String name, UUID modelVersionId, String registrationNumber,
                      String registrationCountry, Integer operatingCapacity, UUID managerUserId, String reason) {}
    record ShipPatch(String name, Integer operatingCapacity, ShipOperationalStatus status, Long revision) {}
    record ManagerChange(UUID managerUserId, String reason, Long revision) {}
    record Decommission(String reason, Long revision) {}
    record AreaPatch(Integer operatingCapacity, AreaStatus status, Long revision) {}
    record Ship(UUID id, String code, String name, UUID modelVersionId, String registrationNumber,
                String registrationCountry, int operatingCapacity, String status, long revision, String decommissionReason) {}
    record Area(UUID id, UUID shipId, UUID modelVersionId, UUID modelAreaId, String code, String deckCode,
                String name, AreaType areaType, Integer operatingCapacity, AreaStatus status, long revision) {}
    record Assignment(UUID id, UUID shipId, UUID managerUserId, UUID assignedBy, Instant assignedAt, Instant effectiveFrom,
                      Instant effectiveTo, String assignmentStatus, String reason, UUID endedBy) {}

    record PortCreate(String code, String name, String countryCode) {}
    record DestinationCreate(String code, String name, String details) {}
    record Port(UUID id, String code, String name, String countryCode) {}
    record Destination(UUID id, UUID portId, String code, String name, String details) {}
    record ShoreLocation(UUID portId, UUID destinationId, String operatingConditions) {}
    record OnboardPlacement(UUID offeringId, UUID modelVersionId, UUID shipAreaId, String operatingConditions) {}
    record Location(UUID id, UUID offeringId, UUID shipId, UUID shipAreaId, UUID portId, UUID destinationId,
                    String operatingConditions, boolean operationallyEligible) {}

    record DeviceCreate(String code, String serialNumber, String deviceType, String deviceModel) {}
    record DevicePatch(DeviceStatus status, Long revision) {}
    record PositionChange(UUID shipAreaId, Long revision) {}
    record Device(UUID id, UUID shipId, String code, String serialNumber, String deviceType, String deviceModel,
                  DeviceStatus status, long revision, UUID currentPlacementId) {}
    record Position(UUID id, UUID deviceId, UUID shipId, UUID shipAreaId, Instant placedAt, UUID placedBy,
                    Instant releasedAt, UUID releasedBy) {}
    record SupplierDashboard(UUID supplierId, long productCount, long offeringCount, long menuCount) {}
    record DashboardAggregate(long supplierCount, long productCount, long offeringCount, long menuCount,
                              List<SupplierDashboard> items) {}
    record Page<T>(List<T> items, long total, int page, int size) {}

    private FleetDtos() {}
}

