package com.suncall.gitid.core.update;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Properties;

/**
 * Exposes the running application version (injected via Maven filtering) and current OS/Arch package key.
 */
public final class AppBuildInfo {

    private static final String FALLBACK_VERSION = "1.0.0";

    private AppBuildInfo() {
    }

    public static String currentVersion() {
        Properties props = loadBuildProperties();
        String raw = props.getProperty("app.version", FALLBACK_VERSION);
        if (raw == null || raw.isBlank() || raw.contains("${")) {
            return FALLBACK_VERSION;
        }
        return SemVer.parse(raw).formatted();
    }

    public static String builtInGiteeUpdateSource() {
        return resolveSource("gitid.update.gitee", "GITID_UPDATE_GITEE", "app.update.gitee");
    }

    public static String builtInGithubUpdateSource() {
        return resolveSource("gitid.update.github", "GITID_UPDATE_GITHUB", "app.update.github");
    }

    public static boolean hasBuiltInUpdateSource() {
        return !builtInGiteeUpdateSource().isEmpty() || !builtInGithubUpdateSource().isEmpty();
    }

    private static String resolveSource(String sysProp, String envKey, String buildPropKey) {
        String fromSys = cleanValue(System.getProperty(sysProp));
        if (!fromSys.isEmpty()) {
            return fromSys;
        }
        String fromEnv = cleanValue(System.getenv(envKey));
        if (!fromEnv.isEmpty()) {
            return fromEnv;
        }
        return cleanValue(loadBuildProperties().getProperty(buildPropKey));
    }

    private static String cleanValue(String raw) {
        if (raw == null || raw.isBlank() || raw.contains("${")) {
            return "";
        }
        return raw.trim();
    }

    private static Properties loadBuildProperties() {
        Properties props = new Properties();
        try (InputStream in = AppBuildInfo.class.getResourceAsStream("/gitid-build.properties")) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException ignored) {
        }
        return props;
    }

    public static String currentPlatformKey() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        boolean isArm64 = arch.contains("aarch64") || arch.contains("arm64");
        if (os.contains("mac")) {
            return isArm64 ? "mac-arm64" : "mac-x64";
        }
        if (os.contains("win")) {
            return "win-x64";
        }
        return isArm64 ? "linux-arm64" : "linux-x64";
    }
}
