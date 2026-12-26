package com.srimannarayana.rag.rag;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;

/**
 * Deterministic, zero-network local feature hashing.
 *
 * This is a lexical feature representation, not a trained semantic model.
 * The algorithm and dimensions are part of the persisted embedding profile.
 */
@Service
public class LocalEmbeddingService {

    public static final int DIMENSIONS = 768;
    public static final String PROVIDER = "local";
    public static final String MODEL = "signed-feature-hash";
    public static final String MODEL_REVISION = "v1";
    public static final String TASK_TYPE = "LOCAL_FEATURE_HASH";
    public static final String NORMALIZATION = "L2";

    public float[] embed(String text) {
        float[] vector = new float[DIMENSIONS];

        if (text == null || text.isBlank()) {
            return vector;
        }

        List<String> tokens = tokenize(text);

        for (String token : tokens) {
            addFeature(vector, "w:" + token, 1.0f);

            if (token.length() >= 4) {
                for (int i = 0; i <= token.length() - 4; i++) {
                    addFeature(
                            vector,
                            "c4:" + token.substring(i, i + 4),
                            0.25f
                    );
                }
            }
        }

        // Preserve a deterministic nonzero representation for nonblank
        // punctuation-only input rather than persisting a zero vector.
        if (tokens.isEmpty()) {
            addFeature(
                    vector,
                    "raw:" + text.toLowerCase(Locale.ROOT).trim(),
                    1.0f
            );
        }

        normalize(vector);
        return vector;
    }

    private List<String> tokenize(String text) {
        String normalized = text.toLowerCase(Locale.ROOT);
        String[] parts = normalized.split("[^\\p{L}\\p{N}]+");

        List<String> tokens = new ArrayList<>(parts.length);

        for (String part : parts) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }

        return tokens;
    }

    private void addFeature(
            float[] vector,
            String feature,
            float weight
    ) {
        byte[] digest = sha256(feature);

        int bucket = Math.floorMod(
                ((digest[0] & 0xff) << 8) | (digest[1] & 0xff),
                DIMENSIONS
        );

        float sign = (digest[2] & 1) == 0 ? 1.0f : -1.0f;
        vector[bucket] += sign * weight;
    }

    private byte[] sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    exception
            );
        }
    }

    /**
     * Serializes a validated local embedding into PostgreSQL vector literal
     * syntax. This is intentionally separate from the legacy CSV format.
     */
    public String serializePgVector(float[] vector) {
        if (vector == null || vector.length != DIMENSIONS) {
            throw new IllegalArgumentException(
                    "pgvector embedding must contain exactly "
                            + DIMENSIONS + " dimensions"
            );
        }

        double squaredNorm = 0.0;
        StringBuilder result = new StringBuilder(vector.length * 12);
        result.append('[');

        for (int i = 0; i < vector.length; i++) {
            float value = vector[i];

            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException(
                        "pgvector embedding values must be finite"
                );
            }

            squaredNorm += (double) value * value;

            if (i > 0) {
                result.append(',');
            }

            result.append(Float.toString(value));
        }

        if (squaredNorm == 0.0) {
            throw new IllegalArgumentException(
                    "pgvector embedding must not be a zero vector"
            );
        }

        return result.append(']').toString();
    }
    private void normalize(float[] vector) {
        double squaredNorm = 0.0;

        for (float value : vector) {
            squaredNorm += (double) value * value;
        }

        if (squaredNorm == 0.0) {
            return;
        }

        double norm = Math.sqrt(squaredNorm);

        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
    }
}