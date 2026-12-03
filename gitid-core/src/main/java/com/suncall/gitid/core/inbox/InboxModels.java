package com.suncall.gitid.core.inbox;

import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.platform.PlatformModels;

import java.util.List;

/**
 * DTOs for unified multi-platform PR / Issue inbox and local merge workflow (P1-20).
 */
public final class InboxModels {

    private InboxModels() {
    }

    public record ProjectInboxEntry(
            String bindingId,
            String targetId,
            String accountId,
            String accountLabel,
            String remoteName,
            DistributionTargetRecord.Role targetRole,
            PlatformModels.PlatformInboxItem item
    ) {
    }

    public record PlatformDegradationNotice(
            String targetId,
            PlatformType platform,
            String remoteName,
            String reason,
            String fallbackWebUrl
    ) {
    }

    public record InboxSyncResult(
            List<ProjectInboxEntry> entries,
            List<PlatformDegradationNotice> degradations
    ) {
    }

    public enum LocalMergeMode {
        PREVIEW_BRANCH_ONLY,
        MERGE_INTO_CURRENT
    }

    public record LocalMergeResult(
            boolean success,
            String reviewBranch,
            String targetBranch,
            boolean merged,
            String message,
            String suggestedNextStep
    ) {
    }
}
