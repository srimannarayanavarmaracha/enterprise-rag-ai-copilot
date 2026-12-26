package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.EmbeddingProfile;
import com.srimannarayana.rag.repository.EmbeddingProfileRepository;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EmbeddingProfileService {

    private final EmbeddingProfileRepository repository;

    public EmbeddingProfileService(
            EmbeddingProfileRepository repository
    ) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public EmbeddingProfile requireActiveLocalProfile() {
        List<EmbeddingProfile> activeProfiles =
                repository.findAllByActiveTrueOrderByIdAsc();

        if (activeProfiles.size() != 1) {
            throw new IllegalStateException(
                    "Exactly one active embedding profile is required; found "
                            + activeProfiles.size()
            );
        }

        EmbeddingProfile profile = activeProfiles.get(0);

        if (!LocalEmbeddingService.PROVIDER.equals(profile.getProvider())
                || !LocalEmbeddingService.MODEL.equals(profile.getModel())
                || !LocalEmbeddingService.MODEL_REVISION.equals(
                        profile.getModelRevision())
                || profile.getDimensions()
                        != LocalEmbeddingService.DIMENSIONS
                || !LocalEmbeddingService.TASK_TYPE.equals(
                        profile.getDocumentTaskType())
                || !LocalEmbeddingService.TASK_TYPE.equals(
                        profile.getQueryTaskType())
                || !LocalEmbeddingService.NORMALIZATION.equals(
                        profile.getNormalization())) {
            throw new IllegalStateException(
                    "The active embedding profile is incompatible "
                            + "with the configured local embedding algorithm"
            );
        }

        return profile;
    }
}