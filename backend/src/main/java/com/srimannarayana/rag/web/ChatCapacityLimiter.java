package com.srimannarayana.rag.web;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.ChatCapacityException;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ChatCapacityLimiter {

    private final Semaphore permits;

    public ChatCapacityLimiter(RagLimitsProperties limits) {
        this.permits = new Semaphore(
                limits.chat().maxConcurrentRequests(),
                true
        );
    }

    public Permit acquire() {
        if (!permits.tryAcquire()) {
            throw new ChatCapacityException();
        }
        return new Permit(permits);
    }

    public static final class Permit implements AutoCloseable {

        private final Semaphore semaphore;
        private final AtomicBoolean released = new AtomicBoolean();

        private Permit(Semaphore semaphore) {
            this.semaphore = semaphore;
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                semaphore.release();
            }
        }
    }
}
