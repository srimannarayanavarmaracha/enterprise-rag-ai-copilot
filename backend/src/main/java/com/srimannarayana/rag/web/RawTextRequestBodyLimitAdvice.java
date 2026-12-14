package com.srimannarayana.rag.web;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.PayloadTooLargeException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpHeaders;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/** Enforces a bounded wire-body size before Jackson deserializes raw text. */
@ControllerAdvice
public class RawTextRequestBodyLimitAdvice extends RequestBodyAdviceAdapter {

    private final RagLimitsProperties limits;

    public RawTextRequestBodyLimitAdvice(RagLimitsProperties limits) {
        this.limits = limits;
    }

    @Override
    public boolean supports(
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType
    ) {
        return parameter.getDeclaringClass() == DocumentController.class
                && parameter.getMethod() != null
                && parameter.getMethod().getName().equals("ingestText")
                && parameter.getParameterType()
                        == DocumentController.TextDocumentRequest.class;
    }

    @Override
    public HttpInputMessage beforeBodyRead(
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType
    ) throws IOException {
        long maximumBytes = limits.http().rawTextMaxBodyBytes();
        long declaredLength = inputMessage.getHeaders().getContentLength();

        if (declaredLength > maximumBytes) {
            throw tooLarge(maximumBytes);
        }

        // Read at most one byte beyond the configured maximum. This enforces
        // the limit for chunked requests and requests with absent or inaccurate
        // Content-Length values while keeping buffering strictly bounded.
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

    @Override
    public Object afterBodyRead(
            Object body,
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType
    ) {
        if (body instanceof DocumentController.TextDocumentRequest request
                && request.content() != null) {
            long contentBytes = request.content()
                    .getBytes(StandardCharsets.UTF_8).length;
            long maximumBytes = limits.ingestion().maxRawTextBytes();
            if (contentBytes > maximumBytes) {
                throw new PayloadTooLargeException(
                        "Raw-text content exceeds the "
                                + maximumBytes + " UTF-8 byte limit"
                );
            }
        }

        return body;
    }

    private PayloadTooLargeException tooLarge(long maximumBytes) {
        return new PayloadTooLargeException(
                "Raw-text JSON request exceeds the "
                        + maximumBytes + " byte limit"
        );
    }
}
