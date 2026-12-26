\set ON_ERROR_STOP on
\set VERBOSITY terse

-- Read sensitive values from the launcher's process environment.
\getenv target_database RAG_TARGET_DATABASE
\getenv runtime_password RAG_RUNTIME_PASSWORD
\getenv migrator_password RAG_MIGRATOR_PASSWORD

-- Validate connection target and required inputs.
SELECT current_database() = :'target_database' AS target_matches \gset
\if :target_matches
\else
    \echo ERROR: Connected database does not match requested target.
    \quit 3
\endif

-- Ownership transfer and role administration require a superuser here.
SELECT rolsuper
FROM pg_roles
WHERE rolname = current_user
\gset

\if :rolsuper
\else
    \echo ERROR: Run provisioning using a PostgreSQL superuser account.
    \quit 3
\endif

SELECT
    length(:'runtime_password') > 0
    AND length(:'migrator_password') > 0 AS passwords_present
\gset

\if :passwords_present
\else
    \echo ERROR: Required role credentials are missing.
    \quit 3
\endif

-- Preflight: require pgvector and the complete existing V1 schema.
SELECT EXISTS (
    SELECT 1
    FROM pg_catalog.pg_extension AS extension
    JOIN pg_catalog.pg_namespace AS namespace
        ON namespace.oid = extension.extnamespace
    WHERE extension.extname = 'vector'
      AND namespace.nspname = 'public'
) AS vector_ready \gset

\if :vector_ready
\else
    \echo ERROR: pgvector must be installed administratively first.
    \quit 3
\endif

SELECT
    to_regclass('public.user_accounts') IS NOT NULL
    AND to_regclass('public.knowledge_documents') IS NOT NULL
    AND to_regclass('public.document_chunks') IS NOT NULL
    AND to_regclass('public.refresh_token_sessions') IS NOT NULL
    AND to_regclass('public.user_accounts_id_seq') IS NOT NULL
    AND to_regclass('public.knowledge_documents_id_seq') IS NOT NULL
    AND to_regclass('public.document_chunks_id_seq') IS NOT NULL
    AND to_regclass('public.refresh_token_sessions_id_seq') IS NOT NULL
    AS legacy_schema_ready \gset

\if :legacy_schema_ready
\else
    \echo ERROR: Expected V1 application objects are missing.
    \quit 3
\endif

-- Require a genuine Flyway baseline. Never manufacture history.
SELECT to_regclass('public.flyway_schema_history') IS NOT NULL
    AS history_table_ready \gset

\if :history_table_ready
\else
    \echo ERROR: Flyway history is missing. Establish the V1 baseline first.
    \quit 3
\endif

SELECT EXISTS (
    SELECT 1
    FROM public.flyway_schema_history
    WHERE version = '1'
      AND type = 'BASELINE'
      AND success = TRUE
) AS genuine_baseline_ready \gset

\if :genuine_baseline_ready
\else
    \echo ERROR: A successful V1 BASELINE record is required.
    \quit 3
\endif

-- The legacy transition accepts only the single successful V1 BASELINE row.
-- Unexpected, failed, or later history entries require manual investigation.
SELECT
    (SELECT COUNT(*) FROM public.flyway_schema_history) = 1
    AND EXISTS (
        SELECT 1
        FROM public.flyway_schema_history
        WHERE version = '1'
          AND type = 'BASELINE'
          AND success = TRUE
    ) AS pristine_baseline_history_ready \gset

\if :pristine_baseline_history_ready
\else
    \echo ERROR: Flyway history must contain only the successful V1 BASELINE record.
    \quit 3
\endif
-- This procedure is specifically for a completely untouched pre-V2 schema.
-- Reject partial objects as well as a pre-existing V2 Flyway history entry.
SELECT
    to_regclass('public.embedding_profiles') IS NULL
    AND to_regclass('public.embedding_profiles_id_seq') IS NULL
    AND NOT EXISTS (
        SELECT 1
        FROM pg_attribute
        WHERE attrelid = 'public.document_chunks'::regclass
          AND attnum > 0
          AND NOT attisdropped
          AND attname IN ('embedding', 'embedding_profile_id')
    )
    AND NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conrelid = 'public.document_chunks'::regclass
          AND conname IN (
              'fk_document_chunks_embedding_profile',
              'chk_document_chunks_embedding_profile_pair'
          )
    )
    AND NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conrelid = to_regclass('public.embedding_profiles')
          AND conname = 'chk_embedding_profiles_dimensions'
    )
    AND to_regclass('public.idx_document_chunks_embedding_profile_id') IS NULL
    AND to_regclass('public.idx_document_chunks_embedding_hnsw') IS NULL
    AND NOT EXISTS (
        SELECT 1
        FROM public.flyway_schema_history
        WHERE version = '2'
    ) AS pre_v2_schema_ready \gset

