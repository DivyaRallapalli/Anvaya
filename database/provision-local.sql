-- Run as the original local PostgreSQL bootstrap administrator. No domain data is modified.
\set ON_ERROR_STOP on
\getenv migration_user ANVAYA_MIGRATION_USER
\getenv migration_password ANVAYA_MIGRATION_PASSWORD
\getenv runtime_user ANVAYA_RUNTIME_USER
\getenv runtime_password ANVAYA_RUNTIME_PASSWORD

BEGIN;
SELECT :'migration_user' <> :'runtime_user'
    AND :'migration_user' NOT IN (current_user, 'anvaya_application')
    AND :'runtime_user' NOT IN (current_user, 'anvaya_application')
    AND length(:'migration_password') > 0 AND length(:'runtime_password') > 0 AS valid_roles \gset
\if :valid_roles
\else
    \echo Separate migration and runtime logins and nonempty passwords are required.
    SELECT 1/0;
\endif

SELECT 'CREATE ROLE anvaya_application NOLOGIN' WHERE NOT EXISTS
    (SELECT FROM pg_roles WHERE rolname = 'anvaya_application') \gexec
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'migration_user', :'migration_password')
    WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'migration_user') \gexec
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'runtime_user', :'runtime_password')
    WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'runtime_user') \gexec

-- Refuse reuse of an existing privileged role. Fresh roles have PostgreSQL's safe defaults.
SELECT count(*) = 3 AS safe_roles FROM pg_roles
WHERE rolname IN (:'migration_user', :'runtime_user', 'anvaya_application')
    AND NOT (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls)
    AND (rolcanlogin = (rolname <> 'anvaya_application')) \gset
\if :safe_roles
\else
    \echo Existing roles have incompatible privileges.
    SELECT 1/0;
\endif

GRANT anvaya_application TO :"runtime_user";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SELECT format('REVOKE TEMPORARY ON DATABASE %I FROM PUBLIC', current_database()) \gexec
ALTER SCHEMA public OWNER TO :"migration_user";
-- IMP-001 applied no domain changesets. Transfer its two metadata tables when present.
ALTER TABLE IF EXISTS public.databasechangelog OWNER TO :"migration_user";
ALTER TABLE IF EXISTS public.databasechangeloglock OWNER TO :"migration_user";
COMMIT;
