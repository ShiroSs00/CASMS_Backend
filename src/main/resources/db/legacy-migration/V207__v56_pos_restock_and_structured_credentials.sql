-- V207: Additive schema for partial physical-return restock tracking and structured workforce credential type
ALTER TABLE "PosSale"
    ADD COLUMN IF NOT EXISTS restocked_quantity integer NOT NULL DEFAULT 0
    CHECK (restocked_quantity >= 0);

ALTER TABLE "SupplierWorkforceMember"
    ADD COLUMN IF NOT EXISTS credential_type varchar(80);

CREATE INDEX IF NOT EXISTS idx_swf_member_cred_type
    ON "SupplierWorkforceMember"(supplier_id, position_code, credential_type)
    WHERE status = 'ACTIVE';
