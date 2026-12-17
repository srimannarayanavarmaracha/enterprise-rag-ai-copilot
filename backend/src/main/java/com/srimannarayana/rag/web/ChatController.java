package com.srimannarayana.rag.web;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.rag.HybridRetrievalService;
import com.srimannarayana.rag.rag.HybridRetrievalService.ScoredChunk;
import com.srimannarayana.rag.rag.LlmSynthesisService;
import com.srimannarayana.rag.rag.LlmSynthesisService.RagAnswer;
import com.srimannarayana.rag.rag.UnicodeInputValidator;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

import org.springframework.beans.factory.annotation.Qualifier;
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
private final RagLimitsProperties limits;
private final ChatCapacityLimiter capacityLimiter;
private final ExecutorService streamExecutor;

public ChatController(
HybridRetrievalService retrievalService,
LlmSynthesisService synthesisService,
RagLimitsProperties limits,
ChatCapacityLimiter capacityLimiter,
@Qualifier("chatStreamExecutor") ExecutorService streamExecutor
) {
this.retrievalService = retrievalService;
this.synthesisService = synthesisService;
this.limits = limits;
this.capacityLimiter = capacityLimiter;
this.streamExecutor = streamExecutor;
}

@PostMapping("/ask")
public RagAnswer ask(
@Valid @RequestBody AskRequest request,
Authentication authentication
) {
String username = getAuthenticatedUser(authentication);
validateQuestion(request.question());

try (ChatCapacityLimiter.Permit ignored = capacityLimiter.acquire()) {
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
}

@GetMapping(
value = "/stream",
produces = MediaType.TEXT_EVENT_STREAM_VALUE
)
public SseEmitter stream(
@RequestParam String question,
@RequestParam(defaultValue = "3") @Min(1) @Max(10) int topK,
Authentication authentication
) {
String username = getAuthenticatedUser(authentication);
validateQuestion(question);

ChatCapacityLimiter.Permit permit = capacityLimiter.acquire();
SseEmitter emitter = new SseEmitter(60_000L);

try {
streamExecutor.submit(() -> {
try (permit) {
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

} catch (RejectedExecutionException exception) {
permit.close();
throw new com.srimannarayana.rag.exception.ChatCapacityException();
}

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

private void validateQuestion(String question) {
if (question == null || question.isBlank()) {
throw new IllegalArgumentException("Question is required");
}

UnicodeInputValidator.requireWellFormedAndWithinCodePointLimit(
question,
limits.chat().maxQuestionCodePoints(),
"Question"
);
}
}
