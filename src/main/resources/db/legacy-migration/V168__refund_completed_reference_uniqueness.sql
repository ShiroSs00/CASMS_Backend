-- FIN-RES-01 / R02-BE-04: Database-level protection against duplicate Completed payout references
-- within the approved uniqueness scope (same original_payment_id + trimmed processor_or_receipt_reference).
-- Pre-checks historical duplicates without destructive cleanup so Finance can reconcile if any exist.

DO $$
DECLARE
    v_dups text;
BEGIN
    SELECT string_agg(
        format(
            'payment=%s ref=%s refunds=[%s] total_approved=%s',
            original_payment_id,
            norm_ref,
            refund_ids,
            total_approved
        ),
        '; '
    )
    INTO v_dups
    FROM (
        SELECT
            original_payment_id,
            btrim(processor_or_receipt_reference) AS norm_ref,
            string_agg(refund_id::text, ',' ORDER BY refund_id) AS refund_ids,
            sum(coalesce(approved_amount, requested_amount)) AS total_approved
        FROM public."Refund"
        WHERE status = 'Completed'
          AND processor_or_receipt_reference IS NOT NULL
          AND btrim(processor_or_receipt_reference) <> ''
        GROUP BY original_payment_id, btrim(processor_or_receipt_reference)
        HAVING count(*) > 1
    ) dup;

    IF v_dups IS NOT NULL THEN
        RAISE EXCEPTION
            'FIN-RES-01 migration blocked: pre-existing duplicate Completed refund references require Finance reconciliation (no destructive cleanup performed): %',
            v_dups;
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_refund_completed_payment_reference
    ON public."Refund" (original_payment_id, btrim(processor_or_receipt_reference))
    WHERE status = 'Completed'
      AND processor_or_receipt_reference IS NOT NULL
      AND btrim(processor_or_receipt_reference) <> '';
