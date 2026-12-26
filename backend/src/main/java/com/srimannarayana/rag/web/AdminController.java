package com.srimannarayana.rag.web;

import com.srimannarayana.rag.domain.KnowledgeDocument;
import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.domain.UserRole;
import com.srimannarayana.rag.rag.AdminDocumentService;
import com.srimannarayana.rag.rag.AdminUserService;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    public record UpdateRoleRequest(
            @NotNull UserRole role
    ) {}

    public record AdminUserResponse(
            Long id,
            String email,
            String fullName,
            UserRole role,
            Instant createdAt
    ) {
        public static AdminUserResponse from(UserAccount user) {
            return new AdminUserResponse(
                    user.getId(),
                    user.getEmail(),
                    user.getFullName(),
                    user.getRole(),
                    user.getCreatedAt()
            );
        }
    }

    public record AdminDocumentResponse(
            Long id,
            String title,
            String contentType,
            int chunkCount,
            String uploadedBy,
            Instant createdAt
    ) {
        public static AdminDocumentResponse from(
                KnowledgeDocument document
        ) {
            return new AdminDocumentResponse(
                    document.getId(),
                    document.getTitle(),
                    document.getContentType(),
                    document.getChunkCount(),
                    document.getUploadedBy(),
                    document.getCreatedAt()
            );
        }
    }

    private final AdminUserService adminUserService;
    private final AdminDocumentService adminDocumentService;
    private final KnowledgeDocumentRepository documentRepository;

    public AdminController(
            AdminUserService adminUserService,
            AdminDocumentService adminDocumentService,
            KnowledgeDocumentRepository documentRepository
    ) {
        this.adminUserService = adminUserService;
        this.adminDocumentService = adminDocumentService;
        this.documentRepository = documentRepository;
    }

    @GetMapping("/users")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public List<AdminUserResponse> getUsers() {
        return adminUserService.findAllUsers()
                .stream()
                .map(AdminUserResponse::from)
                .toList();
    }

    @PatchMapping("/users/{id}/role")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminUserResponse updateUserRole(
            @PathVariable Long id,
            @Valid @RequestBody UpdateRoleRequest request,
            java.security.Principal principal
    ) {
        UserAccount updatedUser = adminUserService.updateRole(
                id,
                request.role(),
                principal.getName()
        );

        return AdminUserResponse.from(updatedUser);
    }

    @GetMapping("/documents")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public List<AdminDocumentResponse> getAllDocuments(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page must be non-negative and size must be between 1 and 100"
            );
        }

        return documentRepository
                .findPageOfAll(PageRequest.of(page, size))
                .stream()
                .map(AdminDocumentResponse::from)
                .toList();
    }

    @GetMapping("/documents/{id}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminDocumentResponse getDocumentDetails(
            @PathVariable Long id
    ) {
        KnowledgeDocument document =
                adminDocumentService.findDocumentById(id);

        return AdminDocumentResponse.from(document);
    }

    @DeleteMapping("/documents/{id}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDocument(
            @PathVariable Long id
    ) {
        adminDocumentService.deleteDocument(id);
    }
}