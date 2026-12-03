package com.suncall.gitid.core.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.suncall.gitid.core.model.PlatformType;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * GitHub REST API v3 adapter.
 */
public final class GitHubPlatformClient extends AbstractHttpPlatformClient {

    public GitHubPlatformClient() {
        super();
    }

    public GitHubPlatformClient(HttpClient httpClient) {
        super(httpClient);
    }

    @Override
    public PlatformType platform() {
        return PlatformType.GITHUB;
    }

    @Override
    public Optional<PlatformModels.PlatformUser> fetchCurrentUser(String apiBaseUrl, char[] token) throws IOException {
        String base = (apiBaseUrl == null || apiBaseUrl.isBlank()) ? "https://api.github.com" : apiBaseUrl;
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        JsonNode root = sendJson("GET", base + "/user", authHeaders(token), null);
        String login = text(root, "login");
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
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardPullRequests(root));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), e.getMessage(), buildWebUrl(repo, PlatformModels.InboxItemType.PULL_REQUEST, 0));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> listIssues(
            RepoCoordinate repo, char[] token) {
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo) + "/issues?state=open&per_page=30";
        try {
            JsonNode root = sendJson("GET", url, authHeaders(token), null);
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardIssues(root, true));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), e.getMessage(), buildWebUrl(repo, PlatformModels.InboxItemType.ISSUE, 0));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformComment>> listComments(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, char[] token) {
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo) + "/issues/" + number + "/comments";
        try {
            JsonNode root = sendJson("GET", url, authHeaders(token), null);
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardComments(root));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), e.getMessage(), buildWebUrl(repo, type, number));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<PlatformModels.PlatformComment> postComment(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, String body, char[] token) {
        String url = trimBase(repo, null) + "/repos/" + encodeRepoPath(repo) + "/issues/" + number + "/comments";
        try {
            JsonNode root = sendJson("POST", url, authHeaders(token), Map.of("body", body));
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardComment(root));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    null, e.getMessage(), buildWebUrl(repo, type, number));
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
                    false, e.getMessage(), buildWebUrl(repo, PlatformModels.InboxItemType.PULL_REQUEST, number));
        }
    }

    @Override
    public String buildWebUrl(RepoCoordinate repo, PlatformModels.InboxItemType type, long number) {
        String suffix = type == PlatformModels.InboxItemType.PULL_REQUEST ? "/pulls" : "/issues";
        if (number <= 0) {
            return repo.webBaseUrl() + "/" + repo.fullPath() + suffix;
        }
        String single = type == PlatformModels.InboxItemType.PULL_REQUEST ? "/pull/" : "/issues/";
        return repo.webBaseUrl() + "/" + repo.fullPath() + single + number;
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
                    buildStandardReleasePayload(request, null));
            return PlatformModels.PlatformFetchOutcome.ok(
                    parseCreatedRelease(created, request.tagName(), request.title(), webUrl, false));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(null, e.getMessage(), webUrl);
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<PlatformModels.UploadedReleaseAsset> uploadReleaseAsset(
            RepoCoordinate repo, PlatformModels.CreatedRelease release, Path file, char[] token) {
        String webUrl = buildReleaseWebUrl(repo, release.tagName());
        String fileName = file.getFileName().toString();
        long size = safeFileSize(file);
        String base = trimBase(repo, null);
        Map<String, String> headers = authHeaders(token);
        String uploadBase = resolveGithubUploadEndpoint(repo, release, base);
        String uploadUrl = uploadBase + (uploadBase.contains("?") ? "&" : "?") + "name=" + encodePathSegment(fileName);
        try {
            try {
                JsonNode res = sendBinaryUpload(uploadUrl, headers, file, "application/octet-stream");
                String dl = text(res, "browser_download_url");
                if (dl.isBlank()) {
                    dl = repo.webBaseUrl() + "/" + repo.fullPath() + "/releases/download/"
                            + encodePathSegment(release.tagName()) + "/" + encodePathSegment(fileName);
                }
                return PlatformModels.PlatformFetchOutcome.ok(
                        new PlatformModels.UploadedReleaseAsset(fileName, dl, size));
            } catch (PlatformHttpException ex) {
                if (ex.statusCode() == 422 && !release.id().isBlank()) {
                    JsonNode assets = sendJson("GET",
                            base + "/repos/" + encodeRepoPath(repo) + "/releases/"
                                    + encodePathSegment(release.id()) + "/assets",
                            headers, null);
                    for (JsonNode asset : arrayElements(assets)) {
                        if (fileName.equals(text(asset, "name"))) {
                            String dl = text(asset, "browser_download_url");
                            return PlatformModels.PlatformFetchOutcome.ok(
                                    new PlatformModels.UploadedReleaseAsset(fileName, dl, size));
                        }
                    }
                }
                throw ex;
            }
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(null, e.getMessage(), webUrl);
        }
    }

    private static String resolveGithubUploadEndpoint(
            RepoCoordinate repo, PlatformModels.CreatedRelease release, String apiBase) {
        String raw = release.uploadUrl();
        if (raw != null && !raw.isBlank()) {
            int templateIdx = raw.indexOf('{');
            return templateIdx >= 0 ? raw.substring(0, templateIdx) : raw.trim();
        }
        String prefix = "https://api.github.com".equalsIgnoreCase(apiBase)
                ? "https://uploads.github.com"
                : apiBase;
        return prefix + "/repos/" + encodeRepoPath(repo) + "/releases/" + encodePathSegment(release.id()) + "/assets";
    }

    public PlatformModels.PlatformFetchOutcome<String> triggerWorkflowDispatch(
            RepoCoordinate repo,
            String workflowFile,
            String ref,
            Map<String, String> inputs,
            char[] token) {
        String base = trimBase(repo, null);
        String wf = (workflowFile == null || workflowFile.isBlank()) ? "release.yml" : workflowFile.trim();
        String branchRef = (ref == null || ref.isBlank()) ? "main" : ref.trim();
        String url = base + "/repos/" + encodeRepoPath(repo)
                + "/actions/workflows/" + encodePathSegment(wf) + "/dispatches";
        String actionsUrl = repo.webBaseUrl() + "/" + repo.fullPath() + "/actions/workflows/" + wf;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ref", branchRef);
        body.put("inputs", inputs == null ? Map.of() : inputs);
        try {
            sendJson("POST", url, authHeaders(token), body);
            return PlatformModels.PlatformFetchOutcome.ok(actionsUrl);
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    null,
                    e.getMessage(),
                    repo.webBaseUrl() + "/" + repo.fullPath() + "/actions");
        }
    }

    private static Map<String, String> authHeaders(char[] token) {
        return Map.of(
                "Authorization", "Bearer " + tokenString(token),
                "X-GitHub-Api-Version", "2022-11-28"
        );
    }
}
