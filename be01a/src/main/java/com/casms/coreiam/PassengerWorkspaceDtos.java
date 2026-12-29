package com.casms.coreiam;

import com.fasterxml.jackson.annotation.JsonRawValue;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class PassengerWorkspaceDtos {
    private PassengerWorkspaceDtos() {}

    // --- Passenger Home (P04.2-02) ---
    record PassengerHomeTripCard(
            UUID bookingId, String bookingCode,
            UUID cruiseId, String cruiseCode, String cruiseTitle, String cruiseStatus,
            Instant departureAt, Instant returnAt,
            String shipName, UUID modelVersionId,
            boolean isParticipant, boolean isBooker,
            String myCabinCode, int activeEntitlementCount,
            boolean qrEligible, int managedCompanionCount) {}

    record PassengerHomeView(
            PassengerIdentityDtos.PassengerProfileView profile,
            PassengerHomeTripCard currentTrip,
            boolean currentTripConflict,
            PassengerHomeTripCard nearestUpcomingTrip,
            int upcomingTripCount,
            int completedTripCount,
            int pendingClaimCount,
            int managedCompanionCount,
            int totalActiveEntitlementCount,
            int qrEligibleTripCount,
            int bookerOnlyBookingCount) {}

    // --- Personal Trip Detail (P04.2-04..07, 11..15) ---
    record TripStopSchedule(
            int seq, String portCode, String portName, String countryCode,
            Instant plannedArrivalAt, Instant plannedDepartureAt,
            Instant earliestDisembarkAt, Instant allAboardDeadlineAt,
            String actualStatus, Instant actualArrivedAt, Instant actualDepartedAt,
            Instant estimatedArrivalAt, Instant estimatedDepartureAt,
            Instant effectiveArrivalAt, Instant effectiveDepartureAt,
            String timingStatus, Integer delayMinutes,
            String publicSafeMessage, Instant estimateUpdatedAt) {}

    record TripOfferingWindowView(
            UUID windowId, int seq, UUID cruisePortId, Instant startsAt, Instant endsAt, int capacity) {}

    record TripEntitlementDetail(
            UUID entitlementId, UUID cruiseOfferingId, String benefitCategory,
            String offeringName, String description, String entitlementSource,
            String status, Instant validFrom, Instant validTo,
            String locationSummary, String deckCode, UUID modelAreaId,
            String usageConditions, String entitlementState, boolean currentlyScheduled,
            List<TripOfferingWindowView> scheduledWindows) {}

    record TripMenuItemView(
            UUID menuItemId, String displayName, String portionDescription, int sortOrder, boolean enabled) {}

    record TripServiceMenuView(
            UUID menuId, UUID cruiseOfferingId, String offeringName,
            String menuName, int version, String locationSummary,
            String menuProvenance, List<TripMenuItemView> items) {}

    record TravelCompanionView(
            UUID bookingPassengerId, String displayName, boolean managedCompanion, boolean self) {}

    record PersonalUsageEventView(
            UUID usageEventId, UUID cruiseOfferingId, String offeringName,
            Instant occurredAt, Instant receivedAt, String syncStatus, String locationSummary) {}

    record PersonalAttendanceView(
            UUID attendanceId, UUID cruiseOfferingId, String offeringName,
            UUID offeringWindowId, String locationContext, String attendanceStatus, Instant occurredAt) {}

    record PersonalUsageHistorySummary(
            int validUsageCount, int attendanceCount,
            String syncCompleteness, Instant lastSyncedAt,
            List<PersonalUsageEventView> usageEvents,
            List<PersonalAttendanceView> attendanceEvents) {}

    record QrWorkspaceMetadata(
            boolean qrIssuanceEligible, String activeCredentialStatus,
            Instant activeCredentialExpiresAt, List<String> allowedActions) {}

    record TripCacheMetadata(
            UUID cruiseId, UUID shipId, UUID modelVersionId,
            String manifestSha256, String assetSha256, String assetAvailability,
            Instant generatedAt) {}

    record PersonalTripDetailView(
            UUID bookingId, String bookingCode,
            UUID cruiseId, String cruiseCode, String cruiseTitle, String cruiseStatus,
            Instant departureAt, Instant returnAt, Instant actualStartAt, Instant actualCompletionAt,
            int durationDays, String scopeCountry,
            CruiseDtos.PublicShipSummary shipSummary,
            boolean isBooker, boolean isParticipant,
            UUID myBookingPassengerId, String myFullName,
            String myPassengerStatus, String myCheckinStatus,
            String myCabinCode, String myCabinTypeName, String myDeckCode,
            String packageName,
            QrWorkspaceMetadata qrMetadata,
            List<TripStopSchedule> itinerary,
            List<TripEntitlementDetail> entitlements,
            List<TripServiceMenuView> menus,
            List<CruiseDtos.PublicRegulationView> regulations,
            List<TravelCompanionView> travelCompanions,
            List<PassengerIdentityDtos.ManagedCompanionSummary> managedCompanions,
            PersonalUsageHistorySummary usageHistory,
            boolean shipMapAvailable,
            String assetAvailability,
            TripCacheMetadata cacheMetadata) {}

    // --- Ship Map & Service Location Mapping (P04.2-08..10) ---
    record ShipMapAreaView(
            UUID modelAreaId, UUID physicalAreaId, String areaCode, String displayName,
            String areaType, String deckCode, Integer capacity,
            @JsonRawValue String geometryJson) {}

    record ShipMapDeckView(
            String deckCode, int ordinal, String displayName, List<ShipMapAreaView> areas) {}

    record ShipMapCabinMarker(
            UUID bookingPassengerId, String label, String cabinCode, String cabinTypeName,
            String deckCode, boolean managedCompanion, String modelCabinCode) {
        ShipMapCabinMarker(UUID bookingPassengerId, String label, String cabinCode, String cabinTypeName,
                           String deckCode, boolean managedCompanion) {
            this(bookingPassengerId, label, cabinCode, cabinTypeName, deckCode, managedCompanion, null);
        }
    }

    record ShipMapOnboardServiceMarker(
            UUID cruiseOfferingId, String benefitCategory, String offeringName,
            String deckCode, UUID physicalAreaId, UUID modelAreaId, String locationSummary,
            boolean hasEntitlement, String entitlementSource,
            List<TripOfferingWindowView> scheduledWindows) {}

    record ShipMapShoreActivityView(
            UUID cruiseOfferingId, String offeringName, String locationSummary,
            boolean hasEntitlement, List<TripOfferingWindowView> scheduledWindows) {}

    record ShipMapView(
            UUID bookingId, UUID cruiseId, UUID shipId, UUID shipModelId, UUID modelVersionId,
            String shipCode, String shipName, String manifestSha256,
            String assetAvailability, String assetSha256, Long assetByteLength,
            String assetEndpointPath,
            List<ShipMapDeckView> decks,
            List<ShipMapCabinMarker> cabinMarkers,
            List<ShipMapOnboardServiceMarker> onboardServices,
            List<ShipMapShoreActivityView> shoreActivities,
            TripCacheMetadata cacheMetadata) {}
}
