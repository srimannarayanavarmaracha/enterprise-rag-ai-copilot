package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.domain.KnowledgeDocument;
import com.srimannarayana.rag.exception.PayloadTooLargeException;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import org.mockito.ArgumentCaptor;

class DocumentIngestionServiceTest {

    private final KnowledgeDocumentRepository documentRepository =
            mock(KnowledgeDocumentRepository.class);
    private final DocumentChunkRepository chunkRepository =
            mock(DocumentChunkRepository.class);
    private final HybridRetrievalService retrievalService =
            mock(HybridRetrievalService.class);

    private final DocumentIngestionService ingestionService =
            new DocumentIngestionService(
                    documentRepository,
                    chunkRepository,
                    new TextChunker(),
                    retrievalService,
                    testLimits()
            );

    @BeforeEach
    void configureEmbeddingMocks() {
        when(documentRepository.save(any(KnowledgeDocument.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(retrievalService.embed(anyString()))
                .thenReturn(new float[]{0.5f});
        when(retrievalService.serializeVector(any(float[].class)))
                .thenReturn("0.5");
    }

    @Test
    void acceptsDocumentAtMaximumChunkCount() {
        KnowledgeDocument document = ingestionService.ingestRawText(
                "exact-limit.txt",
                words(47_525),
                "owner@example.test"
        );

        assertEquals(500, document.getChunkCount());
        verify(documentRepository).save(any(KnowledgeDocument.class));
        verify(retrievalService, times(500)).embed(anyString());
        verify(chunkRepository, times(500)).save(any(DocumentChunk.class));
    }

    @Test
    void rejectsOverLimitBeforeEmbeddingOrPersistence() {
        assertThrows(
                PayloadTooLargeException.class,
                () -> ingestionService.ingestRawText(
                        "over-limit.txt",
                        words(47_526),
                        "owner@example.test"
                )
        );

        verifyNoInteractions(
                documentRepository,
                chunkRepository,
                retrievalService
        );
    }

    @Test
    void rejectsOverLimitTextFileBeforeEmbeddingOrPersistence()
            throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "over-limit.txt",
                "text/plain",
                words(47_526).getBytes(StandardCharsets.UTF_8)
        );

        assertThrows(
                PayloadTooLargeException.class,
                () -> ingestionService.ingestFile(file, "owner@example.test")
        );

        verifyNoInteractions(
                documentRepository,
                chunkRepository,
                retrievalService
        );
    }

    @Test
    void storesConfiguredChunkCountOnDocument() {
        ArgumentCaptor<KnowledgeDocument> documentCaptor =
                ArgumentCaptor.forClass(KnowledgeDocument.class);

        ingestionService.ingestRawText(
                "small.txt",
                "one short document",
                "owner@example.test"
        );

        verify(documentRepository).save(documentCaptor.capture());
        assertEquals(1, documentCaptor.getValue().getChunkCount());
    }

    private String words(int count) {
        return "word ".repeat(count - 1) + "word";
    }

    private static RagLimitsProperties testLimits() {
        return new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, 262144, 500, 15728640, 500, 120, 25),
                new RagLimitsProperties.Http(2097152),
                new RagLimitsProperties.Chat(512)
        );
    }
}
