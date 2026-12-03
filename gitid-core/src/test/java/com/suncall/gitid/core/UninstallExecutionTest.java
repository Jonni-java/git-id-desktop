package com.suncall.gitid.core;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.model.UninstallMode;
import com.suncall.gitid.core.security.InMemoryCredentialVault;
import com.suncall.gitid.core.ssh.SshConfigManager;
import com.suncall.gitid.core.storage.AppPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UninstallExecutionTest {

    @Test
    void keepModePreservesLocalDataAndOptionallyCleansManagedTargets(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        InMemoryCredentialVault vault = new InMemoryCredentialVault();
        try (GitIdCoreService svc = GitIdCoreService.open(paths, vault, true)) {
            AccountRecord acc = svc.accounts().createAccount(
                    PlatformType.GITHUB, "个人号", "jonni", "jonni@suncall.com",
                    AuthType.SSH, tempDir.resolve("keys/id_jonni.pub").toString(), "ghp_sampleToken12345".toCharArray());
            svc.sshConfig().syncManagedBlock(List.of(acc));

            GitIdCoreService.UninstallReport report = svc.executeUninstall(UninstallMode.KEEP_LOCAL_DATA, true);
            assertTrue(report.sshManagedRemoved());
            assertFalse(report.localDataDeleted());
            assertTrue(Files.exists(paths.databaseFile()));
            assertFalse(Files.readString(paths.sshConfigPath(), StandardCharsets.UTF_8)
                    .contains(SshConfigManager.START_MARKER));
            assertTrue(svc.accounts().hasToken(acc.id()));
        }
    }

    @Test
    void purgeModeRemovesManagedBlocksHooksCredentialsAndLocalData(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        InMemoryCredentialVault vault = new InMemoryCredentialVault();
        Path repoDir = tempDir.resolve("repo-to-clean");

        try (GitIdCoreService svc = GitIdCoreService.open(paths, vault, true)) {
            assertTrue(svc.gitCli().runGit(tempDir, List.of("init", repoDir.toString())).isSuccess());

            AccountRecord acc = svc.accounts().createAccount(
                    PlatformType.GITCODE, "GitCode 号", "jonni_gc", "gc@suncall.com",
                    AuthType.SSH, tempDir.resolve("keys/id_gc.pub").toString(), "glpat-sampleToken999".toCharArray());
            svc.sshConfig().syncManagedBlock(List.of(acc));
            svc.bindings().bindRepository(repoDir, acc.id(), false, true);

            assertTrue(Files.exists(repoDir.resolve(".git/hooks/pre-push")));

            GitIdCoreService.UninstallReport report = svc.executeUninstall(UninstallMode.PURGE_ALL_DATA, false);
            assertTrue(report.sshManagedRemoved());
            assertEquals(1, report.hooksRemovedCount());
            assertTrue(report.credentialsCleared());
            assertTrue(report.localDataDeleted());
            assertFalse(Files.exists(paths.dataDir()));
            assertFalse(Files.exists(repoDir.resolve(".git/hooks/pre-push")));
            assertTrue(vault.get(acc.credentialRef()).isEmpty());
        }
    }
}
