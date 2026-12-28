package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.EmbeddingProfile;
import com.srimannarayana.rag.repository.EmbeddingProfileRepository;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class EmbeddingProfileCompatibilityTest {

    private EmbeddingProfileRepository repository;
    private EmbeddingProfileService service;

    @BeforeEach
    void setUp() {
        repository = mock(EmbeddingProfileRepository.class);
        service = new EmbeddingProfileService(repository);
    }

    @ParameterizedTest(name = "Rejects incompatible {0}")
    @ValueSource(strings = {
            "provider",
            "model",
            "modelRevision",
            "dimensions",
            "documentTaskType",
            "queryTaskType",
            "normalization"
    })
    void rejectsEachIncompatibleField(String field) {
        EmbeddingProfile profile = mock(EmbeddingProfile.class);

        when(profile.getProvider())
                .thenReturn(LocalEmbeddingService.PROVIDER);
        when(profile.getModel())
                .thenReturn(LocalEmbeddingService.MODEL);
        when(profile.getModelRevision())
                .thenReturn(LocalEmbeddingService.MODEL_REVISION);
        when(profile.getDimensions())
                .thenReturn((short) LocalEmbeddingService.DIMENSIONS);
        when(profile.getDocumentTaskType())
                .thenReturn(LocalEmbeddingService.TASK_TYPE);
        when(profile.getQueryTaskType())
                .thenReturn(LocalEmbeddingService.TASK_TYPE);
        when(profile.getNormalization())
                .thenReturn(LocalEmbeddingService.NORMALIZATION);

        switch (field) {
            case "provider" ->
                    when(profile.getProvider()).thenReturn("remote");
            case "model" ->
                    when(profile.getModel()).thenReturn("other-model");
            case "modelRevision" ->
                    when(profile.getModelRevision()).thenReturn("v2");
            case "dimensions" ->
                    when(profile.getDimensions()).thenReturn((short) 512);
            case "documentTaskType" ->
                    when(profile.getDocumentTaskType()).thenReturn("OTHER");
            case "queryTaskType" ->
                    when(profile.getQueryTaskType()).thenReturn("OTHER");
            case "normalization" ->
                    when(profile.getNormalization()).thenReturn("NONE");
            default ->
                    throw new IllegalArgumentException("Unknown field: " + field);
        }

        when(repository.findAllByActiveTrueOrderByIdAsc())
                .thenReturn(List.of(profile));

        assertThrows(
                IllegalStateException.class,
                service::requireActiveLocalProfile
        );
    }
}
