package com.suncall.gitid.core.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.suncall.gitid.core.account.AccountService;
import com.suncall.gitid.core.binding.BindingService;
import com.suncall.gitid.core.config.AtomicConfigWriter;
import com.suncall.gitid.core.distribution.DistributionService;
import com.suncall.gitid.core.distribution.PackageBuildService;
import com.suncall.gitid.core.distribution.ReleasePublishService;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.git.LocalRepoInspector;
import com.suncall.gitid.core.guard.HookGuardInstaller;
import com.suncall.gitid.core.inbox.InboxService;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.EnvironmentSummary;
import com.suncall.gitid.core.model.SnapshotRecord;
import com.suncall.gitid.core.model.UninstallMode;
import com.suncall.gitid.core.model.UninstallPreview;
import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.platform.PlatformClientRegistry;
import com.suncall.gitid.core.security.CredentialVault;
import com.suncall.gitid.core.security.CredentialVaultFactory;
import com.suncall.gitid.core.security.SecretRedactor;
import com.suncall.gitid.core.ssh.KnownHostsManager;
import com.suncall.gitid.core.ssh.SshConfigManager;
import com.suncall.gitid.core.ssh.SshKeyManager;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.storage.DatabaseManager;
import com.suncall.gitid.core.storage.OsCompatibility;
import com.suncall.gitid.core.storage.PreferencesStore;
import com.suncall.gitid.core.storage.SingleInstanceLock;
import com.suncall.gitid.core.update.AppBuildInfo;
import com.suncall.gitid.core.update.SemVer;
import com.suncall.gitid.core.update.UpdateCheckResult;
import com.suncall.gitid.core.update.UpdateService;
import com.suncall.gitid.core.verify.IdentityVerifier;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Headless core service facade shared by the desktop UI and future local PWA server (P0-12).
 * Contains zero UI dependencies and exposes strongly-typed and JSON contract methods.
 */
public final class GitIdCoreService implements AutoCloseable {

    private final AppPaths paths;
    private final DatabaseManager databaseManager;
    private final PreferencesStore preferencesStore;
    private final CredentialVault credentialVault;
    private final AtomicConfigWriter configWriter;
    private final SingleInstanceLock instanceLock;
    private final AccountService accountService;
    private final SshKeyManager sshKeyManager;
    private final SshConfigManager sshConfigManager;
    private final KnownHostsManager knownHostsManager;
    private final GitCliAdapter gitCliAdapter;
    private final LocalRepoInspector repoInspector;
    private final HookGuardInstaller hookGuardInstaller;
    private final BindingService bindingService;
    private final IdentityVerifier identityVerifier;
    private final PlatformClientRegistry platformClients;
    private final DistributionService distributionService;
    private final PackageBuildService packageBuildService;
    private final ReleasePublishService releasePublishService;
    private final InboxService inboxService;
    private final UpdateService updateService;
    private final ObjectMapper jsonMapper;

    public record UninstallReport(
            UninstallMode mode,
            boolean sshManagedRemoved,
            int hooksRemovedCount,
            boolean credentialsCleared,
            boolean localDataDeleted,
            String summary
    ) {
    }

    private GitIdCoreService(
            AppPaths paths,
            DatabaseManager databaseManager,
            PreferencesStore preferencesStore,
            CredentialVault credentialVault,
            AtomicConfigWriter configWriter,
            SingleInstanceLock instanceLock) {
        this.paths = paths;
        this.databaseManager = databaseManager;
        this.preferencesStore = preferencesStore;
        this.credentialVault = credentialVault;
        this.configWriter = configWriter;
        this.instanceLock = instanceLock;
        this.accountService = new AccountService(databaseManager, credentialVault);
        this.sshKeyManager = new SshKeyManager();
        this.sshConfigManager = new SshConfigManager(paths, configWriter);
        this.knownHostsManager = new KnownHostsManager(paths, configWriter);
        this.gitCliAdapter = new GitCliAdapter();
        this.repoInspector = new LocalRepoInspector();
        this.hookGuardInstaller = new HookGuardInstaller(configWriter, gitCliAdapter);
        this.bindingService = new BindingService(
                paths, databaseManager, accountService, repoInspector, gitCliAdapter, hookGuardInstaller);
        this.identityVerifier = new IdentityVerifier();
        this.platformClients = new PlatformClientRegistry();
        this.distributionService = new DistributionService(
                paths, databaseManager, accountService, bindingService, gitCliAdapter);
        this.packageBuildService = new PackageBuildService(
                accountService, bindingService, distributionService, gitCliAdapter, platformClients);
        this.releasePublishService = new ReleasePublishService(
                paths, accountService, bindingService, distributionService, gitCliAdapter, platformClients);
        this.inboxService = new InboxService(
                paths, accountService, bindingService, distributionService, gitCliAdapter, platformClients);
        this.updateService = new UpdateService();
        this.jsonMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    }

    public static GitIdCoreService open(AppPaths paths) throws IOException, SQLException {
        return open(paths, CredentialVaultFactory.createDefault(paths), true);
    }

