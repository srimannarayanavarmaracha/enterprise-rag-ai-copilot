
package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.KnowledgeDocument;

import java.util.Collections;
import java.util.List;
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
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@ActiveProfiles({"test", "postgres-concurrency"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class DocumentIngestionServicePostgreSqlTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:pg16")
            )
                    .withImagePullPolicy(image -> false)
                    .withInitScript("db/test-bootstrap.sql");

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

        // Flyway must use the same isolated Testcontainers credentials.
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void verifyActiveEmbeddingProfile() {
        Integer activeProfiles = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM embedding_profiles WHERE active = TRUE",
                Integer.class
        );

        assertEquals(
                1,
                activeProfiles,
                "Flyway must seed exactly one active embedding profile"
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
                WHERE document_id = ?
                  AND chunk_index = 0
                """, document.getId());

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
    void multiChunkIngestionPersistsSequentialChunksAndConsistentEmbeddings() {
        String owner = "postgres-multichunk-" + UUID.randomUUID();
        String title = "multichunk-ingestion-" + UUID.randomUUID();

        // With the configured 120-word chunk size and 25-word overlap,
        // 250 words must produce exactly three chunks.
        String content = String.join(
                " ",
                Collections.nCopies(250, "ingestion")
        );

        KnowledgeDocument document =
                ingestionService.ingestRawText(title, content, owner);

        assertNotNull(document);
        assertNotNull(document.getId());
        assertEquals(
                3,
                document.getChunkCount(),
                "The document must report the expected three chunks"
        );

        Long activeProfileId = jdbcTemplate.queryForObject(
                """
                SELECT id
                FROM embedding_profiles
                WHERE active = TRUE
                """,
                Long.class
        );

        assertNotNull(activeProfileId);

        List<Map<String, Object>> persistedChunks =
                jdbcTemplate.queryForList("""
                        SELECT
                            chunk_index,
                            content,
                            embedding_csv,
                            embedding_profile_id,
                            vector_dims(embedding) AS dimensions,
                            embedding::text AS native_vector
                        FROM document_chunks
                        WHERE document_id = ?
                        ORDER BY chunk_index ASC
                        """, document.getId());

        assertEquals(
                3,
                persistedChunks.size(),
                "Exactly three chunks must be persisted"
        );

        for (int i = 0; i < persistedChunks.size(); i++) {
            Map<String, Object> chunk = persistedChunks.get(i);

            assertEquals(
                    i,
                    ((Number) chunk.get("chunk_index")).intValue(),
                    "Chunk indexes must be sequential and start at zero"
            );

            assertNotNull(
                    chunk.get("content"),
                    "Every persisted chunk must retain its source content"
            );

            assertNotNull(
                    chunk.get("embedding_csv"),
                    "Every chunk must retain its legacy CSV embedding"
            );

            assertFalse(
                    chunk.get("embedding_csv").toString().isBlank(),
                    "Legacy CSV embedding must not be blank"
            );

            assertNotNull(
                    chunk.get("embedding_profile_id"),
                    "Every chunk must reference an embedding profile"
            );

            assertEquals(
                    activeProfileId.longValue(),
                    ((Number) chunk.get("embedding_profile_id")).longValue(),
                    "Every chunk must reference the active embedding profile"
            );

            assertEquals(
                    768,
                    ((Number) chunk.get("dimensions")).intValue(),
                    "Every native vector must have 768 dimensions"
            );

            assertNotNull(
                    chunk.get("native_vector"),
                    "Every chunk must have a persisted native vector"
            );

            assertTrue(
                    chunk.get("native_vector").toString().startsWith("["),
                    "Every native vector must have PostgreSQL vector representation"
            );
        }

        Integer persistedDocumentChunkCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM document_chunks
                WHERE document_id = ?
                """,
                Integer.class,
                document.getId()
        );

        assertEquals(
                document.getChunkCount(),
                persistedDocumentChunkCount,
                "Document chunk_count must match the persisted chunk rows"
        );

        Integer ownerDocumentCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM knowledge_documents
                WHERE id = ?
                  AND uploaded_by = ?
                """,
                Integer.class,
                document.getId(),
                owner
        );

        assertEquals(
                1,
                ownerDocumentCount,
                "The ingested document must retain its owner"
        );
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

        assertEquals(
                0,
                ownerDocumentsAfter,
                "Failed ingestion must not leave its document behind"
        );

        assertEquals(
                documentsBefore,
                documentsAfter,
                "Document insert must roll back"
        );

        assertEquals(
                chunksBefore,
                chunksAfter,
                "Chunk insert must roll back"
        );
    }

    @Test
    void successfulDeletionRemovesDocumentAndAllChunks() {
        String owner = "postgres-delete-" + UUID.randomUUID();
        String title = "delete-document-" + UUID.randomUUID();
        String content = String.join(
                " ",
                Collections.nCopies(250, "deletion")
        );

        KnowledgeDocument document =
                ingestionService.ingestRawText(title, content, owner);

        Long documentId = document.getId();

        assertEquals(3, document.getChunkCount());

        Integer chunksBefore = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM document_chunks
                WHERE document_id = ?
                """,
                Integer.class,
                documentId
        );

        assertEquals(3, chunksBefore);

        ingestionService.deleteDocument(documentId, owner);

        Integer documentsAfter = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM knowledge_documents
                WHERE id = ?
                """,
                Integer.class,
                documentId
        );

        Integer chunksAfter = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM document_chunks
                WHERE document_id = ?
                """,
                Integer.class,
                documentId
        );

        assertEquals(
                0,
                documentsAfter,
                "Deleted document must no longer exist"
        );

        assertEquals(
                0,
                chunksAfter,
                "All chunks belonging to the deleted document must be removed"
        );
    }

    @Test
    void deletionByDifferentOwnerIsRejectedAndPreservesDocumentAndChunks() {
        String actualOwner = "postgres-owner-" + UUID.randomUUID();
        String unauthorizedOwner = "postgres-other-" + UUID.randomUUID();
        String title = "ownership-protected-document-" + UUID.randomUUID();
        String content = String.join(
                " ",
                Collections.nCopies(250, "ownership")
        );

        KnowledgeDocument document =
                ingestionService.ingestRawText(title, content, actualOwner);

        Long documentId = document.getId();

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> ingestionService.deleteDocument(
                        documentId,
                        unauthorizedOwner
                )
        );

        assertEquals("Document not found", exception.getMessage());

        Integer documentsAfter = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM knowledge_documents
                WHERE id = ?
                  AND uploaded_by = ?
                """,
                Integer.class,
                documentId,
                actualOwner
        );

        Integer chunksAfter = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM document_chunks
                WHERE document_id = ?
                """,
                Integer.class,
                documentId
        );

        assertEquals(
                1,
                documentsAfter,
                "Unauthorized deletion must preserve the original document"
        );

        assertEquals(
                3,
                chunksAfter,
                "Unauthorized deletion must preserve all document chunks"
        );
    }

    @Test
    void deletingNonexistentDocumentIsRejectedWithoutChangingExistingData() {
        String owner = "postgres-missing-" + UUID.randomUUID();
        String title = "preserved-document-" + UUID.randomUUID();

        KnowledgeDocument existingDocument =
                ingestionService.ingestRawText(
                        title,
                        "This document must remain unchanged.",
                        owner
                );

        Long nonexistentId = Long.MAX_VALUE;

        Integer documentsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM knowledge_documents",
                Integer.class
        );

        Integer chunksBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM document_chunks",
                Integer.class
        );

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> ingestionService.deleteDocument(nonexistentId, owner)
        );

        assertEquals("Document not found", exception.getMessage());

        Integer documentsAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM knowledge_documents",
                Integer.class
        );

        Integer chunksAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM document_chunks",
                Integer.class
        );

        assertEquals(
                documentsBefore,
                documentsAfter,
                "Nonexistent document deletion must not change document rows"
        );

        assertEquals(
                chunksBefore,
                chunksAfter,
                "Nonexistent document deletion must not change chunk rows"
        );

        Integer existingDocumentCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM knowledge_documents
                WHERE id = ?
                  AND uploaded_by = ?
                """,
                Integer.class,
                existingDocument.getId(),
                owner
        );

        assertEquals(1, existingDocumentCount);
    }

    @Test
    void invalidDocumentIdsAreRejectedBeforeDatabaseDeletion() {
        String owner = "postgres-invalid-id-" + UUID.randomUUID();

        for (Long invalidId : List.of(0L, -1L)) {
            IllegalArgumentException exception = assertThrows(
                    IllegalArgumentException.class,
                    () -> ingestionService.deleteDocument(invalidId, owner)
            );

            assertEquals("Invalid document ID", exception.getMessage());
        }

        IllegalArgumentException nullIdException = assertThrows(
                IllegalArgumentException.class,
                () -> ingestionService.deleteDocument(null, owner)
        );

        assertEquals(
                "Invalid document ID",
                nullIdException.getMessage()
        );
    }
}
