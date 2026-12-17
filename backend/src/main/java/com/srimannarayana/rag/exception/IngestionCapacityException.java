package com.srimannarayana.rag.exception;

public class IngestionCapacityException extends RuntimeException {

    public IngestionCapacityException() {
        super("Document ingestion capacity is temporarily unavailable");
    }
}