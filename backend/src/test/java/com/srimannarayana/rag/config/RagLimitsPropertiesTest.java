package com.srimannarayana.rag.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

class RagLimitsPropertiesTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withInitializer(
                            new ConfigDataApplicationContextInitializer())
                    .withConfiguration(AutoConfigurations.of(
                            ValidationAutoConfiguration.class))
                    .withUserConfiguration(TestConfiguration.class);

    @Test
    void bindsConfiguredStageTwoDefaults() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();

            RagLimitsProperties limits =
                    context.getBean(RagLimitsProperties.class);

            assertThat(limits.ingestion().maxTitleCodePoints()).isEqualTo(255);
            assertThat(limits.ingestion().maxRawTextBytes()).isEqualTo(262144);
            assertThat(limits.http().rawTextMaxBodyBytes()).isEqualTo(2097152);
            assertThat(limits.http().multipartMaxFileBytes()).isEqualTo(15728640);
            assertThat(limits.http().multipartMaxRequestBytes()).isEqualTo(16777216);
            assertThat(limits.http().maxConcurrentMultipartRequests()).isEqualTo(2);
            assertThat(limits.ingestion().maxPdfPages()).isEqualTo(500);
            assertThat(limits.ingestion().maxExtractedTextBytes())
                    .isEqualTo(15728640);
            assertThat(limits.ingestion().maxChunks()).isEqualTo(500);
            assertThat(limits.ingestion().maxChunkBytes()).isEqualTo(8192);
            assertThat(limits.ingestion().maxConcurrentIngestions())
                    .isEqualTo(4);
            assertThat(limits.ingestion().maxConcurrentPdfIngestions()).isEqualTo(2);
            assertThat(limits.ingestion().chunkSizeWords()).isEqualTo(120);
            assertThat(limits.ingestion().chunkOverlapWords()).isEqualTo(25);
            assertThat(limits.chat().maxQuestionCodePoints()).isEqualTo(512);
            assertThat(limits.chat().maxConcurrentRequests()).isEqualTo(4);
        });
    }

    @Test
    void rejectsOutOfRangeNumericLimits() {
        List<String> invalidProperties = List.of(
                "rag.ingestion.max-title-code-points=0",
                "rag.ingestion.max-title-code-points=256",
                "rag.ingestion.max-raw-text-bytes=0",
                "rag.ingestion.max-pdf-pages=0",
                "rag.ingestion.max-extracted-text-bytes=0",
                "rag.ingestion.max-chunks=0",
                "rag.ingestion.max-chunk-bytes=0",
                "rag.ingestion.max-chunk-bytes=8193",
                "rag.ingestion.max-concurrent-ingestions=0",
                "rag.ingestion.max-concurrent-ingestions=17",
                "rag.ingestion.max-concurrent-pdf-ingestions=0",
                "rag.ingestion.max-concurrent-pdf-ingestions=9",
                "rag.ingestion.chunk-size-words=0",
                "rag.http.raw-text-max-body-bytes=0",
                "rag.http.raw-text-max-body-bytes=16777217",
                "rag.http.raw-text-max-body-bytes=2147483647",
                "rag.http.multipart-max-file-bytes=15728641",
                "rag.http.multipart-max-request-bytes=16777217",
                "rag.http.multipart-max-request-bytes=1000000",
                "rag.http.max-concurrent-multipart-requests=0",
                "rag.http.max-concurrent-multipart-requests=17",
                "rag.chat.max-question-code-points=0",
                "rag.chat.max-concurrent-requests=0",
                "rag.chat.max-concurrent-requests=33",
                "rag.chat.max-request-body-bytes=0",
                "rag.chat.max-request-body-bytes=65537"
        );

        for (String invalidProperty : invalidProperties) {
            contextRunner.withPropertyValues(invalidProperty).run(context ->
                    assertThat(context.getStartupFailure())
                            .as("Configuration should reject %s", invalidProperty)
                            .isNotNull());
        }
    }

    @Test
    void acceptsMaximumRawTextWireLimit() {
        contextRunner.withPropertyValues(
                "rag.http.raw-text-max-body-bytes=16777216"
        ).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(RagLimitsProperties.class)
                    .http().rawTextMaxBodyBytes()).isEqualTo(16777216);
        });
    }

    @Test
    void allowsZeroChunkOverlap() {
        contextRunner.withPropertyValues(
                "rag.ingestion.chunk-overlap-words=0"
        ).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(RagLimitsProperties.class)
                    .ingestion().chunkOverlapWords()).isZero();
        });
    }

    @Test
    void rejectsNegativeChunkOverlap() {
        contextRunner.withPropertyValues(
                "rag.ingestion.chunk-overlap-words=-1"
        ).run(context -> assertThat(context.getStartupFailure()).isNotNull());
    }

    @Test
    void rejectsChunkOverlapGreaterThanOrEqualToChunkSize() {
        for (int overlap : List.of(120, 121)) {
            contextRunner.withPropertyValues(
                    "rag.ingestion.chunk-overlap-words=" + overlap
            ).run(context -> assertThat(context.getStartupFailure())
                    .as("Overlap %s must be smaller than chunk size", overlap)
                    .isNotNull());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RagLimitsProperties.class)
    static class TestConfiguration {}
}
