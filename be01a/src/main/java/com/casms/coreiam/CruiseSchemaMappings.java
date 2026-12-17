package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

// JPA schema validation mappings for BE04 tables (V10-V11) so Hibernate ddl-auto=validate verifies every column.

@Entity
@Table(schema = "casms_core", name = "cabin_type")
class CabinTypeMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "code", nullable = false, length = 60) private String code;
    @Column(name = "name", nullable = false, length = 200) private String name;
    @Column(name = "min_occupancy", nullable = false) private int minOccupancy;
    @Column(name = "max_occupancy", nullable = false) private int maxOccupancy;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected CabinTypeMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_cabin")
class ShipCabinMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "ship_id", nullable = false) private UUID shipId;
    @Column(name = "model_version_id", nullable = false) private UUID modelVersionId;
    @Column(name = "deck_code", nullable = false, length = 60) private String deckCode;
    @Column(name = "cabin_type_id", nullable = false) private UUID cabinTypeId;
    @Column(name = "code", nullable = false, length = 60) private String code;
    @Column(name = "model_cabin_code", length = 60) private String modelCabinCode;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected ShipCabinMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "regulation")
class RegulationMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "code", nullable = false, length = 60) private String code;
    @Column(name = "version", nullable = false) private int version;
    @Column(name = "scope_kind", nullable = false, length = 16) private String scopeKind;
    @Column(name = "title", nullable = false, length = 200) private String title;
    @Column(name = "body", nullable = false, columnDefinition = "text") private String body;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected RegulationMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_template")
class CruiseTemplateMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "code", nullable = false, length = 60) private String code;
    @Column(name = "name", nullable = false, length = 200) private String name;
    @Column(name = "duration_days", nullable = false) private int durationDays;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "itinerary_snapshot", nullable = false) private JsonNode itinerarySnapshot;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "standard_regulation_ids", nullable = false) private JsonNode standardRegulationIds;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected CruiseTemplateMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise")
class CruiseMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "code", nullable = false, length = 60) private String code;
    @Column(name = "title", nullable = false, length = 200) private String title;
    @Column(name = "ship_id", nullable = false) private UUID shipId;
    @Column(name = "model_version_id", nullable = false) private UUID modelVersionId;
    @Column(name = "template_id") private UUID templateId;
    @Column(name = "template_version_id") private UUID templateVersionId;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "template_snapshot") private JsonNode templateSnapshot;
    @Column(name = "departure_at", nullable = false) private Instant departureAt;
    @Column(name = "return_at", nullable = false) private Instant returnAt;
    @Column(name = "sale_open_at", nullable = false) private Instant saleOpenAt;
    @Column(name = "sale_close_at", nullable = false) private Instant saleCloseAt;
    @Column(name = "scope_country", nullable = false, length = 2) private String scopeCountry;
    @Column(name = "max_passengers", nullable = false) private int maxPassengers;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "sale_control", nullable = false, length = 16) private String saleControl;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "submitted_by") private UUID submittedBy;
    @Column(name = "submitted_at") private Instant submittedAt;
    @Column(name = "approved_by") private UUID approvedBy;
    @Column(name = "approved_at") private Instant approvedAt;
    @Column(name = "actual_departure_at") private Instant actualDepartureAt;
    @Column(name = "actual_return_at") private Instant actualReturnAt;
    @Column(name = "started_by") private UUID startedBy;
    @Column(name = "completed_by") private UUID completedBy;
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected CruiseMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_port")
class CruisePortMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "seq", nullable = false) private int seq;
    @Column(name = "port_id", nullable = false) private UUID portId;
    @Column(name = "country_code", nullable = false, length = 2) private String countryCode;
    @Column(name = "arrival_at", nullable = false) private Instant arrivalAt;
    @Column(name = "departure_at", nullable = false) private Instant departureAt;
    @Column(name = "earliest_disembark_at") private Instant earliestDisembarkAt;
    @Column(name = "all_aboard_deadline_at") private Instant allAboardDeadlineAt;
    @Column(name = "shore_access_applicable", nullable = false) private boolean shoreAccessApplicable;
    @Column(name = "disembark_prep_minutes") private Integer disembarkPrepMinutes;
    @Column(name = "all_aboard_buffer_minutes") private Integer allAboardBufferMinutes;
    @Column(name = "timing_source_ref", length = 300) private String timingSourceRef;
    @Column(name = "ship_port_fee_vnd", nullable = false) private long shipPortFeeVnd;
    protected CruisePortMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_regulation")
class CruiseRegulationMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "regulation_id", nullable = false) private UUID regulationId;
    @Column(name = "regulation_code", nullable = false, length = 60) private String regulationCode;
    @Column(name = "regulation_version", nullable = false) private int regulationVersion;
    @Column(name = "scope_kind", nullable = false, length = 16) private String scopeKind;
    @Column(name = "title", nullable = false, length = 200) private String title;
    @Column(name = "body", nullable = false, columnDefinition = "text") private String body;
    protected CruiseRegulationMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_cabin_price")
class CruiseCabinPriceMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cabin_type_id", nullable = false) private UUID cabinTypeId;
    @Column(name = "room_price_vnd", nullable = false) private long roomPriceVnd;
    @Column(name = "frozen", nullable = false) private boolean frozen;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected CruiseCabinPriceMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_cabin")
class CruiseCabinMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "ship_id", nullable = false) private UUID shipId;
    @Column(name = "ship_cabin_id", nullable = false) private UUID shipCabinId;
    @Column(name = "cabin_type_id", nullable = false) private UUID cabinTypeId;
    @Column(name = "cabin_code", nullable = false, length = 60) private String cabinCode;
    @Column(name = "min_occupancy", nullable = false) private int minOccupancy;
    @Column(name = "max_occupancy", nullable = false) private int maxOccupancy;
    @Column(name = "room_price_vnd") private Long roomPriceVnd;
    @Column(name = "status", nullable = false, length = 16) private String status;
    protected CruiseCabinMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_manager")
class CruiseManagerMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "manager_user_id", nullable = false) private UUID managerUserId;
    @Column(name = "assignment_type", nullable = false, length = 32) private String assignmentType;
    @Column(name = "assigned_by", nullable = false) private UUID assignedBy;
    @Column(name = "assigned_at", nullable = false) private Instant assignedAt;
    @Column(name = "active", nullable = false) private boolean active;
    @Column(name = "revoked_at") private Instant revokedAt;
    @Column(name = "revoked_by") private UUID revokedBy;
    protected CruiseManagerMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_team")
class CruiseTeamMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "team_role", nullable = false, length = 32) private String teamRole;
    @Column(name = "supplier_id", nullable = false) private UUID supplierId;
    @Column(name = "supplier_team_id", nullable = false) private UUID supplierTeamId;
    @Column(name = "contract_id", nullable = false) private UUID contractId;
    @Column(name = "headcount_info", nullable = false) private int headcountInfo;
    @Column(name = "billable_days", nullable = false) private int billableDays;
    @Column(name = "day_rate_vnd", nullable = false) private long dayRateVnd;
    @Column(name = "total_cost_vnd", nullable = false) private long totalCostVnd;
    @Column(name = "valid_from", nullable = false) private LocalDate validFrom;
    @Column(name = "valid_to", nullable = false) private LocalDate validTo;
    @Column(name = "frozen", nullable = false) private boolean frozen;
    @Column(name = "assigned_by", nullable = false) private UUID assignedBy;
    @Column(name = "assigned_at", nullable = false) private Instant assignedAt;
    protected CruiseTeamMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_offering")
class CruiseOfferingMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "offering_id", nullable = false) private UUID offeringId;
    @Column(name = "placement_id") private UUID placementId;
    @Column(name = "source_kind", nullable = false, length = 24) private String sourceKind;
    @Column(name = "supplier_id") private UUID supplierId;
    @Column(name = "contract_id") private UUID contractId;
    @Column(name = "rate_id") private UUID rateId;
    @Column(name = "menu_id") private UUID menuId;
    @Column(name = "offering_name", nullable = false, length = 200) private String offeringName;
    @Column(name = "price_per_passenger_vnd", nullable = false) private long pricePerPassengerVnd;
    @Column(name = "commission_rate", nullable = false, precision = 6, scale = 5) private BigDecimal commissionRate;
    @Column(name = "offering_capacity_limit") private Integer offeringCapacityLimit;
    @Column(name = "coverage_mode", nullable = false, length = 24) private String coverageMode;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "shore_terms_snapshot") private JsonNode shoreTermsSnapshot;
    @Column(name = "availability_mode_snapshot", length = 32) private String availabilityModeSnapshot;
    @Column(name = "availability_timezone_snapshot", length = 64) private String availabilityTimezoneSnapshot;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "availability_windows_snapshot") private JsonNode availabilityWindowsSnapshot;
    @Column(name = "availability_summary_snapshot", length = 1000) private String availabilitySummarySnapshot;
    @Column(name = "frozen", nullable = false) private boolean frozen;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected CruiseOfferingMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "cruise_review_event")
class CruiseReviewEventMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "decision", nullable = false, length = 16) private String decision;
    @Column(name = "actor_user_id", nullable = false) private UUID actorUserId;
    @Column(name = "reviewed_revision", nullable = false) private long reviewedRevision;
    @Column(name = "reason", length = 1000) private String reason;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected CruiseReviewEventMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "offering_window")
class OfferingWindowMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cruise_offering_id", nullable = false) private UUID cruiseOfferingId;
    @Column(name = "cruise_port_id") private UUID cruisePortId;
    @Column(name = "seq", nullable = false) private int seq;
    @Column(name = "starts_at", nullable = false) private Instant startsAt;
    @Column(name = "ends_at", nullable = false) private Instant endsAt;
    @Column(name = "capacity", nullable = false) private int capacity;
    protected OfferingWindowMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "service_package")
class ServicePackageMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "code", nullable = false, length = 60) private String code;
    @Column(name = "name", nullable = false, length = 200) private String name;
    @Column(name = "unit_price_vnd", nullable = false) private long unitPriceVnd;
    @Column(name = "commission_unit_vnd", nullable = false) private long commissionUnitVnd;
    @Column(name = "supplier_payable_unit_vnd", nullable = false) private long supplierPayableUnitVnd;
    @Column(name = "status", nullable = false, length = 16) private String status;
    @Column(name = "frozen", nullable = false) private boolean frozen;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected ServicePackageMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "service_package_offering")
@IdClass(ServicePackageOfferingMapping.Key.class)
class ServicePackageOfferingMapping {
    @Id @Column(name = "package_id", nullable = false) private UUID packageId;
    @Id @Column(name = "cruise_offering_id", nullable = false) private UUID cruiseOfferingId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    protected ServicePackageOfferingMapping() {}
    public static class Key implements Serializable {
        public UUID packageId;
        public UUID cruiseOfferingId;
        @Override public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(packageId, k.packageId) && Objects.equals(cruiseOfferingId, k.cruiseOfferingId);
        }
        @Override public int hashCode() { return Objects.hash(packageId, cruiseOfferingId); }
    }
}

@Entity
@Table(schema = "casms_core", name = "cruise_cost")
class CruiseCostMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "cost_group", nullable = false, length = 24) private String costGroup;
    @Column(name = "cost_type", nullable = false, length = 32) private String costType;
    @Column(name = "description", nullable = false, length = 300) private String description;
    @Column(name = "estimated_vnd", nullable = false) private long estimatedVnd;
    @Column(name = "actual_vnd") private Long actualVnd;
    @Column(name = "verification_status", nullable = false, length = 24) private String verificationStatus;
    @Column(name = "evidence_ref", length = 500) private String evidenceRef;
    @Column(name = "submitted_by") private UUID submittedBy;
    @Column(name = "submitted_at") private Instant submittedAt;
    @Column(name = "verified_by") private UUID verifiedBy;
    @Column(name = "verified_at") private Instant verifiedAt;
    @Column(name = "return_reason", length = 500) private String returnReason;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "derived_source", length = 40) private String derivedSource;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected CruiseCostMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_inspection")
class ShipInspectionMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "ship_id", nullable = false) private UUID shipId;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "checklist_template_id") private UUID checklistTemplateId;
    @Column(name = "t3_policy", nullable = false, length = 32) private String t3Policy;
    @Column(name = "updated_by", nullable = false) private UUID updatedBy;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected ShipInspectionMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_inspection_item")
class ShipInspectionItemMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "inspection_id", nullable = false) private UUID inspectionId;
    @Column(name = "item_code", nullable = false, length = 60) private String itemCode;
    @Column(name = "label", nullable = false, length = 200) private String label;
    @Column(name = "mandatory", nullable = false) private boolean mandatory;
    @Column(name = "from_standard_template", nullable = false) private boolean fromStandardTemplate;
    @Column(name = "passed", nullable = false) private boolean passed;
    @Column(name = "evidence_note", length = 500) private String evidenceNote;
    @Column(name = "checked_by") private UUID checkedBy;
    @Column(name = "checked_at") private Instant checkedAt;
    protected ShipInspectionItemMapping() {}
}
