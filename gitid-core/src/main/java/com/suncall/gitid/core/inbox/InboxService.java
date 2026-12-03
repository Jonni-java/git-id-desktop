package com.suncall.gitid.core.inbox;

import com.suncall.gitid.core.account.AccountService;
import com.suncall.gitid.core.binding.BindingService;
import com.suncall.gitid.core.distribution.DistributionService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.platform.PlatformClient;
import com.suncall.gitid.core.platform.PlatformClientRegistry;
import com.suncall.gitid.core.platform.PlatformModels;
import com.suncall.gitid.core.platform.RepoCoordinate;
import com.suncall.gitid.core.storage.AppPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Aggregates PRs & Issues across all configured platforms, sends identity-isolated replies,
 * and pulls/merges secondary-platform PRs locally before multi-platform distribution (P1-20).
 */
public final class InboxService {

    private static final String DEFAULT_TARGET_ID = "__default_origin__";

    private final AppPaths paths;
    private final AccountService accountService;
    private final BindingService bindingService;
    private final DistributionService distributionService;
    private final GitCliAdapter gitCli;
    private final PlatformClientRegistry clientRegistry;
    private final Map<String, RepoCoordinate> coordinateOverrides = new ConcurrentHashMap<>();

    public InboxService(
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
    }

    /**
     * Allows tests or custom setups using local bare repos to supply explicit platform repository coordinates.
     */
    public void setRepoCoordinateOverride(String targetId, RepoCoordinate coordinate) {
        if (coordinate == null) {
            coordinateOverrides.remove(targetId);
        } else {
            coordinateOverrides.put(targetId, coordinate);
        }
    }

    public InboxModels.InboxSyncResult fetchAllInbox() throws IOException, SQLException {
        List<InboxModels.ProjectInboxEntry> allEntries = new ArrayList<>();
        List<InboxModels.PlatformDegradationNotice> allDegradations = new ArrayList<>();
        for (BindingRecord binding : bindingService.listBindings()) {
            InboxModels.InboxSyncResult part = fetchProjectInbox(binding.id());
            allEntries.addAll(part.entries());
            allDegradations.addAll(part.degradations());
        }
        allEntries.sort(Comparator.comparing(
                (InboxModels.ProjectInboxEntry e) -> e.item().updatedAt() == null ? "" : e.item().updatedAt(),
                Comparator.reverseOrder()));
        return new InboxModels.InboxSyncResult(allEntries, allDegradations);
    }

    public InboxModels.InboxSyncResult fetchProjectInbox(String bindingId) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        List<DistributionTargetRecord> targets = resolveTargets(binding);

        List<InboxModels.ProjectInboxEntry> entries = new ArrayList<>();
        List<InboxModels.PlatformDegradationNotice> degradations = new ArrayList<>();

        for (DistributionTargetRecord target : targets) {
            AccountRecord account = requireAccount(target.accountId());
            PlatformClient client = clientRegistry.clientFor(account.platform());
            Optional<RepoCoordinate> coordOpt = resolveCoordinateSafe(target, account.platform());
            if (coordOpt.isEmpty()) {
                degradations.add(new InboxModels.PlatformDegradationNotice(
                        target.id(), account.platform(), target.remoteName(),
                        "远端地址非 HTTP/SSH 仓库坐标，跳过平台 API 拉取。", ""));
                continue;
            }
            RepoCoordinate coord = coordOpt.get();
            Optional<char[]> tokenOpt = accountService.loadToken(account.id());
            if (tokenOpt.isEmpty()) {
                degradations.add(new InboxModels.PlatformDegradationNotice(
                        target.id(), account.platform(), target.remoteName(),
                        "账号「" + account.label() + "」尚未配置访问令牌（PAT），请先补充令牌或前往网页查看。",
                        client.buildWebUrl(coord, PlatformModels.InboxItemType.PULL_REQUEST, 0)));
                continue;
            }

            char[] token = tokenOpt.get();
            try {
                PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> prRes =
                        client.listPullRequests(coord, token);
                collectItems(binding.id(), target, account, prRes, entries, degradations);

                PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> issueRes =
                        client.listIssues(coord, token);
                collectItems(binding.id(), target, account, issueRes, entries, degradations);
            } finally {
                Arrays.fill(token, '\0');
            }
        }

