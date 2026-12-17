package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.IngestionCapacityException;

import org.junit.jupiter.api.Test;

class IngestionCapacityLimiterTest {

    @Test
    void rejectsWhenCapacityIsExhaustedAndReleasesOnClose() {
        RagLimitsProperties limits = new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, 262144, 500, 15728640, 500,
                        8192, 1, 1, 120, 25),
                new RagLimitsProperties.Http(
                        2097152, 15728640, 16777216, 2),
                new RagLimitsProperties.Chat(512, 4, 16384)
        );

        IngestionCapacityLimiter limiter =
                new IngestionCapacityLimiter(limits);

        try (IngestionCapacityLimiter.Permit ignored = limiter.acquire()) {
            assertThrows(
                    IngestionCapacityException.class,
                    limiter::acquire
            );
        }

        assertDoesNotThrow(() -> {
            try (IngestionCapacityLimiter.Permit ignored = limiter.acquire()) {
                // Permit becomes available again after close.
            }
        });
    }
}