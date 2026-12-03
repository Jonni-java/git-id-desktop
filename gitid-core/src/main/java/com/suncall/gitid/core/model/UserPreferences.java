package com.suncall.gitid.core.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Objects;

/**
 * Local UI, behavior, and remote update preferences persisted to preferences.json.
 * Supports 5 themes ("suncall", "mooncall", "dark", "gray", "light"), follow-system day/night mapping,
 * and dual-source GitHub/Gitee update configuration with skipped-version memory.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UserPreferences(
        String theme,
        boolean followSystem,
        String systemDayTheme,
        String systemNightTheme,
        boolean reduceMotion,
        boolean glassMode,
        boolean sidebarCollapsed,
        String windowState,
        boolean onboardingDismissed,
        String updateChannel,
        Boolean autoCheckUpdates,
        String skippedVersion,
        String giteeUpdateSource,
        String githubUpdateSource,
        String lastSeenVersion
) {
    public static final String DEFAULT_THEME = "suncall";
    public static final String DEFAULT_DAY_THEME = "suncall";
    public static final String DEFAULT_NIGHT_THEME = "mooncall";
    public static final String DEFAULT_UPDATE_CHANNEL = "auto";

    public UserPreferences {
        theme = normalizeThemeOrDefault(theme, DEFAULT_THEME);
        systemDayTheme = normalizeOptionalTheme(systemDayTheme);
        systemNightTheme = normalizeOptionalTheme(systemNightTheme);
        windowState = switch (windowState == null ? "normal" : windowState) {
            case "normal", "min", "full" -> windowState;
            default -> "normal";
        };
        String rawChannel = updateChannel == null ? DEFAULT_UPDATE_CHANNEL : updateChannel.toLowerCase();
        updateChannel = switch (rawChannel) {
            case "auto", "gitee", "github" -> rawChannel;
            default -> DEFAULT_UPDATE_CHANNEL;
        };
        if (autoCheckUpdates == null) {
            autoCheckUpdates = Boolean.TRUE;
        }
        skippedVersion = skippedVersion == null ? "" : skippedVersion.trim();
        giteeUpdateSource = giteeUpdateSource == null ? "" : giteeUpdateSource.trim();
        githubUpdateSource = githubUpdateSource == null ? "" : githubUpdateSource.trim();
        lastSeenVersion = lastSeenVersion == null ? "" : lastSeenVersion.trim();
    }

    /**
     * Backward-compatible 9-argument constructor preserving existing callers and tests.
     */
    public UserPreferences(
            String theme,
            boolean followSystem,
            String systemDayTheme,
            String systemNightTheme,
            boolean reduceMotion,
            boolean glassMode,
            boolean sidebarCollapsed,
            String windowState,
            boolean onboardingDismissed) {
        this(theme, followSystem, systemDayTheme, systemNightTheme,
                reduceMotion, glassMode, sidebarCollapsed, windowState, onboardingDismissed,
                DEFAULT_UPDATE_CHANNEL, Boolean.TRUE, "", "", "", "");
    }

    /**
     * Backward-compatible 14-argument constructor preserving existing callers without lastSeenVersion.
     */
    public UserPreferences(
            String theme,
            boolean followSystem,
            String systemDayTheme,
            String systemNightTheme,
            boolean reduceMotion,
            boolean glassMode,
            boolean sidebarCollapsed,
            String windowState,
            boolean onboardingDismissed,
            String updateChannel,
            Boolean autoCheckUpdates,
            String skippedVersion,
            String giteeUpdateSource,
            String githubUpdateSource) {
        this(theme, followSystem, systemDayTheme, systemNightTheme,
                reduceMotion, glassMode, sidebarCollapsed, windowState, onboardingDismissed,
                updateChannel, autoCheckUpdates, skippedVersion, giteeUpdateSource, githubUpdateSource, "");
    }

    public static UserPreferences defaults() {
        return new UserPreferences(
                DEFAULT_THEME, false, "", "", false, true, false, "normal", false,
                DEFAULT_UPDATE_CHANNEL, Boolean.TRUE, "", "", "", "");
    }

    public boolean isAutoCheckUpdatesEnabled() {
        return autoCheckUpdates == null || autoCheckUpdates;
    }

    /**
     * Resolves the theme that should actually be displayed given the OS appearance.
     */
    public String resolveEffectiveTheme(boolean systemIsDark) {
        if (!followSystem) {
            return theme;
        }
        if (systemIsDark) {
            return systemNightTheme.isEmpty() ? DEFAULT_NIGHT_THEME : systemNightTheme;
        }
        return systemDayTheme.isEmpty() ? DEFAULT_DAY_THEME : systemDayTheme;
    }

    public UserPreferences withTheme(String nextTheme) {
        return new UserPreferences(
                Objects.requireNonNullElse(nextTheme, DEFAULT_THEME),
                followSystem, systemDayTheme, systemNightTheme,
                reduceMotion, glassMode, sidebarCollapsed, windowState, onboardingDismissed,
                updateChannel, autoCheckUpdates, skippedVersion, giteeUpdateSource, githubUpdateSource, lastSeenVersion);
    }

    public UserPreferences withFollowSystem(boolean nextFollowSystem, String dayTheme, String nightTheme) {
        return new UserPreferences(
                theme, nextFollowSystem, dayTheme, nightTheme,
                reduceMotion, glassMode, sidebarCollapsed, windowState, onboardingDismissed,
                updateChannel, autoCheckUpdates, skippedVersion, giteeUpdateSource, githubUpdateSource, lastSeenVersion);
    }

    public UserPreferences withReduceMotion(boolean nextReduceMotion) {
        return new UserPreferences(
                theme, followSystem, systemDayTheme, systemNightTheme,
                nextReduceMotion, glassMode, sidebarCollapsed, windowState, onboardingDismissed,
                updateChannel, autoCheckUpdates, skippedVersion, giteeUpdateSource, githubUpdateSource, lastSeenVersion);
    }

    public UserPreferences withOnboardingDismissed(boolean dismissed) {
        return new UserPreferences(
                theme, followSystem, systemDayTheme, systemNightTheme,
                reduceMotion, glassMode, sidebarCollapsed, windowState, dismissed,
                updateChannel, autoCheckUpdates, skippedVersion, giteeUpdateSource, githubUpdateSource, lastSeenVersion);
    }

    public UserPreferences withSidebarCollapsed(boolean collapsed) {
        return new UserPreferences(
                theme, followSystem, systemDayTheme, systemNightTheme,
                reduceMotion, glassMode, collapsed, windowState, onboardingDismissed,
                updateChannel, autoCheckUpdates, skippedVersion, giteeUpdateSource, githubUpdateSource, lastSeenVersion);
    }

    public UserPreferences withUpdateSettings(
            String nextChannel,
            boolean nextAutoCheck,
            String nextSkippedVersion,
            String nextGiteeSource,
            String nextGithubSource) {
        return new UserPreferences(
                theme, followSystem, systemDayTheme, systemNightTheme,
                reduceMotion, glassMode, sidebarCollapsed, windowState, onboardingDismissed,
                nextChannel, nextAutoCheck, nextSkippedVersion, nextGiteeSource, nextGithubSource, lastSeenVersion);
    }

    public UserPreferences withSkippedVersion(String nextSkippedVersion) {
        return withUpdateSettings(
                updateChannel, isAutoCheckUpdatesEnabled(),
                nextSkippedVersion, giteeUpdateSource, githubUpdateSource);
    }

    public UserPreferences withLastSeenVersion(String nextLastSeenVersion) {
        return new UserPreferences(
                theme, followSystem, systemDayTheme, systemNightTheme,
                reduceMotion, glassMode, sidebarCollapsed, windowState, onboardingDismissed,
                updateChannel, autoCheckUpdates, skippedVersion, giteeUpdateSource, githubUpdateSource, nextLastSeenVersion);
    }

    private static String normalizeThemeOrDefault(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        return switch (value) {
            case "suncall", "mooncall", "dark", "gray", "light" -> value;
            default -> fallback;
        };
    }

    private static String normalizeOptionalTheme(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return switch (value) {
            case "suncall", "mooncall", "dark", "gray", "light" -> value;
            default -> "";
        };
    }
}
