package com.suncall.gitid.core.platform;

import com.suncall.gitid.core.model.PlatformType;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalized repository coordinates parsed from SSH, HTTPS, or GitID host-alias remote URLs.
 */
public record RepoCoordinate(
        PlatformType platform,
        String host,
        String owner,
        String repoName,
        String apiBaseUrl,
        String webBaseUrl
) {
    private static final Pattern SCP_PATTERN = Pattern.compile("^(?:[^@]+@)?([^:]+):(.+)$");
    private static final Pattern URI_PATTERN = Pattern.compile("^(?:https?|ssh)://(?:[^@/]+@)?([^/:]+)(?::(\\d+))?/(.+)$");

    public String fullPath() {
        return owner + "/" + repoName;
    }

    public static RepoCoordinate parse(PlatformType platform, String rawUrl, String optionalApiBaseUrl) {
        Objects.requireNonNull(platform, "platform is required");
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("仓库远端地址不能为空");
        }
        String trimmed = rawUrl.trim();
        String parsedHost;
        String path;

        Matcher uriMatcher = URI_PATTERN.matcher(trimmed);
        if (uriMatcher.matches()) {
            parsedHost = uriMatcher.group(1);
            String port = uriMatcher.group(2);
            if (port != null && !port.isBlank()) {
                parsedHost = parsedHost + ":" + port;
            }
            path = uriMatcher.group(3);
        } else {
            Matcher scpMatcher = SCP_PATTERN.matcher(trimmed);
            if (!scpMatcher.matches()) {
                throw new IllegalArgumentException("无法从远端地址解析仓库坐标: " + trimmed);
            }
            parsedHost = scpMatcher.group(1);
            path = scpMatcher.group(2);
        }

        String normalizedPath = stripLeadingAndTrailing(path);
        if (normalizedPath.endsWith(".git")) {
            normalizedPath = normalizedPath.substring(0, normalizedPath.length() - 4);
        }
        int lastSlash = normalizedPath.lastIndexOf('/');
        if (lastSlash <= 0 || lastSlash >= normalizedPath.length() - 1) {
            throw new IllegalArgumentException("仓库路径必须包含命名空间与仓库名: " + normalizedPath);
        }
        String owner = normalizedPath.substring(0, lastSlash);
        String repoName = normalizedPath.substring(lastSlash + 1);

        String effectiveHost = resolveEffectiveHost(platform, parsedHost);
        String webBase = "https://" + effectiveHost;
        String apiBase = (optionalApiBaseUrl != null && !optionalApiBaseUrl.isBlank())
                ? trimTrailingSlash(optionalApiBaseUrl)
                : defaultApiBaseUrl(platform, effectiveHost);
        return new RepoCoordinate(platform, effectiveHost, owner, repoName, apiBase, webBase);
    }

    public static String defaultApiBaseUrl(PlatformType platform, String host) {
        String effectiveHost = resolveEffectiveHost(platform, host);
        return switch (platform) {
            case GITHUB -> "https://api.github.com";
            case GITLAB -> "https://" + effectiveHost + "/api/v4";
            case GITEE -> "https://gitee.com/api/v5";
            case GITCODE -> "https://api.gitcode.com/api/v5";
            case GITEA -> "https://" + effectiveHost + "/api/v1";
        };
    }

    private static String resolveEffectiveHost(PlatformType platform, String parsedHost) {
        if (parsedHost != null && parsedHost.startsWith("gitid-")) {
            String defaultHost = platform.defaultHost();
            if (defaultHost != null && !defaultHost.isBlank()) {
                return defaultHost;
            }
        }
        if (parsedHost == null || parsedHost.isBlank()) {
            return platform.defaultHost();
        }
        return parsedHost;
    }

    private static String stripLeadingAndTrailing(String path) {
        String s = path.trim();
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String trimTrailingSlash(String url) {
        String s = url.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
