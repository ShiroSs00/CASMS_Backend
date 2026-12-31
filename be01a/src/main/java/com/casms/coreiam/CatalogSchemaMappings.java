package com.casms.coreiam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;


@Entity
@Table(schema = "casms_core", name = "supplier_contract")
class SupplierContractMapping {
    @Id
    @Column(name = "id")
    private UUID id;
    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;
    @Column(name = "valid_to", nullable = false)
    private LocalDate validTo;
    @Column(name = "signed_on")
    private LocalDate signedOn;
    @Column(name = "document_ref", columnDefinition = "text")
    private String documentRef;
    @Column(name = "terms", columnDefinition = "text")
    private String terms;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "submitted_by")
    private UUID submittedBy;
    @Column(name = "submitted_at")
    private OffsetDateTime submittedAt;
    @Column(name = "approved_by")
    private UUID approvedBy;
    @Column(name = "approved_at")
    private OffsetDateTime approvedAt;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
    @Column(name = "revision", nullable = false)
    private Long revision;

    protected SupplierContractMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "offering")
class OfferingMapping {
    @Id
    @Column(name = "id")
    private UUID id;
    @Column(name = "supplier_id")
    private UUID supplierId;
    @Column(name = "source_type", nullable = false, length = 20)
    private String sourceType;
    @Column(name = "kind", nullable = false, length = 16)
    private String kind;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "description", columnDefinition = "text")
    private String description;
    @Column(name = "location_type", nullable = false, length = 16)
    private String locationType;
    @Column(name = "capacity")
    private Integer capacity;
    @Column(name = "duration_minutes")
    private Integer durationMinutes;
    @Column(name = "requires_reservation", nullable = false)
    private Boolean requiresReservation;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
    @Column(name = "revision", nullable = false)
    private Long revision;

    protected OfferingMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "contract_offering")
class ContractOfferingMapping {
    @Id
    @Column(name = "id")
    private UUID id;
    @Column(name = "contract_id", nullable = false)
    private UUID contractId;
    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;
    @Column(name = "offering_id", nullable = false)
    private UUID offeringId;
    @Column(name = "price_vnd", nullable = false, precision = 19, scale = 0)
    private BigDecimal priceVnd;
    @Column(name = "commission_rate", nullable = false, precision = 7, scale = 6)
    private BigDecimal commissionRate;
    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;
    @Column(name = "effective_to", nullable = false)
    private LocalDate effectiveTo;
    @Column(name = "revision", nullable = false)
    private Long revision;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "proposed_by", nullable = false)
    private UUID proposedBy;
    @Column(name = "proposed_at", nullable = false)
    private OffsetDateTime proposedAt;
    @Column(name = "approved_by")
    private UUID approvedBy;
    @Column(name = "approved_at")
    private OffsetDateTime approvedAt;
    @Column(name = "activation_mode", nullable = false, length = 24)
    private String activationMode;
    @Column(name = "direct_activated_by")
    private UUID directActivatedBy;
    @Column(name = "direct_activated_at")
    private OffsetDateTime directActivatedAt;
    @Column(name = "predecessor_rate_id")
    private UUID predecessorRateId;
    @Column(name = "original_effective_to")
    private LocalDate originalEffectiveTo;
    @Column(name = "superseded_at")
    private OffsetDateTime supersededAt;
    @Column(name = "superseded_by")
    private UUID supersededBy;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected ContractOfferingMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "product")
class ProductMapping {
    @Id
    @Column(name = "id")
    private UUID id;
    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "description", columnDefinition = "text")
    private String description;
    @Column(name = "unit", nullable = false, length = 60)
    private String unit;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
    @Column(name = "revision", nullable = false)
    private Long revision;

    protected ProductMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "supplier_menu")
class SupplierMenuMapping {
    @Id
    @Column(name = "id")
    private UUID id;
    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;
    @Column(name = "offering_id", nullable = false)
    private UUID offeringId;
    @Column(name = "version", nullable = false)
    private Integer version;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;
    @Column(name = "effective_to", nullable = false)
    private LocalDate effectiveTo;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
    @Column(name = "published_by")
    private UUID publishedBy;
    @Column(name = "published_at")
    private OffsetDateTime publishedAt;
    @Column(name = "retired_by")
    private UUID retiredBy;
    @Column(name = "retired_at")
    private OffsetDateTime retiredAt;
    @Column(name = "revision", nullable = false)
    private Long revision;

    protected SupplierMenuMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "supplier_menu_item")
class SupplierMenuItemMapping {
    @Id
    @Column(name = "id")
    private UUID id;
    @Column(name = "menu_id", nullable = false)
    private UUID menuId;
    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;
    @Column(name = "product_id", nullable = false)
    private UUID productId;
    @Column(name = "display_name", nullable = false, length = 200)
    private String displayName;
    @Column(name = "portion_description", columnDefinition = "text")
    private String portionDescription;
    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder;
    @Column(name = "enabled", nullable = false)
    private Boolean enabled;

    protected SupplierMenuItemMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "supplier_team")
class SupplierTeamMapping {
    @Id
    @Column(name = "id")
    private UUID id;
    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;
    @Column(name = "contract_id", nullable = false)
    private UUID contractId;
    @Column(name = "previous_team_id")
    private UUID previousTeamId;
    @Column(name = "code", nullable = false, length = 60)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "team_type", nullable = false, length = 30)
    private String teamType;
    @Column(name = "headcount", nullable = false)
    private Integer headcount;
    @Column(name = "contact_name", length = 200)
    private String contactName;
    @Column(name = "price_per_day_vnd", nullable = false, precision = 19, scale = 0)
    private BigDecimal pricePerDayVnd;
    @Column(name = "status", nullable = false, length = 16)
    private String status;
    @Column(name = "version", nullable = false)
    private Integer version;
    @Column(name = "revision", nullable = false)
    private Long revision;
    @Column(name = "proposed_by", nullable = false)
    private UUID proposedBy;
    @Column(name = "proposed_at", nullable = false)
    private OffsetDateTime proposedAt;
    @Column(name = "approved_by")
    private UUID approvedBy;
    @Column(name = "approved_at")
    private OffsetDateTime approvedAt;
    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected SupplierTeamMapping() {}
}
