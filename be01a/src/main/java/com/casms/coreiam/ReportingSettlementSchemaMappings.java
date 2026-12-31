package com.casms.coreiam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(schema = "casms_core", name = "cruise_cost_history")
class CruiseCostHistoryMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "cruise_cost_id", nullable = false) private UUID cruiseCostId;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "action", nullable = false, length = 32) private String action;
    @Column(name = "previous_actual_vnd") private Long previousActualVnd;
    @Column(name = "new_actual_vnd") private Long newActualVnd;
    @Column(name = "previous_status", length = 24) private String previousStatus;
    @Column(name = "new_status", nullable = false, length = 24) private String newStatus;
    @Column(name = "evidence_ref", length = 500) private String evidenceRef;
    @Column(name = "note", length = 500) private String note;
    @Column(name = "actor_user_id", nullable = false) private UUID actorUserId;
    @Column(name = "occurred_at", nullable = false) private Instant occurredAt;
    protected CruiseCostHistoryMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "supplier_settlement")
class SupplierSettlementMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "settlement_code", nullable = false, length = 64) private String settlementCode;
    @Column(name = "cruise_id", nullable = false) private UUID cruiseId;
    @Column(name = "supplier_id", nullable = false) private UUID supplierId;
    @Column(name = "settlement_type", nullable = false, length = 24) private String settlementType;
    @Column(name = "status", nullable = false, length = 24) private String status;
    @Column(name = "gross_amount_vnd", nullable = false) private long grossAmountVnd;
    @Column(name = "commission_amount_vnd", nullable = false) private long commissionAmountVnd;
    @Column(name = "payable_amount_vnd", nullable = false) private long payableAmountVnd;
    @Column(name = "adjustment_amount_vnd", nullable = false) private long adjustmentAmountVnd;
    @Column(name = "approved_amount_vnd", nullable = false) private long approvedAmountVnd;
    @Column(name = "revision", nullable = false) private long revision;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "finalized_by") private UUID finalizedBy;
    @Column(name = "finalized_at") private Instant finalizedAt;
    @Column(name = "due_date") private LocalDate dueDate;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    protected SupplierSettlementMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "supplier_settlement_line")
class SupplierSettlementLineMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "settlement_id", nullable = false) private UUID settlementId;
    @Column(name = "source_type", nullable = false, length = 32) private String sourceType;
    @Column(name = "source_ref_id") private UUID sourceRefId;
    @Column(name = "description", nullable = false, length = 300) private String description;
    @Column(name = "gross_vnd", nullable = false) private long grossVnd;
    @Column(name = "commission_vnd", nullable = false) private long commissionVnd;
    @Column(name = "payable_vnd", nullable = false) private long payableVnd;
    @Column(name = "adjustment_reason", length = 500) private String adjustmentReason;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected SupplierSettlementLineMapping() {}
}

@Entity
@Table(schema = "casms_core", name = "supplier_settlement_payment")
class SupplierSettlementPaymentMapping {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "settlement_id", nullable = false) private UUID settlementId;
    @Column(name = "client_payment_id", nullable = false) private UUID clientPaymentId;
    @Column(name = "amount_vnd", nullable = false) private long amountVnd;
    @Column(name = "payment_date", nullable = false) private LocalDate paymentDate;
    @Column(name = "evidence_ref", nullable = false, length = 500) private String evidenceRef;
    @Column(name = "note", length = 500) private String note;
    @Column(name = "recorded_by", nullable = false) private UUID recordedBy;
    @Column(name = "recorded_at", nullable = false) private Instant recordedAt;
    protected SupplierSettlementPaymentMapping() {}
}
