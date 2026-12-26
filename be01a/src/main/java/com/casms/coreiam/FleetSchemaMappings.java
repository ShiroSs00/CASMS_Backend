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
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

// These mappings let Hibernate validate the schema used by the fleet JDBC services.

@Entity
@Table(schema = "casms_core", name = "destination")
class DestinationMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "port_id", nullable = false)
    private UUID portId;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "details", length = 2000)
    private String details;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected DestinationMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_model_asset_blob")
class ShipModelAssetBlobMapping {
    @Id
    @Column(name = "sha256", nullable = false, length = 64)
    private String sha256;
    @Column(name = "mime_type", nullable = false, length = 100)
    private String mimeType;
    @Column(name = "byte_length", nullable = false)
    private long byteLength;
    @Column(name = "content", nullable = false)
    private byte[] content;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ShipModelAssetBlobMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_model_version_asset")
class ShipModelVersionAssetMapping {
    @Id
    @Column(name = "model_version_id", nullable = false)
    private UUID modelVersionId;
    @Column(name = "asset_reference", nullable = false, length = 200)
    private String assetReference;
    @Column(name = "asset_sha256", nullable = false, length = 64)
    private String assetSha256;
    @Column(name = "scene_node_count", nullable = false)
    private int sceneNodeCount;
    @Column(name = "verified_by", nullable = false)
    private UUID verifiedBy;
    @Column(name = "verified_at", nullable = false)
    private Instant verifiedAt;

    protected ShipModelVersionAssetMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "fleet_capability")
@IdClass(FleetCapabilityMapping.Key.class)
class FleetCapabilityMapping {
    @Id
    @Column(name = "user_id", nullable = false)
    private UUID userId;
    @Id
    @Column(name = "capability", nullable = false, length = 32)
    private String capability;
    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;
    @Column(name = "granted_by")
    private UUID grantedBy;

    protected FleetCapabilityMapping() {}

    public static class Key implements Serializable {
        public UUID userId;
        public String capability;

        @Override public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(userId, key.userId) && Objects.equals(capability, key.capability);
        }

        @Override public int hashCode() {
            return Objects.hash(userId, capability);
        }
    }
}

@Entity
@Table(schema = "casms_core", name = "offering_placement")
class OfferingPlacementMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "offering_id", nullable = false)
    private UUID offeringId;
    @Column(name = "ship_id")
    private UUID shipId;
    @Column(name = "ship_area_id")
    private UUID shipAreaId;
    @Column(name = "destination_id")
    private UUID destinationId;
    @Column(name = "operating_conditions", length = 2000)
    private String operatingConditions;
    @Column(name = "availability_mode", nullable = false, length = 32)
    private String availabilityMode;
    @Column(name = "availability_timezone", nullable = false, length = 64)
    private String availabilityTimezone;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "availability_windows_json")
    private JsonNode availabilityWindowsJson;
    @Column(name = "availability_notes", length = 2000)
    private String availabilityNotes;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "revision", nullable = false)
    private long revision;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected OfferingPlacementMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "port")
class PortMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "country_code", nullable = false, length = 2)
    private String countryCode;
    @Column(name = "point_kind", nullable = false, length = 24)
    private String pointKind;
    @Column(name = "shore_access_confirmed", nullable = false)
    private boolean shoreAccessConfirmed;
    @Column(name = "latitude", precision = 9, scale = 6)
    private BigDecimal latitude;
    @Column(name = "longitude", precision = 9, scale = 6)
    private BigDecimal longitude;
    @Column(name = "status", nullable = false, length = 24)
    private String status;
    @Column(name = "source_reference", length = 500)
    private String sourceReference;
    @Column(name = "confirmed_by_external", length = 200)
    private String confirmedByExternal;
    @Column(name = "confirmed_at")
    private Instant confirmedAt;
    @Column(name = "revision", nullable = false)
    private long revision;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_by")
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PortMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "pos_device")
class PosDeviceMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "ship_id", nullable = false)
    private UUID shipId;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "serial_number", nullable = false, length = 60)
    private String serialNumber;
    @Column(name = "device_type", nullable = false, length = 60)
    private String deviceType;
    @Column(name = "device_model", length = 200)
    private String deviceModel;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "revision", nullable = false)
    private Long revision;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PosDeviceMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "pos_placement")
class PosPlacementMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "device_id", nullable = false)
    private UUID deviceId;
    @Column(name = "ship_id", nullable = false)
    private UUID shipId;
    @Column(name = "ship_area_id", nullable = false)
    private UUID shipAreaId;
    @Column(name = "placed_at", nullable = false)
    private Instant placedAt;
    @Column(name = "placed_by", nullable = false)
    private UUID placedBy;
    @Column(name = "released_at")
    private Instant releasedAt;
    @Column(name = "released_by")
    private UUID releasedBy;

    protected PosPlacementMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship")
class ShipMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "model_version_id", nullable = false)
    private UUID modelVersionId;
    @Column(name = "registration_number", nullable = false, length = 60)
    private String registrationNumber;
    @Column(name = "registration_country", nullable = false, length = 2)
    private String registrationCountry;
    @Column(name = "operating_capacity", nullable = false)
    private Integer operatingCapacity;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "revision", nullable = false)
    private Long revision;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Column(name = "decommission_reason", length = 1000)
    private String decommissionReason;
    @Column(name = "cruising_speed_knots", precision = 6, scale = 2)
    private BigDecimal cruisingSpeedKnots;
    @Column(name = "cruising_speed_source", length = 200)
    private String cruisingSpeedSource;
    @Column(name = "cruising_speed_verified_at")
    private Instant cruisingSpeedVerifiedAt;
    @Column(name = "cruising_speed_updated_by")
    private UUID cruisingSpeedUpdatedBy;
    @Column(name = "cruising_speed_update_reason", length = 500)
    private String cruisingSpeedUpdateReason;
    @Column(name = "max_speed_knots", precision = 6, scale = 2)
    private BigDecimal maxSpeedKnots;
    @Column(name = "max_speed_source", length = 200)
    private String maxSpeedSource;
    @Column(name = "max_speed_verified_at")
    private Instant maxSpeedVerifiedAt;

    protected ShipMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_area")
class ShipAreaMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "ship_id", nullable = false)
    private UUID shipId;
    @Column(name = "model_version_id", nullable = false)
    private UUID modelVersionId;
    @Column(name = "model_area_id", nullable = false)
    private UUID modelAreaId;
    @Column(name = "operating_capacity")
    private Integer operatingCapacity;
    @Column(name = "exclusive_occupancy", nullable = false)
    private boolean exclusiveOccupancy;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "revision", nullable = false)
    private Long revision;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ShipAreaMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_manager_assignment")
class ShipManagerAssignmentMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "ship_id", nullable = false)
    private UUID shipId;
    @Column(name = "manager_user_id", nullable = false)
    private UUID managerUserId;
    @Column(name = "assigned_by", nullable = false)
    private UUID assignedBy;
    @Column(name = "assigned_at", nullable = false)
    private Instant assignedAt;
    @Column(name = "effective_from", nullable = false)
    private Instant effectiveFrom;
    @Column(name = "effective_to")
    private Instant effectiveTo;
    @Column(name = "assignment_status", nullable = false, length = 16)
    private String assignmentStatus;
    @Column(name = "reason", nullable = false, length = 1000)
    private String reason;
    @Column(name = "ended_by")
    private UUID endedBy;

    protected ShipManagerAssignmentMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_model")
class ShipModelMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_by")
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ShipModelMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_model_cabin")
class ShipModelCabinMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "model_version_id", nullable = false)
    private UUID modelVersionId;
    @Column(name = "deck_code", nullable = false, length = 60)
    private String deckCode;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "geometry", nullable = false)
    private JsonNode geometry;

    protected ShipModelCabinMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "fleet_maintenance_block")
class FleetMaintenanceBlockMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "ship_id", nullable = false)
    private UUID shipId;
    @Column(name = "scope_type", nullable = false, length = 16)
    private String scopeType;
    @Column(name = "ship_cabin_id")
    private UUID shipCabinId;
    @Column(name = "ship_area_id")
    private UUID shipAreaId;
    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;
    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;
    @Column(name = "reason", nullable = false, length = 1000)
    private String reason;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "revision", nullable = false)
    private Long revision;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Column(name = "cancelled_by")
    private UUID cancelledBy;
    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected FleetMaintenanceBlockMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_model_area")
class ShipModelAreaMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "model_version_id", nullable = false)
    private UUID modelVersionId;
    @Column(name = "deck_code", nullable = false, length = 60)
    private String deckCode;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "area_type", nullable = false, length = 24)
    private String areaType;
    @Column(name = "capacity")
    private Integer capacity;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "geometry", nullable = false)
    private JsonNode geometry;
    @Column(name = "parent_area_id")
    private UUID parentAreaId;

    protected ShipModelAreaMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_model_deck")
@IdClass(ShipModelDeckMapping.Key.class)
class ShipModelDeckMapping {
    @Id
    @Column(name = "model_version_id", nullable = false)
    private UUID modelVersionId;
    @Id
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "ordinal", nullable = false)
    private Integer ordinal;
    @Column(name = "name", nullable = false, length = 200)
    private String name;

    protected ShipModelDeckMapping() {}

    public static class Key implements Serializable {
        public UUID modelVersionId;
        public String code;

        @Override public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(modelVersionId, key.modelVersionId) && Objects.equals(code, key.code);
        }

        @Override public int hashCode() {
            return Objects.hash(modelVersionId, code);
        }
    }
}

