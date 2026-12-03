package com.suncall.gitid.core;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.binding.BindingService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.git.LocalRepoInspector;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.security.InMemoryCredentialVault;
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

class BindingAndGuardIntegrationTest {

    @Test
    void rewritesPlatformUrlsToIsolatedSshAlias() throws Exception {
        AppPaths paths = new AppPaths(Files.createTempDirectory("gitid-url-test"));
        try (GitIdCoreService svc = GitIdCoreService.open(paths, new InMemoryCredentialVault(), false)) {
            assertEquals(
                    "git@gitid-github-1234:suncall/open-notes.git",
                    svc.bindings().rewriteUrlToAlias("https://github.com/suncall/open-notes.git", PlatformType.GITHUB, "gitid-github-1234"));
            assertEquals(
                    "git@gitid-gitee-abcd:jonni/cn-toolkit.git",
                    svc.bindings().rewriteUrlToAlias("git@gitee.com:jonni/cn-toolkit.git", PlatformType.GITEE, "gitid-gitee-abcd"));
            assertEquals(
                    "git@gitid-gitcode-9999:jonni/gitid.git",
                    svc.bindings().rewriteUrlToAlias("ssh://git@gitcode.com/jonni/gitid.git", PlatformType.GITCODE, "gitid-gitcode-9999"));
        }
    }

    @Test
    void clonesBindsInspectsBlocksMismatchedPushAndRecoversMovedRepo(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        try (GitIdCoreService svc = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            GitCliAdapter git = svc.gitCli();

            // 1. Create a real bare remote + seed initial commit
            Path bareRemote = tempDir.resolve("remote-repo.git");
            assertTrue(git.runGit(tempDir, List.of("init", "--bare", bareRemote.toString())).isSuccess());

            Path seedDir = tempDir.resolve("seed");
            assertTrue(git.runGit(tempDir, List.of("clone", bareRemote.toString(), seedDir.toString())).isSuccess());
            Files.writeString(seedDir.resolve("README.md"), "# Seed\n", StandardCharsets.UTF_8);
            assertTrue(git.runGit(seedDir, List.of("add", "README.md")).isSuccess());
            assertTrue(git.runGit(seedDir, List.of(
                    "-c", "user.name=seed", "-c", "user.email=seed@suncall.com",
                    "commit", "-m", "initial")).isSuccess());
            assertTrue(git.runGit(seedDir, List.of("push", "origin", "HEAD")).isSuccess());

            // 2. Create two accounts & use "Clone with Identity"
            AccountRecord corpAcc = svc.accounts().createAccount(
                    PlatformType.GITHUB, "公司开发号", "alice-corp", "alice@corp.dev",
                    AuthType.SSH, tempDir.resolve("keys/id_corp.pub").toString(), null);

            Path clonedWork = tempDir.resolve("workspace/corp-project");
            BindingRecord binding = svc.bindings().cloneWithAccount(corpAcc.id(), bareRemote.toString(), clonedWork, true);
            assertEquals(corpAcc.id(), binding.accountId());

            LocalRepoInspector.RepoStatus status = svc.repoInspector().inspect(clonedWork);
            assertEquals("alice-corp", status.localUserName());
            assertEquals("alice@corp.dev", status.localUserEmail());
            assertFalse(status.currentBranch().isBlank());
            assertTrue(status.fingerprint().startsWith("git-root:"));

            // 3. Make a commit and deliberately tamper repo-local email -> pre-push guard MUST block!
            Files.writeString(clonedWork.resolve("feature.txt"), "hello\n", StandardCharsets.UTF_8);
            assertTrue(git.runGit(clonedWork, List.of("add", "feature.txt")).isSuccess());
            assertTrue(git.runGit(clonedWork, List.of("commit", "-m", "feat: add feature")).isSuccess());

            git.setLocalConfig(clonedWork, "user.email", "wrong-personal@gmail.com");
            GitCliAdapter.CommandResult blockedPush = git.runGit(clonedWork, List.of("push", "origin", "HEAD"));
            assertFalse(blockedPush.isSuccess(), "Expected pre-push guard to reject mismatched email");
            assertTrue(blockedPush.combinedOutput().contains("GitID 防错推保护锁拦截"));

            // 4. Restore expected repo-local email -> push succeeds!
            git.setLocalConfig(clonedWork, "user.email", "alice@corp.dev");
            GitCliAdapter.CommandResult okPush = git.runGit(clonedWork, List.of("push", "origin", "HEAD"));
            assertTrue(okPush.isSuccess(), "Push should pass after restoring email: " + okPush.combinedOutput());

            // 5. Move repository directory -> resolveBindingForPath recovers binding via fingerprint!
            Path movedWork = tempDir.resolve("workspace/corp-project-renamed");
            Files.move(clonedWork, movedWork);
            BindingRecord recovered = svc.bindings().resolveBindingForPath(movedWork).orElseThrow();
            assertEquals(binding.id(), recovered.id());
            assertEquals(movedWork.toRealPath().toString(), Path.of(recovered.targetPath()).toRealPath().toString());
        }
    }

