package com.suncall.gitid.core.distribution;

import com.suncall.gitid.core.account.AccountService;
import com.suncall.gitid.core.binding.BindingService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.platform.GitHubPlatformClient;
import com.suncall.gitid.core.platform.PlatformClient;
import com.suncall.gitid.core.platform.PlatformClientRegistry;
import com.suncall.gitid.core.platform.PlatformModels;
import com.suncall.gitid.core.platform.RepoCoordinate;
import com.suncall.gitid.core.security.SecretRedactor;
import com.suncall.gitid.core.update.AppBuildInfo;
import com.suncall.gitid.core.update.SemVer;
import com.suncall.gitid.core.verify.ErrorTranslator;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * One-click native & cloud cross-platform packager integrating with ReleasePublishService.
 */
public final class PackageBuildService {

    private static final long BUILD_TIMEOUT_MINUTES = 10;
    private static final String DEFAULT_ORIGIN_TARGET_ID = "__default_origin__";
    private static final String RELEASE_WORKFLOW_FILE = "release.yml";

    public enum BuildTargetId {
        MAC_ARM64_DMG,
        MAC_ARM64_APP,
        MAC_X64_DMG,
        WIN_X64_EXE,
        LINUX_X64_DEB,
        LINUX_X64_RPM,
        CLOUD_GITHUB_ACTIONS,
        CLOUD_GITEE_GO,
        CLOUD_GITCODE_ACTIONS;

        public boolean isCloud() {
            return this == CLOUD_GITHUB_ACTIONS || this == CLOUD_GITEE_GO || this == CLOUD_GITCODE_ACTIONS;
        }
    }

    public record BuildTargetOption(
            BuildTargetId id,
            String label,
            String platformKey,
            PlatformType cloudPlatform,
            boolean localSupported,
            boolean cloudWorkflow,
            boolean selectable,
            String hint
    ) {
    }

    public record ProjectBuildInspection(
            String bindingId,
            String repoPath,
            String hostPlatformKey,
            String detectedJava21Home,
            boolean hasCloudReleaseWorkflow,
            String githubTargetId,
            String githubRepoFullPath,
            boolean githubTokenConfigured,
            boolean primaryOnlyLocked,
            String primaryPlatformName,
            String governanceSummary,
            List<BuildTargetOption> targets
    ) {
    }

    public record LocalBuildResult(
            BuildTargetId targetId,
            String platformKey,
            boolean success,
            Path artifactPath,
            long sizeBytes,
            String sha256,
            String message,
            String logTail
    ) {
    }

    public record CloudBuildResult(
            boolean triggered,
            String actionsUrl,
            String message
    ) {
    }

    public record PackageBuildReport(
            List<LocalBuildResult> localResults,
            CloudBuildResult cloudResult,
            String summary
    ) {
    }

    private final AccountService accountService;
    private final BindingService bindingService;
    private final DistributionService distributionService;
    private final GitCliAdapter gitCli;
    private final PlatformClientRegistry clientRegistry;
    private final Map<String, RepoCoordinate> githubCoordinateOverrides = new ConcurrentHashMap<>();

    public PackageBuildService(
            AccountService accountService,
            BindingService bindingService,
            DistributionService distributionService,
            GitCliAdapter gitCli,
            PlatformClientRegistry clientRegistry) {
        this.accountService = Objects.requireNonNull(accountService);
        this.bindingService = Objects.requireNonNull(bindingService);
        this.distributionService = Objects.requireNonNull(distributionService);
        this.gitCli = Objects.requireNonNull(gitCli);
        this.clientRegistry = Objects.requireNonNull(clientRegistry);
    }

    public void setGithubCoordinateOverride(String targetId, RepoCoordinate coordinate) {
        if (coordinate == null) {
            githubCoordinateOverrides.remove(targetId);
        } else {
            githubCoordinateOverrides.put(targetId, coordinate);
        }
    }

    public ProjectBuildInspection inspectBuildOptions(String bindingId) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        Path repoDir = Path.of(binding.targetPath());
        if (!Files.isDirectory(repoDir)) {
            throw new IllegalStateException("绑定项目目录不存在: " + repoDir);
        }

        String hostKey = AppBuildInfo.currentPlatformKey();
        String java21Home = detectJava21Home(repoDir);

