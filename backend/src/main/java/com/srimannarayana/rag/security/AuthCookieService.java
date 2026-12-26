package com.srimannarayana.rag.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthCookieService {

    public static final String REFRESH_COOKIE_NAME = "refresh_token";
    public static final String REFRESH_COOKIE_PATH = "/api/v1/auth";
    public static final String CSRF_HEADER_NAME = "X-Refresh-Request";
    public static final String CSRF_HEADER_VALUE = "1";

    private final boolean secure;
    private final String sameSite;
    private final long expirationDays;
    private final Set<String> allowedOrigins;

    public AuthCookieService(
            @Value("${security.cookie.secure:false}") boolean secure,
            @Value("${security.cookie.same-site:Lax}") String sameSite,
            @Value("${security.refresh-token.expiration-days:7}") long expirationDays,
            @Value("${security.cookie.allowed-origins:}") String allowedOrigins
    ) {
        if (expirationDays <= 0) {
            throw new IllegalArgumentException(
                    "Refresh-cookie expiration must be positive."
            );
        }

        String normalizedSameSite = sameSite.trim();

        if (!normalizedSameSite.equalsIgnoreCase("Lax")
                && !normalizedSameSite.equalsIgnoreCase("Strict")
                && !normalizedSameSite.equalsIgnoreCase("None")) {
            throw new IllegalArgumentException(
                    "Refresh-cookie SameSite must be Lax, Strict, or None."
            );
        }

        if (normalizedSameSite.equalsIgnoreCase("None") && !secure) {
            throw new IllegalArgumentException(
                    "SameSite=None requires Secure cookies."
            );
        }

        this.secure = secure;
        this.sameSite = normalizedSameSite;
        this.expirationDays = expirationDays;
        this.allowedOrigins = Arrays.stream(
                        allowedOrigins.split(",")
                )
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public void addRefreshCookie(
            HttpServletResponse response,
            String refreshToken
    ) {
        ResponseCookie cookie = ResponseCookie
                .from(REFRESH_COOKIE_NAME, refreshToken)
                .httpOnly(true)
                .secure(secure)
                .path(REFRESH_COOKIE_PATH)
                .sameSite(sameSite)
                .maxAge(Duration.ofDays(expirationDays))
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie
                .from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(secure)
                .path(REFRESH_COOKIE_PATH)
                .sameSite(sameSite)
                .maxAge(Duration.ZERO)
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void validateRefreshRequest(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        String csrfHeader = request.getHeader(CSRF_HEADER_NAME);

        if (origin == null
                || !allowedOrigins.contains(origin)
                || !CSRF_HEADER_VALUE.equals(csrfHeader)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Refresh request origin or CSRF validation failed."
            );
        }
    }
}