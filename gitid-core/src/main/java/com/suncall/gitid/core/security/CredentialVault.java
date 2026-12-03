package com.suncall.gitid.core.security;

import java.util.Optional;

/**
 * Abstraction over OS-native secret storage (Keychain / WinCM / libsecret) with explicit degraded fallback.
 */
public interface CredentialVault {

    void put(String ref, char[] secret);

    Optional<char[]> get(String ref);

    void delete(String ref);

    boolean isDegradedMode();

    String backendName();
}
