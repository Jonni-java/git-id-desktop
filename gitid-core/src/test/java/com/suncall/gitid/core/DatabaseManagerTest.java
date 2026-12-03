package com.suncall.gitid.core;

import com.suncall.gitid.core.storage.DatabaseManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseManagerTest {

    @Test
    void migrateIsIdempotentAndCreatesAllCoreTables(@TempDir Path tempDir) throws Exception {
        DatabaseManager db = new DatabaseManager(tempDir.resolve("gitid.db"));

        int firstVersion = db.migrate();
        int secondVersion = db.migrate();

        assertEquals(DatabaseManager.CURRENT_SCHEMA_VERSION, firstVersion);
        assertEquals(DatabaseManager.CURRENT_SCHEMA_VERSION, secondVersion);
        assertEquals(1, db.currentVersion());

        Set<String> tables = new HashSet<>();
        try (Connection conn = db.openConnection();
             Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT name FROM sqlite_master WHERE type='table'")) {
                while (rs.next()) {
                    tables.add(rs.getString("name"));
                }
            }
            try (ResultSet fk = st.executeQuery("PRAGMA foreign_keys;")) {
                assertTrue(fk.next());
                assertEquals(1, fk.getInt(1));
            }
        }

        assertTrue(tables.containsAll(Set.of(
                "schema_version", "accounts", "bindings", "distribution_targets",
                "devices", "snapshots", "audit_log"
        )));
    }
}
