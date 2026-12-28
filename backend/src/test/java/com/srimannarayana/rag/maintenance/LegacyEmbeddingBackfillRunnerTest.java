
package com.srimannarayana.rag.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.srimannarayana.rag.rag.LegacyEmbeddingBackfillService;
import com.srimannarayana.rag.rag.LegacyEmbeddingBackfillService.BackfillBatchResult;

import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

class LegacyEmbeddingBackfillRunnerTest {

    private static final String ENABLED_PROPERTY =
            "rag.maintenance.legacy-embedding-backfill.enabled";

    private static final String BATCH_SIZE_PROPERTY =
            "rag.maintenance.legacy-embedding-backfill.batch-size";

    private final LegacyEmbeddingBackfillService backfillService =
            mock(LegacyEmbeddingBackfillService.class);

    @Test
    void doesNotRegisterRunnerOutsideMaintenanceProfile() {
        new ApplicationContextRunner()
                .withUserConfiguration(TestConfiguration.class)
                .withBean(
                        LegacyEmbeddingBackfillService.class,
                        () -> backfillService
                )
                .withPropertyValues(ENABLED_PROPERTY + "=true")
                .run(context -> {
                    assertThat(context)
                            .doesNotHaveBean(LegacyEmbeddingBackfillRunner.class);
                });
    }

    @Test
    void doesNotRegisterRunnerWhenExplicitEnablementIsMissing() {
        maintenanceContext()
                .run(context -> {
                    assertThat(context)
                            .doesNotHaveBean(LegacyEmbeddingBackfillRunner.class);
                });
    }

    @Test
    void usesDefaultBatchSizeWhenNoBatchSizeIsConfigured() throws Exception {
        BackfillBatchResult result =
                new BackfillBatchResult(3, 3, 0, 12L, 1L);

        when(backfillService.backfillNextBatch(10))
                .thenReturn(result);

        maintenanceContext()
                .withPropertyValues(ENABLED_PROPERTY + "=true")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(LegacyEmbeddingBackfillRunner.class);

                    ApplicationArguments arguments =
                            new DefaultApplicationArguments(new String[0]);

                    context.getBean(LegacyEmbeddingBackfillRunner.class)
                            .run(arguments);

                    verify(backfillService).backfillNextBatch(10);
                });
    }

    @Test
    void usesConfiguredBatchSize() throws Exception {
        BackfillBatchResult result =
                new BackfillBatchResult(25, 25, 0, 7L, 1L);

        when(backfillService.backfillNextBatch(25))
                .thenReturn(result);

        maintenanceContext()
                .withPropertyValues(
                        ENABLED_PROPERTY + "=true",
                        BATCH_SIZE_PROPERTY + "=25"
                )
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(LegacyEmbeddingBackfillRunner.class);

                    context.getBean(LegacyEmbeddingBackfillRunner.class)
                            .run(new DefaultApplicationArguments(new String[0]));

                    verify(backfillService).backfillNextBatch(25);
                });
    }

    @Test
    void rejectsBatchSizesOutsideSupportedRange() {
        for (String invalidBatchSize : new String[]{"0", "501"}) {
            maintenanceContext()
                    .withPropertyValues(
                            ENABLED_PROPERTY + "=true",
                            BATCH_SIZE_PROPERTY + "=" + invalidBatchSize
                    )
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure())
                                .hasRootCauseInstanceOf(
                                        IllegalArgumentException.class
                                );
                    });
        }
    }

    @Test
    void propagatesBackfillServiceFailure() {
        RuntimeException expected =
                new RuntimeException("Simulated backfill failure");

        when(backfillService.backfillNextBatch(10))
                .thenThrow(expected);

        maintenanceContext()
                .withPropertyValues(ENABLED_PROPERTY + "=true")
                .run(context -> {
                    LegacyEmbeddingBackfillRunner runner =
                            context.getBean(LegacyEmbeddingBackfillRunner.class);

                    assertThatThrownBy(
                            () -> runner.run(
                                    new DefaultApplicationArguments(new String[0])
                            )
                    ).isSameAs(expected);

                    verify(backfillService).backfillNextBatch(10);
                });
    }

    private ApplicationContextRunner maintenanceContext() {
        return new ApplicationContextRunner()
                .withInitializer(context ->
                        context.getEnvironment()
                                .setActiveProfiles("maintenance")
                )
                .withUserConfiguration(TestConfiguration.class)
                .withBean(
                        LegacyEmbeddingBackfillService.class,
                        () -> backfillService
                );
    }

    @Configuration(proxyBeanMethods = false)
    @Import(LegacyEmbeddingBackfillRunner.class)
    static class TestConfiguration {
    }
}
