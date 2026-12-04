CREATE TABLE public."CruiseRoomPriceProposal" (
    cruise_id uuid NOT NULL REFERENCES public."Cruise"(cruise_id),
    cabin_type public."Cabin_cabin_type" NOT NULL,
    ship_id uuid NOT NULL REFERENCES public."Ship"(ship_id),
    nights integer NOT NULL CHECK (nights>0),
    nightly_reference_vnd numeric(19,0) NOT NULL CHECK (nightly_reference_vnd>0),
    proposed_vnd numeric(19,0) NOT NULL CHECK (proposed_vnd>0),
    reason text,
    revision bigint NOT NULL DEFAULT 1 CHECK (revision>0),
    changed_by uuid NOT NULL REFERENCES public."User"(user_id),
    PRIMARY KEY (cruise_id,cabin_type),
    CHECK (proposed_vnd=nightly_reference_vnd*nights OR nullif(btrim(reason),'') IS NOT NULL)
);
