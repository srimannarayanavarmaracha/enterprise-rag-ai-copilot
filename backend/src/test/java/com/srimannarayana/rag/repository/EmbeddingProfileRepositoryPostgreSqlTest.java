package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.EmbeddingProfile;
import com.srimannarayana.rag.rag.EmbeddingProfileService;
import com.srimannarayana.rag.rag.LocalEmbeddingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
@Import({EmbeddingProfileService.class, LocalEmbeddingService.class})
class EmbeddingProfileRepositoryPostgreSqlTest {

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(
                    DockerImageName.parse("pgvector/pgvector:pg16")
            );

    @DynamicPropertySource
    static void configureDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name",
                () -> "org.postgresql.Driver");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EmbeddingProfileRepository repository;

    @Autowired
    private EmbeddingProfileService profileService;

    @Test
    void mapsAndReadsActiveEmbeddingProfileUsingPostgreSql() {
        jdbcTemplate.update("""
                INSERT INTO embedding_profiles (
                    provider,
                    model,
                    model_revision,
                    dimensions,
                    document_task_type,
                    query_task_type,
                    normalization,
                    active,
                    created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                """,
                "local",
                "signed-feature-hash",
                "v1",
                768,
                "LOCAL_FEATURE_HASH",
                "LOCAL_FEATURE_HASH",
                "L2",
                true
        );

        List<EmbeddingProfile> activeProfiles =
                repository.findAllByActiveTrueOrderByIdAsc();

        assertEquals(1, activeProfiles.size());

        EmbeddingProfile profile = activeProfiles.get(0);

        assertNotNull(profile.getId());
        assertEquals("local", profile.getProvider());
        assertEquals("signed-feature-hash", profile.getModel());
        assertEquals("v1", profile.getModelRevision());
        assertEquals(768, profile.getDimensions());
        assertEquals("LOCAL_FEATURE_HASH", profile.getDocumentTaskType());
        assertEquals("LOCAL_FEATURE_HASH", profile.getQueryTaskType());
        assertEquals("L2", profile.getNormalization());
        assertTrue(profile.isActive());
        assertNotNull(profile.getCreatedAt());

        EmbeddingProfile validatedProfile =
                profileService.requireActiveLocalProfile();

        assertEquals(profile.getId(), validatedProfile.getId());
    }
}