package com.suncall.gitid.core;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.distribution.PackageBuildService;
import com.suncall.gitid.core.distribution.ReleasePublishService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.platform.RepoCoordinate;
import com.suncall.gitid.core.security.InMemoryCredentialVault;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.update.AppBuildInfo;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackageBuildServiceTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastDispatchAuth = new AtomicReference<>();
    private final AtomicReference<String> lastDispatchBody = new AtomicReference<>();
    private final AtomicBoolean returnWorkflow500 = new AtomicBoolean(false);

    @BeforeEach
    void setUp() throws IOException {
        lastDispatchAuth.set(null);
        lastDispatchBody.set(null);
        returnWorkflow500.set(false);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        server.createContext("/github/repos/Jonni-java/demo/actions/workflows/release.yml/dispatches", ex -> {
            if (returnWorkflow500.get()) {
                respondJson(ex, 500, "{\"message\":\"upstream failed token=ghp_SecretTokenShouldRedact9999\"}");
                return;
            }
            lastDispatchAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
            lastDispatchBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(204, -1);
            ex.close();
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
    void inspectsTargetsRunsHostBuildAndTriggersCloudWorkflow(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        GitCliAdapter git = new GitCliAdapter();

        Path repoDir = tempDir.resolve("workspace/demo");
        Files.createDirectories(repoDir.resolve("packaging"));
        Files.createDirectories(repoDir.resolve(".github/workflows"));
        assertTrue(git.runGit(repoDir, List.of("init", "-b", "main")).isSuccess());
        git.setLocalConfig(repoDir, "user.name", "Jonni");
        git.setLocalConfig(repoDir, "user.email", "jonni@suncall.dev");

        // Write cross-OS lightweight packaging scripts & release.yml
        Files.writeString(repoDir.resolve("packaging/package-macos.sh"), """
                #!/usr/bin/env bash
                set -euo pipefail
                echo "Building macOS package v${APP_VERSION}"
                mkdir -p "${DIST_DIR}"
                ARCH="arm64"
                if [[ "$(uname -m)" != "arm64" && "$(uname -m)" != "aarch64" ]]; then ARCH="x64"; fi
                echo "dmg-payload-${APP_VERSION}" > "${DIST_DIR}/GitID-Desktop-${APP_VERSION}-mac-${ARCH}.dmg"
                """);
        Files.writeString(repoDir.resolve("packaging/package-windows.ps1"), """
                New-Item -ItemType Directory -Force -Path $env:DIST_DIR | Out-Null
                "exe-payload-$env:APP_VERSION" | Out-File -FilePath "$env:DIST_DIR\\GitID-Desktop-$env:APP_VERSION-Win10-11-Setup.exe"
                """);
        Files.writeString(repoDir.resolve("packaging/package-linux.sh"), """
                #!/usr/bin/env bash
                set -euo pipefail
                mkdir -p "${DIST_DIR}"
                echo "deb-payload-${APP_VERSION}" > "${DIST_DIR}/gitid-desktop_${APP_VERSION}_amd64.deb"
                """);
        Files.writeString(repoDir.resolve(".github/workflows/release.yml"), "name: Release\n");
        assertTrue(git.runGit(repoDir, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(repoDir, List.of("commit", "-m", "init")).isSuccess());

        try (GitIdCoreService core = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            core.platformClients().setApiBaseOverride(PlatformType.GITHUB, baseUrl + "/github");
            AccountRecord ghAcc = core.accounts().createAccount(
                    PlatformType.GITHUB, "GitHub Main", "Jonni-java", "jonni@suncall.dev",
                    AuthType.HTTPS_PAT, "", "ghp_BuildWorkflowToken123".toCharArray());
            BindingRecord binding = core.bindings().bindRepository(repoDir, ghAcc.id(), false, false);
            var ghTarget = core.distribution().addTarget(
                    binding.id(), ghAcc.id(), "origin", "https://github.com/Jonni-java/demo.git",
                    com.suncall.gitid.core.model.DistributionTargetRecord.Role.PRIMARY, false);
            core.packager().setGithubCoordinateOverride(ghTarget.id(), new RepoCoordinate(
                    PlatformType.GITHUB, "github.com", "Jonni-java", "demo",
                    baseUrl + "/github", "https://github.com"));

            PackageBuildService.ProjectBuildInspection inspection = core.packager().inspectBuildOptions(binding.id());
            assertTrue(inspection.hasCloudReleaseWorkflow());
            assertTrue(inspection.githubTokenConfigured());
            assertEquals("Jonni-java/demo", inspection.githubRepoFullPath());
            assertFalse(inspection.detectedJava21Home().isBlank());

            String hostKey = AppBuildInfo.currentPlatformKey();
            PackageBuildService.BuildTargetId hostTarget = switch (hostKey) {
                case "mac-arm64" -> PackageBuildService.BuildTargetId.MAC_ARM64_DMG;
                case "mac-x64" -> PackageBuildService.BuildTargetId.MAC_X64_DMG;
                case "win-x64" -> PackageBuildService.BuildTargetId.WIN_X64_EXE;
                default -> PackageBuildService.BuildTargetId.LINUX_X64_DEB;
            };
            assertTrue(inspection.targets().stream()
                    .anyMatch(t -> t.id() == hostTarget && t.localSupported()));
            assertTrue(inspection.targets().stream()
                    .anyMatch(t -> t.id() == PackageBuildService.BuildTargetId.CLOUD_GITHUB_ACTIONS && t.cloudWorkflow()));

            List<String> logs = new ArrayList<>();
            PackageBuildService.PackageBuildReport report = core.packager().buildPackages(
                    binding.id(),
                    "1.2.0",
                    List.of("新增一键打包", "优化动画流畅度"),
                    "1.0.0",
                    List.of("0.9.0"),
                    List.of(hostTarget, PackageBuildService.BuildTargetId.CLOUD_GITHUB_ACTIONS),
                    logs::add
            );

            assertEquals(1, report.localResults().size());
            PackageBuildService.LocalBuildResult local = report.localResults().get(0);
            assertTrue(local.success());
            assertNotNull(local.artifactPath());
            assertTrue(Files.isRegularFile(local.artifactPath()));
            assertEquals(ReleasePublishService.computeSha256(local.artifactPath()), local.sha256());
            assertTrue(local.sizeBytes() > 0);
            assertFalse(logs.isEmpty());

            assertNotNull(report.cloudResult());
            assertTrue(report.cloudResult().triggered());
            assertTrue(report.cloudResult().actionsUrl().contains("/actions/workflows/release.yml"));
            assertEquals("Bearer ghp_BuildWorkflowToken123", lastDispatchAuth.get());
            assertTrue(lastDispatchBody.get().contains("\"version\":\"1.2.0\""));
            assertTrue(lastDispatchBody.get().contains("新增一键打包|优化动画流畅度"));

            // Verify secret redaction when cloud dispatch fails
            returnWorkflow500.set(true);
            PackageBuildService.PackageBuildReport failCloud = core.packager().buildPackages(
                    binding.id(),
                    "1.2.0",
                    List.of(),
                    "",
                    List.of(),
                    List.of(PackageBuildService.BuildTargetId.CLOUD_GITHUB_ACTIONS),
                    null
            );
            assertNotNull(failCloud.cloudResult());
            assertFalse(failCloud.cloudResult().triggered());
            assertFalse(failCloud.cloudResult().message().contains("ghp_SecretTokenShouldRedact9999"));
        }
    }

    @Test
    void enforcesPrimaryOnlyLockForMirrorsAndOrdersIndependentClouds(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        GitCliAdapter git = new GitCliAdapter();

        Path repoDir = tempDir.resolve("workspace/demo-gov");
        Files.createDirectories(repoDir.resolve(".gitee/workflows"));
        Files.createDirectories(repoDir.resolve(".github/workflows"));
        assertTrue(git.runGit(repoDir, List.of("init", "-b", "main")).isSuccess());
        git.setLocalConfig(repoDir, "user.name", "Jonni");
        git.setLocalConfig(repoDir, "user.email", "jonni@suncall.dev");
        Files.writeString(repoDir.resolve(".gitee/workflows/build.yml"), "name: GiteeBuild\n");
        Files.writeString(repoDir.resolve(".github/workflows/release.yml"), "name: Release\n");
        assertTrue(git.runGit(repoDir, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(repoDir, List.of("commit", "-m", "init")).isSuccess());

        try (GitIdCoreService core = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            core.platformClients().setApiBaseOverride(PlatformType.GITHUB, baseUrl + "/github");
            AccountRecord giteeAcc = core.accounts().createAccount(
                    PlatformType.GITEE, "Gitee Main", "jonniyang", "jonni@suncall.dev",
                    AuthType.HTTPS_PAT, "", "gitee_pat_123".toCharArray());
            AccountRecord ghAcc = core.accounts().createAccount(
                    PlatformType.GITHUB, "GitHub Mirror", "Jonni-java", "jonni@suncall.dev",
                    AuthType.HTTPS_PAT, "", "ghp_BuildWorkflowToken123".toCharArray());

            BindingRecord binding = core.bindings().bindRepository(repoDir, giteeAcc.id(), false, false);
            core.distribution().addTarget(
                    binding.id(), giteeAcc.id(), "origin", "https://gitee.com/jonniyang/demo.git",
                    DistributionTargetRecord.Role.PRIMARY, false);
            var ghTarget = core.distribution().addTarget(
                    binding.id(), ghAcc.id(), "GitHub", "https://github.com/Jonni-java/demo.git",
                    DistributionTargetRecord.Role.MIRROR, false);
            core.packager().setGithubCoordinateOverride(ghTarget.id(), new RepoCoordinate(
                    PlatformType.GITHUB, "github.com", "Jonni-java", "demo",
                    baseUrl + "/github", "https://github.com"));

            // 1. Primary (Gitee) + Mirror (GitHub) -> primaryOnlyLocked = true, GitHub cloud disabled
            PackageBuildService.ProjectBuildInspection locked = core.packager().inspectBuildOptions(binding.id());
            assertTrue(locked.primaryOnlyLocked());
            assertEquals("Gitee", locked.primaryPlatformName());
            var giteeCloud = locked.targets().stream()
                    .filter(t -> t.id() == PackageBuildService.BuildTargetId.CLOUD_GITEE_GO)
                    .findFirst().orElseThrow();
            var ghCloudLocked = locked.targets().stream()
                    .filter(t -> t.id() == PackageBuildService.BuildTargetId.CLOUD_GITHUB_ACTIONS)
                    .findFirst().orElseThrow();
            assertTrue(giteeCloud.selectable());
            assertFalse(ghCloudLocked.selectable());

            PackageBuildService.PackageBuildReport blockedReport = core.packager().buildPackages(
                    binding.id(), "1.0.0", List.of(), "", List.of(),
                    List.of(PackageBuildService.BuildTargetId.CLOUD_GITHUB_ACTIONS), null);
            assertNotNull(blockedReport.cloudResult());
            assertFalse(blockedReport.cloudResult().triggered());
            assertTrue(blockedReport.cloudResult().message().contains("镜像备份"));

            // 2. Switch GitHub to INDEPENDENT -> primaryOnlyLocked = false, Gitee Go first and both selectable
            core.distribution().updateTargetRole(
                    binding.id(), ghTarget.id(), DistributionTargetRecord.Role.INDEPENDENT);
            PackageBuildService.ProjectBuildInspection free = core.packager().inspectBuildOptions(binding.id());
            assertFalse(free.primaryOnlyLocked());
            List<PackageBuildService.BuildTargetId> cloudIds = free.targets().stream()
                    .filter(PackageBuildService.BuildTargetOption::cloudWorkflow)
                    .map(PackageBuildService.BuildTargetOption::id)
                    .toList();
            assertEquals(List.of(
                    PackageBuildService.BuildTargetId.CLOUD_GITEE_GO,
                    PackageBuildService.BuildTargetId.CLOUD_GITHUB_ACTIONS), cloudIds);
            assertTrue(free.targets().stream()
                    .filter(PackageBuildService.BuildTargetOption::cloudWorkflow)
                    .allMatch(PackageBuildService.BuildTargetOption::selectable));
        }
    }

    private static void respondJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
