
package com.srimannarayana.rag.security;

import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("test")
public class InMemoryLoginAttemptService implements LoginAttemptService {

    private static final long WINDOW_MILLIS = 15 * 60 * 1000;

    private final ConcurrentHashMap<String, AttemptBucket> attempts =
            new ConcurrentHashMap<>();

    @Override
    public long registerAttempt(String clientIp) {

        long now = System.currentTimeMillis();

        AttemptBucket bucket = attempts.compute(
                clientIp,
                (key, existing) -> {

                    if (existing == null || existing.expiresAt <= now) {
                        return new AttemptBucket(1, now + WINDOW_MILLIS);
                    }

                    existing.count++;

                    return existing;
                }
        );

        return bucket.count;
    }

    @Override
    public long getRetryAfterSeconds(String clientIp) {

        AttemptBucket bucket = attempts.get(clientIp);

        if (bucket == null) {
            return 1;
        }

        long remainingMillis =
                bucket.expiresAt - System.currentTimeMillis();

        if (remainingMillis <= 0) {
            attempts.remove(clientIp, bucket);
            return 1;
        }

        return Math.max(
                1,
                (remainingMillis + 999) / 1000
        );
    }

    @Override
    public void clearAttempts(String clientIp) {
        attempts.remove(clientIp);
    }

    private static class AttemptBucket {

        private long count;
        private final long expiresAt;

        private AttemptBucket(long count, long expiresAt) {
            this.count = count;
            this.expiresAt = expiresAt;
        }
    }
}
