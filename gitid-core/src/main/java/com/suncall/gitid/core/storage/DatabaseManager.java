package com.suncall.gitid.core.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

/**
 * Manages the SQLite connection and idempotent schema migrations.
 */
public final class DatabaseManager {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    private final Path databaseFile;
    private final String jdbcUrl;

    public DatabaseManager(Path databaseFile) {
        this.databaseFile = databaseFile.toAbsolutePath().normalize();
        this.jdbcUrl = "jdbc:sqlite:" + this.databaseFile;
    }

    public Connection openConnection() throws SQLException {
        try {
            Path parent = databaseFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new SQLException("Failed to prepare SQLite parent directory: " + databaseFile, e);
        }
        Connection conn = DriverManager.getConnection(jdbcUrl);
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON;");
            st.execute("PRAGMA journal_mode = WAL;");
            st.execute("PRAGMA busy_timeout = 5000;");
        }
        return conn;
    }

    public int migrate() throws SQLException {
        try (Connection conn = openConnection()) {
            conn.setAutoCommit(false);
            try {
                try (Statement st = conn.createStatement()) {
                    st.execute("""
                            CREATE TABLE IF NOT EXISTS schema_version (
                                version INTEGER PRIMARY KEY,
                                applied_at TEXT NOT NULL
                            )
                            """);
                }
                int version = queryCurrentVersion(conn);
                if (version < 1) {
                    applyV1(conn);
                    recordVersion(conn, 1);
                    version = 1;
                }
                conn.commit();
                return version;
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    public int currentVersion() throws SQLException {
        try (Connection conn = openConnection()) {
            return queryCurrentVersion(conn);
        }
    }

    private int queryCurrentVersion(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT name FROM sqlite_master WHERE type='table' AND name='schema_version'")) {
            if (!rs.next()) {
                return 0;
            }
        }
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(version), 0) FROM schema_version")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private void recordVersion(Connection conn, int version) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO schema_version(version, applied_at) VALUES (?, ?)")) {
            ps.setInt(1, version);
            ps.setString(2, Instant.now().toString());
            ps.executeUpdate();
        }
    }

    private void applyV1(Connection conn) throws SQLException {
        List<String> statements = List.of(
                """
                CREATE TABLE IF NOT EXISTS accounts (
                    id TEXT PRIMARY KEY,
                    platform TEXT NOT NULL,
                    label TEXT NOT NULL,
                    username TEXT NOT NULL,
                    email TEXT NOT NULL,
                    auth_type TEXT NOT NULL,
                    credential_ref TEXT NOT NULL,
                    ssh_host_alias TEXT,
                    public_key_path TEXT,
                    enabled INTEGER NOT NULL DEFAULT 1,
                    created_at TEXT NOT NULL
                )
                """,
                """
                CREATE TABLE IF NOT EXISTS bindings (
                    id TEXT PRIMARY KEY,
                    account_id TEXT NOT NULL,
                    target_path TEXT NOT NULL,
                    repo_fingerprint TEXT NOT NULL,
                    scope TEXT NOT NULL,
                    priority INTEGER NOT NULL DEFAULT 100,
                    created_at TEXT NOT NULL,
                    FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE CASCADE
                )
                """,
                """
                CREATE TABLE IF NOT EXISTS distribution_targets (
                    id TEXT PRIMARY KEY,
                    binding_id TEXT NOT NULL,
                    account_id TEXT NOT NULL,
                    remote_name TEXT NOT NULL,
                    remote_url TEXT NOT NULL,
                    role TEXT NOT NULL CHECK (role IN ('primary', 'mirror', 'independent')),
                    sort_order INTEGER NOT NULL DEFAULT 0,
                    FOREIGN KEY (binding_id) REFERENCES bindings(id) ON DELETE CASCADE,
                    FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE CASCADE
                )
                """,
                """
                CREATE TABLE IF NOT EXISTS devices (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    platform TEXT NOT NULL,
                    token_hash TEXT NOT NULL,
                    public_key_fp TEXT NOT NULL,
                    paired_at TEXT NOT NULL,
                    last_seen TEXT NOT NULL,
                    revoked INTEGER NOT NULL DEFAULT 0
                )
                """,
                """
                CREATE TABLE IF NOT EXISTS snapshots (
                    id TEXT PRIMARY KEY,
                    created_at TEXT NOT NULL,
                    files_json TEXT NOT NULL,
                    reason TEXT NOT NULL
                )
                """,
                """
                CREATE TABLE IF NOT EXISTS audit_log (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts TEXT NOT NULL,
                    action TEXT NOT NULL,
                    account TEXT,
                    repo TEXT,
                    remote TEXT,
                    result TEXT NOT NULL,
                    source TEXT NOT NULL
                )
                """,
                "CREATE INDEX IF NOT EXISTS idx_bindings_path ON bindings(target_path)",
                "CREATE INDEX IF NOT EXISTS idx_bindings_fp ON bindings(repo_fingerprint)",
                "CREATE INDEX IF NOT EXISTS idx_dist_binding ON distribution_targets(binding_id)"
        );
        try (Statement st = conn.createStatement()) {
            for (String sql : statements) {
                st.execute(sql);
            }
        }
    }
}
