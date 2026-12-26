package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.domain.EmbeddingProfile;
import com.srimannarayana.rag.domain.KnowledgeDocument;
import com.srimannarayana.rag.exception.PayloadTooLargeException;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.atomic.AtomicLong;

import org.mockito.ArgumentCaptor;

class DocumentIngestionServiceTest {

    private final KnowledgeDocumentRepository documentRepository =
            mock(KnowledgeDocumentRepository.class);
    private final DocumentChunkRepository chunkRepository =
            mock(DocumentChunkRepository.class);
    private final HybridRetrievalService retrievalService =
            mock(HybridRetrievalService.class);
    private final LocalEmbeddingService localEmbeddingService =
            mock(LocalEmbeddingService.class);
    private final EmbeddingProfileService embeddingProfileService =
            mock(EmbeddingProfileService.class);
    private final EmbeddingProfile activeProfile =
            mock(EmbeddingProfile.class);
    private final AtomicLong chunkIdSequence = new AtomicLong();
    private final BoundedPdfTextExtractor pdfTextExtractor =
            mock(BoundedPdfTextExtractor.class);

    private final DocumentIngestionService ingestionService =
            new DocumentIngestionService(
                    documentRepository,
                    chunkRepository,
                    new TextChunker(),
                    retrievalService,
                    localEmbeddingService,
                    embeddingProfileService,
                    testLimits(),
                    pdfTextExtractor,
                    new IngestionCapacityLimiter(testLimits()),
                    new PdfIngestionLimiter(testLimits())
            );

