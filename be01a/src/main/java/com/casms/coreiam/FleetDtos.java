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
    enum MaintenanceScope { SHIP, CABIN, AREA }
    enum MaintenanceStatus { SCHEDULED, CANCELLED }
    enum AvailabilityMode { UNCONFIGURED, FIXED_DAILY_WINDOWS, UNRESTRICTED_DAILY, PROGRAM_DETERMINED }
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
    record MappingCompleteness(int deckCount, int areaCount, int modelCabinCount,
                               int boundPhysicalCabinCount, int totalPhysicalCabinCount,
                               Integer sceneNodeCount, boolean binaryAssetAvailable) {}
    record ModelDetail(UUID id, String code, String name, String status, ModelVersion latestVersion,
                       long versionCount, MappingCompleteness mappingCompleteness) {}
    record ModelVersion(UUID id, UUID modelId, int version, String manifestSha256, JsonNode manifest,
                        boolean binaryAssetAvailable, String standardEligibility) {
        ModelVersion(UUID id, UUID modelId, int version, String manifestSha256, JsonNode manifest,
                     boolean binaryAssetAvailable) {
            this(id, modelId, version, manifestSha256, manifest, binaryAssetAvailable, null);
        }
    }
    record BinaryAsset(String assetReference, String sha256, String mimeType, long byteLength, byte[] content) {}

    record ShipCreate(String code, String name, UUID modelVersionId, String registrationNumber,
                      String registrationCountry, Integer operatingCapacity, UUID managerUserId, String reason,
                      BigDecimal cruisingSpeedKnots, String cruisingSpeedSource,
                      BigDecimal maxSpeedKnots, String maxSpeedSource) {
        ShipCreate(String code, String name, UUID modelVersionId, String registrationNumber,
                   String registrationCountry, Integer operatingCapacity, UUID managerUserId, String reason) {
            this(code, name, modelVersionId, registrationNumber, registrationCountry, operatingCapacity, managerUserId, reason, null, null, null, null);
        }
    }
    record ShipPatch(String name, Integer operatingCapacity, ShipOperationalStatus status, Long revision,
                     BigDecimal cruisingSpeedKnots, String cruisingSpeedSource,
                     BigDecimal maxSpeedKnots, String maxSpeedSource) {
        ShipPatch(String name, Integer operatingCapacity, ShipOperationalStatus status, Long revision) {
            this(name, operatingCapacity, status, revision, null, null, null, null);
        }
    }
    record ShipPlanningSpeedPatch(BigDecimal cruisingSpeedKnots, String cruisingSpeedSource,
                                  String reason, Long revision) {}
    record ManagerChange(UUID managerUserId, String reason, Long revision) {}
    record Decommission(String reason, Long revision) {}
    record AreaPatch(Integer operatingCapacity, AreaStatus status, Long revision, Boolean exclusiveOccupancy) {}
    record Ship(UUID id, String code, String name, UUID modelVersionId, String registrationNumber,
                String registrationCountry, int operatingCapacity, String status, long revision, String decommissionReason,
                BigDecimal cruisingSpeedKnots, String cruisingSpeedSource, Instant cruisingSpeedVerifiedAt,
                UUID cruisingSpeedUpdatedBy, String cruisingSpeedUpdateReason,
                BigDecimal maxSpeedKnots, String maxSpeedSource, Instant maxSpeedVerifiedAt) {}
    record Area(UUID id, UUID shipId, UUID modelVersionId, UUID modelAreaId, String code, String deckCode,
                String name, AreaType areaType, Integer operatingCapacity, AreaStatus status, long revision) {}
    record AreaDetail(UUID id, UUID shipId, UUID modelVersionId, UUID modelAreaId, String code, String deckCode,
                      String name, AreaType areaType, Integer modelCapacity, Integer operatingCapacity,
                      boolean capacitySpecified, boolean exclusiveOccupancy, AreaStatus status, long revision,
                      JsonNode geometry, long activeOfferingPlacementCount, long activePosCount) {}
    record BoundArea(UUID shipAreaId, UUID modelAreaId, String modelAreaCode, String deckCode, String name,
                     AreaType areaType, Integer modelCapacity, Integer operatingCapacity, boolean exclusiveOccupancy,
                     AreaStatus status, JsonNode geometry) {}
    record BoundCabin(UUID shipCabinId, String code, String modelCabinCode, String deckCode, UUID cabinTypeId,
                      String cabinTypeCode, int minOccupancy, int maxOccupancy, String status, JsonNode geometry) {}
    record ShipModelBinding(UUID shipId, String shipCode, UUID modelId, String modelCode, UUID modelVersionId,
                            int version, boolean binaryAssetAvailable, String assetUrl, String coordinateSystem,
                            String coordinateUnit, BigDecimal modelUnitsPerMeter, MappingCompleteness mappingCompleteness,
                            List<ModelDeck> decks, List<BoundArea> areas, List<BoundCabin> cabins) {}
    record MaintenanceCreate(MaintenanceScope scopeType, UUID shipCabinId, UUID shipAreaId,
                             Instant startsAt, Instant endsAt, String reason) {}
    record MaintenanceBlock(UUID id, UUID shipId, MaintenanceScope scopeType, UUID shipCabinId, UUID shipAreaId,
                            Instant startsAt, Instant endsAt, String reason, MaintenanceStatus status,
                            long revision, UUID createdBy, Instant createdAt, UUID cancelledBy, Instant cancelledAt) {}
    record CabinTypeAvailability(UUID cabinTypeId, String cabinTypeCode, String cabinTypeName,
                                 int minOccupancy, int maxOccupancy, int totalCabins, int availableCabins,
                                 int unavailableCabins, int availableCapacity) {}
    record AreaAvailabilitySummary(int totalAreas, int activeAreas, int maintenanceBlockedAreas,
                                   int totalAreaOperatingCapacity) {}
    record ShipAvailabilityView(UUID shipId, String shipCode, String shipName, String shipStatus,
                                UUID modelVersionId, boolean available, List<String> unavailabilityReasons,
                                int modelDesignCapacity, int shipOperatingCapacity, int availableCabinCapacity,
                                int feasibleGuestUpperBound, List<CabinTypeAvailability> cabinBreakdown,
                                AreaAvailabilitySummary areaSummary) {}
    record Assignment(UUID id, UUID shipId, UUID managerUserId, UUID assignedBy, Instant assignedAt, Instant effectiveFrom,
                      Instant effectiveTo, String assignmentStatus, String reason, UUID endedBy,
                      String managerUsername) {
        Assignment(UUID id, UUID shipId, UUID managerUserId, UUID assignedBy, Instant assignedAt, Instant effectiveFrom,
                   Instant effectiveTo, String assignmentStatus, String reason, UUID endedBy) {
            this(id, shipId, managerUserId, assignedBy, assignedAt, effectiveFrom, effectiveTo,
                    assignmentStatus, reason, endedBy, null);
        }
    }

    record DailyAvailabilityWindow(String startTime, String endTime, Boolean overnight, List<String> daysOfWeek) {}
    record ImpactedDraftWindow(UUID cruiseId, String cruiseCode, String cruiseTitle, String cruiseStatus,
                               UUID cruiseOfferingId, UUID windowId, Instant startsAt, Instant endsAt,
                               String issueCode, String explanation) {}
    record ModelCabinCandidate(String modelCabinCode, String name, String deckCode,
                               boolean bound, UUID boundShipCabinId, String boundPhysicalCode,
                               UUID boundCabinTypeId, String boundStatus) {}
    record DeviceTypeReference(String code, String displayName, String description) {}

    record PortCreate(String code, String name, String countryCode) {}
    record DestinationCreate(String code, String name, String details) {}
    record Port(UUID id, String code, String name, String countryCode,
                String status, String pointKind, boolean shoreAccessConfirmed,
                boolean hasCoordinates, java.math.BigDecimal latitude, java.math.BigDecimal longitude) {
        Port(UUID id, String code, String name, String countryCode) {
            this(id, code, name, countryCode, "ACTIVE", "PORT", false, false, null, null);
        }
    }
    record Destination(UUID id, UUID portId, String code, String name, String details) {}
    record ShoreLocation(UUID portId, UUID destinationId, String operatingConditions) {}
    record OnboardPlacement(UUID offeringId, UUID modelVersionId, UUID shipAreaId, String operatingConditions,
                            AvailabilityMode availabilityMode, String availabilityTimezone,
                            List<DailyAvailabilityWindow> availabilityWindows, String availabilityNotes) {
        OnboardPlacement(UUID offeringId, UUID modelVersionId, UUID shipAreaId, String operatingConditions) {
            this(offeringId, modelVersionId, shipAreaId, operatingConditions, null, null, null, null);
        }
    }
    record PlacementPatch(String operatingConditions, Long revision,
                          AvailabilityMode availabilityMode, String availabilityTimezone,
                          List<DailyAvailabilityWindow> availabilityWindows, String availabilityNotes) {
        PlacementPatch(String operatingConditions, Long revision) {
            this(operatingConditions, revision, null, null, null, null);
        }
    }
    record PlacementRetire(Long revision) {}
    record Location(UUID id, UUID offeringId, String offeringName, String offeringCode, String offeringSourceType,
                    UUID shipId, UUID shipAreaId, UUID portId, UUID destinationId,
                    String operatingConditions, String status, boolean operationallyEligible,
                    AvailabilityMode availabilityMode, String availabilityTimezone,
                    List<DailyAvailabilityWindow> availabilityWindows, String availabilityNotes,
                    String availabilitySummary) {}
    record OfferingPlacementCandidate(UUID id, String code, String name, String kind, String locationType,
                                      String status, Integer capacity, String sourceType,
                                      UUID supplierId, String supplierName) {}
    record PlacementDetail(UUID id, UUID offeringId, String offeringName, String offeringCode, String offeringSourceType,
                           UUID shipId, UUID shipAreaId, UUID portId, UUID destinationId,
                           String operatingConditions, String status, long revision, boolean operationallyEligible,
                           List<UUID> affectedCruiseIds, long affectedWindowCount, long affectedPosCount,
                           AvailabilityMode availabilityMode, String availabilityTimezone,
                           List<DailyAvailabilityWindow> availabilityWindows, String availabilityNotes,
                           String availabilitySummary, List<ImpactedDraftWindow> impactedDraftWindows) {}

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

    // --- FLEET-STANDARD-01 / 01.1: Model Cabin Profiles, Eligibility & Versioned Ship Model Cutover ---
    record ModelCabinProfileView(UUID id, UUID modelVersionId, String deckCode, String modelCabinCode,
                                 UUID defaultCabinTypeId, String defaultCabinTypeCode, String defaultCabinTypeName,
                                 String displayRoomLabel, BigDecimal marketedAreaM2, int physicalBays,
                                 Integer approvedMinOccupancy, Integer approvedMaxOccupancy,
                                 String approvalStatus, String provenance, long revision,
                                 List<UUID> allowedCabinTypeIds) {}
    record ModelCabinProfileUpsertItem(String deckCode, String modelCabinCode, UUID defaultCabinTypeId,
                                       String displayRoomLabel, BigDecimal marketedAreaM2, Integer physicalBays,
                                       Integer approvedMinOccupancy, Integer approvedMaxOccupancy,
                                       String approvalStatus, String provenance,
                                       List<UUID> allowedCabinTypeIds) {}
    record ModelCabinProfileUpsertRequest(List<ModelCabinProfileUpsertItem> profiles) {}
    record StandardEligibilityUpdateRequest(String standardEligibility) {}
    record StandardEligibilityView(UUID modelId, UUID modelVersionId, String standardEligibility,
                                   int deckCount, int areaCount, int cabinCount, int approvedProfileCount) {}
    record ShipModelBindingHistoryEntry(UUID id, UUID shipId, UUID modelVersionId, String modelCode,
                                        int modelVersion, String bindingState, Instant effectiveFrom,
                                        Instant effectiveTo, String cutoverReason, long revision) {}
    record ShipModelCutoverDryRunRequest(UUID targetModelVersionId, Integer targetOperatingCapacity) {}
    record ShipModelCutoverBlocker(String code, String entityType, UUID entityId, String entityCode, String detail) {}
    record ShipModelCutoverDryRun(UUID shipId, String shipCode, long shipRevision,
                                  UUID currentModelVersionId, UUID targetModelVersionId,
                                  int currentOperatingCapacity, int targetOperatingCapacity,
                                  int targetModelCabins, int targetModelAreas,
                                  boolean eligible, List<ShipModelCutoverBlocker> blockers,
                                  String planHash) {}
    record ShipModelCutoverApplyRequest(UUID targetModelVersionId, Integer targetOperatingCapacity,
                                        Long revision, String planHash, String confirmation, String reason) {}
    record ShipModelCutoverResult(UUID shipId, String shipCode, UUID previousModelVersionId,
                                  UUID currentModelVersionId, int retiredCabins, int retiredAreas,
                                  int materializedCabins, int materializedAreas, long newRevision) {}

    private FleetDtos() {}
}