@Entity
@Table(schema = "casms_core", name = "ship_model_version")
class ShipModelVersionMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "model_id", nullable = false)
    private UUID modelId;
    @Column(name = "version", nullable = false)
    private Integer version;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "manifest_schema_version", nullable = false)
    private Integer manifestSchemaVersion;
    @Column(name = "manifest_sha256", nullable = false, length = 64)
    private String manifestSha256;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "manifest", nullable = false)
    private JsonNode manifest;
    @Column(name = "manufacturer", length = 200)
    private String manufacturer;
    @Column(name = "length_m", nullable = false, precision = 12, scale = 3)
    private BigDecimal lengthM;
    @Column(name = "beam_m", nullable = false, precision = 12, scale = 3)
    private BigDecimal beamM;
    @Column(name = "gross_tonnage", precision = 12, scale = 3)
    private BigDecimal grossTonnage;
    @Column(name = "capacity", nullable = false)
    private Integer capacity;
    @Column(name = "coordinate_system", nullable = false, length = 30)
    private String coordinateSystem;
    @Column(name = "coordinate_unit", nullable = false, length = 30)
    private String coordinateUnit;
    @Column(name = "model_units_per_meter", nullable = false, precision = 16, scale = 6)
    private BigDecimal modelUnitsPerMeter;
    @Column(name = "asset_reference", length = 200)
    private String assetReference;
    @Column(name = "asset_sha256", length = 64)
    private String assetSha256;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "standard_eligibility", nullable = false, length = 32)
    private String standardEligibility;

    protected ShipModelVersionMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_model_cabin_profile")
class ShipModelCabinProfileMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "model_version_id", nullable = false)
    private UUID modelVersionId;
    @Column(name = "deck_code", nullable = false, length = 60)
    private String deckCode;
    @Column(name = "model_cabin_code", nullable = false, length = 60)
    private String modelCabinCode;
    @Column(name = "default_cabin_type_id", nullable = false)
    private UUID defaultCabinTypeId;
    @Column(name = "display_room_label", nullable = false, length = 40)
    private String displayRoomLabel;
    @Column(name = "marketed_area_m2", precision = 6, scale = 2)
    private BigDecimal marketedAreaM2;
    @Column(name = "physical_bays", nullable = false)
    private Integer physicalBays;
    @Column(name = "approved_min_occupancy")
    private Integer approvedMinOccupancy;
    @Column(name = "approved_max_occupancy")
    private Integer approvedMaxOccupancy;
    @Column(name = "approval_status", nullable = false, length = 32)
    private String approvalStatus;
    @Column(name = "provenance", nullable = false, length = 200)
    private String provenance;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Column(name = "revision", nullable = false)
    private Long revision;

    protected ShipModelCabinProfileMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "ship_model_cabin_profile_allowed_type")
@IdClass(ShipModelCabinProfileAllowedTypeMapping.Key.class)
class ShipModelCabinProfileAllowedTypeMapping {
    @Id
    @Column(name = "profile_id", nullable = false)
    private UUID profileId;
    @Id
    @Column(name = "cabin_type_id", nullable = false)
    private UUID cabinTypeId;
    @Column(name = "approved", nullable = false)
    private Boolean approved;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ShipModelCabinProfileAllowedTypeMapping() {}

    public static class Key implements Serializable {
        public UUID profileId;
        public UUID cabinTypeId;

        @Override
        public boolean equals(Object other) {
            return other instanceof Key k
                    && Objects.equals(profileId, k.profileId)
                    && Objects.equals(cabinTypeId, k.cabinTypeId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(profileId, cabinTypeId);
        }
    }
}

@Entity
@Table(schema = "casms_core", name = "ship_model_binding")
class ShipModelBindingMapping {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;
    @Column(name = "ship_id", nullable = false)
    private UUID shipId;
    @Column(name = "model_version_id", nullable = false)
    private UUID modelVersionId;
    @Column(name = "binding_state", nullable = false, length = 16)
    private String bindingState;
    @Column(name = "effective_from", nullable = false)
    private Instant effectiveFrom;
    @Column(name = "effective_to")
    private Instant effectiveTo;
    @Column(name = "cutover_reason", length = 1000)
    private String cutoverReason;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "revision", nullable = false)
    private Long revision;

    protected ShipModelBindingMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "fleet_standard_catalog_policy")
class FleetStandardCatalogPolicyMapping {
    @Id
    @Column(name = "id", nullable = false)
    private Integer id;
    @Column(name = "strict_standard_provisioning", nullable = false)
    private Boolean strictStandardProvisioning;
    @Column(name = "allowed_standard_model_codes", nullable = false, length = 500)
    private String allowedStandardModelCodes;
    @Column(name = "updated_by")
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected FleetStandardCatalogPolicyMapping() {}
}
