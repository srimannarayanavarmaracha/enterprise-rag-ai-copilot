package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.KnowledgeDocument;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface KnowledgeDocumentRepository
        extends JpaRepository<KnowledgeDocument, Long> {

    List<KnowledgeDocument> findAllByOrderByCreatedAtDesc();

    List<KnowledgeDocument> findAllByUploadedByOrderByCreatedAtDesc(
            String uploadedBy
    );

    @Query("""
            SELECT d
            FROM KnowledgeDocument d
            WHERE d.uploadedBy = :uploadedBy
            ORDER BY d.createdAt DESC, d.id DESC
            """)
    List<KnowledgeDocument> findPageByUploadedBy(
            @Param("uploadedBy") String uploadedBy,
            Pageable pageable
    );

    @Query("""
            SELECT d
            FROM KnowledgeDocument d
            ORDER BY d.createdAt DESC, d.id DESC
            """)
    List<KnowledgeDocument> findPageOfAll(Pageable pageable);

    Optional<KnowledgeDocument> findByIdAndUploadedBy(
            Long id,
            String uploadedBy
    );
}