\if :pre_v2_schema_ready
\else
    \echo ERROR: V2 objects already exist. Refusing pre-V2 provisioning.
    \quit 3
\endif

-- Refuse to alter or reset credentials for pre-existing application roles.
SELECT NOT EXISTS (
    SELECT 1
    FROM pg_roles
    WHERE rolname IN ('rag_migrator', 'rag_runtime')
) AS application_roles_absent \gset

\if :application_roles_absent
\else
    \echo ERROR: An application role already exists. Review credentials and permissions manually.
    \quit 3
\endif

-- Check existing role memberships before changing anything.
SELECT NOT EXISTS (
    SELECT 1
    FROM pg_auth_members m
    JOIN pg_roles granted_role ON granted_role.oid = m.roleid
    JOIN pg_roles member_role ON member_role.oid = m.member
    WHERE granted_role.rolname IN ('rag_migrator', 'rag_runtime')
       OR member_role.rolname IN ('rag_migrator', 'rag_runtime')
) AS no_role_memberships \gset

\if :no_role_memberships
\else
    \echo ERROR: Application roles have unexpected memberships. Review manually.
    \quit 3
\endif

-- All changes below are transactional.
BEGIN;

-- Create restricted application logins.
-- The preflight above guarantees neither role already exists.
CREATE ROLE rag_migrator
    LOGIN PASSWORD :'migrator_password'
    NOSUPERUSER NOCREATEDB NOCREATEROLE
    NOREPLICATION NOBYPASSRLS NOINHERIT;

CREATE ROLE rag_runtime
    LOGIN PASSWORD :'runtime_password'
    NOSUPERUSER NOCREATEDB NOCREATEROLE
    NOREPLICATION NOBYPASSRLS NOINHERIT;

-- Restrict database and schema privileges.
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE CREATE ON SCHEMA public FROM rag_runtime;
REVOKE TEMPORARY ON DATABASE :"target_database" FROM PUBLIC;
REVOKE TEMPORARY ON DATABASE :"target_database" FROM rag_runtime;

GRANT CONNECT ON DATABASE :"target_database"
    TO rag_migrator, rag_runtime;

GRANT USAGE, CREATE ON SCHEMA public TO rag_migrator;
GRANT USAGE ON SCHEMA public TO rag_runtime;

-- Transfer existing application table ownership.
ALTER TABLE public.user_accounts OWNER TO rag_migrator;
ALTER TABLE public.knowledge_documents OWNER TO rag_migrator;
ALTER TABLE public.document_chunks OWNER TO rag_migrator;
ALTER TABLE public.refresh_token_sessions OWNER TO rag_migrator;
ALTER TABLE public.flyway_schema_history OWNER TO rag_migrator;

-- Transfer existing identity sequence ownership.
ALTER SEQUENCE public.user_accounts_id_seq OWNER TO rag_migrator;
ALTER SEQUENCE public.knowledge_documents_id_seq OWNER TO rag_migrator;
ALTER SEQUENCE public.document_chunks_id_seq OWNER TO rag_migrator;
ALTER SEQUENCE public.refresh_token_sessions_id_seq OWNER TO rag_migrator;

-- Explicit runtime application permissions.
GRANT SELECT, INSERT, UPDATE, DELETE
ON TABLE
    public.user_accounts,
    public.knowledge_documents,
    public.document_chunks,
    public.refresh_token_sessions
TO rag_runtime;

GRANT USAGE, SELECT
ON SEQUENCE
    public.user_accounts_id_seq,
    public.knowledge_documents_id_seq,
    public.document_chunks_id_seq,
    public.refresh_token_sessions_id_seq
TO rag_runtime;

-- Protect Flyway metadata.
REVOKE ALL PRIVILEGES
ON TABLE public.flyway_schema_history
FROM PUBLIC, rag_runtime;



-- Verify both application roles have restricted cluster-level attributes.
SELECT
    BOOL_AND(
        rolcanlogin
        AND NOT rolsuper
        AND NOT rolcreatedb
        AND NOT rolcreaterole
        AND NOT rolreplication
        AND NOT rolbypassrls
        AND NOT rolinherit
    ) AS roles_restricted
FROM pg_roles
WHERE rolname IN ('rag_migrator', 'rag_runtime')
\gset

