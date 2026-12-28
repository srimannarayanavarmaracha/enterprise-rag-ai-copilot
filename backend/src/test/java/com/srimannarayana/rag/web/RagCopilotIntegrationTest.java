
package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.crypto.SecretKey;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.mock.web.MockMultipartFile;
import jakarta.servlet.MultipartConfigElement;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.springframework.web.context.WebApplicationContext;

import com.srimannarayana.rag.domain.UserRole;
import com.srimannarayana.rag.domain.DocumentChunk;
import com.srimannarayana.rag.rag.AdminDocumentService;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;
import com.srimannarayana.rag.repository.UserAccountRepository;
import com.srimannarayana.rag.repository.RefreshTokenSessionRepository;
import com.srimannarayana.rag.security.JwtService;
import com.srimannarayana.rag.security.TokenRevocationService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;

@SpringBootTest
@ActiveProfiles("test")
class RagCopilotIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private RefreshTokenSessionRepository refreshTokenSessionRepository;

    @Autowired
    private KnowledgeDocumentRepository knowledgeDocumentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private TokenRevocationService tokenRevocationService;

    @Autowired
    private AdminDocumentService adminDocumentService;

    @Autowired
    private MultipartConfigElement multipartConfigElement;

    @Value("${security.jwt.secret}")
    private String testJwtSecret;

    @Value("${rag.http.raw-text-max-body-bytes}")
    private long rawTextMaxBodyBytes;

    @Value("${rag.ingestion.max-raw-text-bytes}")
    private long rawTextMaxContentBytes;

    @Value("${rag.ingestion.max-chunks}")
    private int maxChunks;

    @Value("${rag.ingestion.chunk-size-words}")
    private int chunkSizeWords;

    @Value("${rag.ingestion.chunk-overlap-words}")
    private int chunkOverlapWords;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    // =====================================================
    // ACTUATOR ENDPOINT SECURITY TESTS
    // =====================================================

    @Test
    void shouldAllowPublicAccessToHealthEndpoint() throws Exception {

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void configures15MiBFilesAnd16MiBMultipartRequests() {
        assertEquals(15L * 1024 * 1024,
                multipartConfigElement.getMaxFileSize());
        assertEquals(16L * 1024 * 1024,
                multipartConfigElement.getMaxRequestSize());
    }

    @Test
    void shouldRejectUnauthenticatedMetricsAccess() throws Exception {

        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldPreventRegularUserFromAccessingMetrics()
            throws Exception {

        String email = "metrics-user-" + UUID.randomUUID()
                + "@example.test";

        String token = registerAndGetToken(email, "Metrics User");

        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldPreventAdminFromAccessingMetrics()
            throws Exception {

        String email = "metrics-admin-" + UUID.randomUUID()
                + "@example.test";

        String token = registerAndGetToken(email, "Metrics Admin");

        assignRoleForTest(email, UserRole.ADMIN);

        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldAllowSuperAdminToAccessMetrics()
            throws Exception {

        String email = "metrics-super-admin-" + UUID.randomUUID()
                + "@example.test";

        String token = registerAndGetToken(
                email,
                "Metrics Super Administrator"
        );

        assignRoleForTest(email, UserRole.SUPER_ADMIN);

        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    // =====================================================
    // REGISTRATION AND DEFAULT ROLE TESTS
    // =====================================================

    @Test
    void shouldRejectRegistrationPasswordShorterThanTwelveCharacters()
            throws Exception {

        String payload = registrationPayload(
                "short-password-" + UUID.randomUUID() + "@example.test",
                "ShortPass1!",
                "Password Test User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectRegistrationPasswordExceedingBcryptByteLimit()
            throws Exception {

        String payload = registrationPayload(
                "long-password-" + UUID.randomUUID() + "@example.test",
                "\u00E9".repeat(37),
                "Password Test User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectRegistrationEmailLongerThan150Characters()
            throws Exception {

        String email = "a".repeat(139) + "@example.test";

        String payload = registrationPayload(
                email,
                "Password@123",
                "Email Length Test"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectRegistrationFullNameLongerThan100Characters()
            throws Exception {

        String payload = registrationPayload(
                "long-name-" + UUID.randomUUID() + "@example.test",
                "Password@123",
                "A".repeat(101)
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectDuplicateEmailRegistration()
            throws Exception {

        String email = "duplicate-" + UUID.randomUUID()
                + "@example.test";

        registerAndGetToken(email, "Original Registration");

        String payload = registrationPayload(
                email,
                "Password@123",
                "Duplicate Registration"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }
    @Test
    void shouldAssignUserRoleToNewRegistrations() throws Exception {

        String email = "default-role-" + UUID.randomUUID()
                + "@example.test";

        registerAndGetToken(email, "Default Role User");

        var savedUser = userAccountRepository.findByEmail(email)
                .orElseThrow();

        assertEquals(
                UserRole.USER,
                savedUser.getRole(),
                "New public registrations must receive USER role"
        );
    }

    @Test
    void shouldPreventSuperAdminRoleAssignmentDuringRegistration()
            throws Exception {

        String email = "role-escalation-" + UUID.randomUUID()
                + "@example.test";

        String payload = """
                {
                  "email": "%s",
                  "password": "Password@123",
                  "fullName": "Role Escalation Attempt",
                  "role": "SUPER_ADMIN"
                }
                """.formatted(email);

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated());

        var savedUser = userAccountRepository.findByEmail(email)
                .orElseThrow();

        assertEquals(
                UserRole.USER,
                savedUser.getRole(),
                "Public registration must never grant SUPER_ADMIN"
        );
    }

    // =====================================================
    // AUTHENTICATION TESTS
    // =====================================================

    @Test
    void shouldRejectUnauthenticatedDocumentRequests() throws Exception {

        mockMvc.perform(get("/api/v1/documents"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectRequestsWithInvalidBearerToken() throws Exception {

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer not-a-valid-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectUnauthenticatedChatAskRequests() throws Exception {

        mockMvc.perform(post("/api/v1/chat/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(chatAskPayload()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectMalformedBearerTokenOnChatAsk() throws Exception {

        mockMvc.perform(post("/api/v1/chat/ask")
                        .header("Authorization", "Bearer not-a-valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(chatAskPayload()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldGenerateUniqueTokenIdsForEachJwt() {

        String firstToken = jwtService.generateToken(
                "jti-test@example.test",
                UserRole.USER
        );
        String secondToken = jwtService.generateToken(
                "jti-test@example.test",
                UserRole.USER
        );

        assertNotEquals(
                jwtService.extractTokenId(firstToken),
                jwtService.extractTokenId(secondToken)
        );
    }

    @Test
    void shouldRejectUnauthenticatedLogoutRequests() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout"))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldRevokeTokenAfterLogout() throws Exception {
        String email = "logout-" + UUID.randomUUID() + "@example.test";

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);

            RegisteredSession session =
                    registerAndGetSession(email, "Logout Test User");

            var logoutResult = mockMvc.perform(post("/api/v1/auth/logout")
                            .header("Origin", "http://localhost:3001")
                            .header("X-Refresh-Request", "1")
                            .header("Authorization", "Bearer " + session.accessToken())
                            .cookie(new jakarta.servlet.http.Cookie(
                                    "refresh_token", session.refreshToken())))
                    .andExpect(status().isNoContent())
                    .andReturn();

            var clearedCookie = logoutResult.getResponse().getCookie("refresh_token");

            org.junit.jupiter.api.Assertions.assertNotNull(clearedCookie);
            org.junit.jupiter.api.Assertions.assertEquals("", clearedCookie.getValue());
            org.junit.jupiter.api.Assertions.assertEquals("/api/v1/auth", clearedCookie.getPath());
            org.junit.jupiter.api.Assertions.assertTrue(clearedCookie.isHttpOnly());
            org.junit.jupiter.api.Assertions.assertTrue(clearedCookie.getMaxAge() == 0);

            mockMvc.perform(get("/api/v1/documents")
                            .header("Authorization", "Bearer " + session.accessToken()))
                    .andExpect(status().isUnauthorized());

            mockMvc.perform(post("/api/v1/auth/refresh")
                            .header("Origin", "http://localhost:3001")
                            .header("X-Refresh-Request", "1")
                            .cookie(new jakarta.servlet.http.Cookie(
                                    "refresh_token", session.refreshToken())))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void shouldRotateRefreshTokenAndDetectReuse() throws Exception {
        String email = "refresh-" + UUID.randomUUID() + "@example.test";

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);

            RegisteredSession session =
                    registerAndGetSession(email, "Refresh Test User");

            var result = mockMvc.perform(post("/api/v1/auth/refresh")
                            .header("Origin", "http://localhost:3001")
                            .header("X-Refresh-Request", "1")
                            .cookie(new jakarta.servlet.http.Cookie(
                                    "refresh_token", session.refreshToken())))
                    .andExpect(status().isOk())
                    .andReturn();

            var rotatedCookie = result.getResponse().getCookie("refresh_token");

            org.junit.jupiter.api.Assertions.assertNotNull(rotatedCookie);
            org.junit.jupiter.api.Assertions.assertNotEquals(
                    session.refreshToken(), rotatedCookie.getValue());

            mockMvc.perform(post("/api/v1/auth/refresh")
                            .header("Origin", "http://localhost:3001")
                            .header("X-Refresh-Request", "1")
                            .cookie(new jakarta.servlet.http.Cookie(
                                    "refresh_token", session.refreshToken())))
                    .andExpect(status().isUnauthorized());

            mockMvc.perform(post("/api/v1/auth/refresh")
                            .header("Origin", "http://localhost:3001")
                            .header("X-Refresh-Request", "1")
                            .cookie(new jakarta.servlet.http.Cookie(
                                    "refresh_token", rotatedCookie.getValue())))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void shouldRejectRefreshWithoutValidCsrfHeaders() throws Exception {
        mockMvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", "http://localhost:3001"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", "https://untrusted.example")
                        .header("X-Refresh-Request", "1"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", "http://localhost:3001")
                        .header("X-Refresh-Request", "1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectRevokedTokenOnProtectedEndpoint() throws Exception {

        String email = "revoked-" + UUID.randomUUID() + "@example.test";

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);

            String token = registerAndGetToken(email, "Revoked Token User");

            tokenRevocationService.revoke(
                    jwtService.extractTokenId(token),
                    jwtService.extractExpiration(token)
            );

            mockMvc.perform(get("/api/v1/documents")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void rejectsInvalidUnicodeTitleSentAsEscapedSurrogate() throws Exception {
        String email = "escaped-surrogate-" + UUID.randomUUID()
                + "@example.test";
        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            String token = registerAndGetToken(email, "Unicode Test User");
            String payload = "{\"title\":\"\\uD800\",\"content\":\"valid body\"}";

            mockMvc.perform(post("/api/v1/documents/text")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(
                            MediaType.APPLICATION_PROBLEM_JSON));

            assertTrue(knowledgeDocumentRepository
                    .findAllByUploadedByOrderByCreatedAtDesc(email).isEmpty());
        }
    }

    @Test
    void rejectsMalformedUtf8TextUploadWithSafeProblemDetail()
            throws Exception {
        String email = "invalid-utf8-" + UUID.randomUUID()
                + "@example.test";
        String filename = "invalid-utf8-" + UUID.randomUUID() + ".txt";
        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(filename);
            cleanup.snapshotExistingDocumentIds(filename);
            String token = registerAndGetToken(email, "UTF-8 Test User");
            MockMultipartFile invalidFile = new MockMultipartFile(
                    "file", filename, "text/plain",
                    new byte[]{(byte) 0xC3, 0x28});

            mockMvc.perform(multipart("/api/v1/documents/upload")
                            .file(invalidFile)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(
                            MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.detail")
                            .value("Text file must contain valid UTF-8"));

            assertTrue(knowledgeDocumentRepository
                    .findAllByUploadedByOrderByCreatedAtDesc(email).isEmpty());
        }
    }

    @Test
    void rejectsPdfWith501PagesBeforeCreatingDocument() throws Exception {
        String email = "pdf-page-limit-" + UUID.randomUUID()
                + "@example.test";
        String filename = "pdf-page-limit-" + UUID.randomUUID() + ".pdf";
        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(filename);
            cleanup.snapshotExistingDocumentIds(filename);
            String token = registerAndGetToken(email, "PDF Page Limit User");
            MockMultipartFile pdf = new MockMultipartFile(
                    "file", filename, "application/pdf", pdfWithPages(501));

            mockMvc.perform(multipart("/api/v1/documents/upload")
                            .file(pdf)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isPayloadTooLarge())
                    .andExpect(content().contentTypeCompatibleWith(
                            MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(413));

            assertTrue(knowledgeDocumentRepository
                    .findAllByUploadedByOrderByCreatedAtDesc(email).isEmpty());
        }
    }

    @Test
    void rejectsMalformedPdfAsSafeBadRequestWithoutPersistence()
            throws Exception {
        String email = "malformed-pdf-" + UUID.randomUUID()
                + "@example.test";
        String filename = "malformed-pdf-" + UUID.randomUUID() + ".pdf";
        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(filename);
            cleanup.snapshotExistingDocumentIds(filename);
            String token = registerAndGetToken(email, "Malformed PDF User");
            MockMultipartFile pdf = new MockMultipartFile(
                    "file", filename, "application/pdf",
                    "%PDF-invalid".getBytes(StandardCharsets.US_ASCII));

            mockMvc.perform(multipart("/api/v1/documents/upload")
                            .file(pdf)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(
                            MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.detail")
                            .value("The uploaded PDF is invalid or unreadable"));

            assertTrue(knowledgeDocumentRepository
                    .findAllByUploadedByOrderByCreatedAtDesc(email).isEmpty());
        }
    }

    @Test
    void rejectsOverLimitJsonAndSseQuestionsAsProblemDetails()
            throws Exception {
        String email = "question-limit-" + UUID.randomUUID()
                + "@example.test";
        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            String token = registerAndGetToken(email, "Question Limit User");

            mockMvc.perform(post("/api/v1/chat/ask")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "question", "x".repeat(513), "topK", 3))))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(
                            MediaType.APPLICATION_PROBLEM_JSON));

            mockMvc.perform(post("/api/v1/chat/ask")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"question\":\"\\uD800\",\"topK\":3}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(
                            MediaType.APPLICATION_PROBLEM_JSON));

            mockMvc.perform(get("/api/v1/chat/stream")
                            .header("Authorization", "Bearer " + token)
                            .param("question", "x".repeat(513)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(
                            MediaType.APPLICATION_PROBLEM_JSON));
        }
    }

    @Test
    void shouldRejectExpiredJwtForChatAndDocumentEndpoints()
            throws Exception {

        String email = "expired-token-" + UUID.randomUUID()
                + "@example.test";

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            registerAndGetToken(email, "Expired Token User");
            assertTrue(userAccountRepository.existsByEmail(email));

            String token = expiredTokenFor(email);

            assertThrows(
                    ExpiredJwtException.class,
                    () -> Jwts.parser()
                            .verifyWith(testSigningKey())
                            .build()
                            .parseSignedClaims(token)
            );

            assertProtectedEndpointsReject(token);
        }
    }

    @Test
    void shouldRejectValidJwtForUnknownAccount()
            throws Exception {

        String unknownEmail = "unknown-account-" + UUID.randomUUID()
                + "@example.test";

        assertFalse(userAccountRepository.existsByEmail(unknownEmail));

        String token = jwtService.generateToken(unknownEmail, UserRole.USER);

        assertTrue(jwtService.isValid(token));
        assertProtectedEndpointsReject(token);
    }

    @Test
    void shouldRejectPreviouslyIssuedJwtAfterAccountDeletion()
            throws Exception {

        String email = "deleted-account-" + UUID.randomUUID()
                + "@example.test";
        String token = registerAndGetToken(email, "Deleted Account User");

        var user = userAccountRepository.findByEmail(email).orElseThrow();
        refreshTokenSessionRepository.deleteByUserAccount_Email(email);
        userAccountRepository.delete(user);
        userAccountRepository.flush();

        assertFalse(userAccountRepository.existsByEmail(email));
        assertProtectedEndpointsReject(token);
    }

    @Test
    void shouldRejectUnauthenticatedAndMalformedDocumentMutations()
            throws Exception {

        String ownerEmail = "mutation-owner-" + UUID.randomUUID()
                + "@example.test";
        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(ownerEmail);
            String ownerToken = registerAndGetToken(
                    ownerEmail,
                    "Mutation Owner"
            );
            String existingDocumentTitle =
                    "protected-before-rejected-delete-" + UUID.randomUUID();
            cleanup.trackDocumentTitle(existingDocumentTitle);
            cleanup.snapshotExistingDocumentIds(existingDocumentTitle);
            Long existingDocumentId = ingestDocument(
                    ownerToken,
                    existingDocumentTitle,
                    "This document must remain after rejected deletion."
            );
            cleanup.trackDocument(existingDocumentId);

            List<String> attemptedDocumentTitles = new ArrayList<>();

            assertDocumentMutationsUnauthorized(
                    null,
                    existingDocumentId,
                    attemptedDocumentTitles,
                    cleanup
            );
            assertDocumentMutationsUnauthorized(
                    "Bearer not-a-valid-jwt",
                    existingDocumentId,
                    attemptedDocumentTitles,
                    cleanup
            );

            assertFalse(knowledgeDocumentRepository.findAll().stream()
                    .anyMatch(document -> attemptedDocumentTitles
                            .contains(document.getTitle())));
            assertTrue(knowledgeDocumentRepository.existsById(
                    existingDocumentId));
        }
    }

    @Test
    void shouldAcceptRawTextJsonBodyAtWireByteLimit() throws Exception {
        String email = "wire-limit-exact-" + UUID.randomUUID()
                + "@example.test";
        String title = "wire-limit-exact-" + UUID.randomUUID();

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(title);
            cleanup.snapshotExistingDocumentIds(title);
            String token = registerAndGetToken(email, "Wire Limit Exact");
            byte[] body = rawTextPayloadAtSize(
                    title,
                    "small valid content",
                    rawTextMaxBodyBytes
            );

            MvcResult result = mockMvc.perform(post("/api/v1/documents/text")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated())
                    .andReturn();

            JsonNode response = objectMapper.readTree(
                    result.getResponse().getContentAsString());
            cleanup.trackDocument(response.get("id").asLong());
        }
    }

    @Test
    void shouldRejectRawTextJsonBodyOneByteOverWireLimit()
            throws Exception {
        String email = "wire-limit-over-" + UUID.randomUUID()
                + "@example.test";
        String title = "wire-limit-over-" + UUID.randomUUID();

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(title);
            cleanup.snapshotExistingDocumentIds(title);
            String token = registerAndGetToken(email, "Wire Limit Over");
            byte[] body = rawTextPayloadAtSize(
                    title,
                    "small valid content",
                    rawTextMaxBodyBytes + 1
            );

            mockMvc.perform(post("/api/v1/documents/text")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isPayloadTooLarge())
                    .andExpect(jsonPath("$.status").value(413));

            assertFalse(knowledgeDocumentRepository
                    .findAllByUploadedByOrderByCreatedAtDesc(email).stream()
                    .anyMatch(document -> title.equals(document.getTitle())));
        }
    }

    @Test
    void shouldAcceptRawTextContentAtUtf8ByteLimit() throws Exception {
        String email = "content-limit-exact-" + UUID.randomUUID()
                + "@example.test";
        String title = "content-limit-exact-" + UUID.randomUUID();

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(title);
            cleanup.snapshotExistingDocumentIds(title);
            String token = registerAndGetToken(email, "Content Limit Exact");
            String shortToken = "\u00E9".repeat(6);
            String longToken = shortToken + "a";
            String content = (longToken + " ").repeat(2_145)
                    + (shortToken + " ").repeat(17_854)
                    + shortToken;
            assertEquals(rawTextMaxContentBytes,
                    content.getBytes(StandardCharsets.UTF_8).length);
            String payload = objectMapper.writeValueAsString(Map.of(
                    "title", title,
                    "content", content
            ));

            MvcResult result = mockMvc.perform(post("/api/v1/documents/text")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isCreated())
                    .andReturn();

            JsonNode response = objectMapper.readTree(
                    result.getResponse().getContentAsString());
            long documentId = response.get("id").asLong();
            cleanup.trackDocument(documentId);
            List<DocumentChunk> chunks =
                    documentChunkRepository
                            .findByDocumentIdOrderByChunkIndexAsc(documentId);
            long expectedChunkCount =
                    (20_000L - chunkSizeWords - 1L)
                            / (chunkSizeWords - chunkOverlapWords) + 2L;
            assertEquals(expectedChunkCount, chunks.size());
            assertTrue(chunks.size() <= maxChunks);
        }
    }

    @Test
    void shouldRejectRawTextContentOneUtf8ByteOverLimit()
            throws Exception {
        String email = "content-limit-over-" + UUID.randomUUID()
                + "@example.test";
        String title = "content-limit-over-" + UUID.randomUUID();

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(title);
            cleanup.snapshotExistingDocumentIds(title);
            String token = registerAndGetToken(email, "Content Limit Over");
            String content = "a".repeat(
                    Math.toIntExact(rawTextMaxContentBytes - 1)) + "\u00E9";
            assertEquals(rawTextMaxContentBytes + 1,
                    content.getBytes(StandardCharsets.UTF_8).length);
            String payload = objectMapper.writeValueAsString(Map.of(
                    "title", title,
                    "content", content
            ));

            mockMvc.perform(post("/api/v1/documents/text")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isPayloadTooLarge())
                    .andExpect(jsonPath("$.status").value(413));

            assertFalse(knowledgeDocumentRepository
                    .findAllByUploadedByOrderByCreatedAtDesc(email).stream()
                    .anyMatch(document -> title.equals(document.getTitle())));
        }
    }

    @Test
    void shouldAcceptRawTextAtMaximumChunkCount() throws Exception {
        String email = "chunk-limit-exact-" + UUID.randomUUID()
                + "@example.test";
        String title = "chunk-limit-exact-" + UUID.randomUUID();

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(title);
            cleanup.snapshotExistingDocumentIds(title);
            String token = registerAndGetToken(email, "Chunk Limit Exact");
            String content = wordsForChunkCount(maxChunks);

            MvcResult result = mockMvc.perform(post("/api/v1/documents/text")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "title", title,
                                    "content", content
                            ))))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.chunkCount").value(maxChunks))
                    .andReturn();

            long documentId = objectMapper.readTree(
                    result.getResponse().getContentAsString())
                    .get("id").asLong();
            cleanup.trackDocument(documentId);
            assertEquals(maxChunks, documentChunkRepository
                    .findByDocumentIdOrderByChunkIndexAsc(documentId).size());
        }
    }

    @Test
    void shouldRejectRawTextAboveMaximumChunkCountWithoutPersistence()
            throws Exception {
        String email = "chunk-limit-over-" + UUID.randomUUID()
                + "@example.test";
        String title = "chunk-limit-over-" + UUID.randomUUID();

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(title);
            cleanup.snapshotExistingDocumentIds(title);
            String token = registerAndGetToken(email, "Chunk Limit Over");

            mockMvc.perform(post("/api/v1/documents/text")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "title", title,
                                    "content", wordsForChunkCount(maxChunks + 1)
                            ))))
                    .andExpect(status().isPayloadTooLarge())
                    .andExpect(jsonPath("$.status").value(413));

            assertFalse(knowledgeDocumentRepository
                    .findAllByUploadedByOrderByCreatedAtDesc(email).stream()
                    .anyMatch(document -> title.equals(document.getTitle())));
        }
    }

    @Test
    void shouldRejectOversizedTextUploadByMaximumChunkCount()
            throws Exception {
        String email = "chunk-upload-over-" + UUID.randomUUID()
                + "@example.test";
        String filename = "chunk-upload-over-" + UUID.randomUUID() + ".txt";

        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(email);
            cleanup.trackDocumentTitle(filename);
            cleanup.snapshotExistingDocumentIds(filename);
            String token = registerAndGetToken(email, "Chunk Upload Over");
            MockMultipartFile file = new MockMultipartFile(
                    "file",
                    filename,
                    "text/plain",
                    wordsForChunkCount(maxChunks + 1)
                            .getBytes(StandardCharsets.UTF_8)
            );

            mockMvc.perform(multipart("/api/v1/documents/upload")
                            .file(file)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isPayloadTooLarge())
                    .andExpect(jsonPath("$.status").value(413));

            assertFalse(knowledgeDocumentRepository
                    .findAllByUploadedByOrderByCreatedAtDesc(email).stream()
                    .anyMatch(document -> filename.equals(document.getTitle())));
        }
    }

    @Test
    void shouldDeriveDocumentOwnershipFromAuthenticatedUser()
            throws Exception {

        String userAEmail = "owner-a-" + UUID.randomUUID()
                + "@example.test";
        String userBEmail = "owner-b-" + UUID.randomUUID()
                + "@example.test";
        try (TestDataCleanup cleanup = new TestDataCleanup()) {
            cleanup.trackUser(userAEmail);
            cleanup.trackUser(userBEmail);
            String userAToken = registerAndGetToken(userAEmail, "Owner A");
            String userBToken = registerAndGetToken(userBEmail, "Owner B");

            String title = "ownership-spoof-" + UUID.randomUUID() + ".txt";
            cleanup.trackDocumentTitle(title);
            cleanup.snapshotExistingDocumentIds(title);
            String payload = objectMapper.writeValueAsString(Map.of(
                    "title", title,
                    "content", "Ownership must come from the authenticated user.",
                    "uploadedBy", userBEmail
            ));

            MvcResult result = mockMvc.perform(post("/api/v1/documents/text")
                            .header("Authorization", "Bearer " + userAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isCreated())
                    .andReturn();

            JsonNode response = objectMapper.readTree(
                    result.getResponse().getContentAsString()
            );
            long documentId = response.get("id").asLong();
            cleanup.trackDocument(documentId);
            var savedDocument = knowledgeDocumentRepository
                    .findById(documentId)
                    .orElseThrow();

            assertEquals(userAEmail, savedDocument.getUploadedBy());
            assertFalse(userBEmail.equals(savedDocument.getUploadedBy()));
            mockMvc.perform(get("/api/v1/documents")
                            .header("Authorization", "Bearer " + userBToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].title")
                            .value(org.hamcrest.Matchers.not(
                                    org.hamcrest.Matchers.hasItem(title))));
        }
    }

    // =====================================================
    // RAG DOCUMENT INGESTION AND CHAT TESTS
    // =====================================================

    @Test
    void shouldRegisterIngestDocumentAndAnswerWithCitations()
            throws Exception {

        String email = "architect-" + UUID.randomUUID()
                + "@example.test";

        String token = registerAndGetToken(email, "Lead Architect");

        String docPayload = """
                {
                  "title": "pgvector-indexing-guide.md",
                  "content": "HNSW indexes in PostgreSQL pgvector accelerate high-dimensional cosine similarity search while maintaining high recall under low latency SLAs."
                }
                """;

        mockMvc.perform(post("/api/v1/documents/text")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(docPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.chunkCount").value(1))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.title").value("pgvector-indexing-guide.md"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.uploadedBy").doesNotExist())
                .andExpect(jsonPath("$.contentType").doesNotExist());

        String askPayload = """
                {
                  "question": "How does pgvector accelerate cosine similarity search?",
                  "topK": 3
                }
                """;

        mockMvc.perform(post("/api/v1/chat/ask")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(askPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.citations.length()")
                        .value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.answer")
                        .value(org.hamcrest.Matchers.containsString("HNSW")));
    }

    // =====================================================
    // MULTI-USER DOCUMENT ISOLATION TESTS
    // =====================================================


    @Test
    void shouldIsolateDocumentsBetweenTwoUsers() throws Exception {

        String emailA = "user-a-" + UUID.randomUUID()
                + "@example.test";

        String emailB = "user-b-" + UUID.randomUUID()
                + "@example.test";

        String tokenA = registerAndGetToken(emailA, "User A");
        String tokenB = registerAndGetToken(emailB, "User B");

        String titleA = "private-a-" + UUID.randomUUID() + ".txt";
        String titleB = "private-b-" + UUID.randomUUID() + ".txt";
        String titleA2 = "private-a-second-" + UUID.randomUUID() + ".txt";

        Long documentIdA = ingestDocument(
                tokenA,
                titleA,
                "Asterion architecture uses PostgreSQL partitioning."
        );

        Long documentIdB = ingestDocument(
                tokenB,
                titleB,
                "Zephyr architecture uses Kafka event streaming."
        );

        ingestDocument(
                tokenA,
                titleA2,
                "A second private document belonging to User A."
        );

        // User A must see only their own documents.
        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].title")
                        .value(org.hamcrest.Matchers.hasItems(titleA, titleA2)))
                .andExpect(jsonPath("$[*].title")
                        .value(org.hamcrest.Matchers.not(
                                org.hamcrest.Matchers.hasItem(titleB))));

        // User B must see only their own document.
        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].title")
                        .value(org.hamcrest.Matchers.hasItem(titleB)))
                .andExpect(jsonPath("$[*].title")
                        .value(org.hamcrest.Matchers.not(
                                org.hamcrest.Matchers.hasItem(titleA))));

        // User A can retrieve documents using separate pages.
        mockMvc.perform(get("/api/v1/documents")
                        .param("page", "0")
                        .param("size", "1")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title")
                        .value(titleA2));

        mockMvc.perform(get("/api/v1/documents")
                        .param("page", "1")
                        .param("size", "1")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title")
                        .value(titleA));

        // Invalid pagination parameters must be rejected.
        mockMvc.perform(get("/api/v1/documents")
                        .param("page", "-1")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/documents")
                        .param("size", "101")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isBadRequest());

        // User A must not be able to delete User B's document.
        mockMvc.perform(delete("/api/v1/documents/{id}", documentIdB)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isBadRequest());

        // User A can delete their own document.
        mockMvc.perform(delete("/api/v1/documents/{id}", documentIdA)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNoContent());
    }


    @Test
    void shouldPreventCrossUserDocumentRetrieval() throws Exception {

        String emailA = "retrieval-a-" + UUID.randomUUID()
                + "@example.test";

        String emailB = "retrieval-b-" + UUID.randomUUID()
                + "@example.test";

        String tokenA = registerAndGetToken(emailA, "Retrieval User A");
        String tokenB = registerAndGetToken(emailB, "Retrieval User B");

        String titleA = "private-retrieval-a-"
                + UUID.randomUUID() + ".txt";

        String titleB = "private-retrieval-b-"
                + UUID.randomUUID() + ".txt";

        ingestDocument(
                tokenA,
                titleA,
                "Asterion uses PostgreSQL partitioning for relational database scalability."
        );

        ingestDocument(
                tokenB,
                titleB,
                "Zephyr uses Apache Kafka event streaming for distributed messaging architecture."
        );

        String question = """
                Explain Zephyr Apache Kafka event streaming
                and distributed messaging architecture.
                """;

        String askPayload = objectMapper.writeValueAsString(
                Map.of(
                        "question", question,
                        "topK", 3
                )
        );

        // User A must never receive User B's private document citation.
        mockMvc.perform(post("/api/v1/chat/ask")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(askPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.citations[*].documentTitle")
                        .value(org.hamcrest.Matchers.not(
                                org.hamcrest.Matchers.hasItem(titleB))));

        // User B must be able to retrieve their own private document.
        mockMvc.perform(post("/api/v1/chat/ask")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(askPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.citations[*].documentTitle")
                        .value(org.hamcrest.Matchers.hasItem(titleB)));
    }

    // =====================================================
    // ADMIN USER MANAGEMENT AUTHORIZATION TESTS
    // =====================================================

    @Test
    void shouldPreventUserFromListingAdminUsers() throws Exception {

        String email = "admin-access-user-" + UUID.randomUUID()
                + "@example.test";

        String token = registerAndGetToken(email, "Regular User");

        mockMvc.perform(get("/api/v1/admin/users")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldAllowAdminToListUsers() throws Exception {

        String email = "admin-list-" + UUID.randomUUID()
                + "@example.test";

        String token = registerAndGetToken(email, "Administrator");

        assignRoleForTest(email, UserRole.ADMIN);

        mockMvc.perform(get("/api/v1/admin/users")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void shouldPreventAdminFromChangingUserRoles() throws Exception {

        String adminEmail = "admin-change-" + UUID.randomUUID()
                + "@example.test";

        String targetEmail = "admin-target-" + UUID.randomUUID()
                + "@example.test";

        String adminToken = registerAndGetToken(
                adminEmail,
                "Administrator"
        );

        registerAndGetToken(targetEmail, "Target User");

        assignRoleForTest(adminEmail, UserRole.ADMIN);

        var target = userAccountRepository.findByEmail(targetEmail)
                .orElseThrow();

        String payload = """
                {
                  "role": "ADMIN"
                }
                """;

        mockMvc.perform(patch(
                        "/api/v1/admin/users/{id}/role",
                        target.getId()
                )
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        assertEquals(
                UserRole.USER,
                userAccountRepository.findByEmail(targetEmail)
                        .orElseThrow()
                        .getRole()
        );
    }

    @Test
    void shouldAllowSuperAdminToPromoteUserToAdmin() throws Exception {

        String superAdminEmail = "super-admin-promote-"
                + UUID.randomUUID() + "@example.test";

        String targetEmail = "promote-target-"
                + UUID.randomUUID() + "@example.test";

        String superAdminToken = registerAndGetToken(
                superAdminEmail,
                "Platform Administrator"
        );

        registerAndGetToken(targetEmail, "Promotion Target");

        assignRoleForTest(superAdminEmail, UserRole.SUPER_ADMIN);

        var target = userAccountRepository.findByEmail(targetEmail)
                .orElseThrow();

        String payload = """
                {
                  "role": "ADMIN"
                }
                """;

        mockMvc.perform(patch(
                        "/api/v1/admin/users/{id}/role",
                        target.getId()
                )
                        .header(
                                "Authorization",
                                "Bearer " + superAdminToken
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));

        assertEquals(
                UserRole.ADMIN,
                userAccountRepository.findByEmail(targetEmail)
                        .orElseThrow()
                        .getRole()
        );
    }

    @Test
    void shouldPreventSuperAdminAssignmentThroughAdminApi()
            throws Exception {

        String superAdminEmail = "super-admin-protect-"
                + UUID.randomUUID() + "@example.test";

        String targetEmail = "super-admin-target-"
                + UUID.randomUUID() + "@example.test";

        String superAdminToken = registerAndGetToken(
                superAdminEmail,
                "Platform Administrator"
        );

        registerAndGetToken(targetEmail, "Protected Target");

        assignRoleForTest(superAdminEmail, UserRole.SUPER_ADMIN);

        var target = userAccountRepository.findByEmail(targetEmail)
                .orElseThrow();

        String payload = """
                {
                  "role": "SUPER_ADMIN"
                }
                """;

        mockMvc.perform(patch(
                        "/api/v1/admin/users/{id}/role",
                        target.getId()
                )
                        .header(
                                "Authorization",
                                "Bearer " + superAdminToken
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());

        assertEquals(
                UserRole.USER,
                userAccountRepository.findByEmail(targetEmail)
                        .orElseThrow()
                        .getRole()
        );
    }

    // =====================================================
    // SUPER_ADMIN DOCUMENT VISIBILITY TESTS
    // =====================================================

    @Test
    void shouldPreventRegularUserFromListingAllAdminDocuments()
            throws Exception {

        String email = "regular-doc-admin-"
                + UUID.randomUUID() + "@example.test";

        String token = registerAndGetToken(email, "Regular User");

        mockMvc.perform(get("/api/v1/admin/documents")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldPreventAdminFromListingAllAdminDocuments()
            throws Exception {

        String email = "admin-doc-list-"
                + UUID.randomUUID() + "@example.test";

        String token = registerAndGetToken(email, "Administrator");

        assignRoleForTest(email, UserRole.ADMIN);

        mockMvc.perform(get("/api/v1/admin/documents")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }


    @Test
    void shouldAllowSuperAdminToListDocumentsFromAllUsers()
            throws Exception {

        String ownerEmail = "document-owner-"
                + UUID.randomUUID() + "@example.test";

        String superAdminEmail = "document-super-admin-"
                + UUID.randomUUID() + "@example.test";

        String ownerToken = registerAndGetToken(
                ownerEmail,
                "Document Owner"
        );

        String superAdminToken = registerAndGetToken(
                superAdminEmail,
                "Platform Administrator"
        );

        String documentTitle = "Cross-user-admin-document-"
                + UUID.randomUUID();

        ingestDocument(
                ownerToken,
                documentTitle,
                "This document belongs to a regular user. "
                        + "It must be visible in the SUPER_ADMIN "
                        + "administrative document listing."
        );

        assignRoleForTest(superAdminEmail, UserRole.SUPER_ADMIN);

        // SUPER_ADMIN can list documents from all users.
        mockMvc.perform(get("/api/v1/admin/documents")
                        .header(
                                "Authorization",
                                "Bearer " + superAdminToken
                        ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].title")
                        .value(org.hamcrest.Matchers.hasItem(documentTitle)))
                .andExpect(jsonPath("$[*].uploadedBy")
                        .value(org.hamcrest.Matchers.hasItem(ownerEmail)));

        // SUPER_ADMIN pagination must return a plain JSON array.
        mockMvc.perform(get("/api/v1/admin/documents")
                        .param("page", "0")
                        .param("size", "1")
                        .header(
                                "Authorization",
                                "Bearer " + superAdminToken
                        ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // Invalid pagination parameters must be rejected.
        mockMvc.perform(get("/api/v1/admin/documents")
                        .param("size", "101")
                        .header(
                                "Authorization",
                                "Bearer " + superAdminToken
                        ))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldPreventRegularUserFromAccessingAdminDocumentDetailsAndDeletion()
            throws Exception {

        String ownerEmail = "regular-document-owner-"
                + UUID.randomUUID() + "@example.test";

        String token = registerAndGetToken(
                ownerEmail,
                "Regular Document Owner"
        );

        Long documentId = ingestDocument(
                token,
                "regular-private-document.txt",
                "This document must remain protected from regular users."
        );

        mockMvc.perform(get("/api/v1/admin/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/admin/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        assertTrue(knowledgeDocumentRepository.existsById(documentId));
    }

    @Test
    void shouldPreventAdminFromAccessingAdminDocumentDetailsAndDeletion()
            throws Exception {

        String ownerEmail = "admin-document-owner-"
                + UUID.randomUUID() + "@example.test";

        String adminEmail = "admin-document-access-"
                + UUID.randomUUID() + "@example.test";

        String ownerToken = registerAndGetToken(
                ownerEmail,
                "Document Owner"
        );

        String adminToken = registerAndGetToken(
                adminEmail,
                "Administrator"
        );

        Long documentId = ingestDocument(
                ownerToken,
                "admin-protected-document.txt",
                "An ADMIN must not inspect or delete this document."
        );

        assignRoleForTest(adminEmail, UserRole.ADMIN);

        mockMvc.perform(get("/api/v1/admin/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/admin/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        assertTrue(knowledgeDocumentRepository.existsById(documentId));
    }

    @Test
    void shouldAllowSuperAdminToViewAndDeleteAnotherUsersDocument()
            throws Exception {

        String ownerEmail = "super-admin-document-owner-"
                + UUID.randomUUID() + "@example.test";

        String superAdminEmail = "super-admin-document-access-"
                + UUID.randomUUID() + "@example.test";

        String ownerToken = registerAndGetToken(
                ownerEmail,
                "Document Owner"
        );

        String superAdminToken = registerAndGetToken(
                superAdminEmail,
                "Platform Administrator"
        );

        String documentTitle = "super-admin-managed-"
                + UUID.randomUUID() + ".txt";

        Long documentId = ingestDocument(
                ownerToken,
                documentTitle,
                "This document belongs to another user. "
                        + "A SUPER_ADMIN can inspect its metadata "
                        + "and delete it through administrative endpoints."
        );

        assignRoleForTest(superAdminEmail, UserRole.SUPER_ADMIN);

        // SUPER_ADMIN can inspect metadata belonging to another user.
        mockMvc.perform(get("/api/v1/admin/documents/{id}", documentId)
                        .header(
                                "Authorization",
                                "Bearer " + superAdminToken
                        ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(documentId.intValue()))
                .andExpect(jsonPath("$.title").value(documentTitle))
                .andExpect(jsonPath("$.uploadedBy").value(ownerEmail))
                .andExpect(jsonPath("$.content").doesNotExist())
                .andExpect(jsonPath("$.embeddingCsv").doesNotExist());

        // Confirm chunks exist before deletion.
        assertFalse(
                documentChunkRepository
                        .findByDocumentIdOrderByChunkIndexAsc(documentId)
                        .isEmpty()
        );

        // SUPER_ADMIN can delete the document through the admin endpoint.
        mockMvc.perform(delete("/api/v1/admin/documents/{id}", documentId)
                        .header(
                                "Authorization",
                                "Bearer " + superAdminToken
                        ))
                .andExpect(status().isNoContent());

        // Both document and chunks must be deleted.
        assertFalse(knowledgeDocumentRepository.existsById(documentId));

        assertTrue(
                documentChunkRepository
                        .findByDocumentIdOrderByChunkIndexAsc(documentId)
                        .isEmpty()
        );

        // The original owner must no longer see the deleted document.
        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id")
                        .value(org.hamcrest.Matchers.not(
                                org.hamcrest.Matchers.hasItem(
                                        documentId.intValue()
                                )
                        )));
    }

    @Test
    void shouldAllowCorsPreflightFromConfiguredOrigin() throws Exception {
        mockMvc.perform(options("/api/v1/auth/refresh")
                        .header("Origin", "http://localhost:3001")
                        .header("Access-Control-Request-Method", "POST")
                        .header(
                                "Access-Control-Request-Headers",
                                "authorization,content-type,x-refresh-request"
                        ))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Access-Control-Allow-Origin",
                        "http://localhost:3001"
                ))
                .andExpect(header().string(
                        "Access-Control-Allow-Credentials",
                        "true"
                ))
                .andExpect(header().string(
                        "Access-Control-Allow-Methods",
                        org.hamcrest.Matchers.containsString("POST")
                ))
                .andExpect(header().string(
                        "Access-Control-Allow-Headers",
                        org.hamcrest.Matchers.containsString("x-refresh-request")
                ));
    }

    @Test
    void shouldRejectCorsPreflightFromUntrustedOrigin() throws Exception {
        mockMvc.perform(options("/api/v1/auth/refresh")
                        .header("Origin", "https://untrusted.example")
                        .header("Access-Control-Request-Method", "POST")
                        .header(
                                "Access-Control-Request-Headers",
                                "x-refresh-request"
                        ))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(
                        "Access-Control-Allow-Origin"
                ));
    }


    // =====================================================
    // TEST HELPER METHODS
    // =====================================================

    private void assignRoleForTest(String email, UserRole role) {

        var user = userAccountRepository.findByEmail(email)
                .orElseThrow();

        user.setRole(role);

        userAccountRepository.save(user);
    }

    private void deleteTestDocument(Long documentId) {
        if (documentId == null
                || !knowledgeDocumentRepository.existsById(documentId)) {
            return;
        }

        adminDocumentService.deleteDocument(documentId);
    }

    private void deleteTestUser(String email) {
        refreshTokenSessionRepository.deleteByUserAccount_Email(email);
        userAccountRepository.findByEmail(email)
                .ifPresent(userAccountRepository::delete);
        userAccountRepository.flush();
    }

    private String chatAskPayload() {
        return """
                {
                  "question": "What does my knowledge base contain?",
                  "topK": 3
                }
                """;
    }

    private byte[] rawTextPayloadAtSize(
            String title,
            String content,
            long targetBytes
    ) throws Exception {
        String json = objectMapper.writeValueAsString(Map.of(
                "title", title,
                "content", content
        ));
        int jsonBytes = json.getBytes(StandardCharsets.UTF_8).length;
        if (targetBytes < jsonBytes || targetBytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "Requested test body size cannot be represented"
            );
        }

        return (json + " ".repeat(Math.toIntExact(targetBytes - jsonBytes)))
                .getBytes(StandardCharsets.UTF_8);
    }

    private byte[] pdfWithPages(int pageCount) throws Exception {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            for (int index = 0; index < pageCount; index++) {
                document.addPage(new PDPage());
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private String wordsForChunkCount(int requestedChunks) {
        int step = chunkSizeWords - chunkOverlapWords;
        int wordCount = chunkSizeWords + (requestedChunks - 1) * step;
        return "word ".repeat(wordCount - 1) + "word";
    }

    private void assertProtectedEndpointsReject(String token)
            throws Exception {

        mockMvc.perform(post("/api/v1/chat/ask")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(chatAskPayload()))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    private void assertDocumentMutationsUnauthorized(
            String authorization,
            Long existingDocumentId,
            List<String> attemptedDocumentTitles,
            TestDataCleanup cleanup
    ) throws Exception {

        String textTitle = "rejected-text-" + UUID.randomUUID();
        String uploadFilename = "rejected-upload-" + UUID.randomUUID() + ".txt";
        attemptedDocumentTitles.add(textTitle);
        attemptedDocumentTitles.add(uploadFilename);
        cleanup.trackDocumentTitle(textTitle);
        cleanup.trackDocumentTitle(uploadFilename);

        MockHttpServletRequestBuilder textRequest = post(
                        "/api/v1/documents/text")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "title", textTitle,
                        "content", "This request must not create a document."
                )));
        MockMultipartHttpServletRequestBuilder uploadRequest = multipart(
                        "/api/v1/documents/upload")
                .file(new MockMultipartFile(
                        "file",
                        uploadFilename,
                        "text/plain",
                        "This upload must not create a document."
                                .getBytes(StandardCharsets.UTF_8)
                ));
        MockHttpServletRequestBuilder deleteRequest = delete(
                "/api/v1/documents/{id}", existingDocumentId);

        if (authorization != null) {
            textRequest.header("Authorization", authorization);
            uploadRequest.header("Authorization", authorization);
            deleteRequest.header("Authorization", authorization);
        }

        cleanup.snapshotExistingDocumentIds(textTitle);
        mockMvc.perform(textRequest).andExpect(status().isUnauthorized());
        cleanup.snapshotExistingDocumentIds(uploadFilename);
        mockMvc.perform(uploadRequest).andExpect(status().isUnauthorized());
        mockMvc.perform(deleteRequest).andExpect(status().isUnauthorized());
    }

    private class TestDataCleanup implements AutoCloseable {

        private final List<String> userEmails = new ArrayList<>();
        private final List<Long> documentIds = new ArrayList<>();
        private final List<String> documentTitles = new ArrayList<>();
        private final Map<String, Set<Long>> preExistingDocumentIdsByTitle =
                new HashMap<>();

        void trackUser(String email) {
            userEmails.add(email);
        }

        void trackDocument(Long id) {
            if (id != null) {
                documentIds.add(id);
            }
        }

        void trackDocumentTitle(String title) {
            documentTitles.add(title);
        }

        void snapshotExistingDocumentIds(String title) {
            Set<Long> existingIds = new HashSet<>();
            for (var document : knowledgeDocumentRepository.findAll()) {
                if (title.equals(document.getTitle())) {
                    existingIds.add(document.getId());
                }
            }
            preExistingDocumentIdsByTitle.put(title, existingIds);
        }

        @Override
        public void close() {
            RuntimeException cleanupFailure = null;
            List<Long> idsToDelete = new ArrayList<>(documentIds);

            try {
                for (var document : knowledgeDocumentRepository.findAll()) {
                    Set<Long> preExistingIds =
                            preExistingDocumentIdsByTitle.getOrDefault(
                                    document.getTitle(), Set.of());
                    if (documentTitles.contains(document.getTitle())
                            && !preExistingIds.contains(document.getId())
                            && !idsToDelete.contains(document.getId())) {
                        idsToDelete.add(document.getId());
                    }
                }
            } catch (RuntimeException exception) {
                cleanupFailure = exception;
            }

            for (Long id : idsToDelete) {
                try {
                    deleteTestDocument(id);
                } catch (RuntimeException exception) {
                    if (cleanupFailure == null) {
                        cleanupFailure = exception;
                    } else {
                        cleanupFailure.addSuppressed(exception);
                    }
                }
            }

            for (String email : userEmails) {
                try {
                    deleteTestUser(email);
                } catch (RuntimeException exception) {
                    if (cleanupFailure == null) {
                        cleanupFailure = exception;
                    } else {
                        cleanupFailure.addSuppressed(exception);
                    }
                }
            }

            if (cleanupFailure != null) {
                throw cleanupFailure;
            }
        }
    }

    private String expiredTokenFor(String subject) {
        Instant now = Instant.now();

        return Jwts.builder()
                .subject(subject)
                .claim("role", UserRole.USER.name())
                .issuedAt(Date.from(now.minusSeconds(120)))
                .expiration(Date.from(now.minusSeconds(60)))
                .signWith(testSigningKey())
                .compact();
    }

    private SecretKey testSigningKey() {
        return Keys.hmacShaKeyFor(Decoders.BASE64.decode(testJwtSecret));
    }

    private String registrationPayload(
            String email,
            String password,
            String fullName
    ) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", password,
                "fullName", fullName
        ));
    }
    private record RegisteredSession(
            String accessToken,
            String refreshToken
    ) {}

    private String registerAndGetToken(
            String email,
            String fullName
    ) throws Exception {
        return registerAndGetSession(email, fullName).accessToken();
    }

    private RegisteredSession registerAndGetSession(
            String email,
            String fullName
    ) throws Exception {

        String payload = """
                {
                  "email": "%s",
                  "password": "Password@123",
                  "fullName": "%s"
                }
                """.formatted(email, fullName);

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        JsonNode response = objectMapper.readTree(
                result.getResponse().getContentAsString()
        );

        jakarta.servlet.http.Cookie refreshCookie =
                result.getResponse().getCookie("refresh_token");

        if (refreshCookie == null || refreshCookie.getValue().isBlank()) {
            throw new IllegalStateException(
                    "Registration response did not include a refresh cookie."
            );
        }

        return new RegisteredSession(
                response.get("accessToken").asText(),
                refreshCookie.getValue()
        );
    }
    private Long ingestDocument(
            String token,
            String title,
            String content
    ) throws Exception {

        String payload = objectMapper.writeValueAsString(
                Map.of(
                        "title", title,
                        "content", content
                )
        );

        MvcResult result = mockMvc.perform(post("/api/v1/documents/text")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode response = objectMapper.readTree(
                result.getResponse().getContentAsString()
        );

        return response.get("id").asLong();
    }

}
