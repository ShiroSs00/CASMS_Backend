package com.casms.coreiam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(schema = "casms_core", name = "booking")
class BookingMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "booking_code", nullable = false, length = 40) private String bookingCode;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "booker_user_id", nullable = false) private UUID bookerUserId;
    @Column(name = "service_package_id", nullable = false) private UUID servicePackageId;
    @Column(name = "booking_status", nullable = false, length = 24) private String bookingStatus;
    @Column(name = "payment_status", nullable = false, length = 24) private String paymentStatus;
    @Column(name = "passenger_count", nullable = false) private int passengerCount;
    @Column(name = "room_total_vnd", nullable = false) private long roomTotalVnd;
    @Column(name = "package_total_vnd", nullable = false) private long packageTotalVnd;
    @Column(name = "total_amount_vnd", nullable = false) private long totalAmountVnd;
    @Column(name = "currency", nullable = false, length = 3) private String currency;
    @Column(name = "hold_expires_at", nullable = false) private Instant holdExpiresAt;
    @Column(name = "payment_reference", nullable = false, length = 64) private String paymentReference;
    @Column(name = "idempotency_key", length = 120) private String idempotencyKey;
    @Column(name = "request_fingerprint", length = 64) private String requestFingerprint;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Column(name = "confirmed_at") private Instant confirmedAt;
    @Column(name = "cancelled_at") private Instant cancelledAt;
    @Column(name = "revision", nullable = false) private long revision;
    protected BookingMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "booking_room")
class BookingRoomMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_cabin_id", nullable = false) private UUID cruiseCabinId;
    @Column(name = "cabin_type_id", nullable = false) private UUID cabinTypeId;
    @Column(name = "cabin_code_snapshot", nullable = false, length = 60) private String cabinCodeSnapshot;
    @Column(name = "cabin_type_name_snapshot", nullable = false, length = 200) private String cabinTypeNameSnapshot;
    @Column(name = "min_occupancy_snapshot", nullable = false) private int minOccupancySnapshot;
    @Column(name = "max_occupancy_snapshot", nullable = false) private int maxOccupancySnapshot;
    @Column(name = "room_price_snapshot_vnd", nullable = false) private long roomPriceSnapshotVnd;
    @Column(name = "allocation_status", nullable = false, length = 16) private String allocationStatus;
    protected BookingRoomMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "booking_passenger")
class BookingPassengerMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "booking_room_id", nullable = false) private UUID bookingRoomId;
    @Column(name = "full_name", nullable = false, length = 200) private String fullName;
    @Column(name = "date_of_birth", nullable = false) private LocalDate dateOfBirth;
    @Column(name = "nationality", nullable = false, length = 2) private String nationality;
    @Column(name = "identity_document_type", length = 32) private String identityDocumentType;
    @Column(name = "identity_document_number", length = 80) private String identityDocumentNumber;
    @Column(name = "contact_phone", length = 40) private String contactPhone;
    @Column(name = "passenger_status", nullable = false, length = 24) private String passengerStatus;
    @Column(name = "checkin_status", nullable = false, length = 24) private String checkinStatus;
    protected BookingPassengerMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "booking_package_snapshot")
class BookingPackageSnapshotMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "service_package_id", nullable = false) private UUID servicePackageId;
    @Column(name = "package_code_snapshot", nullable = false, length = 60) private String packageCodeSnapshot;
    @Column(name = "package_name_snapshot", nullable = false, length = 200) private String packageNameSnapshot;
    @Column(name = "unit_price_snapshot_vnd", nullable = false) private long unitPriceSnapshotVnd;
    @Column(name = "commission_unit_snapshot_vnd", nullable = false) private long commissionUnitSnapshotVnd;
    @Column(name = "supplier_payable_unit_snapshot_vnd", nullable = false) private long supplierPayableUnitSnapshotVnd;
    @Column(name = "passenger_count", nullable = false) private int passengerCount;
    @Column(name = "package_total_vnd", nullable = false) private long packageTotalVnd;
    protected BookingPackageSnapshotMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "booking_offering_snapshot")
class BookingOfferingSnapshotMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_offering_id", nullable = false) private UUID cruiseOfferingId;
    @Column(name = "supplier_id", nullable = false) private UUID supplierId;
    @Column(name = "contract_id", nullable = false) private UUID contractId;
    @Column(name = "rate_id", nullable = false) private UUID rateId;
    @Column(name = "offering_name_snapshot", nullable = false, length = 200) private String offeringNameSnapshot;
    @Column(name = "unit_price_vnd", nullable = false) private long unitPriceVnd;
    @Column(name = "commission_rate", nullable = false, precision = 6, scale = 5) private BigDecimal commissionRate;
    @Column(name = "commission_unit_vnd", nullable = false) private long commissionUnitVnd;
    @Column(name = "supplier_payable_unit_vnd", nullable = false) private long supplierPayableUnitVnd;
    @Column(name = "allocated_passengers", nullable = false) private int allocatedPassengers;
    @Column(name = "gross_total_vnd", nullable = false) private long grossTotalVnd;
    @Column(name = "commission_total_vnd", nullable = false) private long commissionTotalVnd;
    @Column(name = "supplier_payable_total_vnd", nullable = false) private long supplierPayableTotalVnd;
    protected BookingOfferingSnapshotMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "payment_instruction")
class PaymentInstructionMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "provider", nullable = false, length = 24) private String provider;
    @Column(name = "bank_name", nullable = false, length = 60) private String bankName;
    @Column(name = "account_number_masked", nullable = false, length = 40) private String accountNumberMasked;
    @Column(name = "account_name", nullable = false, length = 120) private String accountName;
    @Column(name = "payment_reference", nullable = false, length = 64) private String paymentReference;
    @Column(name = "expected_amount_vnd", nullable = false) private long expectedAmountVnd;
    @Column(name = "currency", nullable = false, length = 3) private String currency;
    @Column(name = "qr_url", nullable = false, columnDefinition = "text") private String qrUrl;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected PaymentInstructionMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "payment_provider_event")
class PaymentProviderEventMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "provider", nullable = false, length = 24) private String provider;
    @Column(name = "provider_event_id", nullable = false, length = 120) private String providerEventId;
    @Column(name = "bank_reference_code", length = 120) private String bankReferenceCode;
    @Column(name = "transfer_type", nullable = false, length = 16) private String transferType;
    @Column(name = "receiving_account", length = 40) private String receivingAccount;
    @Column(name = "currency", nullable = false, length = 8) private String currency;
    @Column(name = "amount_vnd", nullable = false) private long amountVnd;
    @Column(name = "extracted_reference", length = 64) private String extractedReference;
    @Column(name = "content", columnDefinition = "text") private String content;
    @Column(name = "transaction_at") private Instant transactionAt;
    @Column(name = "matched_booking_id") private UUID matchedBookingId;
    @Column(name = "processing_status", nullable = false, length = 32) private String processingStatus;
    @Column(name = "processing_note", length = 400) private String processingNote;
    @Column(name = "payload_fingerprint", length = 64) private String payloadFingerprint;
    @Column(name = "received_at", nullable = false) private Instant receivedAt;
    protected PaymentProviderEventMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "verified_bank_transaction")
class VerifiedBankTransactionMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "provider_event_id", nullable = false) private UUID providerEventId;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "bank_reference_code", length = 120) private String bankReferenceCode;
    @Column(name = "amount_vnd", nullable = false) private long amountVnd;
    @Column(name = "currency", nullable = false, length = 3) private String currency;
    @Column(name = "verified_at", nullable = false) private Instant verifiedAt;
    protected VerifiedBankTransactionMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "payment_reconciliation")
class PaymentReconciliationMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "provider_event_id", nullable = false) private UUID providerEventId;
    @Column(name = "booking_id") private UUID bookingId;
    @Column(name = "exception_type", nullable = false, length = 32) private String exceptionType;
    @Column(name = "received_amount_vnd", nullable = false) private long receivedAmountVnd;
    @Column(name = "expected_amount_vnd") private Long expectedAmountVnd;
    @Column(name = "refund_required", nullable = false) private boolean refundRequired;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "resolution_note", length = 500) private String resolutionNote;
    @Column(name = "resolved_by") private UUID resolvedBy;
    @Column(name = "resolved_at") private Instant resolvedAt;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected PaymentReconciliationMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "passenger_entitlement")
class PassengerEntitlementMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "booking_passenger_id", nullable = false) private UUID bookingPassengerId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_offering_id", nullable = false) private UUID cruiseOfferingId;
    @Column(name = "entitlement_source", nullable = false, length = 24) private String entitlementSource;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "valid_from", nullable = false) private Instant validFrom;
    @Column(name = "valid_to", nullable = false) private Instant validTo;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected PassengerEntitlementMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "booking_audit_log")
class BookingAuditLogMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "actor_user_id") private UUID actorUserId;
    @Column(name = "event_type", nullable = false, length = 48) private String eventType;
    @Column(name = "from_status", length = 24) private String fromStatus;
    @Column(name = "to_status", length = 24) private String toStatus;
    @Column(name = "detail", length = 500) private String detail;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected BookingAuditLogMapping() {}
}
