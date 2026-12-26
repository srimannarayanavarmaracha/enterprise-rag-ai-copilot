
package com.srimannarayana.rag.web;

import java.net.URI;

import com.srimannarayana.rag.exception.PayloadTooLargeException;
import com.srimannarayana.rag.exception.PdfIngestionCapacityException;
import com.srimannarayana.rag.exception.ChatCapacityException;
import com.srimannarayana.rag.exception.IngestionCapacityException;
import com.srimannarayana.rag.security.LoginRateLimitException;
import com.srimannarayana.rag.security.LoginRateLimitUnavailableException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(PayloadTooLargeException.class)
    public ProblemDetail handlePayloadTooLarge(
            PayloadTooLargeException ex
    ) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.PAYLOAD_TOO_LARGE,
                ex.getMessage()
        );

        pd.setType(URI.create("https://httpstatuses.com/413"));
        pd.setTitle("Payload Too Large");

        return pd;
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ProblemDetail handleMultipartPayloadTooLarge(
            MaxUploadSizeExceededException ex
    ) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "Uploaded file or multipart request exceeds the allowed size"
        );
        pd.setType(URI.create("https://httpstatuses.com/413"));
        pd.setTitle("Payload Too Large");
        return pd;
    }

    @ExceptionHandler(ChatCapacityException.class)
    public ResponseEntity<ProblemDetail> handleChatCapacity(
            ChatCapacityException ex
    ) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE,
                ex.getMessage()
        );
        pd.setType(URI.create("https://httpstatuses.com/503"));
        pd.setTitle("Service Unavailable");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(pd);
    }

    @ExceptionHandler(IngestionCapacityException.class)
    public ResponseEntity<ProblemDetail> handleIngestionCapacity(
            IngestionCapacityException ex
    ) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE,
                ex.getMessage()
        );
        pd.setType(URI.create("https://httpstatuses.com/503"));
        pd.setTitle("Service Unavailable");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(pd);
    }

    @ExceptionHandler(PdfIngestionCapacityException.class)
    public ResponseEntity<ProblemDetail> handlePdfIngestionCapacity(
            PdfIngestionCapacityException ex
    ) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE,
                "PDF processing capacity is temporarily unavailable"
        );
        pd.setType(URI.create("https://httpstatuses.com/503"));
        pd.setTitle("Service Unavailable");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(pd);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadableRequest(HttpMessageNotReadableException ex) {
        return badRequest("Request body is invalid or malformed");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingRequestParameter(
            MissingServletRequestParameterException ex
    ) {
        return badRequest("Required request parameter is missing");
    }

    @ExceptionHandler(LoginRateLimitException.class)
    public ResponseEntity<ProblemDetail> handleLoginRateLimit(
            LoginRateLimitException ex
    ) {

        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.TOO_MANY_REQUESTS,
                ex.getMessage()
        );

        pd.setType(URI.create("https://httpstatuses.com/429"));
        pd.setTitle("Too Many Requests");

        HttpHeaders headers = new HttpHeaders();

        headers.set(
                HttpHeaders.RETRY_AFTER,
                String.valueOf(ex.getRetryAfterSeconds())
        );

        return new ResponseEntity<>(
                pd,
                headers,
                HttpStatus.TOO_MANY_REQUESTS
        );
    }

    @ExceptionHandler(LoginRateLimitUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleLoginRateLimitUnavailable(
            LoginRateLimitUnavailableException ex
    ) {

        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE,
                ex.getMessage()
        );

        pd.setType(URI.create("https://httpstatuses.com/503"));
        pd.setTitle("Service Unavailable");

        return ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(pd);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {

        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                ex.getMessage()
        );

        pd.setType(URI.create("https://httpstatuses.com/400"));
        pd.setTitle("Request Error");

        return pd;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(
            MethodArgumentNotValidException ex
    ) {

        String detail = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .findFirst()
                .orElse("Validation error");

        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                detail
        );

        pd.setType(URI.create("https://httpstatuses.com/400"));
        pd.setTitle("Validation Error");

        return pd;
    }

    private ProblemDetail badRequest(String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, detail);
        pd.setType(URI.create("https://httpstatuses.com/400"));
        pd.setTitle("Request Error");
        return pd;
    }
}
