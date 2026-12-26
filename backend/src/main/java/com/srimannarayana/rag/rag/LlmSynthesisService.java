
package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.rag.HybridRetrievalService.ScoredChunk;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
public class LlmSynthesisService {

    private static final String INSUFFICIENT_INFORMATION =
        "I couldn't find sufficiently relevant information in the knowledge base to answer this question. Please ingest relevant documentation or try rephrasing your question.";

    private static final Set<String> STOP_WORDS = Set.of(
        "a", "an", "and", "are", "as", "at", "be", "been", "being",
        "but", "by", "can", "could", "did", "do", "does", "for",
        "from", "had", "has", "have", "how", "i", "in", "into",
        "is", "it", "its", "may", "might", "of", "on", "or",
        "our", "should", "that", "the", "their", "them", "there",
        "these", "this", "those", "to", "us", "was", "we", "were",
        "what", "when", "where", "which", "who", "why", "will",
        "with", "would", "you", "your"
    );

    private final ObjectProvider<ChatModel> chatModelProvider;

    public record RagAnswer(
        String answer,
        String provider,
        long retrievalLatencyMs,
        double topMatchScore,
        List<Citation> citations
    ) {}

    public record Citation(
        int index,
        Long documentId,
        String documentTitle,
        int chunkIndex,
        double score,
        String snippet
    ) {}

    public LlmSynthesisService(ObjectProvider<ChatModel> chatModelProvider) {
        this.chatModelProvider = chatModelProvider;
    }

    public RagAnswer synthesize(
        String question,
        List<ScoredChunk> retrieved,
        long retrievalLatencyMs
    ) {
        double topScore = retrieved.isEmpty()
            ? 0.0
            : retrieved.get(0).hybridScore();

        if (retrieved.isEmpty()) {
            return new RagAnswer(
                "No matching knowledge base chunks were found for your query. Please ingest a document first.",
                "local-grounded-fallback",
                retrievalLatencyMs,
                0.0,
                List.of()
            );
        }

        ChatModel model = chatModelProvider.getIfAvailable();

        if (model != null) {
            try {
                List<Citation> citations = createCitations(retrieved);

                String contextBlock = IntStream.range(0, retrieved.size())
                    .mapToObj(i -> "[" + (i + 1) + "] (" +
                        retrieved.get(i).documentTitle() + "): " +
                        retrieved.get(i).content())
                    .collect(Collectors.joining("\n\n"));

                String response = ChatClient.create(model)
                    .prompt()
                    .system("""
                        You are an Enterprise Technical Knowledge Copilot.
                        Answer ONLY using the provided context chunks. Cite sources inline using [1], [2], etc.
                        If the context does not contain the answer, state that clearly.
                        """)
                    .user("Context:\n" + contextBlock +
                        "\n\nQuestion: " + question)
                    .call()
                    .content();

                return new RagAnswer(
                    response,
                    "spring-ai-llm",
                    retrievalLatencyMs,
                    topScore,
                    citations
                );
            } catch (Exception ignored) {
                // Fall back safely if the external LLM is unavailable.
            }
        }

        List<ScoredChunk> relevantChunks =
            filterRelevantChunks(question, retrieved);

        if (relevantChunks.isEmpty()) {
            return new RagAnswer(
                INSUFFICIENT_INFORMATION,
                "local-grounded-fallback",
                retrievalLatencyMs,
                0.0,
                List.of()
            );
        }

        List<Citation> citations = createCitations(relevantChunks);

        StringBuilder grounded = new StringBuilder();
        grounded.append(
            "Based on the retrieved enterprise knowledge chunks:\n\n"
        );

        for (int i = 0; i < relevantChunks.size(); i++) {
            ScoredChunk chunk = relevantChunks.get(i);

            grounded.append("- [").append(i + 1).append("] **")
                .append(chunk.documentTitle())
                .append("** (chunk #")
                .append(chunk.chunkIndex())
                .append("): ")
                .append(chunk.content())
                .append("\n");
        }

        return new RagAnswer(
            grounded.toString().trim(),
            "local-grounded-fallback",
            retrievalLatencyMs,
            relevantChunks.get(0).hybridScore(),
            citations
        );
    }

    private List<ScoredChunk> filterRelevantChunks(
        String question,
        List<ScoredChunk> retrieved
    ) {
        Set<String> queryTerms = meaningfulTerms(question);

        if (queryTerms.isEmpty()) {
            return List.of();
        }

        Set<String> matchedTerms = retrieved.stream()
            .flatMap(chunk -> meaningfulTerms(chunk.content()).stream())
            .filter(queryTerms::contains)
            .collect(Collectors.toSet());

        int requiredMatches = Math.min(2, queryTerms.size());

        if (matchedTerms.size() < requiredMatches) {
            return List.of();
        }

        return retrieved.stream()
            .filter(chunk -> meaningfulTerms(chunk.content())
                .stream()
                .anyMatch(queryTerms::contains))
            .toList();
    }

    private Set<String> meaningfulTerms(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }

        return Arrays.stream(
                text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")
            )
            .filter(token -> token.length() > 1)
            .filter(token -> !STOP_WORDS.contains(token))
            .collect(Collectors.toSet());
    }

    private List<Citation> createCitations(List<ScoredChunk> chunks) {
        return IntStream.range(0, chunks.size())
            .mapToObj(i -> {
                ScoredChunk chunk = chunks.get(i);

                String snippet = chunk.content().length() > 220
                    ? chunk.content().substring(0, 220) + "..."
                    : chunk.content();

                return new Citation(
                    i + 1,
                    chunk.documentId(),
                    chunk.documentTitle(),
                    chunk.chunkIndex(),
                    chunk.hybridScore(),
                    snippet
                );
            })
            .toList();
    }
}
