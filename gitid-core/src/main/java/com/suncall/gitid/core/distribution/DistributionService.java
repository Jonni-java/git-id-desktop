package com.suncall.gitid.core.distribution;

import com.suncall.gitid.core.account.AccountService;
import com.suncall.gitid.core.binding.BindingService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.storage.DatabaseManager;
import com.suncall.gitid.core.verify.ErrorTranslator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-platform 1-Primary-N-Targets distribution & mirror backup service (P1-05, P1-06).
 */
public final class DistributionService {

    private static final Pattern DELETED_REF_PATTERN = Pattern.compile("(?m)^\\s*-\\s+\\[deleted]\\s+(\\S+)");
    private static final Pattern SCP_HOST_PATTERN = Pattern.compile("^[^@\\s]+@([^:]+):.+$");
    private static final Pattern SCHEME_HOST_PATTERN = Pattern.compile("^(?:https?|ssh)://(?:[^@/]+@)?([^/:]+)(?::\\d+)?/.*$");

    public static Optional<PlatformType> detectPlatformFromUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return Optional.empty();
        }
        String trimmed = rawUrl.trim();
        if (trimmed.startsWith("/") || trimmed.startsWith("file://")) {
            return Optional.empty();
        }
        String host = null;
        Matcher scp = SCP_HOST_PATTERN.matcher(trimmed);
        if (scp.matches()) {
            host = scp.group(1);
        } else {
            Matcher scheme = SCHEME_HOST_PATTERN.matcher(trimmed);
            if (scheme.matches()) {
                host = scheme.group(1);
            }
        }
        if (host == null || host.isBlank()) {
            return Optional.empty();
        }
        String lower = host.toLowerCase(Locale.ROOT);
        if ("github.com".equals(lower) || lower.startsWith("gitid-github-")) {
            return Optional.of(PlatformType.GITHUB);
        }
        if ("gitee.com".equals(lower) || lower.startsWith("gitid-gitee-")) {
            return Optional.of(PlatformType.GITEE);
        }
        if ("gitcode.com".equals(lower) || lower.startsWith("gitid-gitcode-")) {
            return Optional.of(PlatformType.GITCODE);
        }
        if ("gitlab.com".equals(lower) || lower.startsWith("gitid-gitlab-")) {
            return Optional.of(PlatformType.GITLAB);
        }
        return Optional.empty();
    }

    public enum PushOutcome {
        PUSHED,
        SKIPPED_UP_TO_DATE,
        STOPPED_DIVERGED,
        BLOCKED_MIRROR_EXTRA_COMMITS,
        BLOCKED_DELETE_CONFIRM_REQUIRED,
        FAILED
    }

    public record TargetPushReport(
            String targetId,
            String remoteName,
            PlatformType platform,
            DistributionTargetRecord.Role role,
            PushOutcome outcome,
            String branch,
            int ahead,
            int behind,
            List<String> deletedRefs,
            String message,
            List<String> suggestedCommands
    ) {
    }

    public record MirrorPreview(
            String targetId,
            String remoteName,
            boolean blockedByExtraCommits,
            List<String> extraRemoteRefs,
            List<String> refsToDelete,
            String rawDryRunOutput,
            String summary
    ) {
    }

    public record DistributionBatchResult(
            String bindingId,
            String branch,
            List<TargetPushReport> targetReports,
            List<GovernanceDiffAdvisor.GovernanceReminder> governanceReminders
    ) {
    }

    private final AppPaths paths;
    private final DatabaseManager db;
    private final AccountService accountService;
    private final BindingService bindingService;
    private final GitCliAdapter gitCli;
    private final GovernanceDiffAdvisor governanceAdvisor;

    public DistributionService(
            AppPaths paths,
            DatabaseManager db,
            AccountService accountService,
            BindingService bindingService,
            GitCliAdapter gitCli) {
        this.paths = Objects.requireNonNull(paths);
        this.db = Objects.requireNonNull(db);
        this.accountService = Objects.requireNonNull(accountService);
        this.bindingService = Objects.requireNonNull(bindingService);
        this.gitCli = Objects.requireNonNull(gitCli);
        this.governanceAdvisor = new GovernanceDiffAdvisor();
    }

    public List<DistributionTargetRecord> listTargets(String bindingId) throws SQLException {
        List<DistributionTargetRecord> list = new ArrayList<>();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT id, binding_id, account_id, remote_name, remote_url, role, sort_order
                     FROM distribution_targets
                     WHERE binding_id = ?
                     ORDER BY sort_order ASC, id ASC
                     """)) {
            ps.setString(1, bindingId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    public DistributionTargetRecord addTarget(
            String bindingId,
            String accountId,
            String remoteName,
            String rawRemoteUrl,
            DistributionTargetRecord.Role role,
            boolean syncLocalRemote) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        AccountRecord account = requireAccount(accountId);
        Objects.requireNonNull(role, "role is required");
        if (remoteName == null || remoteName.isBlank()) {
            throw new IllegalArgumentException("remote 名称不能为空");
        }
        if (rawRemoteUrl == null || rawRemoteUrl.isBlank()) {
            throw new IllegalArgumentException("远端仓库地址不能为空");
        }
        String cleanRemoteName = remoteName.trim();
        List<DistributionTargetRecord> existing = listTargets(bindingId);
        if (role == DistributionTargetRecord.Role.PRIMARY
                && existing.stream().anyMatch(t -> t.role() == DistributionTargetRecord.Role.PRIMARY)) {
            throw new IllegalStateException("该项目已存在主平台，请先新增为从平台再通过「设为主平台」切换。");
        }
        if (existing.stream().anyMatch(t -> t.remoteName().equalsIgnoreCase(cleanRemoteName))) {
            throw new IllegalArgumentException("remote 名称已存在: " + cleanRemoteName);
        }

        Optional<PlatformType> detectedPlatform = detectPlatformFromUrl(rawRemoteUrl);
        if (detectedPlatform.isPresent() && detectedPlatform.get() != account.platform()) {
            throw new IllegalArgumentException(
                    "仓库地址属于 " + detectedPlatform.get().displayName()
                            + "，但当前选择的目标账号是 " + account.platform().displayName()
                            + "（" + account.label() + "），请切换为对应平台账号后再添加。");
        }

        String effectiveUrl = resolveEffectiveRemoteUrl(rawRemoteUrl.trim(), account);
        int sortOrder = role == DistributionTargetRecord.Role.PRIMARY
                ? 0
                : existing.stream().mapToInt(DistributionTargetRecord::sortOrder).max().orElse(0) + 1;
        String id = "tgt-" + UUID.randomUUID().toString().substring(0, 8);

        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO distribution_targets(id, binding_id, account_id, remote_name, remote_url, role, sort_order)
                     VALUES (?, ?, ?, ?, ?, ?, ?)
                     """)) {
            ps.setString(1, id);
            ps.setString(2, bindingId);
            ps.setString(3, accountId);
            ps.setString(4, cleanRemoteName);
            ps.setString(5, effectiveUrl);
            ps.setString(6, role.name().toLowerCase(Locale.ROOT));
            ps.setInt(7, sortOrder);
            ps.executeUpdate();
        }

        if (syncLocalRemote) {
            Path repoDir = Path.of(binding.targetPath());
            Optional<String> existingUrl = gitCli.getRemoteUrl(repoDir, cleanRemoteName);
            if (existingUrl.isPresent()) {
                if (!existingUrl.get().equals(effectiveUrl)) {
                    gitCli.setRemoteUrl(repoDir, cleanRemoteName, effectiveUrl);
                }
            } else {
                gitCli.addRemote(repoDir, cleanRemoteName, effectiveUrl);
            }
        }
        return new DistributionTargetRecord(id, bindingId, accountId, cleanRemoteName, effectiveUrl, role, sortOrder);
    }

    public DistributionTargetRecord updateTargetRole(
            String bindingId,
            String targetId,
            DistributionTargetRecord.Role newRole) throws SQLException {
        if (newRole == DistributionTargetRecord.Role.PRIMARY) {
            throw new IllegalArgumentException("请使用 promoteToPrimary 切换主平台");
        }
        DistributionTargetRecord target = requireTarget(bindingId, targetId);
        if (target.role() == DistributionTargetRecord.Role.PRIMARY) {
            throw new IllegalStateException("主平台不能直接降级，请通过「设为主平台」指定新主平台");
        }
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE distribution_targets SET role = ? WHERE id = ? AND binding_id = ?")) {
            ps.setString(1, newRole.name().toLowerCase(Locale.ROOT));
            ps.setString(2, targetId);
            ps.setString(3, bindingId);
            ps.executeUpdate();
        }
        return new DistributionTargetRecord(
                target.id(), target.bindingId(), target.accountId(),
                target.remoteName(), target.remoteUrl(), newRole, target.sortOrder());
    }

    public void removeTarget(String bindingId, String targetId, boolean removeLocalRemote) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        DistributionTargetRecord target = requireTarget(bindingId, targetId);
        if (target.role() == DistributionTargetRecord.Role.PRIMARY) {
            throw new IllegalStateException("不能直接删除主平台目标，请先切换其他平台为主平台。");
        }
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM distribution_targets WHERE id = ? AND binding_id = ?")) {
            ps.setString(1, targetId);
            ps.setString(2, bindingId);
            ps.executeUpdate();
        }
        if (removeLocalRemote) {
            Path repoDir = Path.of(binding.targetPath());
            if (gitCli.getRemoteUrl(repoDir, target.remoteName()).isPresent()) {
                gitCli.removeRemote(repoDir, target.remoteName());
            }
        }
    }

    public List<DistributionTargetRecord> promoteToPrimary(
            String bindingId,
            String newPrimaryTargetId,
            DistributionTargetRecord.Role demoteFormerPrimaryTo) throws IOException, SQLException {
        if (demoteFormerPrimaryTo != DistributionTargetRecord.Role.INDEPENDENT
                && demoteFormerPrimaryTo != DistributionTargetRecord.Role.MIRROR) {
            throw new IllegalArgumentException("原主平台降级后的角色只能是 INDEPENDENT 或 MIRROR");
        }
        BindingRecord binding = requireBinding(bindingId);
        List<DistributionTargetRecord> all = listTargets(bindingId);
        DistributionTargetRecord nextPrimary = all.stream()
                .filter(t -> t.id().equals(newPrimaryTargetId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未找到分发目标: " + newPrimaryTargetId));
        if (nextPrimary.role() == DistributionTargetRecord.Role.PRIMARY) {
            return all;
        }

        Optional<DistributionTargetRecord> formerPrimaryOpt = all.stream()
                .filter(t -> t.role() == DistributionTargetRecord.Role.PRIMARY)
                .findFirst();

        Set<String> usedRemoteNames = new HashSet<>();
        for (DistributionTargetRecord t : all) {
            usedRemoteNames.add(t.remoteName());
        }

        Path repoDir = Path.of(binding.targetPath());
        String demotedRemoteName = null;
        if (formerPrimaryOpt.isPresent()) {
            DistributionTargetRecord former = formerPrimaryOpt.get();
            AccountRecord formerAccount = requireAccount(former.accountId());
            if ("origin".equalsIgnoreCase(former.remoteName())) {
                usedRemoteNames.remove(former.remoteName());
                demotedRemoteName = pickNonConflictingRemoteName(formerAccount.platform(), usedRemoteNames);
                usedRemoteNames.add(demotedRemoteName);
            } else {
                demotedRemoteName = former.remoteName();
            }

            // Safely rename local git remotes without losing remote URLs
            if (gitCli.getRemoteUrl(repoDir, former.remoteName()).isPresent()
                    && !demotedRemoteName.equals(former.remoteName())) {
                if (gitCli.getRemoteUrl(repoDir, demotedRemoteName).isPresent()) {
                    gitCli.removeRemote(repoDir, demotedRemoteName);
                }
                gitCli.renameRemote(repoDir, former.remoteName(), demotedRemoteName);
            }
        }

        if (!"origin".equalsIgnoreCase(nextPrimary.remoteName())) {
            if (gitCli.getRemoteUrl(repoDir, "origin").isPresent()) {
                String orphanBackup = pickNonConflictingRemoteName(PlatformType.GITEA, usedRemoteNames);
                gitCli.renameRemote(repoDir, "origin", orphanBackup);
            }
            if (gitCli.getRemoteUrl(repoDir, nextPrimary.remoteName()).isPresent()) {
                gitCli.renameRemote(repoDir, nextPrimary.remoteName(), "origin");
            } else {
                gitCli.addRemote(repoDir, "origin", nextPrimary.remoteUrl());
            }
        }

        int newDemotedOrder = Math.max(1, nextPrimary.sortOrder());
        try (Connection conn = db.openConnection()) {
            conn.setAutoCommit(false);
            try {
                if (formerPrimaryOpt.isPresent()) {
                    DistributionTargetRecord former = formerPrimaryOpt.get();
                    try (PreparedStatement ps = conn.prepareStatement("""
                            UPDATE distribution_targets
                            SET role = ?, remote_name = ?, sort_order = ?
                            WHERE id = ?
                            """)) {
                        ps.setString(1, demoteFormerPrimaryTo.name().toLowerCase(Locale.ROOT));
                        ps.setString(2, demotedRemoteName);
                        ps.setInt(3, newDemotedOrder);
                        ps.setString(4, former.id());
                        ps.executeUpdate();
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement("""
                        UPDATE distribution_targets
                        SET role = 'primary', remote_name = 'origin', sort_order = 0
                        WHERE id = ?
                        """)) {
                    ps.setString(1, nextPrimary.id());
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        }

        bindingService.rebindAccount(bindingId, nextPrimary.accountId(), true);
        return listTargets(bindingId);
    }

    private record MirrorEvaluation(MirrorPreview preview, boolean remoteHasTags) {
    }

    public MirrorPreview previewMirrorPush(String bindingId, String targetId) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        DistributionTargetRecord target = requireTarget(bindingId, targetId);
        AccountRecord account = requireAccount(target.accountId());
        return evaluateMirrorState(binding, target, account).preview();
    }

    private MirrorEvaluation evaluateMirrorState(
            BindingRecord binding, DistributionTargetRecord target, AccountRecord account) throws IOException {
        Path repoDir = Path.of(binding.targetPath());
        ensureLocalRemote(repoDir, target, account);
        Path sshConfig = sshConfigIfExists();

        Map<String, String> remoteRefs = gitCli.lsRemoteHeadsAndTags(repoDir, target.remoteName(), sshConfig);
        List<String> extraRemoteRefs = new ArrayList<>();
        boolean remoteHasTags = false;
        for (Map.Entry<String, String> entry : remoteRefs.entrySet()) {
            if (entry.getKey().startsWith("refs/tags/")) {
                remoteHasTags = true;
            }
            if (!gitCli.isContainedInLocalHeadsOrTags(repoDir, entry.getValue())) {
                extraRemoteRefs.add(entry.getKey() + " (" + abbreviateSha(entry.getValue()) + ")");
            }
        }

        GitCliAdapter.CommandResult dryRun = gitCli.pushMirrorDryRun(
                repoDir, target.remoteName(), sshConfig, remoteHasTags);
        String combined = dryRun.combinedOutput();
        List<String> refsToDelete = parseDeletedRefs(combined);
        boolean blocked = !extraRemoteRefs.isEmpty();

        String summary;
        if (blocked) {
            summary = "检测到镜像目标 " + target.remoteName() + " 存在本地没有的提交（可能被人在网页合入或修改），已自动阻止覆盖。";
        } else if (!refsToDelete.isEmpty()) {
            summary = "预演发现镜像目标 " + target.remoteName() + " 将删除 " + refsToDelete.size() + " 个分支/标签，需二次确认。";
        } else {
            summary = "镜像预演通过，可安全单向镜像到 " + target.remoteName() + "。";
        }

        MirrorPreview preview = new MirrorPreview(
                target.id(), target.remoteName(), blocked,
                extraRemoteRefs, refsToDelete, combined, summary);
        return new MirrorEvaluation(preview, remoteHasTags);
    }

    public TargetPushReport executeMirrorPush(
            String bindingId,
            String targetId,
            boolean confirmDeleteRefs) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        DistributionTargetRecord target = requireTarget(bindingId, targetId);
        AccountRecord account = requireAccount(target.accountId());
        Path repoDir = Path.of(binding.targetPath());

        MirrorEvaluation evaluation = evaluateMirrorState(binding, target, account);
        MirrorPreview preview = evaluation.preview();
        if (preview.blockedByExtraCommits()) {
            return new TargetPushReport(
                    target.id(), target.remoteName(), account.platform(), target.role(),
                    PushOutcome.BLOCKED_MIRROR_EXTRA_COMMITS,
                    "", 0, preview.extraRemoteRefs().size(), preview.refsToDelete(),
                    preview.summary() + " 未在本地包含的远端分支: " + String.join(", ", preview.extraRemoteRefs()),
                    List.of(
                            "git fetch " + target.remoteName(),
                            "在 GitID「开源收件箱」将该变更拉回本地审查合并后再分发"
                    )
            );
        }

        if (!preview.refsToDelete().isEmpty() && !confirmDeleteRefs) {
            return new TargetPushReport(
                    target.id(), target.remoteName(), account.platform(), target.role(),
                    PushOutcome.BLOCKED_DELETE_CONFIRM_REQUIRED,
                    "", 0, 0, preview.refsToDelete(),
                    "镜像模式将删除以下远端分支/标签，请确认后再执行: " + String.join(", ", preview.refsToDelete()),
                    List.of("确认删除清单后重新触发镜像推送")
            );
        }

        GitCliAdapter.CommandResult pushRes = gitCli.pushMirror(
                repoDir, target.remoteName(), sshConfigIfExists(), evaluation.remoteHasTags());
        if (!pushRes.isSuccess()) {
            return buildPushFailureReport(
                    target, account, "", "镜像推送失败: ", pushRes.combinedOutput(), preview.refsToDelete());
        }
        return new TargetPushReport(
                target.id(), target.remoteName(), account.platform(), target.role(),
                PushOutcome.PUSHED, "mirror", 0, 0, preview.refsToDelete(),
                "已安全完成单向镜像备份（" + target.remoteName() + "）",
                List.of()
        );
    }

    public DistributionBatchResult pushAllTargets(
            String bindingId,
            String branchOrNull,
            boolean confirmMirrorDeletes) throws IOException, SQLException {
        BindingRecord binding = requireBinding(bindingId);
        Path repoDir = Path.of(binding.targetPath());
        String branch = (branchOrNull == null || branchOrNull.isBlank())
                ? gitCli.currentBranch(repoDir).orElseThrow(() -> new IllegalStateException("当前仓库处于游离 HEAD 状态，请先指定分支"))
                : branchOrNull.trim();

        List<DistributionTargetRecord> targets = listTargets(bindingId);
        Map<String, AccountRecord> accountCache = new HashMap<>();
        PlatformType primaryPlatform = requireAccount(binding.accountId()).platform();
        for (DistributionTargetRecord t : targets) {
            AccountRecord acc = accountCache.computeIfAbsent(t.accountId(), id -> {
                try {
                    return requireAccount(id);
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            });
            if (t.role() == DistributionTargetRecord.Role.PRIMARY) {
                primaryPlatform = acc.platform();
            }
        }

        List<TargetPushReport> reports = new ArrayList<>();
        for (DistributionTargetRecord target : targets) {
            AccountRecord account = accountCache.get(target.accountId());
            try {
                if (target.role() == DistributionTargetRecord.Role.MIRROR) {
                    reports.add(executeMirrorPush(bindingId, target.id(), confirmMirrorDeletes));
                } else {
                    reports.add(pushIndependentOrPrimary(repoDir, branch, target, account));
                }
            } catch (IOException ex) {
                String msg = (ex.getMessage() == null || ex.getMessage().isBlank())
                        ? "远端连接或推送失败"
                        : ex.getMessage();
                reports.add(new TargetPushReport(
                        target.id(),
                        target.remoteName(),
                        account.platform(),
                        target.role(),
                        PushOutcome.FAILED,
                        target.role() == DistributionTargetRecord.Role.MIRROR ? "" : branch,
                        0,
                        0,
                        List.of(),
                        msg,
                        List.of()
                ));
            }
        }

        List<GovernanceDiffAdvisor.GovernanceReminder> reminders = governanceAdvisor.advise(
                primaryPlatform,
                targets,
                accountId -> accountCache.get(accountId).platform());
        return new DistributionBatchResult(bindingId, branch, reports, reminders);
    }

    private TargetPushReport pushIndependentOrPrimary(
            Path repoDir,
            String branch,
            DistributionTargetRecord target,
            AccountRecord account) throws IOException {
        ensureLocalRemote(repoDir, target, account);
        Path sshConfig = sshConfigIfExists();

        Map<String, String> remoteHeads = gitCli.lsRemoteHeadsAndTags(repoDir, target.remoteName(), sshConfig);
        String targetBranchRef = "refs/heads/" + branch;
        if (remoteHeads.containsKey(targetBranchRef)) {
            String trackingRef = "refs/remotes/" + target.remoteName() + "/" + branch;
            GitCliAdapter.CommandResult fetchRes = gitCli.fetchRef(
                    repoDir, target.remoteName(), "+" + targetBranchRef + ":" + trackingRef, sshConfig);
            if (!fetchRes.isSuccess()) {
                return new TargetPushReport(
                        target.id(), target.remoteName(), account.platform(), target.role(),
                        PushOutcome.FAILED, branch, 0, 0, List.of(),
                        "拉取远端状态失败: " + fetchRes.combinedOutput(),
                        List.of("git fetch " + target.remoteName())
                );
            }
            GitCliAdapter.AheadBehind ab = gitCli.revListAheadBehind(repoDir, targetBranchRef, trackingRef);
            if (ab.behind() > 0) {
                return new TargetPushReport(
                        target.id(), target.remoteName(), account.platform(), target.role(),
                        PushOutcome.STOPPED_DIVERGED, branch, ab.ahead(), ab.behind(), List.of(),
                        String.format("检测到 %s/%s 分叉或落后（本地领先 %d，远端领先 %d），已暂停推送该平台，绝不强推覆盖。",
                                target.remoteName(), branch, ab.ahead(), ab.behind()),
                        List.of(
                                "git fetch " + target.remoteName(),
                                "git rebase " + target.remoteName() + "/" + branch + "  # 或合并远端改动后再推送"
                        )
                );
            }
            if (ab.ahead() == 0) {
                return new TargetPushReport(
                        target.id(), target.remoteName(), account.platform(), target.role(),
                        PushOutcome.SKIPPED_UP_TO_DATE, branch, 0, 0, List.of(),
                        target.remoteName() + "/" + branch + " 已是最新状态",
                        List.of()
                );
            }
        }

        GitCliAdapter.CommandResult pushRes = gitCli.pushBranch(repoDir, target.remoteName(), branch, sshConfig);
        if (!pushRes.isSuccess()) {
            return buildPushFailureReport(
                    target, account, branch, "推送失败: ", pushRes.combinedOutput(), List.of());
        }
        return new TargetPushReport(
                target.id(), target.remoteName(), account.platform(), target.role(),
                PushOutcome.PUSHED, branch, 0, 0, List.of(),
                "已成功推送分支 " + branch + " 至 " + target.remoteName(),
                List.of()
        );
    }

    private static TargetPushReport buildPushFailureReport(
            DistributionTargetRecord target,
            AccountRecord account,
            String branch,
            String prefix,
            String rawOutput,
            List<String> deletedRefs) {
        String raw = rawOutput == null ? "" : rawOutput.trim();
        ErrorTranslator.TranslatedError err = ErrorTranslator.translate(raw);
        if ("HASH_ALGORITHM_UNSUPPORTED".equals(err.code())) {
            return new TargetPushReport(
                    target.id(), target.remoteName(), account.platform(), target.role(),
                    PushOutcome.FAILED, branch, 0, 0, deletedRefs,
                    prefix + "本地仓库为 SHA-256 格式，但 " + account.platform().displayName()
                            + " 目前仅支持标准 SHA-1 仓库，请将本地仓库转为 SHA-1 后再分发。（原始报错：" + raw + "）",
                    List.of("git rev-parse --show-object-format", "git config --global init.defaultObjectFormat sha1")
            );
        }
        if ("REMOTE_IMAGE_REPOSITORY_READONLY".equals(err.code())) {
            return new TargetPushReport(
                    target.id(), target.remoteName(), account.platform(), target.role(),
                    PushOutcome.FAILED, branch, 0, 0, deletedRefs,
                    prefix + account.platform().displayName()
                            + " 上的目标仓库是只读镜像导入仓，禁止直接推送。请关闭该仓库的镜像同步或删掉重建为普通空白仓库。（原始报错：" + raw + "）",
                    List.of()
            );
        }
        return new TargetPushReport(
                target.id(), target.remoteName(), account.platform(), target.role(),
                PushOutcome.FAILED, branch, 0, 0, deletedRefs,
                prefix + raw,
                List.of()
        );
    }

    private void ensureLocalRemote(Path repoDir, DistributionTargetRecord target, AccountRecord account) throws IOException {
        if (target.remoteUrl() == null || target.remoteUrl().isBlank()) {
            return;
        }
        String effectiveUrl = resolveEffectiveRemoteUrl(target.remoteUrl().trim(), account);
        Optional<String> existingUrl = gitCli.getRemoteUrl(repoDir, target.remoteName());
        if (existingUrl.isEmpty()) {
            gitCli.addRemote(repoDir, target.remoteName(), effectiveUrl);
        } else if (!existingUrl.get().trim().equals(effectiveUrl)) {
            gitCli.setRemoteUrl(repoDir, target.remoteName(), effectiveUrl);
        }
    }

    private String resolveEffectiveRemoteUrl(String rawUrl, AccountRecord account) {
        if (account.authType() != AuthType.SSH) {
            return rawUrl;
        }
        if (rawUrl.startsWith("/") || rawUrl.startsWith("file://")) {
            return rawUrl;
        }
        return bindingService.rewriteUrlToAlias(rawUrl, account.platform(), account.sshHostAlias());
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

    private DistributionTargetRecord requireTarget(String bindingId, String targetId) throws SQLException {
        return listTargets(bindingId).stream()
                .filter(t -> t.id().equals(targetId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未找到分发目标: " + targetId));
    }

    private static List<String> parseDeletedRefs(String output) {
        List<String> deleted = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return deleted;
        }
        Matcher m = DELETED_REF_PATTERN.matcher(output);
        while (m.find()) {
            deleted.add(m.group(1).trim());
        }
        return deleted;
    }

    private static String pickNonConflictingRemoteName(PlatformType platform, Set<String> usedNames) {
        String base = platform.name().toLowerCase(Locale.ROOT);
        if (usedNames.stream().noneMatch(n -> n.equalsIgnoreCase(base))) {
            return base;
        }
        for (int i = 2; i < 100; i++) {
            String candidate = base + "-" + i;
            if (usedNames.stream().noneMatch(n -> n.equalsIgnoreCase(candidate))) {
                return candidate;
            }
        }
        return base + "-" + UUID.randomUUID().toString().substring(0, 4);
    }

    private static String abbreviateSha(String sha) {
        return sha != null && sha.length() > 7 ? sha.substring(0, 7) : sha;
    }

    private static DistributionTargetRecord mapRow(ResultSet rs) throws SQLException {
        return new DistributionTargetRecord(
                rs.getString("id"),
                rs.getString("binding_id"),
                rs.getString("account_id"),
                rs.getString("remote_name"),
                rs.getString("remote_url"),
                DistributionTargetRecord.Role.valueOf(rs.getString("role").toUpperCase(Locale.ROOT)),
                rs.getInt("sort_order")
        );
    }
}
