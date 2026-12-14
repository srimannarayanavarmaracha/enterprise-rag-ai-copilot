
package com.srimannarayana.rag.web;

import java.net.URI;

import com.srimannarayana.rag.exception.PayloadTooLargeException;
import com.srimannarayana.rag.security.LoginRateLimitException;
import com.srimannarayana.rag.security.LoginRateLimitUnavailableException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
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
}
