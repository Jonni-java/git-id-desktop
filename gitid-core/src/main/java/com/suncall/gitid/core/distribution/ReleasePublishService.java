package com.suncall.gitid.core.distribution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.suncall.gitid.core.account.AccountService;
import com.suncall.gitid.core.binding.BindingService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.platform.PlatformClient;
import com.suncall.gitid.core.platform.PlatformClientRegistry;
import com.suncall.gitid.core.platform.PlatformModels;
import com.suncall.gitid.core.platform.RepoCoordinate;
import com.suncall.gitid.core.security.SecretRedactor;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.update.SemVer;
import com.suncall.gitid.core.update.UpdateManifest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * One-click multi-platform release orchestrator:
 * creates/pushes annotated tags, creates platform releases, uploads installer assets,
 * and generates/commits/distributes update-manifest.json in safe order.
 */
public final class ReleasePublishService {

    public static final long GITEE_MAX_ASSET_BYTES = 100L * 1024 * 1024;
    private static final String DEFAULT_ORIGIN_TARGET_ID = "__default_origin__";
    private static final String MANIFEST_FILE_NAME = "update-manifest.json";
    private static final Pattern CHANGELOG_VERSION_HEADER =
            Pattern.compile("^##\\s+v?([0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.]+)?).*$");

    public record ProjectReleaseInspection(
            String bindingId,
            String repoPath,
            String currentBranch,
            String latestTag,
            String suggestedVersion,
            List<String> latestChangelogItems,
            boolean hasUpdateManifest,
            boolean primaryOnlyLocked,
            String governanceSummary,
            List<TargetReleaseInfo> targets
    ) {
    }

    public record TargetReleaseInfo(
            String targetId,
            String remoteName,
            PlatformType platform,
            DistributionTargetRecord.Role role,
            String accountId,
            String accountLabel,
            boolean tokenConfigured,
            String repoFullPath,
            String webReleaseUrl,
            boolean eligibleForRelease,
            String ineligibleReason
    ) {
    }

    public record LocalPackageFile(Path file, String platformKey) {
    }

    public record ReleasePublishRequest(
            String bindingId,
            String version,
            String releaseTitle,
            List<String> changelogItems,
            String minSupportedVersion,
            List<String> forceUpdateVersions,
            boolean prerelease,
            List<String> selectedTargetIds,
            List<LocalPackageFile> packages,
            boolean createPlatformReleases,
            boolean skipLargeGiteeAssets,
            boolean generateUpdateManifest,
            boolean commitAndDistributeManifest
    ) {
    }

    public record TargetReleaseOutcome(
            String targetId,
            String remoteName,
            PlatformType platform,
            boolean tagPushed,
            boolean releaseCreated,
            boolean releaseReused,
            String releaseWebUrl,
            List<AssetUploadOutcome> assetOutcomes,
            boolean degraded,
            String message
    ) {
    }

    public record AssetUploadOutcome(
            String fileName,
            String platformKey,
            long sizeBytes,
            String sha256,
            boolean uploaded,
            boolean skipped,
            String downloadUrl,
            String message
    ) {
    }

    public record ReleasePublishReport(
            String version,
            String tagName,
            boolean localTagCreated,
            boolean localTagReused,
            List<TargetReleaseOutcome> targetOutcomes,
            boolean manifestGenerated,
            String manifestPath,
            boolean manifestCommitted,
            DistributionService.DistributionBatchResult manifestPushResult,
            String summary
    ) {
    }

    private record PreparedPackage(
            Path file,
            String fileName,
            String platformKey,
            long sizeBytes,
            String sha256
    ) {
    }

    private final AppPaths paths;
    private final AccountService accountService;
    private final BindingService bindingService;
    private final DistributionService distributionService;
    private final GitCliAdapter gitCli;
    private final PlatformClientRegistry clientRegistry;
    private final ObjectMapper jsonMapper;
    private final Map<String, RepoCoordinate> coordinateOverrides = new ConcurrentHashMap<>();

