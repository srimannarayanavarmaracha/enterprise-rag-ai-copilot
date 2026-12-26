package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.srimannarayana.rag.repository.DocumentChunkRepository;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.mock;

class HybridRetrievalVectorCodecTest {

    private final HybridRetrievalService service = new HybridRetrievalService(
            mock(DocumentChunkRepository.class),
            mock(LocalEmbeddingService.class),
            mock(EmbeddingProfileService.class)
    );

    @Test
    void roundTripsFiniteEmbeddingValues() {
        float[] expected = {0.25f, -0.5f, 1.0f};
        assertArrayEquals(expected,
                service.deserializeVector(service.serializeVector(expected)),
                0.00001f);
    }

    @Test
    void rejectsNonFiniteValuesDuringSerialization() {
        assertThrows(IllegalArgumentException.class,
                () -> service.serializeVector(new float[]{1.0f, Float.NaN}));
        assertThrows(IllegalArgumentException.class,
                () -> service.serializeVector(new float[]{Float.POSITIVE_INFINITY}));
    }

    @Test
    void treatsMalformedOrNonFiniteStoredVectorsAsUnavailable() {
        assertEquals(0, service.deserializeVector("1.0,not-a-number").length);
        assertEquals(0, service.deserializeVector("1.0,NaN").length);
        assertEquals(0, service.deserializeVector("1.0,Infinity").length);
        assertEquals(0, service.deserializeVector("1.0,").length);
    }

    @Test
    void rejectsVectorsBeyondSupportedDimensionLimit() {
        assertThrows(IllegalArgumentException.class,
                () -> service.serializeVector(new float[4097]));
        assertEquals(0, service.deserializeVector("0,".repeat(4096) + "0").length);
    }
}
