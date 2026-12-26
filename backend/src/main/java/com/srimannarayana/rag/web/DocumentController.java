
package com.srimannarayana.rag.web;

import com.srimannarayana.rag.domain.KnowledgeDocument;
import com.srimannarayana.rag.rag.DocumentIngestionService;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    public record TextDocumentRequest(
            @NotBlank String title,
            @NotBlank String content
    ) {}

    public record DocumentResponse(
            Long id,
            String title,
            int chunkCount,
            Instant createdAt
    ) {
        public static DocumentResponse from(KnowledgeDocument document) {
            return new DocumentResponse(
                    document.getId(),
                    document.getTitle(),
                    document.getChunkCount(),
                    document.getCreatedAt()
            );
        }
    }

    private final KnowledgeDocumentRepository documentRepository;
    private final DocumentIngestionService ingestionService;

    public DocumentController(
            KnowledgeDocumentRepository documentRepository,
            DocumentIngestionService ingestionService
    ) {
        this.documentRepository = documentRepository;
        this.ingestionService = ingestionService;
    }

    @GetMapping
    public List<DocumentResponse> listDocuments(
            Authentication authentication,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size
    ) {
        String user = getAuthenticatedUser(authentication);

        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page must be non-negative and size must be between 1 and 100"
            );
        }

        return documentRepository
                .findPageByUploadedBy(user, PageRequest.of(page, size))
                .stream()
                .map(DocumentResponse::from)
                .toList();
    }

    @PostMapping("/text")
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentResponse ingestText(
            @Valid @RequestBody TextDocumentRequest request,
            Authentication authentication
    ) {
        String user = getAuthenticatedUser(authentication);

        KnowledgeDocument document = ingestionService.ingestRawText(
                request.title(),
                request.content(),
                user
        );

        return DocumentResponse.from(document);
    }

    @PostMapping("/upload")
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentResponse uploadFile(
            @RequestParam("file") MultipartFile file,
            Authentication authentication
    ) throws IOException {
        String user = getAuthenticatedUser(authentication);

        KnowledgeDocument document = ingestionService.ingestFile(file, user);

        return DocumentResponse.from(document);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDocument(
            @PathVariable Long id,
            Authentication authentication
    ) {
        String user = getAuthenticatedUser(authentication);

        ingestionService.deleteDocument(id, user);
    }

    private String getAuthenticatedUser(
            Authentication authentication
    ) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {

            throw new AccessDeniedException(
                    "Authentication is required to access documents"
            );
        }

        String username = authentication.getName();

        if (username == null || username.isBlank()) {
            throw new AccessDeniedException(
                    "Authenticated user identity is missing"
            );
        }

        return username;
    }
}
