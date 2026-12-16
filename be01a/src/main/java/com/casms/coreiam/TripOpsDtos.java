package com.casms.coreiam;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class TripOpsDtos {

    // --- BE06-A: Departure Readiness & Cruise Start/Complete ---
    record DepartureReadiness(UUID cruiseId, String status, boolean ready,
                              boolean inspectionReady, int confirmedPassengers, int checkedInPassengers,
                              int pendingHoldsCount, List<String> blockers) {}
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
    record ActualCostUpdateRequest(Long actualVnd) {}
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

    // --- Actual Stop Events (BE06-B) & POS Device Offering Scope (BE06-C) ---
    record ActualStopEventInput(String eventType, Instant actualAt, String operationalNote) {}
    record ActualStopEventView(UUID id, UUID cruiseId, UUID cruisePortId, String eventType,
                               Instant actualAt, boolean deviatesFromPlan, String operationalNote,
                               UUID recordedBy, Instant recordedAt) {}
    record PosDeviceOfferingScopeInput(List<UUID> offeringIds) {}
    record PosDeviceOfferingScopeView(UUID deviceId, UUID shipId, List<UUID> offeringIds) {}

    private TripOpsDtos() {}
}
