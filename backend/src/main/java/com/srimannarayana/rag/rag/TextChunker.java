package com.srimannarayana.rag.rag;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Overlapping word-boundary text chunker preserving semantic context across chunk boundaries.
 */
@Component
public class TextChunker {

    public long countChunks(String text, int maxWords, int overlapWords) {
        if (text == null || text.isBlank()) {
            return 0;
        }

        validateChunkingParameters(maxWords, overlapWords);
        String normalized = normalize(text);
        if (normalized.isEmpty()) {
            return 1;
        }

        long wordCount = 1;
        for (int i = 0; i < normalized.length(); i++) {
            if (normalized.charAt(i) == ' ') {
                wordCount++;
            }
        }

        if (wordCount <= maxWords) {
            return 1;
        }

        long step = (long) maxWords - overlapWords;
        long wordsBeyondFirstChunk = wordCount - maxWords;
        return (wordsBeyondFirstChunk - 1) / step + 2;
    }

    public List<String> chunk(String text, int maxWords, int overlapWords) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        validateChunkingParameters(maxWords, overlapWords);
        String normalized = normalize(text);
        String[] words = normalized.split(" ");
        if (words.length <= maxWords) {
            return List.of(normalized);
        }

        int step = maxWords - overlapWords;
        List<String> chunks = new ArrayList<>();
        for (int start = 0; start < words.length; start += step) {
            int end = Math.min(words.length, start + maxWords);
            chunks.add(String.join(" ", java.util.Arrays.copyOfRange(words, start, end)));
            if (end == words.length) {
                break;
            }
        }
        return chunks;
    }

    private String normalize(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    private void validateChunkingParameters(
            int maxWords,
            int overlapWords
    ) {
        if (maxWords <= 0 || overlapWords < 0 || overlapWords >= maxWords) {
            throw new IllegalArgumentException(
                    "Chunk overlap must be non-negative and smaller than a positive chunk size"
            );
        }
    }
}
