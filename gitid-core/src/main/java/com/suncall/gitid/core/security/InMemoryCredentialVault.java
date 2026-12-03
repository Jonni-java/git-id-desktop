package com.suncall.gitid.core.security;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory credential vault for unit and contract tests.
 */
public final class InMemoryCredentialVault implements CredentialVault {

    private final Map<String, char[]> store = new ConcurrentHashMap<>();

    @Override
    public void put(String ref, char[] secret) {
        store.put(ref, Arrays.copyOf(secret, secret.length));
    }

    @Override
    public Optional<char[]> get(String ref) {
        char[] val = store.get(ref);
        return val == null ? Optional.empty() : Optional.of(Arrays.copyOf(val, val.length));
    }

    @Override
    public void delete(String ref) {
        char[] removed = store.remove(ref);
        if (removed != null) {
            Arrays.fill(removed, '\0');
        }
    }

    @Override
    public boolean isDegradedMode() {
        return false;
    }

    @Override
    public String backendName() {
        return "In-Memory Test Vault";
    }
}
