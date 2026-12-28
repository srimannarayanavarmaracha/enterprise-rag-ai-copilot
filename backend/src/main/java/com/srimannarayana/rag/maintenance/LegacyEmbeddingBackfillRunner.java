
package com.srimannarayana.rag.maintenance;

import com.srimannarayana.rag.rag.LegacyEmbeddingBackfillService;
import com.srimannarayana.rag.rag.LegacyEmbeddingBackfillService.BackfillBatchResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("maintenance")
@ConditionalOnProperty(
        prefix = "rag.maintenance.legacy-embedding-backfill",
        name = "enabled",
        havingValue = "true"
)
public class LegacyEmbeddingBackfillRunner implements ApplicationRunner {

    private static final Logger log =
            LoggerFactory.getLogger(LegacyEmbeddingBackfillRunner.class);
    private static final int MAX_BATCH_SIZE = 500;
    private final LegacyEmbeddingBackfillService backfillService;
    private final int batchSize;

    public LegacyEmbeddingBackfillRunner(
            LegacyEmbeddingBackfillService backfillService,
            @Value("${rag.maintenance.legacy-embedding-backfill.batch-size:10}")
            int batchSize
    ) {
        this.backfillService = backfillService;
        this.batchSize = batchSize;
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "Legacy embedding backfill batch size must be between 1 and "
                            + MAX_BATCH_SIZE
            );
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        log.info(
                "Starting explicitly enabled legacy embedding backfill. Batch size: {}",
                batchSize
        );

        BackfillBatchResult result =
                backfillService.backfillNextBatch(batchSize);

        log.info(
                "Legacy embedding backfill batch completed. " +
                        "Selected: {}, Updated: {}, Skipped: {}, Remaining eligible: {}, " +
                        "Embedding profile ID: {}",
                result.selected(),
                result.updated(),
                result.skipped(),
                result.remainingEligible(),
                result.embeddingProfileId()
        );
    }
}
