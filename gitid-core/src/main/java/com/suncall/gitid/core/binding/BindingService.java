package com.suncall.gitid.core.binding;

import com.suncall.gitid.core.account.AccountService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.git.LocalRepoInspector;
import com.suncall.gitid.core.guard.HookGuardInstaller;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.storage.DatabaseManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages directory/repository bindings, repo-local identity application, fingerprint relocation recovery,
 * and the "Clone with Identity" wizard (P0-05, P0-06, P0-16).
 */
public final class BindingService {

    public record RemoteChannelItem(
            String remoteName,
            String currentUrl,
            String suggestedUrl,
            boolean needsRewrite
    ) {
    }

    public record RepoChannelStatus(
            String expectedAlias,
            String platformHost,
            boolean sshIsolatedAccount,
            List<RemoteChannelItem> remotes
    ) {
        public List<RemoteChannelItem> remotesNeedingRewrite() {
            return remotes.stream().filter(RemoteChannelItem::needsRewrite).toList();
        }

        public boolean needsRewrite() {
            return remotes.stream().anyMatch(RemoteChannelItem::needsRewrite);
        }
    }

    private static final Pattern SCP_URL_PATTERN = Pattern.compile("^git@([^:]+):(.+)$");
    private static final Pattern SCHEME_URL_PATTERN = Pattern.compile("^(https?|ssh)://(?:[^@/]+@)?([^/:]+)(?::\\d+)?/(.+)$");

    private final AppPaths paths;
    private final DatabaseManager db;
    private final AccountService accountService;
    private final LocalRepoInspector inspector;
    private final GitCliAdapter gitCli;
    private final HookGuardInstaller hookInstaller;

    public BindingService(
            AppPaths paths,
            DatabaseManager db,
            AccountService accountService,
            LocalRepoInspector inspector,
            GitCliAdapter gitCli,
            HookGuardInstaller hookInstaller) {
        this.paths = paths;
        this.db = db;
        this.accountService = accountService;
        this.inspector = inspector;
        this.gitCli = gitCli;
        this.hookInstaller = hookInstaller;
    }

    public String rewriteUrlToAlias(String rawUrl, PlatformType platform, String hostAlias) {
        if (rawUrl == null || rawUrl.isBlank() || hostAlias == null || hostAlias.isBlank()) {
            return rawUrl;
        }
        String trimmed = rawUrl.trim();
        String expectedHost = platform.defaultHost();
        if (expectedHost == null || expectedHost.isBlank()) {
            return trimmed;
        }
        Matcher scp = SCP_URL_PATTERN.matcher(trimmed);
        if (scp.matches()) {
            String host = scp.group(1);
            String repoPath = scp.group(2);
            if (host.equalsIgnoreCase(expectedHost) || host.startsWith("gitid-")) {
                return "git@" + hostAlias + ":" + repoPath;
            }
            return trimmed;
        }
        Matcher scheme = SCHEME_URL_PATTERN.matcher(trimmed);
        if (scheme.matches()) {
            String host = scheme.group(2);
            String repoPath = scheme.group(3);
            if (host.equalsIgnoreCase(expectedHost) || host.toLowerCase(Locale.ROOT).startsWith("gitid-")) {
                return "git@" + hostAlias + ":" + (repoPath.endsWith(".git") ? repoPath : repoPath + ".git");
            }
        }
        return trimmed;
    }

    /**
     * Inspects all git remotes in a repository to determine which ones match the account's platform
     * and still need rewriting to the account's isolated SSH host alias.
     */
    public RepoChannelStatus inspectChannelStatus(Path repoDir, AccountRecord account) throws IOException {
        LocalRepoInspector.RepoStatus status = inspector.inspect(repoDir);
        return buildChannelStatus(status, account);
    }

