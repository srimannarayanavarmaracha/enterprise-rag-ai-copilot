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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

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
class LegacyEmbeddingBackfillPostgreSqlTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:pg16")
            )
                    .withImagePullPolicy(image -> false)
                    .withInitScript("db/test-bootstrap.sql");

    @Autowired
    private LegacyEmbeddingBackfillService backfillService;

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

        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void verifyActiveEmbeddingProfile() {
        Integer activeProfiles = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM embedding_profiles WHERE active = TRUE",
                Integer.class
        );

        assertEquals(1, activeProfiles);
    }

    @AfterEach
    void removeFailureTriggerIfPresent() {
        jdbcTemplate.execute("""
            DROP TRIGGER IF EXISTS test_fail_backfill_embedding
            ON document_chunks
            """);

        jdbcTemplate.execute("""
            DROP FUNCTION IF EXISTS test_fail_backfill_embedding()
            """);

        jdbcTemplate.update("DELETE FROM document_chunks");
        jdbcTemplate.update("DELETE FROM knowledge_documents");
    }

    @Test
    void backfillsLegacyChunkAndPreservesOriginalCsvAndContent() {
        KnowledgeDocument document = createLegacyDocument(
                "backfill-preservation-" + UUID.randomUUID()
        );

        Map<String, Object> before = readChunk(document.getId());

        assertNull(before.get("embedding_profile_id"));
        assertNull(before.get("dimensions"));

        LegacyEmbeddingBackfillService.BackfillBatchResult result =
                backfillService.backfillNextBatch(10);

        Map<String, Object> after = readChunk(document.getId());

        assertEquals(1, result.selected());
        assertEquals(1, result.updated());
        assertEquals(0, result.skipped());
        assertEquals(0L, result.remainingEligible());

        assertEquals(
                before.get("embedding_csv"),
                after.get("embedding_csv"),
                "Legacy CSV must remain unchanged"
        );

        assertEquals(
                before.get("content"),
                after.get("content"),
                "Original chunk content must remain unchanged"
        );

        assertNotNull(after.get("embedding_profile_id"));
        assertEquals(
                768,
                ((Number) after.get("dimensions")).intValue()
        );
        assertNotNull(after.get("native_vector"));
    }

    @Test
    void processesOnlyTheRequestedBatchAndCanResume() {
        KnowledgeDocument first = createLegacyDocument(
                "backfill-batch-one-" + UUID.randomUUID()
        );

        KnowledgeDocument second = createLegacyDocument(
                "backfill-batch-two-" + UUID.randomUUID()
        );

        KnowledgeDocument third = createLegacyDocument(
                "backfill-batch-three-" + UUID.randomUUID()
        );

        LegacyEmbeddingBackfillService.BackfillBatchResult firstBatch =
                backfillService.backfillNextBatch(2);

        assertEquals(2, firstBatch.selected());
        assertEquals(2, firstBatch.updated());
        assertEquals(1L, firstBatch.remainingEligible());

        LegacyEmbeddingBackfillService.BackfillBatchResult secondBatch =
                backfillService.backfillNextBatch(2);

        assertEquals(1, secondBatch.selected());
        assertEquals(1, secondBatch.updated());
        assertEquals(0L, secondBatch.remainingEligible());

        assertNotNull(readChunk(first.getId()).get("native_vector"));
        assertNotNull(readChunk(second.getId()).get("native_vector"));
        assertNotNull(readChunk(third.getId()).get("native_vector"));
    }

    @Test
    void repeatedBackfillDoesNotOverwriteAlreadyPopulatedVectors() {
        KnowledgeDocument document = createLegacyDocument(
                "backfill-repeat-" + UUID.randomUUID()
        );

        backfillService.backfillNextBatch(10);

        String vectorBefore = readChunk(document.getId())
                .get("native_vector")
                .toString();

        LegacyEmbeddingBackfillService.BackfillBatchResult secondRun =
                backfillService.backfillNextBatch(10);

        String vectorAfter = readChunk(document.getId())
                .get("native_vector")
                .toString();

        assertEquals(0, secondRun.selected());
        assertEquals(0, secondRun.updated());
        assertEquals(vectorBefore, vectorAfter);
    }

    @Test
    void failedBatchRollsBackEarlierVectorUpdates() {
        KnowledgeDocument first = createLegacyDocument(
                "backfill-rollback-one-" + UUID.randomUUID()
        );

        KnowledgeDocument second = createLegacyDocument(
                "backfill-rollback-two-" + UUID.randomUUID()
        );

        jdbcTemplate.execute("""
                CREATE FUNCTION test_fail_backfill_embedding()
                RETURNS trigger AS $$
                BEGIN
                    IF OLD.id = (
                        SELECT MAX(id)
                        FROM document_chunks
                    ) THEN
                        RAISE EXCEPTION 'forced backfill failure';
                    END IF;

                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql
                """);

        jdbcTemplate.execute("""
                CREATE TRIGGER test_fail_backfill_embedding
                BEFORE UPDATE OF embedding ON document_chunks
                FOR EACH ROW
                EXECUTE FUNCTION test_fail_backfill_embedding()
                """);

        assertThrows(
                DataAccessException.class,
                () -> backfillService.backfillNextBatch(10)
        );

        assertNull(readChunk(first.getId()).get("embedding_profile_id"));
        assertNull(readChunk(first.getId()).get("dimensions"));
        assertNull(readChunk(second.getId()).get("embedding_profile_id"));
        assertNull(readChunk(second.getId()).get("dimensions"));
    }

    @Test
    void rejectsInvalidBatchSizesBeforeProcessing() {
        assertThrows(
                IllegalArgumentException.class,
                () -> backfillService.backfillNextBatch(0)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> backfillService.backfillNextBatch(501)
        );
    }

    private KnowledgeDocument createLegacyDocument(String title) {
        KnowledgeDocument document = ingestionService.ingestRawText(
                title,
                "Legacy chunk for safe vector backfill test.",
                "backfill-test-" + UUID.randomUUID()
        );

        assertNotNull(document.getId());

        int changed = jdbcTemplate.update("""
            UPDATE document_chunks
            SET embedding = NULL,
                embedding_profile_id = NULL
            WHERE document_id = ?
            """, document.getId());

        assertEquals(1, changed);

        return document;
    }

    private Map<String, Object> readChunk(Long documentId) {
        return jdbcTemplate.queryForMap("""
                SELECT
                    embedding_csv,
                    content,
                    embedding_profile_id,
                    vector_dims(embedding) AS dimensions,
                    embedding::text AS native_vector
                FROM document_chunks
                WHERE document_id = ?
                  AND chunk_index = 0
                """, documentId);
    }
}