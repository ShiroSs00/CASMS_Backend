SET LOCAL search_path = casms_core, pg_catalog;

-- H03-ASSET: Durable content-addressed PostgreSQL BYTEA storage for verified GLB 2.0 ship model binaries.
-- Chosen for zero external infrastructure dependency, atomic transaction parity with ship_model_version,
-- restart durability, and SHA-256 deduplication.

CREATE TABLE ship_model_asset_blob (
    sha256 varchar(64) PRIMARY KEY CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    mime_type varchar(100) NOT NULL CHECK (mime_type = 'model/gltf-binary'),
    byte_length bigint NOT NULL CHECK (byte_length > 0 AND byte_length = octet_length(content)),
    content bytea NOT NULL,
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ship_model_version_asset (
    model_version_id uuid PRIMARY KEY REFERENCES ship_model_version(id),
    asset_reference varchar(200) NOT NULL CHECK (btrim(asset_reference) <> ''),
    asset_sha256 varchar(64) NOT NULL REFERENCES ship_model_asset_blob(sha256),
    scene_node_count integer NOT NULL CHECK (scene_node_count > 0),
    verified_by uuid NOT NULL REFERENCES app_user(id),
    verified_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ship_model_version_asset_by_sha ON ship_model_version_asset(asset_sha256);

CREATE FUNCTION guard_immutable_model_asset() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    RAISE EXCEPTION 'Verified ship model binary assets are immutable' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER ship_model_asset_blob_immutable BEFORE UPDATE OR DELETE ON ship_model_asset_blob
    FOR EACH ROW EXECUTE FUNCTION guard_immutable_model_asset();
CREATE TRIGGER ship_model_version_asset_immutable BEFORE UPDATE OR DELETE ON ship_model_version_asset
    FOR EACH ROW EXECUTE FUNCTION guard_immutable_model_asset();

GRANT SELECT, INSERT ON ship_model_asset_blob, ship_model_version_asset TO casms_be01a_runtime;
