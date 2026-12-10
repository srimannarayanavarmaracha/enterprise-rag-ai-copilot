
package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.DocumentChunk;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DocumentChunkRepository
        extends JpaRepository<DocumentChunk, Long> {

    @Query("""
            SELECT c
            FROM DocumentChunk c
            JOIN FETCH c.document d
            WHERE d.uploadedBy = :username
               OR d.uploadedBy = 'system'
            """)
    List<DocumentChunk> findAllVisibleToUserWithDocument(
            @Param("username") String username
    );

    List<DocumentChunk> findByDocumentIdOrderByChunkIndexAsc(
            Long documentId
    );

    void deleteByDocumentId(Long documentId);
}
