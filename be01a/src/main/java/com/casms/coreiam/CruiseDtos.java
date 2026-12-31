package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class CruiseDtos {

    enum CruiseStatus { DRAFT, PENDING_APPROVAL, APPROVED, IN_PROGRESS, COMPLETED, CANCELLED }
    enum SaleControl { NOT_OPEN, OPEN, SUSPENDED, CLOSED }
    enum SaleState { NOT_YET_OPEN, OPEN, CLOSED, SUSPENDED, SOLD_OUT }
    enum ScopeKind { COMMON, SPECIFIC }
    enum TeamRole { SHIP_CREW, HOUSEKEEPING_CREW }
    enum CostGroup { MANAGEMENT, OPERATION }
    enum CostType { SHIP_CREW_RENTAL, HOUSEKEEPING_RENTAL, FUEL, SHIP_PORT_FEE, OTHER }
    enum CoverageMode { FULL_VOYAGE, SCHEDULED_WINDOWS }

    // --- Cabin Type & Physical Ship Cabins ---
    record CabinTypeCreate(String code, String name, Integer minOccupancy, Integer maxOccupancy) {}
    record CabinTypePatch(String name, String status, Long revision) {}
    record CabinType(UUID id, String code, String name, int minOccupancy, int maxOccupancy, String status, long revision) {}
    record ShipCabinCreate(UUID cabinTypeId, String deckCode, String code, String modelCabinCode) {}
    record ShipCabinPatch(UUID cabinTypeId, String status, String modelCabinCode, Long revision) {}
    record ShipCabin(UUID id, UUID shipId, UUID modelVersionId, String deckCode, UUID cabinTypeId,
                     String cabinTypeCode, String code, String modelCabinCode, int minOccupancy, int maxOccupancy,
                     String status, long revision, List<UUID> affectedDraftCruiseIds) {}

    // --- Regulations & Templates ---
    record RegulationCreate(String code, ScopeKind scopeKind, String title, String body) {}
    record Regulation(UUID id, String code, int version, ScopeKind scopeKind, String title, String body, String status) {}
    record TemplateCreate(String code, String name, Integer durationDays, JsonNode itinerarySnapshot,
                          List<UUID> standardRegulationIds) {}
    record TemplatePatch(String name, Integer durationDays, List<UUID> standardRegulationIds, Long revision) {}
    record Template(UUID id, String code, String name, int durationDays, JsonNode itinerarySnapshot,
                    List<UUID> standardRegulationIds, String status, long revision) {}
    record CruiseRegulationView(UUID regulationId, String code, int version, ScopeKind scopeKind,
                                String title, String body) {}

    // --- Cruise Core & Schedule ---
    record CruiseCreate(String code, String title, UUID shipId, UUID templateId, UUID templateVersionId,
                        Instant departureAt, Instant returnAt, Instant saleOpenAt, Instant saleCloseAt,
                        String scopeCountry, Integer maxPassengers) {}
    record CruiseDraftPatch(String title, String scopeCountry, Integer maxPassengers,
                            Instant saleOpenAt, Instant saleCloseAt) {}
    record ShipReplacementRequest(UUID candidateShipId, Boolean confirmInvalidateResources) {}
    record ShipReplacementPreview(UUID cruiseId, UUID previousShipId, String previousShipCode,
                                  UUID candidateShipId, String candidateShipCode, UUID candidateModelVersionId,
                                  boolean shipAvailable, int availableCabinCount, int usableCabinCapacity,
                                  int capacityUpperBound, List<UUID> invalidatedOfferingIds,
                                  List<UUID> invalidatedWindowIds, List<UUID> affectedCabinTypeIds,
                                  List<UUID> incompatibleLegIds, List<String> blockers,
                                  List<String> requiredActions) {}
    record CabinReconcileResult(UUID cruiseId, int beforeCabinCount, int afterCabinCount,
                                int addedCount, int removedCount, int usableCabinCapacity,
                                int effectiveMaxPassengers) {}
    record CruisePortInput(Integer seq, UUID portId, Instant arrivalAt, Instant departureAt, Long shipPortFeeVnd) {}
    record CruisePortView(UUID id, int seq, UUID portId, String portCode, String countryCode,
                          Instant arrivalAt, Instant departureAt, long shipPortFeeVnd) {}
    record CruiseCabinPriceInput(UUID cabinTypeId, Long roomPriceVnd) {}
    record CruiseCabinTypeSummary(UUID cabinTypeId, String cabinTypeCode, String cabinTypeName,
                                  int minOccupancy, int maxOccupancy, int totalInventory,
                                  Long roomPriceVnd, boolean priceConfigured, boolean frozen) {}
    record CruiseCabinView(UUID id, UUID shipCabinId, UUID cabinTypeId, String cabinTypeCode, String cabinCode,
                           int minOccupancy, int maxOccupancy, Long roomPriceVnd, String status) {}

    // --- Commercial Setup: Manager/Role Assignments, Teams, Offerings, Windows, Packages, Costs ---
    record CruiseManagerInput(UUID managerUserId, String assignmentType) {}
    record CruiseManagerView(UUID id, UUID cruiseId, UUID managerUserId, String managerUsername, String assignmentType,
                             UUID assignedBy, Instant assignedAt, boolean active) {
        CruiseManagerView(UUID id, UUID cruiseId, UUID managerUserId, String assignmentType,
                          UUID assignedBy, Instant assignedAt, boolean active) {
            this(id, cruiseId, managerUserId, null, assignmentType, assignedBy, assignedAt, active);
        }
    }
    record CruiseTeamInput(TeamRole teamRole, UUID supplierTeamId, UUID contractId) {}
    record CruiseTeamView(UUID id, TeamRole teamRole, UUID supplierId, UUID supplierTeamId, UUID contractId,
                          int headcountInfo, int billableDays, long dayRateVnd, long totalCostVnd,
                          LocalDate validFrom, LocalDate validTo, boolean frozen) {}
    record CruiseOfferingInput(UUID offeringId, UUID placementId, UUID rateId, UUID menuId, CoverageMode coverageMode) {}
    record CruiseOfferingPatch(UUID placementId, UUID rateId, UUID menuId, CoverageMode coverageMode, Boolean clearMenu) {
        CruiseOfferingPatch(UUID placementId, UUID rateId, UUID menuId, CoverageMode coverageMode) {
            this(placementId, rateId, menuId, coverageMode, null);
        }
    }
    record CruiseOfferingView(UUID id, UUID offeringId, UUID placementId, String sourceKind,
                              UUID supplierId, UUID contractId, UUID rateId, UUID menuId,
                              String offeringName, long pricePerPassengerVnd, BigDecimal commissionRate,
                              CoverageMode coverageMode, boolean frozen) {}
    record OfferingWindowInput(UUID cruisePortId, Integer seq, Instant startsAt, Instant endsAt, Integer capacity) {}
    record OfferingWindowPatch(UUID cruisePortId, Integer seq, Instant startsAt, Instant endsAt, Integer capacity, Boolean clearCruisePort) {
        OfferingWindowPatch(UUID cruisePortId, Integer seq, Instant startsAt, Instant endsAt, Integer capacity) {
            this(cruisePortId, seq, startsAt, endsAt, capacity, null);
        }
    }
    record OfferingWindowView(UUID id, UUID cruiseOfferingId, UUID cruisePortId, int seq,
                              Instant startsAt, Instant endsAt, int capacity) {}
    record ServicePackageCreate(String code, String name, List<UUID> cruiseOfferingIds) {}
    record ServicePackagePatch(String name, String status, List<UUID> cruiseOfferingIds, Long revision) {}
    record ServicePackageView(UUID id, String code, String name, long unitPriceVnd, long commissionUnitVnd,
                              long supplierPayableUnitVnd, String status, boolean frozen, long revision,
                              List<UUID> cruiseOfferingIds) {}
    record CruiseCostInput(CostGroup costGroup, CostType costType, String description, Long estimatedVnd) {}
    record CruiseCostPatch(String description, Long estimatedVnd) {}
    record CruiseCostView(UUID id, CostGroup costGroup, CostType costType, String description,
                          long estimatedVnd, Long actualVnd, String derivedSource,
                          String verificationStatus, Long revision,
                          String returnReason, Instant returnedAt, String evidenceRef,
                          Instant verifiedAt) {
        CruiseCostView(UUID id, CostGroup costGroup, CostType costType, String description,
                       long estimatedVnd, Long actualVnd, String derivedSource) {
            this(id, costGroup, costType, description, estimatedVnd, actualVnd, derivedSource, null, null, null, null, null, null);
        }
        CruiseCostView(UUID id, CostGroup costGroup, CostType costType, String description,
                       long estimatedVnd, Long actualVnd, String derivedSource,
                       String verificationStatus, Long revision) {
            this(id, costGroup, costType, description, estimatedVnd, actualVnd, derivedSource,
                    verificationStatus, revision, null, null, null, null);
        }
        CruiseCostView(UUID id, CostGroup costGroup, CostType costType, String description,
                       long estimatedVnd, Long actualVnd, String derivedSource,
                       String verificationStatus, Long revision,
                       String returnReason, Instant returnedAt) {
            this(id, costGroup, costType, description, estimatedVnd, actualVnd, derivedSource,
                    verificationStatus, revision, returnReason, returnedAt, null, null);
        }
        CruiseCostView(UUID id, CostGroup costGroup, CostType costType, String description,
                       long estimatedVnd, Long actualVnd, String derivedSource,
                       String verificationStatus, Long revision,
                       String returnReason, Instant returnedAt, String evidenceRef) {
            this(id, costGroup, costType, description, estimatedVnd, actualVnd, derivedSource,
                    verificationStatus, revision, returnReason, returnedAt, evidenceRef, null);
        }
    }
    record CruiseReviewEventView(UUID id, UUID cruiseId, String decision, UUID actorUserId,
                                 long reviewedRevision, String reason, Instant createdAt) {}

    // --- Ship Inspection (T-3 Readiness Scaffold) ---
    record InspectionItemInput(String itemCode, String label, Boolean mandatory, Boolean passed, String evidenceNote) {}
    record InspectionItemView(UUID id, String itemCode, String label, boolean mandatory, boolean passed,
                              String evidenceNote, UUID checkedBy, Instant checkedAt) {}
    record ShipInspectionView(UUID id, UUID cruiseId, UUID shipId, String status, boolean departureReady,
                              UUID checklistTemplateId, String t3Policy, String dueStatus,
                              List<InspectionItemView> items) {}

    // --- Lifecycle & Readiness ---
    record CruiseAction(Long revision, String reason) {}
    record ReadinessBlocker(UUID entityId, String code, String message) {}
    record ReadinessGroupCheck(String group, String status, int blockerCount, int warningCount, int unknownCount) {}
    record CruiseReadiness(boolean planningReady, boolean approvalReady, boolean sellable,
                           boolean publicDisplayEligible, boolean transactionReady,
                           boolean departureReady, SaleState saleState,
                           List<ReadinessBlocker> blockers,
                           List<ReadinessGroupCheck> checks,
                           List<ItineraryFeasibilityEngine.FeasibilityIssue> issues) {}

    record CruiseDetail(UUID id, String code, String title, UUID shipId, UUID modelVersionId, UUID templateId,
                        UUID templateVersionId,
                        Instant departureAt, Instant returnAt, Instant saleOpenAt, Instant saleCloseAt,
                        String scopeCountry, int maxPassengers, int effectiveMaxPassengers,
                        CruiseStatus status, SaleControl saleControl, SaleState saleState,
                        boolean publicDisplayEligible, boolean sellable, boolean transactionReady,
                        boolean departureReady, long revision,
                        UUID createdBy, UUID submittedBy, UUID approvedBy, Instant approvedAt,
                        CruiseReviewEventView latestReviewEvent,
                        List<CruiseCabinTypeSummary> cabinTypes,
                        List<CruisePortView> ports,
                        List<CruiseTeamView> teams,
                        List<ServicePackageView> packages,
                        List<ReadinessBlocker> blockers) {}

    // --- Economics & Multi-Cabin-Type Break-Even ---
    record EconomicsRequest(BigDecimal targetProfitVnd, Map<UUID, Integer> scenarioRoomsByCabinType,
                            Map<UUID, Integer> scenarioPassengersByPackage) {}

    record OccupancyScenario(String label, int occupancyPercent, int passengers, boolean feasible,
                             Map<String, Integer> roomAllocationByType,
                             Map<String, Integer> packageAllocation,
                             BigDecimal projectedRoomRevenueVnd,
                             BigDecimal projectedGrossPackageVnd,
                             BigDecimal projectedCommissionVnd,
                             BigDecimal projectedSupplierPayableVnd,
                             BigDecimal projectedCompanyRevenueVnd,
                             BigDecimal totalCostVnd,
                             BigDecimal projectedProfitVnd,
                             String infeasibilityReason) {}

    record BreakEvenResult(String basis, BigDecimal targetProfitVnd, String feasibilityStatus,
                           Integer minimumPassengers,
                           Map<String, Integer> roomAllocationByType,
                           Map<String, Integer> packageAllocation,
                           BigDecimal projectedRoomRevenueVnd,
                           BigDecimal projectedCommissionVnd,
                           BigDecimal totalCostVnd,
                           BigDecimal projectedProfitVnd,
                           String reason) {}

    record CruiseEconomicsReport(UUID cruiseId, int effectiveMaxPassengers,
                                 BigDecimal managementCostVnd, BigDecimal operationCostVnd, BigDecimal totalCostVnd,
                                 BigDecimal actualRevenueVnd, BigDecimal actualCostVnd, BigDecimal actualProfitVnd,
                                 OccupancyScenario statedScenario,
                                 List<OccupancyScenario> occupancyScenarios,
                                 BreakEvenResult statedMixBreakEven,
                                 BreakEvenResult optimisticBreakEven,
                                 List<String> blockers) {}

    // --- Public Catalogue (Zero internal commission/cost/contacts!) ---
    record PublicShipSummary(UUID shipId, String code, String name, int operatingCapacity) {}
    record PublicProgramWindow(UUID windowId, int seq, UUID cruisePortId, Instant startsAt, Instant endsAt, int capacity) {}
    record PublicBenefitItem(UUID cruiseOfferingId, String benefitCategory, String name, String description,
                             String locationSummary, String coverageMode, String usageConditions,
                             List<PublicProgramWindow> scheduledWindows) {}
    record PublicRegulationView(String code, int version, String scopeKind, String title, String body) {}
    record PublicCabinType(UUID cabinTypeId, String code, String name, int minOccupancy, int maxOccupancy,
                           int availableCabins, long roomPriceVnd) {}
    record PublicAvailableCabin(UUID cruiseCabinId, UUID cabinTypeId, String cabinTypeCode, String cabinTypeName,
                                String cabinCode, int minOccupancy, int maxOccupancy,
                                long approvedRoomPriceVnd, boolean available,
                                String deckCode, String deckName) {}
    record PublicAvailableCabinsResponse(UUID cruiseId, SaleState saleState, boolean sellable,
                                         boolean transactionReady, int remainingPassengerCapacity,
                                         String eligibilityNote, List<PublicAvailableCabin> cabins) {}
    record PublicPackage(UUID packageId, String code, String name, long unitPriceVnd,
                         List<PublicBenefitItem> benefits) {}
    record PublicPortCall(int seq, String portCode, String portName, String countryCode,
                          Instant arrivalAt, Instant departureAt,
                          Instant earliestDisembarkAt, Instant allAboardDeadlineAt) {}
    record PublicCruiseSummary(UUID id, String code, String title, Instant departureAt, Instant returnAt,
                               Instant saleOpenAt, Instant saleCloseAt, String scopeCountry,
                               int maxPassengers, SaleState saleState, boolean sellable, boolean transactionReady,
                               Long startingRoomPriceVnd,
                               int durationDays, String originPortCode, String originPortName, String shipName,
                               int availableCabins, int remainingPassengerCapacity,
                               Long startingPackagePriceVnd, Long minimumEstimatedBookingPriceVnd,
                               boolean publicDisplayEligible) {}
    record PublicCruiseDetail(UUID id, String code, String title, Instant departureAt, Instant returnAt,
                              Instant saleOpenAt, Instant saleCloseAt, String scopeCountry,
                              int maxPassengers, SaleState saleState, boolean sellable, boolean transactionReady,
                              List<PublicPortCall> itinerary,
                              List<PublicCabinType> cabinTypes,
                              List<PublicPackage> packages,
                              int durationDays, PublicShipSummary shipSummary, int remainingPassengerCapacity,
                              List<PublicBenefitItem> shipIncludedBenefits,
                              List<PublicRegulationView> regulations,
                              boolean publicDisplayEligible) {}

    // --- BE-O01: Additive Bounded Paginated Internal Cruise Summary (Zero N+1) ---
    record CruiseSummaryItem(UUID id, String code, String title, UUID shipId, String shipName,
                             Instant departureAt, Instant returnAt,
                             String status, SaleState saleState, Instant saleOpenAt, Instant saleCloseAt,
                             int maxPassengers, long revision, Instant updatedAt) {}
    record CruiseSummaryPage(List<CruiseSummaryItem> items, long total, int page, int size) {}

    private CruiseDtos() {}
}
