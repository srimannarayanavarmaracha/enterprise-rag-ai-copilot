package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.EmbeddingProfile;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import com.srimannarayana.rag.repository.VectorRetrievalCandidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HybridRetrievalServiceTest {

    private DocumentChunkRepository repository;
    private LocalEmbeddingService localEmbeddingService;
    private EmbeddingProfileService embeddingProfileService;
    private EmbeddingProfile activeProfile;
    private HybridRetrievalService service;

    @BeforeEach
    void setUp() {
        repository = mock(DocumentChunkRepository.class);
        localEmbeddingService = mock(LocalEmbeddingService.class);
        embeddingProfileService = mock(EmbeddingProfileService.class);
        activeProfile = mock(EmbeddingProfile.class);

        when(activeProfile.getId()).thenReturn(7L);
        when(embeddingProfileService.requireActiveLocalProfile())
                .thenReturn(activeProfile);
        when(localEmbeddingService.embed(anyString()))
                .thenReturn(new float[768]);
        when(localEmbeddingService.serializePgVector(any(float[].class)))
                .thenReturn("[1.0" + ",0.0".repeat(767) + "]");

        service = new HybridRetrievalService(
                repository,
                localEmbeddingService,
                embeddingProfileService
        );
    }

    @Test
    void requestsAtMostOneHundredCandidatesPerOwnershipScope() {
        when(repository.findNearestUserChunks(
                eq("alice"), eq(7L), anyString(), eq(100)
        )).thenReturn(List.of());

        when(repository.findLegacyUserChunks(eq("alice"), eq(100)))
                .thenReturn(List.of());

        when(repository.findNearestSystemChunks(
                eq(7L), anyString(), eq(100)
        )).thenReturn(List.of());

        when(repository.findLegacySystemChunks(eq(100)))
                .thenReturn(List.of());

        service.retrieveTopK("spring boot", 3, "alice");

        verify(repository).findNearestUserChunks(
                eq("alice"), eq(7L), anyString(), eq(100)
        );
        verify(repository).findLegacyUserChunks("alice", 100);

        verify(repository).findNearestSystemChunks(
                eq(7L), anyString(), eq(100)
        );
        verify(repository).findLegacySystemChunks(100);
    }

    @Test
    void ranksCandidatesUsingPostgreSqlVectorScoreAndLexicalScore() {
        VectorRetrievalCandidate matching =
                candidate(1L, "spring boot security authentication", 0.80);

        VectorRetrievalCandidate unrelated =
                candidate(2L, "gardening flowers and soil", 0.95);

        when(repository.findNearestUserChunks(
                eq("alice"), eq(7L), anyString(), eq(100)
        )).thenReturn(List.of(unrelated, matching));

        when(repository.findLegacyUserChunks(eq("alice"), anyInt()))
                .thenReturn(List.of());

        when(repository.findNearestSystemChunks(
                eq(7L), anyString(), eq(100)
        )).thenReturn(List.of());

        when(repository.findLegacySystemChunks(anyInt()))
                .thenReturn(List.of());

        List<HybridRetrievalService.ScoredChunk> results =
                service.retrieveTopK("spring boot security", 1, "alice");

        assertEquals(1, results.size());
        assertEquals(1L, results.get(0).chunkId());
        assertEquals(
                "spring boot security authentication",
                results.get(0).content()
        );

        assertEquals(0.80, results.get(0).vectorScore(), 0.000001);
        assertEquals(1.0, results.get(0).lexicalScore(), 0.000001);
        assertEquals(0.87, results.get(0).hybridScore(), 0.000001);
    }

    @Test
    void fillsOnlyRemainingCandidateCapacityWithLegacyUserChunks() {
        List<VectorRetrievalCandidate> vectorCandidates = List.of(
                candidate(1L, "Java vector candidate", 0.8),
                candidate(2L, "Spring vector candidate", 0.7)
        );

        when(repository.findNearestUserChunks(
                eq("alice"), eq(7L), anyString(), eq(100)
        )).thenReturn(vectorCandidates);

        VectorRetrievalCandidate legacyCandidate =
                candidate(3L, "Java legacy candidate", 0.0);

        when(repository.findLegacyUserChunks(eq("alice"), eq(98)))
                .thenReturn(List.of(legacyCandidate));

        when(repository.findNearestSystemChunks(
                eq(7L), anyString(), eq(100)
        )).thenReturn(List.of());

        when(repository.findLegacySystemChunks(anyInt()))
                .thenReturn(List.of());

        List<HybridRetrievalService.ScoredChunk> results =
                service.retrieveTopK("Java", 10, "alice");

        assertEquals(3, results.size());

        verify(repository).findLegacyUserChunks("alice", 98);
    }

    @Test
    void combinesUserAndSystemCandidates() {
        VectorRetrievalCandidate userChunk =
                candidate(1L, "user document about Java", 0.8);

        VectorRetrievalCandidate systemChunk =
                candidate(2L, "system document about Spring", 0.7);

        when(repository.findNearestUserChunks(
                eq("alice"), eq(7L), anyString(), eq(100)
        )).thenReturn(List.of(userChunk));

        when(repository.findLegacyUserChunks(eq("alice"), anyInt()))
                .thenReturn(List.of());

        when(repository.findNearestSystemChunks(
                eq(7L), anyString(), eq(100)
        )).thenReturn(List.of(systemChunk));

        when(repository.findLegacySystemChunks(anyInt()))
                .thenReturn(List.of());

        List<HybridRetrievalService.ScoredChunk> results =
                service.retrieveTopK("Java Spring", 10, "alice");

        assertEquals(2, results.size());

        verify(repository).findNearestUserChunks(
                eq("alice"), eq(7L), anyString(), eq(100)
        );
        verify(repository).findNearestSystemChunks(
                eq(7L), anyString(), eq(100)
        );
    }

    @Test
    void doesNotQuerySystemScopeTwiceForSystemUsername() {
        when(repository.findNearestUserChunks(
                eq("system"), eq(7L), anyString(), eq(100)
        )).thenReturn(List.of());

        when(repository.findLegacyUserChunks(eq("system"), eq(100)))
                .thenReturn(List.of());

        service.retrieveTopK("system architecture", 3, "system");

        verify(repository).findNearestUserChunks(
                eq("system"), eq(7L), anyString(), eq(100)
        );
        verify(repository).findLegacyUserChunks("system", 100);

        verify(repository, never()).findNearestSystemChunks(
                anyLong(), anyString(), anyInt()
        );
        verify(repository, never()).findLegacySystemChunks(anyInt());
    }

    @Test
    void usesTheActiveProfileAndLocalQueryEmbedding() {
        when(repository.findNearestUserChunks(
                eq("alice"), eq(7L), anyString(), eq(100)
        )).thenReturn(List.of());

        when(repository.findLegacyUserChunks(eq("alice"), eq(100)))
                .thenReturn(List.of());

        when(repository.findNearestSystemChunks(
                eq(7L), anyString(), eq(100)
        )).thenReturn(List.of());

        when(repository.findLegacySystemChunks(eq(100)))
                .thenReturn(List.of());

        service.retrieveTopK("local query", 5, "alice");

        verify(embeddingProfileService).requireActiveLocalProfile();
        verify(localEmbeddingService).embed("local query");
        verify(localEmbeddingService).serializePgVector(any(float[].class));
    }

    @Test
    void returnsEmptyForInvalidRetrievalArgumentsWithoutCallingDependencies() {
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

        verifyNoInteractions(
                repository,
                localEmbeddingService,
                embeddingProfileService
        );
    }

    @Test
    void rejectsAnActiveProfileWithoutDatabaseId() {
        when(activeProfile.getId()).thenReturn(null);

        assertThrows(
                IllegalStateException.class,
                () -> service.retrieveTopK("query", 3, "alice")
        );

        verifyNoInteractions(repository, localEmbeddingService);
    }

    private VectorRetrievalCandidate candidate(
            Long chunkId,
            String content,
            double vectorScore
    ) {
        VectorRetrievalCandidate candidate =
                mock(VectorRetrievalCandidate.class);

        when(candidate.getChunkId()).thenReturn(chunkId);
        when(candidate.getDocumentId()).thenReturn(100L + chunkId);
        when(candidate.getDocumentTitle()).thenReturn("Test document");
        when(candidate.getChunkIndex()).thenReturn(0);
        when(candidate.getContent()).thenReturn(content);
        when(candidate.getVectorScore()).thenReturn(vectorScore);

        return candidate;
    }
}
