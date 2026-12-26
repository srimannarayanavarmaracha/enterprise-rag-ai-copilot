package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.PdfIngestionCapacityException;

import org.junit.jupiter.api.Test;

class PdfIngestionLimiterTest {

    @Test
    void rejectsWhenConfiguredPdfSlotsAreOccupiedAndReleasesOnClose() {
        RagLimitsProperties limits = new RagLimitsProperties(
                new RagLimitsProperties.Ingestion(
                        255, 262144, 500, 15728640, 500,
                        8192, 4, 1, 120, 25),
                new RagLimitsProperties.Http(2097152, 15728640, 16777216, 2),
                new RagLimitsProperties.Chat(512, 4, 16384));
        PdfIngestionLimiter limiter = new PdfIngestionLimiter(limits);

        try (PdfIngestionLimiter.Permit ignored = limiter.acquire()) {
            assertThrows(PdfIngestionCapacityException.class, limiter::acquire);
        }

        assertDoesNotThrow(() -> {
            try (PdfIngestionLimiter.Permit ignored = limiter.acquire()) {
                // Permit is available again after the previous lease closes.
            }
        });
    }
}