    /**
     * Rewrites all remotes in the repository that match the account's platform to its isolated SSH host alias.
     */
    public List<RemoteChannelItem> rewriteRemotesToAlias(Path repoDir, String accountId) throws IOException, SQLException {
        AccountRecord account = accountService.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + accountId));
        return rewriteRemotesToAlias(repoDir, account);
    }

    /**
     * Rewrites all remotes in the repository that match the given account's platform to its isolated SSH host alias.
     */
    public List<RemoteChannelItem> rewriteRemotesToAlias(Path repoDir, AccountRecord account) throws IOException {
        LocalRepoInspector.RepoStatus status = inspector.inspect(repoDir);
        RepoChannelStatus channelStatus = buildChannelStatus(status, account);
        if (!channelStatus.sshIsolatedAccount()) {
            return List.of();
        }
        Path repoRoot = Path.of(status.rootPath());
        List<RemoteChannelItem> rewritten = new ArrayList<>();
        for (RemoteChannelItem item : channelStatus.remotesNeedingRewrite()) {
            gitCli.setRemoteUrl(repoRoot, item.remoteName(), item.suggestedUrl());
            rewritten.add(item);
        }
        return rewritten;
    }

    private RepoChannelStatus buildChannelStatus(LocalRepoInspector.RepoStatus status, AccountRecord account) {
        boolean sshIsolated = account != null
                && account.authType() == AuthType.SSH
                && account.sshHostAlias() != null
                && !account.sshHostAlias().isBlank();
        String expectedAlias = sshIsolated ? account.sshHostAlias() : "";
        String platformHost = account != null && account.platform().defaultHost() != null
                ? account.platform().defaultHost()
                : "";

        List<RemoteChannelItem> items = new ArrayList<>();
        for (Map.Entry<String, String> entry : status.remotes().entrySet()) {
            String remoteName = entry.getKey();
            String rawUrl = entry.getValue();
            if (sshIsolated && shouldRewriteRemoteForAccount(rawUrl, account)) {
                String suggested = rewriteUrlToAlias(rawUrl, account.platform(), account.sshHostAlias());
                boolean needs = !suggested.equals(rawUrl.trim());
                items.add(new RemoteChannelItem(remoteName, rawUrl, suggested, needs));
            } else {
                items.add(new RemoteChannelItem(remoteName, rawUrl, rawUrl, false));
            }
        }
        return new RepoChannelStatus(expectedAlias, platformHost, sshIsolated, items);
    }

    private boolean shouldRewriteRemoteForAccount(String rawUrl, AccountRecord account) {
        if (rawUrl == null || rawUrl.isBlank()
                || account == null
                || account.authType() != AuthType.SSH
                || account.sshHostAlias() == null
                || account.sshHostAlias().isBlank()) {
            return false;
        }
        String expectedHost = account.platform().defaultHost();
        if (expectedHost == null || expectedHost.isBlank()) {
            return false;
        }
        String trimmed = rawUrl.trim();
        String host = extractRemoteHost(trimmed);
        if (host == null || host.isBlank()) {
            return false;
        }
        String platformAliasPrefix = "gitid-" + account.platform().name().toLowerCase(Locale.ROOT) + "-";
        return host.equalsIgnoreCase(expectedHost)
                || (host.toLowerCase(Locale.ROOT).startsWith(platformAliasPrefix)
                && !host.equalsIgnoreCase(account.sshHostAlias()));
    }

    private static String extractRemoteHost(String trimmedUrl) {
        Matcher scp = SCP_URL_PATTERN.matcher(trimmedUrl);
        if (scp.matches()) {
            return scp.group(1);
        }
        Matcher scheme = SCHEME_URL_PATTERN.matcher(trimmedUrl);
        if (scheme.matches()) {
            return scheme.group(2);
        }
        return null;
    }

    public BindingRecord bindRepository(
            Path repoDir,
            String accountId,
            boolean rewriteOriginToAlias,
            boolean installGuard) throws IOException, SQLException {
        AccountRecord account = accountService.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + accountId));
        LocalRepoInspector.RepoStatus status = inspector.inspect(repoDir);
        Path repoRoot = Path.of(status.rootPath());

        // Apply repo-local identity only (never touch --global)
        gitCli.setLocalConfig(repoRoot, "user.name", account.username());
        gitCli.setLocalConfig(repoRoot, "user.email", account.email());

        if (rewriteOriginToAlias && account.authType() == AuthType.SSH) {
            rewriteRemotesToAlias(repoRoot, account);
        }

        if (installGuard) {
            hookInstaller.installPrePushGuard(repoRoot, account);
        }

        Optional<BindingRecord> existing = findByPathOrFingerprint(repoRoot.toString(), status.fingerprint());
        if (existing.isPresent()) {
            String id = existing.get().id();
            try (Connection conn = db.openConnection();
                 PreparedStatement ps = conn.prepareStatement("""
                         UPDATE bindings
                         SET account_id = ?, target_path = ?, repo_fingerprint = ?
                         WHERE id = ?
                         """)) {
                ps.setString(1, accountId);
                ps.setString(2, repoRoot.toString());
                ps.setString(3, status.fingerprint());
                ps.setString(4, id);
                ps.executeUpdate();
            }
            return new BindingRecord(id, accountId, repoRoot.toString(), status.fingerprint(),
                    existing.get().scope(), existing.get().priority(), existing.get().createdAt());
        }

        String id = "bind-" + UUID.randomUUID().toString().substring(0, 8);
        String createdAt = Instant.now().toString();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO bindings(id, account_id, target_path, repo_fingerprint, scope, priority, created_at)
                     VALUES (?, ?, ?, ?, 'LOCAL', 100, ?)
                     """)) {
            ps.setString(1, id);
            ps.setString(2, accountId);
            ps.setString(3, repoRoot.toString());
            ps.setString(4, status.fingerprint());
            ps.setString(5, createdAt);
            ps.executeUpdate();
        }
        return new BindingRecord(id, accountId, repoRoot.toString(), status.fingerprint(),
                BindingRecord.Scope.LOCAL, 100, createdAt);
    }

    public BindingRecord cloneWithAccount(
            String accountId,
            String rawUrl,
            Path targetDir,
            boolean installGuard) throws IOException, SQLException {
        AccountRecord account = accountService.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + accountId));
        String cloneUrl = account.authType() == AuthType.SSH
                ? rewriteUrlToAlias(rawUrl, account.platform(), account.sshHostAlias())
                : rawUrl;
        GitCliAdapter.CommandResult res = gitCli.cloneRepository(cloneUrl, targetDir, paths.sshConfigPath());
        if (!res.isSuccess()) {
            throw new IOException("使用指定身份克隆失败: " + res.combinedOutput());
        }
        return bindRepository(targetDir, accountId, false, installGuard);
    }

    public Optional<BindingRecord> resolveBindingForPath(Path path) throws SQLException, IOException {
        Path normalized = path.toAbsolutePath().normalize();
        List<BindingRecord> all = listBindings();

        // Nearest path match first (most specific path depth wins)
        Optional<BindingRecord> pathMatch = all.stream()
                .filter(b -> normalized.startsWith(Path.of(b.targetPath()).normalize()))
                .max(Comparator.comparingInt((BindingRecord b) -> Path.of(b.targetPath()).getNameCount())
                        .thenComparingInt(BindingRecord::priority));
        if (pathMatch.isPresent()) {
            return pathMatch;
        }

        // Fingerprint relocation recovery when repository directory was moved/renamed
        if (inspector.isGitRepository(normalized)) {
            LocalRepoInspector.RepoStatus status = inspector.inspect(normalized);
            Optional<BindingRecord> fpMatch = all.stream()
                    .filter(b -> Objects.equals(b.repoFingerprint(), status.fingerprint()))
                    .findFirst();
            if (fpMatch.isPresent()) {
                BindingRecord old = fpMatch.get();
                updateBindingPath(old.id(), status.rootPath());
                return Optional.of(new BindingRecord(
                        old.id(), old.accountId(), status.rootPath(), old.repoFingerprint(),
                        old.scope(), old.priority(), old.createdAt()));
            }
        }
        return Optional.empty();
    }

    public Optional<BindingRecord> findById(String bindingId) throws SQLException {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT id, account_id, target_path, repo_fingerprint, scope, priority, created_at
                     FROM bindings WHERE id = ?
                     """)) {
            ps.setString(1, bindingId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public BindingRecord rebindAccount(String bindingId, String newAccountId, boolean updateGuard)
            throws IOException, SQLException {
        return rebindAccount(bindingId, newAccountId, updateGuard, true);
    }

    public BindingRecord rebindAccount(
            String bindingId,
            String newAccountId,
            boolean updateGuard,
            boolean rewriteMatchingRemotes) throws IOException, SQLException {
        BindingRecord existing = findById(bindingId)
                .orElseThrow(() -> new IllegalArgumentException("未找到项目绑定: " + bindingId));
        AccountRecord nextAccount = accountService.findById(newAccountId)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + newAccountId));
        Path repoRoot = Path.of(existing.targetPath());

        gitCli.setLocalConfig(repoRoot, "user.name", nextAccount.username());
        gitCli.setLocalConfig(repoRoot, "user.email", nextAccount.email());
        if (rewriteMatchingRemotes && nextAccount.authType() == AuthType.SSH) {
            rewriteRemotesToAlias(repoRoot, nextAccount);
        }
        if (updateGuard) {
            hookInstaller.installPrePushGuard(repoRoot, nextAccount);
        }

        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE bindings SET account_id = ? WHERE id = ?")) {
            ps.setString(1, newAccountId);
            ps.setString(2, bindingId);
            ps.executeUpdate();
        }
        return new BindingRecord(
                existing.id(), newAccountId, existing.targetPath(), existing.repoFingerprint(),
                existing.scope(), existing.priority(), existing.createdAt());
    }

    /**
     * Propagates updated account identity (`user.name`, `user.email`, and installed pre-push guard)
     * to all currently accessible bound repositories belonging to that account.
     */
    public int syncAccountIdentityToBoundRepos(String accountId) throws SQLException {
        if (accountId == null || accountId.isBlank()) {
            return 0;
        }
        Optional<AccountRecord> accountOpt = accountService.findById(accountId);
        if (accountOpt.isEmpty()) {
            return 0;
        }
        AccountRecord account = accountOpt.get();
        int synced = 0;
        for (BindingRecord binding : listBindings()) {
            if (!accountId.equals(binding.accountId())) {
                continue;
            }
            Path repoRoot = Path.of(binding.targetPath());
            if (!Files.isDirectory(repoRoot) || !inspector.isGitRepository(repoRoot)) {
                continue;
            }
            try {
                gitCli.setLocalConfig(repoRoot, "user.name", account.username());
                gitCli.setLocalConfig(repoRoot, "user.email", account.email());
                if (hookInstaller.isGuardInstalled(repoRoot)) {
                    hookInstaller.installPrePushGuard(repoRoot, account);
                }
                synced++;
            } catch (IOException ignored) {
                // Skip individual inaccessible/read-only repositories so account saving never breaks.
            }
        }
        return synced;
    }

    public List<BindingRecord> listBindings() throws SQLException {
        List<BindingRecord> list = new ArrayList<>();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT id, account_id, target_path, repo_fingerprint, scope, priority, created_at
                     FROM bindings ORDER BY created_at DESC
                     """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
        }
        return list;
    }

    public void deleteBinding(String bindingId) throws SQLException {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM bindings WHERE id = ?")) {
            ps.setString(1, bindingId);
            ps.executeUpdate();
        }
    }

    private Optional<BindingRecord> findByPathOrFingerprint(String targetPath, String fingerprint) throws SQLException {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT id, account_id, target_path, repo_fingerprint, scope, priority, created_at
                     FROM bindings WHERE target_path = ? OR repo_fingerprint = ? LIMIT 1
                     """)) {
            ps.setString(1, targetPath);
            ps.setString(2, fingerprint);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    private void updateBindingPath(String bindingId, String newPath) throws SQLException {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE bindings SET target_path = ? WHERE id = ?")) {
            ps.setString(1, newPath);
            ps.setString(2, bindingId);
            ps.executeUpdate();
        }
    }

    private static BindingRecord mapRow(ResultSet rs) throws SQLException {
        return new BindingRecord(
                rs.getString("id"),
                rs.getString("account_id"),
                rs.getString("target_path"),
                rs.getString("repo_fingerprint"),
                BindingRecord.Scope.valueOf(rs.getString("scope")),
                rs.getInt("priority"),
                rs.getString("created_at")
        );
    }
}