    public static GitIdCoreService open(AppPaths paths, CredentialVault vault, boolean acquireSingleInstanceLock)
            throws IOException, SQLException {
        SingleInstanceLock lock = acquireSingleInstanceLock ? SingleInstanceLock.acquire(paths.lockFile()) : null;
        try {
            DatabaseManager db = new DatabaseManager(paths.databaseFile());
            db.migrate();
            PreferencesStore prefs = new PreferencesStore(paths.preferencesFile());
            AtomicConfigWriter writer = new AtomicConfigWriter(paths, db);
            return new GitIdCoreService(paths, db, prefs, vault, writer, lock);
        } catch (RuntimeException | SQLException ex) {
            if (lock != null) {
                try {
                    lock.close();
                } catch (IOException suppressed) {
                    ex.addSuppressed(suppressed);
                }
            }
            throw ex;
        }
    }

    public EnvironmentSummary environmentSummary() throws SQLException {
        OsCompatibility.CompatibilityResult compat = OsCompatibility.detectCurrent();
        return new EnvironmentSummary(
                System.getProperty("os.name", "unknown"),
                System.getProperty("os.arch", "unknown"),
                System.getProperty("java.version", "unknown"),
                probeCommandVersion("git", "--version"),
                probeCommandVersion("ssh", "-V"),
                paths.dataDir().toString(),
                credentialVault.backendName(),
                credentialVault.isDegradedMode(),
                compat.supported(),
                compat.liquidGlassNative(),
                compat.summary(),
                databaseManager.currentVersion(),
                configWriter.listSnapshots().size()
        );
    }

    public String environmentSummaryJson() throws SQLException {
        return toJson(environmentSummary());
    }

    public UserPreferences getPreferences() {
        return preferencesStore.load();
    }

    public String getPreferencesJson() {
        return toJson(getPreferences());
    }

    public UserPreferences updatePreferences(UserPreferences next) throws IOException {
        return preferencesStore.save(next);
    }

    public UserPreferences resetPreferences() throws IOException {
        return preferencesStore.reset();
    }

    public List<SnapshotRecord> listSnapshots() throws SQLException {
        return configWriter.listSnapshots();
    }

    public String listSnapshotsJson() throws SQLException {
        return toJson(listSnapshots());
    }

    public SnapshotRecord rollbackSnapshot(String snapshotId) throws IOException, SQLException {
        return configWriter.rollback(snapshotId);
    }

    public AccountService accounts() {
        return accountService;
    }

    public SshKeyManager sshKeys() {
        return sshKeyManager;
    }

    public SshConfigManager sshConfig() {
        return sshConfigManager;
    }

    public KnownHostsManager knownHosts() {
        return knownHostsManager;
    }

    public GitCliAdapter gitCli() {
        return gitCliAdapter;
    }

    public LocalRepoInspector repoInspector() {
        return repoInspector;
    }

    public HookGuardInstaller hooks() {
        return hookGuardInstaller;
    }

    public BindingService bindings() {
        return bindingService;
    }

    public IdentityVerifier verifier() {
        return identityVerifier;
    }

    public PlatformClientRegistry platformClients() {
        return platformClients;
    }

    public DistributionService distribution() {
        return distributionService;
    }

    public PackageBuildService packager() {
        return packageBuildService;
    }

    public ReleasePublishService releases() {
        return releasePublishService;
    }

    public InboxService inbox() {
        return inboxService;
    }

    public UpdateService updateService() {
        return updateService;
    }

    public String currentAppVersion() {
        return AppBuildInfo.currentVersion();
    }

    public String currentPlatformKey() {
        return AppBuildInfo.currentPlatformKey();
    }

    public boolean hasUpdateSourceConfigured() {
        if (AppBuildInfo.hasBuiltInUpdateSource()) {
            return true;
        }
        UserPreferences prefs = getPreferences();
        return (prefs.giteeUpdateSource() != null && !prefs.giteeUpdateSource().isBlank())
                || (prefs.githubUpdateSource() != null && !prefs.githubUpdateSource().isBlank());
    }

    public UpdateCheckResult checkForUpdates(boolean manualTrigger) {
        return updateService.checkForUpdate(
                AppBuildInfo.currentVersion(),
                AppBuildInfo.currentPlatformKey(),
                getPreferences(),
                manualTrigger);
    }

    public String checkForUpdatesJson(boolean manualTrigger) {
        return toJson(checkForUpdates(manualTrigger));
    }

    public UserPreferences skipUpdateVersion(String version) throws IOException {
        return updatePreferences(getPreferences().withSkippedVersion(version));
    }

    public UserPreferences clearSkippedVersion() throws IOException {
        return updatePreferences(getPreferences().withSkippedVersion(""));
    }

    public UserPreferences markVersionSeen(String version) throws IOException {
        String normalized = version == null || version.isBlank() ? "" : SemVer.parse(version).formatted();
        return updatePreferences(getPreferences().withLastSeenVersion(normalized));
    }

