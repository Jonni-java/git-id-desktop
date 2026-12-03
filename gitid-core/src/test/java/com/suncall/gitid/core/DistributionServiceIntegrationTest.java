package com.suncall.gitid.core;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.distribution.DistributionService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.security.InMemoryCredentialVault;
import com.suncall.gitid.core.storage.AppPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DistributionServiceIntegrationTest {

    @Test
    void multiPlatformDistributionPrimarySwitchDivergenceStopAndMirrorGuards(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        GitCliAdapter git = new GitCliAdapter();

        Path githubBare = tempDir.resolve("remotes/github-bare.git");
        Path giteeBare = tempDir.resolve("remotes/gitee-bare.git");
        Path gitcodeBare = tempDir.resolve("remotes/gitcode-bare.git");
        initBare(git, githubBare);
        initBare(git, giteeBare);
        initBare(git, gitcodeBare);

        Path localRepo = tempDir.resolve("work/open-project");
        Files.createDirectories(localRepo);
        assertTrue(git.runGit(localRepo, List.of("init", "-b", "main")).isSuccess());
        git.setLocalConfig(localRepo, "user.name", "gh-maintainer");
        git.setLocalConfig(localRepo, "user.email", "gh@suncall.dev");
        Files.writeString(localRepo.resolve("README.md"), "# Open Project v1\n");
        assertTrue(git.runGit(localRepo, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(localRepo, List.of("commit", "-m", "init commit")).isSuccess());
        git.addRemote(localRepo, "origin", githubBare.toString());

        try (GitIdCoreService core = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            AccountRecord ghAccount = core.accounts().createAccount(
                    PlatformType.GITHUB, "GitHub 主号", "gh-maintainer", "gh@suncall.dev",
                    AuthType.SSH, "", null);
            AccountRecord giteeAccount = core.accounts().createAccount(
                    PlatformType.GITEE, "Gitee 维护号", "gitee-maintainer", "gitee@suncall.dev",
                    AuthType.SSH, "", null);
            AccountRecord gitcodeAccount = core.accounts().createAccount(
                    PlatformType.GITCODE, "GitCode 镜像号", "gitcode-mirror", "gitcode@suncall.dev",
                    AuthType.SSH, "", null);

            BindingRecord binding = core.bindings().bindRepository(localRepo, ghAccount.id(), false, true);

            // Configure 1 Primary (origin/GitHub) + 2 Secondary (gitee/INDEPENDENT + gitcode/MIRROR)
            DistributionTargetRecord primaryTarget = core.distribution().addTarget(
                    binding.id(), ghAccount.id(), "origin", githubBare.toString(),
                    DistributionTargetRecord.Role.PRIMARY, false);
            DistributionTargetRecord giteeTarget = core.distribution().addTarget(
                    binding.id(), giteeAccount.id(), "gitee", giteeBare.toString(),
                    DistributionTargetRecord.Role.INDEPENDENT, true);
            DistributionTargetRecord gitcodeTarget = core.distribution().addTarget(
                    binding.id(), gitcodeAccount.id(), "gitcode", gitcodeBare.toString(),
                    DistributionTargetRecord.Role.MIRROR, true);

            // 1. First 1-Primary-2-Targets push succeeds on all 3 bare repos + governance advice
            DistributionService.DistributionBatchResult firstBatch =
                    core.distribution().pushAllTargets(binding.id(), "main", false);
            assertEquals(3, firstBatch.targetReports().size());
            assertTrue(firstBatch.targetReports().stream()
                    .allMatch(r -> r.outcome() == DistributionService.PushOutcome.PUSHED));
            assertEquals(2, firstBatch.governanceReminders().size());

            // 2. Lossless primary promotion: promote Gitee to PRIMARY (origin), demote GitHub to INDEPENDENT
            List<DistributionTargetRecord> updated = core.distribution().promoteToPrimary(
                    binding.id(), giteeTarget.id(), DistributionTargetRecord.Role.INDEPENDENT);
            DistributionTargetRecord newOrigin = updated.stream()
                    .filter(t -> t.id().equals(giteeTarget.id())).findFirst().orElseThrow();
            DistributionTargetRecord demotedGh = updated.stream()
                    .filter(t -> t.id().equals(primaryTarget.id())).findFirst().orElseThrow();
            assertEquals(DistributionTargetRecord.Role.PRIMARY, newOrigin.role());
            assertEquals("origin", newOrigin.remoteName());
            assertEquals(DistributionTargetRecord.Role.INDEPENDENT, demotedGh.role());
            assertEquals("github", demotedGh.remoteName());

            // Verify repo-local identity & remote URLs switched seamlessly
            assertEquals("gitee@suncall.dev", git.getLocalConfig(localRepo, "user.email").orElseThrow());
            Map<String, String> localRemotes = git.listRemotes(localRepo);
            assertEquals(giteeBare.toString(), localRemotes.get("origin"));
            assertEquals(githubBare.toString(), localRemotes.get("github"));
            assertTrue(Files.readString(localRepo.resolve(".git/hooks/pre-push")).contains("gitee@suncall.dev"));

            // 3. Create divergence on demoted GitHub independent remote
            Path otherClone = tempDir.resolve("other-gh-clone");
            assertTrue(git.runGit(tempDir, List.of("clone", githubBare.toString(), otherClone.toString())).isSuccess());
            git.setLocalConfig(otherClone, "user.name", "web-editor");
            git.setLocalConfig(otherClone, "user.email", "web@example.com");
            Files.writeString(otherClone.resolve("HOTFIX.md"), "remote edit\n");
            assertTrue(git.runGit(otherClone, List.of("add", ".")).isSuccess());
            assertTrue(git.runGit(otherClone, List.of("commit", "-m", "remote diverge")).isSuccess());
            assertTrue(git.runGit(otherClone, List.of("push", "origin", "main")).isSuccess());

            // Make a new local commit with Gitee author
            Files.writeString(localRepo.resolve("FEATURE.md"), "local feature\n");
            assertTrue(git.runGit(localRepo, List.of("add", ".")).isSuccess());
            assertTrue(git.runGit(localRepo, List.of("commit", "-m", "local feature")).isSuccess());

            // Push all: Gitee(origin) succeeds, GitHub stops due to divergence without force-push, GitCode mirror succeeds
            DistributionService.DistributionBatchResult secondBatch =
                    core.distribution().pushAllTargets(binding.id(), "main", false);
            var ghReport = secondBatch.targetReports().stream()
                    .filter(r -> r.targetId().equals(primaryTarget.id())).findFirst().orElseThrow();
            var geReport = secondBatch.targetReports().stream()
                    .filter(r -> r.targetId().equals(giteeTarget.id())).findFirst().orElseThrow();
            assertEquals(DistributionService.PushOutcome.STOPPED_DIVERGED, ghReport.outcome());
            assertTrue(ghReport.behind() >= 1);
            assertFalse(ghReport.suggestedCommands().isEmpty());
            assertEquals(DistributionService.PushOutcome.PUSHED, geReport.outcome());

            // 4A. Mirror safety guard: remote has extra commit unknown locally -> MUST BLOCK
            Path mirrorClone = tempDir.resolve("mirror-stray-clone");
            assertTrue(git.runGit(tempDir, List.of("clone", gitcodeBare.toString(), mirrorClone.toString())).isSuccess());
            assertTrue(git.runGit(mirrorClone, List.of("checkout", "-b", "web-pr-merged")).isSuccess());
            git.setLocalConfig(mirrorClone, "user.name", "stray");
            git.setLocalConfig(mirrorClone, "user.email", "stray@example.com");
            Files.writeString(mirrorClone.resolve("STRAY.md"), "merged on mirror web\n");
            assertTrue(git.runGit(mirrorClone, List.of("add", ".")).isSuccess());
            assertTrue(git.runGit(mirrorClone, List.of("commit", "-m", "stray commit")).isSuccess());
            assertTrue(git.runGit(mirrorClone, List.of("push", "origin", "web-pr-merged")).isSuccess());

            DistributionService.MirrorPreview extraPreview =
                    core.distribution().previewMirrorPush(binding.id(), gitcodeTarget.id());
            assertTrue(extraPreview.blockedByExtraCommits());
            assertTrue(extraPreview.extraRemoteRefs().stream().anyMatch(s -> s.contains("web-pr-merged")));

            DistributionService.TargetPushReport blockedExtraReport =
                    core.distribution().executeMirrorPush(binding.id(), gitcodeTarget.id(), true);
            assertEquals(DistributionService.PushOutcome.BLOCKED_MIRROR_EXTRA_COMMITS, blockedExtraReport.outcome());

            // 4B. Delete-ref confirmation guard on clean mirror remote
            Path cleanMirrorBare = tempDir.resolve("remotes/clean-mirror-bare.git");
            initBare(git, cleanMirrorBare);
            DistributionTargetRecord cleanMirror = core.distribution().addTarget(
                    binding.id(), gitcodeAccount.id(), "cleanmirror", cleanMirrorBare.toString(),
                    DistributionTargetRecord.Role.MIRROR, true);

            // Create local branch temp-topic (whose commit is later merged into main), mirror it, then delete locally
            assertTrue(git.runGit(localRepo, List.of("checkout", "-b", "temp-topic")).isSuccess());
            Files.writeString(localRepo.resolve("TOPIC.md"), "topic\n");
            assertTrue(git.runGit(localRepo, List.of("add", ".")).isSuccess());
            assertTrue(git.runGit(localRepo, List.of("commit", "-m", "topic commit")).isSuccess());
            assertTrue(git.runGit(localRepo, List.of("checkout", "main")).isSuccess());
            assertTrue(git.runGit(localRepo, List.of("merge", "--no-ff", "temp-topic", "-m", "merge topic")).isSuccess());
            // Recreate branch at merged tip then mirror, then delete local branch
            assertTrue(git.runGit(localRepo, List.of("branch", "obsolete-branch", "main")).isSuccess());
            assertEquals(DistributionService.PushOutcome.PUSHED,
                    core.distribution().executeMirrorPush(binding.id(), cleanMirror.id(), false).outcome());
            assertTrue(git.runGit(localRepo, List.of("branch", "-D", "obsolete-branch")).isSuccess());

            // Without confirmation -> must block with refsToDelete listing obsolete-branch
            DistributionService.TargetPushReport needConfirm =
                    core.distribution().executeMirrorPush(binding.id(), cleanMirror.id(), false);
            assertEquals(DistributionService.PushOutcome.BLOCKED_DELETE_CONFIRM_REQUIRED, needConfirm.outcome());
            assertTrue(needConfirm.deletedRefs().stream().anyMatch(r -> r.contains("obsolete-branch")));

            // With confirmDeleteRefs=true -> succeeds and removes remote branch
            DistributionService.TargetPushReport confirmed =
                    core.distribution().executeMirrorPush(binding.id(), cleanMirror.id(), true);
            assertEquals(DistributionService.PushOutcome.PUSHED, confirmed.outcome());
            assertFalse(git.lsRemoteHeadsAndTags(localRepo, "cleanmirror", null)
                    .containsKey("refs/heads/obsolete-branch"));
        }
    }

    @Test
    void autoRestoresMissingLocalRemoteAndIsolatesPerTargetFailure(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        GitCliAdapter git = new GitCliAdapter();

        Path originBare = tempDir.resolve("remotes/origin-bare.git");
        Path giteeBare = tempDir.resolve("remotes/gitee-bare.git");
        Path missingBare = tempDir.resolve("remotes/missing-bare.git");
        initBare(git, originBare);
        initBare(git, giteeBare);

        Path localRepo = tempDir.resolve("work/self-heal-project");
        Files.createDirectories(localRepo);
        assertTrue(git.runGit(localRepo, List.of("init", "-b", "main")).isSuccess());
        git.setLocalConfig(localRepo, "user.name", "gh-maintainer");
        git.setLocalConfig(localRepo, "user.email", "gh@suncall.dev");
        Files.writeString(localRepo.resolve("README.md"), "# Self Heal\n");
        assertTrue(git.runGit(localRepo, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(localRepo, List.of("commit", "-m", "init commit")).isSuccess());
        git.addRemote(localRepo, "origin", originBare.toString());

        try (GitIdCoreService core = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            AccountRecord ghAccount = core.accounts().createAccount(
                    PlatformType.GITHUB, "GitHub 主号", "gh-maintainer", "gh@suncall.dev",
                    AuthType.SSH, "", null);
            AccountRecord giteeAccount = core.accounts().createAccount(
                    PlatformType.GITEE, "Gitee 镜像", "gitee-mirror", "gitee@suncall.dev",
                    AuthType.SSH, "", null);
            AccountRecord brokenAccount = core.accounts().createAccount(
                    PlatformType.GITCODE, "GitCode 失效目标", "gitcode-mirror", "gitcode@suncall.dev",
                    AuthType.SSH, "", null);

            BindingRecord binding = core.bindings().bindRepository(localRepo, ghAccount.id(), false, true);
            DistributionTargetRecord originTarget = core.distribution().addTarget(
                    binding.id(), ghAccount.id(), "origin", originBare.toString(),
                    DistributionTargetRecord.Role.PRIMARY, false);
            DistributionTargetRecord giteeTarget = core.distribution().addTarget(
                    binding.id(), giteeAccount.id(), "Gitee", giteeBare.toString(),
                    DistributionTargetRecord.Role.MIRROR, true);
            DistributionTargetRecord brokenTarget = core.distribution().addTarget(
                    binding.id(), brokenAccount.id(), "broken", missingBare.toString(),
                    DistributionTargetRecord.Role.MIRROR, true);

            // Simulate missing local remote (e.g. removed or renamed manually)
            git.removeRemote(localRepo, "Gitee");
            assertTrue(git.getRemoteUrl(localRepo, "Gitee").isEmpty());

            DistributionService.MirrorPreview preview =
                    core.distribution().previewMirrorPush(binding.id(), giteeTarget.id());
            assertFalse(preview.blockedByExtraCommits());
            assertEquals(giteeBare.toString(), git.getRemoteUrl(localRepo, "Gitee").orElseThrow());

            // Remove again and verify pushAllTargets restores Gitee and isolates broken target IOException
            git.removeRemote(localRepo, "Gitee");
            DistributionService.DistributionBatchResult batch =
                    core.distribution().pushAllTargets(binding.id(), "main", false);
            assertEquals(3, batch.targetReports().size());

            var originReport = batch.targetReports().stream()
                    .filter(r -> r.targetId().equals(originTarget.id())).findFirst().orElseThrow();
            var giteeReport = batch.targetReports().stream()
                    .filter(r -> r.targetId().equals(giteeTarget.id())).findFirst().orElseThrow();
            var brokenReport = batch.targetReports().stream()
                    .filter(r -> r.targetId().equals(brokenTarget.id())).findFirst().orElseThrow();

            assertEquals(DistributionService.PushOutcome.PUSHED, originReport.outcome());
            assertEquals(DistributionService.PushOutcome.PUSHED, giteeReport.outcome());
            assertEquals(DistributionService.PushOutcome.FAILED, brokenReport.outcome());
        }
    }

    @Test
    void rejectsMismatchedPlatformUrlResolvesMissingTrackingRefAndKeepsMirrorRefsClean(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        GitCliAdapter git = new GitCliAdapter();

        Path originBare = tempDir.resolve("remotes/origin-bare.git");
        Path mirrorBare = tempDir.resolve("remotes/mirror-bare.git");
        initBare(git, originBare);
        initBare(git, mirrorBare);

        Path localRepo = tempDir.resolve("work/clean-refs-project");
        Files.createDirectories(localRepo);
        assertTrue(git.runGit(localRepo, List.of("init", "-b", "main")).isSuccess());
        git.setLocalConfig(localRepo, "user.name", "gh-maintainer");
        git.setLocalConfig(localRepo, "user.email", "gh@suncall.dev");
        Files.writeString(localRepo.resolve("README.md"), "# Clean Refs v1\n");
        assertTrue(git.runGit(localRepo, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(localRepo, List.of("commit", "-m", "init commit")).isSuccess());
        git.addRemote(localRepo, "GitHub", originBare.toString());
        assertTrue(git.runGit(localRepo, List.of("push", "GitHub", "main")).isSuccess());

        // Create a second commit locally and remove local fetch refspec + tracking ref to simulate missing GitHub/main
        Files.writeString(localRepo.resolve("SECOND.md"), "v2\n");
        assertTrue(git.runGit(localRepo, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(localRepo, List.of("commit", "-m", "second commit")).isSuccess());
        git.runGit(localRepo, List.of("config", "--unset-all", "remote.GitHub.fetch"));
        git.runGit(localRepo, List.of("update-ref", "-d", "refs/remotes/GitHub/main"));
        // Also seed a non-head/tag ref (e.g. refs/original/refs/heads/main) to ensure mirror push does NOT leak it
        String headSha = git.runGit(localRepo, List.of("rev-parse", "HEAD")).stdout().trim();
        assertTrue(git.runGit(localRepo, List.of("update-ref", "refs/original/refs/heads/main", headSha)).isSuccess());
        assertTrue(git.runGit(localRepo, List.of("update-ref", "refs/remotes/other/main", headSha)).isSuccess());

        assertEquals(Optional.of(PlatformType.GITEE),
                DistributionService.detectPlatformFromUrl("https://gitee.com/jonniyang/SunCall.git"));
        assertEquals(Optional.of(PlatformType.GITCODE),
                DistributionService.detectPlatformFromUrl("git@gitcode.com:J_onni/SunCall.git"));
        assertEquals(Optional.empty(),
                DistributionService.detectPlatformFromUrl(originBare.toString()));

        try (GitIdCoreService core = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            AccountRecord ghAccount = core.accounts().createAccount(
                    PlatformType.GITHUB, "GitHub 主号", "gh-maintainer", "gh@suncall.dev",
                    AuthType.SSH, "", null);
            AccountRecord giteeAccount = core.accounts().createAccount(
                    PlatformType.GITEE, "Gitee 镜像", "gitee-mirror", "gitee@suncall.dev",
                    AuthType.SSH, "", null);
            BindingRecord binding = core.bindings().bindRepository(localRepo, ghAccount.id(), false, true);

            IllegalArgumentException mismatch = assertThrows(IllegalArgumentException.class, () ->
                    core.distribution().addTarget(
                            binding.id(), ghAccount.id(), "Gitee",
                            "https://gitee.com/jonniyang/SunCall.git",
                            DistributionTargetRecord.Role.MIRROR, true));
            assertTrue(mismatch.getMessage().contains("Gitee") && mismatch.getMessage().contains("GitHub"));

            DistributionTargetRecord ghTarget = core.distribution().addTarget(
                    binding.id(), ghAccount.id(), "GitHub", originBare.toString(),
                    DistributionTargetRecord.Role.PRIMARY, false);
            DistributionTargetRecord giteeMirror = core.distribution().addTarget(
                    binding.id(), giteeAccount.id(), "Gitee", mirrorBare.toString(),
                    DistributionTargetRecord.Role.MIRROR, true);

            DistributionService.DistributionBatchResult batch =
                    core.distribution().pushAllTargets(binding.id(), "main", false);
            var ghReport = batch.targetReports().stream()
                    .filter(r -> r.targetId().equals(ghTarget.id())).findFirst().orElseThrow();
            var mirrorReport = batch.targetReports().stream()
                    .filter(r -> r.targetId().equals(giteeMirror.id())).findFirst().orElseThrow();

            assertEquals(DistributionService.PushOutcome.PUSHED, ghReport.outcome(),
                    "Expected explicit refspec fetch to resolve GitHub/main and push cleanly: " + ghReport.message());
            assertEquals(DistributionService.PushOutcome.PUSHED, mirrorReport.outcome(),
                    "Expected safe mirror push to succeed without tags or leaked refs: " + mirrorReport.message());

            String bareRefs = git.runGit(mirrorBare, List.of("show-ref")).stdout();
            assertTrue(bareRefs.contains("refs/heads/main"));
            assertFalse(bareRefs.contains("refs/remotes/"), "Mirror must not push refs/remotes/*: " + bareRefs);
            assertFalse(bareRefs.contains("refs/original/"), "Mirror must not push refs/original/*: " + bareRefs);
        }
    }

    private static void initBare(GitCliAdapter git, Path bareDir) throws Exception {
        Files.createDirectories(bareDir);
        assertTrue(git.runGit(bareDir, List.of("init", "--bare")).isSuccess());
    }
}
