package com.srimannarayana.rag.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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
class PostgreSqlFlywayBaselineRoleTransitionIntegrationTest {

    private static final String MIGRATOR = "rag_migrator";
    private static final String MIGRATOR_PASSWORD = "migration-test-only";
    private static final String RUNTIME = "rag_runtime";
    private static final String RUNTIME_PASSWORD = "runtime-test-only";

    private static final long LEGACY_DOCUMENT_ID = 910001L;
    private static final long LEGACY_CHUNK_ID = 910001L;

    private static final String LEGACY_EMBEDDING_CSV =
            String.join(",", Collections.nCopies(64, "0.01"));

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(
                    DockerImageName.parse("pgvector/pgvector:pg16")
            );

    @BeforeAll
    static void prepareExistingDatabaseAndApplyBaselineTransition()
            throws Exception {

        createExistingSchemaAsAdministrator();
        insertLegacyDataAsAdministrator();
        baselineExistingSchemaAsAdministrator();
        createRestrictedRolesAndTransferOwnership();
        migrateAllAvailableMigrationsAsMigrator();
    }

    private static void createExistingSchemaAsAdministrator()
            throws Exception {

        String v1Sql;

        try (InputStream input = PostgreSqlFlywayBaselineRoleTransitionIntegrationTest
                .class.getClassLoader()
                .getResourceAsStream("db/migration/V1__initial_schema.sql")) {

            assertNotNull(input, "V1 migration resource must exist");
            v1Sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        try (Connection connection = adminConnection();
             Statement statement = connection.createStatement()) {

            statement.execute("CREATE EXTENSION IF NOT EXISTS vector");

            // V1 explicitly grants application privileges to rag_runtime.
            // Create both restricted roles before executing the V1 migration.
            statement.execute("""
                    CREATE ROLE rag_migrator LOGIN PASSWORD 'migration-test-only'
                    NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
                    """);
            statement.execute("""
                    CREATE ROLE rag_runtime LOGIN PASSWORD 'runtime-test-only'
                    NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
                    """);

            // Simulate a database whose schema was created before Flyway
            // baseline tracking was introduced.
            org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(
                    connection,
                    new org.springframework.core.io.ByteArrayResource(
                            v1Sql.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private static void insertLegacyDataAsAdministrator()
            throws Exception {

        try (Connection connection = adminConnection()) {

            try (PreparedStatement document = connection.prepareStatement("""
                    INSERT INTO public.knowledge_documents
                        (id, chunk_count, content_type, created_at, title, uploaded_by)
                    VALUES (?, 1, 'text/plain', CURRENT_TIMESTAMP,
                            'Pre-existing baseline document', 'baseline-test-user')
                    """)) {

                document.setLong(1, LEGACY_DOCUMENT_ID);
                assertEquals(1, document.executeUpdate());
            }

            try (PreparedStatement chunk = connection.prepareStatement("""
                    INSERT INTO public.document_chunks
                        (id, chunk_index, content, embedding_csv, document_id)
                    VALUES (?, 0, 'Pre-existing baseline chunk', ?, ?)
                    """)) {

                chunk.setLong(1, LEGACY_CHUNK_ID);
                chunk.setString(2, LEGACY_EMBEDDING_CSV);
                chunk.setLong(3, LEGACY_DOCUMENT_ID);
                assertEquals(1, chunk.executeUpdate());
            }
        }
    }

    private static void baselineExistingSchemaAsAdministrator() {

        Flyway.configure()
                .dataSource(
                        POSTGRES.getJdbcUrl(),
                        POSTGRES.getUsername(),
                        POSTGRES.getPassword()
                )
                .locations("classpath:db/migration")
                .defaultSchema("public")
                .schemas("public")
                .baselineVersion("1")
                .baselineDescription("Existing schema baseline")
                .load()
                .baseline();
    }

    private static void createRestrictedRolesAndTransferOwnership()
            throws Exception {

        String databaseName =
                POSTGRES.getDatabaseName().replace("\"", "\"\"");

        try (Connection connection = adminConnection();
             Statement statement = connection.createStatement()) {

            statement.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            statement.execute(
                    "REVOKE TEMPORARY ON DATABASE \"" + databaseName + "\" FROM PUBLIC");

            statement.execute(
                    "GRANT CONNECT ON DATABASE \"" + databaseName
                            + "\" TO rag_migrator, rag_runtime");

            statement.execute(
                    "GRANT USAGE, CREATE ON SCHEMA public TO rag_migrator");

            statement.execute(
                    "GRANT USAGE ON SCHEMA public TO rag_runtime");

            // Transfer only the application objects and Flyway history.
            // No broad REASSIGN OWNED operation is used.
            statement.execute(
                    "ALTER TABLE public.user_accounts OWNER TO rag_migrator");
            statement.execute(
                    "ALTER TABLE public.knowledge_documents OWNER TO rag_migrator");
            statement.execute(
                    "ALTER TABLE public.document_chunks OWNER TO rag_migrator");
            statement.execute(
                    "ALTER TABLE public.refresh_token_sessions OWNER TO rag_migrator");
            statement.execute(
                    "ALTER TABLE public.flyway_schema_history OWNER TO rag_migrator");

            // Explicitly transfer all four pre-existing identity sequences.
            statement.execute(
                    "ALTER SEQUENCE public.user_accounts_id_seq OWNER TO rag_migrator");
            statement.execute(
                    "ALTER SEQUENCE public.knowledge_documents_id_seq OWNER TO rag_migrator");
            statement.execute(
                    "ALTER SEQUENCE public.document_chunks_id_seq OWNER TO rag_migrator");
            statement.execute(
                    "ALTER SEQUENCE public.refresh_token_sessions_id_seq OWNER TO rag_migrator");

            // Existing objects need explicit runtime grants.
            statement.execute("""
                    GRANT SELECT, INSERT, UPDATE, DELETE
                    ON TABLE
                        public.user_accounts,
                        public.knowledge_documents,
                        public.document_chunks,
                        public.refresh_token_sessions
                    TO rag_runtime
                    """);

            statement.execute("""
                    GRANT USAGE, SELECT
                    ON SEQUENCE
                        public.user_accounts_id_seq,
                        public.knowledge_documents_id_seq,
                        public.document_chunks_id_seq,
                        public.refresh_token_sessions_id_seq
                    TO rag_runtime
                    """);

            statement.execute("""
                    REVOKE ALL PRIVILEGES
                    ON TABLE public.flyway_schema_history
                    FROM PUBLIC, rag_runtime
                    """);
        }


    }

    private static void migrateAllAvailableMigrationsAsMigrator() {

        Flyway.configure()
                .dataSource(
                        POSTGRES.getJdbcUrl(),
                        MIGRATOR,
                        MIGRATOR_PASSWORD
                )
                .locations("classpath:db/migration")
                .defaultSchema("public")
                .schemas("public")
                .load()
                .migrate();
    }

    private static Connection adminConnection()
            throws SQLException {

        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        );
    }

    private static Connection migratorConnection()
            throws SQLException {

        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(),
                MIGRATOR,
                MIGRATOR_PASSWORD
        );
    }

    private static Connection runtimeConnection()
            throws SQLException {

        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(),
                RUNTIME,
                RUNTIME_PASSWORD
        );
    }

    @Test
    void rejectsAdditionalFlywayHistoryRowsDuringBaselinePreflight()
            throws Exception {

        try (Connection connection = adminConnection()) {
            connection.setAutoCommit(false);

            try {
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("""
                            DELETE FROM public.flyway_schema_history
                            WHERE NOT (
                                version = '1'
                                AND type = 'BASELINE'
                                AND success = TRUE
                            )
                            """);
                }

                assertTrue(hasOnlySuccessfulV1BaselineHistory(connection),
                        "A single successful V1 BASELINE row must pass preflight");

                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("""
                            INSERT INTO public.flyway_schema_history (
                                installed_rank,
                                version,
                                description,
                                type,
                                script,
                                checksum,
                                installed_by,
                                installed_on,
                                execution_time,
                                success
                            )
                            SELECT
                                COALESCE(MAX(installed_rank), 0) + 1,
                                '99',
                                'Unexpected history row',
                                'SQL',
                                'V99__unexpected_history.sql',
                                NULL,
                                current_user,
                                CURRENT_TIMESTAMP,
                                0,
                                TRUE
                            FROM public.flyway_schema_history
                            """);
                }

                assertFalse(hasOnlySuccessfulV1BaselineHistory(connection),
                        "An additional Flyway history row must fail preflight");
            } finally {
                connection.rollback();
            }
        }
    }

