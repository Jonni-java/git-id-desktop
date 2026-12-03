package com.suncall.gitid.core.update;

import java.util.List;

/**
 * Result returned after checking Gitee/GitHub update sources against the running client version.
 */
public record UpdateCheckResult(
        UpdateStatus status,
        String currentVersion,
        String latestVersion,
        String minSupportedVersion,
        boolean forceUpdate,
        String sourceUsed,
        String releaseDate,
        List<String> changelog,
        String downloadUrl,
        String expectedSha256,
        String releasePageUrl,
        String message
) {
    public enum UpdateStatus {
        UP_TO_DATE,
        OPTIONAL_UPDATE,
        SKIPPED_VERSION,
        FORCE_UPDATE,
        NOT_CONFIGURED,
        CHECK_FAILED
    }
}
