package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.rag.HybridRetrievalService;
import com.srimannarayana.rag.rag.LlmSynthesisService;
import com.srimannarayana.rag.rag.LlmSynthesisService.RagAnswer;
import com.srimannarayana.rag.exception.ChatCapacityException;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class ChatQuestionValidationTest {

    private final HybridRetrievalService retrieval =
            mock(HybridRetrievalService.class);
    private final LlmSynthesisService synthesis =
            mock(LlmSynthesisService.class);
    private final Authentication authentication = mock(Authentication.class);
    private ExecutorService streamExecutor;
    private ChatController controller;

    @BeforeEach
    void setUp() {
        streamExecutor = Executors.newVirtualThreadPerTaskExecutor();
        controller = new ChatController(
                retrieval,
                synthesis,
                limits(),
                new ChatCapacityLimiter(limits()),
                streamExecutor
        );

        when(authentication.isAuthenticated()).thenReturn(true);
        when(authentication.getName()).thenReturn("user@example.test");
        when(retrieval.retrieveTopK(anyString(), anyInt(), anyString()))
                .thenReturn(List.of());
        when(synthesis.synthesize(anyString(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(answer());
    }

    @AfterEach
    void tearDown() {
        streamExecutor.close();
    }

    @Test
    void acceptsJsonQuestionAt512CodePoints() {
        controller.ask(new ChatController.AskRequest("x".repeat(512), 3),
                authentication);
        verify(retrieval).retrieveTopK("x".repeat(512), 3, "user@example.test");
    }

    @Test
    void rejectsOverLimitAndMalformedJsonQuestionsBeforeRetrieval() {
        for (String question : new String[]{
                "x".repeat(513), new String(Character.toChars(0x1F600)).repeat(513), " \t ",
                String.valueOf((char) 0xD800), String.valueOf((char) 0xDC00),
                null}) {
            assertThrows(IllegalArgumentException.class,
                    () -> controller.ask(new ChatController.AskRequest(question, 3),
                            authentication));
        }
        verifyNoInteractions(retrieval, synthesis);
    }

    @Test
    void acceptsSseQuestionAt512SupplementaryCodePoints() {
        String question = new String(Character.toChars(0x1F600)).repeat(512);
        SseEmitter emitter = controller.stream(question, 3, authentication);
        assertNotNull(emitter);
        verify(retrieval, timeout(3000))
                .retrieveTopK(question, 3, "user@example.test");
    }

    @Test
    void rejectsOverLimitAndMalformedSseQuestionsBeforeRetrieval() {
        for (String question : new String[]{
                "x".repeat(513), new String(Character.toChars(0x1F600)).repeat(513), "",
                String.valueOf((char) 0xD800), String.valueOf((char) 0xDC00),
                null}) {
            assertThrows(IllegalArgumentException.class,
                    () -> controller.stream(question, 3, authentication));
        }
        verifyNoInteractions(retrieval, synthesis);
    }

    @Test
    void rejectsChatRequestWhenCapacityIsExhausted() {
        RagLimitsProperties restrictedLimits = limits(1);
        ChatCapacityLimiter restrictedLimiter =
                new ChatCapacityLimiter(restrictedLimits);

        ChatController restrictedController = new ChatController(
                retrieval,
                synthesis,
                restrictedLimits,
                restrictedLimiter,
                streamExecutor
        );

        try (ChatCapacityLimiter.Permit occupied =
                     restrictedLimiter.acquire()) {

            assertThrows(
                    ChatCapacityException.class,
                    () -> restrictedController.ask(
                            new ChatController.AskRequest("test question", 3),
                            authentication
                    )
            );
        }

        verifyNoInteractions(retrieval, synthesis);
    }

    private static RagAnswer answer() {
        return new RagAnswer("ok", "test", 0, 0, List.of());
    }

    private static RagLimitsProperties limits() {
        return limits(4);
    }

    private static RagLimitsProperties limits(int maxConcurrentRequests) {
        return new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, 262144, 500, 15728640, 500, 8192, 4, 2, 120, 25),
                new RagLimitsProperties.Http(
                        2097152, 15728640, 16777216, 2),
                new RagLimitsProperties.Chat(512, maxConcurrentRequests, 16384)
        );
    }
}
