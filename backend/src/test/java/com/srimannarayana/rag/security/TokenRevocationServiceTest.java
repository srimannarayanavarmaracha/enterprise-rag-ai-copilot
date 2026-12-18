package com.srimannarayana.rag.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class TokenRevocationServiceTest {

    @Test
    void inMemoryServiceShouldRevokeUnexpiredToken() {

        InMemoryTokenRevocationService service =
                new InMemoryTokenRevocationService();

        service.revoke("token-1", Instant.now().plusSeconds(60));

        assertTrue(service.isRevoked("token-1"));
    }

    @Test
    void inMemoryServiceShouldIgnoreAlreadyExpiredToken() {

        InMemoryTokenRevocationService service =
                new InMemoryTokenRevocationService();

        service.revoke("token-2", Instant.now().minusSeconds(60));

        assertFalse(service.isRevoked("token-2"));
    }

    @Test
    void redisServiceShouldStoreRevocationWithPositiveTtl() {

        StringRedisTemplate redisTemplate =
                mock(StringRedisTemplate.class);

        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOperations =
                mock(ValueOperations.class);

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        RedisTokenRevocationService service =
                new RedisTokenRevocationService(redisTemplate);

        service.revoke("token-3", Instant.now().plusSeconds(60));

        verify(valueOperations).set(
                eq("auth:token:revoked:token-3"),
                eq("1"),
                any(Duration.class)
        );
    }

    @Test
    void redisServiceShouldReturnTrueWhenTokenIsRevoked() {

        StringRedisTemplate redisTemplate =
                mock(StringRedisTemplate.class);

        when(redisTemplate.hasKey("auth:token:revoked:token-4"))
                .thenReturn(true);

        RedisTokenRevocationService service =
                new RedisTokenRevocationService(redisTemplate);

        assertTrue(service.isRevoked("token-4"));
    }

    @Test
    void redisServiceShouldReturnFalseWhenTokenIsNotRevoked() {

        StringRedisTemplate redisTemplate =
                mock(StringRedisTemplate.class);

        when(redisTemplate.hasKey("auth:token:revoked:token-5"))
                .thenReturn(false);

        RedisTokenRevocationService service =
                new RedisTokenRevocationService(redisTemplate);

        assertFalse(service.isRevoked("token-5"));
    }

    @Test
    void redisServiceShouldFailClosedWhenLookupReturnsNull() {

        StringRedisTemplate redisTemplate =
                mock(StringRedisTemplate.class);

        when(redisTemplate.hasKey("auth:token:revoked:token-6"))
                .thenReturn(null);

        RedisTokenRevocationService service =
                new RedisTokenRevocationService(redisTemplate);

        assertThrows(
                TokenRevocationUnavailableException.class,
                () -> service.isRevoked("token-6")
        );
    }

    @Test
    void redisServiceShouldFailClosedWhenLookupThrowsDataAccessException() {

        StringRedisTemplate redisTemplate =
                mock(StringRedisTemplate.class);

        when(redisTemplate.hasKey(anyString()))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Redis unavailable"
                        )
                );

        RedisTokenRevocationService service =
                new RedisTokenRevocationService(redisTemplate);

        assertThrows(
                TokenRevocationUnavailableException.class,
                () -> service.isRevoked("token-7")
        );
    }

    @Test
    void redisServiceShouldFailClosedOnUnexpectedLookupRuntimeException() {

        StringRedisTemplate redisTemplate =
                mock(StringRedisTemplate.class);

        when(redisTemplate.hasKey(anyString()))
                .thenThrow(new IllegalStateException("Unexpected Redis failure"));

        RedisTokenRevocationService service =
                new RedisTokenRevocationService(redisTemplate);

        assertThrows(
                TokenRevocationUnavailableException.class,
                () -> service.isRevoked("token-9")
        );
    }

    @Test
    void redisServiceShouldFailClosedOnUnexpectedStorageRuntimeException() {

        StringRedisTemplate redisTemplate =
                mock(StringRedisTemplate.class);

        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOperations =
                mock(ValueOperations.class);

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        doThrow(new IllegalStateException("Unexpected Redis failure"))
                .when(valueOperations).set(
                        eq("auth:token:revoked:token-10"),
                        eq("1"),
                        any(Duration.class)
                );

        RedisTokenRevocationService service =
                new RedisTokenRevocationService(redisTemplate);

        assertThrows(
                TokenRevocationUnavailableException.class,
                () -> service.revoke(
                        "token-10",
                        Instant.now().plusSeconds(60)
                )
        );
    }
    @Test
    void redisServiceShouldFailWhenRevocationCannotBeStored() {

        StringRedisTemplate redisTemplate =
                mock(StringRedisTemplate.class);

        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOperations =
                mock(ValueOperations.class);

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        doThrow(
                new DataAccessResourceFailureException("Redis unavailable")
        ).when(valueOperations).set(
                eq("auth:token:revoked:token-8"),
                eq("1"),
                any(Duration.class)
        );

        RedisTokenRevocationService service =
                new RedisTokenRevocationService(redisTemplate);

        assertThrows(
                TokenRevocationUnavailableException.class,
                () -> service.revoke(
                        "token-8",
                        Instant.now().plusSeconds(60)
                )
        );
    }
}