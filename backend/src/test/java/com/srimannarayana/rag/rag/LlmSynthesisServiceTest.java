
package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.rag.HybridRetrievalService.ScoredChunk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.ChatOptions;

class LlmSynthesisServiceTest {

    private ObjectProvider<ChatModel> chatModelProvider;
    private LlmSynthesisService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        chatModelProvider = mock(ObjectProvider.class);
        when(chatModelProvider.getIfAvailable()).thenReturn(null);

        service = new LlmSynthesisService(chatModelProvider);
    }

    @Test
    void returnsRelevantChunksWithCitations() {
        ScoredChunk chunk = createChunk(
            "Enterprise RAG Copilot is a knowledge management application. " +
            "The backend uses Spring Boot."
        );

        var result = service.synthesize(
            "What technologies are used in Enterprise RAG Copilot?",
            List.of(chunk),
            25
        );

        assertEquals("local-grounded-fallback", result.provider());
        assertTrue(result.answer().contains("Spring Boot"));
        assertEquals(1, result.citations().size());
        assertEquals(1, result.citations().get(0).index());
    }

    @Test
    void abstainsWhenRetrievedChunksAreUnrelated() {
        ScoredChunk chunk = createChunk(
            "Enterprise RAG Copilot uses Spring Boot and PostgreSQL."
        );

        var result = service.synthesize(
            "What is the capital of France?",
            List.of(chunk),
            20
        );

        assertTrue(result.answer().contains(
            "couldn't find sufficiently relevant information"
        ));
        assertTrue(result.citations().isEmpty());
        assertEquals(0.0, result.topMatchScore());
    }

    @Test
    void ignoresStopwordsWhenCheckingRelevance() {
        ScoredChunk chunk = createChunk(
            "Spring Boot provides backend application functionality."
        );

        var result = service.synthesize(
            "What is the capital of France?",
            List.of(chunk),
            15
        );

        assertTrue(result.citations().isEmpty());
        assertTrue(result.answer().contains(
            "couldn't find sufficiently relevant information"
        ));
    }

    @Test
    void abstainsWhenQuestionContainsOnlyStopwords() {
        ScoredChunk chunk = createChunk(
            "Enterprise RAG Copilot uses Spring Boot."
        );

        var result = service.synthesize(
            "What is it?",
            List.of(chunk),
            10
        );

        assertTrue(result.citations().isEmpty());
        assertTrue(result.answer().contains(
            "couldn't find sufficiently relevant information"
        ));
    }

    @Test
    void preservesEmptyRetrievalBehavior() {
        var result = service.synthesize(
            "Explain Spring Boot",
            List.of(),
            5
        );

        assertTrue(result.answer().contains(
            "No matching knowledge base chunks"
        ));
        assertTrue(result.citations().isEmpty());
        assertEquals(0.0, result.topMatchScore());
    }

    @Test
    void usesChatModelWhenLlmSynthesisSucceeds() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions())
                .thenReturn(ChatOptions.builder().build());

        ChatResponse chatResponse = new ChatResponse(
                List.of(
                        new Generation(
                                new AssistantMessage(
                                        "Enterprise RAG Copilot uses Spring Boot [1]."
                                )
                        )
                )
        );

        when(chatModelProvider.getIfAvailable()).thenReturn(chatModel);
        when(chatModel.call(any(Prompt.class))).thenReturn(chatResponse);

        service = new LlmSynthesisService(chatModelProvider);

        ScoredChunk chunk = createChunk(
                "Enterprise RAG Copilot is built using Spring Boot."
        );

        var result = service.synthesize(
                "What technologies are used in Enterprise RAG Copilot?",
                List.of(chunk),
                25
        );

        assertEquals("spring-ai-llm", result.provider());
        assertTrue(result.answer().contains("Spring Boot"));
        assertEquals(1, result.citations().size());

        verify(chatModel).call(any(Prompt.class));
    }

    @Test
    void fallsBackWhenChatModelThrowsException() {
        ChatModel chatModel = mock(ChatModel.class);

        when(chatModel.getOptions())
                .thenReturn(ChatOptions.builder().build());

        when(chatModelProvider.getIfAvailable()).thenReturn(chatModel);

        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("Simulated Gemini failure"));

        service = new LlmSynthesisService(chatModelProvider);

        ScoredChunk chunk = createChunk(
                "Enterprise RAG Copilot is built using Spring Boot."
        );

        var result = service.synthesize(
                "What technologies are used in Enterprise RAG Copilot?",
                List.of(chunk),
                25
        );

        assertEquals("local-grounded-fallback", result.provider());
        assertTrue(result.answer().contains("Spring Boot"));
        assertEquals(1, result.citations().size());

        verify(chatModel).call(any(Prompt.class));
    }

    private ScoredChunk createChunk(String content) {
        return new ScoredChunk(
            1L,
            10L,
            "enterprise-rag-test.md",
            0,
            content,
            0.75,
            0.80,
            0.65
        );
    }
}
