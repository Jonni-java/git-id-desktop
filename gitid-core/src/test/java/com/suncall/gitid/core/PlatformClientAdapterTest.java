package com.suncall.gitid.core;

import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.platform.GitCodePlatformClient;
import com.suncall.gitid.core.platform.GitHubPlatformClient;
import com.suncall.gitid.core.platform.GitLabPlatformClient;
import com.suncall.gitid.core.platform.GiteaPlatformClient;
import com.suncall.gitid.core.platform.GiteePlatformClient;
import com.suncall.gitid.core.platform.PlatformClient;
import com.suncall.gitid.core.platform.PlatformModels;
import com.suncall.gitid.core.platform.RepoCoordinate;
import com.suncall.gitid.core.verify.IdentityVerifier;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlatformClientAdapterTest {

    private HttpServer server;
    private String baseUrl;
    private final Map<String, String> lastHeaders = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        server.createContext("/github/user", ex -> {
            lastHeaders.put("github-auth", ex.getRequestHeaders().getFirst("Authorization"));
            respondJson(ex, 200, "{\"login\":\"suncall-gh\",\"name\":\"Suncall GH\",\"email\":\"gh@suncall.dev\"}");
        });
        server.createContext("/github/repos/suncall/demo/pulls", ex ->
                respondJson(ex, 200, "[{\"number\":7,\"title\":\"Fix auth\",\"state\":\"open\",\"user\":{\"login\":\"alice\"},\"head\":{\"ref\":\"feat/auth\"},\"base\":{\"ref\":\"main\"},\"html_url\":\"https://github.com/suncall/demo/pull/7\",\"updated_at\":\"2026-11-30T10:00:00Z\"}]"));
        server.createContext("/github/repos/suncall/demo/issues", ex ->
                respondJson(ex, 200, "[{\"number\":7,\"title\":\"Fix auth\",\"pull_request\":{\"url\":\"x\"}},{\"number\":8,\"title\":\"Add docs\",\"state\":\"open\",\"user\":{\"login\":\"bob\"},\"html_url\":\"https://github.com/suncall/demo/issues/8\",\"updated_at\":\"2026-11-30T09:00:00Z\"}]"));
        server.createContext("/github/repos/suncall/demo/issues/8/comments", ex -> {
            if ("POST".equals(ex.getRequestMethod())) {
                respondJson(ex, 201, "{\"id\":99,\"user\":{\"login\":\"suncall-gh\"},\"body\":\"收到，马上补充文档\",\"created_at\":\"2026-11-30T10:05:00Z\",\"html_url\":\"https://github.com/suncall/demo/issues/8#issuecomment-99\"}");
            } else {
                respondJson(ex, 200, "[{\"id\":98,\"user\":{\"login\":\"bob\"},\"body\":\"请补充安装步骤\",\"created_at\":\"2026-11-30T09:30:00Z\"}]");
            }
        });
        server.createContext("/github/repos/suncall/demo/pulls/7", ex ->
                respondJson(ex, 200, "{\"number\":7,\"state\":\"closed\"}"));

        server.createContext("/gitlab/api/v4/user", ex -> {
            lastHeaders.put("gitlab-token", ex.getRequestHeaders().getFirst("PRIVATE-TOKEN"));
            respondJson(ex, 200, "{\"username\":\"suncall-gl\",\"name\":\"GL User\",\"email\":\"gl@suncall.dev\"}");
        });
        server.createContext("/gitlab/api/v4/projects/", ex -> {
            String path = ex.getRequestURI().getPath();
            if (path.endsWith("/merge_requests")) {
                respondJson(ex, 200, "[{\"iid\":12,\"title\":\"GitLab MR\",\"state\":\"opened\",\"author\":{\"username\":\"dev1\"},\"source_branch\":\"fix\",\"target_branch\":\"main\",\"web_url\":\"https://gitlab.com/org/sub/demo/-/merge_requests/12\",\"updated_at\":\"2026-11-30T08:00:00Z\"}]");
            } else if (path.endsWith("/notes")) {
                respondJson(ex, 200, "[{\"id\":1,\"author\":{\"username\":\"dev1\"},\"body\":\"请看下这个 MR\"}]");
            } else {
                respondJson(ex, 200, "[]");
            }
        });

        server.createContext("/gitee/api/v5/user", ex ->
                respondJson(ex, 200, "{\"login\":\"suncall-gitee\",\"name\":\"Gitee User\",\"email\":\"ge@suncall.dev\"}"));
        server.createContext("/gitee/api/v5/repos/suncall/demo/pulls", ex ->
                respondJson(ex, 200, "[{\"number\":3,\"title\":\"Gitee PR\",\"state\":\"open\",\"user\":{\"login\":\"u1\"},\"head\":{\"ref\":\"dev\"},\"base\":{\"ref\":\"master\"},\"html_url\":\"https://gitee.com/suncall/demo/pulls/3\",\"updated_at\":\"2026-11-30T07:00:00Z\"}]"));

        server.createContext("/gitea/api/v1/user", ex -> {
            lastHeaders.put("gitea-auth", ex.getRequestHeaders().getFirst("Authorization"));
            respondJson(ex, 200, "{\"login\":\"suncall-gitea\",\"full_name\":\"Gitea Admin\",\"email\":\"ga@company.local\"}");
        });

        server.createContext("/gitcode-down/api/v5/repos/suncall/demo/pulls", ex ->
                respondJson(ex, 503, "{\"message\":\"upstream gateway overloaded token=ghp_SecretMustRedact99999999\"}"));
        server.createContext("/gitcode-down/api/v5/repos/suncall/demo/issues", ex ->
                respondJson(ex, 200, "not-a-valid-json-array"));

        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void parsesCoordinatesAcrossPlatformsAndSubgroups() {
        RepoCoordinate gh = RepoCoordinate.parse(PlatformType.GITHUB, "git@gitid-github-1234:suncall/demo.git", null);
        assertEquals("github.com", gh.host());
        assertEquals("suncall", gh.owner());
        assertEquals("demo", gh.repoName());
        assertEquals("https://api.github.com", gh.apiBaseUrl());

        RepoCoordinate gl = RepoCoordinate.parse(
                PlatformType.GITLAB, "https://gitlab.example.com/team/sub/repo.git", null);
        assertEquals("gitlab.example.com", gl.host());
        assertEquals("team/sub", gl.owner());
        assertEquals("repo", gl.repoName());
        assertEquals("https://gitlab.example.com/api/v4", gl.apiBaseUrl());

        RepoCoordinate gitea = RepoCoordinate.parse(
                PlatformType.GITEA, "ssh://git@git.company.local:3000/core/app.git", null);
        assertEquals("git.company.local:3000", gitea.host());
        assertEquals("https://git.company.local:3000/api/v1", gitea.apiBaseUrl());
    }

    @Test
    void supportsAllStandardPlatformOperationsAndDualIdentityVerification() throws Exception {
        GitHubPlatformClient github = new GitHubPlatformClient();
        Optional<PlatformModels.PlatformUser> ghUser = github.fetchCurrentUser(
                baseUrl + "/github", "ghp_MyTestToken123456".toCharArray());
        assertTrue(ghUser.isPresent());
        assertEquals("suncall-gh", ghUser.get().username());
        assertEquals("Bearer ghp_MyTestToken123456", lastHeaders.get("github-auth"));

        // Verify integration with IdentityVerifier
        AccountRecord ghAccount = new AccountRecord(
                "acc-1", PlatformType.GITHUB, "GitHub 工作", "suncall-gh", "gh@suncall.dev",
                AuthType.SSH, "account:acc-1", "gitid-github-1", "", true, "2026-11-30T00:00:00Z");
        IdentityVerifier verifier = new IdentityVerifier();
        IdentityVerifier.VerificationResult vRes = verifier.verifyAccount(
                ghAccount,
                acc -> new GitCliAdapter.CommandResult(1, "", "Hi suncall-gh! You've successfully authenticated"),
                acc -> github.fetchCurrentUser(baseUrl + "/github", "ghp_MyTestToken123456".toCharArray())
                        .map(PlatformModels.PlatformUser::username));
        assertTrue(vRes.matched());

        RepoCoordinate ghRepo = RepoCoordinate.parse(
                PlatformType.GITHUB, "git@github.com:suncall/demo.git", baseUrl + "/github");
        var prs = github.listPullRequests(ghRepo, "ghp_MyTestToken123456".toCharArray());
        assertFalse(prs.degraded());
        assertEquals(1, prs.data().size());
        assertEquals("refs/pull/7/head", prs.data().get(0).prFetchRef());

        // Issues endpoint must filter out PR items that include `pull_request`
        var issues = github.listIssues(ghRepo, "ghp_MyTestToken123456".toCharArray());
        assertEquals(1, issues.data().size());
        assertEquals(8L, issues.data().get(0).number());

        var posted = github.postComment(
                ghRepo, PlatformModels.InboxItemType.ISSUE, 8L, "收到，马上补充文档", "ghp_MyTestToken123456".toCharArray());
        assertFalse(posted.degraded());
        assertEquals("收到，马上补充文档", posted.data().body());

        var closed = github.closePullRequest(ghRepo, 7L, "ghp_MyTestToken123456".toCharArray());
        assertFalse(closed.degraded());
        assertTrue(closed.data());

        // GitLab
        GitLabPlatformClient gitlab = new GitLabPlatformClient();
        assertEquals("suncall-gl", gitlab.fetchCurrentUser(
                baseUrl + "/gitlab/api/v4", "glpat-abcdef123456".toCharArray()).orElseThrow().username());
        assertEquals("glpat-abcdef123456", lastHeaders.get("gitlab-token"));
        RepoCoordinate glRepo = RepoCoordinate.parse(
                PlatformType.GITLAB, "https://gitlab.com/org/sub/demo.git", baseUrl + "/gitlab/api/v4");
        var mrs = gitlab.listPullRequests(glRepo, "glpat-abcdef123456".toCharArray());
        assertEquals(1, mrs.data().size());
        assertEquals("refs/merge-requests/12/head", mrs.data().get(0).prFetchRef());

        // Gitee & Gitea
        GiteePlatformClient gitee = new GiteePlatformClient();
        RepoCoordinate geRepo = RepoCoordinate.parse(
                PlatformType.GITEE, "git@gitee.com:suncall/demo.git", baseUrl + "/gitee/api/v5");
        assertEquals(1, gitee.listPullRequests(geRepo, "gitee-token-1".toCharArray()).data().size());

        GiteaPlatformClient gitea = new GiteaPlatformClient();
        assertEquals("suncall-gitea", gitea.fetchCurrentUser(
                baseUrl + "/gitea/api/v1", "gitea-tok".toCharArray()).orElseThrow().username());
        assertEquals("token gitea-tok", lastHeaders.get("gitea-auth"));
    }

    @Test
    void gitCodeDegradesGracefullyWithoutLeakingSecretsOnApiErrors() {
        PlatformClient gitCode = new GitCodePlatformClient();
        RepoCoordinate repo = RepoCoordinate.parse(
                PlatformType.GITCODE, "git@gitcode.com:suncall/demo.git", baseUrl + "/gitcode-down/api/v5");

        var prOutcome = gitCode.listPullRequests(repo, "gitcode-secret-tok".toCharArray());
        assertTrue(prOutcome.degraded());
        assertTrue(prOutcome.fallbackWebUrl().contains("gitcode.com/suncall/demo"));
        assertTrue(prOutcome.warningMessage().contains("降级为网页查看"));
        assertFalse(prOutcome.warningMessage().contains("ghp_SecretMustRedact99999999"));
        assertFalse(prOutcome.warningMessage().contains("gitcode-secret-tok"));

        var issueOutcome = gitCode.listIssues(repo, "gitcode-secret-tok".toCharArray());
        assertTrue(issueOutcome.degraded());
        assertTrue(issueOutcome.fallbackWebUrl().contains("gitcode.com/suncall/demo/issues"));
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