    private static boolean hasOnlySuccessfulV1BaselineHistory(
            Connection connection) throws SQLException {

        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("""
                     SELECT
                         (SELECT COUNT(*) FROM public.flyway_schema_history) = 1
                         AND EXISTS (
                             SELECT 1
                             FROM public.flyway_schema_history
                             WHERE version = '1'
                               AND type = 'BASELINE'
                               AND success = TRUE
                         )
                     """)) {

            assertTrue(result.next());
            return result.getBoolean(1);
        }
    }

    @Test
    void recordsBaselineVersionOneWithoutExecutingV1Again()
            throws Exception {

        try (Connection connection = adminConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT type, description, success
                     FROM public.flyway_schema_history
                     WHERE version = '1'
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals("BASELINE", result.getString("type"));
            assertEquals("Existing schema baseline",
                    result.getString("description"));
            assertTrue(result.getBoolean("success"));
            assertFalse(result.next());
        }

        try (Connection connection = adminConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT COUNT(*)
                     FROM public.flyway_schema_history
                     WHERE version = '1'
                       AND type = 'SQL'
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals(0, result.getInt(1));
        }
    }

    @Test
    void appliesVersionTwoSuccessfullyAsRestrictedMigrator()
            throws Exception {

        try (Connection connection = adminConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT COUNT(*)
                     FROM public.flyway_schema_history
                     WHERE version = '2'
                       AND type = 'SQL'
                       AND success = TRUE
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertEquals(1, result.getInt(1));
        }
    }

    @Test
    void preservesLegacyRowsAndEmbeddingCsvDuringBaselineTransition()
            throws Exception {

        try (Connection connection = adminConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT
                         d.id,
                         d.title,
                         d.uploaded_by,
                         c.id,
                         c.content,
                         c.embedding_csv,
                         c.embedding IS NULL,
                         c.embedding_profile_id IS NULL
                     FROM public.knowledge_documents d
                     JOIN public.document_chunks c
                       ON c.document_id = d.id
                     WHERE d.id = ?
                       AND c.id = ?
                     """)) {

            statement.setLong(1, LEGACY_DOCUMENT_ID);
            statement.setLong(2, LEGACY_CHUNK_ID);

            try (ResultSet result = statement.executeQuery()) {
                assertTrue(result.next());

                assertEquals(LEGACY_DOCUMENT_ID, result.getLong(1));
                assertEquals("Pre-existing baseline document",
                        result.getString(2));
                assertEquals("baseline-test-user", result.getString(3));
                assertEquals(LEGACY_CHUNK_ID, result.getLong(4));
                assertEquals("Pre-existing baseline chunk",
                        result.getString(5));
                assertEquals(LEGACY_EMBEDDING_CSV, result.getString(6));
                assertTrue(result.getBoolean(7));
                assertTrue(result.getBoolean(8));

                assertFalse(result.next());
            }
        }
    }

    @Test
    void transfersAllApplicationTablesAndFlywayHistoryToMigrator()
            throws Exception {

        Set<String> expectedTables = Set.of(
                "user_accounts",
                "knowledge_documents",
                "document_chunks",
                "refresh_token_sessions",
                "embedding_profiles",
                "flyway_schema_history"
        );

        Set<String> actualTables = new HashSet<>();

        try (Connection connection = adminConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT c.relname
                     FROM pg_class c
                     JOIN pg_namespace n ON n.oid = c.relnamespace
                     JOIN pg_roles r ON r.oid = c.relowner
                     WHERE n.nspname = 'public'
                       AND c.relkind IN ('r', 'p')
                       AND r.rolname = 'rag_migrator'
                     """);
             ResultSet result = statement.executeQuery()) {

            while (result.next()) {
                actualTables.add(result.getString(1));
            }
        }

        assertTrue(actualTables.containsAll(expectedTables),
                "Expected migrator-owned tables: " + expectedTables
                        + "; actual: " + actualTables);
    }

    @Test
    void transfersAllFiveIdentitySequencesToMigrator()
            throws Exception {

        Set<String> expectedSequences = Set.of(
                "user_accounts_id_seq",
                "knowledge_documents_id_seq",
                "document_chunks_id_seq",
                "refresh_token_sessions_id_seq",
                "embedding_profiles_id_seq"
        );

        Set<String> actualSequences = new HashSet<>();

        try (Connection connection = adminConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT c.relname
                     FROM pg_class c
                     JOIN pg_namespace n ON n.oid = c.relnamespace
                     JOIN pg_roles r ON r.oid = c.relowner
                     WHERE n.nspname = 'public'
                       AND c.relkind = 'S'
                       AND r.rolname = 'rag_migrator'
                     """);
             ResultSet result = statement.executeQuery()) {

            while (result.next()) {
                actualSequences.add(result.getString(1));
            }
        }

        assertTrue(actualSequences.containsAll(expectedSequences),
                "Expected migrator-owned sequences: " + expectedSequences
                        + "; actual: " + actualSequences);
    }

    @Test
    void runtimeCanReadExistingAndNewApplicationTables()
            throws Exception {

        try (Connection connection = runtimeConnection();
             Statement statement = connection.createStatement()) {

            try (ResultSet result =
                         statement.executeQuery("""
                                 SELECT id, embedding_csv, embedding
                                 FROM public.document_chunks
                                 WHERE id = 910001
                                 """)) {

                assertTrue(result.next());
                assertEquals(LEGACY_EMBEDDING_CSV,
                        result.getString("embedding_csv"));
                assertTrue(result.getObject("embedding") == null);
            }

            try (ResultSet result =
                         statement.executeQuery("""
                                 SELECT provider, model, model_revision, dimensions,
                                        document_task_type, query_task_type,
                                        normalization, active
                                 FROM public.embedding_profiles
                                 ORDER BY id
                                 """)) {

                assertTrue(result.next(),
                        "V3 must seed the local embedding profile");

                assertEquals("local", result.getString("provider"));
                assertEquals("signed-feature-hash", result.getString("model"));
                assertEquals("v1", result.getString("model_revision"));
                assertEquals(768, result.getInt("dimensions"));
                assertEquals("LOCAL_FEATURE_HASH",
                        result.getString("document_task_type"));
                assertEquals("LOCAL_FEATURE_HASH",
                        result.getString("query_task_type"));
                assertEquals("L2", result.getString("normalization"));
                assertTrue(result.getBoolean("active"));

                assertFalse(result.next(),
                        "Exactly one embedding profile should be seeded");
            }
        }
    }

    @Test
    void runtimeCanInsertApplicationRowsUsingIdentitySequences()
            throws Exception {

        try (Connection connection = runtimeConnection()) {
            long documentId;

            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.knowledge_documents
                        (chunk_count, content_type, created_at, title, uploaded_by)
                    VALUES (1, 'text/plain', CURRENT_TIMESTAMP,
                            'Runtime identity test', 'runtime-test-user')
                    RETURNING id
                    """);
                 ResultSet result = statement.executeQuery()) {

                assertTrue(result.next());
                documentId = result.getLong(1);
                assertTrue(documentId > 0);
            }

            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO public.document_chunks
                        (chunk_index, content, embedding_csv, document_id)
                    VALUES (0, 'Runtime identity chunk', '0.01', ?)
                    RETURNING id
                    """)) {

                statement.setLong(1, documentId);

                try (ResultSet result = statement.executeQuery()) {
                    assertTrue(result.next());
                    assertTrue(result.getLong(1) > 0);
                }
            }
        }
    }

    @Test
    void runtimeCannotReadOrModifyFlywayHistory()
            throws Exception {

        assertRuntimeDenied(
                "SELECT * FROM public.flyway_schema_history");

        assertRuntimeDenied(
                "DELETE FROM public.flyway_schema_history");
    }

    @Test
    void runtimeCannotCreateAlterOrOwnMigrationObjects()
            throws Exception {

        assertRuntimeDenied(
                "CREATE TABLE public.runtime_forbidden_table (id BIGINT)");

        assertRuntimeDenied(
                "ALTER TABLE public.document_chunks ADD COLUMN runtime_forbidden TEXT");
    }

    @Test
    void migratorHasNoElevatedClusterPrivileges()
            throws Exception {

        try (Connection connection = migratorConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT
                         rolsuper,
                         rolcreatedb,
                         rolcreaterole,
                         rolreplication,
                         rolbypassrls
                     FROM pg_roles
                     WHERE rolname = 'rag_migrator'
                     """);
             ResultSet result = statement.executeQuery()) {

            assertTrue(result.next());
            assertFalse(result.getBoolean("rolsuper"));
            assertFalse(result.getBoolean("rolcreatedb"));
            assertFalse(result.getBoolean("rolcreaterole"));
            assertFalse(result.getBoolean("rolreplication"));
            assertFalse(result.getBoolean("rolbypassrls"));
        }
    }

    private static void assertRuntimeDenied(String sql)
            throws Exception {

        try (Connection connection = runtimeConnection();
             Statement statement = connection.createStatement()) {

            assertThrows(SQLException.class, () -> statement.execute(sql),
                    "Runtime role unexpectedly succeeded: " + sql);
        }
    }
}
