package com.suncall.gitid.core;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.inbox.InboxModels;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.platform.PlatformModels;
import com.suncall.gitid.core.platform.RepoCoordinate;
import com.suncall.gitid.core.security.InMemoryCredentialVault;
import com.suncall.gitid.core.storage.AppPaths;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InboxServiceIntegrationTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastCommentAuth = new AtomicReference<>();
    private final AtomicReference<String> lastCommentBody = new AtomicReference<>();
    private final AtomicBoolean prClosed = new AtomicBoolean(false);

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        server.createContext("/github/repos/suncall/open-repo/pulls", ex -> {
            if ("PATCH".equals(ex.getRequestMethod())) {
                prClosed.set(true);
                respondJson(ex, 200, "{\"number\":42,\"state\":\"closed\"}");
            } else {
                respondJson(ex, 200, "[{\"number\":42,\"title\":\"feat: add dark theme\",\"state\":\"open\",\"user\":{\"login\":\"ext-contrib\"},\"head\":{\"ref\":\"feat/dark\"},\"base\":{\"ref\":\"main\"},\"html_url\":\"https://github.com/suncall/open-repo/pull/42\",\"updated_at\":\"2026-11-30T12:00:00Z\"}]");
            }
        });
        server.createContext("/github/repos/suncall/open-repo/issues", ex ->
                respondJson(ex, 200, "[]"));
        server.createContext("/github/repos/suncall/open-repo/issues/42/comments", ex -> {
            if ("POST".equals(ex.getRequestMethod())) {
                lastCommentAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
                String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                lastCommentBody.set(req);
                respondJson(ex, 201, "{\"id\":501,\"user\":{\"login\":\"gh-owner\"},\"body\":\"已合入并同步全部镜像，感谢贡献！\",\"created_at\":\"2026-11-30T12:10:00Z\",\"html_url\":\"https://github.com/suncall/open-repo/pull/42#issuecomment-501\"}");
            } else {
                respondJson(ex, 200, "[{\"id\":500,\"user\":{\"login\":\"ext-contrib\"},\"body\":\"请帮忙看看\",\"created_at\":\"2026-11-30T11:50:00Z\"}]");
            }
        });

        server.createContext("/gitcode/api/v5/repos/suncall/open-repo/pulls", ex ->
                respondJson(ex, 503, "{\"error\":\"temporarily unavailable\"}"));
        server.createContext("/gitcode/api/v5/repos/suncall/open-repo/issues", ex ->
                respondJson(ex, 503, "{\"error\":\"temporarily unavailable\"}"));

        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void aggregatesInboxRepliesWithIsolatedAccountAndMergesPrPreservingAuthor(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        GitCliAdapter git = new GitCliAdapter();

        Path githubBare = tempDir.resolve("remotes/github-bare.git");
        Path gitcodeBare = tempDir.resolve("remotes/gitcode-bare.git");
        Files.createDirectories(githubBare);
        Files.createDirectories(gitcodeBare);
        assertTrue(git.runGit(githubBare, List.of("init", "--bare")).isSuccess());
        assertTrue(git.runGit(gitcodeBare, List.of("init", "--bare")).isSuccess());

        Path localRepo = tempDir.resolve("work/open-repo");
        Files.createDirectories(localRepo);
        assertTrue(git.runGit(localRepo, List.of("init", "-b", "main")).isSuccess());
        git.setLocalConfig(localRepo, "user.name", "gh-owner");
        git.setLocalConfig(localRepo, "user.email", "owner@suncall.dev");
        Files.writeString(localRepo.resolve("README.md"), "base\n");
        assertTrue(git.runGit(localRepo, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(localRepo, List.of("commit", "-m", "base commit")).isSuccess());
        git.addRemote(localRepo, "origin", githubBare.toString());
        assertTrue(git.runGit(localRepo, List.of("push", "origin", "main")).isSuccess());

        // Simulate external contributor submitting PR #42 -> pushed to refs/pull/42/head on githubBare
        Path contribClone = tempDir.resolve("contrib-clone");
        assertTrue(git.runGit(tempDir, List.of("clone", githubBare.toString(), contribClone.toString())).isSuccess());
        assertTrue(git.runGit(contribClone, List.of("checkout", "-b", "feat/dark")).isSuccess());
        git.setLocalConfig(contribClone, "user.name", "External Contributor");
        git.setLocalConfig(contribClone, "user.email", "contrib@example.com");
        Files.writeString(contribClone.resolve("DARK_THEME.txt"), "contributor dark theme\n");
        assertTrue(git.runGit(contribClone, List.of("add", ".")).isSuccess());
        assertTrue(git.runGit(contribClone, List.of("commit", "-m", "feat: add dark theme")).isSuccess());
        assertTrue(git.runGit(contribClone, List.of("push", "origin", "HEAD:refs/pull/42/head")).isSuccess());

        try (GitIdCoreService core = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            core.platformClients().setApiBaseOverride(PlatformType.GITHUB, baseUrl + "/github");
            core.platformClients().setApiBaseOverride(PlatformType.GITCODE, baseUrl + "/gitcode/api/v5");

            AccountRecord ghAccount = core.accounts().createAccount(
                    PlatformType.GITHUB, "GitHub 开源主号", "gh-owner", "owner@suncall.dev",
                    AuthType.SSH, "", "ghp_IsolatedGhToken777".toCharArray());
            AccountRecord gcAccount = core.accounts().createAccount(
                    PlatformType.GITCODE, "GitCode 镜像号", "gc-mirror", "gc@suncall.dev",
                    AuthType.SSH, "", "gitcode_tok_888".toCharArray());

            BindingRecord binding = core.bindings().bindRepository(localRepo, ghAccount.id(), false, true);
            var ghTarget = core.distribution().addTarget(
                    binding.id(), ghAccount.id(), "origin", githubBare.toString(),
                    DistributionTargetRecord.Role.PRIMARY, false);
            var gcTarget = core.distribution().addTarget(
                    binding.id(), gcAccount.id(), "gitcode", gitcodeBare.toString(),
                    DistributionTargetRecord.Role.MIRROR, true);

            core.inbox().setRepoCoordinateOverride(ghTarget.id(), new RepoCoordinate(
                    PlatformType.GITHUB, "github.com", "suncall", "open-repo",
                    baseUrl + "/github", "https://github.com"));
            core.inbox().setRepoCoordinateOverride(gcTarget.id(), new RepoCoordinate(
                    PlatformType.GITCODE, "gitcode.com", "suncall", "open-repo",
                    baseUrl + "/gitcode/api/v5", "https://gitcode.com"));

            // 1. Fetch inbox across both platforms -> GitHub returns PR #42, GitCode records graceful degradation
            InboxModels.InboxSyncResult sync = core.inbox().fetchProjectInbox(binding.id());
            assertEquals(1, sync.entries().size());
            assertEquals(42L, sync.entries().get(0).item().number());
            assertEquals(1, sync.degradations().size());
            assertEquals(PlatformType.GITCODE, sync.degradations().get(0).platform());
            assertTrue(sync.degradations().get(0).fallbackWebUrl().contains("gitcode.com/suncall/open-repo"));

            // 2. Reply using GitHub account's isolated token
            var reply = core.inbox().replyComment(
                    binding.id(), ghTarget.id(), PlatformModels.InboxItemType.PULL_REQUEST,
                    42L, "感谢提交，准备本地合并测试！");
            assertFalse(reply.degraded());
            assertEquals("Bearer ghp_IsolatedGhToken777", lastCommentAuth.get());
            assertTrue(lastCommentBody.get().contains("感谢提交"));

            // 3. Guard: dirty working tree blocks local merge safely
            Files.writeString(localRepo.resolve("UNCOMMITTED.txt"), "dirty work");
            InboxModels.LocalMergeResult blockedDirty = core.inbox().pullAndMergePrLocally(
                    binding.id(), ghTarget.id(), 42L, InboxModels.LocalMergeMode.MERGE_INTO_CURRENT);
            assertFalse(blockedDirty.success());
            assertFalse(blockedDirty.merged());
            Files.deleteIfExists(localRepo.resolve("UNCOMMITTED.txt"));

            // 4. Clean working tree: pull & merge --no-ff preserving original author signature
            InboxModels.LocalMergeResult merged = core.inbox().pullAndMergePrLocally(
                    binding.id(), ghTarget.id(), 42L, InboxModels.LocalMergeMode.MERGE_INTO_CURRENT);
            assertTrue(merged.success());
            assertTrue(merged.merged());
            assertEquals("main", merged.targetBranch());
            assertTrue(Files.exists(localRepo.resolve("DARK_THEME.txt")));

            var logRes = git.runGit(localRepo, List.of("log", "-n", "3", "--format=%an <%ae>"));
            assertTrue(logRes.stdout().contains("External Contributor <contrib@example.com>"));

            // 5. Thank contributor & close original PR, plus verify JSON facade works
            var closed = core.inbox().closePullRequest(
                    binding.id(), ghTarget.id(), 42L, "已合入并同步全部镜像，感谢贡献！");
            assertFalse(closed.degraded());
            assertTrue(closed.data());
            assertTrue(prClosed.get());

            assertTrue(core.fetchAllInboxJson().contains("feat: add dark theme"));
            assertTrue(core.listDistributionTargetsJson(binding.id()).contains("gitcode"));
        }
    }

    private static void respondJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