\if :roles_restricted
\else
    \echo ERROR: Application roles have unexpected attributes.
    ROLLBACK;
    \quit 3
\endif

-- Verify ownership of all existing tables and sequences.
SELECT
    (
        SELECT COUNT(*) = 5
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_roles r ON r.oid = c.relowner
        WHERE n.nspname = 'public'
          AND c.relkind IN ('r', 'p')
          AND c.relname IN (
              'user_accounts',
              'knowledge_documents',
              'document_chunks',
              'refresh_token_sessions',
              'flyway_schema_history'
          )
          AND r.rolname = 'rag_migrator'
    )
    AND
    (
        SELECT COUNT(*) = 4
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_roles r ON r.oid = c.relowner
        WHERE n.nspname = 'public'
          AND c.relkind = 'S'
          AND c.relname IN (
              'user_accounts_id_seq',
              'knowledge_documents_id_seq',
              'document_chunks_id_seq',
              'refresh_token_sessions_id_seq'
          )
          AND r.rolname = 'rag_migrator'
    ) AS ownership_verified
\gset

\if :ownership_verified
\else
    \echo ERROR: Ownership verification failed.
    ROLLBACK;
    \quit 3
\endif

-- Verify all runtime CRUD and sequence permissions, plus restrictions.
SELECT
    has_table_privilege('rag_runtime', 'public.user_accounts', 'SELECT')
    AND has_table_privilege('rag_runtime', 'public.user_accounts', 'INSERT')
    AND has_table_privilege('rag_runtime', 'public.user_accounts', 'UPDATE')
    AND has_table_privilege('rag_runtime', 'public.user_accounts', 'DELETE')

    AND has_table_privilege('rag_runtime', 'public.knowledge_documents', 'SELECT')
    AND has_table_privilege('rag_runtime', 'public.knowledge_documents', 'INSERT')
    AND has_table_privilege('rag_runtime', 'public.knowledge_documents', 'UPDATE')
    AND has_table_privilege('rag_runtime', 'public.knowledge_documents', 'DELETE')

    AND has_table_privilege('rag_runtime', 'public.document_chunks', 'SELECT')
    AND has_table_privilege('rag_runtime', 'public.document_chunks', 'INSERT')
    AND has_table_privilege('rag_runtime', 'public.document_chunks', 'UPDATE')
    AND has_table_privilege('rag_runtime', 'public.document_chunks', 'DELETE')

    AND has_table_privilege('rag_runtime', 'public.refresh_token_sessions', 'SELECT')
    AND has_table_privilege('rag_runtime', 'public.refresh_token_sessions', 'INSERT')
    AND has_table_privilege('rag_runtime', 'public.refresh_token_sessions', 'UPDATE')
    AND has_table_privilege('rag_runtime', 'public.refresh_token_sessions', 'DELETE')

    AND has_sequence_privilege('rag_runtime', 'public.user_accounts_id_seq', 'USAGE')
    AND has_sequence_privilege('rag_runtime', 'public.user_accounts_id_seq', 'SELECT')
    AND has_sequence_privilege('rag_runtime', 'public.knowledge_documents_id_seq', 'USAGE')
    AND has_sequence_privilege('rag_runtime', 'public.knowledge_documents_id_seq', 'SELECT')
    AND has_sequence_privilege('rag_runtime', 'public.document_chunks_id_seq', 'USAGE')
    AND has_sequence_privilege('rag_runtime', 'public.document_chunks_id_seq', 'SELECT')
    AND has_sequence_privilege('rag_runtime', 'public.refresh_token_sessions_id_seq', 'USAGE')
    AND has_sequence_privilege('rag_runtime', 'public.refresh_token_sessions_id_seq', 'SELECT')

    AND NOT has_table_privilege('rag_runtime', 'public.flyway_schema_history', 'SELECT')
    AND NOT has_table_privilege('rag_runtime', 'public.flyway_schema_history', 'INSERT')
    AND NOT has_table_privilege('rag_runtime', 'public.flyway_schema_history', 'UPDATE')
    AND NOT has_table_privilege('rag_runtime', 'public.flyway_schema_history', 'DELETE')
    AND NOT has_schema_privilege('rag_runtime', 'public', 'CREATE')
    AND NOT has_database_privilege('rag_runtime', current_database(), 'TEMP')
    AS runtime_privileges_verified
\gset

\if :runtime_privileges_verified
\else
    \echo ERROR: Runtime privilege verification failed.
    ROLLBACK;
    \quit 3
\endif

COMMIT;

\echo Database role provisioning and privilege verification completed successfully.