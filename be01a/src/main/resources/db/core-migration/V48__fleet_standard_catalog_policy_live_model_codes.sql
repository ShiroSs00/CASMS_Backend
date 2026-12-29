-- V48: Sync fleet_standard_catalog_policy allowed_standard_model_codes with live 3D model codes (BE-W2-03)
-- and widen payment_reconciliation.resolution_note to 2000 chars for BE-W2-02 resolve contract.
ALTER TABLE casms_core.fleet_standard_catalog_policy
    ALTER COLUMN allowed_standard_model_codes
    SET DEFAULT 'BHAYA_SOUL,CAPELLA_CRUISE,BHAYA-SOUL-V1.1,CAPELLA-V1.1'::character varying;

UPDATE casms_core.fleet_standard_catalog_policy
   SET allowed_standard_model_codes = 'BHAYA_SOUL,CAPELLA_CRUISE,BHAYA-SOUL-V1.1,CAPELLA-V1.1',
       updated_at = now()
 WHERE id = 1
   AND allowed_standard_model_codes = 'BHAYA_SOUL,CAPELLA_CRUISE';

ALTER TABLE casms_core.payment_reconciliation
    ALTER COLUMN resolution_note TYPE character varying(2000);
