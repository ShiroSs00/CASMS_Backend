-- BE-WF-03 (DB-01): Legacy track parity for ShipWorkforceRequirement effective ACTIVE lifecycle.
-- Additive, idempotent, non-destructive: preserves historical APPROVED rows and never auto-promotes ESTIMATE/DRAFT.

DO $$
DECLARE
    con record;
BEGIN
    IF to_regclass('public."ShipWorkforceRequirement"') IS NOT NULL THEN
        FOR con IN
            SELECT c.conname
            FROM pg_constraint c
            JOIN pg_class t ON t.oid = c.conrelid
            JOIN pg_namespace n ON n.oid = t.relnamespace
            WHERE n.nspname = 'public'
              AND t.relname = 'ShipWorkforceRequirement'
              AND c.contype = 'c'
              AND (
                  pg_get_constraintdef(c.oid) ILIKE '%status%ESTIMATE%DRAFT%APPROVED%RETIRED%'
                  OR pg_get_constraintdef(c.oid) ILIKE '%status%APPROVED%approved_by%'
              )
        LOOP
            EXECUTE format('ALTER TABLE public."ShipWorkforceRequirement" DROP CONSTRAINT IF EXISTS %I', con.conname);
        END LOOP;

        ALTER TABLE public."ShipWorkforceRequirement"
            DROP CONSTRAINT IF EXISTS chk_ship_workforce_requirement_status,
            DROP CONSTRAINT IF EXISTS chk_ship_workforce_requirement_effective_target;

        ALTER TABLE public."ShipWorkforceRequirement"
            ADD CONSTRAINT chk_ship_workforce_requirement_status
                CHECK (status IN ('ESTIMATE', 'DRAFT', 'ACTIVE', 'APPROVED', 'RETIRED')),
            ADD CONSTRAINT chk_ship_workforce_requirement_effective_target
                CHECK (
                    (status <> 'APPROVED' OR ((ship_id IS NOT NULL OR ship_type_id IS NOT NULL) AND approved_by IS NOT NULL AND approved_at IS NOT NULL))
                    AND (status <> 'ACTIVE' OR (ship_id IS NOT NULL OR ship_type_id IS NOT NULL))
                );

        CREATE INDEX IF NOT EXISTS idx_ship_workforce_req_effective_lookup
            ON public."ShipWorkforceRequirement" (ship_id, ship_type_id, traffic_scope, max_service_passengers)
            WHERE status IN ('ACTIVE', 'APPROVED');
    END IF;
END $$;