    @Test
    void chainsExistingHookAndRestoresItOnUninstall(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        try (GitIdCoreService svc = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            GitCliAdapter git = svc.gitCli();
            Path repoDir = tempDir.resolve("husky-repo");
            assertTrue(git.runGit(tempDir, List.of("init", repoDir.toString())).isSuccess());

            Path existingHook = repoDir.resolve(".git/hooks/pre-push");
            String originalHook = "#!/bin/sh\necho \"existing husky hook ran\"\nexit 0\n";
            Files.writeString(existingHook, originalHook, StandardCharsets.UTF_8);

            AccountRecord acc = svc.accounts().createAccount(
                    PlatformType.GITEE, "开源号", "jonni", "jonni@suncall.com",
                    AuthType.SSH, tempDir.resolve("keys/id_jonni.pub").toString(), null);

            svc.bindings().bindRepository(repoDir, acc.id(), false, true);
            String wrapped = Files.readString(existingHook, StandardCharsets.UTF_8);
            assertTrue(wrapped.contains("GITID-MANAGED-PRE-PUSH"));
            assertTrue(Files.exists(repoDir.resolve(".git/hooks/pre-push.gitid-chained")));

            assertTrue(svc.hooks().uninstallPrePushGuard(repoDir));
            assertEquals(originalHook, Files.readString(existingHook, StandardCharsets.UTF_8));
            assertFalse(Files.exists(repoDir.resolve(".git/hooks/pre-push.gitid-chained")));
        }
    }

    @Test
    void detectsGuardInCustomHooksPathDirectory(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        try (GitIdCoreService svc = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            GitCliAdapter git = svc.gitCli();
            Path repoDir = tempDir.resolve("custom-hooks-repo");
            assertTrue(git.runGit(tempDir, List.of("init", repoDir.toString())).isSuccess());
            git.setLocalConfig(repoDir, "core.hooksPath", ".husky");

            AccountRecord acc = svc.accounts().createAccount(
                    PlatformType.GITHUB, "工作号", "alice", "alice@corp.dev",
                    AuthType.SSH, tempDir.resolve("keys/id_alice.pub").toString(), null);

            assertFalse(svc.hooks().isGuardInstalled(repoDir));
            svc.bindings().bindRepository(repoDir, acc.id(), false, true);

            assertTrue(svc.hooks().isGuardInstalled(repoDir));
            assertFalse(Files.exists(repoDir.resolve(".git/hooks/pre-push")));
            assertTrue(Files.exists(repoDir.resolve(".husky/pre-push")));

            assertTrue(svc.hooks().uninstallPrePushGuard(repoDir));
            assertFalse(svc.hooks().isGuardInstalled(repoDir));
        }
    }

