
package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.KnowledgeDocument;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KnowledgeDocumentRepository
        extends JpaRepository<KnowledgeDocument, Long> {

    List<KnowledgeDocument> findAllByOrderByCreatedAtDesc();

    List<KnowledgeDocument> findAllByUploadedByOrderByCreatedAtDesc(
            String uploadedBy
    );

    Optional<KnowledgeDocument> findByIdAndUploadedBy(
            Long id,
            String uploadedBy
    );
}
