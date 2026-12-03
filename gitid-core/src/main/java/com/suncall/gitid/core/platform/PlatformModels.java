package com.suncall.gitid.core.platform;

import com.suncall.gitid.core.model.PlatformType;

/**
 * Shared DTOs for platform API verification, PR/Issue inbox items, comments, and graceful degradation.
 */
public final class PlatformModels {

    private PlatformModels() {
    }

    public enum InboxItemType {
        PULL_REQUEST,
        ISSUE
    }

    public record PlatformUser(String username, String displayName, String email) {
    }

    public record PlatformInboxItem(
            PlatformType platform,
            InboxItemType type,
            long number,
            String title,
            String state,
            String author,
            String sourceBranch,
            String targetBranch,
            String prFetchRef,
            String webUrl,
            String updatedAt
    ) {
    }

    public record PlatformComment(
            String id,
            String author,
            String body,
            String createdAt,
            String webUrl
    ) {
    }

    public record ReleaseRequest(
            String tagName,
            String targetCommitish,
            String title,
            String body,
            boolean prerelease
    ) {
    }

    public record CreatedRelease(
            String id,
            String tagName,
            String title,
            String htmlUrl,
            String uploadUrl,
            boolean reusedExisting
    ) {
    }

    public record UploadedReleaseAsset(
            String name,
            String downloadUrl,
            long sizeBytes
    ) {
    }

    public record PlatformFetchOutcome<T>(
            boolean degraded,
            T data,
            String warningMessage,
            String fallbackWebUrl
    ) {
        public static <T> PlatformFetchOutcome<T> ok(T data) {
            return new PlatformFetchOutcome<>(false, data, null, null);
        }

        public static <T> PlatformFetchOutcome<T> degraded(T fallbackData, String warningMessage, String fallbackWebUrl) {
            return new PlatformFetchOutcome<>(true, fallbackData, warningMessage, fallbackWebUrl);
        }
    }
}
