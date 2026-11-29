#!/bin/sh
# Run against the dedicated production PostgreSQL cluster using the admin PG* environment.
set -eu

provision_login() {
    role=$1
    database=$2
    owns_database=$3
    # Pass secrets through the environment, never in command arguments.
    ROLE_PASSWORD=$4 psql -X -w -v ON_ERROR_STOP=1 -v role="$role" \
        -v database="$database" -v owns_database="$owns_database" <<'SQL'
\getenv password ROLE_PASSWORD
SELECT pg_advisory_lock(hashtextextended('constitution-atlas/bootstrap', 0));
SELECT format('CREATE ROLE %I LOGIN NOINHERIT PASSWORD %L', :'role', :'password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'role')
\gexec
\unset password

-- Existing credentials must be rotated explicitly. Refuse unexpected privileges.
SELECT rolcanlogin AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
       AND NOT EXISTS (SELECT FROM pg_auth_members WHERE member = pg_roles.oid) AS safe_login
FROM pg_roles WHERE rolname = :'role'
\gset
\if :safe_login
\else
DO $$ BEGIN RAISE EXCEPTION 'Unexpected attributes or memberships for service login'; END $$;
\endif

\if :owns_database
SELECT format('CREATE DATABASE %I OWNER %I', :'database', :'role')
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = :'database')
\gexec
SELECT pg_get_userbyid(datdba) = :'role' AS correct_owner
FROM pg_database WHERE datname = :'database'
\gset
\if :correct_owner
REVOKE ALL ON DATABASE :"database" FROM PUBLIC;
\else
DO $$ BEGIN RAISE EXCEPTION 'Service database has an unexpected owner'; END $$;
\endif
\else
-- Flyway grants audit_runtime only schema usage and SELECT/INSERT on audit_events.
GRANT CONNECT ON DATABASE :"database" TO :"role";
\endif
SQL

    # Detect drift without silently changing the password on an existing login.
    PGPASSWORD=$4 psql -X -w -v ON_ERROR_STOP=1 -U "$role" -d "$database" -qc 'SELECT 1' >/dev/null
}

# The cluster is dedicated to the application. Only administrators need the maintenance DBs.
psql -X -w -v ON_ERROR_STOP=1 -c 'REVOKE ALL ON DATABASE postgres, template1 FROM PUBLIC'

provision_login catalog_owner catalog_db true "${CATALOG_DB_PASSWORD:?required}"
provision_login content_owner content_db true "${CONTENT_DB_PASSWORD:?required}"
provision_login amendment_owner amendment_db true "${AMENDMENT_DB_PASSWORD:?required}"
provision_login identity_owner identity_db true "${IDENTITY_DB_PASSWORD:?required}"
provision_login editor_owner editor_db true "${EDITOR_DB_PASSWORD:?required}"
provision_login ingestion_owner ingestion_db true "${INGESTION_DB_PASSWORD:?required}"
provision_login search_owner search_db true "${SEARCH_DB_PASSWORD:?required}"
provision_login document_owner document_db true "${DOCUMENT_DB_PASSWORD:?required}"
provision_login audit_owner audit_db true "${AUDIT_DB_PASSWORD:?required}"
provision_login audit_runtime audit_db false "${AUDIT_RUNTIME_PASSWORD:?required}"