        entries.sort(Comparator.comparing(
                (InboxModels.ProjectInboxEntry e) -> e.item().updatedAt() == null ? "" : e.item().updatedAt(),
                Comparator.reverseOrder()));
        return new InboxModels.InboxSyncResult(entries, degradations);
    }

    public PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformComment>> listComments(
            String bindingId,
            String targetId,
            PlatformModels.InboxItemType type,
            long number) throws IOException, SQLException {
        ResolvedTarget ctx = resolveTargetContext(bindingId, targetId);
        char[] token = requireToken(ctx.account());
        try {
            return ctx.client().listComments(ctx.coordinate(), type, number, token);
        } finally {
            Arrays.fill(token, '\0');
        }
    }

    public PlatformModels.PlatformFetchOutcome<PlatformModels.PlatformComment> replyComment(
            String bindingId,
            String targetId,
            PlatformModels.InboxItemType type,
            long number,
            String body) throws IOException, SQLException {
        if (body == null || body.isBlank()) {
            throw new IllegalArgumentException("评论内容不能为空");
        }
        ResolvedTarget ctx = resolveTargetContext(bindingId, targetId);
        char[] token = requireToken(ctx.account());
        try {
            return ctx.client().postComment(ctx.coordinate(), type, number, body.trim(), token);
        } finally {
            Arrays.fill(token, '\0');
        }
    }

    public PlatformModels.PlatformFetchOutcome<Boolean> closePullRequest(
            String bindingId,
            String targetId,
            long number,
            String optionalThanksComment) throws IOException, SQLException {
        ResolvedTarget ctx = resolveTargetContext(bindingId, targetId);
        char[] token = requireToken(ctx.account());
        try {
            if (optionalThanksComment != null && !optionalThanksComment.isBlank()) {
                PlatformModels.PlatformFetchOutcome<PlatformModels.PlatformComment> commentRes =
                        ctx.client().postComment(
                                ctx.coordinate(),
                                PlatformModels.InboxItemType.PULL_REQUEST,
                                number,
                                optionalThanksComment.trim(),
                                token);
                if (commentRes.degraded()) {
                    return PlatformModels.PlatformFetchOutcome.degraded(
                            false, commentRes.warningMessage(), commentRes.fallbackWebUrl());
                }
            }
            return ctx.client().closePullRequest(ctx.coordinate(), number, token);
        } finally {
            Arrays.fill(token, '\0');
        }
    }

    public InboxModels.LocalMergeResult pullAndMergePrLocally(
            String bindingId,
            String targetId,
            long prNumber,
            InboxModels.LocalMergeMode mode) throws IOException, SQLException {
        Objects.requireNonNull(mode, "mode is required");
        BindingRecord binding = requireBinding(bindingId);
        DistributionTargetRecord target = findTarget(binding, targetId);
        AccountRecord account = requireAccount(target.accountId());
        PlatformClient client = clientRegistry.clientFor(account.platform());
        Path repoDir = Path.of(binding.targetPath());

        if (!gitCli.isWorkingTreeClean(repoDir)) {
            return new InboxModels.LocalMergeResult(
                    false, "", "", false,
                    "当前本地仓库有未提交的修改，为防止覆盖工作进度，已阻止本地合入操作，请先提交或 stash。",
                    "git status"
            );
        }

        String originalBranch = gitCli.currentBranch(repoDir)
                .orElseThrow(() -> new IllegalStateException("当前仓库处于游离 HEAD 状态，请先切回主分支再合入 PR。"));
        String prRef = client.buildPrFetchRef(prNumber);
        String reviewBranch = "gitid/pr-" + account.platform().name().toLowerCase(Locale.ROOT) + "-" + prNumber;
        Path sshConfig = Files.exists(paths.sshConfigPath()) ? paths.sshConfigPath() : null;

        GitCliAdapter.CommandResult fetchRes = gitCli.fetchRef(
                repoDir, target.remoteName(), prRef + ":" + reviewBranch, sshConfig);
        if (!fetchRes.isSuccess()) {
            return new InboxModels.LocalMergeResult(
                    false, reviewBranch, originalBranch, false,
                    "拉取 PR #" + prNumber + " 引用（" + prRef + "）失败: " + fetchRes.combinedOutput(),
                    "请检查远端名称 " + target.remoteName() + " 与网络连通性。"
            );
        }

        if (mode == InboxModels.LocalMergeMode.PREVIEW_BRANCH_ONLY) {
            gitCli.checkoutBranch(repoDir, reviewBranch);
            return new InboxModels.LocalMergeResult(
                    true, reviewBranch, originalBranch, false,
                    "已将 PR #" + prNumber + " 拉取到本地审查分支 " + reviewBranch + "，你可以本地运行测试审查。",
                    "审查无误后切回 " + originalBranch + " 并执行合并，随后一键分发全平台。"
            );
        }

        gitCli.checkoutBranch(repoDir, originalBranch);
        GitCliAdapter.CommandResult mergeRes = gitCli.mergeNoFf(
                repoDir,
                reviewBranch,
                "Merge PR #" + prNumber + " from " + account.platform().displayName() + " (" + target.remoteName() + ")"
        );
        if (!mergeRes.isSuccess()) {
            gitCli.mergeAbort(repoDir);
            return new InboxModels.LocalMergeResult(
                    false, reviewBranch, originalBranch, false,
                    "自动合并发生冲突，已安全回滚 merge，保留审查分支 " + reviewBranch + " 供手工处理: " + mergeRes.combinedOutput(),
                    "git merge " + reviewBranch
            );
        }

        return new InboxModels.LocalMergeResult(
                true, reviewBranch, originalBranch, true,
                "已在本地将 " + account.platform().displayName() + " PR #" + prNumber + " 合入 " + originalBranch + "（完整保留原作者提交署名，避免网页直接合入导致三边分叉）。",
                "下一步请调用一键分发将最新主分支推送至全部平台，并可留言答谢后关闭原平台 PR。"
        );
    }

    private void collectItems(
            String bindingId,
            DistributionTargetRecord target,
            AccountRecord account,
            PlatformModels.PlatformFetchOutcome<List<PlatformModels.PlatformInboxItem>> outcome,
            List<InboxModels.ProjectInboxEntry> entries,
            List<InboxModels.PlatformDegradationNotice> degradations) {
        if (outcome.degraded()) {
            boolean alreadyNotified = degradations.stream()
                    .anyMatch(d -> d.targetId().equals(target.id()) && d.platform() == account.platform());
            if (!alreadyNotified) {
                degradations.add(new InboxModels.PlatformDegradationNotice(
                        target.id(), account.platform(), target.remoteName(),
                        outcome.warningMessage(), outcome.fallbackWebUrl()));
            }
            return;
        }
        if (outcome.data() != null) {
            for (PlatformModels.PlatformInboxItem item : outcome.data()) {
                entries.add(new InboxModels.ProjectInboxEntry(
                        bindingId, target.id(), account.id(), account.label(),
                        target.remoteName(), target.role(), item));
            }
        }
    }

    private List<DistributionTargetRecord> resolveTargets(BindingRecord binding) throws IOException, SQLException {
        List<DistributionTargetRecord> configured = distributionService.listTargets(binding.id());
        if (!configured.isEmpty()) {
            return configured;
        }
        String originUrl = gitCli.getRemoteUrl(Path.of(binding.targetPath()), "origin").orElse("");
        if (originUrl.isBlank()) {
            return List.of();
        }
        return List.of(new DistributionTargetRecord(
                DEFAULT_TARGET_ID, binding.id(), binding.accountId(),
                "origin", originUrl, DistributionTargetRecord.Role.PRIMARY, 0));
    }

    private DistributionTargetRecord findTarget(BindingRecord binding, String targetId) throws IOException, SQLException {
        return resolveTargets(binding).stream()
                .filter(t -> t.id().equals(targetId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未找到分发目标: " + targetId));
    }

    private ResolvedTarget resolveTargetContext(String bindingId, String targetId) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        DistributionTargetRecord target = findTarget(binding, targetId);
        AccountRecord account = requireAccount(target.accountId());
        PlatformClient client = clientRegistry.clientFor(account.platform());
        RepoCoordinate coord = resolveCoordinateSafe(target, account.platform())
                .orElseThrow(() -> new IllegalArgumentException("无法解析目标仓库坐标: " + target.remoteUrl()));
        return new ResolvedTarget(target, account, client, coord);
    }

    private Optional<RepoCoordinate> resolveCoordinateSafe(DistributionTargetRecord target, PlatformType platform) {
        RepoCoordinate override = coordinateOverrides.get(target.id());
        if (override != null) {
            String apiOverride = clientRegistry.resolveApiBaseOverride(platform);
            if (apiOverride != null && !apiOverride.isBlank() && !apiOverride.equals(override.apiBaseUrl())) {
                return Optional.of(new RepoCoordinate(
                        override.platform(), override.host(), override.owner(), override.repoName(),
                        apiOverride, override.webBaseUrl()));
            }
            return Optional.of(override);
        }
        try {
            String apiOverride = clientRegistry.resolveApiBaseOverride(platform);
            return Optional.of(RepoCoordinate.parse(platform, target.remoteUrl(), apiOverride));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private char[] requireToken(AccountRecord account) throws SQLException {
        return accountService.loadToken(account.id())
                .orElseThrow(() -> new IllegalStateException(
                        "账号「" + account.label() + "」尚未配置访问令牌（PAT），请先在账号设置中保存令牌。"));
    }

    private BindingRecord requireBinding(String bindingId) throws SQLException {
        return bindingService.findById(bindingId)
                .orElseThrow(() -> new IllegalArgumentException("未找到项目绑定: " + bindingId));
    }

    private AccountRecord requireAccount(String accountId) throws SQLException {
        return accountService.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + accountId));
    }

    private record ResolvedTarget(
            DistributionTargetRecord target,
            AccountRecord account,
            PlatformClient client,
            RepoCoordinate coordinate
    ) {
    }
}
