
package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.DocumentChunk;
import java.util.List;
import org.springframework.data.domain.Pageable;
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
            ORDER BY d.createdAt DESC, c.chunkIndex ASC, c.id ASC
            """)
    List<DocumentChunk> findRecentUserChunks(
            @Param("username") String username,
            Pageable pageable
    );

    @Query("""
            SELECT c
            FROM DocumentChunk c
            JOIN FETCH c.document d
            WHERE d.uploadedBy = 'system'
            ORDER BY d.createdAt DESC, c.chunkIndex ASC, c.id ASC
            """)
    List<DocumentChunk> findRecentSystemChunks(Pageable pageable);

    List<DocumentChunk> findByDocumentIdOrderByChunkIndexAsc(
            Long documentId
    );

    void deleteByDocumentId(Long documentId);
}
