DO $guard$
BEGIN
    IF current_database() !~ '^casms_be01a_[a-z0-9_]+$'
       OR current_setting('server_version_num')::integer / 10000 <> 17
       OR to_regclass('public."User"') IS NOT NULL
       OR to_regclass('public."Cruise"') IS NOT NULL
       OR to_regclass('public."Supplier"') IS NOT NULL THEN
        RAISE EXCEPTION 'BE01A requires a disposable isolated PostgreSQL 17 database';
    END IF;
END
$guard$;

CREATE SCHEMA casms_core;
SET LOCAL search_path = casms_core, pg_catalog;

CREATE TABLE app_user (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    username varchar(100) NOT NULL CHECK (username = btrim(username) AND username <> ''),
    password_hash varchar(255),
    role varchar(32) NOT NULL CHECK (role IN ('ADMIN', 'OPERATIONS_MANAGER',
        'SHIP_MANAGER', 'ACTIVITY_SERVICE_MANAGER', 'SUPPLIER', 'PASSENGER')),
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'ACTIVE', 'DISABLED')),
    auth_version bigint NOT NULL DEFAULT 0 CHECK (auth_version >= 0),
    CHECK (status <> 'ACTIVE' OR password_hash IS NOT NULL)
);
CREATE UNIQUE INDEX uq_app_user_username_folded ON app_user (lower(username));

CREATE TABLE supplier (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED'))
);

CREATE TABLE supplier_account (
    user_id uuid PRIMARY KEY REFERENCES app_user(id),
    supplier_id uuid NOT NULL REFERENCES supplier(id)
);
CREATE INDEX ix_supplier_account_supplier ON supplier_account(supplier_id);

CREATE TABLE user_invite (
    token_hash varchar(64) PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app_user(id),
    expires_at timestamptz NOT NULL
);
CREATE INDEX ix_user_invite_user ON user_invite(user_id);

-- Broad serialization is limited to infrequent identity administration in this slice.
-- Updating a singleton creates a write conflict even under snapshot isolation.
CREATE TABLE identity_write_lock (id integer PRIMARY KEY CHECK (id = 1), revision bigint NOT NULL);
INSERT INTO identity_write_lock VALUES (1, 0);

CREATE FUNCTION serialize_identity_writes() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
BEGIN
    UPDATE casms_core.identity_write_lock SET revision = revision + 1 WHERE id = 1;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Missing IAM serialization state';
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER serialize_user_write BEFORE INSERT OR UPDATE OR DELETE ON app_user
    FOR EACH STATEMENT EXECUTE FUNCTION serialize_identity_writes();
CREATE TRIGGER serialize_supplier_write BEFORE INSERT OR UPDATE OR DELETE ON supplier
    FOR EACH STATEMENT EXECUTE FUNCTION serialize_identity_writes();
CREATE TRIGGER serialize_binding_write BEFORE INSERT OR UPDATE OR DELETE ON supplier_account
    FOR EACH STATEMENT EXECUTE FUNCTION serialize_identity_writes();

CREATE FUNCTION bump_account_version() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF (NEW.role, NEW.status, NEW.password_hash) IS DISTINCT FROM
       (OLD.role, OLD.status, OLD.password_hash) THEN
        NEW.auth_version := OLD.auth_version + 1;
    ELSE
        NEW.auth_version := greatest(OLD.auth_version, NEW.auth_version);
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER bump_account_version BEFORE UPDATE ON app_user
    FOR EACH ROW EXECUTE FUNCTION bump_account_version();

CREATE FUNCTION invalidate_binding_sessions() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        UPDATE casms_core.app_user SET auth_version = auth_version + 1 WHERE id = OLD.user_id;
    END IF;
    IF TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND NEW.user_id <> OLD.user_id) THEN
        UPDATE casms_core.app_user SET auth_version = auth_version + 1 WHERE id = NEW.user_id;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER invalidate_binding_sessions AFTER INSERT OR UPDATE OR DELETE ON supplier_account
    FOR EACH ROW EXECUTE FUNCTION invalidate_binding_sessions();

CREATE FUNCTION invalidate_supplier_sessions() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    UPDATE casms_core.app_user u SET auth_version = auth_version + 1
    FROM casms_core.supplier_account a WHERE a.supplier_id = NEW.id AND a.user_id = u.id;
    RETURN NULL;
END;
$$;
CREATE TRIGGER invalidate_supplier_sessions AFTER UPDATE OF status ON supplier
    FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION invalidate_supplier_sessions();

CREATE FUNCTION check_supplier_account_lifecycle() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM casms_core.app_user u
        LEFT JOIN casms_core.supplier_account a ON a.user_id = u.id
        LEFT JOIN casms_core.supplier s ON s.id = a.supplier_id
        WHERE (a.user_id IS NOT NULL AND u.role <> 'SUPPLIER')
           OR (u.role = 'SUPPLIER' AND u.status = 'ACTIVE'
               AND s.status IS DISTINCT FROM 'ACTIVE')
    ) THEN
        RAISE EXCEPTION 'Invalid supplier account lifecycle' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER check_account_lifecycle AFTER INSERT OR UPDATE OR DELETE ON app_user
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_supplier_account_lifecycle();
CREATE CONSTRAINT TRIGGER check_binding_lifecycle AFTER INSERT OR UPDATE OR DELETE ON supplier_account
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_supplier_account_lifecycle();
CREATE CONSTRAINT TRIGGER check_supplier_lifecycle AFTER UPDATE OR DELETE ON supplier
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_supplier_account_lifecycle();

REVOKE ALL ON FUNCTION serialize_identity_writes() FROM PUBLIC;


GRANT USAGE ON SCHEMA casms_core TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE
    ON app_user, supplier, supplier_account, user_invite TO casms_be01a_runtime;
GRANT SELECT ON public.flyway_schema_history TO casms_be01a_runtime;
