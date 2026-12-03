package com.suncall.gitid.core.platform;

import com.suncall.gitid.core.model.PlatformType;

import java.io.IOException;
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

    default String buildPrFetchRef(long number) {
        return "refs/pull/" + number + "/head";
    }
}