    public ReleasePublishService(
            AppPaths paths,
            AccountService accountService,
            BindingService bindingService,
            DistributionService distributionService,
            GitCliAdapter gitCli,
            PlatformClientRegistry clientRegistry) {
        this.paths = Objects.requireNonNull(paths);
        this.accountService = Objects.requireNonNull(accountService);
        this.bindingService = Objects.requireNonNull(bindingService);
        this.distributionService = Objects.requireNonNull(distributionService);
        this.gitCli = Objects.requireNonNull(gitCli);
        this.clientRegistry = Objects.requireNonNull(clientRegistry);
        this.jsonMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    }

    /**
     * Allows tests using local bare repositories to bind explicit mock API coordinates per target ID.
     */
    public void setRepoCoordinateOverride(String targetId, RepoCoordinate coordinate) {
        if (coordinate == null) {
            coordinateOverrides.remove(targetId);
        } else {
            coordinateOverrides.put(targetId, coordinate);
        }
    }

    public ProjectReleaseInspection inspectProject(String bindingId) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        Path repoDir = Path.of(binding.targetPath());
        if (!Files.isDirectory(repoDir)) {
            throw new IllegalStateException("绑定项目目录不存在: " + repoDir);
        }

        String currentBranch = gitCli.currentBranch(repoDir).orElse("");
        List<String> tags = gitCli.listLocalTags(repoDir);
        String latestTag = tags.isEmpty() ? "" : tags.get(0);
        String suggestedVersion = suggestNextVersion(latestTag);
        List<String> changelogItems = extractLatestChangelogItems(repoDir);
        boolean hasManifest = Files.exists(repoDir.resolve(MANIFEST_FILE_NAME));

        List<DistributionTargetRecord> targets = resolveTargets(binding, repoDir);
        boolean primaryOnlyLocked = isPrimaryOnlyLocked(targets);
        String primaryName = resolvePrimaryPlatformName(targets);
        String governanceSummary = primaryOnlyLocked
                ? "单主源模式：除主平台（" + primaryName + "）外均为镜像备份，已锁定仅通过主平台发布"
                : "多平台独立维护模式：可自由选择主平台（" + primaryName + "）或独立维护平台发布（只读镜像自动排除）";

        List<TargetReleaseInfo> targetInfos = new ArrayList<>();
        for (DistributionTargetRecord target : targets) {
            AccountRecord account = requireAccount(target.accountId());
            boolean tokenReady = hasConfiguredToken(account.id());
            Optional<RepoCoordinate> coordOpt = resolveCoordinateSafe(target, account);
            String fullPath = coordOpt.map(RepoCoordinate::fullPath).orElse("");
            String webReleaseUrl = coordOpt
                    .map(c -> clientRegistry.clientFor(account.platform()).buildReleaseWebUrl(c, latestTag))
                    .orElse("");
            boolean eligible = target.role() != DistributionTargetRecord.Role.MIRROR
                    && (!primaryOnlyLocked || target.role() == DistributionTargetRecord.Role.PRIMARY);
            String ineligibleReason = target.role() == DistributionTargetRecord.Role.MIRROR
                    ? "只读镜像备份不单独发布 Release，随镜像同步跟随主平台"
                    : (eligible ? "" : "单主源模式下已锁定仅允许通过主平台发布");
            targetInfos.add(new TargetReleaseInfo(
                    target.id(),
                    target.remoteName(),
                    account.platform(),
                    target.role(),
                    account.id(),
                    account.label(),
                    tokenReady,
                    fullPath,
                    webReleaseUrl,
                    eligible,
                    ineligibleReason
            ));
        }

