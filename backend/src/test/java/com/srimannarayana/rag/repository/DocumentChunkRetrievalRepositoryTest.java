
package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.domain.KnowledgeDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("test")
class DocumentChunkRetrievalRepositoryTest {

    private static final int CHUNKS_PER_OWNER = 105;
    private static final int CANDIDATE_LIMIT = 100;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private DocumentChunkRepository repository;

    @Test
    void retrievesAtMostOneHundredChunksPerOwnershipScope() {
        persistChunks("alice", CHUNKS_PER_OWNER);
        persistChunks("bob", CHUNKS_PER_OWNER);
        persistChunks("system", CHUNKS_PER_OWNER);

        entityManager.flush();
        entityManager.clear();

        List<DocumentChunk> aliceChunks =
                repository.findRecentUserChunks(
                        "alice",
                        PageRequest.of(0, CANDIDATE_LIMIT)
                );

        List<DocumentChunk> systemChunks =
                repository.findRecentSystemChunks(
                        PageRequest.of(0, CANDIDATE_LIMIT)
                );

        assertEquals(CANDIDATE_LIMIT, aliceChunks.size());
        assertEquals(CANDIDATE_LIMIT, systemChunks.size());

        assertTrue(aliceChunks.stream()
                .allMatch(chunk ->
                        "alice".equals(
                                chunk.getDocument().getUploadedBy()
                        )
                ));

        assertTrue(systemChunks.stream()
                .allMatch(chunk ->
                        "system".equals(
                                chunk.getDocument().getUploadedBy()
                        )
                ));

        assertFalse(aliceChunks.stream()
                .anyMatch(chunk ->
                        "bob".equals(
                                chunk.getDocument().getUploadedBy()
                        )
                ));
    }

    @Test
    void userQueryDoesNotReturnSystemOrOtherUsersDocuments() {
        persistChunks("alice", 2);
        persistChunks("bob", 2);
        persistChunks("system", 2);

        entityManager.flush();
        entityManager.clear();

        List<DocumentChunk> results =
                repository.findRecentUserChunks(
                        "alice",
                        PageRequest.of(0, 100)
                );

        assertEquals(2, results.size());

        assertTrue(results.stream().allMatch(chunk ->
                "alice".equals(chunk.getDocument().getUploadedBy())
        ));
    }

    private void persistChunks(String owner, int count) {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setTitle(owner + " test document");
        document.setContentType("text/plain");
        document.setUploadedBy(owner);
        document.setChunkCount(count);

        entityManager.persist(document);

        List<DocumentChunk> chunks = new ArrayList<>();

        for (int index = 0; index < count; index++) {
            DocumentChunk chunk = new DocumentChunk();
            chunk.setDocument(document);
            chunk.setChunkIndex(index);
            chunk.setContent(owner + " private content " + index);
            chunk.setEmbeddingCsv("0.1,0.2,0.3");

            chunks.add(chunk);
        }

        for (DocumentChunk chunk : chunks) {
            entityManager.persist(chunk);
        }
    }
}
