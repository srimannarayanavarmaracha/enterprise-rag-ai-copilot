
package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.domain.KnowledgeDocument;
import com.srimannarayana.rag.exception.PayloadTooLargeException;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.core.io.ByteArrayResource;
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
    private final RagLimitsProperties limits;

    public DocumentIngestionService(
            KnowledgeDocumentRepository documentRepository,
            DocumentChunkRepository chunkRepository,
            TextChunker chunker,
            HybridRetrievalService retrievalService,
            RagLimitsProperties limits
    ) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.chunker = chunker;
        this.retrievalService = retrievalService;
        this.limits = limits;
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
        validateOwner(uploadedBy);

        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Document title is required");
        }

        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Document content is required");
        }

        return persistDocument(
                title.trim(),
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

        validateOwner(uploadedBy);

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Please select a non-empty file");
        }

        String originalFilename = file.getOriginalFilename();

        if (originalFilename == null || originalFilename.isBlank()) {
            throw new IllegalArgumentException("File name is required");
        }

        String filename = originalFilename.trim();

        // Prevent directory traversal and path-based filenames.
        if (filename.contains("/") || filename.contains("\\")
                || filename.equals(".") || filename.equals("..")) {
            throw new IllegalArgumentException("Invalid file name");
        }

        String normalizedFilename = filename.toLowerCase(Locale.ROOT);

        String contentType = file.getContentType();

        byte[] fileBytes = file.getBytes();

        String extractedText;

        if (normalizedFilename.endsWith(".pdf")) {

            if (contentType != null
                    && !contentType.isBlank()
                    && !PDF_CONTENT_TYPE.equalsIgnoreCase(contentType)) {
                throw new IllegalArgumentException(
                        "Invalid PDF content type"
                );
            }

            if (!hasPdfSignature(fileBytes)) {
                throw new IllegalArgumentException(
                        "The uploaded file is not a valid PDF"
                );
            }

            PagePdfDocumentReader pdfReader =
                    new PagePdfDocumentReader(
                            new ByteArrayResource(fileBytes)
                    );

            List<Document> pages = pdfReader.get();

            extractedText = pages.stream()
                    .map(Document::getText)
                    .reduce((first, second) -> first + "\n" + second)
                    .orElse("");

            contentType = PDF_CONTENT_TYPE;

        } else if (normalizedFilename.endsWith(".txt")) {

            if (contentType != null
                    && !contentType.isBlank()
                    && !TEXT_CONTENT_TYPE.equalsIgnoreCase(contentType)) {
                throw new IllegalArgumentException(
                        "Invalid text file content type"
                );
            }

            extractedText = new String(
                    fileBytes,
                    StandardCharsets.UTF_8
            );

            contentType = TEXT_CONTENT_TYPE;

        } else {
            throw new IllegalArgumentException(
                    "Unsupported file format. Only PDF and TXT files are allowed"
            );
        }

        return persistDocument(
                filename,
                contentType,
                extractedText,
                uploadedBy
        );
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

        KnowledgeDocument document = new KnowledgeDocument();

        document.setTitle(title);
        document.setContentType(contentType);
        document.setChunkCount(chunks.size());
        document.setUploadedBy(uploadedBy);

        KnowledgeDocument savedDocument =
                documentRepository.save(document);

        for (int i = 0; i < chunks.size(); i++) {

            String chunkText = chunks.get(i);

            float[] vector = retrievalService.embed(chunkText);

            DocumentChunk chunk = new DocumentChunk();

            chunk.setDocument(savedDocument);
            chunk.setChunkIndex(i);
            chunk.setContent(chunkText);
            chunk.setEmbeddingCsv(
                    retrievalService.serializeVector(vector)
            );

            chunkRepository.save(chunk);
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
}
