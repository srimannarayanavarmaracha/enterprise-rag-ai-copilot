package com.srimannarayana.rag.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthCookieServiceTest {

    @Test
    void addsSecureHttpOnlyRefreshCookieWithConfiguredAttributes() {
        AuthCookieService service = new AuthCookieService(
                true,
                "Lax",
                7,
                "https://app.example.com"
        );
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.addRefreshCookie(response, "test-refresh-token");

        String cookie = response.getHeader("Set-Cookie");

        assertNotNull(cookie);
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("Secure"));
        assertTrue(cookie.contains("Path=/api/v1/auth"));
        assertTrue(cookie.contains("SameSite=Lax"));
        assertTrue(cookie.contains("Max-Age="));
    }

    @Test
    void clearsRefreshCookieWithMatchingSecurityAttributes() {
        AuthCookieService service = new AuthCookieService(
                true,
                "Lax",
                7,
                "https://app.example.com"
        );
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.clearRefreshCookie(response);

        String cookie = response.getHeader("Set-Cookie");

        assertNotNull(cookie);
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("Secure"));
        assertTrue(cookie.contains("Path=/api/v1/auth"));
        assertTrue(cookie.contains("SameSite=Lax"));
        assertTrue(cookie.contains("Max-Age=0"));
    }

    @Test
    void omitsSecureAttributeWhenConfiguredForLocalDevelopment() {
        AuthCookieService service = new AuthCookieService(
                false,
                "Lax",
                7,
                "http://localhost:3001"
        );
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.addRefreshCookie(response, "test-refresh-token");

        String cookie = response.getHeader("Set-Cookie");

        assertNotNull(cookie);
        assertTrue(cookie.contains("HttpOnly"));
        assertFalse(cookie.contains("Secure"));
    }
    @Test
    void rejectsSameSiteNoneWithoutSecureCookie() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new AuthCookieService(
                        false,
                        "None",
                        7,
                        "http://localhost:3001"
                )
        );
    }

    @Test
    void rejectsUnsupportedSameSiteConfiguration() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new AuthCookieService(
                        true,
                        "Invalid",
                        7,
                        "https://app.example.com"
                )
        );
    }

    @Test
    void rejectsNonPositiveCookieExpiration() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new AuthCookieService(
                        true,
                        "Lax",
                        0,
                        "https://app.example.com"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new AuthCookieService(
                        true,
                        "Lax",
                        -1,
                        "https://app.example.com"
                )
        );
    }
}