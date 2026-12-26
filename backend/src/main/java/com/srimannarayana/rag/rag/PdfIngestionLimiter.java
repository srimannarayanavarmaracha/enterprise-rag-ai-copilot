package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.config.RagLimitsProperties;
import com.srimannarayana.rag.exception.PdfIngestionCapacityException;

import java.util.concurrent.Semaphore;

import org.springframework.stereotype.Component;

/** Bounds concurrent PDF ingestion pipelines in one application instance. */
@Component
public class PdfIngestionLimiter {

    private final Semaphore permits;

    public PdfIngestionLimiter(RagLimitsProperties limits) {
        this.permits = new Semaphore(
                limits.ingestion().maxConcurrentPdfIngestions());
    }

    public Permit acquire() {
        if (!permits.tryAcquire()) {
            throw new PdfIngestionCapacityException();
        }
        return new Permit(permits);
    }

    public static final class Permit implements AutoCloseable {
        private final Semaphore semaphore;
        private boolean closed;

        private Permit(Semaphore semaphore) {
            this.semaphore = semaphore;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                semaphore.release();
            }
        }
    }
}
