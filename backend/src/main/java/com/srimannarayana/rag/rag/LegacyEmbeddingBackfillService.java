package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.EmbeddingProfile;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LegacyEmbeddingBackfillService {

    private static final int DEFAULT_BATCH_SIZE = 100;
    private static final int MAX_BATCH_SIZE = 500;

    private static final String FIND_LEGACY_CHUNKS_SQL = """
            SELECT id, content
            FROM public.document_chunks
            WHERE embedding IS NULL
              AND embedding_profile_id IS NULL
            ORDER BY id ASC
            LIMIT ?
            """;

    private static final String UPDATE_NATIVE_EMBEDDING_SQL = """
            UPDATE public.document_chunks
            SET embedding = CAST(? AS vector),
                embedding_profile_id = ?
            WHERE id = ?
              AND embedding IS NULL
              AND embedding_profile_id IS NULL
            """;

    private static final String COUNT_LEGACY_CHUNKS_SQL = """
            SELECT COUNT(*)
            FROM public.document_chunks
            WHERE embedding IS NULL
              AND embedding_profile_id IS NULL
            """;

    private final JdbcTemplate jdbcTemplate;
    private final LocalEmbeddingService localEmbeddingService;
    private final EmbeddingProfileService embeddingProfileService;

    public LegacyEmbeddingBackfillService(
            JdbcTemplate jdbcTemplate,
            LocalEmbeddingService localEmbeddingService,
            EmbeddingProfileService embeddingProfileService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.localEmbeddingService = localEmbeddingService;
        this.embeddingProfileService = embeddingProfileService;
    }

    public record BackfillBatchResult(
            int selected,
            int updated,
            int skipped,
            long remainingEligible,
            Long embeddingProfileId
    ) {}

    private record LegacyChunk(
            Long id,
            String content
    ) {}

    /**
     * Processes one bounded batch of legacy chunks.
     *
     * The complete batch is transactional. If embedding generation or
     * persistence fails for any selected row, all updates in this batch
     * are rolled back.
     *
     * This method does not run automatically at application startup.
     */
    @Transactional
    public BackfillBatchResult backfillNextBatch() {
        return backfillNextBatch(DEFAULT_BATCH_SIZE);
    }

    /**
     * Processes one caller-selected batch.
     *
     * Only rows with both native embedding columns null are eligible.
     * Existing CSV values and chunk content are never modified.
     */
    @Transactional
    public BackfillBatchResult backfillNextBatch(int batchSize) {
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "Batch size must be between 1 and "
                            + MAX_BATCH_SIZE
            );
        }

        EmbeddingProfile profile =
                embeddingProfileService.requireActiveLocalProfile();

        if (profile.getId() == null) {
            throw new IllegalStateException(
                    "The active embedding profile has no database ID"
            );
        }

        List<LegacyChunk> legacyChunks = jdbcTemplate.query(
                FIND_LEGACY_CHUNKS_SQL,
                preparedStatement ->
                        preparedStatement.setInt(1, batchSize),
                (resultSet, rowNumber) -> new LegacyChunk(
                        resultSet.getLong("id"),
                        resultSet.getString("content")
                )
        );

        int updated = 0;
        int skipped = 0;

        for (LegacyChunk chunk : legacyChunks) {
            if (chunk.content() == null || chunk.content().isBlank()) {
                throw new IllegalStateException(
                        "Cannot backfill chunk " + chunk.id()
                                + " because its content is blank"
                );
            }

            float[] vector =
                    localEmbeddingService.embed(chunk.content());

            String pgVector =
                    localEmbeddingService.serializePgVector(vector);

            int rowsUpdated = jdbcTemplate.update(
                    UPDATE_NATIVE_EMBEDDING_SQL,
                    pgVector,
                    profile.getId(),
                    chunk.id()
            );

            if (rowsUpdated == 1) {
                updated++;
            } else if (rowsUpdated == 0) {
                // Another transaction may have populated this row
                // after our initial SELECT. Never overwrite it.
                skipped++;
            } else {
                throw new IllegalStateException(
                        "Unexpected number of rows updated for chunk "
                                + chunk.id() + ": " + rowsUpdated
                );
            }
        }

        Long remainingEligible = jdbcTemplate.queryForObject(
                COUNT_LEGACY_CHUNKS_SQL,
                Long.class
        );

        return new BackfillBatchResult(
                legacyChunks.size(),
                updated,
                skipped,
                remainingEligible == null ? 0L : remainingEligible,
                profile.getId()
        );
    }
}