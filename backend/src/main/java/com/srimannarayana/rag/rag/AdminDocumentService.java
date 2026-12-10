
package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.KnowledgeDocument;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminDocumentService {

    private final KnowledgeDocumentRepository documentRepository;
    private final DocumentChunkRepository chunkRepository;

    public AdminDocumentService(
            KnowledgeDocumentRepository documentRepository,
            DocumentChunkRepository chunkRepository
    ) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
    }

    @Transactional(readOnly = true)
    public KnowledgeDocument findDocumentById(Long id) {

        validateDocumentId(id);

        return documentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Document not found"
                ));
    }

    @Transactional
    public void deleteDocument(Long id) {

        validateDocumentId(id);

        KnowledgeDocument document = documentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Document not found"
                ));

        // Delete dependent records before deleting the parent document.
        chunkRepository.deleteByDocumentId(document.getId());

        documentRepository.delete(document);
    }

    private void validateDocumentId(Long id) {

        if (id == null || id <= 0) {
            throw new IllegalArgumentException(
                    "Invalid document ID"
            );
        }
    }
}
