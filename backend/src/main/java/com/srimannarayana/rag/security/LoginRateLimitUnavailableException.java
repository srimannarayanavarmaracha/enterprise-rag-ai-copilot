
package com.srimannarayana.rag.security;

public class LoginRateLimitUnavailableException extends RuntimeException {

    public LoginRateLimitUnavailableException() {
        super("Login protection is temporarily unavailable. Please try again later.");
    }
}
