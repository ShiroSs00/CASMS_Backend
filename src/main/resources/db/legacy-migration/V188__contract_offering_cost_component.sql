ALTER TABLE public."SupplierContractOffering" ADD COLUMN cost_component varchar(20)
    CHECK (cost_component IN ('ALL_IN', 'DIRECT_NON_LABOR'));
