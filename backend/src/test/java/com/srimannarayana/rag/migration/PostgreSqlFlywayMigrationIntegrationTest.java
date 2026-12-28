
package com.srimannarayana.rag.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class PostgreSqlFlywayMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(
                    DockerImageName.parse("pgvector/pgvector:pg16")
            );

    private static final String MIGRATOR_USERNAME = "rag_migrator";
    private static final String MIGRATOR_PASSWORD = "migration-test-only";
    private static final String RUNTIME_USERNAME = "rag_runtime";
    private static final String RUNTIME_PASSWORD = "runtime-test-only";

    @BeforeAll
    static void migrateDatabase() throws Exception {
        bootstrapRestrictedRoles();

        migrateAsMigrator("1");

        String legacyCsv = String.join(",",
                Collections.nCopies(64, "0.01"));

        // The administrator inserts the legacy fixture between V1 and V2.
        try (Connection connection = openConnection();
             PreparedStatement document = connection.prepareStatement("""
                     INSERT INTO public.knowledge_documents
                         (id, chunk_count, content_type, created_at, title, uploaded_by)
                     VALUES (900001, 1, 'text/plain', CURRENT_TIMESTAMP,
                             'Legacy migration test', 'alice')
                     """);
             PreparedStatement chunk = connection.prepareStatement("""
                     INSERT INTO public.document_chunks
                         (id, chunk_index, content, embedding_csv, document_id)
                     VALUES (900001, 0, 'Legacy content', ?, 900001)
                     """)) {
            document.executeUpdate();
            chunk.setString(1, legacyCsv);
            chunk.executeUpdate();
        }

        migrateAsMigrator(null);
    }

    private static void bootstrapRestrictedRoles() throws Exception {
        String databaseName = POSTGRES.getDatabaseName().replace("\"", "\"\"");

        try (Connection connection = openConnection();
             Statement statement = connection.createStatement()) {

            // The extension is administrator-owned; V2 can then use it without
            // granting extension-installation privileges to the migrator.
            statement.execute("CREATE EXTENSION IF NOT EXISTS vector");

            statement.execute("""
                    CREATE ROLE rag_migrator LOGIN PASSWORD 'migration-test-only'
                    NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
                    """);

            statement.execute("""
                    CREATE ROLE rag_runtime LOGIN PASSWORD 'runtime-test-only'
                    NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
                    """);

            statement.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            statement.execute(
                    "GRANT CONNECT ON DATABASE \"" + databaseName
                            + "\" TO rag_migrator, rag_runtime");
            statement.execute(
                    "GRANT USAGE, CREATE ON SCHEMA public TO rag_migrator");
            statement.execute(
                    "GRANT USAGE ON SCHEMA public TO rag_runtime");
            statement.execute(
                    "REVOKE TEMPORARY ON DATABASE \"" + databaseName
                            + "\" FROM PUBLIC");
        }
    }

    private static void migrateAsMigrator(String targetVersion) {
        var configuration = Flyway.configure()
                .dataSource(
                        POSTGRES.getJdbcUrl(),
                        MIGRATOR_USERNAME,
                        MIGRATOR_PASSWORD
                )
                .locations("classpath:db/migration")
                .defaultSchema("public")
                .schemas("public");

        if (targetVersion != null) {
            configuration.target(targetVersion);
        }

        configuration.load().migrate();
    }

    @Test
    void appliesInitialMigrationAndCreatesAllApplicationTables()
            throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT COUNT(*)
                     FROM information_schema.tables
                     WHERE table_schema = 'public'
                       AND table_name IN (
                           'user_accounts',
                           'knowledge_documents',
                           'document_chunks',
                           'refresh_token_sessions'
                       )
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals(4, result.getInt(1));
        }
    }

    @Test
    void recordsSuccessfulVersionOneMigration()
            throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT COUNT(*)
                     FROM public.flyway_schema_history
                     WHERE version = '1'
                       AND success = TRUE
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals(1, result.getInt(1));
        }
    }

    @Test
    void preservesLegacyEmbeddingCsvColumnAsText()
            throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT data_type
                     FROM information_schema.columns
                     WHERE table_schema = 'public'
                       AND table_name = 'document_chunks'
                       AND column_name = 'embedding_csv'
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals("text", result.getString(1));
        }
    }

    @Test
    void installsPgVectorExtension()
            throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT EXISTS (
                         SELECT 1
                         FROM pg_extension
                         WHERE extname = 'vector'
                     )
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertTrue(result.getBoolean(1));
        }
    }

    @Test
    void registersPostgreSqlVectorDataType()
            throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT EXISTS (
                         SELECT 1
                         FROM pg_type
                         WHERE typname = 'vector'
                     )
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertTrue(result.getBoolean(1));
        }
    }

    @Test
    void storesAndRetrievesVectorValues()
            throws Exception {

        try (Connection connection = openConnection();
             Statement statement = connection.createStatement()) {

            statement.execute("""
                    CREATE TEMP TABLE vector_probe (
                        embedding vector(3) NOT NULL
                    )
                    """);

            statement.execute("""
                    INSERT INTO vector_probe (embedding)
                    VALUES ('[1,0,0]')
                    """);

            try (ResultSet result = statement.executeQuery("""
                    SELECT embedding::text
                    FROM vector_probe
                    """)) {

                assertTrue(result.next());
                assertEquals("[1,0,0]", result.getString(1));
            }
        }
    }

    @Test
    void calculatesCosineDistanceBetweenVectors()
            throws Exception {

        try (Connection connection = openConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("""
                     SELECT '[1,0,0]'::vector
                            <=> '[0,1,0]'::vector
                     """)) {

            assertTrue(result.next());
            assertEquals(1.0, result.getDouble(1), 1.0e-9);
        }
    }

    @Test
    void createsAndUsesHnswCosineIndex()
            throws Exception {

        try (Connection connection = openConnection();
             Statement statement = connection.createStatement()) {

            statement.execute("""
                    CREATE TEMP TABLE hnsw_probe (
                        id BIGINT PRIMARY KEY,
                        embedding vector(3) NOT NULL
                    )
                    """);

            statement.execute("""
                    INSERT INTO hnsw_probe (id, embedding)
                    VALUES
                        (1, '[1,0,0]'),
                        (2, '[0,1,0]'),
                        (3, '[0,0,1]'),
                        (4, '[-1,0,0]')
                    """);

            statement.execute("""
                    CREATE INDEX hnsw_probe_embedding_idx
                    ON hnsw_probe
                    USING hnsw (embedding vector_cosine_ops)
                    """);

            statement.execute("SET enable_seqscan = OFF");

            try (ResultSet result = statement.executeQuery("""
                    EXPLAIN
                    SELECT id
                    FROM hnsw_probe
                    ORDER BY embedding <=> '[1,0,0]'::vector
                    LIMIT 1
                    """)) {

                StringBuilder plan = new StringBuilder();

                while (result.next()) {
                    plan.append(result.getString(1)).append('\n');
                }

                assertTrue(
                        plan.toString().toLowerCase()
                                .contains("hnsw_probe_embedding_idx"),
                        "Expected PostgreSQL to use the HNSW index. Actual plan: "
                                + plan
                );
            }

            try (ResultSet result = statement.executeQuery("""
                    SELECT id
                    FROM hnsw_probe
                    ORDER BY embedding <=> '[1,0,0]'::vector
                    LIMIT 1
                    """)) {

                assertTrue(result.next());
                assertEquals(1L, result.getLong(1));
            }
        }
    }

    @Test
    void isolatesUserChunksWhileIncludingSystemChunks()
            throws Exception {

        try (Connection connection = openConnection();
             Statement statement = connection.createStatement()) {

            statement.execute("""
                    CREATE TEMP TABLE knowledge_documents (
                        id BIGINT PRIMARY KEY,
                        uploaded_by VARCHAR(150) NOT NULL
                    )
                    """);

            statement.execute("""
                    CREATE TEMP TABLE document_chunks (
                        id BIGINT PRIMARY KEY,
                        document_id BIGINT NOT NULL,
                        content TEXT NOT NULL,
                        embedding vector(3) NOT NULL
                    )
                    """);

            statement.execute("""
                    INSERT INTO knowledge_documents (id, uploaded_by)
                    VALUES
                        (1, 'alice'),
                        (2, 'bob'),
                        (3, 'system')
                    """);

            statement.execute("""
                    INSERT INTO document_chunks
                        (id, document_id, content, embedding)
                    VALUES
                        (101, 1, 'alice-private', '[1,0,0]'),
                        (102, 2, 'bob-private', '[0,1,0]'),
                        (103, 3, 'system-public', '[0,0,1]')
                    """);

            try (PreparedStatement query = connection.prepareStatement("""
                    SELECT c.content
                    FROM document_chunks c
                    JOIN knowledge_documents d
                      ON d.id = c.document_id
                    WHERE d.uploaded_by = ?
                       OR d.uploaded_by = 'system'
                    ORDER BY c.id
                    """)) {

                query.setString(1, "alice");

                try (ResultSet result = query.executeQuery()) {
                    Set<String> retrievedContent = new HashSet<>();

                    while (result.next()) {
                        retrievedContent.add(result.getString(1));
                    }

                    assertEquals(
                            Set.of("alice-private", "system-public"),
                            retrievedContent
                    );

                    assertFalse(
                            retrievedContent.contains("bob-private"),
                            "A user's retrieval must not expose another user's chunks"
                    );
                }
            }
        }
    }

    @Test
    void recordsSuccessfulVersionTwoMigration() throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT COUNT(*)
                     FROM public.flyway_schema_history
                     WHERE version = '2' AND success = TRUE
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals(1, result.getInt(1));
        }
    }

    @Test
    void recordsSuccessfulVersionThreeMigrationAndSeedsOneActiveLocalProfile()
            throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT
                         (SELECT COUNT(*)
                          FROM public.flyway_schema_history
                          WHERE version = '3' AND success = TRUE),
                         COUNT(*),
                         COUNT(*) FILTER (WHERE active = TRUE),
                         COUNT(*) FILTER (
                             WHERE provider = 'local'
                               AND model = 'signed-feature-hash'
                               AND model_revision = 'v1'
                               AND dimensions = 768
                               AND document_task_type = 'LOCAL_FEATURE_HASH'
                               AND query_task_type = 'LOCAL_FEATURE_HASH'
                               AND normalization = 'L2'
                               AND active = TRUE
                         )
                     FROM public.embedding_profiles
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals(1, result.getInt(1),
                    "Flyway V3 must succeed exactly once");
            assertEquals(1, result.getInt(2),
                    "Exactly one embedding profile must exist");
            assertEquals(1, result.getInt(3),
                    "Exactly one profile must be active");
            assertEquals(1, result.getInt(4),
                    "The active profile must use the expected local feature-hashing configuration");
        }
    }

    @Test
    void createsEmbeddingProfileAndVectorColumns() throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT
                         (SELECT COUNT(*) FROM information_schema.tables
                          WHERE table_schema = 'public'
                            AND table_name = 'embedding_profiles'),
                         (SELECT COUNT(*) FROM information_schema.columns
                          WHERE table_schema = 'public'
                            AND table_name = 'document_chunks'
                            AND column_name IN ('embedding', 'embedding_profile_id')),
                         (SELECT udt_name FROM information_schema.columns
                          WHERE table_schema = 'public'
                            AND table_name = 'document_chunks'
                            AND column_name = 'embedding')
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals(1, result.getInt(1));
            assertEquals(2, result.getInt(2));
            assertEquals("vector", result.getString(3));
        }
    }

    @Test
    void preservesLegacyCsvDataDuringMigration() throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT embedding_csv, embedding IS NULL,
                            embedding_profile_id IS NULL
                     FROM public.document_chunks
                     WHERE id = 900001
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());

            String expectedCsv = String.join(",",
                    Collections.nCopies(64, "0.01"));

            assertEquals(expectedCsv, result.getString(1));
            assertTrue(result.getBoolean(2));
            assertTrue(result.getBoolean(3));
        }
    }

    @Test
    void stores768DimensionalVectorWithItsEmbeddingProfile() throws Exception {

        try (Connection connection = openConnection();
             Statement statement = connection.createStatement()) {

            connection.setAutoCommit(false);

            statement.execute("""
                    INSERT INTO public.embedding_profiles
                        (provider, model, dimensions, document_task_type,
                         query_task_type, normalization, active)
                    VALUES
                        ('google-genai', 'gemini-embedding-001', 768,
                         'RETRIEVAL_DOCUMENT', 'RETRIEVAL_QUERY',
                         'L2_NORMALIZED', FALSE)
                    """);

            statement.execute("""
                    UPDATE public.document_chunks
                    SET embedding = array_fill(0.01::real, ARRAY[768])::vector,
                        embedding_profile_id = (
                            SELECT id FROM public.embedding_profiles
                            WHERE model = 'gemini-embedding-001'
                        )
                    WHERE id = 900001
                    """);

            try (ResultSet result = statement.executeQuery("""
                    SELECT vector_dims(embedding), embedding_profile_id IS NOT NULL
                    FROM public.document_chunks
                    WHERE id = 900001
                    """)) {

                assertTrue(result.next());
                assertEquals(768, result.getInt(1));
                assertTrue(result.getBoolean(2));
            }

            connection.rollback();
        }
    }

    @Test
    void rejectsInvalidEmbeddingProfileDimensions() throws Exception {

        try (Connection connection = openConnection();
             Statement statement = connection.createStatement()) {

            SQLException exception = assertThrows(
                    SQLException.class,
                    () -> statement.execute("""
                            INSERT INTO public.embedding_profiles
                                (provider, model, dimensions, document_task_type,
                                 query_task_type, normalization)
                            VALUES
                                ('google-genai', 'invalid-model', 64,
                                 'RETRIEVAL_DOCUMENT', 'RETRIEVAL_QUERY',
                                 'L2_NORMALIZED')
                            """)
            );

            assertEquals("23514", exception.getSQLState(),
                    "The database must reject embedding profiles with unsupported dimensions.");
        }
    }

    @Test
    void rejectsVectorWithoutMatchingEmbeddingProfile() throws Exception {

        try (Connection connection = openConnection();
             Statement statement = connection.createStatement()) {

            connection.setAutoCommit(false);

            SQLException exception = assertThrows(
                    SQLException.class,
                    () -> statement.execute("""
                            UPDATE public.document_chunks
                            SET embedding = array_fill(0.01::real, ARRAY[768])::vector
                            WHERE id = 900001
                            """)
            );

            assertEquals("23514", exception.getSQLState(),
                    "A vector must not be stored without its embedding profile.");

            connection.rollback();
        }
    }

    @Test
    void createsPartialHnswIndexForNonNullEmbeddings() throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT indexdef
                     FROM pg_indexes
                     WHERE schemaname = 'public'
                       AND indexname = 'idx_document_chunks_embedding_hnsw'
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());

            String indexDefinition = result.getString(1).toLowerCase();

            assertTrue(indexDefinition.contains("using hnsw"));
            assertTrue(indexDefinition.contains("vector_cosine_ops"));
            assertTrue(indexDefinition.contains("embedding is not null"));
        }
    }

    @Test
    void enforcesSingleActiveEmbeddingProfileAtDatabaseLevel() throws Exception {

        try (Connection connection = openConnection()) {

            // Verify the V3 index is unique and applies only to active profiles.
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT
                        i.indisunique,
                        pg_get_expr(i.indpred, i.indrelid)
                    FROM pg_index i
                    JOIN pg_class index_class
                      ON index_class.oid = i.indexrelid
                    WHERE index_class.relname =
                          'uq_embedding_profiles_single_active'
                    """);
                 ResultSet result = statement.executeQuery()) {

                assertTrue(result.next(),
                        "V3 single-active-profile index must exist");
                assertTrue(result.getBoolean(1),
                        "Index must enforce uniqueness");

                String predicate = result.getString(2).toLowerCase();

                assertTrue(predicate.contains("active"),
                        "Index predicate must reference active");
                assertTrue(predicate.contains("true"),
                        "Index must apply only to active profiles");
            }

            // A second active profile must be rejected.
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.embedding_profiles (
                        provider,
                        model,
                        model_revision,
                        dimensions,
                        document_task_type,
                        query_task_type,
                        normalization,
                        active
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, TRUE)
                    """)) {

                statement.setString(1, "local");
                statement.setString(2, "second-active-profile");
                statement.setString(3, "v1");
                statement.setInt(4, 768);
                statement.setString(5, "LOCAL_FEATURE_HASH");
                statement.setString(6, "LOCAL_FEATURE_HASH");
                statement.setString(7, "L2");

                SQLException exception = assertThrows(
                        SQLException.class,
                        statement::executeUpdate
                );

                assertEquals("23505", exception.getSQLState(),
                        "A second active profile must be rejected as a unique violation");
            }

            // Multiple inactive profiles must be permitted.
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.embedding_profiles (
                        provider,
                        model,
                        model_revision,
                        dimensions,
                        document_task_type,
                        query_task_type,
                        normalization,
                        active
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, FALSE)
                    """)) {

                statement.setString(1, "local");
                statement.setString(2, "inactive-profile-one");
                statement.setString(3, "v1");
                statement.setInt(4, 768);
                statement.setString(5, "LOCAL_FEATURE_HASH");
                statement.setString(6, "LOCAL_FEATURE_HASH");
                statement.setString(7, "L2");

                assertEquals(1, statement.executeUpdate());

                statement.setString(2, "inactive-profile-two");

                assertEquals(1, statement.executeUpdate());
            }

            // Confirm the original active profile remains the only active one.
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT COUNT(*)
                    FROM public.embedding_profiles
                    WHERE active = TRUE
                      AND provider = 'local'
                      AND model = 'signed-feature-hash'
                    """);
                 ResultSet result = statement.executeQuery()) {

                assertTrue(result.next());
                assertEquals(1, result.getInt(1));
            }
        }
    }

    @Test
    void applicationTablesAndFlywayHistoryAreOwnedByMigrator() throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT
                         (SELECT pg_get_userbyid(relowner)
                          FROM pg_class WHERE oid = 'public.user_accounts'::regclass),
                         (SELECT pg_get_userbyid(relowner)
                          FROM pg_class WHERE oid = 'public.flyway_schema_history'::regclass)
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals(MIGRATOR_USERNAME, result.getString(1));
            assertEquals(MIGRATOR_USERNAME, result.getString(2));
        }
    }

    @Test
    void runtimeHasCrudAndSequencePrivilegesButNoAdministrativePrivileges()
            throws Exception {

        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT
                         (
                             SELECT bool_and(has_table_privilege('rag_runtime', table_name, 'SELECT'))
                             FROM (VALUES
                                 ('public.user_accounts'),
                                 ('public.knowledge_documents'),
                                 ('public.document_chunks'),
                                 ('public.refresh_token_sessions'),
                                 ('public.embedding_profiles')
                             ) AS application_tables(table_name)
                         ),
                         (
                             SELECT bool_and(has_table_privilege('rag_runtime', table_name, 'INSERT'))
                             FROM (VALUES
                                 ('public.user_accounts'),
                                 ('public.knowledge_documents'),
                                 ('public.document_chunks'),
                                 ('public.refresh_token_sessions'),
                                 ('public.embedding_profiles')
                             ) AS application_tables(table_name)
                         ),
                         (
                             SELECT bool_and(has_table_privilege('rag_runtime', table_name, 'UPDATE'))
                             FROM (VALUES
                                 ('public.user_accounts'),
                                 ('public.knowledge_documents'),
                                 ('public.document_chunks'),
                                 ('public.refresh_token_sessions'),
                                 ('public.embedding_profiles')
                             ) AS application_tables(table_name)
                         ),
                         (
                             SELECT bool_and(has_table_privilege('rag_runtime', table_name, 'DELETE'))
                             FROM (VALUES
                                 ('public.user_accounts'),
                                 ('public.knowledge_documents'),
                                 ('public.document_chunks'),
                                 ('public.refresh_token_sessions'),
                                 ('public.embedding_profiles')
                             ) AS application_tables(table_name)
                         ),
                         has_table_privilege('rag_runtime', 'public.user_accounts', 'TRUNCATE'),
                         has_schema_privilege('rag_runtime', 'public', 'CREATE'),
                         (
                             SELECT bool_and(has_sequence_privilege('rag_runtime', sequence_name, 'USAGE'))
                             FROM (VALUES
                                 ('public.user_accounts_id_seq'),
                                 ('public.knowledge_documents_id_seq'),
                                 ('public.document_chunks_id_seq'),
                                 ('public.refresh_token_sessions_id_seq'),
                                 ('public.embedding_profiles_id_seq')
                             ) AS application_sequences(sequence_name)
                         ),
                         (
                             SELECT bool_and(has_sequence_privilege('rag_runtime', sequence_name, 'SELECT'))
                             FROM (VALUES
                                 ('public.user_accounts_id_seq'),
                                 ('public.knowledge_documents_id_seq'),
                                 ('public.document_chunks_id_seq'),
                                 ('public.refresh_token_sessions_id_seq'),
                                 ('public.embedding_profiles_id_seq')
                             ) AS application_sequences(sequence_name)
                         )
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertTrue(result.getBoolean(1),
                    "Runtime must SELECT all V1 application tables");
            assertTrue(result.getBoolean(2),
                    "Runtime must INSERT into all V1 application tables");
            assertTrue(result.getBoolean(3),
                    "Runtime must UPDATE all V1 application tables");
            assertTrue(result.getBoolean(4),
                    "Runtime must DELETE from all V1 application tables");
            assertFalse(result.getBoolean(5),
                    "Runtime must not TRUNCATE application tables");
            assertFalse(result.getBoolean(6),
                    "Runtime must not CREATE objects in public");
            assertTrue(result.getBoolean(7),
                    "Runtime must use all V1 identity sequences");
            assertTrue(result.getBoolean(8),
                    "Runtime must SELECT all V1 identity sequences");
        }
    }

    @Test
    void runtimeCanPerformApplicationCrud() throws Exception {

        try (Connection connection =
                     openConnection(RUNTIME_USERNAME, RUNTIME_PASSWORD)) {

            connection.setAutoCommit(false);

            try {
                long id;

                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT INTO public.user_accounts
                            (created_at, email, full_name, password_hash, role)
                        VALUES (CURRENT_TIMESTAMP, ?, ?, ?, 'USER')
                        RETURNING id
                        """)) {

                    insert.setString(1, "runtime-role-test@example.invalid");
                    insert.setString(2, "Runtime Role Test");
                    insert.setString(3, "test-password-hash");

                    try (ResultSet result = insert.executeQuery()) {
                        assertTrue(result.next());
                        id = result.getLong(1);
                    }
                }

                try (PreparedStatement update = connection.prepareStatement("""
                        UPDATE public.user_accounts
                        SET full_name = ?
                        WHERE id = ?
                        """)) {

                    update.setString(1, "Updated Runtime Role Test");
                    update.setLong(2, id);

                    assertEquals(1, update.executeUpdate());
                }

                try (PreparedStatement select = connection.prepareStatement("""
                        SELECT full_name
                        FROM public.user_accounts
                        WHERE id = ?
                        """)) {

                    select.setLong(1, id);

                    try (ResultSet result = select.executeQuery()) {
                        assertTrue(result.next());
                        assertEquals("Updated Runtime Role Test",
                                result.getString(1));
                    }
                }

                try (PreparedStatement delete = connection.prepareStatement(
                        "DELETE FROM public.user_accounts WHERE id = ?")) {

                    delete.setLong(1, id);
                    assertEquals(1, delete.executeUpdate());
                }
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void runtimeCannotCreateOrAlterApplicationSchema() throws Exception {

        try (Connection connection =
                     openConnection(RUNTIME_USERNAME, RUNTIME_PASSWORD);
             Statement statement = connection.createStatement()) {

            SQLException createFailure = assertThrows(
                    SQLException.class,
                    () -> statement.execute(
                            "CREATE TABLE public.runtime_forbidden (id BIGINT)")
            );

            assertEquals("42501", createFailure.getSQLState());

            SQLException alterFailure = assertThrows(
                    SQLException.class,
                    () -> statement.execute(
                            "ALTER TABLE public.user_accounts ADD COLUMN forbidden TEXT")
            );

            assertEquals("42501", alterFailure.getSQLState());
        }
    }

    @Test
    void runtimeCannotReadOrModifyFlywayHistory() throws Exception {

        try (Connection connection =
                     openConnection(RUNTIME_USERNAME, RUNTIME_PASSWORD);
             Statement statement = connection.createStatement()) {

            SQLException readFailure = assertThrows(
                    SQLException.class,
                    () -> statement.executeQuery(
                            "SELECT * FROM public.flyway_schema_history")
            );

            assertEquals("42501", readFailure.getSQLState());

            SQLException writeFailure = assertThrows(
                    SQLException.class,
                    () -> statement.execute(
                            "DELETE FROM public.flyway_schema_history")
            );

            assertEquals("42501", writeFailure.getSQLState());
        }
    }

    private static Connection openConnection() throws Exception {
        return openConnection(POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection openConnection(
            String username,
            String password
    ) throws Exception {

        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(),
                username,
                password
        );
    }
}
