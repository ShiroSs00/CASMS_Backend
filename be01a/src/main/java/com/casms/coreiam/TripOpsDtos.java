package com.casms.coreiam;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class TripOpsDtos {

    // --- BE06-A: Departure Readiness & Cruise Start/Complete ---
    record DepartureWeatherAdvisory(
            String coverageScope,
            Instant lastFetchedAt,
            int activeAlertCount,
            int unreviewedAlertCount,
            boolean staleOrMissingData,
            boolean currentItineraryReviewed,
            String policyNote
    ) {}
    record DepartureReadiness(UUID cruiseId, String status, boolean ready,
                              boolean inspectionReady, int confirmedPassengers, int checkedInPassengers,
                              int pendingHoldsCount, List<String> blockers,
                              DepartureWeatherAdvisory weatherAdvisory) {}
    record LifecycleCommand(Long revision, String note) {}
    record CruiseLifecycleView(UUID cruiseId, String status, String saleControl,
                               Instant actualDepartureAt, Instant actualReturnAt,
                               long revision) {}

    // --- BE06-B: Passenger Check-in & Opaque QR Credential ---
    record CheckinRequest(String note) {}
    record CheckinView(UUID eventId, UUID cruiseId, UUID bookingId, UUID bookingPassengerId,
                       String checkinStatus, Instant occurredAt, UUID actorUserId) {}
    record QrIssueResponse(UUID credentialId, UUID cruiseId, UUID bookingPassengerId,
                           String qrToken, Instant expiresAt, String status) {}

    // --- BE06-C: POS Device Credential Provisioning ---
    record DeviceCredentialRequest(Integer ttlHours) {}
    record DeviceCredentialResponse(UUID credentialId, UUID deviceId, UUID shipId,
                                    String deviceToken, Instant expiresAt, String status) {}

    // --- BE06-D: Onboard Service Usage & Reversal (NO Retail Price, NO Charge!) ---
    record UsageItemInput(UUID productId, Integer quantity) {}
    record ServiceUsageRequest(UUID clientEventId, UUID cruiseId, UUID cruiseOfferingId,
                               String qrToken, Instant occurredAt, List<UsageItemInput> items) {}
    record ServiceUsageItemView(UUID productId, int quantity) {}
    record ServiceUsageView(UUID id, UUID clientEventId, UUID cruiseId, UUID bookingPassengerId,
                            UUID entitlementId, UUID cruiseOfferingId, UUID menuId,
                            UUID deviceId, UUID posPlacementId, UUID shipId,
                            Instant occurredAt, Instant receivedAt, String syncStatus,
                            boolean reversed, List<ServiceUsageItemView> items) {}
    record UsageReversalRequest(UUID clientReversalId, String reason) {}
    record UsageReversalView(UUID reversalId, UUID usageEventId, UUID clientReversalId,
                             String reason, Instant reversedAt) {}

    // --- BE06-E: Activity Attendance (ONBOARD & ONSHORE Unified) ---
    record AttendanceRequest(UUID clientEventId, UUID cruiseOfferingId, UUID offeringWindowId,
                             String qrToken, Instant occurredAt) {}
    record AttendanceView(UUID id, UUID clientEventId, UUID cruiseId, UUID bookingPassengerId,
                          UUID entitlementId, UUID cruiseOfferingId, UUID offeringWindowId,
                          String locationContext, UUID cruisePortId, String attendanceStatus,
                          Instant occurredAt, Instant receivedAt) {}

    // --- BE06-F / CLEAN-07: Offline Session & Batch Sync ---
    record OfflineSessionRequest(UUID cruiseId, Integer ttlHours) {}
    record OfflineSessionView(UUID sessionId, String actorType, UUID cruiseId,
                              String sessionToken, long snapshotVersion, Instant expiresAt, String status,
                              UUID snapshotId, Instant captureValidFrom, Instant captureValidUntil,
                              Instant uploadValidUntil) {
        OfflineSessionView(UUID sessionId, String actorType, UUID cruiseId,
                           String sessionToken, long snapshotVersion, Instant expiresAt, String status) {
            this(sessionId, actorType, cruiseId, sessionToken, snapshotVersion, expiresAt, status,
                    null, null, expiresAt, expiresAt);
        }
    }
    record OfflineEventEnvelope(UUID clientEventId, String eventType, Instant occurredAt,
                                UUID cruiseOfferingId, UUID offeringWindowId, UUID bookingPassengerId,
                                String qrToken, List<UsageItemInput> items, String note) {}
    record OfflineSyncBatchRequest(String sessionToken, List<OfflineEventEnvelope> events) {}
    record OfflineEventResult(UUID clientEventId, String status, UUID createdId, String note,
                              String originalOutcome, String reasonCode) {
        OfflineEventResult(UUID clientEventId, String status, UUID createdId, String note) {
            this(clientEventId, status, createdId, note, null, null);
        }
    }
    record OfflineSyncBatchResponse(UUID sessionId, int total, int accepted, int duplicate,
                                    int rejected, int needsReview, List<OfflineEventResult> results) {}

    // --- BE06-G: Operational Actual Costs, Usage Metrics & BE07 Settlement Handoff ---
    record ActualCostUpdateRequest(Long actualVnd, Long expectedRevision) {}
    record OfferingUsageMetric(UUID cruiseOfferingId, String offeringName, UUID supplierId,
                               int eligiblePassengers, int distinctServedPassengers,
                               BigDecimal utilizationPercent, int usageEventCount,
                               long totalProductQuantity, BigDecimal avgQuantityPerServedPassenger,
                               long contractGrossVnd, long companyCommissionVnd, long supplierPayableVnd) {}
    record CruiseSettlementHandoff(UUID cruiseId, String cruiseStatus,
                                   Instant actualDepartureAt, Instant actualReturnAt,
                                   int confirmedBookings, int confirmedPassengers, int checkedInPassengers,
                                   long confirmedRoomRevenueVnd, long confirmedCompanyCommissionVnd,
                                   long confirmedSupplierPayableVnd, long confirmedCompanyRevenueVnd,
                                   long estimatedTotalCostVnd, Long actualTotalCostVnd,
                                   Long actualProfitVnd, boolean actualCostsComplete,
                                   List<String> missingActualCostTypes,
                                   int openOfflineReviewCount, String settlementStatus) {}

    // --- Actual Stop Events (BE06-B / SC01-F) & POS Device Offering Scope (BE06-C) ---
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = false)
    record ActualStopEventInput(String eventType, Instant actualAt, String operationalNote,
                                UUID clientEventId, UUID supersedesEventId, String correctionReason) {
        ActualStopEventInput(String eventType, Instant actualAt, String operationalNote) {
            this(eventType, actualAt, operationalNote, null, null, null);
        }
    }
    record ActualStopEventView(UUID id, UUID cruiseId, UUID cruisePortId, String eventType,
                               Instant actualAt, boolean deviatesFromPlan, String operationalNote,
                               UUID recordedBy, Instant recordedAt,
                               UUID clientEventId, UUID supersedesEventId, String correctionReason,
                               int eventVersion, boolean isCanonical,
                               boolean exceedsMaxSpeedFlag, String discrepancyNote) {}
    record PosDeviceOfferingScopeInput(List<UUID> offeringIds) {}
    record PosDeviceOfferingScopeView(UUID deviceId, UUID shipId, List<UUID> offeringIds) {}

    // --- SC01-F: 3-Layer Operational Timeline, Narrow Timing Incidents & Fixed-Time Activity Impact ---
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = false)
    record TimingIncidentCreateRequest(UUID cruisePortId, UUID cruiseLegId, String category,
                                       Boolean delayKnown, Integer reportedDelayMinutes,
                                       String publicSafeSummary, String internalNote,
                                       Instant occurredAt, UUID clientRequestId) {}

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = false)
    record TimingIncidentPatchRequest(String status, Boolean delayKnown, Integer reportedDelayMinutes,
                                      String publicSafeSummary, String internalNote, Integer revision) {}

    record TimingIncidentView(UUID id, UUID cruiseId, UUID cruisePortId, UUID cruiseLegId,
                              String category, String status, boolean delayKnown, Integer reportedDelayMinutes,
                              String publicSafeSummary, String internalNote,
                              Instant occurredAt, Instant reportedAt, Instant resolvedAt,
                              UUID reportedBy, UUID resolvedBy, int revision, Instant updatedAt) {}

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = false)
    record OperationalEstimatePreviewRequest(UUID targetStopId, UUID incidentId,
                                             Instant estimatedArrivalAt, Instant estimatedDepartureAt,
                                             Integer delayDeltaMinutes, Integer baseRevision,
                                             String publicSafeReason, String internalNote) {}

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = false)
    record OperationalEstimateCommitRequest(UUID targetStopId, List<UUID> confirmStopIds, UUID incidentId,
                                            Instant estimatedArrivalAt, Instant estimatedDepartureAt,
                                            Integer delayDeltaMinutes, Integer baseRevision,
                                            String publicSafeReason, String internalNote,
                                            UUID clientRequestId) {}

    record StopEstimateLayer(UUID id, int estimateRevision, Instant estimatedArrivalAt, Instant estimatedDepartureAt,
                             String sourceKind, Integer appliedDeltaMinutes, Integer baseRevision,
                             UUID incidentId, String publicSafeReason, String internalNote,
                             UUID recordedBy, Instant recordedAt, boolean overdueNeedsReport) {}

    record StopActualLayer(UUID arrivalEventId, Instant actualArrivalAt, Integer arrivalEventVersion,
                           boolean arrivalDeviatesFromPlan, boolean arrivalExceedsMaxSpeed, String arrivalDiscrepancyNote,
                           UUID departureEventId, Instant actualDepartureAt, Integer departureEventVersion,
                           boolean departureDeviatesFromPlan, Instant actualDisembarkAt, Instant actualReturnToShipAt) {}

    record StopOperationalTimelineView(UUID stopId, int seq, UUID portId, String portCode, String portName,
                                       Instant plannedArrivalAt, Instant plannedDepartureAt,
                                       Instant earliestDisembarkAt, Instant allAboardDeadlineAt,
                                       StopEstimateLayer currentEstimate,
                                       StopActualLayer actual,
                                       Instant effectiveArrivalAt, Instant effectiveDepartureAt,
                                       String timingStatus, Integer delayMinutes) {}

    record ActivityImpactWarningView(UUID id, UUID cruiseId, UUID cruisePortId, UUID offeringWindowId,
                                     UUID cruiseOfferingId, String offeringName, String locationType,
                                     String conflictCode, String severity, String status,
                                     Instant effectiveStopArrivalAt, Instant effectiveStopDepartureAt,
                                     Instant fixedActivityStartsAt, Instant fixedActivityEndsAt,
                                     String summary, Instant updatedAt) {}

    record DownstreamConflictFlag(String code, String severity, UUID entityId, String message) {}

    record OperationalEstimatePreviewResponse(UUID cruiseId, UUID targetStopId,
                                              boolean feasible,
                                              List<StopOperationalTimelineView> projectedStops,
                                              List<ActivityImpactWarningView> projectedActivityImpacts,
                                              List<DownstreamConflictFlag> downstreamConflicts,
                                              String notice) {}

    record OperationalTimelineResponse(UUID cruiseId, String cruiseCode, String cruiseTitle, String cruiseStatus,
                                       Instant approvedDepartureAt, Instant approvedReturnAt,
                                       List<StopOperationalTimelineView> stops,
                                       List<TimingIncidentView> incidents,
                                       List<ActivityImpactWarningView> activityImpactWarnings,
                                       List<DownstreamConflictFlag> downstreamConflicts,
                                       Instant serverAsOf) {}

    private TripOpsDtos() {}
}
