package com.suncall.gitid.core.model;

/**
 * Binding between a local directory or repository fingerprint and an account.
 */
public record BindingRecord(
        String id,
        String accountId,
        String targetPath,
        String repoFingerprint,
        Scope scope,
        int priority,
        String createdAt
) {
    public enum Scope {
        LOCAL,
        PARENT,
        GLOBAL
    }
}
