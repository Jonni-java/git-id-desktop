package com.suncall.gitid.core.platform;

import com.suncall.gitid.core.model.PlatformType;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Pluggable adapter contract for GitHub, GitLab, Gitee, GitCode, and self-hosted Gitea (P1-04).
 */
public interface PlatformClient {

    PlatformType platform();

    Optional<PlatformModels.PlatformUser> fetchCurrentUser(String apiBaseUrl, char[] token) throws IOException;

    PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> listPullRequests(
            RepoCoordinate repo, char[] token);

    PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> listIssues(
            RepoCoordinate repo, char[] token);

    PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformComment>> listComments(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, char[] token);

    PlatformModels.PlatformFetchOutcome<PlatformModels.PlatformComment> postComment(
            RepoCoordinate repo, PlatformModels.InboxItemType type, long number, String body, char[] token);

    PlatformModels.PlatformFetchOutcome<Boolean> closePullRequest(
            RepoCoordinate repo, long number, char[] token);

    String buildWebUrl(RepoCoordinate repo, PlatformModels.InboxItemType type, long number);

    default String buildReleaseWebUrl(RepoCoordinate repo, String tagName) {
        String base = repo.webBaseUrl() + "/" + repo.fullPath() + "/releases";
        if (tagName != null && !tagName.isBlank()) {
            return base + "/tag/" + tagName.trim();
        }
        return base;
    }

    default PlatformModels.PlatformFetchOutcome<PlatformModels.CreatedRelease> createOrGetRelease(
            RepoCoordinate repo, PlatformModels.ReleaseRequest request, char[] token) {
        return PlatformModels.PlatformFetchOutcome.degraded(
                null,
                platform().displayName() + " 暂不支持通过 API 创建发行版，请前往网页操作。",
                buildReleaseWebUrl(repo, request == null ? "" : request.tagName()));
    }

    default PlatformModels.PlatformFetchOutcome<PlatformModels.UploadedReleaseAsset> uploadReleaseAsset(
            RepoCoordinate repo, PlatformModels.CreatedRelease release, Path file, char[] token) {
        return PlatformModels.PlatformFetchOutcome.degraded(
                null,
                platform().displayName() + " 暂不支持通过 API 上传发行版附件，请前往网页上传。",
                buildReleaseWebUrl(repo, release == null ? "" : release.tagName()));
    }

    default String buildPrFetchRef(long number) {
        return "refs/pull/" + number + "/head";
    }
}
