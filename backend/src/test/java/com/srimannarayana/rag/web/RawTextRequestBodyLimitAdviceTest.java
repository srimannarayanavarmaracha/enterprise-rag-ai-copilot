package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.PayloadTooLargeException;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.StringHttpMessageConverter;

class RawTextRequestBodyLimitAdviceTest {

    private static final int BODY_LIMIT = 16;

    private final RawTextRequestBodyLimitAdvice advice =
            new RawTextRequestBodyLimitAdvice(testLimits());

    @Test
    void acceptsExactLimitWithoutContentLengthAndReplaysBody() throws Exception {
        byte[] expectedBody = "0123456789abcdef".getBytes();

        HttpInputMessage boundedMessage = advice.beforeBodyRead(
                message(expectedBody, null, new AtomicInteger()),
                rawTextRequestParameter(),
                DocumentController.TextDocumentRequest.class,
                StringHttpMessageConverter.class
        );

        assertArrayEquals(expectedBody, boundedMessage.getBody().readAllBytes());
    }

    @Test
    void rejectsActualBytesOverLimitWithoutContentLength() throws Exception {
        AtomicInteger bytesRead = new AtomicInteger();

        assertThrows(
                PayloadTooLargeException.class,
                () -> advice.beforeBodyRead(
                        message(new byte[BODY_LIMIT + 100], null, bytesRead),
                        rawTextRequestParameter(),
                        DocumentController.TextDocumentRequest.class,
                        StringHttpMessageConverter.class
                )
        );

        assertEquals(BODY_LIMIT + 1, bytesRead.get());
    }

    @Test
    void enforcesActualBytesWhenContentLengthUnderstatesBody() throws Exception {
        AtomicInteger bytesRead = new AtomicInteger();

        assertThrows(
                PayloadTooLargeException.class,
                () -> advice.beforeBodyRead(
                        message(new byte[BODY_LIMIT + 100], 1L, bytesRead),
                        rawTextRequestParameter(),
                        DocumentController.TextDocumentRequest.class,
                        StringHttpMessageConverter.class
                )
        );

        assertEquals(BODY_LIMIT + 1, bytesRead.get());
    }

    @Test
    void rejectsOversizedDeclaredLengthWithoutReadingBody() throws Exception {
        AtomicInteger bytesRead = new AtomicInteger();

        assertThrows(
                PayloadTooLargeException.class,
                () -> advice.beforeBodyRead(
                        message(new byte[BODY_LIMIT], BODY_LIMIT + 1L, bytesRead),
                        rawTextRequestParameter(),
                        DocumentController.TextDocumentRequest.class,
                        StringHttpMessageConverter.class
                )
        );

        assertEquals(0, bytesRead.get());
    }

    @Test
    void acceptsDecodedContentAtUtf8ByteLimit() throws Exception {
        Object body = advice.afterBodyRead(
                new DocumentController.TextDocumentRequest(
                        "title",
                        "\u00E9".repeat(8)
                ),
                message(new byte[0], null, new AtomicInteger()),
                rawTextRequestParameter(),
                DocumentController.TextDocumentRequest.class,
                StringHttpMessageConverter.class
        );

        assertTrue(body instanceof DocumentController.TextDocumentRequest);
    }

    @Test
    void rejectsDecodedContentOneUtf8ByteOverLimit() throws Exception {
        assertThrows(
                PayloadTooLargeException.class,
                () -> advice.afterBodyRead(
                        new DocumentController.TextDocumentRequest(
                                "title",
                                "a".repeat(15) + "Ã©"
                        ),
                        message(new byte[0], null, new AtomicInteger()),
                        rawTextRequestParameter(),
                        DocumentController.TextDocumentRequest.class,
                        StringHttpMessageConverter.class
                )
        );
    }

    @Test
    void onlySupportsRawTextIngestionRequestBody() throws Exception {
        assertTrue(advice.supports(
                rawTextRequestParameter(),
                DocumentController.TextDocumentRequest.class,
                StringHttpMessageConverter.class
        ));

        Method chatMethod = ChatController.class.getMethod(
                "ask",
                ChatController.AskRequest.class,
                org.springframework.security.core.Authentication.class
        );
        assertFalse(advice.supports(
                new MethodParameter(chatMethod, 0),
                ChatController.AskRequest.class,
                StringHttpMessageConverter.class
        ));
    }

    private HttpInputMessage message(
            byte[] body,
            Long declaredLength,
            AtomicInteger bytesRead
    ) {
        HttpHeaders headers = new HttpHeaders();
        if (declaredLength != null) {
            headers.setContentLength(declaredLength);
        }

        InputStream trackingStream = new FilterInputStream(
                new ByteArrayInputStream(body)) {
            @Override
            public int read() throws IOException {
                int value = in.read();
                if (value >= 0) {
                    bytesRead.incrementAndGet();
                }
                return value;
            }

            @Override
            public int read(byte[] buffer, int offset, int length)
                    throws IOException {
                int count = in.read(buffer, offset, length);
                if (count > 0) {
                    bytesRead.addAndGet(count);
                }
                return count;
            }
        };

        return new HttpInputMessage() {
            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }

            @Override
            public InputStream getBody() {
                return trackingStream;
            }
        };
    }

    private MethodParameter rawTextRequestParameter() throws Exception {
        Method method = DocumentController.class.getMethod(
                "ingestText",
                DocumentController.TextDocumentRequest.class,
                org.springframework.security.core.Authentication.class
        );
        return new MethodParameter(method, 0);
    }

    private static RagLimitsProperties testLimits() {
        return new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, BODY_LIMIT, 500, 15728640, 500, 8192, 4, 2, 120, 25),
                new RagLimitsProperties.Http(BODY_LIMIT, 15728640, 16777216, 2),
                new RagLimitsProperties.Chat(512, 4, 16384)
        );
    }

}
