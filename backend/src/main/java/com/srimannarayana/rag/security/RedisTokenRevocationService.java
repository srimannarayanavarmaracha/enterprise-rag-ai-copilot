package com.srimannarayana.rag.security;

import java.time.Duration;
import java.time.Instant;

import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
@Profile("!test")
public class RedisTokenRevocationService
        implements TokenRevocationService {

    private static final String KEY_PREFIX = "auth:token:revoked:";

    private final StringRedisTemplate redisTemplate;

    public RedisTokenRevocationService(
            StringRedisTemplate redisTemplate
    ) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void revoke(String tokenId, Instant expiresAt) {

        if (tokenId == null || tokenId.isBlank() || expiresAt == null) {
            throw new IllegalArgumentException(
                    "Token ID and expiry are required"
            );
        }

        Duration ttl = Duration.between(Instant.now(), expiresAt);

        if (ttl.isNegative() || ttl.isZero()) {
            return;
        }

        try {
            redisTemplate.opsForValue().set(
                    KEY_PREFIX + tokenId,
                    "1",
                    ttl
            );
        } catch (RuntimeException ex) {
            throw new TokenRevocationUnavailableException();
        }
    }

    @Override
    public boolean isRevoked(String tokenId) {

        if (tokenId == null || tokenId.isBlank()) {
            throw new IllegalArgumentException(
                    "Token ID is required"
            );
        }

        try {
            Boolean exists = redisTemplate.hasKey(
                    KEY_PREFIX + tokenId
            );

            if (exists == null) {
                throw new TokenRevocationUnavailableException();
            }

            return exists;

        } catch (TokenRevocationUnavailableException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new TokenRevocationUnavailableException();
        }
    }
}