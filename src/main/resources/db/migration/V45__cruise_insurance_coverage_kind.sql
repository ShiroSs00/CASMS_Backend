ALTER TABLE public."CruiseInsuranceSelection"
    ADD COLUMN coverage_kind varchar(20) NOT NULL DEFAULT 'BASELINE'
    CHECK (coverage_kind IN ('BASELINE','OPTIONAL_ADDON'));
ALTER TABLE public."CruisePassengerCoverage"
    ADD COLUMN premium_snapshot_vnd numeric(19,4) CHECK(premium_snapshot_vnd>=0);
