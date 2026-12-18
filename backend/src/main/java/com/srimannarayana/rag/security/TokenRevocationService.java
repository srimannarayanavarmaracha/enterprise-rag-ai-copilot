package com.srimannarayana.rag.security;

import java.time.Instant;

public interface TokenRevocationService {

    void revoke(String tokenId, Instant expiresAt);

    boolean isRevoked(String tokenId);
}