    @Test
    void inspectsAndRewritesMatchingPlatformRemotesWithoutTouchingOtherPlatforms(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        try (GitIdCoreService svc = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            GitCliAdapter git = svc.gitCli();
            Path repoDir = tempDir.resolve("suncall-repo");
            assertTrue(git.runGit(tempDir, List.of("init", repoDir.toString())).isSuccess());
            git.addRemote(repoDir, "origin", "git@gitee.com:jonniyang/SunCall.git");
            git.addRemote(repoDir, "gitee-backup", "https://gitee.com/jonniyang/SunCall.git");
            git.addRemote(repoDir, "github", "git@gitid-github-1234:jonniyang/SunCall.git");

            AccountRecord giteeAcc1 = svc.accounts().createAccount(
                    PlatformType.GITEE, "Gitee 主号", "jonniyang", "jonni1@suncall.com",
                    AuthType.SSH, tempDir.resolve("keys/id_gitee1.pub").toString(), null);

            BindingRecord binding = svc.bindings().bindRepository(repoDir, giteeAcc1.id(), false, true);

            BindingService.RepoChannelStatus statusBefore = svc.bindings().inspectChannelStatus(repoDir, giteeAcc1);
            assertTrue(statusBefore.sshIsolatedAccount());
            assertTrue(statusBefore.needsRewrite());
            assertEquals(List.of("origin", "gitee-backup"),
                    statusBefore.remotesNeedingRewrite().stream().map(BindingService.RemoteChannelItem::remoteName).toList());
            assertFalse(statusBefore.remotes().stream()
                    .filter(r -> "github".equals(r.remoteName()))
                    .findFirst().orElseThrow().needsRewrite());

            Path hookFile = repoDir.resolve(".git/hooks/pre-push");
            Process blockedProc = new ProcessBuilder("/bin/sh", hookFile.toString(), "origin", "git@gitee.com:jonniyang/SunCall.git")
                    .directory(repoDir.toFile())
                    .redirectErrorStream(true)
                    .start();
            String blockedOut = new String(blockedProc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int blockedExit = blockedProc.waitFor();
            assertTrue(blockedExit != 0, "Expected pre-push hook to block non-isolated URL");
            assertTrue(blockedOut.contains("未使用专属隔离通道"), "Unexpected hook output: " + blockedOut);

            List<BindingService.RemoteChannelItem> rewritten = svc.bindings().rewriteRemotesToAlias(repoDir, giteeAcc1.id());
            assertEquals(2, rewritten.size());

            String expectedUrl1 = "git@" + giteeAcc1.sshHostAlias() + ":jonniyang/SunCall.git";
            assertEquals(expectedUrl1, git.getRemoteUrl(repoDir, "origin").orElseThrow());
            assertEquals(expectedUrl1, git.getRemoteUrl(repoDir, "gitee-backup").orElseThrow());
            assertEquals("git@gitid-github-1234:jonniyang/SunCall.git", git.getRemoteUrl(repoDir, "github").orElseThrow());

            BindingService.RepoChannelStatus statusAfter = svc.bindings().inspectChannelStatus(repoDir, giteeAcc1);
            assertFalse(statusAfter.needsRewrite());

            Process passedProc = new ProcessBuilder("/bin/sh", hookFile.toString(), "origin", expectedUrl1)
                    .directory(repoDir.toFile())
                    .redirectErrorStream(true)
                    .start();
            String passedOut = new String(passedProc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int passedExit = passedProc.waitFor();
            assertEquals(0, passedExit, "Expected pre-push hook to allow isolated URL, output: " + passedOut);

            AccountRecord giteeAcc2 = svc.accounts().createAccount(
                    PlatformType.GITEE, "Gitee 小号", "jonni-alt", "jonni2@suncall.com",
                    AuthType.SSH, tempDir.resolve("keys/id_gitee2.pub").toString(), null);

            svc.bindings().rebindAccount(binding.id(), giteeAcc2.id(), true);

            String expectedUrl2 = "git@" + giteeAcc2.sshHostAlias() + ":jonniyang/SunCall.git";
            assertEquals("jonni2@suncall.com", svc.repoInspector().inspect(repoDir).localUserEmail());
            assertTrue(Files.readString(hookFile, StandardCharsets.UTF_8).contains(giteeAcc2.sshHostAlias()));
            assertEquals(expectedUrl2, git.getRemoteUrl(repoDir, "origin").orElseThrow());
            assertEquals(expectedUrl2, git.getRemoteUrl(repoDir, "gitee-backup").orElseThrow());
            assertEquals("git@gitid-github-1234:jonniyang/SunCall.git", git.getRemoteUrl(repoDir, "github").orElseThrow());
        }
    }

    @Test
    void syncsUpdatedAccountIdentityToAllAccessibleBoundReposAndSkipsMissingOnes(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        try (GitIdCoreService svc = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            GitCliAdapter git = svc.gitCli();
            Path repoDir = tempDir.resolve("bound-repo");
            assertTrue(git.runGit(tempDir, List.of("init", repoDir.toString())).isSuccess());

            Path vanishedRepo = tempDir.resolve("vanished-repo");
            assertTrue(git.runGit(tempDir, List.of("init", vanishedRepo.toString())).isSuccess());

            AccountRecord acc = svc.accounts().createAccount(
                    PlatformType.GITEE, "Gitee", "OldName", "old@suncall.com",
                    AuthType.SSH, tempDir.resolve("keys/id_gitee.pub").toString(), null);

            svc.bindings().bindRepository(repoDir, acc.id(), false, true);
            svc.bindings().bindRepository(vanishedRepo, acc.id(), false, false);

            // Simulate user deleting the second repository directory locally
            try (var walk = Files.walk(vanishedRepo)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (java.io.IOException ignored) {
                    }
                });
            }

            svc.accounts().updateAccount(
                    acc.id(), "Gitee", "jonniyang", "new@suncall.com",
                    AuthType.SSH, acc.publicKeyPath(), true);

            int synced = svc.bindings().syncAccountIdentityToBoundRepos(acc.id());
            assertEquals(1, synced);

            LocalRepoInspector.RepoStatus updatedStatus = svc.repoInspector().inspect(repoDir);
            assertEquals("jonniyang", updatedStatus.localUserName());
            assertEquals("new@suncall.com", updatedStatus.localUserEmail());

            Path hookFile = repoDir.resolve(".git/hooks/pre-push");
            String hookContent = Files.readString(hookFile, StandardCharsets.UTF_8);
            assertTrue(hookContent.contains("new@suncall.com"), "Expected pre-push guard to refresh expected email");
        }
    }
}
