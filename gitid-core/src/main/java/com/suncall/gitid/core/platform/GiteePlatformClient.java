package com.suncall.gitid.core.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.suncall.gitid.core.model.PlatformType;

import java.io.IOException;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Gitee API v5 adapter.
 */
public final class GiteePlatformClient extends AbstractHttpPlatformClient {

    public GiteePlatformClient() {
        super();
    }

    public GiteePlatformClient(HttpClient httpClient) {
        super(httpClient);
    }

    @Override
    public PlatformType platform() {
        return PlatformType.GITEE;
    }

    @Override
    public Optional<PlatformModels.PlatformUser> fetchCurrentUser(String apiBaseUrl, char[] token) throws IOException {
        String base = (apiBaseUrl == null || apiBaseUrl.isBlank()) ? "https://gitee.com/api/v5" : apiBaseUrl;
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
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardIssues(root, false));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), e.getMessage(), buildWebUrl(repo, PlatformModels.InboxItemType.ISSUE, 0));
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
            return PlatformModels.PlatformFetchOutcome.ok(parseStandardComments(root));
        } catch (Exception e) {
            return PlatformModels.PlatformFetchOutcome.degraded(
                    List.of(), e.getMessage(), buildWebUrl(repo, type, number));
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
        return repo.webBaseUrl() + "/" + repo.fullPath() + suffix + "/" + number;
    }

    private static Map<String, String> authHeaders(char[] token) {
        return Map.of("Authorization", "Bearer " + tokenString(token));
    }
}
