package com.suncall.gitid.core.account;

import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.security.CredentialVault;
import com.suncall.gitid.core.storage.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Multi-platform Git identity account CRUD backed by SQLite (metadata only)
 * and CredentialVault (tokens / passphrases).
 */
public final class AccountService {

    private final DatabaseManager db;
    private final CredentialVault vault;

    public AccountService(DatabaseManager db, CredentialVault vault) {
        this.db = Objects.requireNonNull(db);
        this.vault = Objects.requireNonNull(vault);
    }

    public AccountRecord createAccount(
            PlatformType platform,
            String label,
            String username,
            String email,
            AuthType authType,
            String publicKeyPath,
            char[] optionalToken) throws SQLException {
        Objects.requireNonNull(platform, "platform is required");
        if (isBlank(label) || isBlank(username) || isBlank(email)) {
            throw new IllegalArgumentException("账号显示名称、用户名和提交邮箱不能为空");
        }
        AuthType effectiveAuth = authType != null ? authType : AuthType.SSH;
        String id = "acc-" + UUID.randomUUID().toString().substring(0, 8);
        String credentialRef = "account:" + id;
        String hostAlias = "gitid-" + platform.name().toLowerCase(Locale.ROOT) + "-" + id.substring(4);
        String createdAt = Instant.now().toString();
        String normalizedPub = publicKeyPath == null ? "" : publicKeyPath.trim();

        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO accounts(
                         id, platform, label, username, email, auth_type,
                         credential_ref, ssh_host_alias, public_key_path, enabled, created_at
                     ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
                     """)) {
            ps.setString(1, id);
            ps.setString(2, platform.name());
            ps.setString(3, label.trim());
            ps.setString(4, username.trim());
            ps.setString(5, email.trim());
            ps.setString(6, effectiveAuth.name());
            ps.setString(7, credentialRef);
            ps.setString(8, hostAlias);
            ps.setString(9, normalizedPub);
            ps.setString(10, createdAt);
            ps.executeUpdate();
        }

        if (optionalToken != null && optionalToken.length > 0) {
            try {
                vault.put(credentialRef, optionalToken);
            } finally {
                Arrays.fill(optionalToken, '\0');
            }
        }

        return new AccountRecord(id, platform, label.trim(), username.trim(), email.trim(),
                effectiveAuth, credentialRef, hostAlias, normalizedPub, true, createdAt);
    }

    public AccountRecord updateAccount(
            String id,
            String label,
            String username,
            String email,
            AuthType authType,
            String publicKeyPath,
            boolean enabled) throws SQLException {
        AccountRecord existing = findById(id)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + id));
        if (isBlank(label) || isBlank(username) || isBlank(email)) {
            throw new IllegalArgumentException("账号显示名称、用户名和提交邮箱不能为空");
        }
        AuthType nextAuth = authType != null ? authType : existing.authType();
        String nextPub = publicKeyPath != null ? publicKeyPath.trim() : existing.publicKeyPath();

        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     UPDATE accounts
                     SET label = ?, username = ?, email = ?, auth_type = ?, public_key_path = ?, enabled = ?
                     WHERE id = ?
                     """)) {
            ps.setString(1, label.trim());
            ps.setString(2, username.trim());
            ps.setString(3, email.trim());
            ps.setString(4, nextAuth.name());
            ps.setString(5, nextPub);
            ps.setInt(6, enabled ? 1 : 0);
            ps.setString(7, id);
            ps.executeUpdate();
        }
        return new AccountRecord(
                existing.id(), existing.platform(), label.trim(), username.trim(), email.trim(),
                nextAuth, existing.credentialRef(), existing.sshHostAlias(), nextPub, enabled, existing.createdAt());
    }

    public AccountRecord setEnabled(String id, boolean enabled) throws SQLException {
        AccountRecord existing = findById(id)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + id));
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE accounts SET enabled = ? WHERE id = ?")) {
            ps.setInt(1, enabled ? 1 : 0);
            ps.setString(2, id);
            ps.executeUpdate();
        }
        return new AccountRecord(
                existing.id(), existing.platform(), existing.label(), existing.username(), existing.email(),
                existing.authType(), existing.credentialRef(), existing.sshHostAlias(),
                existing.publicKeyPath(), enabled, existing.createdAt());
    }

    public void deleteAccount(String id) throws SQLException {
        Optional<AccountRecord> existing = findById(id);
        if (existing.isEmpty()) {
            return;
        }
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM accounts WHERE id = ?")) {
            ps.setString(1, id);
            ps.executeUpdate();
        }
        vault.delete(existing.get().credentialRef());
    }

    public Optional<AccountRecord> findById(String id) throws SQLException {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT id, platform, label, username, email, auth_type, credential_ref,
                            ssh_host_alias, public_key_path, enabled, created_at
                     FROM accounts WHERE id = ?
                     """)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public List<AccountRecord> listAll() throws SQLException {
        List<AccountRecord> list = new ArrayList<>();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT id, platform, label, username, email, auth_type, credential_ref,
                            ssh_host_alias, public_key_path, enabled, created_at
                     FROM accounts ORDER BY created_at ASC
                     """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
        }
        return list;
    }

    public List<AccountRecord> listByPlatform(PlatformType platform) throws SQLException {
        List<AccountRecord> list = new ArrayList<>();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT id, platform, label, username, email, auth_type, credential_ref,
                            ssh_host_alias, public_key_path, enabled, created_at
                     FROM accounts WHERE platform = ? ORDER BY created_at ASC
                     """)) {
            ps.setString(1, platform.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    public void saveToken(String id, char[] token) throws SQLException {
        AccountRecord account = findById(id)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + id));
        if (token == null || token.length == 0) {
            vault.delete(account.credentialRef());
            return;
        }
        try {
            vault.put(account.credentialRef(), token);
        } finally {
            Arrays.fill(token, '\0');
        }
    }

    public boolean hasToken(String id) throws SQLException {
        Optional<char[]> token = loadToken(id);
        if (token.isEmpty()) {
            return false;
        }
        Arrays.fill(token.get(), '\0');
        return true;
    }

    public Optional<char[]> loadToken(String id) throws SQLException {
        AccountRecord account = findById(id)
                .orElseThrow(() -> new IllegalArgumentException("未找到账号: " + id));
        return vault.get(account.credentialRef());
    }

    public void clearAllStoredCredentials() throws SQLException {
        for (AccountRecord account : listAll()) {
            vault.delete(account.credentialRef());
        }
    }

    private static AccountRecord mapRow(ResultSet rs) throws SQLException {
        return new AccountRecord(
                rs.getString("id"),
                PlatformType.valueOf(rs.getString("platform")),
                rs.getString("label"),
                rs.getString("username"),
                rs.getString("email"),
                AuthType.valueOf(rs.getString("auth_type")),
                rs.getString("credential_ref"),
                rs.getString("ssh_host_alias"),
                rs.getString("public_key_path"),
                rs.getInt("enabled") != 0,
                rs.getString("created_at")
        );
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
