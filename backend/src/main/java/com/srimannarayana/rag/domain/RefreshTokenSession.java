package com.srimannarayana.rag.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "refresh_token_sessions",
    indexes = {
        @Index(name = "idx_refresh_token_family", columnList = "family_id"),
        @Index(name = "idx_refresh_token_user", columnList = "user_id"),
        @Index(name = "idx_refresh_token_expiry", columnList = "expires_at")
    }
)
public class RefreshTokenSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "family_id", nullable = false, columnDefinition = "UUID")
    private UUID familyId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected RefreshTokenSession() {
    }

    public RefreshTokenSession(
            String tokenHash,
            UUID familyId,
            UserAccount userAccount,
            Instant expiresAt) {
        this.tokenHash = tokenHash;
        this.familyId = familyId;
        this.userAccount = userAccount;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }

    public String getTokenHash() { return tokenHash; }

    public UUID getFamilyId() { return familyId; }

    public UserAccount getUserAccount() { return userAccount; }

    public Instant getCreatedAt() { return createdAt; }

    public Instant getExpiresAt() { return expiresAt; }

    public Instant getConsumedAt() { return consumedAt; }

    public void setConsumedAt(Instant consumedAt) {
        this.consumedAt = consumedAt;
    }

    public Instant getRevokedAt() { return revokedAt; }

    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
    }
}