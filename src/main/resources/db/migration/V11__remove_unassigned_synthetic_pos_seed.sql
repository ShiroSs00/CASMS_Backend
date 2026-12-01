-- Remove only unused POS samples introduced by the original inventory seed.
DO $$
BEGIN
    LOCK TABLE public."PosDeviceInventory" IN SHARE ROW EXCLUSIVE MODE;
    IF EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE contype = 'f' AND confrelid = 'public."PosDeviceInventory"'::regclass
    ) THEN
        RAISE EXCEPTION 'Review PosDeviceInventory references before removing seeded samples';
    END IF;

    DELETE FROM public."PosDeviceInventory"
    WHERE data_origin = 'SYNTHETIC_INVENTORY'
      AND status = 'READY_UNASSIGNED'
      AND terminal_id IS NULL
      AND device_code IN (
        'OP-POS-DINING-01', 'OP-POS-DINING-02', 'OP-POS-DINING-03', 'OP-POS-DINING-04',
        'OP-POS-DINING-05', 'OP-POS-DINING-06', 'OP-POS-DINING-07', 'OP-POS-DINING-08',
        'OP-POS-BEVERAGE-01', 'OP-POS-BEVERAGE-02', 'OP-POS-BEVERAGE-03', 'OP-POS-BEVERAGE-04',
        'OP-POS-BEVERAGE-05', 'OP-POS-BEVERAGE-06', 'OP-POS-BEVERAGE-07', 'OP-POS-WELLNESS-01',
        'OP-POS-WELLNESS-02', 'OP-POS-WELLNESS-03', 'OP-POS-WELLNESS-04', 'OP-POS-WELLNESS-05',
        'OP-POS-RETAIL-01', 'OP-POS-RETAIL-02', 'OP-POS-RETAIL-03', 'OP-POS-RETAIL-04',
        'OP-POS-RETAIL-05', 'OP-POS-GUEST-01', 'OP-POS-GUEST-02', 'OP-POS-GUEST-03',
        'OP-POS-GUEST-04', 'OP-POS-GUEST-05', 'OP-POS-ACTIVITY-01', 'OP-POS-ACTIVITY-02',
        'OP-POS-ACTIVITY-03', 'OP-POS-ACTIVITY-04', 'OP-POS-HOUSEKEEPING-01', 'OP-POS-HOUSEKEEPING-02',
        'OP-POS-HOUSEKEEPING-03', 'OP-POS-PHOTO-01', 'OP-POS-PHOTO-02', 'OP-POS-PHOTO-03'
      );
END
$$;
