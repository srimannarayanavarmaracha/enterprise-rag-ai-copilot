package com.srimannarayana.rag.exception;

/** Signals that all bounded PDF-ingestion slots are currently occupied. */
public class PdfIngestionCapacityException extends RuntimeException {
    public PdfIngestionCapacityException() {
        super("PDF processing capacity is temporarily unavailable");
    }
}
