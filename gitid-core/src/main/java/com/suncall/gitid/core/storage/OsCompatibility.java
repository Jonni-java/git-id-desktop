package com.suncall.gitid.core.storage;

import java.util.Locale;

/**
 * Evaluates desktop OS compatibility against the supported baseline:
 * Windows 10 / Windows 11 (x64), macOS 12+ (arm64/x64), and Linux (x64).
 * Explicitly rejects Windows 7 / 8 and macOS &lt; 12.
 */
public final class OsCompatibility {

    public static final int MIN_MACOS_MAJOR = 12;
    public static final int NATIVE_LIQUID_GLASS_MACOS_MAJOR = 26;

    private OsCompatibility() {
    }

    public record CompatibilityResult(
            boolean supported,
            boolean liquidGlassNative,
            String summary
    ) {
    }

    public static CompatibilityResult detectCurrent() {
        return evaluate(
                System.getProperty("os.name", "unknown"),
                System.getProperty("os.version", "0"),
                System.getProperty("os.arch", "unknown")
        );
    }

    public static CompatibilityResult evaluate(String osName, String osVersion, String osArch) {
        String name = osName == null ? "" : osName.trim();
        String lower = name.toLowerCase(Locale.ROOT);
        String ver = osVersion == null ? "0" : osVersion.trim();
        int major = parseMajorVersion(ver);

        if (lower.contains("win")) {
            boolean explicitWin10Or11 = lower.contains("windows 10") || lower.contains("windows 11");
            boolean explicitLegacy = lower.contains("windows 7") || lower.contains("windows 8");
            if (!explicitLegacy && (explicitWin10Or11 || major >= 10)) {
                return new CompatibilityResult(true, false,
                        "原生支持（" + name + "，启用标准 Fluent 半透明外观）");
            }
            return new CompatibilityResult(false, false,
                    "不支持当前系统（" + name + " " + ver + "）：最低要求 Windows 10 / Windows 11（64 位），不支持 Windows 7/8");
        }

        if (lower.contains("mac")) {
            if (major >= NATIVE_LIQUID_GLASS_MACOS_MAJOR) {
                return new CompatibilityResult(true, true,
                        "原生支持（macOS " + ver + " " + osArch + "，支持液态玻璃主题动效）");
            }
            if (major >= MIN_MACOS_MAJOR) {
                return new CompatibilityResult(true, false,
                        "原生支持（macOS " + ver + " " + osArch + "，已启用标准半透明外观；macOS 26+ 支持完整液态玻璃）");
            }
            return new CompatibilityResult(false, false,
                    "不支持当前系统（macOS " + ver + "）：最低要求 macOS 12 Monterey 及以上");
        }

        if (lower.contains("linux") || lower.contains("nix") || lower.contains("nux")) {
            return new CompatibilityResult(true, false,
                    "原生支持（Linux " + osArch + "）");
        }

        return new CompatibilityResult(false, false, "未验证的操作系统平台: " + name + " " + ver);
    }

    static int parseMajorVersion(String version) {
        if (version == null || version.isBlank()) {
            return 0;
        }
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < version.length(); i++) {
            char c = version.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            } else if (!digits.isEmpty()) {
                break;
            }
        }
        if (digits.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
