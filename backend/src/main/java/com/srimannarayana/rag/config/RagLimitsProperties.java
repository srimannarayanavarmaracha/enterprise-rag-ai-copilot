package com.srimannarayana.rag.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Centralized, validated resource limits for RAG ingestion, HTTP requests,
 * and chat input. Units are part of each property name.
 */
@Validated
@ConfigurationProperties(prefix = "rag")
public record RagLimitsProperties(
        @Valid @NotNull Ingestion ingestion,
        @Valid @NotNull Http http,
        @Valid @NotNull Chat chat
) {

    public record Ingestion(
            @Positive @Max(255) int maxTitleCodePoints,
            @Positive long maxRawTextBytes,
            @Positive int maxPdfPages,
            @Positive long maxExtractedTextBytes,
            @Positive int maxChunks,
            @Positive @Max(8192) int maxChunkBytes,
            @Positive @Max(16) int maxConcurrentIngestions,
            @Positive @Max(8) int maxConcurrentPdfIngestions,
            @Positive int chunkSizeWords,
            @PositiveOrZero int chunkOverlapWords
    ) {

        @AssertTrue(message = "chunk overlap must be smaller than chunk size")
        public boolean isChunkOverlapSmallerThanChunkSize() {
            return chunkOverlapWords < chunkSizeWords;
        }
    }

    public record Http(
            @Positive @Max(16777216L) long rawTextMaxBodyBytes,
            @Positive @Max(15728640L) long multipartMaxFileBytes,
            @Positive @Max(16777216L) long multipartMaxRequestBytes,
            @Positive @Max(16) int maxConcurrentMultipartRequests
    ) {
        @AssertTrue(message = "multipart request limit must be at least the file limit")
        public boolean isMultipartRequestAtLeastMaxFile() {
            return multipartMaxRequestBytes >= multipartMaxFileBytes;
        }
    }

    public record Chat(
            @Positive int maxQuestionCodePoints,
            @Positive @Max(32) int maxConcurrentRequests,
            @Positive @Max(65536) long maxRequestBodyBytes
    ) {}
}
