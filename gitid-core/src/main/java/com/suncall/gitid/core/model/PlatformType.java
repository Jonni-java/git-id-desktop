package com.suncall.gitid.core.model;

/**
 * Supported Git hosting platforms.
 */
public enum PlatformType {
    GITHUB("GitHub", "github.com"),
    GITLAB("GitLab", "gitlab.com"),
    GITEE("Gitee", "gitee.com"),
    GITCODE("GitCode", "gitcode.com"),
    GITEA("Gitea", "");

    private final String displayName;
    private final String defaultHost;

    PlatformType(String displayName, String defaultHost) {
        this.displayName = displayName;
        this.defaultHost = defaultHost;
    }

    public String displayName() {
        return displayName;
    }

    public String defaultHost() {
        return defaultHost;
    }
}
