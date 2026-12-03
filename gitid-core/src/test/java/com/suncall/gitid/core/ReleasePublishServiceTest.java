package com.suncall.gitid.core;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.distribution.DistributionService;
import com.suncall.gitid.core.distribution.ReleasePublishService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.platform.RepoCoordinate;
import com.suncall.gitid.core.security.InMemoryCredentialVault;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.update.UpdateCheckResult;
import com.suncall.gitid.core.update.UpdateService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReleasePublishServiceTest {

    private HttpServer server;
    private String baseUrl;

    private final AtomicBoolean giteeReleaseCreated = new AtomicBoolean(false);
    private final AtomicBoolean githubReleaseCreated = new AtomicBoolean(false);
    private final AtomicInteger giteeUploadCount = new AtomicInteger(0);
    private final AtomicInteger githubUploadCount = new AtomicInteger(0);
    private final AtomicBoolean giteeReturn500 = new AtomicBoolean(false);

    @BeforeEach
    void setUp() throws IOException {
        giteeReleaseCreated.set(false);
        githubReleaseCreated.set(false);
        giteeUploadCount.set(0);
        githubUploadCount.set(0);
        giteeReturn500.set(false);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        // Mock Gitee v5 Release & attach_files endpoints
        server.createContext("/gitee/api/v5/repos/jonniyang/demo/releases", ex -> {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if (giteeReturn500.get()) {
                respondJson(ex, 500, "{\"message\":\"internal error token=ghp_SecretTokenMustBeRedacted9999\"}");
                return;
            }
            if (path.endsWith("/attach_files") && "POST".equals(method)) {
                byte[] body = ex.getRequestBody().readAllBytes();
                assertTrue(body.length > 0);
                giteeUploadCount.incrementAndGet();
                respondJson(ex, 201, "{\"browser_download_url\":\"" + baseUrl
                        + "/downloads/gitee/GitID-Desktop-1.1.0-mac-arm64.dmg\"}");
            } else if (path.contains("/releases/tags/")) {
                if (giteeReleaseCreated.get()) {
                    respondJson(ex, 200, "{\"id\":101,\"tag_name\":\"v1.1.0\",\"name\":\"Demo v1.1.0\","
                            + "\"html_url\":\"https://gitee.com/jonniyang/demo/releases/tag/v1.1.0\"}");
                } else {
                    respondJson(ex, 404, "{\"message\":\"not found\"}");
                }
            } else if ("POST".equals(method)) {
                giteeReleaseCreated.set(true);
                respondJson(ex, 201, "{\"id\":101,\"tag_name\":\"v1.1.0\",\"name\":\"Demo v1.1.0\","
                        + "\"html_url\":\"https://gitee.com/jonniyang/demo/releases/tag/v1.1.0\"}");
            } else {
                respondJson(ex, 404, "{}");
            }
        });

        // Mock GitHub v3 Release & upload endpoints
        server.createContext("/github/repos/Jonni-java/demo/releases", ex -> {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if (path.endsWith("/assets") && "POST".equals(method)) {
                byte[] body = ex.getRequestBody().readAllBytes();
                assertTrue(body.length > 0);
                githubUploadCount.incrementAndGet();
                respondJson(ex, 201, "{\"name\":\"GitID-Desktop-1.1.0-mac-arm64.dmg\","
                        + "\"browser_download_url\":\"" + baseUrl
                        + "/downloads/github/GitID-Desktop-1.1.0-mac-arm64.dmg\"}");
            } else if (path.contains("/releases/tags/")) {
                if (githubReleaseCreated.get()) {
                    respondJson(ex, 200, "{\"id\":202,\"tag_name\":\"v1.1.0\",\"name\":\"Demo v1.1.0\","
                            + "\"html_url\":\"https://github.com/Jonni-java/demo/releases/tag/v1.1.0\","
                            + "\"upload_url\":\"" + baseUrl + "/github/repos/Jonni-java/demo/releases/202/assets{?name,label}\"}");
                } else {
                    respondJson(ex, 404, "{\"message\":\"Not Found\"}");
                }
            } else if ("POST".equals(method)) {
                githubReleaseCreated.set(true);
                respondJson(ex, 201, "{\"id\":202,\"tag_name\":\"v1.1.0\",\"name\":\"Demo v1.1.0\","
                        + "\"html_url\":\"https://github.com/Jonni-java/demo/releases/tag/v1.1.0\","
                        + "\"upload_url\":\"" + baseUrl + "/github/repos/Jonni-java/demo/releases/202/assets{?name,label}\"}");
            } else {
                respondJson(ex, 404, "{}");
            }
        });

        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void detectsPlatformKeysAccurately() {
        assertEquals("mac-arm64", ReleasePublishService.detectPlatformKey("GitID-Desktop-1.0.0-mac-arm64.dmg"));
        assertEquals("mac-x64", ReleasePublishService.detectPlatformKey("GitID-Desktop-1.0.0-mac-x64.dmg"));
        assertEquals("win-x64", ReleasePublishService.detectPlatformKey("GitID-Desktop-1.0.0-Win10-11-Setup.exe"));
        assertEquals("linux-x64", ReleasePublishService.detectPlatformKey("gitid-desktop_1.0.0_amd64.deb"));
        assertEquals("linux-arm64", ReleasePublishService.detectPlatformKey("gitid-desktop-1.0.0-linux-aarch64.rpm"));
        assertEquals("universal", ReleasePublishService.detectPlatformKey("source-bundle.tar.gz"));
    }

    @Test
    void inspectsPublishesReusesIdempotentlyAndUpdatesManifest(@TempDir Path tempDir) throws Exception {
        Fixture f = createFixture(tempDir, true);
        try (GitIdCoreService core = GitIdCoreService.open(f.paths(), new InMemoryCredentialVault(), true)) {
            setupAccountsAndTargets(core, f, true, true);

            ReleasePublishService.ProjectReleaseInspection inspection = core.releases().inspectProject(f.bindingId());
            assertEquals("main", inspection.currentBranch());
            assertEquals("v1.0.0", inspection.latestTag());
            assertEquals("1.0.1", inspection.suggestedVersion());
            assertEquals(List.of("新增：双源更新检查", "修复：若干交互问题"), inspection.latestChangelogItems());
            assertEquals(2, inspection.targets().size());
            assertFalse(inspection.primaryOnlyLocked());
            assertTrue(inspection.targets().stream().allMatch(ReleasePublishService.TargetReleaseInfo::eligibleForRelease));
            assertTrue(inspection.targets().stream().allMatch(ReleasePublishService.TargetReleaseInfo::tokenConfigured));

            Path installer = tempDir.resolve("dist/GitID-Desktop-1.1.0-mac-arm64.dmg");
            Files.createDirectories(installer.getParent());
            Files.writeString(installer, "fake-dmg-binary-payload-v1.1.0");
            String expectedSha = ReleasePublishService.computeSha256(installer);

            // Leave an unrelated dirty file in repo to confirm stageAndCommitFiles only commits update-manifest.json
            Files.writeString(f.localRepo().resolve("WIP_NOTES.txt"), "do not commit me");

            ReleasePublishService.ReleasePublishReport report = core.releases().publishRelease(
                    new ReleasePublishService.ReleasePublishRequest(
                            f.bindingId(),
                            "1.1.0",
                            "Demo v1.1.0",
                            List.of("新增：一键发版功能", "优化：远程更新链路"),
                            "1.0.0",
                            List.of("0.9.0"),
                            false,
                            List.of(f.giteeTargetId(), f.githubTargetId()),
                            List.of(new ReleasePublishService.LocalPackageFile(installer, "mac-arm64")),
                            true,
                            true,
                            true,
                            true
                    ),
                    null
            );

            assertEquals("1.1.0", report.version());
            assertEquals("v1.1.0", report.tagName());
            assertTrue(report.localTagCreated());
            assertFalse(report.localTagReused());
            assertTrue(report.manifestGenerated());
            assertTrue(report.manifestCommitted());
            assertNotNull(report.manifestPushResult());

            assertEquals(1, giteeUploadCount.get());
            assertEquals(1, githubUploadCount.get());

            // Both bare repos must have refs/tags/v1.1.0 and update-manifest.json on main
            assertTrue(f.git().runGit(f.giteeBare(), List.of("rev-parse", "--verify", "refs/tags/v1.1.0")).isSuccess());
            assertTrue(f.git().runGit(f.githubBare(), List.of("rev-parse", "--verify", "refs/tags/v1.1.0")).isSuccess());
            assertTrue(f.git().runGit(f.giteeBare(), List.of("show", "main:update-manifest.json")).isSuccess());
            assertTrue(f.git().runGit(f.githubBare(), List.of("show", "main:update-manifest.json")).isSuccess());

            // Unrelated dirty file must still remain untracked
            String statusOut = f.git().runGit(f.localRepo(), List.of("status", "--porcelain")).stdout();
            assertTrue(statusOut.contains("WIP_NOTES.txt"));
            assertFalse(statusOut.contains("update-manifest.json"));

            // Serve generated update-manifest.json and verify UpdateService parses & picks URL + SHA-256
            String manifestContent = Files.readString(f.localRepo().resolve("update-manifest.json"));
            server.createContext("/raw/update-manifest.json", ex -> respondJson(ex, 200, manifestContent));

            UpdateService updateService = new UpdateService();
            System.setProperty("gitid.update.gitee", baseUrl + "/raw/update-manifest.json");
            System.setProperty("gitid.update.github", "");
            UpdateCheckResult check;
            try {
                check = updateService.checkForUpdate("1.0.0", "mac-arm64", UserPreferences.defaults(), true);
            } finally {
                System.clearProperty("gitid.update.gitee");
                System.clearProperty("gitid.update.github");
            }
            assertEquals(UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE, check.status());
            assertEquals("1.1.0", check.latestVersion());
            assertEquals(expectedSha, check.expectedSha256());
            assertTrue(check.downloadUrl().contains("/downloads/gitee/"));

            // Idempotent re-run for same version v1.1.0
            ReleasePublishService.ReleasePublishReport rerun = core.releases().publishRelease(
                    new ReleasePublishService.ReleasePublishRequest(
                            f.bindingId(),
                            "v1.1.0",
                            "Demo v1.1.0",
                            List.of("新增：一键发版功能"),
                            "",
                            List.of(),
                            false,
                            List.of(f.giteeTargetId(), f.githubTargetId()),
                            List.of(),
                            true,
                            true,
                            false,
                            false
                    ),
                    null
            );
            assertFalse(rerun.localTagCreated());
            assertTrue(rerun.localTagReused());
            assertTrue(rerun.targetOutcomes().stream().allMatch(ReleasePublishService.TargetReleaseOutcome::releaseReused));
        }
    }

    @Test
    void degradesGracefullyRedactsSecretsAndFallsBackToGithubUrl(@TempDir Path tempDir) throws Exception {
        Fixture f = createFixture(tempDir, false);
        giteeReturn500.set(true);

        try (GitIdCoreService core = GitIdCoreService.open(f.paths(), new InMemoryCredentialVault(), true)) {
            setupAccountsAndTargets(core, f, true, true);

            Path installer = tempDir.resolve("dist/GitID-Desktop-1.1.0-mac-arm64.dmg");
            Files.createDirectories(installer.getParent());
            Files.writeString(installer, "fake-dmg-payload");

            ReleasePublishService.ReleasePublishReport report = core.releases().publishRelease(
                    new ReleasePublishService.ReleasePublishRequest(
                            f.bindingId(),
                            "1.1.0",
                            "Demo v1.1.0",
                            List.of("安全增强"),
                            "",
                            List.of(),
                            false,
                            List.of(f.giteeTargetId(), f.githubTargetId()),
                            List.of(new ReleasePublishService.LocalPackageFile(installer, "mac-arm64")),
                            true,
                            true,
                            true,
                            false
                    ),
                    null
            );

            ReleasePublishService.TargetReleaseOutcome giteeOut = report.targetOutcomes().stream()
                    .filter(o -> o.platform() == PlatformType.GITEE)
                    .findFirst().orElseThrow();
            assertTrue(giteeOut.tagPushed());
            assertTrue(giteeOut.degraded());
            assertFalse(giteeOut.message().contains("ghp_SecretTokenMustBeRedacted9999"));

            ReleasePublishService.TargetReleaseOutcome githubOut = report.targetOutcomes().stream()
                    .filter(o -> o.platform() == PlatformType.GITHUB)
                    .findFirst().orElseThrow();
            assertTrue(githubOut.tagPushed());
            assertTrue(githubOut.releaseCreated());
            assertFalse(githubOut.degraded());

            // Since Gitee release failed, urlGitee is empty and UpdateService should seamlessly fall back to GitHub URL
            String manifestContent = Files.readString(f.localRepo().resolve("update-manifest.json"));
            server.createContext("/raw/fallback-manifest.json", ex -> respondJson(ex, 200, manifestContent));

            UpdateService updateService = new UpdateService();
            System.setProperty("gitid.update.gitee", baseUrl + "/raw/fallback-manifest.json");
            System.setProperty("gitid.update.github", "");
            UpdateCheckResult check;
            try {
                check = updateService.checkForUpdate("1.0.0", "mac-arm64", UserPreferences.defaults(), true);
            } finally {
                System.clearProperty("gitid.update.gitee");
                System.clearProperty("gitid.update.github");
            }
            assertTrue(check.downloadUrl().contains("/downloads/github/"));
        }
    }

    @Test
    void locksReleaseToPrimaryWhenAllSecondariesAreMirrors(@TempDir Path tempDir) throws Exception {
        Fixture f = createFixture(tempDir, false);
        try (GitIdCoreService core = GitIdCoreService.open(f.paths(), new InMemoryCredentialVault(), true)) {
            setupAccountsAndTargets(core, f, true, true);
            core.distribution().updateTargetRole(
                    f.bindingId(), f.githubTargetId(), DistributionTargetRecord.Role.MIRROR);

            ReleasePublishService.ProjectReleaseInspection inspection = core.releases().inspectProject(f.bindingId());
            assertTrue(inspection.primaryOnlyLocked());
            assertTrue(inspection.governanceSummary().contains("单主源模式"));

            ReleasePublishService.TargetReleaseInfo giteeInfo = inspection.targets().stream()
                    .filter(t -> t.platform() == PlatformType.GITEE).findFirst().orElseThrow();
            ReleasePublishService.TargetReleaseInfo githubInfo = inspection.targets().stream()
                    .filter(t -> t.platform() == PlatformType.GITHUB).findFirst().orElseThrow();
            assertTrue(giteeInfo.eligibleForRelease());
            assertFalse(githubInfo.eligibleForRelease());

            // Explicit MIRROR target selection must be rejected
            assertThrows(IllegalArgumentException.class, () -> core.releases().publishRelease(
                    new ReleasePublishService.ReleasePublishRequest(
                            f.bindingId(), "1.1.0", "Demo v1.1.0", List.of("锁定校验"),
                            "", List.of(), false,
                            List.of(f.githubTargetId()),
                            List.of(), true, true, false, false),
                    null));

            // Empty selection automatically defaults to primary-only (Gitee)
            ReleasePublishService.ReleasePublishReport report = core.releases().publishRelease(
                    new ReleasePublishService.ReleasePublishRequest(
                            f.bindingId(), "1.1.0", "Demo v1.1.0", List.of("仅主平台发版"),
                            "", List.of(), false,
                            List.of(),
                            List.of(), true, true, false, false),
                    null);
            assertEquals(1, report.targetOutcomes().size());
            assertEquals(PlatformType.GITEE, report.targetOutcomes().get(0).platform());
        }
    }

    private Fixture createFixture(Path tempDir, boolean seedInitialTag) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        GitCliAdapter git = new GitCliAdapter();

        Path giteeBare = tempDir.resolve("remotes/gitee-bare.git");
        Path githubBare = tempDir.resolve("remotes/github-bare.git");
        Files.createDirectories(giteeBare);
        Files.createDirectories(githubBare);
        assertTrue(git.runGit(giteeBare, List.of("init", "--bare")).isSuccess());
        assertTrue(git.runGit(githubBare, List.of("init", "--bare")).isSuccess());

        Path localRepo = tempDir.resolve("work/demo");
        Files.createDirectories(localRepo);
        assertTrue(git.runGit(localRepo, List.of("init", "-b", "main")).isSuccess());
        git.setLocalConfig(localRepo, "user.name", "Jonni");
        git.setLocalConfig(localRepo, "user.email", "jonni@suncall.dev");
        Files.writeString(localRepo.resolve("CHANGELOG.md"), """
                # Changelog

                ## v1.0.0 (2026-12-01)
                - **新增**：双源更新检查
                - **修复**：若干交互问题
                """);
        assertTrue(git.runGit(localRepo, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(localRepo, List.of("commit", "-m", "init")).isSuccess());
        git.addRemote(localRepo, "origin", giteeBare.toString());
        assertTrue(git.runGit(localRepo, List.of("push", "origin", "main")).isSuccess());

        if (seedInitialTag) {
            assertTrue(git.createAnnotatedTag(localRepo, "v1.0.0", "Initial v1.0.0").isSuccess());
        }
        return new Fixture(paths, git, localRepo, giteeBare, githubBare);
    }

    private void setupAccountsAndTargets(
            GitIdCoreService core,
            Fixture f,
            boolean withGiteePat,
            boolean withGithubPat) throws Exception {
        AccountRecord giteeAcc = core.accounts().createAccount(
                PlatformType.GITEE, "Gitee Main", "jonniyang", "jonni@suncall.dev",
                AuthType.HTTPS_PAT, "",
                withGiteePat ? "gitee_pat_secret_123456".toCharArray() : null);
        AccountRecord githubAcc = core.accounts().createAccount(
                PlatformType.GITHUB, "GitHub Mirror", "Jonni-java", "jonni@suncall.dev",
                AuthType.HTTPS_PAT, "",
                withGithubPat ? "ghp_github_pat_secret_123456".toCharArray() : null);

        BindingRecord binding = core.bindings().bindRepository(
                f.localRepo(), giteeAcc.id(), false, false);

        DistributionTargetRecord giteeTarget = core.distribution().addTarget(
                binding.id(), giteeAcc.id(), "origin", f.giteeBare().toString(),
                DistributionTargetRecord.Role.PRIMARY, false);
        DistributionTargetRecord githubTarget = core.distribution().addTarget(
                binding.id(), githubAcc.id(), "GitHub", f.githubBare().toString(),
                DistributionTargetRecord.Role.INDEPENDENT, true);

        core.releases().setRepoCoordinateOverride(giteeTarget.id(), new RepoCoordinate(
                PlatformType.GITEE, "gitee.com", "jonniyang", "demo",
                baseUrl + "/gitee/api/v5", "https://gitee.com"));
        core.releases().setRepoCoordinateOverride(githubTarget.id(), new RepoCoordinate(
                PlatformType.GITHUB, "github.com", "Jonni-java", "demo",
                baseUrl + "/github", "https://github.com"));

        f.setIds(binding.id(), giteeTarget.id(), githubTarget.id());
    }

    private static void respondJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static final class Fixture {
        private final AppPaths paths;
        private final GitCliAdapter git;
        private final Path localRepo;
        private final Path giteeBare;
        private final Path githubBare;
        private String bindingId;
        private String giteeTargetId;
        private String githubTargetId;

        private Fixture(AppPaths paths, GitCliAdapter git, Path localRepo, Path giteeBare, Path githubBare) {
            this.paths = paths;
            this.git = git;
            this.localRepo = localRepo;
            this.giteeBare = giteeBare;
            this.githubBare = githubBare;
        }

        private void setIds(String bindingId, String giteeTargetId, String githubTargetId) {
            this.bindingId = bindingId;
            this.giteeTargetId = giteeTargetId;
            this.githubTargetId = githubTargetId;
        }

        AppPaths paths() {
            return paths;
        }

        GitCliAdapter git() {
            return git;
        }

        Path localRepo() {
            return localRepo;
        }

        Path giteeBare() {
            return giteeBare;
        }

        Path githubBare() {
            return githubBare;
        }

        String bindingId() {
            return bindingId;
        }

        String giteeTargetId() {
            return giteeTargetId;
        }

        String githubTargetId() {
            return githubTargetId;
        }
    }
}
