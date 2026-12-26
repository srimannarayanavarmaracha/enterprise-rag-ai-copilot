
package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.domain.EmbeddingProfile;
import com.srimannarayana.rag.domain.KnowledgeDocument;
import com.srimannarayana.rag.exception.PayloadTooLargeException;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentIngestionService {

    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final String TEXT_CONTENT_TYPE = "text/plain";

    private final KnowledgeDocumentRepository documentRepository;
    private final DocumentChunkRepository chunkRepository;
    private final TextChunker chunker;
    private final HybridRetrievalService retrievalService;
    private final LocalEmbeddingService localEmbeddingService;
    private final EmbeddingProfileService embeddingProfileService;
    private final RagLimitsProperties limits;
    private final BoundedPdfTextExtractor pdfTextExtractor;
    private final IngestionCapacityLimiter ingestionCapacityLimiter;
    private final PdfIngestionLimiter pdfIngestionLimiter;

    public DocumentIngestionService(
            KnowledgeDocumentRepository documentRepository,
            DocumentChunkRepository chunkRepository,
            TextChunker chunker,
            HybridRetrievalService retrievalService,
            LocalEmbeddingService localEmbeddingService,
            EmbeddingProfileService embeddingProfileService,
            RagLimitsProperties limits,
            BoundedPdfTextExtractor pdfTextExtractor,
            IngestionCapacityLimiter ingestionCapacityLimiter,
            PdfIngestionLimiter pdfIngestionLimiter
    ) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.chunker = chunker;
        this.retrievalService = retrievalService;
        this.localEmbeddingService = localEmbeddingService;
        this.embeddingProfileService = embeddingProfileService;
        this.limits = limits;
        this.pdfTextExtractor = pdfTextExtractor;
        this.ingestionCapacityLimiter = ingestionCapacityLimiter;
        this.pdfIngestionLimiter = pdfIngestionLimiter;
    }

    // =========================
    // TEXT DOCUMENT INGESTION
    // =========================

    @Transactional
    public KnowledgeDocument ingestRawText(
            String title,
            String content,
            String uploadedBy
    ) {
        try (IngestionCapacityLimiter.Permit ignored =
                     ingestionCapacityLimiter.acquire()) {
            return ingestRawTextWithinPermit(title, content, uploadedBy);
        }
    }

    private KnowledgeDocument ingestRawTextWithinPermit(
            String title,
            String content,
            String uploadedBy
    ) {
        validateOwner(uploadedBy);

        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Document title is required");
        }

        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Document content is required");
        }

        validateRawTextByteLimit(
                utf8ByteLengthUpTo(
                        content,
                        limits.ingestion().maxRawTextBytes()
                )
        );

        String normalizedTitle = title.trim();
        validateDocumentName(normalizedTitle);

        return persistDocument(
                normalizedTitle,
                TEXT_CONTENT_TYPE,
                content,
                uploadedBy
        );
    }

    // =========================
    // FILE DOCUMENT INGESTION
    // =========================

    @Transactional
    public KnowledgeDocument ingestFile(
            MultipartFile file,
            String uploadedBy
    ) throws IOException {
        try (IngestionCapacityLimiter.Permit ignored =
                     ingestionCapacityLimiter.acquire()) {
            return ingestFileWithinPermit(file, uploadedBy);
        }
    }

    private KnowledgeDocument ingestFileWithinPermit(
            MultipartFile file,
            String uploadedBy
    ) throws IOException {

        validateOwner(uploadedBy);

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Please select a non-empty file");
        }

        String originalFilename = file.getOriginalFilename();

        if (originalFilename == null || originalFilename.isBlank()) {
            throw new IllegalArgumentException("File name is required");
        }

        String filename = originalFilename.trim();

        // Validate before reading or parsing the potentially large file.
        validateDocumentName(filename);

        // Prevent directory traversal and path-based filenames.
        if (filename.contains("/") || filename.contains("\\")
                || filename.equals(".") || filename.equals("..")) {
            throw new IllegalArgumentException("Invalid file name");
        }

        String normalizedFilename = filename.toLowerCase(Locale.ROOT);

        if (file.getSize() > limits.http().multipartMaxFileBytes()) {
            throw new PayloadTooLargeException(
                    "Uploaded file exceeds the configured size limit");
        }

        String contentType = file.getContentType();

        if (normalizedFilename.endsWith(".pdf")) {

            if (contentType != null
                    && !contentType.isBlank()
                    && !PDF_CONTENT_TYPE.equalsIgnoreCase(contentType)) {
                throw new IllegalArgumentException(
                        "Invalid PDF content type"
                );
            }

            return ingestPdfFile(file, filename, uploadedBy);

        } else if (normalizedFilename.endsWith(".txt")) {

            if (contentType != null
                    && !contentType.isBlank()
                    && !TEXT_CONTENT_TYPE.equalsIgnoreCase(contentType)) {
                throw new IllegalArgumentException(
                        "Invalid text file content type"
                );
            }

            // Reject oversized text files before allocating their byte array.
            validateRawTextByteLimit(file.getSize());

            byte[] fileBytes = file.getBytes();

            // Defensive check against the actual bytes read.
            validateRawTextByteLimit(fileBytes.length);

            String extractedText;
            try {
                extractedText = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(fileBytes))
                        .toString();
            } catch (CharacterCodingException exception) {
                throw new IllegalArgumentException(
                        "Text file must contain valid UTF-8"
                );
            }

            return persistDocument(
                    filename,
                    TEXT_CONTENT_TYPE,
                    extractedText,
                    uploadedBy
            );

        } else {
            throw new IllegalArgumentException(
                    "Unsupported file format. Only PDF and TXT files are allowed"
            );
        }
    }

    private KnowledgeDocument ingestPdfFile(
            MultipartFile file,
            String filename,
            String uploadedBy
    ) throws IOException {
        try (PdfIngestionLimiter.Permit ignored = pdfIngestionLimiter.acquire();
             TemporaryPdfFile temporaryPdf = TemporaryPdfFile.create()) {

            file.transferTo(temporaryPdf.path().toFile());

            try (InputStream input = Files.newInputStream(temporaryPdf.path())) {
                if (!hasPdfSignature(input.readNBytes(5))) {
                    throw new IllegalArgumentException(
                            "The uploaded file is not a valid PDF");
                }
            }

            String extractedText;
            try {
                extractedText = pdfTextExtractor.extract(
                        temporaryPdf.path(),
                        limits.ingestion().maxPdfPages(),
                        limits.ingestion().maxExtractedTextBytes());
            } catch (IOException exception) {
                throw new IllegalArgumentException(
                        "The uploaded PDF is invalid or unreadable");
            }

            return persistDocument(
                    filename,
                    PDF_CONTENT_TYPE,
                    extractedText,
                    uploadedBy);
        } catch (UncheckedIOException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new IllegalArgumentException(
                    "The uploaded PDF is invalid or unreadable");
        }
    }

    // =========================
    // DOCUMENT DELETION
    // =========================

    @Transactional
    public void deleteDocument(Long id, String uploadedBy) {

        validateOwner(uploadedBy);

        if (id == null || id <= 0) {
            throw new IllegalArgumentException("Invalid document ID");
        }

        KnowledgeDocument document = documentRepository
                .findByIdAndUploadedBy(id, uploadedBy)
                .orElseThrow(() ->
                        new IllegalArgumentException("Document not found")
                );

        chunkRepository.deleteByDocumentId(document.getId());

        documentRepository.delete(document);
    }

    // =========================
    // DOCUMENT PERSISTENCE
    // =========================

    private KnowledgeDocument persistDocument(
            String title,
            String contentType,
            String text,
            String uploadedBy
    ) {

        validateOwner(uploadedBy);
        UnicodeInputValidator.requireWellFormed(text, "Document content");

        int chunkSizeWords = limits.ingestion().chunkSizeWords();
        int chunkOverlapWords = limits.ingestion().chunkOverlapWords();

        long chunkCount = chunker.countChunks(
                text,
                chunkSizeWords,
                chunkOverlapWords
        );

        if (chunkCount > limits.ingestion().maxChunks()) {
            throw new PayloadTooLargeException(
                    "Document exceeds the maximum of "
                            + limits.ingestion().maxChunks() + " chunks"
            );
        }

        List<String> chunks = chunker.chunk(
                text,
                chunkSizeWords,
                chunkOverlapWords
        );

        if (chunks.isEmpty()) {
            throw new IllegalArgumentException(
                    "Document contains no extractable text"
            );
        }

        long maximumChunkBytes = limits.ingestion().maxChunkBytes();

        for (String chunk : chunks) {
            if (utf8ByteLengthUpTo(chunk, maximumChunkBytes)
                    > maximumChunkBytes) {
                throw new PayloadTooLargeException(
                        "Document contains a chunk exceeding the configured byte limit");
            }
        }

        // Resolve the profile only after all input and resource-limit checks.
        // This implementation uses local deterministic feature hashing only.
        EmbeddingProfile activeProfile =
                embeddingProfileService.requireActiveLocalProfile();

        Long profileId = activeProfile.getId();
        if (profileId == null) {
            throw new IllegalStateException(
                    "The active embedding profile has no database ID");
        }

        KnowledgeDocument document = new KnowledgeDocument();
        document.setTitle(title);
        document.setContentType(contentType);
        document.setChunkCount(chunks.size());
        document.setUploadedBy(uploadedBy);

        KnowledgeDocument savedDocument =
                documentRepository.save(document);

        for (int i = 0; i < chunks.size(); i++) {
            String chunkText = chunks.get(i);
            float[] vector = localEmbeddingService.embed(chunkText);

            DocumentChunk chunk = new DocumentChunk();
            chunk.setDocument(savedDocument);
            chunk.setChunkIndex(i);
            chunk.setContent(chunkText);

            // Preserve the legacy CSV representation during migration.
            chunk.setEmbeddingCsv(
                    retrievalService.serializeVector(vector)
            );

            DocumentChunk savedChunk = chunkRepository.save(chunk);
            if (savedChunk == null || savedChunk.getId() == null) {
                throw new IllegalStateException(
                        "Persisted document chunk has no database ID");
            }

            // Vector and profile are written together to satisfy the V2 constraint.
            int updated = chunkRepository.persistNativeEmbedding(
                    savedChunk.getId(),
                    profileId,
                    localEmbeddingService.serializePgVector(vector)
            );

            if (updated != 1) {
                throw new IllegalStateException(
                        "Expected to persist one native embedding for chunk "
                                + savedChunk.getId() + ", updated rows: " + updated);
            }
        }

        return savedDocument;
    }

    // =========================
    // VALIDATION HELPERS
    // =========================

    private void validateOwner(String uploadedBy) {

        if (uploadedBy == null || uploadedBy.isBlank()) {
            throw new IllegalArgumentException(
                    "Authenticated document owner is required"
            );
        }
    }

    private void validateDocumentName(String name) {
        UnicodeInputValidator.requireWellFormedAndWithinCodePointLimit(
                name,
                limits.ingestion().maxTitleCodePoints(),
                "Document title or filename"
        );
    }

    private void validateRawTextByteLimit(long actualBytes) {
        long maximumBytes = limits.ingestion().maxRawTextBytes();

        if (actualBytes > maximumBytes) {
            throw new PayloadTooLargeException(
                    "Raw-text content exceeds the configured limit of "
                            + maximumBytes + " UTF-8 bytes"
            );
        }
    }

    private boolean hasPdfSignature(byte[] fileBytes) {

        if (fileBytes == null || fileBytes.length < 5) {
            return false;
        }

        return fileBytes[0] == '%'
                && fileBytes[1] == 'P'
                && fileBytes[2] == 'D'
                && fileBytes[3] == 'F'
                && fileBytes[4] == '-';
    }

    private long utf8ByteLengthUpTo(String value, long maximumBytes) {
        long bytes = 0;

        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);

            if (Character.isHighSurrogate(current)
                    && index + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(index + 1))) {
                bytes += 4;
                index++;
            } else if (Character.isSurrogate(current) || current <= 0x7f) {
                // Java's UTF-8 encoder replaces an unpaired surrogate with '?'.
                bytes++;
            } else if (current <= 0x7ff) {
                bytes += 2;
            } else {
                bytes += 3;
            }

            if (bytes > maximumBytes) {
                return bytes;
            }
        }

        return bytes;
    }

    private record TemporaryPdfFile(Path path) implements AutoCloseable {

        static TemporaryPdfFile create() throws IOException {
            return new TemporaryPdfFile(
                    Files.createTempFile("rag-pdf-ingestion-", ".pdf"));
        }

        @Override
        public void close() {
            try {
                Files.deleteIfExists(path);
            } catch (IOException exception) {
                throw new UncheckedIOException(
                        "Could not remove temporary PDF", exception);
            }
        }
    }
}
