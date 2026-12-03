package com.suncall.gitid.ui.component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Probes OS dark/light appearance so "跟随系统" resolves accurately on macOS and Windows.
 */
public final class SystemAppearanceDetector {

    private SystemAppearanceDetector() {
    }

    public static boolean isSystemDarkMode() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            String out = runQuiet("defaults", "read", "-g", "AppleInterfaceStyle");
            return "dark".equalsIgnoreCase(out.trim());
        }
        if (os.contains("win")) {
            String out = runQuiet(
                    "reg", "query",
                    "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                    "/v", "AppsUseLightTheme");
            return out.contains("0x0");
        }
        return false;
    }

    private static String runQuiet(String... cmd) {
        try {
            Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            if (!proc.waitFor(2, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return "";
            }
            return new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
