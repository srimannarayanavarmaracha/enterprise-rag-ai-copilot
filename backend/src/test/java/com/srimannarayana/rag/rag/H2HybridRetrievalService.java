package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.repository.DocumentChunkRepository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * H2-only retrieval adapter for application integration tests.
 *
 * PostgreSQL pgvector retrieval is exercised separately by the
 * PostgreSQL Testcontainers integration tests.
 */
@Component
@Primary
@Profile("test")
public class H2HybridRetrievalService extends HybridRetrievalService {

    private static final int MAX_CANDIDATES_PER_SCOPE = 100;

    private final DocumentChunkRepository repository;

    public H2HybridRetrievalService(
            DocumentChunkRepository repository,
            LocalEmbeddingService localEmbeddingService,
            EmbeddingProfileService embeddingProfileService
    ) {
        super(repository, localEmbeddingService, embeddingProfileService);
        this.repository = repository;
    }

    @Override
    public List<ScoredChunk> retrieveTopK(
            String query,
            int topK,
            String username
    ) {
        if (query == null || query.isBlank()
                || username == null || username.isBlank()
                || topK <= 0) {
            return List.of();
        }

        Set<String> queryTerms = tokenize(query);
        List<DocumentChunk> candidates = new ArrayList<>();

        candidates.addAll(repository.findRecentUserChunks(
                username,
                PageRequest.of(0, MAX_CANDIDATES_PER_SCOPE)
        ));

        if (!"system".equals(username)) {
            candidates.addAll(repository.findRecentSystemChunks(
                    PageRequest.of(0, MAX_CANDIDATES_PER_SCOPE)
            ));
        }

        return candidates.stream()
                .map(chunk -> score(chunk, queryTerms))
                .sorted(
                        Comparator.comparingDouble(
                                ScoredChunk::hybridScore
                        ).reversed()
                                .thenComparing(ScoredChunk::chunkId)
                )
                .limit(topK)
                .toList();
    }

    private ScoredChunk score(
            DocumentChunk chunk,
            Set<String> queryTerms
    ) {
        Set<String> documentTerms = tokenize(chunk.getContent());

        double lexicalScore = 0.0;

        if (!queryTerms.isEmpty() && !documentTerms.isEmpty()) {
            long matches = queryTerms.stream()
                    .filter(documentTerms::contains)
                    .count();

            lexicalScore = (double) matches / queryTerms.size();
        }

        double vectorScore = 0.0;
        double hybridScore = 0.35 * lexicalScore;

        return new ScoredChunk(
                chunk.getId(),
                chunk.getDocument().getId(),
                chunk.getDocument().getTitle(),
                chunk.getChunkIndex(),
                chunk.getContent(),
                hybridScore,
                vectorScore,
                lexicalScore
        );
    }

    private Set<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }

        return Arrays.stream(
                        text.toLowerCase(Locale.ROOT)
                                .split("[^\\p{L}\\p{N}]+")
                )
                .filter(token -> !token.isBlank())
                .collect(Collectors.toSet());
    }
}