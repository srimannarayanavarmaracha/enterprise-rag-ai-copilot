
package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@SpringBootTest
@ActiveProfiles("test")
class LoginRateLimitIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void shouldAllowFiveFailedAttemptsAndRejectSixthAttempt()
            throws Exception {

        String email = "unknown-" + UUID.randomUUID()
                + "@example.test";

        String clientIp = "198.51.100.21";

        for (int i = 1; i <= 5; i++) {
            performLogin(email, "WrongPassword@123", clientIp)
                    .andExpect(status().isBadRequest());
        }

        MvcResult result = performLogin(
                email,
                "WrongPassword@123",
                clientIp
        )
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andReturn();

        String retryAfter = result.getResponse()
                .getHeader("Retry-After");

        assertTrue(
                retryAfter != null
                        && Long.parseLong(retryAfter) > 0,
                "Retry-After must contain a positive number of seconds"
        );
    }

    @Test
    void shouldClearFailedAttemptsAfterSuccessfulLogin()
            throws Exception {

        String email = "reset-" + UUID.randomUUID()
                + "@example.test";

        String clientIp = "198.51.100.22";

        registerUser(email);

        for (int i = 1; i <= 5; i++) {
            performLogin(email, "WrongPassword@123", clientIp)
                    .andExpect(status().isBadRequest());
        }

        // A valid login must succeed and clear the counter.
        performLogin(email, "Password@123", clientIp)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        // A new failed attempt must be allowed after the reset.
        performLogin(email, "WrongPassword@123", clientIp)
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldMaintainSeparateCountersForDifferentClientIps()
            throws Exception {

        String email = "ip-isolation-" + UUID.randomUUID()
                + "@example.test";

        String firstIp = "198.51.100.23";
        String secondIp = "198.51.100.24";

        for (int i = 1; i <= 5; i++) {
            performLogin(email, "WrongPassword@123", firstIp)
                    .andExpect(status().isBadRequest());
        }

        // The second IP must have an independent counter.
        performLogin(email, "WrongPassword@123", secondIp)
                .andExpect(status().isBadRequest());

        // The first IP has exhausted its allowance.
        performLogin(email, "WrongPassword@123", firstIp)
                .andExpect(status().isTooManyRequests());

        // The second IP still has available attempts.
        performLogin(email, "WrongPassword@123", secondIp)
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldNotApplyLoginRateLimitToRegistration()
            throws Exception {

        String email = "registration-" + UUID.randomUUID()
                + "@example.test";

        String clientIp = "198.51.100.25";

        String unknownEmail = "unknown-" + UUID.randomUUID()
                + "@example.test";

        for (int i = 1; i <= 5; i++) {
            performLogin(
                    unknownEmail,
                    "WrongPassword@123",
                    clientIp
            ).andExpect(status().isBadRequest());
        }

        // Registration must remain available despite failed logins.
        registerUser(email);

        // Registration must not reset the login counter either.
        performLogin(
                unknownEmail,
                "WrongPassword@123",
                clientIp
        ).andExpect(status().isTooManyRequests());
    }

    private org.springframework.test.web.servlet.ResultActions performLogin(
            String email,
            String password,
            String clientIp
    ) throws Exception {

        String payload = """
                {
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(email, password);

        return mockMvc.perform(
                post("/api/v1/auth/login")
                        .with(request -> {
                            request.setRemoteAddr(clientIp);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload)
        );
    }

    private void registerUser(String email) throws Exception {

        String payload = """
                {
                  "email": "%s",
                  "password": "Password@123",
                  "fullName": "Rate Limit Test User"
                }
                """.formatted(email);

        mockMvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload)
                )
                .andExpect(status().isCreated());
    }
}
