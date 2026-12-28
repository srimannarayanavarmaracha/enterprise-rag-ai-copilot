
package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.rag.EmbeddingProfileService;
import com.srimannarayana.rag.rag.HybridRetrievalService;
import com.srimannarayana.rag.rag.LocalEmbeddingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.Arrays;
import java.util.List;
import java.util.StringJoiner;

import static org.junit.jupiter.api.Assertions.*;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(
        replace = AutoConfigureTestDatabase.Replace.NONE
)
@ActiveProfiles("test")
@Testcontainers
@Import({
        HybridRetrievalService.class,
        EmbeddingProfileService.class,
        LocalEmbeddingService.class
})
class DocumentChunkVectorRetrievalPostgreSqlTest {

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(
                    DockerImageName.parse("pgvector/pgvector:pg16")
            );

    @DynamicPropertySource
    static void configureDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "spring.datasource.driver-class-name",
                () -> "org.postgresql.Driver"
        );
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DocumentChunkRepository repository;

    @Autowired
    private HybridRetrievalService hybridRetrievalService;

    @Autowired
    private LocalEmbeddingService localEmbeddingService;

    @BeforeEach
    void ensurePgVectorColumnExists() {
        jdbcTemplate.execute("CREATE EXTENSION IF NOT EXISTS vector");

        jdbcTemplate.execute("""
                ALTER TABLE document_chunks
                ADD COLUMN IF NOT EXISTS embedding vector(768)
                """);
    }

    @Test
    void executesAllNativeVectorAndLegacyQueriesWithCorrectIsolation() {
        Long activeProfileId = insertProfile(true);
        Long otherProfileId = insertProfile(false);

        // User-owned documents.
        Long aliceDocument =
                insertDocument("Alice vector document", "alice");

        Long bobDocument =
                insertDocument("Bob private document", "bob");

        Long aliceOtherProfileDocument =
                insertDocument("Alice other profile", "alice");

        Long aliceLegacyDocument =
                insertDocument("Alice legacy document", "alice");

        Long bobLegacyDocument =
                insertDocument("Bob legacy document", "bob");

        // System-owned documents.
        Long systemVectorDocument =
                insertDocument("System vector document", "system");

        Long systemLegacyDocument =
                insertDocument("System legacy document", "system");

        // Vector-backed chunks.
        Long aliceNear =
                insertChunk(aliceDocument, "Alice near vector");

        Long bobNear =
                insertChunk(bobDocument, "Bob near vector");

        Long aliceWrongProfile =
                insertChunk(aliceOtherProfileDocument, "Alice wrong profile");

        Long systemNear =
                insertChunk(systemVectorDocument, "System near vector");

        setEmbedding(aliceNear, activeProfileId, vector(1.0f, 0.0f));
        setEmbedding(bobNear, activeProfileId, vector(1.0f, 0.0f));
        setEmbedding(
                aliceWrongProfile,
                otherProfileId,
                vector(1.0f, 0.0f)
        );
        setEmbedding(systemNear, activeProfileId, vector(1.0f, 0.0f));

        // Legacy chunks deliberately retain NULL pgvector embeddings.
        Long aliceLegacy =
                insertChunk(aliceLegacyDocument, "Alice legacy content");

        Long bobLegacy =
                insertChunk(bobLegacyDocument, "Bob legacy content");

        Long systemLegacy =
                insertChunk(systemLegacyDocument, "System legacy content");

        String queryVector = vector(1.0f, 0.0f);

        // 1. User vector retrieval: ownership and profile filtering,
        // nearest-first ranking, and projection mapping.
        List<VectorRetrievalCandidate> userVectors =
                repository.findNearestUserChunks(
                        "alice", activeProfileId, queryVector, 10
                );

        assertEquals(1, userVectors.size());
        assertEquals(aliceNear, userVectors.get(0).getChunkId());
        assertEquals(aliceDocument, userVectors.get(0).getDocumentId());
        assertEquals(
                "Alice vector document",
                userVectors.get(0).getDocumentTitle()
        );
        assertEquals(
                "Alice near vector",
                userVectors.get(0).getContent()
        );
        assertEquals(
                1.0,
                userVectors.get(0).getVectorScore(),
                0.000001
        );

        // 2. Legacy user retrieval: only NULL-vector chunks for that user.
        List<VectorRetrievalCandidate> userLegacy =
                repository.findLegacyUserChunks("alice", 10);

        assertEquals(1, userLegacy.size());
        assertEquals(aliceLegacy, userLegacy.get(0).getChunkId());
        assertEquals(
                aliceLegacyDocument,
                userLegacy.get(0).getDocumentId()
        );
        assertEquals(
                "Alice legacy content",
                userLegacy.get(0).getContent()
        );
        assertEquals(
                0.0,
                userLegacy.get(0).getVectorScore(),
                0.000001
        );

        // 3. System vector retrieval: only system-owned vectors matching
        // the requested profile.
        List<VectorRetrievalCandidate> systemVectors =
                repository.findNearestSystemChunks(
                        activeProfileId, queryVector, 10
                );

        assertEquals(1, systemVectors.size());
        assertEquals(systemNear, systemVectors.get(0).getChunkId());
        assertEquals(
                systemVectorDocument,
                systemVectors.get(0).getDocumentId()
        );
        assertEquals(
                "System near vector",
                systemVectors.get(0).getContent()
        );
        assertEquals(
                1.0,
                systemVectors.get(0).getVectorScore(),
                0.000001
        );

        // 4. System legacy retrieval: only system-owned NULL-vector chunks.
        List<VectorRetrievalCandidate> systemLegacyResults =
                repository.findLegacySystemChunks(10);

        assertEquals(1, systemLegacyResults.size());
        assertEquals(
                systemLegacy,
                systemLegacyResults.get(0).getChunkId()
        );
        assertEquals(
                systemLegacyDocument,
                systemLegacyResults.get(0).getDocumentId()
        );
        assertEquals(
                "System legacy content",
                systemLegacyResults.get(0).getContent()
        );
        assertEquals(
                0.0,
                systemLegacyResults.get(0).getVectorScore(),
                0.000001
        );

        // Explicitly prove that foreign and wrong-profile candidates
        // did not leak into Alice's vector or legacy results.
        assertFalse(userVectors.stream()
                .anyMatch(candidate ->
                        candidate.getChunkId().equals(bobNear)));

        assertFalse(userVectors.stream()
                .anyMatch(candidate ->
                        candidate.getChunkId().equals(aliceWrongProfile)));

        assertFalse(userLegacy.stream()
                .anyMatch(candidate ->
                        candidate.getChunkId().equals(bobLegacy)));
    }

    @Test
    void retrievesRealLocalEmbeddingsThroughHybridServiceWithOwnershipIsolation() {
        Long activeProfileId = insertProfile(true);

        // Create native-vector documents in three ownership scopes.
        Long aliceDocument =
                insertDocument("Alice Spring Security", "alice");

        Long bobDocument =
                insertDocument("Bob Spring Security", "bob");

        Long systemDocument =
                insertDocument("System Spring Security", "system");

        // Create legacy documents in the same three ownership scopes.
        Long aliceLegacyDocument =
                insertDocument("Alice legacy security notes", "alice");

        Long bobLegacyDocument =
                insertDocument("Bob legacy private notes", "bob");

        Long systemLegacyDocument =
                insertDocument("System legacy security guide", "system");

        String aliceContent =
                "Spring Boot security authentication authorization";

        String bobContent =
                "Spring Boot security authentication private Bob material";

        String systemContent =
                "Spring Boot security authentication configuration guide";

        String aliceLegacyContent =
                "Spring Boot security legacy authentication notes";

        String bobLegacyContent =
                "Spring Boot security private Bob legacy material";

        String systemLegacyContent =
                "Spring Boot security legacy configuration guide";

        // Insert native-vector chunks.
        Long aliceChunk = insertChunk(aliceDocument, aliceContent);
        Long bobChunk = insertChunk(bobDocument, bobContent);
        Long systemChunk = insertChunk(systemDocument, systemContent);

        // Generate actual embeddings using the production local service.
        setNativeEmbedding(aliceChunk, activeProfileId, aliceContent);
        setNativeEmbedding(bobChunk, activeProfileId, bobContent);
        setNativeEmbedding(systemChunk, activeProfileId, systemContent);

        // Insert legacy chunks. Do not assign native pgvector embeddings.
        Long aliceLegacyChunk =
                insertChunk(aliceLegacyDocument, aliceLegacyContent);

        Long bobLegacyChunk =
                insertChunk(bobLegacyDocument, bobLegacyContent);

        Long systemLegacyChunk =
                insertChunk(systemLegacyDocument, systemLegacyContent);

        // Invoke the real hybrid retrieval service directly.
        List<HybridRetrievalService.ScoredChunk> results =
                hybridRetrievalService.retrieveTopK(
                        "Spring Boot security authentication",
                        10,
                        "alice"
                );

        // Alice's native-vector document must be retrieved.
        assertTrue(results.stream()
                .anyMatch(result ->
                        result.chunkId().equals(aliceChunk)));

        // Bob's private native-vector document must never leak.
        assertFalse(results.stream()
                .anyMatch(result ->
                        result.chunkId().equals(bobChunk)));

        // System-owned native-vector knowledge is included.
        assertTrue(results.stream()
                .anyMatch(result ->
                        result.chunkId().equals(systemChunk)));

        // Alice's legacy chunk must be retrieved by fallback.
        assertTrue(results.stream()
                .anyMatch(result ->
                        result.chunkId().equals(aliceLegacyChunk)));

        // System-owned legacy knowledge must also be retrieved.
        assertTrue(results.stream()
                .anyMatch(result ->
                        result.chunkId().equals(systemLegacyChunk)));

        // Bob's private legacy chunk must never leak.
        assertFalse(results.stream()
                .anyMatch(result ->
                        result.chunkId().equals(bobLegacyChunk)));

        // Verify meaningful native-vector and hybrid scores.
        HybridRetrievalService.ScoredChunk aliceResult =
                results.stream()
                        .filter(result ->
                                result.chunkId().equals(aliceChunk))
                        .findFirst()
                        .orElseThrow();

        assertTrue(aliceResult.vectorScore() > 0.0);
        assertTrue(aliceResult.lexicalScore() > 0.0);
        assertTrue(aliceResult.hybridScore() > 0.0);

        // Verify legacy fallback scores.
        HybridRetrievalService.ScoredChunk aliceLegacyResult =
                results.stream()
                        .filter(result ->
                                result.chunkId().equals(aliceLegacyChunk))
                        .findFirst()
                        .orElseThrow();

        assertEquals(
                0.0,
                aliceLegacyResult.vectorScore(),
                0.000001
        );
        assertTrue(aliceLegacyResult.lexicalScore() > 0.0);
        assertTrue(aliceLegacyResult.hybridScore() > 0.0);
    }

    private Long insertProfile(boolean active) {
        return jdbcTemplate.queryForObject("""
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
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                RETURNING id
                """,
                Long.class,
                "local",
                "signed-feature-hash",
                "v1",
                768,
                "LOCAL_FEATURE_HASH",
                "LOCAL_FEATURE_HASH",
                "L2",
                active
        );
    }

    private Long insertDocument(String title, String uploadedBy) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO knowledge_documents (
                    title,
                    content_type,
                    chunk_count,
                    uploaded_by,
                    created_at
                )
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)
                RETURNING id
                """,
                Long.class,
                title,
                "text/plain",
                1,
                uploadedBy
        );
    }

    private Long insertChunk(Long documentId, String content) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO document_chunks (
                    document_id,
                    chunk_index,
                    content,
                    embedding_csv
                )
                VALUES (?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                documentId,
                0,
                content,
                "legacy-test-vector"
        );
    }

    private void setEmbedding(
            Long chunkId,
            Long profileId,
            String embedding
    ) {
        int updated = jdbcTemplate.update("""
                UPDATE document_chunks
                SET embedding = CAST(? AS vector),
                    embedding_profile_id = ?
                WHERE id = ?
                """,
                embedding,
                profileId,
                chunkId
        );

        assertEquals(1, updated);
    }

    private String vector(float first, float second) {
        float[] values = new float[768];
        Arrays.fill(values, 0.0f);
        values[0] = first;
        values[1] = second;

        StringJoiner joiner = new StringJoiner(",", "[", "]");

        for (float value : values) {
            joiner.add(Float.toString(value));
        }

        return joiner.toString();
    }

    private void setNativeEmbedding(
            Long chunkId,
            Long profileId,
            String content
    ) {
        float[] embedding = localEmbeddingService.embed(content);

        String pgVector =
                localEmbeddingService.serializePgVector(embedding);

        int updated = jdbcTemplate.update("""
                UPDATE document_chunks
                SET embedding = CAST(? AS vector),
                    embedding_profile_id = ?
                WHERE id = ?
                """,
                pgVector,
                profileId,
                chunkId
        );

        assertEquals(1, updated);
    }
}
