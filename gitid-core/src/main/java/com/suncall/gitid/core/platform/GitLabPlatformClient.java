package com.suncall.gitid.core.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.suncall.gitid.core.model.PlatformType;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * GitLab API v4 adapter (supports multi-level groups and self-hosted GitLab).
 */
public final class GitLabPlatformClient extends AbstractHttpPlatformClient {

    public GitLabPlatformClient() {
        super();
    }

    public GitLabPlatformClient(HttpClient httpClient) {
        super(httpClient);
    }

    @Override
    public PlatformType platform() {
        return PlatformType.GITLAB;
    }

    @Override
    public String buildPrFetchRef(long number) {
        return "refs/merge-requests/" + number + "/head";
    }

    @Override
    public Optional<PlatformModels.PlatformUser> fetchCurrentUser(String apiBaseUrl, char[] token) throws IOException {
        String base = (apiBaseUrl == null || apiBaseUrl.isBlank()) ? "https://gitlab.com/api/v4" : apiBaseUrl;
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        JsonNode root = sendJson("GET", base + "/user", authHeaders(token), null);
        String username = text(root, "username", "login");
        if (username.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new PlatformModels.PlatformUser(username, text(root, "name", "username"), text(root, "email")));
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> listPullRequests(
            RepoCoordinate repo, char[] token) {
        String url = trimBase(repo, null) + "/projects/" + projectId(repo) + "/merge_requests?state=opened&per_page=30";
        try {
            JsonNode root = sendJson("GET", url, authHeaders(token), null);
            List<PlatformModels.PlatformInboxItem> items = new ArrayList<>();
            for (JsonNode mr : arrayElements(root)) {
                long iid = number(mr, "iid", "id");
                items.add(new PlatformModels.PlatformInboxItem(
                        PlatformType.GITLAB,
                        PlatformModels.InboxItemType.PULL_REQUEST,
                        iid,
                        text(mr, "title"),
                        text(mr, "state"),
                        extractUserLogin(mr.get("author")),
                        text(mr, "source_branch"),
                        text(mr, "target_branch"),
                        buildPrFetchRef(iid),
                        text(mr, "web_url"),
                        text(mr, "updated_at", "created_at")
                ));
            }
            return PlatformModels.PlatformFetchOutcome.ok(items);
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), e.getMessage(), buildWebUrl(repo, PlatformModels.InboxItemType.PULL_REQUEST, 0));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> listIssues(
            RepoCoordinate repo, char[] token) {
        String url = trimBase(repo, null) + "/projects/" + projectId(repo) + "/issues?state=opened&per_page=30";
        try {
            JsonNode root = sendJson("GET", url, authHeaders(token), null);
            List<PlatformModels.PlatformInboxItem> items = new ArrayList<>();
            for (JsonNode issue : arrayElements(root)) {
                long iid = number(issue, "iid", "id");
                items.add(new PlatformModels.PlatformInboxItem(
                        PlatformType.GITLAB,
                        PlatformModels.InboxItemType.ISSUE,
                        iid,
                        text(issue, "title"),
                        text(issue, "state"),
                        extractUserLogin(issue.get("author")),
                        "",
                        "",
                        "",
                        text(issue, "web_url"),
                        text(issue, "updated_at", "created_at")
                ));
            }
            return PlatformModels.PlatformFetchOutcome.ok(items);
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), e.getMessage(), buildWebUrl(repo, PlatformModels.InboxItemType.ISSUE, 0));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformComment>> listComments(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, char[] token) {
        String segment = type == PlatformModels.InboxItemType.PULL_REQUEST ? "/merge_requests/" : "/issues/";
        String url = trimBase(repo, null) + "/projects/" + projectId(repo) + segment + number + "/notes";
        try {
            JsonNode root = sendJson("GET", url, authHeaders(token), null);
            List<PlatformModels.PlatformComment> comments = new ArrayList<>();
            for (JsonNode note : arrayElements(root)) {
                comments.add(new PlatformModels.PlatformComment(
                        text(note, "id"),
                        extractUserLogin(note.get("author")),
                        text(note, "body"),
                        text(note, "created_at", "updated_at"),
                        buildWebUrl(repo, type, number)
                ));
            }
            return PlatformModels.PlatformFetchOutcome.ok(comments);
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), e.getMessage(), buildWebUrl(repo, type, number));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<PlatformModels.PlatformComment> postComment(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, String body, char[] token) {
        String segment = type == PlatformModels.InboxItemType.PULL_REQUEST ? "/merge_requests/" : "/issues/";
        String url = trimBase(repo, null) + "/projects/" + projectId(repo) + segment + number + "/notes";
        try {
            JsonNode note = sendJson("POST", url, authHeaders(token), Map.of("body", body));
            return PlatformModels.PlatformFetchOutcome.ok(new PlatformModels.PlatformComment(
                    text(note, "id"),
                    extractUserLogin(note.get("author")),
                    text(note, "body"),
                    text(note, "created_at", "updated_at"),
                    buildWebUrl(repo, type, number)
            ));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    null, e.getMessage(), buildWebUrl(repo, type, number));
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<Boolean> closePullRequest(
            RepoCoordinate repo, long number, char[] token) {
        String url = trimBase(repo, null) + "/projects/" + projectId(repo) + "/merge_requests/" + number;
        try {
            sendJson("PUT", url, authHeaders(token), Map.of("state_event", "close"));
            return PlatformModels.PlatformFetchOutcome.ok(true);
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    false, e.getMessage(), buildWebUrl(repo, PlatformModels.InboxItemType.PULL_REQUEST, number));
        }
    }

    @Override
    public String buildWebUrl(RepoCoordinate repo, PlatformModels.InboxItemType type, long number) {
        String suffix = type == PlatformModels.InboxItemType.PULL_REQUEST ? "/-/merge_requests" : "/-/issues";
        if (number <= 0) {
            return repo.webBaseUrl() + "/" + repo.fullPath() + suffix;
        }
        return repo.webBaseUrl() + "/" + repo.fullPath() + suffix + "/" + number;
    }

    @Override
    public String buildReleaseWebUrl(RepoCoordinate repo, String tagName) {
        String base = repo.webBaseUrl() + "/" + repo.fullPath() + "/-/releases";
        if (tagName != null && !tagName.isBlank()) {
            return base + "/" + tagName.trim();
        }
        return base;
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<PlatformModels.CreatedRelease> createOrGetRelease(
            RepoCoordinate repo, PlatformModels.ReleaseRequest request, char[] token) {
        String webUrl = buildReleaseWebUrl(repo, request.tagName());
        String base = trimBase(repo, null);
        String proj = projectId(repo);
        Map<String, String> headers = authHeaders(token);
        try {
            try {
                JsonNode existing = sendJson("GET",
                        base + "/projects/" + proj + "/releases/" + encodePathSegment(request.tagName()),
                        headers, null);
                if (!text(existing, "tag_name").isBlank()) {
                    return PlatformModels.PlatformFetchOutcome.ok(new PlatformModels.CreatedRelease(
                            text(existing, "tag_name"),
                            text(existing, "tag_name"),
                            text(existing, "name", "tag_name"),
                            webUrl,
                            "",
                            true));
                }
            } catch (PlatformHttpException ex) {
                if (ex.statusCode() != 404) {
                    throw ex;
                }
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("tag_name", request.tagName());
            payload.put("name", (request.title() == null || request.title().isBlank()) ? request.tagName() : request.title().trim());
            payload.put("description", request.body() == null ? "" : request.body());
            if (request.targetCommitish() != null && !request.targetCommitish().isBlank()) {
                payload.put("ref", request.targetCommitish().trim());
            }
            JsonNode created = sendJson("POST", base + "/projects/" + proj + "/releases", headers, payload);
            String tag = text(created, "tag_name");
            if (tag.isBlank()) {
                tag = request.tagName();
            }
            return PlatformModels.PlatformFetchOutcome.ok(new PlatformModels.CreatedRelease(
                    tag,
                    tag,
                    text(created, "name", "tag_name"),
                    webUrl,
                    "",
                    false));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(null, e.getMessage(), webUrl);
        }
    }

    @Override
    public PlatformModels.PlatformFetchOutcome<PlatformModels.UploadedReleaseAsset> uploadReleaseAsset(
            RepoCoordinate repo, PlatformModels.CreatedRelease release, Path file, char[] token) {
        return PlatformModels.PlatformFetchOutcome.degraded(
                null,
                "GitLab 发行版附件建议通过网页或 Package Registry 挂载",
                buildReleaseWebUrl(repo, release == null ? "" : release.tagName()));
    }

    private static String projectId(RepoCoordinate repo) {
        return encodePathSegment(repo.owner() + "/" + repo.repoName());
    }

    private static Map<String, String> authHeaders(char[] token) {
        return Map.of("PRIVATE-TOKEN", tokenString(token));
    }
}