    @BeforeEach
    void configureEmbeddingMocks() {
        when(documentRepository.save(any(KnowledgeDocument.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        when(activeProfile.getId()).thenReturn(1L);
        when(embeddingProfileService.requireActiveLocalProfile())
                .thenReturn(activeProfile);

        float[] testVector = new float[768];
        testVector[0] = 1.0f;

        when(localEmbeddingService.embed(anyString()))
                .thenReturn(testVector);
        when(localEmbeddingService.serializePgVector(any(float[].class)))
                .thenReturn("[1.0" + ",0.0".repeat(767) + "]");
        when(retrievalService.serializeVector(any(float[].class)))
                .thenReturn("0.5");

        when(chunkRepository.save(any(DocumentChunk.class)))
                .thenAnswer(invocation -> {
                    DocumentChunk chunk = invocation.getArgument(0);
                    ReflectionTestUtils.setField(
                            chunk, "id", chunkIdSequence.incrementAndGet());
                    return chunk;
                });

        when(chunkRepository.persistNativeEmbedding(
                anyLong(), anyLong(), anyString()))
                .thenReturn(1);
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
        verify(localEmbeddingService, times(500)).embed(anyString());
        verify(chunkRepository, times(500)).persistNativeEmbedding(
                anyLong(), anyLong(), anyString());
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
                retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    @Test
    void enforcesUtf8ChunkByteLimitBeforeEmbeddingOrPersistence() {
        assertThrows(PayloadTooLargeException.class,
                () -> ingestionService.ingestRawText(
                        "large-token.txt", "x".repeat(8193), "owner@example.test"));
        verifyNoInteractions(documentRepository, chunkRepository, retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    @Test
    void acceptsChunkAtUtf8ByteLimit() {
        KnowledgeDocument document = ingestionService.ingestRawText(
                "boundary-token.txt", "x".repeat(8192), "owner@example.test");
        assertEquals(1, document.getChunkCount());
        verify(localEmbeddingService).embed("x".repeat(8192));
    }

    @Test
    void measuresChunkBoundaryUsingUtf8Bytes() {
        String exact = "\u00E9".repeat(4096);
        assertEquals(8192, exact.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(1, ingestionService.ingestRawText(
                "multibyte-boundary.txt", exact, "owner@example.test")
                .getChunkCount());

        String over = exact + "a";
        assertThrows(PayloadTooLargeException.class,
                () -> ingestionService.ingestRawText(
                        "multibyte-over.txt", over, "owner@example.test"));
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
                retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    @Test
    void rejectedPdfDoesNotReachEmbeddingOrPersistence() throws Exception {
        when(pdfTextExtractor.extract(any(Path.class), anyInt(), anyLong()))
                .thenThrow(new PayloadTooLargeException("PDF limit exceeded"));
        MockMultipartFile file = new MockMultipartFile(
                "file", "limited.pdf", "application/pdf",
                "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));

        assertThrows(PayloadTooLargeException.class,
                () -> ingestionService.ingestFile(file, "owner@example.test"));
        verifyNoInteractions(documentRepository, chunkRepository, retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    @Test
    void releasesIngestionAndPdfPermitsAfterExtractionFailure() throws Exception {
        RagLimitsProperties limits = new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, 262144, 500, 15728640, 500,
                        8192, 1, 1, 120, 25),
                new RagLimitsProperties.Http(
                        2097152, 15728640, 16777216, 1),
                new RagLimitsProperties.Chat(512, 4, 16384)
        );

        DocumentIngestionService limitedService =
                new DocumentIngestionService(
                        documentRepository,
                        chunkRepository,
                        new TextChunker(),
                        retrievalService,
                        localEmbeddingService,
                        embeddingProfileService,
                        limits,
                        pdfTextExtractor,
                        new IngestionCapacityLimiter(limits),
                        new PdfIngestionLimiter(limits)
                );

        when(pdfTextExtractor.extract(any(Path.class), anyInt(), anyLong()))
                .thenThrow(new PayloadTooLargeException("PDF limit exceeded"))
                .thenReturn("valid PDF content");

        MockMultipartFile firstFile = new MockMultipartFile(
                "file", "first.pdf", "application/pdf",
                "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));

        assertThrows(
                PayloadTooLargeException.class,
                () -> limitedService.ingestFile(firstFile, "owner@example.test")
        );

        MockMultipartFile secondFile = new MockMultipartFile(
                "file", "second.pdf", "application/pdf",
                "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));

        KnowledgeDocument document =
                limitedService.ingestFile(secondFile, "owner@example.test");

        assertNotNull(document);
        verify(pdfTextExtractor, times(2))
                .extract(any(Path.class), anyInt(), anyLong());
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

    @Test
    void acceptsTitleAt255UnicodeCodePointsIncludingSupplementaryCharacters() {
        String emoji = new String(Character.toChars(0x1F600));
        String title = emoji.repeat(255);

        KnowledgeDocument document = ingestionService.ingestRawText(
                title,
                "small document",
                "owner@example.test"
        );

        assertEquals(255, document.getTitle().codePointCount(0,
                document.getTitle().length()));
    }

    @Test
    void acceptsFilenameAt255CodePointsWithSupplementaryCharacters()
            throws Exception {
        String emoji = new String(Character.toChars(0x1F600));
        String filename = emoji.repeat(251) + ".txt";
        MockMultipartFile file = new MockMultipartFile(
                "file", filename, "text/plain", "valid content".getBytes(
                        StandardCharsets.UTF_8));

        KnowledgeDocument document = ingestionService.ingestFile(
                file, "owner@example.test");

        assertEquals(255, document.getTitle().codePointCount(
                0, document.getTitle().length()));
    }

    @Test
    void rejectsTitleAt256CodePointsBeforeEmbeddingOrPersistence() {
        assertThrows(IllegalArgumentException.class,
                () -> ingestionService.ingestRawText(
                        "x".repeat(256), "small document", "owner@example.test"));

        verifyNoInteractions(documentRepository, chunkRepository, retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    @Test
    void rejectsUnpairedHighAndLowSurrogatesInTitle() {
        for (String invalid : new String[]{
                String.valueOf((char) 0xD800),
                String.valueOf((char) 0xDC00)}) {
            assertThrows(IllegalArgumentException.class,
                    () -> ingestionService.ingestRawText(
                            invalid, "small document", "owner@example.test"));
        }
        verifyNoInteractions(documentRepository, chunkRepository, retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    @Test
    void acceptsValidUtf8TextFile() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "valid-ÃƒÂ©.txt", "text/plain",
                "cafÃƒÂ© content".getBytes(StandardCharsets.UTF_8));

        KnowledgeDocument document = ingestionService.ingestFile(
                file, "owner@example.test");

        assertNotNull(document);
        verify(localEmbeddingService).embed("cafÃƒÂ© content");
    }

    @Test
    void rejectsMalformedAndTruncatedUtf8BeforeEmbeddingOrPersistence() {
        for (byte[] invalid : new byte[][]{
                {(byte) 0xC3, 0x28},
                {(byte) 0xE2, (byte) 0x82}}) {
            MockMultipartFile file = new MockMultipartFile(
                    "file", "invalid.txt", "text/plain", invalid);
            assertThrows(IllegalArgumentException.class,
                    () -> ingestionService.ingestFile(file, "owner@example.test"));
        }
        verifyNoInteractions(documentRepository, chunkRepository, retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    @Test
    void rejectsFilenameOverLimitBeforeReadingFile() throws Exception {
        MockMultipartFile file = mock(MockMultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("x".repeat(256) + ".txt");

        assertThrows(IllegalArgumentException.class,
                () -> ingestionService.ingestFile(file, "owner@example.test"));
        verify(file, org.mockito.Mockito.never()).getBytes();
        verifyNoInteractions(documentRepository, chunkRepository, retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    @Test
    void rejectsUnpairedSurrogatesInFilenameBeforeReadingFile() throws Exception {
        for (char surrogate : new char[]{(char) 0xD800, (char) 0xDC00}) {
            MockMultipartFile file = mock(MockMultipartFile.class);
            when(file.isEmpty()).thenReturn(false);
            when(file.getOriginalFilename()).thenReturn(
                    String.valueOf(surrogate) + ".txt");

            assertThrows(IllegalArgumentException.class,
                    () -> ingestionService.ingestFile(file, "owner@example.test"));
            verify(file, org.mockito.Mockito.never()).getBytes();
        }
        verifyNoInteractions(documentRepository, chunkRepository, retrievalService,
                localEmbeddingService,
                embeddingProfileService);
    }

    private String words(int count) {
        return "word ".repeat(count - 1) + "word";
    }

    private static RagLimitsProperties testLimits() {
        return new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, 262144, 500, 15728640, 500, 8192, 4, 2, 120, 25),
                new RagLimitsProperties.Http(2097152, 15728640, 16777216, 2),
                new RagLimitsProperties.Chat(512, 4, 16384)
        );
    }

    @Test
    void rejectsRawTextAboveConfiguredByteLimit() {
        String oversizedContent = "x".repeat(262_145);

        PayloadTooLargeException exception =
                org.junit.jupiter.api.Assertions.assertThrows(
                        PayloadTooLargeException.class,
                        () -> ingestionService.ingestRawText(
                                "oversized.txt",
                                oversizedContent,
                                "owner@example.test"
                        )
                );

        if (exception.getMessage() == null
                || !exception.getMessage().contains("Raw-text content")) {
            throw new AssertionError(
                    "Expected the raw-text byte limit to reject the content"
            );
        }
    }

    @Test
    void rejectsOversizedTxtBeforeReadingFileBytes() throws Exception {
        org.springframework.web.multipart.MultipartFile file =
                org.mockito.Mockito.mock(
                        org.springframework.web.multipart.MultipartFile.class
                );

        org.mockito.Mockito.when(file.isEmpty()).thenReturn(false);
        org.mockito.Mockito.when(file.getOriginalFilename())
                .thenReturn("oversized.txt");
        org.mockito.Mockito.when(file.getContentType())
                .thenReturn("text/plain");
        org.mockito.Mockito.when(file.getSize())
                .thenReturn(262_145L);

        org.junit.jupiter.api.Assertions.assertThrows(
                PayloadTooLargeException.class,
                () -> ingestionService.ingestFile(
                        file,
                        "owner@example.test"
                )
        );

        org.mockito.Mockito.verify(
                file,
                org.mockito.Mockito.never()
        ).getBytes();
    }
}
