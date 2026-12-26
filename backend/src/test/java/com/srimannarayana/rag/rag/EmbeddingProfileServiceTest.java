package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.srimannarayana.rag.domain.EmbeddingProfile;
import com.srimannarayana.rag.repository.EmbeddingProfileRepository;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EmbeddingProfileServiceTest {

    private EmbeddingProfileRepository repository;
    private EmbeddingProfileService service;

    @BeforeEach
    void setUp() {
        repository = mock(EmbeddingProfileRepository.class);
        service = new EmbeddingProfileService(repository);
    }

    @Test
    void rejectsMissingActiveProfile() {
        when(repository.findAllByActiveTrueOrderByIdAsc())
                .thenReturn(List.of());

        assertThrows(
                IllegalStateException.class,
                service::requireActiveLocalProfile
        );
    }

    @Test
    void rejectsMultipleActiveProfiles() {
        EmbeddingProfile first = mock(EmbeddingProfile.class);
        EmbeddingProfile second = mock(EmbeddingProfile.class);

        when(repository.findAllByActiveTrueOrderByIdAsc())
                .thenReturn(List.of(first, second));

        assertThrows(
                IllegalStateException.class,
                service::requireActiveLocalProfile
        );
    }

    @Test
    void rejectsIncompatibleActiveProfile() {
        EmbeddingProfile profile = mock(EmbeddingProfile.class);

        when(profile.getProvider()).thenReturn("remote");
        when(profile.getModel()).thenReturn("some-model");
        when(profile.getModelRevision()).thenReturn("v1");
        when(profile.getDimensions()).thenReturn((short) 768);
        when(profile.getDocumentTaskType())
                .thenReturn(LocalEmbeddingService.TASK_TYPE);
        when(profile.getQueryTaskType())
                .thenReturn(LocalEmbeddingService.TASK_TYPE);
        when(profile.getNormalization())
                .thenReturn(LocalEmbeddingService.NORMALIZATION);

        when(repository.findAllByActiveTrueOrderByIdAsc())
                .thenReturn(List.of(profile));

        assertThrows(
                IllegalStateException.class,
                service::requireActiveLocalProfile
        );
    }

    @Test
    void acceptsCompatibleActiveProfile() {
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

        when(repository.findAllByActiveTrueOrderByIdAsc())
                .thenReturn(List.of(profile));

        assertSame(profile, service.requireActiveLocalProfile());
    }
}