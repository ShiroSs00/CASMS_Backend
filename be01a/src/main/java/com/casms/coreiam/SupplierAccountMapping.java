package com.casms.coreiam;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(schema = "casms_core", name = "supplier_account")
class SupplierAccountMapping {
    @Id
    @Column(name = "user_id")
    private UUID userId;
    @Column(name = "supplier_id")
    private UUID supplierId;
    @Column(name = "created_at")
    private OffsetDateTime createdAt;
    @Column(name = "updated_at")
    private OffsetDateTime updatedAt;
    private Long revision;

    protected SupplierAccountMapping() {}
}

