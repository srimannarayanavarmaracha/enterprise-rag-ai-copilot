package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LocalEmbeddingServiceTest {

    private LocalEmbeddingService service;

    @BeforeEach
    void setUp() {
        service = new LocalEmbeddingService();
    }

    @Test
    void generatesExactly768Dimensions() {
        assertEquals(
                768,
                service.embed("Spring Boot PostgreSQL retrieval").length
        );
    }

    @Test
    void generatesDeterministicVectors() {
        String text = "Deterministic local embedding test";

        assertArrayEquals(
                service.embed(text),
                service.embed(text)
        );
    }

    @Test
    void normalizesNonEmptyVectors() {
        float[] vector = service.embed(
                "Spring Boot PostgreSQL vector retrieval"
        );

        double squaredNorm = 0.0;

        for (float value : vector) {
            assertTrue(Float.isFinite(value));
            squaredNorm += (double) value * value;
        }

        assertEquals(1.0, Math.sqrt(squaredNorm), 1.0e-5);
    }

    @Test
    void returnsZeroVectorForBlankInput() {
        float[] vector = service.embed(" ");

        assertEquals(768, vector.length);

        for (float value : vector) {
            assertEquals(0.0f, value);
        }
    }

    @Test
    void doesNotDependOnDefaultLocale() {
        float[] expected = service.embed("Spring DATABASE retrieval");

        java.util.Locale original = java.util.Locale.getDefault();

        try {
            java.util.Locale.setDefault(
                    java.util.Locale.forLanguageTag("tr-TR")
            );

            assertArrayEquals(
                    expected,
                    service.embed("Spring DATABASE retrieval")
            );
        } finally {
            java.util.Locale.setDefault(original);
        }
    }

    @Test
    void createsNormalizedNonzeroVectorForSingleCharacterInput() {
        float[] vector = service.embed("x");

        double squaredNorm = 0.0;
        for (float value : vector) {
            assertTrue(Float.isFinite(value));
            squaredNorm += (double) value * value;
        }

        assertEquals(1.0, Math.sqrt(squaredNorm), 1.0e-5);
    }

    @Test
    void createsNormalizedNonzeroVectorForPunctuationOnlyInput() {
        float[] vector = service.embed("!!!");

        double squaredNorm = 0.0;
        for (float value : vector) {
            assertTrue(Float.isFinite(value));
            squaredNorm += (double) value * value;
        }

        assertEquals(1.0, Math.sqrt(squaredNorm), 1.0e-5);
    }

    @Test
    void serializesExactly768FiniteValuesInPostgreSqlVectorSyntax() {
        float[] vector = service.embed("Spring Boot PostgreSQL");
        String serialized = service.serializePgVector(vector);

        assertTrue(serialized.startsWith("["));
        assertTrue(serialized.endsWith("]"));
        assertEquals(768, serialized.substring(1, serialized.length() - 1)
                .split(",", -1).length);
    }

    @Test
    void rejectsInvalidPgVectorDimensionsAndValues() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.serializePgVector(new float[64])
        );

        float[] nonFinite = service.embed("valid text");
        nonFinite[0] = Float.NaN;
        assertThrows(
                IllegalArgumentException.class,
                () -> service.serializePgVector(nonFinite)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.serializePgVector(new float[768])
        );
    }
    @Test
    void exposesStableProfileMetadata() {
        assertEquals(768, LocalEmbeddingService.DIMENSIONS);
        assertEquals("local", LocalEmbeddingService.PROVIDER);
        assertEquals("signed-feature-hash", LocalEmbeddingService.MODEL);
        assertEquals("v1", LocalEmbeddingService.MODEL_REVISION);
        assertEquals("L2", LocalEmbeddingService.NORMALIZATION);
    }
}