        return new ProjectReleaseInspection(
                binding.id(),
                repoDir.toString(),
                currentBranch,
                latestTag,
                suggestedVersion,
                changelogItems,
                hasManifest,
                primaryOnlyLocked,
                governanceSummary,
                targetInfos
        );
    }

    public ReleasePublishReport publishRelease(
            ReleasePublishRequest request,
            Consumer<String> progressCallback) throws IOException, SQLException {
        Objects.requireNonNull(request, "request is required");
        BindingRecord binding = requireBinding(request.bindingId());
        Path repoDir = Path.of(binding.targetPath());
        if (!Files.isDirectory(repoDir)) {
            throw new IllegalStateException("绑定项目目录不存在: " + repoDir);
        }

        String normalizedVersion = normalizeVersion(request.version());
        String tagName = "v" + normalizedVersion;
        String currentBranch = gitCli.currentBranch(repoDir).orElse("");
        String title = (request.releaseTitle() == null || request.releaseTitle().isBlank())
                ? repoDir.getFileName().toString() + " " + tagName
                : request.releaseTitle().trim();
        List<String> cleanChangelog = sanitizeLines(request.changelogItems());
        String releaseBody = buildReleaseBody(tagName, cleanChangelog);

        notifyProgress(progressCallback, "正在校验安装包并计算 SHA-256...");
        List<PreparedPackage> preparedPackages = preparePackages(request.packages());

        List<DistributionTargetRecord> allTargets = resolveTargets(binding, repoDir);
        boolean primaryOnlyLocked = isPrimaryOnlyLocked(allTargets);
        List<DistributionTargetRecord> selectedTargets =
                filterAndValidateTargets(allTargets, request.selectedTargetIds(), primaryOnlyLocked);
        if (selectedTargets.isEmpty()) {
            throw new IllegalArgumentException("请至少选择一个可用的分发目标平台");
        }

        notifyProgress(progressCallback, "正在检查并创建本地标签 " + tagName + "...");
        boolean localTagReused = gitCli.tagExists(repoDir, tagName);
        boolean localTagCreated = false;
        if (!localTagReused) {
            GitCliAdapter.CommandResult tagRes = gitCli.createAnnotatedTag(repoDir, tagName, title);
            if (!tagRes.isSuccess()) {
                throw new IOException("创建本地标签 " + tagName + " 失败: " + tagRes.combinedOutput());
            }
            localTagCreated = true;
        }

        Path sshConfig = sshConfigIfExists();
        List<TargetReleaseOutcome> targetOutcomes = new ArrayList<>();
        Map<String, String> giteeUrlsByKey = new LinkedHashMap<>();
        Map<String, String> githubUrlsByKey = new LinkedHashMap<>();
        Map<String, String> releaseNotesUrls = new LinkedHashMap<>();

        for (DistributionTargetRecord target : selectedTargets) {
            AccountRecord account = requireAccount(target.accountId());
            notifyProgress(progressCallback, "正在处理 [" + account.platform().displayName() + " / " + target.remoteName() + "]...");
            TargetReleaseOutcome outcome = publishToTarget(
                    repoDir, sshConfig, target, account, tagName, currentBranch, title, releaseBody,
                    request, preparedPackages, giteeUrlsByKey, githubUrlsByKey, releaseNotesUrls);
            targetOutcomes.add(outcome);
        }

        boolean manifestGenerated = false;
        String manifestPath = "";
        boolean manifestCommitted = false;
        DistributionService.DistributionBatchResult manifestPushResult = null;

        if (request.generateUpdateManifest()) {
            notifyProgress(progressCallback, "正在生成 update-manifest.json 更新清单...");
            Path manifestFile = repoDir.resolve(MANIFEST_FILE_NAME);
            UpdateManifest manifest = buildUpdateManifest(
                    normalizedVersion,
                    request.minSupportedVersion(),
                    request.forceUpdateVersions(),
                    cleanChangelog,
                    releaseNotesUrls,
                    preparedPackages,
                    giteeUrlsByKey,
                    githubUrlsByKey);
            String json = jsonMapper.writeValueAsString(manifest) + System.lineSeparator();
            Files.writeString(manifestFile, json, StandardCharsets.UTF_8);
            manifestGenerated = true;
            manifestPath = manifestFile.toString();

            if (request.commitAndDistributeManifest()) {
                notifyProgress(progressCallback, "正在精准提交并分发 update-manifest.json...");
                GitCliAdapter.CommandResult commitRes = gitCli.stageAndCommitFiles(
                        repoDir,
                        List.of(MANIFEST_FILE_NAME),
                        "chore: update update-manifest.json for " + tagName);
                if (!commitRes.isSuccess()) {
                    throw new IOException("提交 update-manifest.json 失败: " + commitRes.combinedOutput());
                }
                manifestCommitted = !"nothing to commit".equals(commitRes.stdout());
                manifestPushResult = distributeManifestBranch(binding.id(), repoDir, currentBranch, sshConfig);
            }
        }

        String summary = buildSummary(tagName, targetOutcomes, manifestGenerated, manifestCommitted, manifestPushResult);
        return new ReleasePublishReport(
                normalizedVersion,
                tagName,
                localTagCreated,
                localTagReused,
                targetOutcomes,
                manifestGenerated,
                manifestPath,
                manifestCommitted,
                manifestPushResult,
                summary
        );
    }

    public static String normalizeVersion(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("版本号不能为空（示例：1.0.0）");
        }
        return SemVer.parse(raw.trim()).formatted();
    }

    public static String suggestNextVersion(String latestTag) {
        if (latestTag == null || latestTag.isBlank()) {
            return "1.0.0";
        }
        try {
            SemVer v = SemVer.parse(latestTag);
            return new SemVer(v.major(), v.minor(), v.patch() + 1).formatted();
        } catch (IllegalArgumentException e) {
            return "1.0.0";
        }
    }

    public static String detectPlatformKey(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "universal";
        }
        String lower = fileName.trim().toLowerCase(Locale.ROOT);
        boolean isArm64 = lower.contains("arm64") || lower.contains("aarch64");
        if (lower.endsWith(".dmg") || lower.contains("mac") || lower.contains("darwin")) {
            return isArm64 ? "mac-arm64" : "mac-x64";
        }
        if (lower.endsWith(".exe") || lower.endsWith(".msi") || lower.contains("win")) {
            return "win-x64";
        }
        if (lower.endsWith(".deb") || lower.endsWith(".rpm") || lower.endsWith(".appimage") || lower.contains("linux")) {
            return isArm64 ? "linux-arm64" : "linux-x64";
        }
        return "universal";
    }

    public static String computeSha256(Path file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            try (InputStream in = Files.newInputStream(file)) {
                int read;
                while ((read = in.read(buf)) != -1) {
                    md.update(buf, 0, read);
                }
            }
            return HexFormat.of().formatHex(md.digest()).toLowerCase(Locale.ROOT);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 算法", e);
        }
    }

    public static List<String> extractLatestChangelogItems(Path repoDir) {
        Path file = repoDir.resolve("CHANGELOG.md");
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            boolean insideFirstVersion = false;
            for (String line : raw.replace("\r\n", "\n").split("\n")) {
                String trimmed = line.trim();
                if (CHANGELOG_VERSION_HEADER.matcher(trimmed).matches()) {
                    if (insideFirstVersion) {
                        break;
                    }
                    insideFirstVersion = true;
                    continue;
                }
                if (insideFirstVersion && (trimmed.startsWith("- ") || trimmed.startsWith("* "))) {
                    String item = trimmed.substring(2).replace("**", "").trim();
                    if (!item.isEmpty()) {
                        items.add(item);
                        if (items.size() >= 20) {
                            break;
                        }
                    }
                }
            }
        } catch (IOException ignored) {
            return List.of();
        }
        return List.copyOf(items);
    }

    private TargetReleaseOutcome publishToTarget(
            Path repoDir,
            Path sshConfig,
            DistributionTargetRecord target,
            AccountRecord account,
            String tagName,
            String currentBranch,
            String title,
            String releaseBody,
            ReleasePublishRequest request,
            List<PreparedPackage> preparedPackages,
            Map<String, String> giteeUrlsByKey,
            Map<String, String> githubUrlsByKey,
            Map<String, String> releaseNotesUrls) {
        PlatformClient client = clientRegistry.clientFor(account.platform());
        Optional<RepoCoordinate> coordOpt = resolveCoordinateSafe(target, account);
        String defaultWebUrl = coordOpt.map(c -> client.buildReleaseWebUrl(c, tagName)).orElse("");

        try {
            ensureLocalRemote(repoDir, target, account);
            GitCliAdapter.CommandResult pushRes = gitCli.pushTag(repoDir, target.remoteName(), tagName, sshConfig);
            if (!pushRes.isSuccess()) {
                return new TargetReleaseOutcome(
                        target.id(), target.remoteName(), account.platform(),
                        false, false, false, defaultWebUrl, List.of(), true,
                        "推送标签失败：" + SecretRedactor.redact(pushRes.combinedOutput()));
            }
        } catch (IOException ex) {
            return new TargetReleaseOutcome(
                    target.id(), target.remoteName(), account.platform(),
                    false, false, false, defaultWebUrl, List.of(), true,
                    "推送标签异常：" + SecretRedactor.redact(ex.getMessage()));
        }

        if (coordOpt.isPresent()) {
            recordReleaseNotesUrl(account.platform(), defaultWebUrl, releaseNotesUrls);
        }

        if (!request.createPlatformReleases()) {
            return new TargetReleaseOutcome(
                    target.id(), target.remoteName(), account.platform(),
                    true, false, false, defaultWebUrl, List.of(), false,
                    "已推送标签 " + tagName + "（按选项跳过平台 API 创建 Release）");
        }

        if (coordOpt.isEmpty()) {
            return new TargetReleaseOutcome(
                    target.id(), target.remoteName(), account.platform(),
                    true, false, false, "", List.of(), true,
                    "已推送标签 " + tagName + "；远端地址无法解析为平台坐标，已跳过 Release API 调用");
        }

        RepoCoordinate coord = coordOpt.get();
        Optional<char[]> tokenOpt;
        try {
            tokenOpt = accountService.loadToken(account.id());
        } catch (SQLException ex) {
            return new TargetReleaseOutcome(
                    target.id(), target.remoteName(), account.platform(),
                    true, false, false, defaultWebUrl, List.of(), true,
                    "已推送标签 " + tagName + "；读取账号 PAT 失败：" + SecretRedactor.redact(ex.getMessage()));
        }

        if (tokenOpt.isEmpty()) {
            return new TargetReleaseOutcome(
                    target.id(), target.remoteName(), account.platform(),
                    true, false, false, defaultWebUrl, List.of(), true,
                    "已推送标签 " + tagName + "；账号「" + account.label() + "」未配置 PAT，请前往网页手动发布 Release");
        }

        char[] token = tokenOpt.get();
        try {
            PlatformModels.ReleaseRequest releaseReq = new PlatformModels.ReleaseRequest(
                    tagName, currentBranch, title, releaseBody, request.prerelease());
            PlatformModels.PlatformFetchOutcome<PlatformModels.CreatedRelease> releaseOutcome =
                    client.createOrGetRelease(coord, releaseReq, token);
            if (releaseOutcome.degraded() || releaseOutcome.data() == null) {
                String web = nonBlank(releaseOutcome.fallbackWebUrl(), defaultWebUrl);
                return new TargetReleaseOutcome(
                        target.id(), target.remoteName(), account.platform(),
                        true, false, false, web, List.of(), true,
                        "已推送标签 " + tagName + "；创建 Release 失败："
                                + SecretRedactor.redact(nonBlank(releaseOutcome.warningMessage(), "未知错误")));
            }

            PlatformModels.CreatedRelease created = releaseOutcome.data();
            String effectiveWebUrl = nonBlank(created.htmlUrl(), defaultWebUrl);
            recordReleaseNotesUrl(account.platform(), effectiveWebUrl, releaseNotesUrls);

            List<AssetUploadOutcome> assetOutcomes = new ArrayList<>();
            boolean anyAssetFailed = false;
            for (PreparedPackage pkg : preparedPackages) {
                if (account.platform() == PlatformType.GITEE
                        && request.skipLargeGiteeAssets()
                        && pkg.sizeBytes() > GITEE_MAX_ASSET_BYTES) {
                    assetOutcomes.add(new AssetUploadOutcome(
                            pkg.fileName(), pkg.platformKey(), pkg.sizeBytes(), pkg.sha256(),
                            false, true, "",
                            "体积超过 Gitee 100MB 单文件限制，已自动跳过（更新清单将回退 GitHub 直链）"));
                    continue;
                }
                PlatformModels.PlatformFetchOutcome<PlatformModels.UploadedReleaseAsset> uploadOutcome =
                        client.uploadReleaseAsset(coord, created, pkg.file(), token);
                if (uploadOutcome.degraded() || uploadOutcome.data() == null) {
                    anyAssetFailed = true;
                    assetOutcomes.add(new AssetUploadOutcome(
                            pkg.fileName(), pkg.platformKey(), pkg.sizeBytes(), pkg.sha256(),
                            false, false, "",
                            SecretRedactor.redact(nonBlank(uploadOutcome.warningMessage(), "上传失败"))));
                } else {
                    String dl = nonBlank(uploadOutcome.data().downloadUrl(), "");
                    assetOutcomes.add(new AssetUploadOutcome(
                            pkg.fileName(), pkg.platformKey(), pkg.sizeBytes(), pkg.sha256(),
                            true, false, dl, "上传成功"));
                    if (!dl.isEmpty()) {
                        if (account.platform() == PlatformType.GITEE) {
                            giteeUrlsByKey.putIfAbsent(pkg.platformKey(), dl);
                        } else if (account.platform() == PlatformType.GITHUB) {
                            githubUrlsByKey.putIfAbsent(pkg.platformKey(), dl);
                        }
                    }
                }
            }

            String stateDesc = created.reusedExisting() ? "已复用现有 Release" : "已新建 Release";
            String assetDesc = preparedPackages.isEmpty() ? "" : "，附件处理 " + assetOutcomes.size() + " 个";
            return new TargetReleaseOutcome(
                    target.id(), target.remoteName(), account.platform(),
                    true, !created.reusedExisting(), created.reusedExisting(),
                    effectiveWebUrl, assetOutcomes, anyAssetFailed,
                    "标签推送成功，" + stateDesc + assetDesc);
        } finally {
            Arrays.fill(token, '\0');
        }
    }

    private DistributionService.DistributionBatchResult distributeManifestBranch(
            String bindingId, Path repoDir, String currentBranch, Path sshConfig) throws IOException, SQLException {
        List<DistributionTargetRecord> configured = distributionService.listTargets(bindingId);
        if (!configured.isEmpty()) {
            return distributionService.pushAllTargets(
                    bindingId,
                    currentBranch.isBlank() ? null : currentBranch,
                    false);
        }
        String branch = currentBranch.isBlank()
                ? gitCli.currentBranch(repoDir).orElseThrow(() -> new IllegalStateException("当前处于游离 HEAD 状态，无法推送清单分支"))
                : currentBranch;
        BindingRecord binding = requireBinding(bindingId);
        AccountRecord account = requireAccount(binding.accountId());
        GitCliAdapter.CommandResult pushRes = gitCli.pushBranch(repoDir, "origin", branch, sshConfig);
        DistributionService.TargetPushReport report = new DistributionService.TargetPushReport(
                DEFAULT_ORIGIN_TARGET_ID,
                "origin",
                account.platform(),
                DistributionTargetRecord.Role.PRIMARY,
                pushRes.isSuccess() ? DistributionService.PushOutcome.PUSHED : DistributionService.PushOutcome.FAILED,
                branch,
                0,
                0,
                List.of(),
                pushRes.isSuccess() ? "已推送 update-manifest.json 至 origin" : SecretRedactor.redact(pushRes.combinedOutput()),
                List.of()
        );
        return new DistributionService.DistributionBatchResult(bindingId, branch, List.of(report), List.of());
    }

    private static UpdateManifest buildUpdateManifest(
            String latestVersion,
            String minSupportedVersion,
            List<String> forceUpdateVersions,
            List<String> changelog,
            Map<String, String> releaseNotesUrls,
            List<PreparedPackage> packages,
            Map<String, String> giteeUrlsByKey,
            Map<String, String> githubUrlsByKey) {
        String minVer = (minSupportedVersion == null || minSupportedVersion.isBlank())
                ? ""
                : SemVer.parse(minSupportedVersion.trim()).formatted();
        List<String> forceList = new ArrayList<>();
        if (forceUpdateVersions != null) {
            for (String v : forceUpdateVersions) {
                if (v != null && !v.isBlank()) {
                    forceList.add(SemVer.parse(v.trim()).formatted());
                }
            }
        }
        Map<String, UpdateManifest.PackageAsset> pkgMap = new LinkedHashMap<>();
        for (PreparedPackage pkg : packages) {
            String urlGitee = giteeUrlsByKey.getOrDefault(pkg.platformKey(), "");
            String urlGithub = githubUrlsByKey.getOrDefault(pkg.platformKey(), "");
            pkgMap.put(pkg.platformKey(), new UpdateManifest.PackageAsset(urlGitee, urlGithub, pkg.sha256()));
        }
        return new UpdateManifest(
                latestVersion,
                minVer,
                List.copyOf(forceList),
                LocalDate.now().toString(),
                Map.copyOf(releaseNotesUrls),
                changelog,
                pkgMap
        );
    }

    private static List<PreparedPackage> preparePackages(List<LocalPackageFile> rawPackages) throws IOException {
        if (rawPackages == null || rawPackages.isEmpty()) {
            return List.of();
        }
        List<PreparedPackage> list = new ArrayList<>();
        for (LocalPackageFile item : rawPackages) {
            if (item == null || item.file() == null) {
                continue;
            }
            Path file = item.file().toAbsolutePath().normalize();
            if (!Files.isRegularFile(file)) {
                throw new IllegalArgumentException("安装包文件不存在: " + file);
            }
            String fileName = file.getFileName().toString();
            String platformKey = (item.platformKey() == null || item.platformKey().isBlank())
                    ? detectPlatformKey(fileName)
                    : item.platformKey().trim();
            long size = Files.size(file);
            String sha256 = computeSha256(file);
            list.add(new PreparedPackage(file, fileName, platformKey, size, sha256));
        }
        return list;
    }

    private List<DistributionTargetRecord> resolveTargets(BindingRecord binding, Path repoDir)
            throws IOException, SQLException {
        List<DistributionTargetRecord> configured = distributionService.listTargets(binding.id());
        if (!configured.isEmpty()) {
            return configured;
        }
        String originUrl = gitCli.getRemoteUrl(repoDir, "origin").orElse("");
        if (originUrl.isBlank()) {
            return List.of();
        }
        return List.of(new DistributionTargetRecord(
                DEFAULT_ORIGIN_TARGET_ID,
                binding.id(),
                binding.accountId(),
                "origin",
                originUrl,
                DistributionTargetRecord.Role.PRIMARY,
                0
        ));
    }

    private static List<DistributionTargetRecord> filterAndValidateTargets(
            List<DistributionTargetRecord> all,
            List<String> selectedIds,
            boolean primaryOnlyLocked) {
        if (selectedIds == null || selectedIds.isEmpty()) {
            return all.stream()
                    .filter(t -> t.role() != DistributionTargetRecord.Role.MIRROR)
                    .filter(t -> !primaryOnlyLocked || t.role() == DistributionTargetRecord.Role.PRIMARY)
                    .toList();
        }
        Set<String> wanted = Set.copyOf(selectedIds);
        List<DistributionTargetRecord> chosen = all.stream().filter(t -> wanted.contains(t.id())).toList();
        for (DistributionTargetRecord t : chosen) {
            if (t.role() == DistributionTargetRecord.Role.MIRROR) {
                throw new IllegalArgumentException("目标 [" + t.remoteName() + "] 为只读镜像备份，不能单独发布 Release");
            }
            if (primaryOnlyLocked && t.role() != DistributionTargetRecord.Role.PRIMARY) {
                throw new IllegalArgumentException("当前为单主源+镜像模式，已锁定仅允许通过主平台发布");
            }
        }
        return chosen;
    }

    static boolean isPrimaryOnlyLocked(List<DistributionTargetRecord> targets) {
        return targets.stream().noneMatch(t -> t.role() == DistributionTargetRecord.Role.INDEPENDENT);
    }

    String resolvePrimaryPlatformName(List<DistributionTargetRecord> targets) {
        DistributionTargetRecord primary = targets.stream()
                .filter(t -> t.role() == DistributionTargetRecord.Role.PRIMARY)
                .findFirst()
                .orElse(targets.isEmpty() ? null : targets.get(0));
        if (primary == null) {
            return "主平台";
        }
        try {
            return requireAccount(primary.accountId()).platform().displayName();
        } catch (SQLException e) {
            return primary.remoteName();
        }
    }

    private Optional<RepoCoordinate> resolveCoordinateSafe(DistributionTargetRecord target, AccountRecord account) {
        String apiOverride = clientRegistry.resolveApiBaseOverride(account.platform());
        RepoCoordinate override = coordinateOverrides.get(target.id());
        if (override != null) {
            if (apiOverride != null && !apiOverride.isBlank() && !apiOverride.equals(override.apiBaseUrl())) {
                return Optional.of(new RepoCoordinate(
                        override.platform(), override.host(), override.owner(), override.repoName(),
                        apiOverride, override.webBaseUrl()));
            }
            return Optional.of(override);
        }
        try {
            return Optional.of(RepoCoordinate.parse(account.platform(), target.remoteUrl(), apiOverride));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private void ensureLocalRemote(Path repoDir, DistributionTargetRecord target, AccountRecord account) throws IOException {
        if (target.remoteUrl() == null || target.remoteUrl().isBlank()) {
            return;
        }
        String raw = target.remoteUrl().trim();
        String effectiveUrl = (account.authType() == AuthType.SSH
                && !raw.startsWith("/") && !raw.startsWith("file://"))
                ? bindingService.rewriteUrlToAlias(raw, account.platform(), account.sshHostAlias())
                : raw;
        Optional<String> existingUrl = gitCli.getRemoteUrl(repoDir, target.remoteName());
        if (existingUrl.isEmpty()) {
            gitCli.addRemote(repoDir, target.remoteName(), effectiveUrl);
        } else if (!existingUrl.get().trim().equals(effectiveUrl)) {
            gitCli.setRemoteUrl(repoDir, target.remoteName(), effectiveUrl);
        }
    }

    private boolean hasConfiguredToken(String accountId) throws SQLException {
        Optional<char[]> tokenOpt = accountService.loadToken(accountId);
        if (tokenOpt.isEmpty()) {
            return false;
        }
        char[] token = tokenOpt.get();
        try {
            return token.length > 0;
        } finally {
            Arrays.fill(token, '\0');
        }
    }

    private static void recordReleaseNotesUrl(
            PlatformType platform, String url, Map<String, String> releaseNotesUrls) {
        if (url == null || url.isBlank()) {
            return;
        }
        if (platform == PlatformType.GITEE) {
            releaseNotesUrls.putIfAbsent("gitee", url.trim());
        } else if (platform == PlatformType.GITHUB) {
            releaseNotesUrls.putIfAbsent("github", url.trim());
        }
    }

    private static List<String> sanitizeLines(List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            if (line != null && !line.isBlank()) {
                out.add(line.trim());
            }
        }
        return List.copyOf(out);
    }

    private static String buildReleaseBody(String tagName, List<String> changelog) {
        if (changelog.isEmpty()) {
            return "GitID Desktop 发布 " + tagName;
        }
        StringBuilder sb = new StringBuilder();
        for (String item : changelog) {
            sb.append("- ").append(item).append("\n");
        }
        return sb.toString().trim();
    }

    private static String buildSummary(
            String tagName,
            List<TargetReleaseOutcome> outcomes,
            boolean manifestGenerated,
            boolean manifestCommitted,
            DistributionService.DistributionBatchResult pushResult) {
        long tagSuccessCount = outcomes.stream().filter(TargetReleaseOutcome::tagPushed).count();
        long releaseSuccessCount = outcomes.stream()
                .filter(o -> o.releaseCreated() || o.releaseReused())
                .count();
        StringBuilder sb = new StringBuilder();
        sb.append("版本 ").append(tagName)
                .append("：标签推送 ").append(tagSuccessCount).append("/").append(outcomes.size())
                .append("，Release 就绪 ").append(releaseSuccessCount).append("/").append(outcomes.size());
        if (manifestGenerated) {
            sb.append("，已生成 update-manifest.json");
            if (manifestCommitted) {
                sb.append(" 并提交");
            }
            if (pushResult != null) {
                long pushedCount = pushResult.targetReports().stream()
                        .filter(r -> r.outcome() == DistributionService.PushOutcome.PUSHED
                                || r.outcome() == DistributionService.PushOutcome.SKIPPED_UP_TO_DATE)
                        .count();
                sb.append("（分支分发 ").append(pushedCount).append("/").append(pushResult.targetReports().size()).append("）");
            }
        }
        return sb.toString();
    }

    private static void notifyProgress(Consumer<String> cb, String message) {
        if (cb != null) {
            cb.accept(message);
        }
    }

    private static String nonBlank(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary.trim() : fallback;
    }

    private Path sshConfigIfExists() {
        Path sshConfig = paths.sshConfigPath();
        return Files.exists(sshConfig) ? sshConfig : null;
    }

    private BindingRecord requireBinding(String bindingId) throws SQLException {
        return bindingService.findById(bindingId)
                .orElseThrow(() -> new IllegalArgumentException("未找到项目绑定: " + bindingId));
    }

    private AccountRecord requireAccount(String accountId) throws SQLException {
        return accountService.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + accountId));
    }
}
