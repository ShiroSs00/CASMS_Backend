package com.casms.coreiam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema = "casms_core", name = "cruise_lifecycle_event")
class CruiseLifecycleEventMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "event_type", nullable = false, length = 24) private String eventType;
    @Column(name = "from_status", nullable = false, length = 24) private String fromStatus;
    @Column(name = "to_status", nullable = false, length = 24) private String toStatus;
    @Column(name = "actor_user_id", nullable = false) private UUID actorUserId;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    @Column(name = "note", length = 400) private String note;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected CruiseLifecycleEventMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "passenger_checkin_event")
class PassengerCheckinEventMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "booking_passenger_id", nullable = false) private UUID bookingPassengerId;
    @Column(name = "action", nullable = false, length = 16) private String action;
    @Column(name = "source", nullable = false, length = 24) private String source;
    @Column(name = "actor_user_id", nullable = false) private UUID actorUserId;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    @Column(name = "note", length = 400) private String note;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected PassengerCheckinEventMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "passenger_qr_credential")
class PassengerQrCredentialMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "booking_passenger_id", nullable = false) private UUID bookingPassengerId;
    @Column(name = "token_hash", nullable = false, length = 64) private String tokenHash;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "issued_by", nullable = false) private UUID issuedBy;
    @Column(name = "issued_at", nullable = false) private Instant issuedAt;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "revoked_at") private Instant revokedAt;
    protected PassengerQrCredentialMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "pos_device_credential")
class PosDeviceCredentialMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "device_id", nullable = false) private UUID deviceId;
    @Column(name = "ship_id", nullable = false) private UUID shipId;
    @Column(name = "secret_hash", nullable = false, length = 64) private String secretHash;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "issued_by", nullable = false) private UUID issuedBy;
    @Column(name = "issued_at", nullable = false) private Instant issuedAt;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "revoked_at") private Instant revokedAt;
    protected PosDeviceCredentialMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "service_usage_event")
class ServiceUsageEventMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "client_event_id", nullable = false) private UUID clientEventId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "booking_passenger_id", nullable = false) private UUID bookingPassengerId;
    @Column(name = "entitlement_id", nullable = false) private UUID entitlementId;
    @Column(name = "cruise_offering_id", nullable = false) private UUID cruiseOfferingId;
    @Column(name = "supplier_id") private UUID supplierId;
    @Column(name = "menu_id") private UUID menuId;
    @Column(name = "device_id", nullable = false) private UUID deviceId;
    @Column(name = "pos_placement_id", nullable = false) private UUID posPlacementId;
    @Column(name = "ship_id", nullable = false) private UUID shipId;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    @Column(name = "received_at", nullable = false) private Instant receivedAt;
    @Column(name = "sync_status", nullable = false, length = 24) private String syncStatus;
    @Column(name = "reversed", nullable = false) private boolean reversed;
    protected ServiceUsageEventMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "service_usage_item")
class ServiceUsageItemMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "usage_event_id", nullable = false) private UUID usageEventId;
    @Column(name = "product_id", nullable = false) private UUID productId;
    @Column(name = "quantity", nullable = false) private int quantity;
    protected ServiceUsageItemMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "service_usage_reversal")
class ServiceUsageReversalMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "usage_event_id", nullable = false) private UUID usageEventId;
    @Column(name = "client_reversal_id", nullable = false) private UUID clientReversalId;
    @Column(name = "reason", nullable = false, length = 400) private String reason;
    @Column(name = "actor_user_id") private UUID actorUserId;
    @Column(name = "device_id") private UUID deviceId;
    @Column(name = "reversed_at", nullable = false) private Instant reversedAt;
    protected ServiceUsageReversalMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "activity_attendance")
class ActivityAttendanceMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "client_event_id", nullable = false) private UUID clientEventId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "booking_id", nullable = false) private UUID bookingId;
    @Column(name = "booking_passenger_id", nullable = false) private UUID bookingPassengerId;
    @Column(name = "entitlement_id", nullable = false) private UUID entitlementId;
    @Column(name = "cruise_offering_id", nullable = false) private UUID cruiseOfferingId;
    @Column(name = "offering_window_id", nullable = false) private UUID offeringWindowId;
    @Column(name = "location_context", nullable = false, length = 16) private String locationContext;
    @Column(name = "cruise_port_id") private UUID cruisePortId;
    @Column(name = "attendance_status", nullable = false, length = 24) private String attendanceStatus;
    @Column(name = "actor_user_id", nullable = false) private UUID actorUserId;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    @Column(name = "received_at", nullable = false) private Instant receivedAt;
    protected ActivityAttendanceMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "offline_session")
class OfflineSessionMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "actor_type", nullable = false, length = 16) private String actorType;
    @Column(name = "actor_user_id") private UUID actorUserId;
    @Column(name = "device_id") private UUID deviceId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "session_token_hash", nullable = false, length = 64) private String sessionTokenHash;
    @Column(name = "snapshot_version", nullable = false) private long snapshotVersion;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "issued_at", nullable = false) private Instant issuedAt;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "last_sync_at") private Instant lastSyncAt;
    protected OfflineSessionMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "offline_event_inbox")
class OfflineEventInboxMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "client_event_id", nullable = false) private UUID clientEventId;
    @Column(name = "session_id") private UUID sessionId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "event_type", nullable = false, length = 32) private String eventType;
    @Column(name = "payload_fingerprint", nullable = false, length = 64) private String payloadFingerprint;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    @Column(name = "received_at", nullable = false) private Instant receivedAt;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "note", length = 400) private String note;
    protected OfflineEventInboxMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "actual_stop_event")
class ActualStopEventMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_port_id", nullable = false) private UUID cruisePortId;
    @Column(name = "event_type", nullable = false, length = 32) private String eventType;
    @Column(name = "actual_at", nullable = false) private Instant actualAt;
    @Column(name = "deviates_from_plan", nullable = false) private boolean deviatesFromPlan;
    @Column(name = "operational_note", length = 1000) private String operationalNote;
    @Column(name = "recorded_by", nullable = false) private UUID recordedBy;
    @Column(name = "recorded_at", nullable = false) private Instant recordedAt;
    @Column(name = "client_event_id") private UUID clientEventId;
    @Column(name = "supersedes_event_id") private UUID supersedesEventId;
    @Column(name = "correction_reason", length = 500) private String correctionReason;
    @Column(name = "event_version", nullable = false) private int eventVersion;
    @Column(name = "is_canonical", nullable = false) private boolean isCanonical;
    @Column(name = "exceeds_max_speed_flag", nullable = false) private boolean exceedsMaxSpeedFlag;
    @Column(name = "discrepancy_note", length = 500) private String discrepancyNote;
    protected ActualStopEventMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "voyage_timing_incident")
class VoyageTimingIncidentMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_port_id") private UUID cruisePortId;
    @Column(name = "cruise_leg_id") private UUID cruiseLegId;
    @Column(name = "category", nullable = false, length = 32) private String category;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "delay_known", nullable = false) private boolean delayKnown;
    @Column(name = "reported_delay_minutes") private Integer reportedDelayMinutes;
    @Column(name = "public_safe_summary", length = 500) private String publicSafeSummary;
    @Column(name = "internal_note", length = 1000) private String internalNote;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    @Column(name = "reported_at", nullable = false) private Instant reportedAt;
    @Column(name = "resolved_at") private Instant resolvedAt;
    @Column(name = "reported_by", nullable = false) private UUID reportedBy;
    @Column(name = "resolved_by") private UUID resolvedBy;
    @Column(name = "client_request_id") private UUID clientRequestId;
    @Column(name = "revision", nullable = false) private int revision;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected VoyageTimingIncidentMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "operational_stop_estimate")
class OperationalStopEstimateMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_port_id", nullable = false) private UUID cruisePortId;
    @Column(name = "incident_id") private UUID incidentId;
    @Column(name = "estimate_revision", nullable = false) private int estimateRevision;
    @Column(name = "is_current", nullable = false) private boolean isCurrent;
    @Column(name = "estimated_arrival_at") private Instant estimatedArrivalAt;
    @Column(name = "estimated_departure_at") private Instant estimatedDepartureAt;
    @Column(name = "source_kind", nullable = false, length = 32) private String sourceKind;
    @Column(name = "applied_delta_minutes") private Integer appliedDeltaMinutes;
    @Column(name = "base_revision") private Integer baseRevision;
    @Column(name = "public_safe_reason", length = 500) private String publicSafeReason;
    @Column(name = "internal_note", length = 1000) private String internalNote;
    @Column(name = "client_request_id") private UUID clientRequestId;
    @Column(name = "recorded_by", nullable = false) private UUID recordedBy;
    @Column(name = "recorded_at", nullable = false) private Instant recordedAt;
    protected OperationalStopEstimateMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "operational_activity_impact_warning")
class OperationalActivityImpactWarningMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_port_id", nullable = false) private UUID cruisePortId;
    @Column(name = "offering_window_id", nullable = false) private UUID offeringWindowId;
    @Column(name = "cruise_offering_id", nullable = false) private UUID cruiseOfferingId;
    @Column(name = "conflict_code", nullable = false, length = 48) private String conflictCode;
    @Column(name = "severity", nullable = false, length = 24) private String severity;
    @Column(name = "material_hash", nullable = false, length = 64) private String materialHash;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "effective_stop_arrival_at") private Instant effectiveStopArrivalAt;
    @Column(name = "effective_stop_departure_at") private Instant effectiveStopDepartureAt;
    @Column(name = "fixed_activity_starts_at", nullable = false) private Instant fixedActivityStartsAt;
    @Column(name = "fixed_activity_ends_at", nullable = false) private Instant fixedActivityEndsAt;
    @Column(name = "summary", nullable = false, length = 1000) private String summary;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Column(name = "cleared_at") private Instant clearedAt;
    protected OperationalActivityImpactWarningMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "pos_device_offering_scope")
@jakarta.persistence.IdClass(PosDeviceOfferingScopeMapping.Key.class)
class PosDeviceOfferingScopeMapping {
    @Id @Column(name = "device_id", nullable = false) private UUID deviceId;
    @Column(name = "ship_id", nullable = false) private UUID shipId;
    @Id @Column(name = "offering_id", nullable = false) private UUID offeringId;
    @Column(name = "assigned_by", nullable = false) private UUID assignedBy;
    @Column(name = "assigned_at", nullable = false) private Instant assignedAt;
    protected PosDeviceOfferingScopeMapping() {}

    public static class Key implements java.io.Serializable {
        public UUID deviceId;
        public UUID offeringId;
        @Override public boolean equals(Object o) {
            return o instanceof Key k && java.util.Objects.equals(deviceId, k.deviceId)
                    && java.util.Objects.equals(offeringId, k.offeringId);
        }
        @Override public int hashCode() { return java.util.Objects.hash(deviceId, offeringId); }
    }
}
