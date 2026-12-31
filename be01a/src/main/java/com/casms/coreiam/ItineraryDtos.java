package com.casms.coreiam;

import com.casms.coreiam.ItineraryFeasibilityEngine.DurationBasis;
import com.casms.coreiam.ItineraryFeasibilityEngine.FeasibilityIssue;
import com.casms.coreiam.ItineraryFeasibilityEngine.FeasibilityStatus;
import com.casms.coreiam.ItineraryFeasibilityEngine.InsertStopOption;
import com.casms.coreiam.ItineraryFeasibilityEngine.TimeRange;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ItineraryDtos {

    // --- ITX-01: Port Metadata ---
    record PortPatch(
            String name,
            String pointKind,
            Boolean shoreAccessConfirmed,
            BigDecimal latitude,
            BigDecimal longitude,
            String status,
            String sourceReference,
            String confirmedByExternal,
            Instant confirmedAt,
            Long revision
    ) {
        PortPatch(String name, String pointKind, Boolean shoreAccessConfirmed, BigDecimal latitude,
                  BigDecimal longitude, String status, String sourceReference, String confirmedByExternal,
                  Instant confirmedAt) {
            this(name, pointKind, shoreAccessConfirmed, latitude, longitude, status, sourceReference,
                    confirmedByExternal, confirmedAt, null);
        }
    }

    record PortDetail(
            UUID id,
            String code,
            String name,
            String countryCode,
            String pointKind,
            boolean shoreAccessConfirmed,
            BigDecimal latitude,
            BigDecimal longitude,
            String status,
            String sourceReference,
            String confirmedByExternal,
            Instant confirmedAt,
            long revision
    ) {}

    // --- ITX-02: Route Leg Version ---
    record RouteLegCreate(
            UUID originPortId,
            UUID destinationPortId,
            UUID shipModelVersionId,
            UUID shipId,
            Integer confirmedTravelMinutes,
            Integer planningBufferMinutes,
            BigDecimal distanceNauticalMiles,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String status,
            String sourceReference,
            String confirmedByExternal,
            Instant confirmedAt,
            String bufferClassification,
            Integer optionalReserveMinutes
    ) {}

    record RouteLegView(
            UUID id,
            UUID originPortId,
            String originPortCode,
            UUID destinationPortId,
            String destinationPortCode,
            UUID shipModelVersionId,
            UUID shipId,
            int version,
            int confirmedTravelMinutes,
            int planningBufferMinutes,
            String bufferClassification,
            int optionalReserveMinutes,
            int requiredSailingMinutes,
            BigDecimal distanceNauticalMiles,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String status,
            String sourceReference,
            String confirmedByExternal,
            Instant confirmedAt,
            long revision
    ) {}

    // --- ITX-03: Template Version & Materialize Preview ---
    record TemplateStopSpec(
            int seq,
            UUID portId,
            int arrivalOffsetMinutes,
            int departureOffsetMinutes,
            Integer disembarkPrepMinutes,
            Integer allAboardBufferMinutes,
            Long shipPortFeeVnd
    ) {}

    record TemplateLegSpec(
            int seq,
            int fromStopSeq,
            int toStopSeq,
            UUID routeLegVersionId
    ) {}

    record TemplateVersionCreate(
            Integer durationDays,
            Integer durationNights,
            List<TemplateStopSpec> stops,
            List<TemplateLegSpec> legs,
            List<UUID> standardRegulationIds,
            String sourceReference
    ) {}

    record TemplateVersionView(
            UUID id,
            UUID templateId,
            int version,
            int durationDays,
            int durationNights,
            List<TemplateStopSpec> stops,
            List<TemplateLegSpec> legs,
            List<UUID> standardRegulationIds,
            String status,
            String sourceReference,
            Instant createdAt
    ) {}

    record TemplateMaterializePreviewRequest(
            UUID templateVersionId,
            UUID shipId,
            Instant departureAt,
            String scopeCountry
    ) {}

    record MaterializedStopPreview(
            int seq,
            UUID portId,
            String portCode,
            String countryCode,
            Instant plannedArrivalAt,
            Instant earliestDisembarkAt,
            Instant allAboardDeadlineAt,
            Instant plannedDepartureAt,
            long portStayMinutes,
            Long shoreAvailableMinutes,
            long shipPortFeeVnd
    ) {}

    record MaterializedLegPreview(
            int seq,
            int fromStopSeq,
            int toStopSeq,
            UUID fromPortId,
            UUID toPortId,
            UUID routeLegVersionId,
            Instant plannedDepartureAt,
            Instant plannedArrivalAt,
            Integer confirmedTravelMinutes,
            Integer planningBufferMinutes,
            Integer mandatoryBufferMinutes,
            Integer optionalReserveMinutes,
            Integer requiredSailingMinutes,
            Integer minimumTravelMinutes,
            Integer recommendedTravelMinutes,
            Instant planningEarliestArrivalAt,
            Instant earliestArrivalAt,
            Instant recommendedArrivalAt,
            Long allocatedSailingMinutes,
            Long slackMinutes,
            BigDecimal confirmedDistanceNauticalMiles,
            BigDecimal vesselMaxSpeedKnots,
            BigDecimal vesselCruisingSpeedKnots,
            String cruisingSpeedSource,
            BigDecimal requiredAverageSpeedKnots,
            FeasibilityStatus status,
            List<FeasibilityIssue> issues
    ) {}

    // --- SC01-F: Pre-Save / Draft Read-Only Itinerary Leg Preview (CRUISE_MANAGER) ---
    record DraftStopInput(
            int seq,
            UUID portId,
            Instant arrivalAt,
            Instant departureAt
    ) {}

    record DraftLegPinInput(
            int seq,
            int fromStopSeq,
            int toStopSeq,
            UUID routeLegVersionId
    ) {}

    record DraftLegsPreviewRequest(
            UUID cruiseId,
            UUID shipId,
            List<DraftStopInput> stops,
            List<DraftLegPinInput> legs
    ) {}

    record DraftLegsPreviewResponse(
            UUID cruiseId,
            UUID shipId,
            UUID modelVersionId,
            BigDecimal shipMaxSpeedKnots,
            String shipMaxSpeedSource,
            BigDecimal shipCruisingSpeedKnots,
            String shipCruisingSpeedSource,
            FeasibilityStatus overallStatus,
            List<MaterializedLegPreview> legs,
            List<FeasibilityIssue> issues
    ) {}

    record TemplateMaterializePreviewResponse(
            UUID templateId,
            UUID templateVersionId,
            UUID shipId,
            Instant departureAt,
            Instant computedReturnAt,
            int durationDays,
            int durationNights,
            FeasibilityStatus overallStatus,
            List<MaterializedStopPreview> stops,
            List<MaterializedLegPreview> legs,
            List<FeasibilityIssue> issues
    ) {}

    // --- ITX-04 / ITX-07: Itinerary View, Insert-Stop, Impact Preview & Atomic Commit ---
    record CruiseStopDetail(
            UUID id,
            int seq,
            UUID portId,
            String portCode,
            String countryCode,
            Instant arrivalAt,
            Instant earliestDisembarkAt,
            Instant allAboardDeadlineAt,
            Instant departureAt,
            boolean shoreAccessApplicable,
            long portStayMinutes,
            Long shoreAvailableMinutes,
            long shipPortFeeVnd
    ) {}

    record CruiseLegView(
            UUID id,
            int seq,
            UUID fromStopId,
            UUID toStopId,
            UUID fromPortId,
            String fromPortCode,
            UUID toPortId,
            String toPortCode,
            UUID routeLegVersionId,
            Integer confirmedDurationMinutesSnapshot,
            Integer bufferMinutesSnapshot,
            Integer mandatoryBufferMinutes,
            Integer optionalReserveMinutes,
            Integer requiredSailingMinutes,
            Integer minimumTravelMinutes,
            Integer recommendedTravelMinutes,
            Instant plannedDepartureAt,
            Instant plannedArrivalAt,
            Instant planningEarliestArrivalAt,
            Instant earliestArrivalAt,
            Instant recommendedArrivalAt,
            Long allocatedSailingMinutes,
            Long slackMinutes,
            BigDecimal confirmedDistanceNauticalMiles,
            BigDecimal vesselMaxSpeedKnots,
            BigDecimal vesselCruisingSpeedKnots,
            String cruisingSpeedSource,
            BigDecimal requiredAverageSpeedKnots,
            String provenanceSnapshot,
            FeasibilityStatus status,
            List<FeasibilityIssue> issues
    ) {}

    record CruiseItineraryView(
            UUID cruiseId,
            long revision,
            FeasibilityStatus overallStatus,
            List<CruiseStopDetail> stops,
            List<CruiseLegView> legs,
            List<FeasibilityIssue> issues
    ) {}

    record InsertStopPreviewRequest(
            Long revision,
            UUID afterStopId,
            UUID beforeStopId,
            UUID candidatePortId,
            Integer requestedStayMinutes,
            UUID routeABId,
            UUID routeBCId
    ) {}

    record InsertStopPreviewResponse(
            UUID cruiseId,
            long revision,
            UUID afterStopId,
            UUID beforeStopId,
            UUID candidatePortId,
            List<InsertStopOption> options
    ) {}

    record ItineraryStopMutation(
            UUID stopId, // null for newly inserted stop; existing ID preserves FK stability!
            int seq,
            UUID portId,
            Instant arrivalAt,
            Instant earliestDisembarkAt,
            Instant allAboardDeadlineAt,
            Instant departureAt,
            Long shipPortFeeVnd,
            String timingSourceRef
    ) {}

    record ItineraryLegMutation(
            int seq,
            int fromStopSeq,
            int toStopSeq,
            UUID routeLegVersionId
    ) {}

    record ItineraryMutationRequest(
            Long revision,
            Instant newDepartureAt,
            Instant newReturnAt,
            List<ItineraryStopMutation> stops,
            List<ItineraryLegMutation> legs,
            Map<UUID, UUID> remapOfferingWindowToStopId,
            List<UUID> removeOfferingWindowIds,
            String reason
    ) {}

    record AffectedEntitySummary(
            String entityType,
            UUID entityId,
            String impactKind,
            String detail
    ) {}

    record ItineraryPreviewResponse(
            UUID cruiseId,
            long currentRevision,
            String candidateFingerprint,
            FeasibilityStatus overallStatus,
            long beforePortFeeVnd,
            long afterPortFeeVnd,
            int beforeBillableDays,
            int afterBillableDays,
            long teamCostDeltaVnd,
            int weatherReviewsInvalidated,
            List<CruiseStopDetail> candidateStops,
            List<MaterializedLegPreview> candidateLegs,
            List<AffectedEntitySummary> affectedEntities,
            List<FeasibilityIssue> issues
    ) {}

    // --- ITX-05 / ITX-06: Shore Offering Terms, Tour Eligibility & Window Preview ---
    record ShoreTermsUpsert(
            DurationBasis durationBasis,
            Integer outboundTransferMinutes,
            Integer activityDurationMinutes,
            Integer returnTransferMinutes,
            Integer tourBufferMinutes,
            Integer totalDurationMinutes,
            List<TimeRange> availabilityWindows,
            Boolean tripSpecificConfirmed,
            Integer confirmedCapacity,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String sourceReference,
            String confirmedByExternal,
            Instant confirmedAt
    ) {}

    record ShoreTermsView(
            UUID id,
            UUID offeringId,
            DurationBasis durationBasis,
            Integer outboundTransferMinutes,
            Integer activityDurationMinutes,
            Integer returnTransferMinutes,
            int tourBufferMinutes,
            Integer totalDurationMinutes,
            List<TimeRange> availabilityWindows,
            boolean tripSpecificConfirmed,
            Integer confirmedCapacity,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String sourceReference,
            String confirmedByExternal,
            Instant confirmedAt
    ) {}

    record ShoreTripConfirmationCreate(
            UUID cruisePortId,
            UUID offeringId,
            Instant confirmedStartsAt,
            Instant confirmedEndsAt,
            Integer confirmedCapacity,
            String sourceReference
    ) {}

    record ShoreTripConfirmationView(
            UUID id,
            UUID cruiseId,
            UUID cruisePortId,
            UUID offeringId,
            UUID supplierId,
            Instant confirmedStartsAt,
            Instant confirmedEndsAt,
            int confirmedCapacity,
            String status,
            String sourceReference,
            UUID confirmedBy,
            Instant confirmedAt,
            boolean canRevoke,
            String revokeBlocker
    ) {
        ShoreTripConfirmationView(
                UUID id, UUID cruiseId, UUID cruisePortId, UUID offeringId, UUID supplierId,
                Instant confirmedStartsAt, Instant confirmedEndsAt, int confirmedCapacity,
                String status, String sourceReference, UUID confirmedBy, Instant confirmedAt) {
            this(id, cruiseId, cruisePortId, offeringId, supplierId, confirmedStartsAt, confirmedEndsAt,
                    confirmedCapacity, status, sourceReference, confirmedBy, confirmedAt, false, null);
        }
    }

    record EligibleActivityItem(
            UUID offeringId,
            String offeringCode,
            String offeringName,
            UUID supplierId,
            UUID placementId,
            UUID destinationId,
            UUID destinationPortId,
            UUID candidateRateId,
            FeasibilityStatus status,
            Integer requiredTourMinutes,
            Instant earliestStartAt,
            Instant latestStartAt,
            Instant feasibleIntervalStart,
            Instant feasibleIntervalEnd,
            Long slackMinutes,
            Integer confirmedCapacity,
            List<FeasibilityIssue> issues
    ) {}

    record EligibleActivitiesResponse(
            UUID cruiseId,
            UUID stopId,
            UUID portId,
            long portStayMinutes,
            Long shoreAvailableMinutes,
            Instant earliestDisembarkAt,
            Instant allAboardDeadlineAt,
            List<EligibleActivityItem> activities
    ) {}

    record OfferingWindowPreviewRequest(
            UUID cruiseOfferingId,
            UUID cruisePortId,
            Instant startsAt,
            Instant endsAt,
            Integer capacity,
            UUID excludeWindowId
    ) {
        OfferingWindowPreviewRequest(UUID cruiseOfferingId, UUID cruisePortId,
                                     Instant startsAt, Instant endsAt, Integer capacity) {
            this(cruiseOfferingId, cruisePortId, startsAt, endsAt, capacity, null);
        }
    }

    record OfferingWindowPreviewResponse(
            UUID cruiseId,
            UUID cruiseOfferingId,
            FeasibilityStatus status,
            List<FeasibilityIssue> issues
    ) {}

    // --- ITX-09: Weather Reference & Review ---
    record WeatherReferenceView(
            UUID id,
            UUID cruiseId,
            UUID cruisePortId,
            UUID cruiseLegId,
            String providerSource,
            String locationLabel,
            BigDecimal latitude,
            BigDecimal longitude,
            Instant forecastValidAt,
            Instant forecastIssuedAt,
            Instant fetchedAt,
            Map<String, Object> values,
            Map<String, String> units,
            String availabilityStatus,
            String sourceWarning
    ) {}

    record WeatherReviewCreate(
            UUID cruisePortId,
            UUID cruiseLegId,
            UUID offeringWindowId,
            UUID weatherReferenceId,
            String observedImpact,
            String decision,
            String reason
    ) {}

    record WeatherReviewView(
            UUID id,
            UUID cruiseId,
            UUID cruisePortId,
            UUID cruiseLegId,
            UUID offeringWindowId,
            UUID weatherReferenceId,
            String observedImpact,
            String reviewStatus,
            String decision,
            String reason,
            UUID actorId,
            String actorRole,
            Instant reviewedAt
    ) {}

    // --- ITX-10: Inspection Checklist Template ---
    record ChecklistTemplateItemInput(String itemCode, String label, Boolean mandatory, Integer seq) {}
    record ChecklistTemplateCreate(
            String code,
            String name,
            String t3Policy, // CALENDAR_DAYS_3_VN or HOURS_72
            Boolean t3PolicyConfirmed,
            String sourceReference,
            List<ChecklistTemplateItemInput> items
    ) {}
    record ChecklistTemplateView(
            UUID id,
            String code,
            int version,
            String name,
            String t3Policy,
            boolean t3PolicyConfirmed,
            String status,
            String sourceReference,
            List<ChecklistTemplateItemInput> items
    ) {}

    // --- SC-BE03: Supplier-Scoped Cruise Discovery & ASM Shore Confirmation Candidates ---
    record SupplierScopedStopView(
            UUID cruisePortId,
            int seq,
            UUID portId,
            String portCode,
            String portName,
            Instant arrivalAt,
            Instant earliestDisembarkAt,
            Instant allAboardDeadlineAt,
            Instant departureAt,
            boolean shoreAccessApplicable
    ) {}

    record SupplierScopedOfferingRef(
            UUID offeringId,
            String offeringCode,
            String offeringName,
            UUID placementId,
            UUID destinationId,
            UUID portId,
            Integer capacity,
            Integer durationMinutes
    ) {}

    record SupplierScopedCruiseDiscoveryItem(
            UUID cruiseId,
            String cruiseCode,
            String cruiseTitle,
            String cruiseStatus,
            Instant departureAt,
            Instant returnAt,
            List<SupplierScopedStopView> stops,
            List<SupplierScopedOfferingRef> ownOfferings,
            List<ShoreTripConfirmationView> existingConfirmations,
            List<String> allowedActions,
            List<String> actionBlockers
    ) {
        SupplierScopedCruiseDiscoveryItem(
                UUID cruiseId, String cruiseCode, String cruiseTitle, String cruiseStatus,
                Instant departureAt, Instant returnAt,
                List<SupplierScopedStopView> stops, List<SupplierScopedOfferingRef> ownOfferings,
                List<ShoreTripConfirmationView> existingConfirmations, List<String> allowedActions) {
            this(cruiseId, cruiseCode, cruiseTitle, cruiseStatus, departureAt, returnAt,
                    stops, ownOfferings, existingConfirmations, allowedActions, List.of());
        }
    }

    record SupplierScopedCruiseDiscoveryPage(
            List<SupplierScopedCruiseDiscoveryItem> items,
            long total,
            int page,
            int size
    ) {}

    record ShoreConfirmationCandidateView(
            UUID offeringId,
            String offeringCode,
            String offeringName,
            UUID supplierId,
            String supplierName,
            UUID placementId,
            UUID destinationId,
            UUID portId,
            Integer capacity,
            Integer durationMinutes,
            boolean hasGeneralAvailabilityForStop,
            boolean confirmationRequired,
            List<ShoreTripConfirmationView> existingConfirmations
    ) {}

    private ItineraryDtos() {}
}
