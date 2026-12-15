SET LOCAL search_path = casms_core, pg_catalog;

-- BE03: Composite reference key on pos_placement so downstream usage/consumption phases (BE06)
-- can reference (pos_placement_id, device_id, ship_id) immutably without cross-device or cross-ship drift.
ALTER TABLE pos_placement
    ADD CONSTRAINT pos_placement_ref_key UNIQUE (id, device_id, ship_id);

CREATE INDEX pos_placement_as_of_idx ON pos_placement (device_id, placed_at, released_at);
