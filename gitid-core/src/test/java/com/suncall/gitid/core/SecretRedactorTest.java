package com.suncall.gitid.core;

import com.suncall.gitid.core.security.SecretRedactor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretRedactorTest {

    @Test
    void redactsTokensPrivateKeysAndEmbeddedPasswords() {
        String ghPat = "ghp_test1234567890abcdef1234567890abcdef";
        String glPat = "glpat-abcdef1234567890";
        String bearer = "Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9";
        String urlCred = "https://alice:superSecretPass99@gitee.com/alice/repo.git";
        String pemKey = """
                -----BEGIN OPENSSH PRIVATE KEY-----
                b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQ==
                -----END OPENSSH PRIVATE KEY-----
                """;
        String kvSecret = "password=mySecretValue123";

        String combined = String.join("\n", ghPat, glPat, bearer, urlCred, pemKey, kvSecret);
        String redacted = SecretRedactor.redact(combined);

        assertFalse(redacted.contains("test1234567890abcdef"));
        assertFalse(redacted.contains("abcdef1234567890"));
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"));
        assertFalse(redacted.contains("superSecretPass99"));
        assertFalse(redacted.contains("b3BlbnNzaC1rZXktdjE"));
        assertFalse(redacted.contains("mySecretValue123"));
        assertTrue(redacted.contains("https://alice:***@gitee.com/alice/repo.git"));
        assertTrue(redacted.contains("[REDACTED]"));
    }
}
