package com.casms.coreiam;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(schema = "casms_core", name = "passenger_profile")
class PassengerProfileMapping {
    @Id @Column(name = "user_id") UUID userId;
    @Column(name = "full_name") String fullName;
    @Column(name = "date_of_birth") LocalDate dateOfBirth;
    String nationality;
    @Column(name = "personal_email") String personalEmail;
    @Column(name = "email_verified") boolean emailVerified;
    @Column(name = "email_verified_at") Instant emailVerifiedAt;
    long revision;
    @Column(name = "created_at") Instant createdAt;
    @Column(name = "updated_at") Instant updatedAt;
    protected PassengerProfileMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "booking_passenger_account_link")
class BookingPassengerAccountLinkMapping {
    @Id UUID id;
    @Column(name = "booking_id") UUID bookingId;
    @Column(name = "booking_passenger_id") UUID bookingPassengerId;
    @Column(name = "cruise_id") UUID cruiseId;
    @Column(name = "linked_user_id") UUID linkedUserId;
    @Column(name = "managed_by_booker_id") UUID managedByBookerId;
    @Column(name = "normalized_phone_snapshot") String normalizedPhoneSnapshot;
    @Column(name = "link_kind") String linkKind;
    @Column(name = "link_status") String linkStatus;
    @Column(name = "provisioning_status") String provisioningStatus;
    String provenance;
    @Column(name = "conflict_reason") String conflictReason;
    @Column(name = "verified_at") Instant verifiedAt;
    @Column(name = "created_at") Instant createdAt;
    @Column(name = "updated_at") Instant updatedAt;
    protected BookingPassengerAccountLinkMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "passenger_provisioning_task")
class PassengerProvisioningTaskMapping {
    @Id UUID id;
    @Column(name = "booking_id") UUID bookingId;
    String status;
    @Column(name = "attempt_count") int attemptCount;
    @Column(name = "last_error") String lastError;
    @Column(name = "last_attempt_at") Instant lastAttemptAt;
    @Column(name = "completed_at") Instant completedAt;
    @Column(name = "created_at") Instant createdAt;
    protected PassengerProvisioningTaskMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "email_notification_outbox")
class EmailNotificationOutboxMapping {
    @Id UUID id;
    @Column(name = "dedupe_key") String dedupeKey;
    @Column(name = "booking_id") UUID bookingId;
    @Column(name = "recipient_email") String recipientEmail;
    @Column(name = "template_type") String templateType;
    String subject;
    @Column(name = "sanitized_payload", columnDefinition = "jsonb") String sanitizedPayload;
    String status;
    @Column(name = "retry_count") int retryCount;
    @Column(name = "next_attempt_at") Instant nextAttemptAt;
    @Column(name = "last_attempt_at") Instant lastAttemptAt;
    @Column(name = "sent_at") Instant sentAt;
    @Column(name = "last_error") String lastError;
    @Column(name = "created_at") Instant createdAt;
    protected EmailNotificationOutboxMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "identity_verification_challenge")
class IdentityVerificationChallengeMapping {
    @Id UUID id;
    @Column(name = "user_id") UUID userId;
    String purpose;
    @Column(name = "target_ref_id") UUID targetRefId;
    String channel;
    @Column(name = "destination_masked") String destinationMasked;
    @Column(name = "destination_hash") String destinationHash;
    @Column(name = "code_hash") String codeHash;
    @Column(name = "account_auth_version") Long accountAuthVersion;
    @Column(name = "attempt_count") int attemptCount;
    @Column(name = "max_attempts") int maxAttempts;
    String status;
    @Column(name = "provider_message_id") String providerMessageId;
    @Column(name = "delivery_error") String deliveryError;
    @Column(name = "delivered_at") Instant deliveredAt;
    @Column(name = "expires_at") Instant expiresAt;
    @Column(name = "verified_at") Instant verifiedAt;
    @Column(name = "consumed_at") Instant consumedAt;
    @Column(name = "created_at") Instant createdAt;
    protected IdentityVerificationChallengeMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "otp_rate_limit_event")
class OtpRateLimitEventMapping {
    @Id UUID id;
    @Column(name = "scope_type") String scopeType;
    @Column(name = "scope_hash") String scopeHash;
    String purpose;
    @Column(name = "created_at") Instant createdAt;
    @Column(name = "expires_at") Instant expiresAt;
    protected OtpRateLimitEventMapping() {}
}
