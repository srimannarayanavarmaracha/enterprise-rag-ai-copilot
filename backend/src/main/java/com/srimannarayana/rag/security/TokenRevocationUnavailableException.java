package com.srimannarayana.rag.security;

public class TokenRevocationUnavailableException
        extends RuntimeException {

    public TokenRevocationUnavailableException() {
        super("Token revocation is temporarily unavailable.");
    }
}