        boolean hasMacScript = Files.isRegularFile(repoDir.resolve("packaging/package-macos.sh"));
        boolean hasWinScript = Files.isRegularFile(repoDir.resolve("packaging/package-windows.ps1"));
        boolean hasLinuxScript = Files.isRegularFile(repoDir.resolve("packaging/package-linux.sh"));
        boolean hasGithubWorkflow = Files.isRegularFile(repoDir.resolve(".github/workflows/" + RELEASE_WORKFLOW_FILE));
        boolean hasGiteeWorkflow = hasYamlUnder(repoDir.resolve(".gitee/workflows"));
        boolean hasGitcodeWorkflow = hasYamlUnder(repoDir.resolve(".gitcode/workflows"));

        List<DistributionTargetRecord> allTargets = resolveTargets(binding, repoDir);
        boolean primaryOnlyLocked = ReleasePublishService.isPrimaryOnlyLocked(allTargets);
        String primaryName = resolvePrimaryPlatformName(allTargets);
        String governanceSummary = primaryOnlyLocked
                ? "单主源模式：除主平台（" + primaryName + "）外均为镜像备份，云端构建已锁定仅允许主平台"
                : "多平台独立维护模式：可自由选择本机打包、主平台（" + primaryName + "）或独立维护平台云端构建";

        Optional<TargetAccountContext> ghCtx = findTargetContext(allTargets, PlatformType.GITHUB);
        String ghTargetId = ghCtx.map(c -> c.target().id()).orElse("");
        String ghFullPath = ghCtx.flatMap(c -> resolveCoord(c.target(), PlatformType.GITHUB))
                .map(RepoCoordinate::fullPath).orElse("");
        boolean ghTokenReady = ghCtx.isPresent() && hasConfiguredToken(ghCtx.get().account().id());

        boolean hasJdk21 = java21Home != null && !java21Home.isBlank();
        List<BuildTargetOption> options = new ArrayList<>();
        if (hasMacScript) {
            boolean armLocal = "mac-arm64".equals(hostKey);
            options.add(new BuildTargetOption(
                    BuildTargetId.MAC_ARM64_DMG,
                    "macOS Apple Silicon (.dmg 安装镜像)",
                    "mac-arm64",
                    null,
                    armLocal,
                    false,
                    armLocal && hasJdk21,
                    armLocal
                            ? "可在当前 Mac 直接打包并自动加入发布附件"
                            : "仅可在 Apple Silicon Mac 本机构建，或使用下方云端构建"
            ));
            options.add(new BuildTargetOption(
                    BuildTargetId.MAC_ARM64_APP,
                    "macOS 应用包 (GitID Desktop.app)",
                    "mac-arm64",
                    null,
                    armLocal,
                    false,
                    armLocal && hasJdk21,
                    armLocal
                            ? "快速刷新本地 .app 用于测试体验（上传 Release 建议打 .dmg）"
                            : "仅可在 Apple Silicon Mac 本机构建"
            ));
            boolean x64Local = "mac-x64".equals(hostKey);
            options.add(new BuildTargetOption(
                    BuildTargetId.MAC_X64_DMG,
                    "macOS Intel x64 (.dmg 安装镜像)",
                    "mac-x64",
                    null,
                    x64Local,
                    false,
                    x64Local && hasJdk21,
                    x64Local
                            ? "可在当前 Intel Mac 直接打包并自动加入发布附件"
                            : "需 Intel Mac 或使用下方云端构建"
            ));
        }
        if (hasWinScript) {
            boolean winLocal = "win-x64".equals(hostKey);
            options.add(new BuildTargetOption(
                    BuildTargetId.WIN_X64_EXE,
                    "Windows 10/11 安装包 (.exe)",
                    "win-x64",
                    null,
                    winLocal,
                    false,
                    winLocal && hasJdk21,
                    winLocal
                            ? "可在当前 Windows 直接打包（需安装 Inno Setup 6）"
                            : "需 Windows 机器或使用下方云端构建"
            ));
        }
        if (hasLinuxScript) {
            boolean linuxLocal = "linux-x64".equals(hostKey) || "linux-arm64".equals(hostKey);
            options.add(new BuildTargetOption(
                    BuildTargetId.LINUX_X64_DEB,
                    "Linux Debian/Ubuntu (.deb)",
                    "linux-x64",
                    null,
                    linuxLocal,
                    false,
                    linuxLocal && hasJdk21,
                    linuxLocal
                            ? "可在当前 Linux 直接打包"
                            : "需 Linux 机器或使用下方云端构建"
            ));
            options.add(new BuildTargetOption(
                    BuildTargetId.LINUX_X64_RPM,
                    "Linux RHEL/Fedora (.rpm)",
                    "linux-x64",
                    null,
                    linuxLocal,
                    false,
                    linuxLocal && hasJdk21,
                    linuxLocal
                            ? "可在当前 Linux 直接打包（需 rpmbuild）"
                            : "需 Linux 机器或使用下方云端构建"
            ));
        }

