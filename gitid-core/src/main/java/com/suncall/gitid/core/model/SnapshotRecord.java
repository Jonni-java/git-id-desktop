package com.suncall.gitid.core.model;

import java.util.List;

/**
 * Snapshot metadata stored for atomic configuration rollback.
 */
public record SnapshotRecord(
        String id,
        String createdAt,
        String reason,
        List<SnapshotFileEntry> files
) {
    public record SnapshotFileEntry(
            String targetPath,
            String backupPath,
            boolean existedBefore
    ) {
    }
}
