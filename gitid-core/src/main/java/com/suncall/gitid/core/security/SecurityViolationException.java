package com.suncall.gitid.core.security;

/**
 * Raised when an operation attempts to violate a security boundary (such as writing keys into a Git repo).
 */
public class SecurityViolationException extends RuntimeException {
    public SecurityViolationException(String message) {
        super(message);
    }
}
