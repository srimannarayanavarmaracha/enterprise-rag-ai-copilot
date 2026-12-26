package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.EmbeddingProfile;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EmbeddingProfileRepository
        extends JpaRepository<EmbeddingProfile, Long> {

    List<EmbeddingProfile> findAllByActiveTrueOrderByIdAsc();
}