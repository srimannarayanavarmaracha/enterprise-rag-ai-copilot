package com.srimannarayana.rag.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("test & !postgres-concurrency")
public class TestEmbeddingProfileInitializer implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    public TestEmbeddingProfileInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        jdbcTemplate.execute(
                "CREATE DOMAIN IF NOT EXISTS vector AS VARCHAR(20000)"
        );
        jdbcTemplate.execute(
                "ALTER TABLE document_chunks ADD COLUMN IF NOT EXISTS embedding vector"
        );
        jdbcTemplate.execute(
                "ALTER TABLE document_chunks ADD COLUMN IF NOT EXISTS embedding_profile_id BIGINT"
        );

        Integer activeCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM embedding_profiles WHERE active = TRUE",
                Integer.class
        );

        if (activeCount == null || activeCount != 0) {
            return;
        }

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
                VALUES (
                    'local',
                    'signed-feature-hash',
                    'v1',
                    768,
                    'LOCAL_FEATURE_HASH',
                    'LOCAL_FEATURE_HASH',
                    'L2',
                    TRUE,
                    CURRENT_TIMESTAMP
                )
                """);
    }
}
