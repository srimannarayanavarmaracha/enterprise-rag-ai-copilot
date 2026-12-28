package com.srimannarayana.rag.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityConfigCorsTest {

    @Test
    void usesConfiguredOriginsInsteadOfHardCodedDevelopmentOrigins() {
        SecurityConfig config = new SecurityConfig(
                null,
                "https://app.example.com, https://admin.example.com"
        );

        MockHttpServletRequest request = new MockHttpServletRequest(
                "GET",
                "/api/v1/auth/login"
        );

        CorsConfiguration cors = config.corsConfigurationSource()
                .getCorsConfiguration(request);

        assertEquals(
                List.of(
                        "https://app.example.com",
                        "https://admin.example.com"
                ),
                cors.getAllowedOrigins()
        );
    }

    @Test
    void rejectsAnEmptyAllowedOriginConfiguration() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new SecurityConfig(null, " , ")
        );
    }

    @Test
    void configuresCredentialsMethodsHeadersAndMaxAge() {
        SecurityConfig config = new SecurityConfig(
                null,
                "https://app.example.com, https://admin.example.com"
        );

        MockHttpServletRequest request = new MockHttpServletRequest(
                "OPTIONS",
                "/api/v1/auth/refresh"
        );

        CorsConfiguration cors = config.corsConfigurationSource()
                .getCorsConfiguration(request);

        assertNotNull(cors);
        assertTrue(cors.getAllowCredentials());

        assertEquals(
                List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"),
                cors.getAllowedMethods()
        );

        assertTrue(cors.getAllowedHeaders().contains("Authorization"));
        assertTrue(cors.getAllowedHeaders().contains("Content-Type"));
        assertTrue(cors.getAllowedHeaders().contains("Accept"));
        assertTrue(cors.getAllowedHeaders().contains("X-Refresh-Request"));

        assertEquals(3600L, cors.getMaxAge());
    }
}
