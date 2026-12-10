package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.UUID;

import com.srimannarayana.rag.security.LoginAttemptService;
import com.srimannarayana.rag.security.LoginRateLimitUnavailableException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.WebApplicationContext;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@SpringBootTest
@ActiveProfiles("test")
class LoginRateLimitFailureIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @MockitoBean
    private LoginAttemptService loginAttemptService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        reset(loginAttemptService);

        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void shouldReturnServiceUnavailableWhenRecordingAttemptFails()
            throws Exception {

        when(loginAttemptService.registerAttempt(anyString()))
                .thenThrow(new LoginRateLimitUnavailableException());

        MvcResult result = performLogin(
                "unknown-" + UUID.randomUUID() + "@example.test",
                "WrongPassword@123"
        )
                .andExpect(status().isServiceUnavailable())
                .andReturn();

        assertFalse(
                result.getResponse().getContentAsString()
                        .contains("Redis"),
                "Internal Redis details must not be exposed"
        );
    }

    @Test
    void shouldReturnServiceUnavailableWhenRetryAfterLookupFails()
            throws Exception {

        when(loginAttemptService.registerAttempt(anyString()))
                .thenReturn(6L);

        when(loginAttemptService.getRetryAfterSeconds(anyString()))
                .thenThrow(new LoginRateLimitUnavailableException());

        performLogin(
                "unknown-" + UUID.randomUUID() + "@example.test",
                "WrongPassword@123"
        )
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void shouldReturnServiceUnavailableWhenClearingAttemptsFails()
            throws Exception {

        String email = "reset-" + UUID.randomUUID()
                + "@example.test";

        registerUser(email);

        doThrow(new LoginRateLimitUnavailableException())
                .when(loginAttemptService)
                .clearAttempts(anyString());

        performLogin(email, "Password@123")
                .andExpect(status().isServiceUnavailable());
    }

    private org.springframework.test.web.servlet.ResultActions performLogin(
            String email,
            String password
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
                            request.setRemoteAddr("198.51.100.50");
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
                  "fullName": "Rate Limit Failure Test User"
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
