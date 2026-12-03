package com.suncall.gitid.core;

import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.update.AppBuildInfo;
import com.suncall.gitid.core.update.SemVer;
import com.suncall.gitid.core.update.UpdateCheckResult;
import com.suncall.gitid.core.update.UpdateService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateServiceTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicInteger giteeStatus = new AtomicInteger(200);
    private final AtomicReference<String> giteeJson = new AtomicReference<>("");
    private final AtomicReference<String> githubJson = new AtomicReference<>("");
    private byte[] installerPayload;
    private String installerSha256;

    @BeforeEach
    void setUp() throws Exception {
        installerPayload = "GitID-Installer-Binary-Payload-v1.2.0".getBytes(StandardCharsets.UTF_8);
        installerSha256 = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(installerPayload));

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        server.createContext("/gitee/update-manifest.json", ex ->
                respond(ex, giteeStatus.get(), "application/json; charset=utf-8",
                        giteeJson.get().getBytes(StandardCharsets.UTF_8)));
        server.createContext("/github/update-manifest.json", ex ->
                respond(ex, 200, "application/json; charset=utf-8",
                        githubJson.get().getBytes(StandardCharsets.UTF_8)));
        server.createContext("/downloads/GitID-1.2.0.dmg", ex ->
                respond(ex, 200, "application/octet-stream", installerPayload));

        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void parsesSemVerAndResolvesManifestShortcuts() {
        assertTrue(SemVer.parse("1.0.0-SNAPSHOT").isLessThan(SemVer.parse("v1.2.0")));
        assertEquals("https://gitee.com/suncall/gitid/raw/main/update-manifest.json",
                UpdateService.resolveManifestUrl("suncall/gitid", true));
        assertEquals("https://raw.githubusercontent.com/suncall/gitid/main/update-manifest.json",
                UpdateService.resolveManifestUrl("suncall/gitid.git", false));
        assertFalse(AppBuildInfo.currentVersion().isBlank());
        assertTrue(AppBuildInfo.builtInGiteeUpdateSource().contains("jonniyang/git-id-desktop"));
    }

    @Test
    void checksDualSourceWithFallbackAndSupportsSkipAndForcePolicies(@TempDir Path tempDir) throws Exception {
        UpdateService service = new UpdateService();

        // 0. Unconfigured -> NOT_CONFIGURED (user-friendly message, never asks user to enter URLs)
        System.setProperty("gitid.update.gitee", "");
        System.setProperty("gitid.update.github", "");
        try {
            UpdateCheckResult unconfigured = service.checkForUpdate(
                    "1.0.0", "mac-arm64", UserPreferences.defaults(), true);
            assertEquals(UpdateCheckResult.UpdateStatus.NOT_CONFIGURED, unconfigured.status());
            assertFalse(unconfigured.message().contains("填入"));
        } finally {
            System.clearProperty("gitid.update.gitee");
            System.clearProperty("gitid.update.github");
        }

        // 0B. Built-in source injected via build/system property works without any user config
        giteeJson.set(manifestJson("1.2.0", "1.0.0", "[]", baseUrl + "/downloads/GitID-1.2.0.dmg", installerSha256));
        System.setProperty("gitid.update.gitee", baseUrl + "/gitee/update-manifest.json");
        try {
            UpdateCheckResult builtInRes = service.checkForUpdate(
                    "1.0.0", "mac-arm64", UserPreferences.defaults(), false);
            assertEquals(UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE, builtInRes.status());
            assertEquals("Gitee", builtInRes.sourceUsed());
        } finally {
            System.clearProperty("gitid.update.gitee");
        }

        // 1~5. Dual-source mock server tests (isolate built-in remote source so unit tests stay offline)
        System.setProperty("gitid.update.gitee", "");
        System.setProperty("gitid.update.github", "");
        try {
            // 1. Gitee healthy -> hits Gitee first with optional update & changelog
            giteeJson.set(manifestJson("1.2.0", "1.0.0", "[]", baseUrl + "/downloads/GitID-1.2.0.dmg", installerSha256));
            githubJson.set(manifestJson("1.2.0", "1.0.0", "[]", baseUrl + "/downloads/GitID-1.2.0.dmg", installerSha256));
            UserPreferences prefs = UserPreferences.defaults().withUpdateSettings(
                    "auto", true, "", baseUrl + "/gitee/update-manifest.json", baseUrl + "/github/update-manifest.json");

            UpdateCheckResult optRes = service.checkForUpdate("1.0.0", "mac-arm64", prefs, false);
            assertEquals(UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE, optRes.status());
            assertEquals("Gitee", optRes.sourceUsed());
            assertFalse(optRes.forceUpdate());
            assertEquals(2, optRes.changelog().size());

            // 2. Gitee fails (503) -> auto falls back to GitHub cleanly
            giteeStatus.set(503);
            UpdateCheckResult fallbackRes = service.checkForUpdate("1.0.0", "mac-arm64", prefs, false);
            assertEquals(UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE, fallbackRes.status());
            assertEquals("GitHub", fallbackRes.sourceUsed());
            giteeStatus.set(200);

            // 3. Skip v1.2.0 -> silent check skips it, manual check still surfaces it, v1.3.0 notifies again
            UserPreferences skippedPrefs = prefs.withSkippedVersion("1.2.0");
            assertEquals(UpdateCheckResult.UpdateStatus.SKIPPED_VERSION,
                    service.checkForUpdate("1.0.0", "mac-arm64", skippedPrefs, false).status());
            assertEquals(UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE,
                    service.checkForUpdate("1.0.0", "mac-arm64", skippedPrefs, true).status());

            giteeJson.set(manifestJson("1.3.0", "1.0.0", "[]", baseUrl + "/downloads/GitID-1.2.0.dmg", installerSha256));
            assertEquals(UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE,
                    service.checkForUpdate("1.0.0", "mac-arm64", skippedPrefs, false).status());

            // 4A. Force update when below minSupportedVersion (overrides skippedVersion!)
            giteeJson.set(manifestJson("1.3.0", "1.1.0", "[]", baseUrl + "/downloads/GitID-1.2.0.dmg", installerSha256));
            UserPreferences skippedNext = prefs.withSkippedVersion("1.3.0");
            UpdateCheckResult belowMin = service.checkForUpdate("1.0.0", "mac-arm64", skippedNext, false);
            assertEquals(UpdateCheckResult.UpdateStatus.FORCE_UPDATE, belowMin.status());
            assertTrue(belowMin.forceUpdate());

            // 4B. Force update when explicitly targeted in forceUpdateVersions
            giteeJson.set(manifestJson("1.3.0", "1.0.0", "[\"1.0.0\"]", baseUrl + "/downloads/GitID-1.2.0.dmg", installerSha256));
            UpdateCheckResult targetedForce = service.checkForUpdate("1.0.0", "mac-arm64", skippedNext, false);
            assertEquals(UpdateCheckResult.UpdateStatus.FORCE_UPDATE, targetedForce.status());
            assertTrue(targetedForce.forceUpdate());

            // 5. Already up-to-date
            assertEquals(UpdateCheckResult.UpdateStatus.UP_TO_DATE,
                    service.checkForUpdate("1.3.0", "mac-arm64", skippedNext, true).status());
        } finally {
            System.clearProperty("gitid.update.gitee");
            System.clearProperty("gitid.update.github");
        }

        // 6. Streaming download + SHA-256 verification (valid vs tampered)
        AtomicLong lastProgress = new AtomicLong(0);
        Path downloaded = service.downloadAndVerify(
                baseUrl + "/downloads/GitID-1.2.0.dmg",
                installerSha256,
                tempDir.resolve("dl"),
                (done, total) -> lastProgress.set(done));
        assertEquals(installerPayload.length, lastProgress.get());
        assertTrue(Files.exists(downloaded));

        Path tamperedDir = tempDir.resolve("tampered");
        assertThrows(IOException.class, () -> service.downloadAndVerify(
                baseUrl + "/downloads/GitID-1.2.0.dmg",
                "0000000000000000000000000000000000000000000000000000000000000000",
                tamperedDir,
                null));
        assertFalse(Files.exists(tamperedDir.resolve("GitID-1.2.0.dmg.part")));
    }

    private static String manifestJson(
            String latest, String minSupported, String forceArr, String url, String sha256) {
        return """
                {
                  "latestVersion": "%s",
                  "minSupportedVersion": "%s",
                  "forceUpdateVersions": %s,
                  "releaseDate": "2026-12-01",
                  "releaseNotesUrl": {
                    "gitee": "https://gitee.com/suncall/gitid/releases/tag/v%s",
                    "github": "https://github.com/suncall/gitid/releases/tag/v%s"
                  },
                  "changelog": [
                    "新增：系统设置远程更新检测与更新日志",
                    "安全：支持强制更新安全补丁"
                  ],
                  "packages": {
                    "mac-arm64": {
                      "urlGitee": "%s",
                      "urlGithub": "%s",
                      "sha256": "%s"
                    }
                  }
                }
                """.formatted(latest, minSupported, forceArr, latest, latest, url, url, sha256);
    }

    private static void respond(HttpExchange ex, int code, String contentType, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }
}
