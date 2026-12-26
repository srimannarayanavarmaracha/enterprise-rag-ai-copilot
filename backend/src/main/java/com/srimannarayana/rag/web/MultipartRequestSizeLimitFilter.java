package com.srimannarayana.rag.web;

import com.srimannarayana.rag.config.RagLimitsProperties;

import java.io.IOException;
import java.util.concurrent.Semaphore;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.filter.OncePerRequestFilter;

import tools.jackson.databind.ObjectMapper;

/** Rejects declared oversized upload bodies before multipart parsing begins. */
public class MultipartRequestSizeLimitFilter extends OncePerRequestFilter {

    private static final String UPLOAD_PATH = "/api/v1/documents/upload";

    private final long maximumRequestBytes;
    private final ObjectMapper objectMapper;
    private final Semaphore uploadSlots;

    public MultipartRequestSizeLimitFilter(
            RagLimitsProperties limits,
            ObjectMapper objectMapper
    ) {
        this.maximumRequestBytes = limits.http().multipartMaxRequestBytes();
        this.objectMapper = objectMapper;
        this.uploadSlots = new Semaphore(
                limits.http().maxConcurrentMultipartRequests());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod())
                || !UPLOAD_PATH.equals(request.getServletPath());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (request.getContentLengthLong() > maximumRequestBytes) {
            writeProblem(response,
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "Multipart request exceeds the allowed size");
            return;
        }
        if (!uploadSlots.tryAcquire()) {
            writeProblem(response,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Document upload capacity is temporarily unavailable");
            return;
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            uploadSlots.release();
        }
    }

    private void writeProblem(
            HttpServletResponse response,
            HttpStatus status,
            String detail
    ) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(java.net.URI.create(
                "https://httpstatuses.com/" + status.value()));
        problem.setTitle(status.getReasonPhrase());
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getOutputStream(), problem);
    }
}
