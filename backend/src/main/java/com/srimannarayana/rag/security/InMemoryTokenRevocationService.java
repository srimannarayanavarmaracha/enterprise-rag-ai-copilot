package com.srimannarayana.rag.security;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("test")
public class InMemoryTokenRevocationService
        implements TokenRevocationService {

    private final ConcurrentHashMap<String, Instant> revokedTokens =
            new ConcurrentHashMap<>();

    @Override
    public void revoke(String tokenId, Instant expiresAt) {

        if (tokenId == null || tokenId.isBlank() || expiresAt == null) {
            throw new IllegalArgumentException(
                    "Token ID and expiry are required"
            );
        }

        if (expiresAt.isAfter(Instant.now())) {
            revokedTokens.put(tokenId, expiresAt);
        }
    }

    @Override
    public boolean isRevoked(String tokenId) {

        if (tokenId == null || tokenId.isBlank()) {
            return false;
        }

        Instant expiresAt = revokedTokens.get(tokenId);

        if (expiresAt == null) {
            return false;
        }

        if (!expiresAt.isAfter(Instant.now())) {
            revokedTokens.remove(tokenId, expiresAt);
            return false;
        }

        return true;
    }
}