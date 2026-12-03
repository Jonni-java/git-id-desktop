package com.suncall.gitid.core;

import com.suncall.gitid.core.config.AtomicConfigWriter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.ssh.KnownHostsManager;
import com.suncall.gitid.core.ssh.SshConfigManager;
import com.suncall.gitid.core.ssh.SshKeyManager;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.storage.DatabaseManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshIsolationTest {

    @Test
    void generatesEd25519KeyScansExistingAndEnforcesNoOverwrite(@TempDir Path tempDir) throws Exception {
        Path keyDir = tempDir.resolve("keys");
        SshKeyManager keyMgr = new SshKeyManager();

        SshKeyManager.KeyInfo created = keyMgr.generateEd25519Key(keyDir, "id_test_corp", "corp@suncall.com");
        assertTrue(created.publicKeyContent().startsWith("ssh-ed25519 "));
        assertTrue(created.sha256Fingerprint().startsWith("SHA256:"));

        Path priv = Path.of(created.privateKeyPath());
        if (Files.getFileStore(priv).supportsFileAttributeView("posix")) {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(priv);
            assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), perms);
        }

        // Must never silently overwrite existing key
        assertThrows(IllegalStateException.class,
                () -> keyMgr.generateEd25519Key(keyDir, "id_test_corp", "dup@suncall.com"));

        List<SshKeyManager.KeyInfo> scanned = keyMgr.scanExistingKeys(keyDir);
        assertEquals(1, scanned.size());
        assertEquals("id_test_corp", scanned.get(0).name());
    }

    @Test
    void sshConfigMaintainsIsolatedManagedBlockWithoutTouchingUserRules(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        DatabaseManager db = new DatabaseManager(paths.databaseFile());
        db.migrate();
        AtomicConfigWriter writer = new AtomicConfigWriter(paths, db);
        SshConfigManager sshMgr = new SshConfigManager(paths, writer);

        Files.createDirectories(paths.sshDir());
        String userConfig = """
                Host custom-bastion
                  HostName 10.0.0.8
                  User ops
                """;
        Files.writeString(paths.sshConfigPath(), userConfig, StandardCharsets.UTF_8);

        AccountRecord acc1 = new AccountRecord(
                "acc-1", PlatformType.GITHUB, "公司号", "corp", "corp@suncall.com",
                AuthType.SSH, "account:1", "gitid-github-1111", "/tmp/id_corp.pub", true, "now");
        AccountRecord acc2 = new AccountRecord(
                "acc-2", PlatformType.GITEE, "国内镜像", "gitee", "gitee@suncall.com",
                AuthType.SSH, "account:2", "gitid-gitee-2222", "/tmp/id_gitee.pub", true, "now");

        sshMgr.syncManagedBlock(List.of(acc1, acc2));
        // Second sync is idempotent
        sshMgr.syncManagedBlock(List.of(acc1, acc2));

        String afterSync = Files.readString(paths.sshConfigPath(), StandardCharsets.UTF_8);
        assertTrue(afterSync.contains("Host custom-bastion"));
        assertTrue(afterSync.contains("Host gitid-github-1111"));
        assertTrue(afterSync.contains("Host gitid-gitee-2222"));
        assertTrue(afterSync.contains("IdentityAgent none"));
        assertTrue(afterSync.contains("IdentitiesOnly yes"));

        assertTrue(sshMgr.removeManagedBlock());
        String afterRemove = Files.readString(paths.sshConfigPath(), StandardCharsets.UTF_8);
        assertTrue(afterRemove.contains("Host custom-bastion"));
        assertFalse(afterRemove.contains(SshConfigManager.START_MARKER));
        assertFalse(afterRemove.contains("gitid-github-1111"));
    }

    @Test
    void knownHostsAppendsAndDeduplicatesEntries(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        DatabaseManager db = new DatabaseManager(paths.databaseFile());
        db.migrate();
        KnownHostsManager kh = new KnownHostsManager(paths, new AtomicConfigWriter(paths, db));

        assertFalse(kh.hasHostKey("github.com"));

        String sample = "github.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl";
        String commaHost = "gitee.com,180.76.198.77 ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIGiteeSampleKey";
        String bracketHost = "[gitcode.com]:22 ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIGitCodeSampleKey";
        kh.appendConfirmedHostKeys(List.of(sample, commaHost, bracketHost));
        kh.appendConfirmedHostKeys(List.of(sample));

        List<String> lines = Files.readAllLines(paths.knownHostsPath(), StandardCharsets.UTF_8);
        assertEquals(3, lines.size());

        assertTrue(kh.hasHostKey("github.com"));
        assertTrue(kh.hasHostKey("GITHUB.COM"));
        assertTrue(kh.hasHostKey("gitee.com"));
        assertTrue(kh.hasHostKey("gitcode.com"));
        assertFalse(kh.hasHostKey("gitlab.com"));

        // Already-known host skips network probe and returns 0
        assertEquals(0, kh.ensureHostKey("github.com", 22));
    }
}
