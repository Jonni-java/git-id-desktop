package com.suncall.gitid.core.model;

/**
 * Dual uninstall modes supported by both Windows installer/uninstaller and macOS/Linux cleanup wizard.
 */
public enum UninstallMode {
    /**
     * Uninstall the application binary while keeping local SQLite data, snapshots, and preferences.
     */
    KEEP_LOCAL_DATA,
    /**
     * Remove managed SSH blocks, repo hooks, stored credentials, and all local GitID data directories.
     */
    PURGE_ALL_DATA
}
