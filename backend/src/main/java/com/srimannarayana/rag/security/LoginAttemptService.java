
package com.srimannarayana.rag.security;

public interface LoginAttemptService {

    long registerAttempt(String clientIp);

    long getRetryAfterSeconds(String clientIp);

    void clearAttempts(String clientIp);
}
