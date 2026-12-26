\set ON_ERROR_STOP on
\set VERBOSITY terse

-- Fresh-install-only role provisioning.
-- Run as a PostgreSQL superuser against the intended dedicated application database.
-- The guard checks for known application tables, sequences, and Flyway history;
-- it does not establish that every schema or database object is absent.
-- Required environment variables:
--   RAG_TARGET_DATABASE
--   RAG_RUNTIME_PASSWORD
--   RAG_MIGRATOR_PASSWORD
--
-- This script deliberately does not run Flyway migrations.
-- pgvector must be installed by the database administrator beforehand.

\getenv target_database RAG_TARGET_DATABASE
\getenv runtime_password RAG_RUNTIME_PASSWORD
\getenv migrator_password RAG_MIGRATOR_PASSWORD

-- Validate the target database and required credentials before starting.
SELECT current_database() = :'target_database' AS target_database_matches
\gset

\if :target_database_matches
\else
    \echo 'ERROR: Connected database does not match RAG_TARGET_DATABASE.'
    \quit 3
\endif

SELECT length(:'runtime_password') > 0 AS runtime_password_present
\gset

\if :runtime_password_present
\else
    \echo 'ERROR: RAG_RUNTIME_PASSWORD must not be empty.'
    \quit 3
\endif

SELECT length(:'migrator_password') > 0 AS migrator_password_present
\gset

\if :migrator_password_present
\else
    \echo 'ERROR: RAG_MIGRATOR_PASSWORD must not be empty.'
    \quit 3
\endif

BEGIN;

DO $fresh_install_validation$
DECLARE
    current_role_is_superuser BOOLEAN;
BEGIN
    SELECT rolsuper
      INTO current_role_is_superuser
      FROM pg_catalog.pg_roles
     WHERE rolname = current_user;

    IF current_role_is_superuser IS DISTINCT FROM TRUE THEN
        RAISE EXCEPTION
            'Fresh role provisioning requires a PostgreSQL superuser.';
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_extension AS extension
          JOIN pg_catalog.pg_namespace AS namespace
            ON namespace.oid = extension.extnamespace
         WHERE extension.extname = 'vector'
           AND namespace.nspname = 'public'
    ) THEN
        RAISE EXCEPTION
            'The pgvector extension must be installed in the public schema before provisioning.';
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_namespace
         WHERE nspname = 'public'
    ) THEN
        RAISE EXCEPTION
            'The public schema does not exist.';
    END IF;

    IF EXISTS (
        SELECT 1
          FROM pg_catalog.pg_class AS relation
          JOIN pg_catalog.pg_namespace AS namespace
            ON namespace.oid = relation.relnamespace
         WHERE namespace.nspname = 'public'
           AND relation.relname = ANY (ARRAY[
               'user_accounts',
               'knowledge_documents',
               'document_chunks',
               'refresh_token_sessions',
               'embedding_profiles',
               'flyway_schema_history',
               'user_accounts_id_seq',
               'knowledge_documents_id_seq',
               'document_chunks_id_seq',
               'refresh_token_sessions_id_seq',
               'embedding_profiles_id_seq'
           ])
    ) THEN
        RAISE EXCEPTION
            'Known application tables, sequences, or Flyway history already exist. Use the appropriate existing-database procedure instead.';
    END IF;

    IF EXISTS (
        SELECT 1
          FROM pg_catalog.pg_roles
         WHERE rolname IN ('rag_migrator', 'rag_runtime')
    ) THEN
        RAISE EXCEPTION
            'rag_migrator or rag_runtime already exists. Refusing to modify existing roles.';
    END IF;
END
$fresh_install_validation$;

-- Create separate, restricted login roles.
CREATE ROLE rag_migrator
    LOGIN
    PASSWORD :'migrator_password'
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS
    NOINHERIT;

CREATE ROLE rag_runtime
    LOGIN
    PASSWORD :'runtime_password'
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS
    NOINHERIT;

-- Database-wide policy: remove default public-schema CREATE and TEMP access.
-- Other database users that require these permissions must receive explicit grants.
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE TEMPORARY ON DATABASE :"target_database" FROM PUBLIC;

GRANT CONNECT ON DATABASE :"target_database"
    TO rag_migrator, rag_runtime;

GRANT USAGE, CREATE ON SCHEMA public
    TO rag_migrator;

GRANT USAGE ON SCHEMA public
    TO rag_runtime;

-- Verify role attributes and the intended separation of privileges.
DO $fresh_install_verification$
DECLARE
    migrator_is_restricted BOOLEAN;
    runtime_is_restricted BOOLEAN;
BEGIN
    SELECT
        NOT rolsuper
        AND NOT rolcreatedb
        AND NOT rolcreaterole
        AND NOT rolreplication
        AND NOT rolbypassrls
        AND NOT rolinherit
      INTO migrator_is_restricted
      FROM pg_catalog.pg_roles
     WHERE rolname = 'rag_migrator';

    SELECT
        NOT rolsuper
        AND NOT rolcreatedb
        AND NOT rolcreaterole
        AND NOT rolreplication
        AND NOT rolbypassrls
        AND NOT rolinherit
      INTO runtime_is_restricted
      FROM pg_catalog.pg_roles
     WHERE rolname = 'rag_runtime';

    IF migrator_is_restricted IS DISTINCT FROM TRUE
       OR runtime_is_restricted IS DISTINCT FROM TRUE THEN
        RAISE EXCEPTION
            'Role restriction verification failed.';
    END IF;

    IF NOT has_database_privilege('rag_migrator', current_database(), 'CONNECT')
       OR NOT has_database_privilege('rag_runtime', current_database(), 'CONNECT') THEN
        RAISE EXCEPTION
            'Database CONNECT privilege verification failed.';
    END IF;

    IF NOT has_schema_privilege('rag_migrator', 'public', 'USAGE')
       OR NOT has_schema_privilege('rag_migrator', 'public', 'CREATE') THEN
        RAISE EXCEPTION
            'Migrator schema privileges are incomplete.';
    END IF;

    IF NOT has_schema_privilege('rag_runtime', 'public', 'USAGE')
       OR has_schema_privilege('rag_runtime', 'public', 'CREATE') THEN
        RAISE EXCEPTION
            'Runtime schema privileges do not match the least-privilege policy.';
    END IF;

    IF has_database_privilege('rag_runtime', current_database(), 'TEMP') THEN
        RAISE EXCEPTION
            'Runtime unexpectedly has database TEMP privilege.';
    END IF;
END
$fresh_install_verification$;

COMMIT;

\echo 'Fresh-install database roles created and verified.'
\echo 'Next: configure the application credentials and run Flyway as rag_migrator.'