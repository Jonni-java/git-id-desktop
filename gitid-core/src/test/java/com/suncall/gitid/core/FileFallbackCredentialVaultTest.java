package com.suncall.gitid.core;

import com.suncall.gitid.core.security.FileFallbackCredentialVault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileFallbackCredentialVaultTest {

    @Test
    void storesRetrievesDeletesAndEnforces0600Permissions(@TempDir Path tempDir) throws Exception {
        Path vaultFile = tempDir.resolve("credentials-fallback.json");
        FileFallbackCredentialVault vault = new FileFallbackCredentialVault(vaultFile);

        assertTrue(vault.isDegradedMode());

        char[] secret = "ghp_testToken987654321".toCharArray();
        vault.put("acc-1", secret);

        Optional<char[]> loaded = vault.get("acc-1");
        assertTrue(loaded.isPresent());
        assertArrayEquals(secret, loaded.get());

        if (Files.getFileStore(vaultFile).supportsFileAttributeView("posix")) {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(vaultFile);
            assertTrue(perms.contains(PosixFilePermission.OWNER_READ));
            assertTrue(perms.contains(PosixFilePermission.OWNER_WRITE));
            assertTrue(perms.size() == 2);
        }

        vault.delete("acc-1");
        assertTrue(vault.get("acc-1").isEmpty());
    }
}
