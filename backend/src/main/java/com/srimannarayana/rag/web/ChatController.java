
package com.srimannarayana.rag.web;

import com.srimannarayana.rag.rag.HybridRetrievalService;
import com.srimannarayana.rag.rag.HybridRetrievalService.ScoredChunk;
import com.srimannarayana.rag.rag.LlmSynthesisService;
import com.srimannarayana.rag.rag.LlmSynthesisService.RagAnswer;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/chat")
public class ChatController {

    public record AskRequest(
            @NotBlank String question,
            @Min(1) @Max(10) Integer topK
    ) {}

    private final HybridRetrievalService retrievalService;
    private final LlmSynthesisService synthesisService;

    private final ExecutorService streamExecutor =
            Executors.newVirtualThreadPerTaskExecutor();

    public ChatController(
            HybridRetrievalService retrievalService,
            LlmSynthesisService synthesisService
    ) {
        this.retrievalService = retrievalService;
        this.synthesisService = synthesisService;
    }

    @PostMapping("/ask")
    public RagAnswer ask(
            @Valid @RequestBody AskRequest request,
            Authentication authentication
    ) {
        String username = getAuthenticatedUser(authentication);

        int k = request.topK() != null ? request.topK() : 3;

        long start = System.nanoTime();

        List<ScoredChunk> chunks = retrievalService.retrieveTopK(
                request.question(),
                k,
                username
        );

        long latencyMs =
                (System.nanoTime() - start) / 1_000_000;

        return synthesisService.synthesize(
                request.question(),
                chunks,
                latencyMs
        );
    }

    @GetMapping(
            value = "/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public SseEmitter stream(
            @RequestParam @NotBlank String question,
            @RequestParam(defaultValue = "3") @Min(1) @Max(10) int topK,
            Authentication authentication
    ) {
        String username = getAuthenticatedUser(authentication);

        SseEmitter emitter = new SseEmitter(60_000L);

        streamExecutor.submit(() -> {
            try {
                long start = System.nanoTime();

                List<ScoredChunk> chunks = retrievalService.retrieveTopK(
                        question,
                        topK,
                        username
                );

                long latencyMs =
                        (System.nanoTime() - start) / 1_000_000;

                RagAnswer answer = synthesisService.synthesize(
                        question,
                        chunks,
                        latencyMs
                );

                emitter.send(
                        SseEmitter.event()
                                .name("citations")
                                .data(answer.citations())
                );

                String[] tokens = answer.answer().split("(?<=\\s)");

                for (String token : tokens) {
                    emitter.send(
                            SseEmitter.event()
                                    .name("token")
                                    .data(token)
                    );

                    Thread.sleep(15);
                }

                emitter.send(
                        SseEmitter.event()
                                .name("done")
                                .data(Map.of(
                                        "provider", answer.provider(),
                                        "retrievalLatencyMs",
                                        answer.retrievalLatencyMs(),
                                        "topMatchScore",
                                        answer.topMatchScore()
                                ))
                );

                emitter.complete();

            } catch (IOException | InterruptedException exception) {

                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }

                emitter.completeWithError(exception);

            } catch (Exception exception) {
                emitter.completeWithError(exception);
            }
        });

        return emitter;
    }

    private String getAuthenticatedUser(Authentication authentication) {

        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {

            throw new AccessDeniedException(
                    "Authentication is required to access chat"
            );
        }

        String username = authentication.getName();

        if (username == null || username.isBlank()) {
            throw new AccessDeniedException(
                    "Authenticated user identity is missing"
            );
        }

        return username;
    }
}
