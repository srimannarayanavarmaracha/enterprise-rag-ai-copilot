
package com.srimannarayana.rag.web;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.PayloadTooLargeException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/** Bounds chat JSON bytes before Jackson deserializes the request. */
@ControllerAdvice
public class ChatRequestBodyLimitAdvice extends RequestBodyAdviceAdapter {

    private final RagLimitsProperties limits;

    public ChatRequestBodyLimitAdvice(RagLimitsProperties limits) {
        this.limits = limits;
    }

    @Override
    public boolean supports(
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType
    ) {
        return parameter.getDeclaringClass() == ChatController.class
                && parameter.getMethod() != null
                && parameter.getMethod().getName().equals("ask")
                && parameter.getParameterType() == ChatController.AskRequest.class;
    }

    @Override
    public HttpInputMessage beforeBodyRead(
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType
    ) throws IOException {
        long maximumBytes = limits.chat().maxRequestBodyBytes();
        long declaredLength = inputMessage.getHeaders().getContentLength();

        if (declaredLength > maximumBytes) {
            throw tooLarge(maximumBytes);
        }

        // Read at most one byte beyond the limit. This also protects requests
        // with missing, chunked, or inaccurate Content-Length values.
        byte[] body = inputMessage.getBody()
                .readNBytes(Math.toIntExact(maximumBytes + 1));

        if (body.length > maximumBytes) {
            throw tooLarge(maximumBytes);
        }

        HttpHeaders headers = new HttpHeaders();
        headers.putAll(inputMessage.getHeaders());
        headers.setContentLength(body.length);

        return new HttpInputMessage() {
            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }

            @Override
            public ByteArrayInputStream getBody() {
                return new ByteArrayInputStream(body);
            }
        };
    }

    private PayloadTooLargeException tooLarge(long maximumBytes) {
        return new PayloadTooLargeException(
                "Chat JSON request exceeds the "
                        + maximumBytes + " byte limit"
        );
    }
}
