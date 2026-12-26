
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

class ChatRequestBodyLimitAdviceTest {

    private static final int BODY_LIMIT = 16384;

    private final ChatRequestBodyLimitAdvice advice =
            new ChatRequestBodyLimitAdvice(testLimits());

    @Test
    void acceptsExactLimitWithoutContentLengthAndReplaysBody()
            throws Exception {
        byte[] expected = new byte[BODY_LIMIT];

        HttpInputMessage bounded = advice.beforeBodyRead(
                message(expected, null, new AtomicInteger()),
                chatRequestParameter(),
                ChatController.AskRequest.class,
                StringHttpMessageConverter.class
        );

        assertArrayEquals(expected, bounded.getBody().readAllBytes());
        assertEquals(BODY_LIMIT, bounded.getHeaders().getContentLength());
    }

    @Test
    void rejectsActualOversizedBodyWithoutContentLength() {
        AtomicInteger bytesRead = new AtomicInteger();

        assertThrows(PayloadTooLargeException.class,
                () -> advice.beforeBodyRead(
                        message(new byte[BODY_LIMIT + 100], null, bytesRead),
                        chatRequestParameter(),
                        ChatController.AskRequest.class,
                        StringHttpMessageConverter.class
                ));

        assertEquals(BODY_LIMIT + 1, bytesRead.get());
    }

    @Test
    void rejectsBodyWhenContentLengthUnderstatesActualSize() {
        AtomicInteger bytesRead = new AtomicInteger();

        assertThrows(PayloadTooLargeException.class,
                () -> advice.beforeBodyRead(
                        message(new byte[BODY_LIMIT + 100], 1L, bytesRead),
                        chatRequestParameter(),
                        ChatController.AskRequest.class,
                        StringHttpMessageConverter.class
                ));

        assertEquals(BODY_LIMIT + 1, bytesRead.get());
    }

    @Test
    void rejectsOversizedDeclaredLengthWithoutReadingBody() {
        AtomicInteger bytesRead = new AtomicInteger();

        assertThrows(PayloadTooLargeException.class,
                () -> advice.beforeBodyRead(
                        message(new byte[BODY_LIMIT], BODY_LIMIT + 1L, bytesRead),
                        chatRequestParameter(),
                        ChatController.AskRequest.class,
                        StringHttpMessageConverter.class
                ));

        assertEquals(0, bytesRead.get());
    }

    @Test
    void onlySupportsChatAskRequestBody() throws Exception {
        assertTrue(advice.supports(
                chatRequestParameter(),
                ChatController.AskRequest.class,
                StringHttpMessageConverter.class
        ));

        Method rawTextMethod = DocumentController.class.getMethod(
                "ingestText",
                DocumentController.TextDocumentRequest.class,
                org.springframework.security.core.Authentication.class
        );

        assertFalse(advice.supports(
                new MethodParameter(rawTextMethod, 0),
                DocumentController.TextDocumentRequest.class,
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

    private MethodParameter chatRequestParameter() throws Exception {
        Method method = ChatController.class.getMethod(
                "ask",
                ChatController.AskRequest.class,
                org.springframework.security.core.Authentication.class
        );
        return new MethodParameter(method, 0);
    }

    private static RagLimitsProperties testLimits() {
        return new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, 262144, 500, 15728640, 500,
                        8192, 4, 2, 120, 25),
                new RagLimitsProperties.Http(
                        2097152, 15728640, 16777216, 2),
                new RagLimitsProperties.Chat(512, 4, BODY_LIMIT)
        );
    }
}