        List<TargetAccountContext> orderedTargets = new ArrayList<>();
        for (DistributionTargetRecord t : allTargets) {
            orderedTargets.add(new TargetAccountContext(t, requireAccount(t.accountId())));
        }
        orderedTargets.sort(Comparator.comparingInt(c -> roleOrder(c.target().role())));

        for (TargetAccountContext ctx : orderedTargets) {
            PlatformType plat = ctx.account().platform();
            DistributionTargetRecord.Role role = ctx.target().role();
            String roleLabel = roleDisplay(role);
            boolean lockedOut = role == DistributionTargetRecord.Role.MIRROR
                    || (primaryOnlyLocked && role != DistributionTargetRecord.Role.PRIMARY);

            if (plat == PlatformType.GITHUB && hasGithubWorkflow) {
                boolean tokenReady = hasConfiguredToken(ctx.account().id());
                boolean selectable = !lockedOut && tokenReady;
                String hint;
                if (lockedOut) {
                    hint = "GitHub 当前角色为只读镜像备份（主平台为 " + primaryName
                            + "），已锁定不触发云端构建；如需使用 GitHub 云端打包，请先将其设为「独立维护」";
                } else if (!tokenReady) {
                    hint = "GitHub 账号尚未配置 PAT，请先在账号设置补充令牌";
                } else {
                    hint = "将触发 GitHub Actions 云端并行打全 4 平台安装包（" + ghFullPath + "）";
                }
                options.add(new BuildTargetOption(
                        BuildTargetId.CLOUD_GITHUB_ACTIONS,
                        "GitHub Actions 云端全平台构建（" + roleLabel + " · mac-arm64 + mac-x64 + win-x64 + linux-x64）",
                        "universal",
                        PlatformType.GITHUB,
                        false,
                        true,
                        selectable,
                        hint
                ));
            } else if (plat == PlatformType.GITEE && hasGiteeWorkflow) {
                String fullPath = resolveCoord(ctx.target(), PlatformType.GITEE)
                        .map(RepoCoordinate::fullPath).orElse(ctx.target().remoteName());
                String hint = lockedOut
                        ? "Gitee 当前角色为只读镜像备份（主平台为 " + primaryName + "），已锁定不触发云端构建"
                        : "Gitee Go 免费云端默认提供 Linux 构建机（Mac/Win 需自有 Agent），点击将打开流水线页面（" + fullPath + "）";
                options.add(new BuildTargetOption(
                        BuildTargetId.CLOUD_GITEE_GO,
                        "Gitee Go 云端构建（" + roleLabel + " · 官方免费仅 Linux）",
                        "linux-x64",
                        PlatformType.GITEE,
                        false,
                        true,
                        !lockedOut,
                        hint
                ));
            } else if (plat == PlatformType.GITCODE && hasGitcodeWorkflow) {
                String fullPath = resolveCoord(ctx.target(), PlatformType.GITCODE)
                        .map(RepoCoordinate::fullPath).orElse(ctx.target().remoteName());
                String hint = lockedOut
                        ? "GitCode 当前角色为只读镜像备份（主平台为 " + primaryName + "），已锁定不触发云端构建"
                        : "GitCode 免费云端默认提供 Linux 构建机（Mac/Win 需自托管 Runner），点击将打开流水线页面（" + fullPath + "）";
                options.add(new BuildTargetOption(
                        BuildTargetId.CLOUD_GITCODE_ACTIONS,
                        "GitCode Action 云端构建（" + roleLabel + " · 官方免费仅 Linux）",
                        "linux-x64",
                        PlatformType.GITCODE,
                        false,
                        true,
                        !lockedOut,
                        hint
                ));
            }
        }

