#!/bin/sh
set -eu

# ==============================================================================
# CASMS Clean Core — Safe PostgreSQL 17 Database & Role Initializer (DEPLOY-01C)
# - Validates COREIAM_DATABASE_NAME strictly against ^casms_be01a_[a-z0-9_]{1,48}$
# - Passes identifiers and special-character passwords safely via psql variables
#   over stdin (never raw SQL string interpolation).
# - NEVER prints or echoes password values (set_config wrapped in boolean check
#   and psql quiet mode; zero secret exposure in docker logs).
# ==============================================================================

DB_NAME="${COREIAM_DATABASE_NAME:-casms_be01a_prod}"
DDL_PASS="${COREIAM_DDL_PASSWORD:?COREIAM_DDL_PASSWORD is required}"
RUNTIME_PASS="${COREIAM_RUNTIME_PASSWORD:?COREIAM_RUNTIME_PASSWORD is required}"

if ! printf '%s' "$DB_NAME" | grep -Eq '^casms_be01a_[a-z0-9_]{1,48}$'; then
  echo "ERROR: COREIAM_DATABASE_NAME must match ^casms_be01a_[a-z0-9_]{1,48}$ (got: $DB_NAME)" >&2
  exit 1
fi

psql -q -v ON_ERROR_STOP=1 \
  --username "$POSTGRES_USER" \
  --dbname postgres \
  -v ddl_pass="$DDL_PASS" \
  -v runtime_pass="$RUNTIME_PASS" >/dev/null <<'SQL'
SELECT (set_config('casms.ddl_pass', :'ddl_pass', false) IS NOT NULL) AS ddl_configured;
SELECT (set_config('casms.runtime_pass', :'runtime_pass', false) IS NOT NULL) AS runtime_configured;

DO $$
DECLARE
  v_ddl_pass text := current_setting('casms.ddl_pass');
  v_runtime_pass text := current_setting('casms.runtime_pass');
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'casms_be01a_ddl') THEN
    EXECUTE format('CREATE ROLE casms_be01a_ddl LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', v_ddl_pass);
  ELSE
    EXECUTE format('ALTER ROLE casms_be01a_ddl WITH LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', v_ddl_pass);
  END IF;

  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'casms_be01a_runtime') THEN
    EXECUTE format('CREATE ROLE casms_be01a_runtime LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', v_runtime_pass);
  ELSE
    EXECUTE format('ALTER ROLE casms_be01a_runtime WITH LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', v_runtime_pass);
  END IF;
END $$;
SQL

EXISTS="$(psql -q -v ON_ERROR_STOP=1 -tA --username "$POSTGRES_USER" --dbname postgres -v db_name="$DB_NAME" <<'SQL'
SELECT 1 FROM pg_database WHERE datname = :'db_name';
SQL
)"

if [ "$EXISTS" != "1" ]; then
  psql -q -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres -v db_name="$DB_NAME" >/dev/null <<'SQL'
CREATE DATABASE :"db_name" OWNER casms_be01a_ddl;
SQL
fi

psql -q -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$DB_NAME" -v db_name="$DB_NAME" >/dev/null <<'SQL'
CREATE EXTENSION IF NOT EXISTS pgcrypto;
ALTER DATABASE :"db_name" OWNER TO casms_be01a_ddl;
REVOKE ALL ON DATABASE :"db_name" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db_name" TO casms_be01a_ddl, casms_be01a_runtime;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE CREATE ON SCHEMA public FROM casms_be01a_runtime;
GRANT USAGE, CREATE ON SCHEMA public TO casms_be01a_ddl;
GRANT USAGE ON SCHEMA public TO casms_be01a_runtime;
SQL

echo "Initialized dedicated Clean Core PostgreSQL 17 database: ${DB_NAME}"
