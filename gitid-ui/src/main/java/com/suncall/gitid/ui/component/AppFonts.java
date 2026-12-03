package com.suncall.gitid.ui.component;

import javafx.scene.text.Font;

import java.io.InputStream;
import java.util.List;

/**
 * Loads bundled SIL OFL 1.1 open-source UI and monospace fonts into JavaFX
 * so Simplified Chinese glyphs render uniformly without OS CJK fallback drift.
 */
public final class AppFonts {

    public static final String UI_FONT_FAMILY = "Noto Sans SC";
    public static final String MONO_FONT_FAMILY = "JetBrains Mono";

    private static final List<String> BUNDLED_FONT_PATHS = List.of(
            "/fonts/NotoSansSC-Regular.otf",
            "/fonts/NotoSansSC-Bold.otf",
            "/fonts/JetBrainsMono-Regular.ttf",
            "/fonts/JetBrainsMono-Bold.ttf"
    );

    private static boolean loaded = false;

    private AppFonts() {
    }

    public static synchronized void loadBundledFonts() {
        if (loaded) {
            return;
        }
        for (String path : BUNDLED_FONT_PATHS) {
            try (InputStream in = AppFonts.class.getResourceAsStream(path)) {
                if (in != null) {
                    Font.loadFont(in, 14);
                }
            } catch (Exception ignored) {
            }
        }
        loaded = true;
    }

    /**
     * JetBrains Mono only contains Latin/monospace glyphs; non-ASCII strings should stay
     * on Noto Sans SC to prevent JavaFX from falling back to OS Japanese fonts.
     */
    public static boolean isAsciiOnly(String text) {
        if (text == null || text.isEmpty()) {
            return true;
        }
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) >= 128) {
                return false;
            }
        }
        return true;
    }
}
