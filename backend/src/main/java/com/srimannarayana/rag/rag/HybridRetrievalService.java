
package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.repository.DocumentChunkRepository;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

@Service
public class HybridRetrievalService {

    private static final int LOCAL_DIM = 64;
    private static final int MAX_CANDIDATES_PER_SCOPE = 100;

    private static final double VECTOR_WEIGHT = 0.65;
    private static final double LEXICAL_WEIGHT = 0.35;

    private final DocumentChunkRepository chunkRepository;
    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;

    public record ScoredChunk(
            Long chunkId,
            Long documentId,
            String documentTitle,
            int chunkIndex,
            String content,
            double hybridScore,
            double vectorScore,
            double lexicalScore
    ) {}

    public HybridRetrievalService(
            DocumentChunkRepository chunkRepository,
            ObjectProvider<EmbeddingModel> embeddingModelProvider
    ) {
        this.chunkRepository = chunkRepository;
        this.embeddingModelProvider = embeddingModelProvider;
    }

    /**
     * Generates an embedding using the configured Spring AI model.
     * Uses deterministic local feature hashing if no model is available
     * or the configured model fails.
     */
    public float[] embed(String text) {
        if (text == null || text.isBlank()) {
            return new float[LOCAL_DIM];
        }

        EmbeddingModel model = embeddingModelProvider.getIfAvailable();

        if (model != null) {
            try {
                return model.embed(text);
            } catch (Exception ignored) {
                // Use local feature hashing when the embedding model fails.
            }
        }

        return localHashEmbedding(text);
    }

    public String serializeVector(float[] vector) {
        if (vector == null || vector.length == 0) {
            throw new IllegalArgumentException(
                    "Embedding vector cannot be null or empty"
            );
        }

        StringBuilder sb = new StringBuilder(vector.length * 8);

        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }

            sb.append(String.format(Locale.ROOT, "%.5f", vector[i]));
        }

        return sb.toString();
    }

    public float[] deserializeVector(String csv) {
        if (csv == null || csv.isBlank()) {
            return new float[0];
        }

        try {
            String[] parts = csv.split(",");
            float[] vector = new float[parts.length];

            for (int i = 0; i < parts.length; i++) {
                vector[i] = Float.parseFloat(parts[i].trim());
            }

            return vector;
        } catch (NumberFormatException exception) {
            return new float[0];
        }
    }

    /**
     * Retrieves the highest-scoring chunks belonging to the authenticated
     * user, together with globally shared system-owned chunks.
     *
     * Private chunks belonging to other users are never loaded.
     */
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

        Pageable candidateLimit =
                PageRequest.of(0, MAX_CANDIDATES_PER_SCOPE);

        List<DocumentChunk> visibleChunks =
                new java.util.ArrayList<>(MAX_CANDIDATES_PER_SCOPE * 2);

        visibleChunks.addAll(
                chunkRepository.findRecentUserChunks(
                        username,
                        candidateLimit
                )
        );

        // Avoid loading the same scope twice if the authenticated username
        // happens to be the reserved system owner.
        if (!"system".equals(username)) {
            visibleChunks.addAll(
                    chunkRepository.findRecentSystemChunks(candidateLimit)
            );
        }

        if (visibleChunks.isEmpty()) {
            return List.of();
        }

        float[] queryVector = embed(query);
        Set<String> queryTerms = tokenize(query);

        return visibleChunks.stream()
                .map(chunk -> {
                    float[] chunkVector =
                            deserializeVector(chunk.getEmbeddingCsv());

                    double vectorScore =
                            cosineSimilarity(queryVector, chunkVector);

                    double lexicalScore =
                            lexicalOverlapScore(
                                    queryTerms,
                                    tokenize(chunk.getContent())
                            );

                    double hybridScore =
                            (VECTOR_WEIGHT * vectorScore)
                                    + (LEXICAL_WEIGHT * lexicalScore);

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
                })
                .sorted(
                        Comparator.comparingDouble(
                                ScoredChunk::hybridScore
                        ).reversed()
                )
                .limit(topK)
                .toList();
    }

    private float[] localHashEmbedding(String text) {
        float[] vector = new float[LOCAL_DIM];

        for (String token : tokenize(text)) {
            int bucket = Math.floorMod(token.hashCode(), LOCAL_DIM);
            vector[bucket] += 1.0f;

            if (token.length() >= 4) {
                int bigramBucket = Math.floorMod(
                        token.substring(0, 4).hashCode(),
                        LOCAL_DIM
                );

                vector[bigramBucket] += 0.5f;
            }
        }

        double norm = 0.0;

        for (float value : vector) {
            norm += value * value;
        }

        double denominator = Math.sqrt(norm);

        if (denominator > 0) {
            for (int i = 0; i < vector.length; i++) {
                vector[i] = (float) (vector[i] / denominator);
            }
        }

        return vector;
    }

    private double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null
                || a.length == 0
                || b.length == 0
                || a.length != b.length) {
            return 0.0;
        }

        double dotProduct = 0.0;
        double normA = 0.0;
        double normB = 0.0;

        for (int i = 0; i < a.length; i++) {
            dotProduct += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }

        double denominator = Math.sqrt(normA) * Math.sqrt(normB);

        if (denominator == 0.0) {
            return 0.0;
        }

        return Math.max(0.0, dotProduct / denominator);
    }

    private double lexicalOverlapScore(
            Set<String> queryTerms,
            Set<String> documentTerms
    ) {
        if (queryTerms.isEmpty() || documentTerms.isEmpty()) {
            return 0.0;
        }

        long matches = queryTerms.stream()
                .filter(documentTerms::contains)
                .count();

        return (double) matches / queryTerms.size();
    }

    private Set<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }

        return Arrays.stream(
                        text.toLowerCase(Locale.ROOT)
                                .split("[^a-z0-9]+")
                )
                .filter(token -> token.length() > 1)
                .collect(Collectors.toSet());
    }
}
