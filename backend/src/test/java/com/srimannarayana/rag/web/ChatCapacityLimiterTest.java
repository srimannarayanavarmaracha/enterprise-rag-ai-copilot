package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.ChatCapacityException;
import com.srimannarayana.rag.exception.IngestionCapacityException;
import com.srimannarayana.rag.exception.PdfIngestionCapacityException;

import org.junit.jupiter.api.Test;

class ChatCapacityLimiterTest {

    @Test
    void rejectsRequestsWhenConfiguredCapacityIsExhausted() {
        ChatCapacityLimiter limiter = new ChatCapacityLimiter(limits(2));

        try (
                ChatCapacityLimiter.Permit first = limiter.acquire();
                ChatCapacityLimiter.Permit second = limiter.acquire()
        ) {
            assertThrows(ChatCapacityException.class, limiter::acquire);
        }

        assertDoesNotThrow(() -> {
            try (ChatCapacityLimiter.Permit ignored = limiter.acquire()) {
                // Capacity was released when the earlier permits closed.
            }
        });
    }

    @Test
    void closingPermitTwiceDoesNotReleaseExtraCapacity() {
        ChatCapacityLimiter limiter = new ChatCapacityLimiter(limits(1));

        ChatCapacityLimiter.Permit permit = limiter.acquire();

        permit.close();
        permit.close();

        try (ChatCapacityLimiter.Permit next = limiter.acquire()) {
            assertThrows(ChatCapacityException.class, limiter::acquire);
        }
    }

    @Test
    void mapsChatCapacityExceptionToServiceUnavailable() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<ProblemDetail> response =
                handler.handleChatCapacity(new ChatCapacityException());

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("Service Unavailable", response.getBody().getTitle());
    }

    @Test
    void mapsIngestionCapacityExceptionToServiceUnavailable() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<ProblemDetail> response =
                handler.handleIngestionCapacity(new IngestionCapacityException());

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("Service Unavailable", response.getBody().getTitle());
        assertEquals(
                "Document ingestion capacity is temporarily unavailable",
                response.getBody().getDetail()
        );
        assertEquals(
                java.net.URI.create("https://httpstatuses.com/503"),
                response.getBody().getType()
        );
    }

    @Test
    void mapsPdfIngestionCapacityExceptionToServiceUnavailable() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<ProblemDetail> response =
                handler.handlePdfIngestionCapacity(new PdfIngestionCapacityException());

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("Service Unavailable", response.getBody().getTitle());
        assertEquals(
                "PDF processing capacity is temporarily unavailable",
                response.getBody().getDetail()
        );
        assertEquals(
                java.net.URI.create("https://httpstatuses.com/503"),
                response.getBody().getType()
        );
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
