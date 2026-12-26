package com.srimannarayana.rag.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "embedding_profiles")
public class EmbeddingProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String provider;

    @Column(nullable = false, length = 100)
    private String model;

    @Column(length = 100)
    private String modelRevision;

    @Column(nullable = false)
    private short dimensions;

    @Column(nullable = false, length = 40)
    private String documentTaskType;

    @Column(nullable = false, length = 40)
    private String queryTaskType;

    @Column(nullable = false, length = 40)
    private String normalization;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected EmbeddingProfile() {
    }

    public Long getId() {
        return id;
    }

    public String getProvider() {
        return provider;
    }

    public String getModel() {
        return model;
    }

    public String getModelRevision() {
        return modelRevision;
    }

    public short getDimensions() {
        return dimensions;
    }

    public String getDocumentTaskType() {
        return documentTaskType;
    }

    public String getQueryTaskType() {
        return queryTaskType;
    }

    public String getNormalization() {
        return normalization;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}