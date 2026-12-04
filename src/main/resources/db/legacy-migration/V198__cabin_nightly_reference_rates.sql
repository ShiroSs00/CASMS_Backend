CREATE TABLE public."CabinNightlyBaseRate" (
    cabin_type public."Cabin_cabin_type" PRIMARY KEY,
    amount_vnd numeric(19,0) NOT NULL CHECK (amount_vnd>0),
    source_note text NOT NULL CHECK (btrim(source_note)<>'')
);

INSERT INTO public."CabinNightlyBaseRate" (cabin_type,amount_vnd,source_note) VALUES
    ('INTERIOR',1500000,'Mức tham chiếu nội bộ CASMS theo phòng/đêm'),
    ('OCEAN_VIEW',2000000,'Mức tham chiếu nội bộ CASMS theo phòng/đêm'),
    ('BALCONY',3000000,'Mức tham chiếu nội bộ CASMS theo phòng/đêm'),
    ('SUITE',5000000,'Mức tham chiếu nội bộ CASMS theo phòng/đêm');
