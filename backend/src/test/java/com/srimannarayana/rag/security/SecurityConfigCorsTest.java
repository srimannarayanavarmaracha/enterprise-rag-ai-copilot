package com.srimannarayana.rag.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;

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
}