    public IdentityVerifier.VerificationResult verifyAccountWithPlatformApi(String accountId)
            throws IOException, SQLException {
        AccountRecord account = accountService.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + accountId));
        return identityVerifier.verifyWithSystemSsh(
                account,
                gitCliAdapter,
                paths.sshConfigPath(),
                platformClients.createApiUserProbe(accountService));
    }

    public String listDistributionTargetsJson(String bindingId) throws SQLException {
        return toJson(distributionService.listTargets(bindingId));
    }

    public String listAccountsJson() throws SQLException {
        return toJson(accountService.listAll());
    }

    public String listBindingsJson() throws SQLException {
        return toJson(bindingService.listBindings());
    }

    public String executeUninstallJson(UninstallMode mode, boolean cleanManagedInKeepMode)
            throws IOException, SQLException {
        return toJson(executeUninstall(mode, cleanManagedInKeepMode));
    }

    public String fetchProjectInboxJson(String bindingId) throws IOException, SQLException {
        return toJson(inboxService.fetchProjectInbox(bindingId));
    }

    public String fetchAllInboxJson() throws IOException, SQLException {
        return toJson(inboxService.fetchAllInbox());
    }

    public AtomicConfigWriter configWriter() {
        return configWriter;
    }

    public CredentialVault credentialVault() {
        return credentialVault;
    }

    public AppPaths paths() {
        return paths;
    }

    public UninstallPreview previewUninstall(UninstallMode mode) {
        if (mode == UninstallMode.KEEP_LOCAL_DATA) {
            return new UninstallPreview(
                    mode,
                    true,
                    List.of(
                            paths.databaseFile().toString(),
                            paths.preferencesFile().toString(),
                            paths.snapshotsDir().toString()
                    ),
                    List.of(),
                    List.of(paths.sshConfigPath() + "（可选保留或仅移除 GitID 托管块）"),
                    "仅卸载 GitID Desktop 程序本体，保留账号元数据、项目绑定记录、主题偏好与配置快照，重装即可恢复。"
            );
        }
        return new UninstallPreview(
                mode,
                false,
                List.of(),
                List.of(paths.dataDir().toString()),
                List.of(
                        paths.sshConfigPath() + " 中的 GitID 托管块",
                        "所有已绑定项目内的 GitID pre-push 防错推保护锁",
                        "系统凭据库（" + credentialVault.backendName() + "）中由 GitID 写入的令牌"
                ),
                "彻底卸载并清除全部本地数据、配置快照、SSH 托管块、仓库保护锁及系统凭据，系统恢复安装前状态。"
        );
    }

    public String previewUninstallJson(UninstallMode mode) {
        return toJson(previewUninstall(mode));
    }

    /**
     * Executes dual-mode cleanup & uninstall actions (P0-17):
     * - KEEP_LOCAL_DATA: preserves dataDir; optionally strips managed SSH block and repo hooks.
     * - PURGE_ALL_DATA: strips managed SSH block, removes all repo guards, clears vault tokens, and deletes dataDir.
     */
    public UninstallReport executeUninstall(UninstallMode mode, boolean cleanManagedInKeepMode)
            throws IOException, SQLException {
        boolean shouldCleanManaged = (mode == UninstallMode.PURGE_ALL_DATA) || cleanManagedInKeepMode;
        boolean sshRemoved = false;
        int hooksRemoved = 0;

        if (shouldCleanManaged) {
            sshRemoved = sshConfigManager.removeManagedBlock();
            for (BindingRecord binding : bindingService.listBindings()) {
                Path repoDir = Path.of(binding.targetPath());
                if (Files.isDirectory(repoDir) && hookGuardInstaller.uninstallPrePushGuard(repoDir)) {
                    hooksRemoved++;
                }
            }
        }

        if (mode == UninstallMode.KEEP_LOCAL_DATA) {
            return new UninstallReport(
                    mode, sshRemoved, hooksRemoved, false, false,
                    "已保留本地数据目录，重装后自动恢复；托管配置" + (sshRemoved || hooksRemoved > 0 ? "已按选项清理。" : "已保持原样。")
            );
        }

        accountService.clearAllStoredCredentials();
        close();
        deleteDirectoryRecursively(paths.dataDir());
        boolean deleted = !Files.exists(paths.dataDir());
        return new UninstallReport(
                mode, sshRemoved, hooksRemoved, true, deleted,
                "已彻底清除本地数据目录、凭据、SSH 托管块及 " + hooksRemoved + " 个仓库保护锁。"
        );
    }

    public String toJson(Object value) {
        try {
            return jsonMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败: " + SecretRedactor.redactThrowable(e), e);
        }
    }

    @Override
    public void close() throws IOException {
        if (instanceLock != null) {
            instanceLock.close();
        }
    }

    private static void deleteDirectoryRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> sorted = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : sorted) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static String probeCommandVersion(String cmd, String arg) {
        try {
            Process proc = new ProcessBuilder(cmd, arg).redirectErrorStream(true).start();
            if (!proc.waitFor(3, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return "timeout";
            }
            String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            int newline = out.indexOf('\n');
            return newline > 0 ? out.substring(0, newline).trim() : out;
        } catch (Exception e) {
            return "not-found";
        }
    }
}
