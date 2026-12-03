package com.suncall.gitid.core.model;

/**
 * Metadata for a configured Git identity account. Never holds raw tokens or private keys.
 */
public record AccountRecord(
        String id,
        PlatformType platform,
        String label,
        String username,
        String email,
        AuthType authType,
        String credentialRef,
        String sshHostAlias,
        String publicKeyPath,
        boolean enabled,
        String createdAt
) {
}
