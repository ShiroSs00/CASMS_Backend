package com.casms.coreiam;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class PassengerIdentityDtos {
    private PassengerIdentityDtos() {}

    // --- Phone Registration & Password Flows ---
    record PhoneRegistrationRequest(
            @NotBlank @Size(max = 40) String phone,
            @NotBlank @Size(max = 72) String password,
            @Size(max = 200) String fullName,
            LocalDate dateOfBirth,
            @Size(max = 2) String nationality,
            @Size(max = 254) String personalEmail) {}

    record PhoneRegistrationResponse(UUID userId, String username, String normalizedPhone, boolean phoneVerified) {}

    record PassengerActivationRequest(
            @NotBlank @Size(max = 40) String phone,
            @NotBlank @Size(max = 16) String otpCode,
            @NotBlank @Size(max = 72) String password) {}

    record ChangePasswordRequest(
            @NotBlank @Size(max = 72) String currentPassword,
            @NotBlank @Size(max = 72) String newPassword) {}

    record ForgotPasswordRequest(@NotBlank @Size(max = 40) String phone) {}
    record GenericRecoveryResponse(boolean accepted, String message) {}

    record ResetPasswordRequest(
            @NotBlank @Size(max = 40) String phone,
            @NotBlank @Size(max = 16) String code,
            @NotBlank @Size(max = 72) String newPassword) {}

    // --- Personal Profile ---
    record PassengerProfileView(
            UUID userId, String username, String normalizedPhone, boolean phoneVerified,
            String fullName, LocalDate dateOfBirth, String nationality,
            String personalEmail, boolean emailVerified, long revision) {}

    record PassengerProfileUpdateRequest(
            long revision,
            @Size(max = 200) String fullName,
            LocalDate dateOfBirth,
            @Size(max = 2) String nationality,
            @Size(max = 254) String personalEmail) {}

    // --- Claim / Verification ---
    record ClaimRequest(@NotBlank String bookingCode, UUID bookingPassengerId) {}
    record ClaimRequestResponse(UUID challengeId, UUID bookingPassengerId, String destinationMasked, Instant expiresAt) {}
    record ClaimVerifyRequest(UUID bookingPassengerId, @NotBlank @Size(max = 16) String otpCode) {}
    record ClaimVerifyResponse(UUID bookingPassengerId, UUID bookingId, String linkKind, String linkStatus, Instant verifiedAt) {}

    // --- Provisioning Status (Booker / OPS / ADMIN, Zero Secrets) ---
    record PassengerProvisioningItem(
            UUID bookingPassengerId, String fullName, String maskedPhone,
            String linkKind, String linkStatus, String provisioningStatus,
            String conflictReason, Instant verifiedAt) {}

    record EmailOutboxStatusView(
            UUID outboxId, String recipientMasked, String templateType,
            String status, int retryCount, Instant sentAt, String lastError) {}

    record BookingProvisioningStatusView(
            UUID bookingId, String bookingCode, String taskStatus, int attemptCount,
            Instant completedAt, List<PassengerProvisioningItem> passengers,
            EmailOutboxStatusView emailNotification) {}

    // --- Personal Scoped Trips (P04.1-11 & P04.2 Mobile Foundation) ---
    record ManagedCompanionSummary(
            UUID bookingPassengerId, String fullName, LocalDate dateOfBirth, String nationality,
            String cabinCode, String passengerStatus, String checkinStatus, int activeEntitlementCount) {}

    record PersonalEntitlementItem(
            UUID entitlementId, UUID cruiseOfferingId, String offeringName,
            String entitlementSource, String status, Instant validFrom, Instant validTo) {}

    record PersonalTripView(
            UUID bookingId, String bookingCode,
            UUID cruiseId, String cruiseCode, String cruiseTitle, String cruiseStatus,
            Instant departureAt, Instant returnAt,
            UUID shipId, String shipName, UUID modelVersionId,
            boolean isBooker, UUID myBookingPassengerId,
            String myCabinCode, String myCabinTypeName,
            String myPassengerStatus, String myCheckinStatus,
            String linkKind, String linkStatus,
            List<PersonalEntitlementItem> myEntitlements,
            List<ManagedCompanionSummary> managedCompanions) {}
}
