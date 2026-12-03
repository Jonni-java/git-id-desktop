package com.suncall.gitid.core.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Enforces the P0-13 security boundary: keys and credential artifacts must never be written inside any Git repository worktree.
 */
public final class PathSafetyGuard {

    private static final String PRE_PUSH_HOOK = "pre-push";
    private static final String PRE_PUSH_CHAINED = "pre-push.gitid-chained";

    private PathSafetyGuard() {
    }

    /**
     * Rejects any path inside a directory tree that contains a .git entry.
     */
    public static void assertNotInsideGitWorkspace(Path targetPath) {
        Path normalized = targetPath.toAbsolutePath().normalize();
        Path cursor = Files.isDirectory(normalized) ? normalized : normalized.getParent();
        while (cursor != null) {
            Path gitMarker = cursor.resolve(".git");
            if (Files.exists(gitMarker)) {
                throw new SecurityViolationException(
                        "安全拦截：禁止将密钥、凭据或身份配置文件写入 Git 仓库目录内 (" + normalized + ")");
            }
            cursor = cursor.getParent();
        }
    }

    /**
     * Validates that a Git-internal write only targets approved repo-local files
     * (.git/config, .git/hooks/*, or pre-push hooks under an explicitly configured core.hooksPath).
     */
    public static void assertAllowedGitInternalPath(Path targetPath) {
        Path normalized = targetPath.toAbsolutePath().normalize();
        String unixLike = normalized.toString().replace('\\', '/');
        boolean isGitConfig = unixLike.endsWith("/.git/config");
        boolean isGitHook = unixLike.contains("/.git/hooks/") && !unixLike.endsWith(".key") && !unixLike.endsWith(".pem");
        boolean isConfiguredCustomHook = isConfiguredCustomHook(normalized);
        if (!isGitConfig && !isGitHook && !isConfiguredCustomHook) {
            assertNotInsideGitWorkspace(normalized);
        }
    }

    private static boolean isConfiguredCustomHook(Path normalizedTarget) {
        Path fileNamePath = normalizedTarget.getFileName();
        if (fileNamePath == null) {
            return false;
        }
        String fileName = fileNamePath.toString();
        if (!PRE_PUSH_HOOK.equals(fileName) && !PRE_PUSH_CHAINED.equals(fileName)) {
            return false;
        }
        Path targetParent = normalizedTarget.getParent();
        if (targetParent == null) {
            return false;
        }
        Path repoRoot = findEnclosingRepoRoot(targetParent);
        if (repoRoot == null) {
            return false;
        }
        String hooksPath = readCoreHooksPath(repoRoot);
        if (hooksPath.isBlank()) {
            return false;
        }
        Path configuredRaw = Path.of(hooksPath);
        Path configuredDir = configuredRaw.isAbsolute()
                ? configuredRaw.normalize()
                : repoRoot.resolve(configuredRaw).normalize();
        if (configuredDir.equals(targetParent)) {
            return true;
        }
        try {
            return Files.exists(configuredDir)
                    && Files.exists(targetParent)
                    && Files.isSameFile(configuredDir, targetParent);
        } catch (IOException e) {
            return false;
        }
    }

    private static Path findEnclosingRepoRoot(Path startDir) {
        Path cursor = startDir;
        while (cursor != null) {
            if (Files.exists(cursor.resolve(".git"))) {
                return cursor;
            }
            cursor = cursor.getParent();
        }
        return null;
    }

    private static String readCoreHooksPath(Path repoRoot) {
        Path gitConfig = repoRoot.resolve(".git").resolve("config");
        if (!Files.isRegularFile(gitConfig)) {
            return "";
        }
        try {
            List<String> lines = Files.readAllLines(gitConfig, StandardCharsets.UTF_8);
            boolean inCoreSection = false;
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) {
                    continue;
                }
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    String section = trimmed.substring(1, trimmed.length() - 1).trim();
                    inCoreSection = "core".equalsIgnoreCase(section);
                    continue;
                }
                if (inCoreSection) {
                    int eq = trimmed.indexOf('=');
                    if (eq > 0) {
                        String key = trimmed.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                        if ("hookspath".equals(key)) {
                            String rawVal = trimmed.substring(eq + 1).trim();
                            return stripMatchingQuotes(rawVal);
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return "";
    }

    private static String stripMatchingQuotes(String val) {
        if (val.length() >= 2) {
            char first = val.charAt(0);
            char last = val.charAt(val.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return val.substring(1, val.length() - 1).trim();
            }
        }
        return val;
    }
}
