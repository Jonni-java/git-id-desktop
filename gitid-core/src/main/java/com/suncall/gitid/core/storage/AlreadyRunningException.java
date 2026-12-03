package com.suncall.gitid.core.storage;

/**
 * Thrown when another GitID Desktop instance already holds the single-instance lock.
 */
public class AlreadyRunningException extends RuntimeException {
    public AlreadyRunningException(String message) {
        super(message);
    }
}
