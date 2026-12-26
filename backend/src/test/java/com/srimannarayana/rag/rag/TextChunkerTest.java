package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class TextChunkerTest {

    @Test
    void shouldSplitWithOverlapPreservingContext() {
        TextChunker chunker = new TextChunker();
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 50; i++) {
            sb.append("word").append(i).append(" ");
        }

        List<String> chunks = chunker.chunk(sb.toString(), 20, 5);
        assertEquals(3, chunks.size());
        assertTrue(chunks.get(0).endsWith("word20"));
        assertTrue(chunks.get(1).startsWith("word16"));
    }

    @Test
    void shouldReturnEmptyListForBlankInput() {
        TextChunker chunker = new TextChunker();
        assertTrue(chunker.chunk("   ", 20, 5).isEmpty());
        assertEquals(0, chunker.countChunks("   ", 20, 5));
    }

    @Test
    void shouldCountExactlyFiveHundredChunksAtConfiguredBoundary() {
        TextChunker chunker = new TextChunker();
        String content = words(47_525);

        assertEquals(500, chunker.countChunks(content, 120, 25));
        assertEquals(500, chunker.chunk(content, 120, 25).size());
    }

    @Test
    void shouldCountFiveHundredAndOneChunksImmediatelyAboveBoundary() {
        TextChunker chunker = new TextChunker();

        assertEquals(501, chunker.countChunks(words(47_526), 120, 25));
    }

    @Test
    void shouldRejectInvalidChunkingParameters() {
        TextChunker chunker = new TextChunker();

        assertThrows(IllegalArgumentException.class,
                () -> chunker.countChunks("content", 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> chunker.chunk("content", 120, 120));
    }

    private String words(int count) {
        return "word ".repeat(count - 1) + "word";
    }
}
