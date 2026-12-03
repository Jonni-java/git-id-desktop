package com.suncall.gitid.core.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.security.SecretRedactor;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * GitCode open API v5 adapter with automatic graceful degradation to direct web links on API fluctuation.
 */
public final class GitCodePlatformClient extends AbstractHttpPlatformClient {

    private static final String DEGRADED_REASON =
            "GitCode API 暂不可用或返回异常，已自动降级为网页查看（不影响 Git/SSH 推代码）";

    public GitCodePlatformClient() {
        super();
    }

    public GitCodePlatformClient(HttpClient httpClient) {
        super(httpClient);
    }

    @Override
    public PlatformType platform() {
        return PlatformType.GITCODE;
    }

    @Override
    public Optional<PlatformModels.PlatformUser> fetchCurrentUser(String apiBaseUrl, char[] token) throws IOException {
        String base = (apiBaseUrl == null || apiBaseUrl.isBlank()) ? "https://api.gitcode.com/api/v5" : apiBaseUrl;
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        JsonNode root = sendJson("GET", base + "/user", authHeaders(token), null);
        String login = text(root, "login", "username");
        if (login.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new PlatformModels.PlatformUser(login, text(root, "name", "login"), text(root, "email")));
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> listPullRequests(
            RepoCoordinate repo, char[] token) {
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo) + "/pulls?state=open&per_page=30";
        try {
            JsonNode root = sendJson("GET", url, authHeaders(token), null);
            if (!root.isArray()) {
                return degradedList(repo, PlatformModels.InboxItemType.PULL_REQUEST, 0, "GitCode PR 接口返回结构异常");
            }
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardPullRequests(root));
        } catch (Exception e) {
            return degradedList(repo, PlatformModels.InboxItemType.PULL_REQUEST, 0, e.getMessage());
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> listIssues(
            RepoCoordinate repo, char[] token) {
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo) + "/issues?state=open&per_page=30";
        try {
            JsonNode root = sendJson("GET", url, authHeaders(token), null);
            if (!root.isArray()) {
                return degradedList(repo, PlatformModels.InboxItemType.ISSUE, 0, "GitCode Issue 接口返回结构异常");
            }
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardIssues(root, false));
        } catch (Exception e) {
            return degradedList(repo, PlatformModels.InboxItemType.ISSUE, 0, e.getMessage());
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformComment>> listComments(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, char[] token) {
        String resource = type == PlatformModels.InboxItemType.PULL_REQUEST
                ? "/pulls/" + number + "/comments"
                : "/issues/" + number + "/comments";
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo) + resource;
        try {
            JsonNode root = sendJson("GET", url, authHeaders(token), null);
            if (!root.isArray()) {
                return PlatformModels.PlatformFetchOutcome.degraded(
                        List.of(), DEGRADED_REASON, buildWebUrl(repo, type, number));
            }
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardComments(root));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), DEGRADED_REASON + ": " + SecretRedactor.redact(e.getMessage()), buildWebUrl(repo, type, number));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<PlatformModels.PlatformComment> postComment(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, String body, char[] token) {
        String resource = type == PlatformModels.InboxItemType.PULL_REQUEST
                ? "/pulls/" + number + "/comments"
                : "/issues/" + number + "/comments";
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo) + resource;
        try {
            JsonNode root = sendJson("POST", url, authHeaders(token), Map.of("body", body));
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardComment(root));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    null, DEGRADED_REASON + ": " + SecretRedactor.redact(e.getMessage()), buildWebUrl(repo, type, number));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<Boolean> closePullRequest(
            RepoCoordinate repo, long number, char[] token) {
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo) + "/pulls/" + number;
        try {
            sendJson("PATCH", url, authHeaders(token), Map.of("state", "closed"));
            return PlatformModels.PlatformFetchOutcome.ok(true);
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    false, DEGRADED_REASON + ": " + SecretRedactor.redact(e.getMessage()),
                    buildWebUrl(repo, PlatformModels.InboxItemType.PULL_REQUEST, number));
        }
    }

    @Override
    public String buildWebUrl(RepoCoordinate repo, PlatformModels.InboxItemType type, long number) {
        String suffix = type == PlatformModels.InboxItemType.PULL_REQUEST ? "/merge_requests" : "/issues";
        if (number <= 0) {
            return repo.webBaseUrl() + "/" + repo.fullPath() + suffix;
        }
        return repo.webBaseUrl() + "/" + repo.fullPath() + suffix + "/" + number;
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<PlatformModels.CreatedRelease> createOrGetRelease(
            RepoCoordinate repo, PlatformModels.ReleaseRequest request, char[] token) {
        String webUrl = buildReleaseWebUrl(repo, request.tagName());
        String base = trimBase(repo, null);
        String repoPath = encodeRepoPath(repo);
        Map<String, String> headers = authHeaders(token);
        try {
            try {
                JsonNode existing = sendJson("GET",
                        base + "/repos/" + repoPath + "/releases/tags/" + encodePathSegment(request.tagName()),
                        headers, null);
                if (!text(existing, "id").isBlank()) {
                    return PlatformModels.PlatformFetchOutcome.ok(
                            parseCreatedRelease(existing, request.tagName(), request.title(), webUrl, true));
                }
            } catch (PlatformHttpException ex) {
                if (ex.statusCode() != 404) {
                    throw ex;
                }
            }
            JsonNode created = sendJson("POST",
                    base + "/repos/" + repoPath + "/releases",
                    headers,
                    buildStandardReleasePayload(request, "main"));
            return PlatformModels.PlatformFetchOutcome.ok(
                    parseCreatedRelease(created, request.tagName(), request.title(), webUrl, false));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    null,
                    "GitCode Release API 暂不可用，已降级为网页操作（" + SecretRedactor.redact(e.getMessage()) + "）",
                    webUrl);
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<PlatformModels.UploadedReleaseAsset> uploadReleaseAsset(
            RepoCoordinate repo, PlatformModels.CreatedRelease release, Path file, char[] token) {
        String webUrl = buildReleaseWebUrl(repo, release.tagName());
        String fileName = file.getFileName().toString();
        long size = safeFileSize(file);
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo)
                + "/releases/" + encodePathSegment(release.id()) + "/attach_files";
        try {
            JsonNode res = sendMultipartFileUpload(url, authHeaders(token), "file", file, Map.of());
            String dl = text(res, "browser_download_url", "download_url", "url");
            if (dl.isBlank()) {
                dl = repo.webBaseUrl() + "/" + repo.fullPath() + "/releases/download/"
                        + encodePathSegment(release.tagName()) + "/" + encodePathSegment(fileName);
            }
            return PlatformModels.PlatformFetchOutcome.ok(
                    new PlatformModels.UploadedReleaseAsset(fileName, dl, size));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    null,
                    "GitCode 附件上传已降级，请前往网页端手动补充附件（" + SecretRedactor.redact(e.getMessage()) + "）",
                    webUrl);
        }
    }

    private PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> degradedList(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, String detail) {
        String msg = detail == null || detail.isBlank()
                ? DEGRADED_REASON
                : DEGRADED_REASON + "（" + SecretRedactor.redact(detail) + "）";
        return PlatformModels.PlatformFetchOutcome.degraded(List.of(), msg, buildWebUrl(repo, type, number));
    }

    private static Map<String, String> authHeaders(char[] token) {
        String raw = tokenString(token);
        return Map.of(
                "Authorization", "Bearer " + raw,
                "PRIVATE-TOKEN", raw
        );
    }
}
