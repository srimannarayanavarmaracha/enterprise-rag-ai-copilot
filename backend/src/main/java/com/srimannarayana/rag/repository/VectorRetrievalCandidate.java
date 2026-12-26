package com.srimannarayana.rag.repository;

/**
 * Read-only projection returned by native PostgreSQL retrieval queries.
 */
public interface VectorRetrievalCandidate {

    Long getChunkId();

    Long getDocumentId();

    String getDocumentTitle();

    Integer getChunkIndex();

    String getContent();

    Double getVectorScore();
}
