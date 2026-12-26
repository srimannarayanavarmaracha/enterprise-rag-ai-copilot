package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.DocumentChunk;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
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

    /**
     * Retrieves the nearest vectors belonging only to the requested user.
     * Ownership filtering occurs before PostgreSQL ranks and limits results.
     */
    @Query(value = """
            SELECT
                c.id AS "chunkId",
                d.id AS "documentId",
                d.title AS "documentTitle",
                c.chunk_index AS "chunkIndex",
                c.content AS "content",
                CAST(
                    1.0 - (c.embedding <=> CAST(:embedding AS vector))
                    AS double precision
                ) AS "vectorScore"
            FROM document_chunks c
            JOIN knowledge_documents d ON d.id = c.document_id
            WHERE d.uploaded_by = :username
              AND c.embedding IS NOT NULL
              AND c.embedding_profile_id = :profileId
            ORDER BY c.embedding <=> CAST(:embedding AS vector), c.id
            LIMIT :candidateLimit
            """, nativeQuery = true)
    List<VectorRetrievalCandidate> findNearestUserChunks(
            @Param("username") String username,
            @Param("profileId") Long profileId,
            @Param("embedding") String embedding,
            @Param("candidateLimit") int candidateLimit
    );

    /**
     * Retrieves legacy user chunks that have not yet received pgvector
     * embeddings. The caller supplies only the remaining candidate capacity.
     */
    @Query(value = """
            SELECT
                c.id AS "chunkId",
                d.id AS "documentId",
                d.title AS "documentTitle",
                c.chunk_index AS "chunkIndex",
                c.content AS "content",
                CAST(0.0 AS double precision) AS "vectorScore"
            FROM document_chunks c
            JOIN knowledge_documents d ON d.id = c.document_id
            WHERE d.uploaded_by = :username
              AND c.embedding IS NULL
            ORDER BY d.created_at DESC, c.chunk_index ASC, c.id ASC
            LIMIT :candidateLimit
            """, nativeQuery = true)
    List<VectorRetrievalCandidate> findLegacyUserChunks(
            @Param("username") String username,
            @Param("candidateLimit") int candidateLimit
    );

    @Query(value = """
            SELECT
                c.id AS "chunkId",
                d.id AS "documentId",
                d.title AS "documentTitle",
                c.chunk_index AS "chunkIndex",
                c.content AS "content",
                CAST(
                    1.0 - (c.embedding <=> CAST(:embedding AS vector))
                    AS double precision
                ) AS "vectorScore"
            FROM document_chunks c
            JOIN knowledge_documents d ON d.id = c.document_id
            WHERE d.uploaded_by = 'system'
              AND c.embedding IS NOT NULL
              AND c.embedding_profile_id = :profileId
            ORDER BY c.embedding <=> CAST(:embedding AS vector), c.id
            LIMIT :candidateLimit
            """, nativeQuery = true)
    List<VectorRetrievalCandidate> findNearestSystemChunks(
            @Param("profileId") Long profileId,
            @Param("embedding") String embedding,
            @Param("candidateLimit") int candidateLimit
    );

    @Query(value = """
            SELECT
                c.id AS "chunkId",
                d.id AS "documentId",
                d.title AS "documentTitle",
                c.chunk_index AS "chunkIndex",
                c.content AS "content",
                CAST(0.0 AS double precision) AS "vectorScore"
            FROM document_chunks c
            JOIN knowledge_documents d ON d.id = c.document_id
            WHERE d.uploaded_by = 'system'
              AND c.embedding IS NULL
            ORDER BY d.created_at DESC, c.chunk_index ASC, c.id ASC
            LIMIT :candidateLimit
            """, nativeQuery = true)
    List<VectorRetrievalCandidate> findLegacySystemChunks(
            @Param("candidateLimit") int candidateLimit
    );

    List<DocumentChunk> findByDocumentIdOrderByChunkIndexAsc(
            Long documentId
    );

    void deleteByDocumentId(Long documentId);

    /**
     * Atomically stores the pgvector value and its matching profile.
     * The caller must execute this inside the chunk ingestion transaction.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE document_chunks
            SET embedding = CAST(:embedding AS vector),
                embedding_profile_id = :profileId
            WHERE id = :chunkId
            """, nativeQuery = true)
    int persistNativeEmbedding(
            @Param("chunkId") Long chunkId,
            @Param("profileId") Long profileId,
            @Param("embedding") String embedding
    );
}
