package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.IngestionCapacityException;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

/** Bounds concurrent document ingestion pipelines per application instance. */
@Component
public class IngestionCapacityLimiter {

    private final Semaphore permits;

    public IngestionCapacityLimiter(RagLimitsProperties limits) {
        this.permits = new Semaphore(
                limits.ingestion().maxConcurrentIngestions(),
                true
        );
    }

    public Permit acquire() {
        if (!permits.tryAcquire()) {
            throw new IngestionCapacityException();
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