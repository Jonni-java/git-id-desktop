package com.suncall.gitid.ui.component;

import javafx.scene.image.Image;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Brand identity & theme-aware application icon / logo loader for Suncall (日出来电).
 */
public final class BrandAssets {

    public static final String WEBSITE_URL = "https://suncall.net";
    public static final String WEBSITE_DISPLAY = "suncall.net";
    public static final String BRAND_CN = "日出来电";
    public static final String BRAND_EN = "suncall";

    private static final Map<String, Image> CACHE = new ConcurrentHashMap<>();

    private BrandAssets() {
    }

    public static boolean isDarkTheme(String effectiveTheme) {
        return "mooncall".equals(effectiveTheme)
                || "dark".equals(effectiveTheme)
                || "gray".equals(effectiveTheme);
    }

    public static Image appIcon(boolean darkTheme) {
        String path = darkTheme ? "/icons/gitid-icon-mooncall.png" : "/icons/gitid-icon-suncall.png";
        return loadCached(path);
    }

    /**
     * Selects Chinese ("日出来电") or English ("suncall") brand logo by language,
     * paired with light/dark theme contrast.
     */
    public static Image brandLogo(Locale locale, boolean darkTheme) {
        boolean isChinese = locale == null || "zh".equalsIgnoreCase(locale.getLanguage());
        String langKey = isChinese ? "cn" : "en";
        String themeKey = darkTheme ? "dark" : "light";
        return loadCached("/icons/brand-logo-" + langKey + "-" + themeKey + ".png");
    }

    private static Image loadCached(String resourcePath) {
        return CACHE.computeIfAbsent(resourcePath, key ->
                new Image(Objects.requireNonNull(
                        BrandAssets.class.getResourceAsStream(key),
                        "Missing icon resource: " + key)));
    }
}
