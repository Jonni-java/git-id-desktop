package com.suncall.gitid.core.model;

import java.util.List;

/**
 * Preview of paths and artifacts affected before running an uninstall or full cleanup.
 */
public record UninstallPreview(
        UninstallMode mode,
        boolean keepsLocalData,
        List<String> preservedPaths,
        List<String> removedPaths,
        List<String> managedTargetsToClean,
        String summary
) {
}
