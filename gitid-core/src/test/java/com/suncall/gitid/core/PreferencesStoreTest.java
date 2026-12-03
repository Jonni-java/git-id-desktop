package com.suncall.gitid.core;

import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.storage.PreferencesStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreferencesStoreTest {

    @Test
    void savesAndReloadsPreferencesAcrossInstances(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("preferences.json");
        PreferencesStore writer = new PreferencesStore(file);

        assertEquals(UserPreferences.defaults(), writer.load());
        assertEquals("suncall", writer.load().theme());
        assertFalse(writer.load().followSystem());

        UserPreferences custom = new UserPreferences(
                "mooncall", true, "light", "dark",
                true, false, true, "full", true).withLastSeenVersion("1.0.0");
        writer.save(custom);

        PreferencesStore reader = new PreferencesStore(file);
        UserPreferences reloaded = reader.load();
        assertEquals("mooncall", reloaded.theme());
        assertTrue(reloaded.followSystem());
        assertEquals("light", reloaded.systemDayTheme());
        assertEquals("dark", reloaded.systemNightTheme());
        assertTrue(reloaded.reduceMotion());
        assertFalse(reloaded.glassMode());
        assertTrue(reloaded.sidebarCollapsed());
        assertEquals("full", reloaded.windowState());
        assertTrue(reloaded.onboardingDismissed());
        assertEquals("1.0.0", reloaded.lastSeenVersion());

        UserPreferences reset = reader.reset();
        assertEquals("suncall", reset.theme());
        assertFalse(reset.followSystem());
        assertEquals("", reset.systemDayTheme());
        assertEquals("", reset.systemNightTheme());
        assertFalse(reset.reduceMotion());
    }

    @Test
    void resolvesFollowSystemDayAndNightThemesWithFallbackDefaults() {
        UserPreferences manualDefault = UserPreferences.defaults();
        assertEquals("suncall", manualDefault.resolveEffectiveTheme(false));
        assertEquals("suncall", manualDefault.resolveEffectiveTheme(true));

        UserPreferences manualMoon = manualDefault.withTheme("mooncall");
        assertEquals("mooncall", manualMoon.resolveEffectiveTheme(false));
        assertEquals("mooncall", manualMoon.resolveEffectiveTheme(true));

        UserPreferences followNoneSelected = manualDefault.withFollowSystem(true, "", "");
        assertEquals("suncall", followNoneSelected.resolveEffectiveTheme(false));
        assertEquals("mooncall", followNoneSelected.resolveEffectiveTheme(true));

        UserPreferences followDayOnly = manualDefault.withFollowSystem(true, "light", "");
        assertEquals("light", followDayOnly.resolveEffectiveTheme(false));
        assertEquals("mooncall", followDayOnly.resolveEffectiveTheme(true));

        UserPreferences followNightOnly = manualDefault.withFollowSystem(true, "", "dark");
        assertEquals("suncall", followNightOnly.resolveEffectiveTheme(false));
        assertEquals("dark", followNightOnly.resolveEffectiveTheme(true));

        UserPreferences followBoth = manualDefault.withFollowSystem(true, "gray", "suncall");
        assertEquals("gray", followBoth.resolveEffectiveTheme(false));
        assertEquals("suncall", followBoth.resolveEffectiveTheme(true));
    }

    @Test
    void fallsBackToDefaultsWhenJsonCorrupted(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("preferences.json");
        Files.writeString(file, "{not-valid-json", StandardCharsets.UTF_8);

        PreferencesStore store = new PreferencesStore(file);
        assertEquals(UserPreferences.defaults(), store.load());
    }

    @Test
    void defaultsLastSeenVersionWhenLoadingLegacyPreferencesJson(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("preferences.json");
        Files.writeString(file, "{\"theme\":\"mooncall\",\"onboardingDismissed\":true}", StandardCharsets.UTF_8);

        PreferencesStore store = new PreferencesStore(file);
        UserPreferences loaded = store.load();
        assertEquals("mooncall", loaded.theme());
        assertTrue(loaded.onboardingDismissed());
        assertEquals("", loaded.lastSeenVersion());
    }
}
