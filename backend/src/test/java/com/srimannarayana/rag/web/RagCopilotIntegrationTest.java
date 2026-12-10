
package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.srimannarayana.rag.domain.UserRole;
import com.srimannarayana.rag.repository.DocumentChunkRepository;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;
import com.srimannarayana.rag.repository.UserAccountRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
    private KnowledgeDocumentRepository knowledgeDocumentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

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

        // User A must see only their own document.
        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].title")
                        .value(org.hamcrest.Matchers.hasItem(titleA)))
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

    // =====================================================
    // TEST HELPER METHODS
    // =====================================================

    private void assignRoleForTest(String email, UserRole role) {

        var user = userAccountRepository.findByEmail(email)
                .orElseThrow();

        user.setRole(role);

        userAccountRepository.save(user);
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
    private String registerAndGetToken(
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
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        JsonNode response = objectMapper.readTree(
                result.getResponse().getContentAsString()
        );

        return response.get("token").asText();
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
