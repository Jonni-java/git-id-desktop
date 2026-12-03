package com.suncall.gitid.core.model;

/**
 * Entry in a project's 1-Primary-N-Targets multi-platform distribution plan.
 */
public record DistributionTargetRecord(
        String id,
        String bindingId,
        String accountId,
        String remoteName,
        String remoteUrl,
        Role role,
        int sortOrder
) {
    public enum Role {
        PRIMARY,
        MIRROR,
        INDEPENDENT
    }
}
