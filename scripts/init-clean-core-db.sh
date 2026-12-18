#!/bin/sh
set -eu

DB_NAME="${COREIAM_DATABASE_NAME:-casms_be01a_prod}"
DDL_PASS="${COREIAM_DDL_PASSWORD:?COREIAM_DDL_PASSWORD is required}"
RUNTIME_PASS="${COREIAM_RUNTIME_PASSWORD:?COREIAM_RUNTIME_PASSWORD is required}"

case "$DB_NAME" in
  casms_be01a_*) ;;
  *) echo "ERROR: COREIAM_DATABASE_NAME must start with casms_be01a_ (got: $DB_NAME)" >&2; exit 1 ;;
esac

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<SQL
DO \$\$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'casms_be01a_ddl') THEN
    EXECUTE format('CREATE ROLE casms_be01a_ddl LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', '$DDL_PASS');
  ELSE
    EXECUTE format('ALTER ROLE casms_be01a_ddl WITH LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', '$DDL_PASS');
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'casms_be01a_runtime') THEN
    EXECUTE format('CREATE ROLE casms_be01a_runtime LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', '$RUNTIME_PASS');
  ELSE
    EXECUTE format('ALTER ROLE casms_be01a_runtime WITH LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE', '$RUNTIME_PASS');
  END IF;
END \$\$;
SQL

EXISTS="$(psql -tAc "SELECT 1 FROM pg_database WHERE datname = '${DB_NAME}'" --username "$POSTGRES_USER" --dbname postgres)"
if [ "$EXISTS" != "1" ]; then
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres -c "CREATE DATABASE ${DB_NAME} OWNER casms_be01a_ddl;"
fi

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$DB_NAME" <<SQL
CREATE EXTENSION IF NOT EXISTS pgcrypto;
REVOKE ALL ON DATABASE ${DB_NAME} FROM PUBLIC;
GRANT CONNECT ON DATABASE ${DB_NAME} TO casms_be01a_ddl, casms_be01a_runtime;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO casms_be01a_ddl;
GRANT USAGE ON SCHEMA public TO casms_be01a_runtime;
SQL

echo "Initialized dedicated Clean Core PostgreSQL 17 database: ${DB_NAME}"
