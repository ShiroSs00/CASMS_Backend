package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

// JPA schema validation mappings for ITX tables (V15-V17) so Hibernate ddl-auto=validate verifies every column.

@Entity
@Table(schema = "casms_core", name = "route_leg_version")
class RouteLegVersionMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "origin_port_id", nullable = false) private UUID originPortId;
    @Column(name = "destination_port_id", nullable = false) private UUID destinationPortId;
    @Column(name = "ship_model_version_id") private UUID shipModelVersionId;
    @Column(name = "ship_id") private UUID shipId;
    @Column(name = "version", nullable = false) private int version;
    @Column(name = "confirmed_travel_minutes", nullable = false) private int confirmedTravelMinutes;
    @Column(name = "planning_buffer_minutes", nullable = false) private int planningBufferMinutes;
    @Column(name = "buffer_classification", nullable = false, length = 24) private String bufferClassification;
    @Column(name = "optional_reserve_minutes", nullable = false) private int optionalReserveMinutes;
    @Column(name = "distance_nautical_miles", precision = 8, scale = 2) private BigDecimal distanceNauticalMiles;
    @Column(name = "effective_from", nullable = false) private LocalDate effectiveFrom;
    @Column(name = "effective_to", nullable = false) private LocalDate effectiveTo;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "source_reference", nullable = false, length = 500) private String sourceReference;
    @Column(name = "confirmed_by_external", nullable = false, length = 200) private String confirmedByExternal;
    @Column(name = "confirmed_at", nullable = false) private Instant confirmedAt;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "revision", nullable = false) private long revision;
    protected RouteLegVersionMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_template_version")
class CruiseTemplateVersionMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "template_id", nullable = false) private UUID templateId;
    @Column(name = "version", nullable = false) private int version;
    @Column(name = "duration_days", nullable = false) private int durationDays;
    @Column(name = "duration_nights", nullable = false) private int durationNights;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "stops_json", nullable = false) private JsonNode stopsJson;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "legs_json", nullable = false) private JsonNode legsJson;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "standard_regulation_ids", nullable = false) private JsonNode standardRegulationIds;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "source_reference", length = 500) private String sourceReference;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected CruiseTemplateVersionMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_leg")
class CruiseLegMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "seq", nullable = false) private int seq;
    @Column(name = "from_stop_id", nullable = false) private UUID fromStopId;
    @Column(name = "to_stop_id", nullable = false) private UUID toStopId;
    @Column(name = "from_port_id", nullable = false) private UUID fromPortId;
    @Column(name = "to_port_id", nullable = false) private UUID toPortId;
    @Column(name = "route_leg_version_id") private UUID routeLegVersionId;
    @Column(name = "confirmed_duration_minutes_snapshot") private Integer confirmedDurationMinutesSnapshot;
    @Column(name = "buffer_minutes_snapshot") private Integer bufferMinutesSnapshot;
    @Column(name = "provenance_snapshot", length = 500) private String provenanceSnapshot;
    @Column(name = "route_status_snapshot", length = 24) private String routeStatusSnapshot;
    @Column(name = "route_effective_from_snapshot") private LocalDate routeEffectiveFromSnapshot;
    @Column(name = "route_effective_to_snapshot") private LocalDate routeEffectiveToSnapshot;
    @Column(name = "route_ship_id_snapshot") private UUID routeShipIdSnapshot;
    @Column(name = "route_model_version_id_snapshot") private UUID routeModelVersionIdSnapshot;
    @Column(name = "planned_departure_at", nullable = false) private Instant plannedDepartureAt;
    @Column(name = "planned_arrival_at", nullable = false) private Instant plannedArrivalAt;
    @Column(name = "distance_nautical_miles_snapshot", precision = 8, scale = 2) private BigDecimal distanceNauticalMilesSnapshot;
    @Column(name = "ship_max_speed_knots_snapshot", precision = 6, scale = 2) private BigDecimal shipMaxSpeedKnotsSnapshot;
    @Column(name = "ship_max_speed_source_snapshot", length = 200) private String shipMaxSpeedSourceSnapshot;
    @Column(name = "buffer_classification_snapshot", length = 24) private String bufferClassificationSnapshot;
    @Column(name = "optional_reserve_minutes_snapshot") private Integer optionalReserveMinutesSnapshot;
    @Column(name = "ship_cruising_speed_knots_snapshot", precision = 6, scale = 2) private BigDecimal shipCruisingSpeedKnotsSnapshot;
    @Column(name = "ship_cruising_speed_source_snapshot", length = 200) private String shipCruisingSpeedSourceSnapshot;
    protected CruiseLegMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "shore_offering_terms")
class ShoreOfferingTermsMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "offering_id", nullable = false) private UUID offeringId;
    @Column(name = "duration_basis", nullable = false, length = 24) private String durationBasis;
    @Column(name = "outbound_transfer_minutes") private Integer outboundTransferMinutes;
    @Column(name = "activity_duration_minutes") private Integer activityDurationMinutes;
    @Column(name = "return_transfer_minutes") private Integer returnTransferMinutes;
    @Column(name = "tour_buffer_minutes", nullable = false) private int tourBufferMinutes;
    @Column(name = "total_duration_minutes") private Integer totalDurationMinutes;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "availability_windows_json", nullable = false) private JsonNode availabilityWindowsJson;
    @Column(name = "trip_specific_confirmed", nullable = false) private boolean tripSpecificConfirmed;
    @Column(name = "confirmed_capacity") private Integer confirmedCapacity;
    @Column(name = "effective_from") private LocalDate effectiveFrom;
    @Column(name = "effective_to") private LocalDate effectiveTo;
    @Column(name = "source_reference", length = 500) private String sourceReference;
    @Column(name = "confirmed_by_external", length = 200) private String confirmedByExternal;
    @Column(name = "confirmed_at") private Instant confirmedAt;
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected ShoreOfferingTermsMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "itinerary_change_audit")
class ItineraryChangeAuditMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "actor_id", nullable = false) private UUID actorId;
    @Column(name = "action_type", nullable = false, length = 48) private String actionType;
    @Column(name = "before_revision", nullable = false) private long beforeRevision;
    @Column(name = "after_revision", nullable = false) private long afterRevision;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "before_snapshot", nullable = false) private JsonNode beforeSnapshot;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "after_snapshot", nullable = false) private JsonNode afterSnapshot;
    @Column(name = "reason", length = 1000) private String reason;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected ItineraryChangeAuditMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "weather_reference")
class WeatherReferenceMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_port_id") private UUID cruisePortId;
    @Column(name = "cruise_leg_id") private UUID cruiseLegId;
    @Column(name = "provider_source", nullable = false, length = 120) private String providerSource;
    @Column(name = "location_label", nullable = false, length = 200) private String locationLabel;
    @Column(name = "latitude", precision = 9, scale = 6) private BigDecimal latitude;
    @Column(name = "longitude", precision = 9, scale = 6) private BigDecimal longitude;
    @Column(name = "forecast_valid_at", nullable = false) private Instant forecastValidAt;
    @Column(name = "forecast_issued_at") private Instant forecastIssuedAt;
    @Column(name = "fetched_at", nullable = false) private Instant fetchedAt;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "values_json", nullable = false) private JsonNode valuesJson;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "units_json", nullable = false) private JsonNode unitsJson;
    @Column(name = "availability_status", nullable = false, length = 24) private String availabilityStatus;
    @Column(name = "source_warning", length = 1000) private String sourceWarning;
    @Column(name = "created_by") private UUID createdBy;
    @Column(name = "source_origin", nullable = false, length = 24) private String sourceOrigin;
    @Column(name = "source_classification", nullable = false, length = 24) private String sourceClassification;
    @Column(name = "coverage_scope", nullable = false, length = 24) private String coverageScope;
    @Column(name = "cruise_schedule_revision") private Long cruiseScheduleRevision;
    @Column(name = "valid_from") private Instant validFrom;
    @Column(name = "valid_until") private Instant validUntil;
    @Column(name = "coverage_note", length = 500) private String coverageNote;
    @Column(name = "triggered_by_actor_id") private UUID triggeredByActorId;
    protected WeatherReferenceMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "weather_bulletin")
class WeatherBulletinMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "external_event_id", nullable = false, length = 120) private String externalEventId;
    @Column(name = "bulletin_version", nullable = false) private int bulletinVersion;
    @Column(name = "issuer", nullable = false, length = 200) private String issuer;
    @Column(name = "source_url", length = 500) private String sourceUrl;
    @Column(name = "source_reference", nullable = false, length = 500) private String sourceReference;
    @Column(name = "ingestion_mode", nullable = false, length = 32) private String ingestionMode;
    @Column(name = "hazard_type", nullable = false, length = 48) private String hazardType;
    @Column(name = "official_severity", nullable = false, length = 32) private String officialSeverity;
    @Column(name = "region_code", nullable = false, length = 64) private String regionCode;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "affected_port_ids", nullable = false) private JsonNode affectedPortIds;
    @Column(name = "title", nullable = false, length = 300) private String title;
    @Column(name = "summary", nullable = false, length = 2000) private String summary;
    @Column(name = "issued_at") private Instant issuedAt;
    @Column(name = "effective_from", nullable = false) private Instant effectiveFrom;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "received_at", nullable = false) private Instant receivedAt;
    @Column(name = "status", nullable = false, length = 48) private String status;
    @Column(name = "retracted_at") private Instant retractedAt;
    @Column(name = "retraction_reason", length = 500) private String retractionReason;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected WeatherBulletinMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "weather_alert")
class WeatherAlertMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_port_id") private UUID cruisePortId;
    @Column(name = "cruise_leg_id") private UUID cruiseLegId;
    @Column(name = "weather_reference_id") private UUID weatherReferenceId;
    @Column(name = "weather_bulletin_id") private UUID weatherBulletinId;
    @Column(name = "dedup_key", nullable = false, length = 200) private String dedupKey;
    @Column(name = "cruise_schedule_revision", nullable = false) private long cruiseScheduleRevision;
    @Column(name = "source_classification", nullable = false, length = 24) private String sourceClassification;
    @Column(name = "provider_source", nullable = false, length = 120) private String providerSource;
    @Column(name = "hazard_type", nullable = false, length = 48) private String hazardType;
    @Column(name = "review_priority", nullable = false, length = 24) private String reviewPriority;
    @Column(name = "official_severity", length = 32) private String officialSeverity;
    @Column(name = "coverage_scope", nullable = false, length = 24) private String coverageScope;
    @Column(name = "availability_status", nullable = false, length = 24) private String availabilityStatus;
    @Column(name = "affected_starts_at", nullable = false) private Instant affectedStartsAt;
    @Column(name = "affected_ends_at", nullable = false) private Instant affectedEndsAt;
    @Column(name = "forecast_valid_at") private Instant forecastValidAt;
    @Column(name = "forecast_issued_at") private Instant forecastIssuedAt;
    @Column(name = "fetched_at", nullable = false) private Instant fetchedAt;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "values_json", nullable = false) private JsonNode valuesJson;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "units_json", nullable = false) private JsonNode unitsJson;
    @Column(name = "reason", nullable = false, length = 1000) private String reason;
    @Column(name = "alert_status", nullable = false, length = 24) private String alertStatus;
    @Column(name = "material_update_count", nullable = false) private int materialUpdateCount;
    @Column(name = "acknowledged_by") private UUID acknowledgedBy;
    @Column(name = "acknowledged_at") private Instant acknowledgedAt;
    @Column(name = "acknowledgement_note", length = 1000) private String acknowledgementNote;
    @Column(name = "linked_review_id") private UUID linkedReviewId;
    @Column(name = "email_delivery_status", nullable = false, length = 32) private String emailDeliveryStatus;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Column(name = "alert_revision", nullable = false) private int alertRevision;
    @Column(name = "material_hash", nullable = false, length = 64) private String materialHash;
    @Column(name = "last_material_change_at", nullable = false) private Instant lastMaterialChangeAt;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "contributing_observations_json", nullable = false) private JsonNode contributingObservationsJson;
    @Column(name = "resolved_at") private Instant resolvedAt;
    @Column(name = "superseded_at") private Instant supersededAt;
    @Column(name = "review_decision", length = 120) private String reviewDecision;
    @Column(name = "review_rationale", length = 1000) private String reviewRationale;
    @Column(name = "reviewed_by") private UUID reviewedBy;
    @Column(name = "reviewed_at") private Instant reviewedAt;
    @Column(name = "reviewed_alert_revision") private Integer reviewedAlertRevision;
    protected WeatherAlertMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "weather_alert_history")
class WeatherAlertHistoryMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "alert_id", nullable = false) private UUID alertId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "alert_revision", nullable = false) private int alertRevision;
    @Column(name = "event_type", nullable = false, length = 32) private String eventType;
    @Column(name = "alert_status", nullable = false, length = 24) private String alertStatus;
    @Column(name = "review_priority", nullable = false, length = 24) private String reviewPriority;
    @Column(name = "material_hash", nullable = false, length = 64) private String materialHash;
    @Column(name = "affected_starts_at", nullable = false) private Instant affectedStartsAt;
    @Column(name = "affected_ends_at", nullable = false) private Instant affectedEndsAt;
    @Column(name = "actor_id") private UUID actorId;
    @Column(name = "note", length = 1000) private String note;
    @Column(name = "recorded_at", nullable = false) private Instant recordedAt;
    protected WeatherAlertHistoryMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "weather_review")
class WeatherReviewMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_port_id") private UUID cruisePortId;
    @Column(name = "cruise_leg_id") private UUID cruiseLegId;
    @Column(name = "offering_window_id") private UUID offeringWindowId;
    @Column(name = "weather_reference_id") private UUID weatherReferenceId;
    @Column(name = "observed_impact", nullable = false, length = 1000) private String observedImpact;
    @Column(name = "review_status", nullable = false, length = 24) private String reviewStatus;
    @Column(name = "decision", nullable = false, length = 120) private String decision;
    @Column(name = "reason", nullable = false, length = 1000) private String reason;
    @Column(name = "actor_id", nullable = false) private UUID actorId;
    @Column(name = "actor_role", nullable = false, length = 32) private String actorRole;
    @Column(name = "reviewed_at", nullable = false) private Instant reviewedAt;
    protected WeatherReviewMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "shore_trip_confirmation")
class ShoreTripConfirmationMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_port_id", nullable = false) private UUID cruisePortId;
    @Column(name = "offering_id", nullable = false) private UUID offeringId;
    @Column(name = "supplier_id", nullable = false) private UUID supplierId;
    @Column(name = "confirmed_starts_at", nullable = false) private Instant confirmedStartsAt;
    @Column(name = "confirmed_ends_at", nullable = false) private Instant confirmedEndsAt;
    @Column(name = "confirmed_capacity", nullable = false) private int confirmedCapacity;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "source_reference", length = 500) private String sourceReference;
    @Column(name = "confirmed_by", nullable = false) private UUID confirmedBy;
    @Column(name = "confirmed_at", nullable = false) private Instant confirmedAt;
    protected ShoreTripConfirmationMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "inspection_checklist_template")
class InspectionChecklistTemplateMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "code", nullable = false, length = 60) private String code;
    @Column(name = "version", nullable = false) private int version;
    @Column(name = "name", nullable = false, length = 200) private String name;
    @Column(name = "t3_policy", nullable = false, length = 32) private String t3Policy;
    @Column(name = "t3_policy_confirmed", nullable = false) private boolean t3PolicyConfirmed;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "source_reference", length = 500) private String sourceReference;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected InspectionChecklistTemplateMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "inspection_checklist_template_item")
class InspectionChecklistTemplateItemMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "template_id", nullable = false) private UUID templateId;
    @Column(name = "item_code", nullable = false, length = 60) private String itemCode;
    @Column(name = "label", nullable = false, length = 200) private String label;
    @Column(name = "mandatory", nullable = false) private boolean mandatory;
    @Column(name = "seq", nullable = false) private int seq;
    protected InspectionChecklistTemplateItemMapping() {}
}
