-- A configured or enabled POS device can belong to a ship before physical placement.
ALTER TABLE public."PosTerminal" ALTER COLUMN area_object_id DROP NOT NULL;
