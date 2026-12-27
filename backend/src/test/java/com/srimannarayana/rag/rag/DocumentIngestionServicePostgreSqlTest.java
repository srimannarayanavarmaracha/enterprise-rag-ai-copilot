package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.KnowledgeDocument;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@ActiveProfiles({"test", "postgres-concurrency"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class DocumentIngestionServicePostgreSqlTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:pg16")
            );

    @Autowired
    private DocumentIngestionService ingestionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void configureDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name",
                () -> "org.postgresql.Driver");
    }

    @BeforeEach
    void preparePostgreSqlSchemaAndProfile() {
        jdbcTemplate.execute("CREATE EXTENSION IF NOT EXISTS vector");

        jdbcTemplate.execute("""
                ALTER TABLE document_chunks
                ADD COLUMN IF NOT EXISTS embedding vector(768)
                """);

        Integer activeProfiles = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM embedding_profiles WHERE active = TRUE",
                Integer.class
        );

        if (activeProfiles != null && activeProfiles == 0) {
            jdbcTemplate.update("""
                    INSERT INTO embedding_profiles (
                        provider,
                        model,
                        model_revision,
                        dimensions,
                        document_task_type,
                        query_task_type,
                        normalization,
                        active,
                        created_at
                    )
                    VALUES (
                        'local',
                        'signed-feature-hash',
                        'v1',
                        768,
                        'LOCAL_FEATURE_HASH',
                        'LOCAL_FEATURE_HASH',
                        'L2',
                        TRUE,
                        CURRENT_TIMESTAMP
                    )
                    """);
        }

        Integer verifiedProfiles = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM embedding_profiles WHERE active = TRUE",
                Integer.class
        );

        assertEquals(
                1,
                verifiedProfiles,
                "The test database must contain exactly one active profile"
        );
    }

    @AfterEach
    void removeFailureTriggerIfPresent() {
        jdbcTemplate.execute("""
                DROP TRIGGER IF EXISTS test_fail_embedding_write
                ON document_chunks
                """);

        jdbcTemplate.execute("""
                DROP FUNCTION IF EXISTS test_fail_embedding_write()
                """);
    }

    @Test
    void successfulIngestionPersistsLegacyCsvAndNativeVector() {
        String owner = "postgres-ingestion-" + UUID.randomUUID();
        String title = "successful-ingestion-" + UUID.randomUUID();
        String content =
                "PostgreSQL integration testing verifies local embedding "
                + "persistence and transactional document ingestion.";

        KnowledgeDocument document =
                ingestionService.ingestRawText(title, content, owner);

        assertNotNull(document);
        assertNotNull(document.getId());
        assertEquals(1, document.getChunkCount());

        Map<String, Object> persistedChunk = jdbcTemplate.queryForMap("""
                SELECT
                    embedding_csv,
                    embedding_profile_id,
                    vector_dims(embedding) AS dimensions,
                    embedding::text AS native_vector
                FROM document_chunks
                ORDER BY id DESC
                LIMIT 1
                """);

        assertNotNull(persistedChunk.get("embedding_csv"));
        assertFalse(
                persistedChunk.get("embedding_csv").toString().isBlank(),
                "Legacy embedding CSV must remain populated"
        );

        assertNotNull(persistedChunk.get("embedding_profile_id"));
        assertEquals(
                768,
                ((Number) persistedChunk.get("dimensions")).intValue(),
                "Native embedding must have 768 dimensions"
        );

        assertNotNull(persistedChunk.get("native_vector"));
        assertTrue(
                persistedChunk.get("native_vector").toString().startsWith("["),
                "Native pgvector value must be present"
        );

        Integer ownerDocumentCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM knowledge_documents
                WHERE uploaded_by = ?
                """,
                Integer.class,
                owner
        );

        assertEquals(1, ownerDocumentCount);
    }

    @Test
    void nativeVectorWriteFailureRollsBackDocumentAndChunk() {
        String owner = "postgres-rollback-" + UUID.randomUUID();
        String title = "rollback-ingestion-" + UUID.randomUUID();

        Integer documentsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM knowledge_documents",
                Integer.class
        );

        Integer chunksBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM document_chunks",
                Integer.class
        );

        jdbcTemplate.execute("""
                CREATE FUNCTION test_fail_embedding_write()
                RETURNS trigger AS $$
                BEGIN
                    RAISE EXCEPTION 'forced vector persistence failure';
                END;
                $$ LANGUAGE plpgsql
                """);

        jdbcTemplate.execute("""
                CREATE TRIGGER test_fail_embedding_write
                BEFORE UPDATE OF embedding ON document_chunks
                FOR EACH ROW
                EXECUTE FUNCTION test_fail_embedding_write()
                """);

        assertThrows(
                DataAccessException.class,
                () -> ingestionService.ingestRawText(
                        title,
                        "This document deliberately triggers a native "
                                + "vector persistence failure.",
                        owner
                )
        );

        Integer ownerDocumentsAfter = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM knowledge_documents
                WHERE uploaded_by = ?
                """,
                Integer.class,
                owner
        );

        Integer documentsAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM knowledge_documents",
                Integer.class
        );

        Integer chunksAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM document_chunks",
                Integer.class
        );

        assertEquals(0, ownerDocumentsAfter, "Failed ingestion must not leave its document behind");
        assertEquals(documentsBefore, documentsAfter, "Document insert must roll back");
        assertEquals(chunksBefore, chunksAfter, "Chunk insert must roll back");
    }
}
