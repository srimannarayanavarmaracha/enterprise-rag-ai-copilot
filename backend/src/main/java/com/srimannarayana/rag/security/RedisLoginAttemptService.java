
package com.srimannarayana.rag.security;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
@Profile("!test")
public class RedisLoginAttemptService implements LoginAttemptService {

    private static final long WINDOW_SECONDS = 15 * 60;

    private static final String KEY_PREFIX = "auth:login:attempts:";

    private static final DefaultRedisScript<Long> INCREMENT_SCRIPT =
            new DefaultRedisScript<>(
                    """
                    local count = redis.call('INCR', KEYS[1])
                    if count == 1 then
                        redis.call('EXPIRE', KEYS[1], ARGV[1])
                    end
                    return count
                    """,
                    Long.class
            );

    private final StringRedisTemplate redisTemplate;

    public RedisLoginAttemptService(
            StringRedisTemplate redisTemplate
    ) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public long registerAttempt(String clientIp) {

        try {
            Long count = redisTemplate.execute(
                    INCREMENT_SCRIPT,
                    List.of(KEY_PREFIX + clientIp),
                    String.valueOf(WINDOW_SECONDS)
            );

            if (count == null) {
                throw new LoginRateLimitUnavailableException();
            }

            return count;

        } catch (DataAccessException ex) {
            throw new LoginRateLimitUnavailableException();
        }
    }

    @Override
    public long getRetryAfterSeconds(String clientIp) {

        try {
            Long remaining = redisTemplate.getExpire(
                    KEY_PREFIX + clientIp,
                    TimeUnit.SECONDS
            );

            if (remaining == null || remaining <= 0) {
                return 1;
            }

            return remaining;

        } catch (DataAccessException ex) {
            throw new LoginRateLimitUnavailableException();
        }
    }

    @Override
    public void clearAttempts(String clientIp) {

        try {
            redisTemplate.delete(KEY_PREFIX + clientIp);

        } catch (DataAccessException ex) {
            throw new LoginRateLimitUnavailableException();
        }
    }
}