        return new ProjectBuildInspection(
                binding.id(),
                repoDir.toString(),
                hostKey,
                java21Home,
                hasGithubWorkflow || hasGiteeWorkflow || hasGitcodeWorkflow,
                ghTargetId,
                ghFullPath,
                ghTokenReady,
                primaryOnlyLocked,
                primaryName,
                governanceSummary,
                options
        );
    }

    public PackageBuildReport buildPackages(
            String bindingId,
            String rawVersion,
            List<String> changelogItems,
            String minSupportedVersion,
            List<String> forceUpdateVersions,
            List<BuildTargetId> selectedTargets,
            Consumer<String> logCallback) throws IOException, SQLException {
        if (selectedTargets == null || selectedTargets.isEmpty()) {
            throw new IllegalArgumentException("请至少选择一个打包目标");
        }
        BindingRecord binding = requireBinding(bindingId);
        Path repoDir = Path.of(binding.targetPath());
        if (!Files.isDirectory(repoDir)) {
            throw new IllegalStateException("绑定项目目录不存在: " + repoDir);
        }

        String version = SemVer.parse(rawVersion == null || rawVersion.isBlank() ? "1.0.0" : rawVersion.trim()).formatted();
        String hostKey = AppBuildInfo.currentPlatformKey();
        String java21Home = detectJava21Home(repoDir);
        Path distDir = repoDir.getParent() != null ? repoDir.getParent() : repoDir.resolve("dist");
        Files.createDirectories(distDir);

        List<LocalBuildResult> localResults = new ArrayList<>();
        CloudBuildResult cloudResult = null;

        for (BuildTargetId targetId : selectedTargets) {
            if (targetId.isCloud()) {
                emitLog(logCallback, ">>> 正在处理云端构建目标：" + targetId + " (v" + version + ")...");
                cloudResult = triggerCloudBuild(
                        binding, repoDir, targetId, version, changelogItems, minSupportedVersion, forceUpdateVersions);
                emitLog(logCallback, cloudResult.message());
            } else {
                emitLog(logCallback, ">>> 开始本机打包目标：" + targetId + " (v" + version + ")...");
                LocalBuildResult res = runLocalBuild(repoDir, distDir, version, hostKey, java21Home, targetId, logCallback);
                localResults.add(res);
                emitLog(logCallback, res.message());
            }
        }

        long okCount = localResults.stream().filter(LocalBuildResult::success).count();
        StringBuilder summary = new StringBuilder();
        if (!localResults.isEmpty()) {
            summary.append("本机打包完成 ").append(okCount).append("/").append(localResults.size());
        }
        if (cloudResult != null) {
            if (!summary.isEmpty()) {
                summary.append("；");
            }
            summary.append(cloudResult.triggered() ? "已触发云端全平台构建" : "云端构建未触发");
        }
        return new PackageBuildReport(localResults, cloudResult, summary.toString());
    }

    public static String detectJava21Home(Path repoDir) {
        if (repoDir != null) {
            Path sdkmanrc = repoDir.resolve(".sdkmanrc");
            if (Files.isRegularFile(sdkmanrc)) {
                try {
                    for (String line : Files.readAllLines(sdkmanrc, StandardCharsets.UTF_8)) {
                        String trimmed = line.trim();
                        if (trimmed.startsWith("java=")) {
                            String candidateName = trimmed.substring(5).trim();
                            Path candidate = Path.of(System.getProperty("user.home"),
                                    ".sdkman", "candidates", "java", candidateName);
                            if (isValidJavaHomeWithJpackage(candidate)) {
                                return candidate.toString();
                            }
                        }
                    }
                } catch (IOException ignored) {
                }
            }
        }

        Path sdkmanJavaDir = Path.of(System.getProperty("user.home"), ".sdkman", "candidates", "java");
        if (Files.isDirectory(sdkmanJavaDir)) {
            try (Stream<Path> dirs = Files.list(sdkmanJavaDir)) {
                Optional<Path> match = dirs
                        .filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("21."))
                        .filter(PackageBuildService::isValidJavaHomeWithJpackage)
                        .sorted(Comparator.reverseOrder())
                        .findFirst();
                if (match.isPresent()) {
                    return match.get().toString();
                }
            } catch (IOException ignored) {
            }
        }

        String envHome = System.getenv("JAVA_HOME");
        if (envHome != null && !envHome.isBlank()) {
            Path p = Path.of(envHome.trim());
            if (isValidJavaHomeWithJpackage(p) && isJava21(p)) {
                return p.toString();
            }
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            try {
                Process proc = new ProcessBuilder("/usr/libexec/java_home", "-v", "21").start();
                if (proc.waitFor(5, TimeUnit.SECONDS) && proc.exitValue() == 0) {
                    String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                    if (!out.isEmpty() && isValidJavaHomeWithJpackage(Path.of(out))) {
                        return out;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    private LocalBuildResult runLocalBuild(
            Path repoDir,
            Path distDir,
            String version,
            String hostKey,
            String java21Home,
            BuildTargetId targetId,
            Consumer<String> logCallback) {
        String platKey = platformKeyForTarget(targetId);
        if (!isLocalSupported(targetId, hostKey)) {
            return new LocalBuildResult(
                    targetId, platKey, false, null, 0L, "",
                    "当前宿主机为 " + hostKey + "，不支持本机直接打包 " + platKey + "，请使用对应系统或勾选云端全平台构建。",
                    "");
        }
        if (java21Home == null || java21Home.isBlank()) {
            return new LocalBuildResult(
                    targetId, platKey, false, null, 0L, "",
                    "未探测到带 jpackage 的 JDK 21，请先安装 JDK 21 或通过 SDKMAN 配置 .sdkmanrc。",
                    "");
        }

        List<String> cmd = buildLocalCommand(repoDir, targetId);
        if (cmd.isEmpty()) {
            return new LocalBuildResult(
                    targetId, platKey, false, null, 0L, "",
                    "项目中缺少对应的打包脚本，无法执行打包。",
                    "");
        }

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(repoDir.toFile());
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("APP_VERSION", version);
        env.put("DIST_DIR", distDir.toString());
        env.put("JAVA_HOME", java21Home);
        String curPath = env.getOrDefault("PATH", "");
        env.put("PATH", Path.of(java21Home, "bin") + File.pathSeparator + curPath);

        Deque<String> tailLines = new ArrayDeque<>();
        try {
            Process proc = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String safe = SecretRedactor.redact(line);
                    emitLog(logCallback, safe);
                    if (tailLines.size() >= 30) {
                        tailLines.removeFirst();
                    }
                    tailLines.addLast(safe);
                }
            }
            boolean finished = proc.waitFor(BUILD_TIMEOUT_MINUTES, TimeUnit.MINUTES);
            if (!finished) {
                proc.destroyForcibly();
                return new LocalBuildResult(
                        targetId, platKey, false, null, 0L, "",
                        "打包执行超时（超过 " + BUILD_TIMEOUT_MINUTES + " 分钟）",
                        String.join("\n", tailLines));
            }
            if (proc.exitValue() != 0) {
                return new LocalBuildResult(
                        targetId, platKey, false, null, 0L, "",
                        "打包脚本退出码异常（exit=" + proc.exitValue() + "）",
                        String.join("\n", tailLines));
            }

            Optional<Path> artifactOpt = locateArtifact(distDir, version, targetId);
            if (artifactOpt.isEmpty()) {
                return new LocalBuildResult(
                        targetId, platKey, false, null, 0L, "",
                        "打包命令已退出，但未在输出目录找到预期产物：" + distDir,
                        String.join("\n", tailLines));
            }
            Path artifact = artifactOpt.get();
            if (Files.isRegularFile(artifact)) {
                long size = Files.size(artifact);
                String sha = ReleasePublishService.computeSha256(artifact);
                return new LocalBuildResult(
                        targetId, platKey, true, artifact, size, sha,
                        "打包成功：" + artifact.getFileName() + "（已计算 SHA-256 并自动添加到发布附件）",
                        String.join("\n", tailLines));
            }
            return new LocalBuildResult(
                    targetId, platKey, true, artifact, 0L, "",
                    "已刷新应用包：" + artifact.getFileName() + "（.app 目录不直接作为 Release 单文件上传，发版请选用 .dmg）",
                    String.join("\n", tailLines));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new LocalBuildResult(
                    targetId, platKey, false, null, 0L, "",
                    "打包过程被中断",
                    String.join("\n", tailLines));
        } catch (Exception e) {
            return new LocalBuildResult(
                    targetId, platKey, false, null, 0L, "",
                    "打包失败：" + SecretRedactor.redact(e.getMessage()),
                    String.join("\n", tailLines));
        }
    }

    private CloudBuildResult triggerCloudBuild(
            BindingRecord binding,
            Path repoDir,
            BuildTargetId cloudTargetId,
            String version,
            List<String> changelogItems,
            String minSupportedVersion,
            List<String> forceUpdateVersions) throws IOException, SQLException {
        List<DistributionTargetRecord> allTargets = resolveTargets(binding, repoDir);
        boolean primaryOnlyLocked = ReleasePublishService.isPrimaryOnlyLocked(allTargets);
        String primaryName = resolvePrimaryPlatformName(allTargets);

        PlatformType platform = switch (cloudTargetId) {
            case CLOUD_GITEE_GO -> PlatformType.GITEE;
            case CLOUD_GITCODE_ACTIONS -> PlatformType.GITCODE;
            default -> PlatformType.GITHUB;
        };

        Optional<TargetAccountContext> ctxOpt = findTargetContext(allTargets, platform);
        if (ctxOpt.isEmpty()) {
            return new CloudBuildResult(false, "",
                    "未找到 " + platform.displayName() + " 分发目标，请先在「一键分发」中添加该平台仓库");
        }
        TargetAccountContext ctx = ctxOpt.get();
        DistributionTargetRecord.Role role = ctx.target().role();
        if (role == DistributionTargetRecord.Role.MIRROR
                || (primaryOnlyLocked && role != DistributionTargetRecord.Role.PRIMARY)) {
            return new CloudBuildResult(false, "",
                    platform.displayName() + " 当前为只读镜像备份（主平台为 " + primaryName
                            + "），已按单主源规则锁定禁止用于云端打包；如需使用请先将其设为「独立维护」");
        }

        Optional<RepoCoordinate> coordOpt = resolveCoord(ctx.target(), platform);
        if (coordOpt.isEmpty()) {
            return new CloudBuildResult(false, "", "无法解析 " + platform.displayName() + " 仓库坐标：" + ctx.target().remoteUrl());
        }
        RepoCoordinate coord = coordOpt.get();

        if (cloudTargetId == BuildTargetId.CLOUD_GITEE_GO) {
            if (!hasYamlUnder(repoDir.resolve(".gitee/workflows"))) {
                return new CloudBuildResult(false, "", "项目未配置 .gitee/workflows/*.yml");
            }
            String url = coord.webBaseUrl() + "/" + coord.fullPath() + "/gitee_go";
            return new CloudBuildResult(true, url,
                    "已定位 Gitee Go 云端流水线（免费云端默认 Linux 构建机，Mac/Win 需自有 Agent），请点击「查看云端流水线」前往触发");
        }
        if (cloudTargetId == BuildTargetId.CLOUD_GITCODE_ACTIONS) {
            if (!hasYamlUnder(repoDir.resolve(".gitcode/workflows"))) {
                return new CloudBuildResult(false, "", "项目未配置 .gitcode/workflows/*.yml");
            }
            String url = coord.webBaseUrl() + "/" + coord.fullPath() + "/actions";
            return new CloudBuildResult(true, url,
                    "已定位 GitCode Action 云端流水线（免费云端默认 Linux 构建机，Mac/Win 需自托管 Runner），请点击「查看云端流水线」前往触发");
        }

        if (!Files.isRegularFile(repoDir.resolve(".github/workflows/" + RELEASE_WORKFLOW_FILE))) {
            return new CloudBuildResult(false, "", "项目未配置 .github/workflows/" + RELEASE_WORKFLOW_FILE);
        }
        Optional<char[]> tokenOpt = accountService.loadToken(ctx.account().id());
        if (tokenOpt.isEmpty()) {
            return new CloudBuildResult(false, coord.webBaseUrl() + "/" + coord.fullPath() + "/actions",
                    "GitHub 账号「" + ctx.account().label() + "」尚未配置 PAT，请先补充令牌");
        }

        PlatformClient client = clientRegistry.clientFor(PlatformType.GITHUB);
        if (!(client instanceof GitHubPlatformClient ghClient)) {
            return new CloudBuildResult(false, "", "GitHub 客户端适配器未就绪");
        }

        String branch = gitCli.currentBranch(repoDir).orElse("main");
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("version", version);
        inputs.put("min_supported_version", minSupportedVersion == null ? "" : minSupportedVersion.trim());
        inputs.put("force_update_versions", forceUpdateVersions == null ? "" : String.join(",", forceUpdateVersions));
        inputs.put("changelog", (changelogItems == null || changelogItems.isEmpty())
                ? "多平台打包正式发布"
                : String.join("|", changelogItems));

        char[] token = tokenOpt.get();
        try {
            PlatformModels.PlatformFetchOutcome<String> outcome =
                    ghClient.triggerWorkflowDispatch(coord, RELEASE_WORKFLOW_FILE, branch, inputs, token);
            if (outcome.degraded()) {
                String safeRaw = SecretRedactor.redact(outcome.warningMessage());
                ErrorTranslator.TranslatedError hint = ErrorTranslator.translate(safeRaw);
                String msg = !"GENERIC_GIT_ERROR".equals(hint.code())
                        ? "触发 GitHub Actions 失败：" + hint.title()
                                + "\n" + hint.plainExplanation()
                                + "\n建议处理：" + hint.suggestedAction()
                                + "\n原始信息：" + safeRaw
                        : "触发 GitHub Actions 失败：" + safeRaw;
                return new CloudBuildResult(
                        false,
                        outcome.fallbackWebUrl(),
                        msg);
            }
            return new CloudBuildResult(
                    true,
                    outcome.data(),
                    "已触发 GitHub Actions 云端 4 平台构建（分支 " + branch + "，版本 v" + version + "）");
        } finally {
            Arrays.fill(token, '\0');
        }
    }

    private List<DistributionTargetRecord> resolveTargets(BindingRecord binding, Path repoDir)
            throws IOException, SQLException {
        List<DistributionTargetRecord> targets = distributionService.listTargets(binding.id());
        if (!targets.isEmpty()) {
            return targets;
        }
        AccountRecord primary = requireAccount(binding.accountId());
        String originUrl = gitCli.getRemoteUrl(repoDir, "origin").orElse("");
        if (originUrl.isBlank()) {
            return List.of();
        }
        return List.of(new DistributionTargetRecord(
                DEFAULT_ORIGIN_TARGET_ID, binding.id(), primary.id(),
                "origin", originUrl, DistributionTargetRecord.Role.PRIMARY, 0));
    }

    private Optional<TargetAccountContext> findTargetContext(
            List<DistributionTargetRecord> targets, PlatformType platform) throws SQLException {
        TargetAccountContext fallback = null;
        for (DistributionTargetRecord t : targets) {
            AccountRecord acc = requireAccount(t.accountId());
            if (acc.platform() == platform) {
                TargetAccountContext candidate = new TargetAccountContext(t, acc);
                if (t.role() == DistributionTargetRecord.Role.PRIMARY) {
                    return Optional.of(candidate);
                }
                if (fallback == null) {
                    fallback = candidate;
                }
            }
        }
        return Optional.ofNullable(fallback);
    }

    private Optional<RepoCoordinate> resolveCoord(DistributionTargetRecord target, PlatformType platform) {
        String apiOverride = clientRegistry.resolveApiBaseOverride(platform);
        if (platform == PlatformType.GITHUB) {
            RepoCoordinate override = githubCoordinateOverrides.get(target.id());
            if (override != null) {
                if (apiOverride != null && !apiOverride.isBlank() && !apiOverride.equals(override.apiBaseUrl())) {
                    return Optional.of(new RepoCoordinate(
                            override.platform(), override.host(), override.owner(), override.repoName(),
                            apiOverride, override.webBaseUrl()));
                }
                return Optional.of(override);
            }
        }
        try {
            return Optional.of(RepoCoordinate.parse(platform, target.remoteUrl(), apiOverride));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private String resolvePrimaryPlatformName(List<DistributionTargetRecord> targets) throws SQLException {
        DistributionTargetRecord primary = targets.stream()
                .filter(t -> t.role() == DistributionTargetRecord.Role.PRIMARY)
                .findFirst()
                .orElse(targets.isEmpty() ? null : targets.get(0));
        if (primary == null) {
            return "主平台";
        }
        return requireAccount(primary.accountId()).platform().displayName();
    }

    private static boolean hasYamlUnder(Path dir) {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile)
                    .anyMatch(p -> {
                        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                        return n.endsWith(".yml") || n.endsWith(".yaml");
                    });
        } catch (IOException e) {
            return false;
        }
    }

    private static int roleOrder(DistributionTargetRecord.Role role) {
        return switch (role) {
            case PRIMARY -> 0;
            case INDEPENDENT -> 1;
            case MIRROR -> 2;
        };
    }

    private static String roleDisplay(DistributionTargetRecord.Role role) {
        return switch (role) {
            case PRIMARY -> "主平台";
            case INDEPENDENT -> "独立维护";
            case MIRROR -> "镜像备份";
        };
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

    private static List<String> buildLocalCommand(Path repoDir, BuildTargetId targetId) {
        return switch (targetId) {
            case MAC_ARM64_DMG, MAC_X64_DMG -> {
                Path s = repoDir.resolve("packaging/package-macos.sh");
                yield Files.isRegularFile(s) ? List.of("bash", s.toString()) : List.of();
            }
            case MAC_ARM64_APP -> {
                Path s = repoDir.resolve("packaging/package-macos.sh");
                yield Files.isRegularFile(s) ? List.of("bash", s.toString(), "--app-image-only") : List.of();
            }
            case WIN_X64_EXE -> {
                Path s = repoDir.resolve("packaging/package-windows.ps1");
                yield Files.isRegularFile(s)
                        ? List.of("powershell", "-ExecutionPolicy", "Bypass", "-File", s.toString())
                        : List.of();
            }
            case LINUX_X64_DEB -> {
                Path s = repoDir.resolve("packaging/package-linux.sh");
                yield Files.isRegularFile(s) ? List.of("bash", s.toString(), "deb") : List.of();
            }
            case LINUX_X64_RPM -> {
                Path s = repoDir.resolve("packaging/package-linux.sh");
                yield Files.isRegularFile(s) ? List.of("bash", s.toString(), "rpm") : List.of();
            }
            case CLOUD_GITHUB_ACTIONS, CLOUD_GITEE_GO, CLOUD_GITCODE_ACTIONS -> List.of();
        };
    }

    private static Optional<Path> locateArtifact(Path distDir, String version, BuildTargetId targetId) throws IOException {
        return switch (targetId) {
            case MAC_ARM64_DMG -> findMatchingArtifact(distDir,
                    "GitID-Desktop-" + version + "-mac-arm64.dmg", "-mac-arm64.dmg");
            case MAC_X64_DMG -> findMatchingArtifact(distDir,
                    "GitID-Desktop-" + version + "-mac-x64.dmg", "-mac-x64.dmg");
            case MAC_ARM64_APP -> {
                Path app = distDir.resolve("GitID Desktop.app");
                yield Files.isDirectory(app) ? Optional.of(app) : Optional.empty();
            }
            case WIN_X64_EXE -> findMatchingArtifact(distDir,
                    "GitID-Desktop-" + version + "-Win10-11-Setup.exe", ".exe");
            case LINUX_X64_DEB -> findMatchingArtifact(distDir,
                    "gitid-desktop_" + version + "_amd64.deb", ".deb");
            case LINUX_X64_RPM -> findMatchingArtifact(distDir, "", ".rpm");
            case CLOUD_GITHUB_ACTIONS, CLOUD_GITEE_GO, CLOUD_GITCODE_ACTIONS -> Optional.empty();
        };
    }

    private static Optional<Path> findMatchingArtifact(Path distDir, String exactName, String suffix) throws IOException {
        if (!exactName.isBlank()) {
            Path exact = distDir.resolve(exactName);
            if (Files.isRegularFile(exact)) {
                return Optional.of(exact);
            }
        }
        if (!Files.isDirectory(distDir)) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.list(distDir)) {
            return files.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(suffix.toLowerCase(Locale.ROOT)))
                    .max(Comparator.comparingLong(p -> {
                        try {
                            return Files.getLastModifiedTime(p).toMillis();
                        } catch (IOException e) {
                            return 0L;
                        }
                    }));
        }
    }

    private static boolean isLocalSupported(BuildTargetId targetId, String hostKey) {
        return switch (targetId) {
            case MAC_ARM64_DMG, MAC_ARM64_APP -> "mac-arm64".equals(hostKey);
            case MAC_X64_DMG -> "mac-x64".equals(hostKey);
            case WIN_X64_EXE -> "win-x64".equals(hostKey);
            case LINUX_X64_DEB, LINUX_X64_RPM -> "linux-x64".equals(hostKey) || "linux-arm64".equals(hostKey);
            case CLOUD_GITHUB_ACTIONS, CLOUD_GITEE_GO, CLOUD_GITCODE_ACTIONS -> false;
        };
    }

    private static String platformKeyForTarget(BuildTargetId targetId) {
        return switch (targetId) {
            case MAC_ARM64_DMG, MAC_ARM64_APP -> "mac-arm64";
            case MAC_X64_DMG -> "mac-x64";
            case WIN_X64_EXE -> "win-x64";
            case LINUX_X64_DEB, LINUX_X64_RPM -> "linux-x64";
            case CLOUD_GITHUB_ACTIONS, CLOUD_GITEE_GO, CLOUD_GITCODE_ACTIONS -> "universal";
        };
    }

    private static boolean isValidJavaHomeWithJpackage(Path javaHome) {
        if (javaHome == null || !Files.isDirectory(javaHome)) {
            return false;
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String binName = os.contains("win") ? "jpackage.exe" : "jpackage";
        return Files.isExecutable(javaHome.resolve("bin").resolve(binName));
    }

    private static boolean isJava21(Path javaHome) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        Path javaBin = javaHome.resolve("bin").resolve(os.contains("win") ? "java.exe" : "java");
        if (!Files.isExecutable(javaBin)) {
            return false;
        }
        try {
            Process proc = new ProcessBuilder(javaBin.toString(), "-version").redirectErrorStream(true).start();
            if (!proc.waitFor(5, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return false;
            }
            String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return out.contains("\"21.") || out.contains(" 21.");
        } catch (Exception e) {
            return false;
        }
    }

    private static void emitLog(Consumer<String> logCallback, String msg) {
        if (logCallback != null && msg != null) {
            logCallback.accept(msg);
        }
    }

    private BindingRecord requireBinding(String bindingId) throws SQLException {
        return bindingService.findById(bindingId)
                .orElseThrow(() -> new IllegalArgumentException("未找到项目绑定: " + bindingId));
    }

    private AccountRecord requireAccount(String accountId) throws SQLException {
        return accountService.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + accountId));
    }

    private record TargetAccountContext(DistributionTargetRecord target, AccountRecord account) {
    }
}
