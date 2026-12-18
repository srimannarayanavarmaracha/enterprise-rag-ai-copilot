
package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.domain.KnowledgeDocument;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Pageable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class HybridRetrievalServiceTest {

    private DocumentChunkRepository repository;
    private ObjectProvider<EmbeddingModel> embeddingProvider;
    private HybridRetrievalService service;

    @BeforeEach
    void setUp() {
        repository = mock(DocumentChunkRepository.class);
        embeddingProvider = mock(ObjectProvider.class);

        service = new HybridRetrievalService(
                repository,
                embeddingProvider
        );
    }

    @Test
    void requestsAtMostOneHundredCandidatesPerOwnershipScope() {
        when(repository.findRecentUserChunks(
                eq("alice"), any(Pageable.class)
        )).thenReturn(List.of());

        when(repository.findRecentSystemChunks(
                any(Pageable.class)
        )).thenReturn(List.of());

        service.retrieveTopK("spring boot", 3, "alice");

        verify(repository).findRecentUserChunks(
                eq("alice"),
                argThat(pageable -> pageable.getPageSize() == 100
                        && pageable.getPageNumber() == 0)
        );

        verify(repository).findRecentSystemChunks(
                argThat(pageable -> pageable.getPageSize() == 100
                        && pageable.getPageNumber() == 0)
        );
    }

    @Test
    void returnsOnlyRequestedTopKResultsInHybridScoreOrder() {
        DocumentChunk matchingChunk =
                createChunk("spring boot security authentication");

        DocumentChunk unrelatedChunk =
                createChunk("gardening flowers and soil");

        when(repository.findRecentUserChunks(
                eq("alice"), any(Pageable.class)
        )).thenReturn(List.of(unrelatedChunk, matchingChunk));

        when(repository.findRecentSystemChunks(
                any(Pageable.class)
        )).thenReturn(List.of());

        List<HybridRetrievalService.ScoredChunk> results =
                service.retrieveTopK("spring boot security", 1, "alice");

        assertEquals(1, results.size());
        assertEquals(
                "spring boot security authentication",
                results.get(0).content()
        );

        assertTrue(results.get(0).hybridScore() >= 0.0);
        assertTrue(results.get(0).vectorScore() >= 0.0);
        assertTrue(results.get(0).lexicalScore() >= 0.0);
    }

    @Test
    void combinesUserAndSystemCandidates() {
        DocumentChunk userChunk =
                createChunk("user document about Java");

        DocumentChunk systemChunk =
                createChunk("system document about Spring");

        when(repository.findRecentUserChunks(
                eq("alice"), any(Pageable.class)
        )).thenReturn(List.of(userChunk));

        when(repository.findRecentSystemChunks(
                any(Pageable.class)
        )).thenReturn(List.of(systemChunk));

        List<HybridRetrievalService.ScoredChunk> results =
                service.retrieveTopK("Java Spring", 10, "alice");

        assertEquals(2, results.size());

        verify(repository).findRecentUserChunks(
                eq("alice"), any(Pageable.class)
        );

        verify(repository).findRecentSystemChunks(
                any(Pageable.class)
        );
    }

    @Test
    void doesNotQuerySystemScopeTwiceForSystemUsername() {
        when(repository.findRecentUserChunks(
                eq("system"), any(Pageable.class)
        )).thenReturn(List.of());

        service.retrieveTopK("system architecture", 3, "system");

        verify(repository).findRecentUserChunks(
                eq("system"), any(Pageable.class)
        );

        verify(repository, never()).findRecentSystemChunks(
                any(Pageable.class)
        );
    }

    @Test
    void returnsEmptyForInvalidRetrievalArguments() {
        assertAll(
                () -> assertTrue(
                        service.retrieveTopK(null, 3, "alice").isEmpty()
                ),
                () -> assertTrue(
                        service.retrieveTopK(" ", 3, "alice").isEmpty()
                ),
                () -> assertTrue(
                        service.retrieveTopK("query", 0, "alice").isEmpty()
                ),
                () -> assertTrue(
                        service.retrieveTopK("query", 3, null).isEmpty()
                ),
                () -> assertTrue(
                        service.retrieveTopK("query", 3, " ").isEmpty()
                )
        );

        verifyNoInteractions(repository);
    }

    private DocumentChunk createChunk(String content) {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setTitle("Test document");
        document.setContentType("text/plain");
        document.setUploadedBy("alice");

        DocumentChunk chunk = new DocumentChunk();
        chunk.setDocument(document);
        chunk.setChunkIndex(0);
        chunk.setContent(content);
        chunk.setEmbeddingCsv(
                service.serializeVector(service.embed(content))
        );

        return chunk;
    }
}
