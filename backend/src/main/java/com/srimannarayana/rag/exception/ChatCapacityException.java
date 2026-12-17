package com.srimannarayana.rag.exception;

public class ChatCapacityException extends RuntimeException {

    public ChatCapacityException() {
        super("Chat processing capacity is temporarily unavailable");
    }
}
