package com.suncall.gitid.core.update;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.security.SecretRedactor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Dual-source (Gitee + GitHub) remote update checker, force/skip policy evaluator,
 * and SHA-256 verified installer downloader.
 */
public final class UpdateService {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(12);

    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public UpdateService() {
        this(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(6))
                .proxy(ProxySelector.getDefault())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
    }

    public UpdateService(HttpClient httpClient) {
        this.httpClient = httpClient;
        this.mapper = new ObjectMapper();
    }

    public static String resolveManifestUrl(String rawSource, boolean isGitee) {
        if (rawSource == null || rawSource.isBlank()) {
            return "";
        }
        String trimmed = rawSource.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return trimmed;
        }
        String repoPath = trimmed;
        while (repoPath.startsWith("/")) {
            repoPath = repoPath.substring(1);
        }
        while (repoPath.endsWith("/")) {
            repoPath = repoPath.substring(0, repoPath.length() - 1);
        }
        if (repoPath.endsWith(".git")) {
            repoPath = repoPath.substring(0, repoPath.length() - 4);
        }
        int slash = repoPath.indexOf('/');
        if (slash <= 0 || slash >= repoPath.length() - 1) {
            return "";
        }
        return isGitee
                ? "https://gitee.com/" + repoPath + "/raw/main/update-manifest.json"
                : "https://raw.githubusercontent.com/" + repoPath + "/main/update-manifest.json";
    }

    public UpdateCheckResult checkForUpdate(
            String currentVersion,
            String platformKey,
            UserPreferences prefs,
            boolean manualTrigger) {
        String curFormatted = SemVer.parse(currentVersion).formatted();
        List<SourceCandidate> candidates = buildCandidates(prefs);
        if (candidates.isEmpty()) {
            return new UpdateCheckResult(
                    UpdateCheckResult.UpdateStatus.NOT_CONFIGURED,
                    curFormatted, curFormatted, "", false, "", "", List.of(),
                    "", "", "",
                    "当前版本暂未绑定在线更新服务（离线独立版），发布上线后将自动支持版本检测与更新。"
            );
        }

        List<String> errors = new ArrayList<>();
        for (SourceCandidate candidate : candidates) {
            try {
                UpdateManifest manifest = fetchManifest(candidate.manifestUrl());
                return evaluateManifest(curFormatted, platformKey, prefs, manualTrigger, candidate.sourceName(), manifest);
            } catch (Exception ex) {
                errors.add(candidate.sourceName() + ": " + SecretRedactor.redact(ex.getMessage()));
            }
        }

        return new UpdateCheckResult(
                UpdateCheckResult.UpdateStatus.CHECK_FAILED,
                curFormatted, "", "", false, "", "", List.of(),
                "", "", "",
                "检查更新失败（离线或远程仓库暂不可达）：" + String.join(" | ", errors)
        );
    }

    public Path downloadAndVerify(
            String downloadUrl,
            String expectedSha256,
            Path targetDir,
            ProgressListener listener) throws IOException {
        if (downloadUrl == null || downloadUrl.isBlank()) {
            throw new IllegalArgumentException("未配置当前平台对应的安装包下载地址");
        }
        Files.createDirectories(targetDir);
        String fileName = extractFileName(downloadUrl);
        Path finalFile = targetDir.resolve(fileName);
        Path partFile = targetDir.resolve(fileName + ".part");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(downloadUrl.trim()))
                .timeout(Duration.ofMinutes(5))
                .header("User-Agent", "GitID-Desktop-Updater")
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException("下载安装包失败，HTTP 状态码：" + response.statusCode());
            }
            long totalBytes = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");

            try (InputStream in = response.body();
                 OutputStream out = Files.newOutputStream(partFile)) {
                byte[] buffer = new byte[16384];
                long downloaded = 0L;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    sha256.update(buffer, 0, read);
                    downloaded += read;
                    if (listener != null) {
                        listener.onProgress(downloaded, totalBytes);
                    }
                }
            }

            if (expectedSha256 != null && !expectedSha256.isBlank()) {
                String actualHex = HexFormat.of().formatHex(sha256.digest()).toLowerCase(Locale.ROOT);
                String expectedHex = expectedSha256.trim().toLowerCase(Locale.ROOT);
                if (!actualHex.equals(expectedHex)) {
                    Files.deleteIfExists(partFile);
                    throw new IOException("安装包 SHA-256 校验失败，已自动清理以防篡改（期望: "
                            + expectedHex + "，实际: " + actualHex + "）");
                }
            }

            Files.move(partFile, finalFile, StandardCopyOption.REPLACE_EXISTING);
            return finalFile;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Files.deleteIfExists(partFile);
            throw new IOException("下载更新被中断", e);
        } catch (IOException e) {
            Files.deleteIfExists(partFile);
            throw e;
        } catch (Exception e) {
            Files.deleteIfExists(partFile);
            throw new IOException("下载或校验安装包失败: " + SecretRedactor.redactThrowable(e), e);
        }
    }

    public void openDownloadedInstaller(Path installerPath) throws IOException {
        Path normalized = installerPath.toAbsolutePath().normalize();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            new ProcessBuilder("open", normalized.toString()).start();
        } else if (os.contains("win")) {
            new ProcessBuilder("cmd", "/c", "start", "", normalized.toString()).start();
        } else {
            Path target = normalized.getParent() != null ? normalized.getParent() : normalized;
            new ProcessBuilder("xdg-open", target.toString()).start();
        }
    }

    private UpdateCheckResult evaluateManifest(
            String curFormatted,
            String platformKey,
            UserPreferences prefs,
            boolean manualTrigger,
            String sourceUsed,
            UpdateManifest manifest) {
        if (manifest == null || manifest.latestVersion() == null || manifest.latestVersion().isBlank()) {
            throw new IllegalStateException("update-manifest.json 缺少 latestVersion 字段");
        }
        SemVer cur = SemVer.parse(curFormatted);
        SemVer latest = SemVer.parse(manifest.latestVersion());
        String latestFormatted = latest.formatted();
        String minSupported = (manifest.minSupportedVersion() == null || manifest.minSupportedVersion().isBlank())
                ? ""
                : SemVer.parse(manifest.minSupportedVersion()).formatted();
        List<String> changelog = manifest.changelog() != null ? manifest.changelog() : List.of();
        String releaseDate = manifest.releaseDate() != null ? manifest.releaseDate() : "";
        String releasePageUrl = pickReleasePageUrl(manifest.releaseNotesUrl(), sourceUsed);

        if (cur.compareTo(latest) >= 0) {
            return new UpdateCheckResult(
                    UpdateCheckResult.UpdateStatus.UP_TO_DATE,
                    curFormatted, latestFormatted, minSupported, false,
                    sourceUsed, releaseDate, changelog, "", "", releasePageUrl,
                    "当前已是最新版本 v" + curFormatted + "（检测源：" + sourceUsed + "）"
            );
        }

        boolean belowMin = !minSupported.isEmpty() && cur.isLessThan(SemVer.parse(minSupported));
        boolean inForceList = manifest.forceUpdateVersions() != null
                && manifest.forceUpdateVersions().stream()
                .anyMatch(v -> v != null && !v.isBlank() && cur.compareTo(SemVer.parse(v)) == 0);
        boolean force = belowMin || inForceList;

        String downloadUrl = "";
        String sha256 = "";
        if (manifest.packages() != null) {
            UpdateManifest.PackageAsset asset = manifest.packages().getOrDefault(
                    platformKey, manifest.packages().get("universal"));
            if (asset != null) {
                downloadUrl = pickPackageUrl(asset, sourceUsed);
                sha256 = asset.sha256() != null ? asset.sha256().trim() : "";
            }
        }

        if (force) {
            return new UpdateCheckResult(
                    UpdateCheckResult.UpdateStatus.FORCE_UPDATE,
                    curFormatted, latestFormatted, minSupported, true,
                    sourceUsed, releaseDate, changelog, downloadUrl, sha256, releasePageUrl,
                    "当前版本 v" + curFormatted + " 已低于强制更新要求"
                            + (minSupported.isEmpty() ? "" : "（最低支持 v" + minSupported + "）")
                            + "，请立即更新至 v" + latestFormatted + "。"
            );
        }

        if (!manualTrigger && prefs != null && !prefs.skippedVersion().isBlank()) {
            SemVer skipped = SemVer.parse(prefs.skippedVersion());
            if (skipped.compareTo(latest) == 0) {
                return new UpdateCheckResult(
                        UpdateCheckResult.UpdateStatus.SKIPPED_VERSION,
                        curFormatted, latestFormatted, minSupported, false,
                        sourceUsed, releaseDate, changelog, downloadUrl, sha256, releasePageUrl,
                        "用户已选择跳过版本 v" + latestFormatted + "，静默检查不弹窗提醒。"
                );
            }
        }

        return new UpdateCheckResult(
                UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE,
                curFormatted, latestFormatted, minSupported, false,
                sourceUsed, releaseDate, changelog, downloadUrl, sha256, releasePageUrl,
                "发现新版本 v" + latestFormatted + "（来自 " + sourceUsed + "），可选择立即更新或跳过该版本。"
        );
    }

    private UpdateManifest fetchManifest(String url) throws IOException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .header("User-Agent", "GitID-Desktop-Updater")
                .GET()
                .build();
        try {
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IOException("HTTP " + resp.statusCode());
            }
            return mapper.readValue(resp.body(), UpdateManifest.class);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求被中断", e);
        }
    }

    private static List<SourceCandidate> buildCandidates(UserPreferences prefs) {
        String giteeRaw = firstNonBlank(
                AppBuildInfo.builtInGiteeUpdateSource(),
                prefs != null ? prefs.giteeUpdateSource() : "");
        String githubRaw = firstNonBlank(
                AppBuildInfo.builtInGithubUpdateSource(),
                prefs != null ? prefs.githubUpdateSource() : "");
        String giteeUrl = resolveManifestUrl(giteeRaw, true);
        String githubUrl = resolveManifestUrl(githubRaw, false);
        String channel = (prefs != null && prefs.updateChannel() != null) ? prefs.updateChannel() : "auto";

        List<SourceCandidate> list = new ArrayList<>();
        switch (channel) {
            case "gitee" -> {
                if (!giteeUrl.isEmpty()) {
                    list.add(new SourceCandidate("Gitee", giteeUrl));
                }
            }
            case "github" -> {
                if (!githubUrl.isEmpty()) {
                    list.add(new SourceCandidate("GitHub", githubUrl));
                }
            }
            default -> {
                if (!giteeUrl.isEmpty()) {
                    list.add(new SourceCandidate("Gitee", giteeUrl));
                }
                if (!githubUrl.isEmpty()) {
                    list.add(new SourceCandidate("GitHub", githubUrl));
                }
            }
        }
        return list;
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        return fallback != null ? fallback.trim() : "";
    }

    private static String pickPackageUrl(UpdateManifest.PackageAsset asset, String sourceUsed) {
        String gitee = asset.urlGitee() != null ? asset.urlGitee().trim() : "";
        String github = asset.urlGithub() != null ? asset.urlGithub().trim() : "";
        if ("GitHub".equals(sourceUsed)) {
            return !github.isEmpty() ? github : gitee;
        }
        return !gitee.isEmpty() ? gitee : github;
    }

    private static String pickReleasePageUrl(Map<String, String> urls, String sourceUsed) {
        if (urls == null || urls.isEmpty()) {
            return "";
        }
        String primaryKey = "GitHub".equals(sourceUsed) ? "github" : "gitee";
        String secondaryKey = "GitHub".equals(sourceUsed) ? "gitee" : "github";
        String primary = urls.getOrDefault(primaryKey, "");
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        String secondary = urls.getOrDefault(secondaryKey, "");
        return secondary != null ? secondary.trim() : "";
    }

    private static String extractFileName(String url) {
        String clean = url.split("\\?")[0];
        int slash = clean.lastIndexOf('/');
        String name = slash >= 0 ? clean.substring(slash + 1) : "gitid-update-installer";
        return name.isBlank() ? "gitid-update-installer" : name.replaceAll("[^A-Za-z0-9._\\-]", "_");
    }

    private record SourceCandidate(String sourceName, String manifestUrl) {
    }
}
