package com.suncall.gitid.core;

import com.suncall.gitid.core.security.PathSafetyGuard;
import com.suncall.gitid.core.security.SecurityViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PathSafetyGuardTest {

    @Test
    void blocksWritesInsideGitWorktreeButAllowsApprovedGitHooksAndExternalDirs(@TempDir Path tempDir) throws Exception {
        Path repo = tempDir.resolve("my-repo");
        Files.createDirectories(repo.resolve(".git/hooks"));
        Path externalDir = tempDir.resolve("app-data");
        Files.createDirectories(externalDir);

        Path secretInRepo = repo.resolve("src/id_ed25519");
        assertThrows(SecurityViolationException.class, () -> PathSafetyGuard.assertNotInsideGitWorkspace(secretInRepo));

        Path hookFile = repo.resolve(".git/hooks/pre-push");
        assertDoesNotThrow(() -> PathSafetyGuard.assertAllowedGitInternalPath(hookFile));

        Path externalCreds = externalDir.resolve("credentials-fallback.json");
        assertDoesNotThrow(() -> PathSafetyGuard.assertNotInsideGitWorkspace(externalCreds));

        Files.writeString(repo.resolve(".git/config"), "[core]\n\thooksPath = .husky\n", StandardCharsets.UTF_8);
        assertDoesNotThrow(() -> PathSafetyGuard.assertAllowedGitInternalPath(repo.resolve(".husky/pre-push")));
        assertDoesNotThrow(() -> PathSafetyGuard.assertAllowedGitInternalPath(repo.resolve(".husky/pre-push.gitid-chained")));
        assertThrows(SecurityViolationException.class,
                () -> PathSafetyGuard.assertAllowedGitInternalPath(repo.resolve(".husky/id_ed25519.key")));
        assertThrows(SecurityViolationException.class,
                () -> PathSafetyGuard.assertAllowedGitInternalPath(repo.resolve("src/pre-push")));
    }
}
