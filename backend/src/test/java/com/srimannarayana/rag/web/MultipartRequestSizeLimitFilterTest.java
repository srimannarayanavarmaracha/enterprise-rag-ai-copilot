package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.srimannarayana.rag.config.RagLimitsProperties;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;

class MultipartRequestSizeLimitFilterTest {

    @Test
    void rejectsDeclaredRequestAboveConfiguredLimitWithProblemDetail()
            throws Exception {
        MultipartRequestSizeLimitFilter filter = newFilter(2);
        HttpServletRequest request = uploadRequest(16 * 1024 * 1024L + 1);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> chainCalled.set(true));

        assertEquals(413, response.getStatus());
        assertTrue(response.getContentType().startsWith(
                "application/problem+json"));
        assertTrue(response.getContentAsString().contains("\"status\":413"));
        assertFalse(chainCalled.get());
    }

    @Test
    void rejectsConcurrentMultipartRequestsBeforeDispatcherParsing()
            throws Exception {
        MultipartRequestSizeLimitFilter filter = newFilter(1);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FutureTask<Void> first = new FutureTask<>(() -> {
            filter.doFilter(uploadRequest(100), new MockHttpServletResponse(),
                    (request, response) -> {
                        entered.countDown();
                        try {
                            if (!release.await(5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("Test timed out");
                            }
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new ServletException(exception);
                        }
                    });
            return null;
        });
        Thread firstRequest = new Thread(first);
        firstRequest.start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));

        MockHttpServletResponse rejected = new MockHttpServletResponse();
        filter.doFilter(uploadRequest(100), rejected,
                (request, response) -> {
                    throw new AssertionError("Request must be rejected");
                });

        assertEquals(503, rejected.getStatus());
        assertTrue(rejected.getContentType().startsWith(
                "application/problem+json"));
        release.countDown();
        first.get(5, TimeUnit.SECONDS);
    }

    private MultipartRequestSizeLimitFilter newFilter(int maxConcurrent) {
        RagLimitsProperties limits = new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, 262144, 500, 15728640, 500,
                        8192, 4, 2, 120, 25),
                new RagLimitsProperties.Http(
                        2097152, 15728640, 16777216, maxConcurrent),
                new RagLimitsProperties.Chat(512, 4, 16384));
        return new MultipartRequestSizeLimitFilter(limits, new ObjectMapper());
    }

    private HttpServletRequest uploadRequest(long contentLength) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("POST");
        when(request.getServletPath()).thenReturn("/api/v1/documents/upload");
        when(request.getContentLengthLong()).thenReturn(contentLength);
        return request;
    }
}
