package com.suncall.gitid.core.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.suncall.gitid.core.model.AuditEventRecord;
import com.suncall.gitid.core.model.SnapshotRecord;
import com.suncall.gitid.core.security.PathSafetyGuard;
import com.suncall.gitid.core.security.SecretRedactor;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.storage.DatabaseManager;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Atomic configuration write & snapshot rollback pipeline (P0-09):
 * Lock -> Read current -> Diff preview -> Backup snapshot -> Temp file -> ATOMIC_MOVE -> Verify readback -> Audit log -> Auto-restore on failure.
 */
public final class AtomicConfigWriter {

    private static final TypeReference<List<SnapshotRecord.SnapshotFileEntry>> ENTRY_LIST_TYPE = new TypeReference<>() {
    };

    private final AppPaths paths;
    private final DatabaseManager db;
    private final ObjectMapper mapper = new ObjectMapper();

    public AtomicConfigWriter(AppPaths paths, DatabaseManager db) {
        this.paths = paths;
        this.db = db;
    }

    public record WriteOp(Path targetPath, String newContent, boolean allowGitInternalPath) {
        public WriteOp(Path targetPath, String newContent) {
            this(targetPath, newContent, false);
        }
    }

    public record FileDiff(String targetPath, boolean existedBefore, String beforeContent, String afterContent, String unifiedSummary) {
    }

    public record CommitResult(String snapshotId, List<FileDiff> diffs) {
    }

    /**
     * Hook used mainly in tests to simulate post-write verification failure and prove automatic rollback.
     */
    @FunctionalInterface
    public interface WriteInterceptor {
        void afterReplace(Path targetPath) throws IOException;
    }

    public List<FileDiff> previewDiff(List<WriteOp> operations) throws IOException {
        List<FileDiff> diffs = new ArrayList<>();
        for (WriteOp op : operations) {
            Path target = op.targetPath().toAbsolutePath().normalize();
            validateTargetSafety(target, op.allowGitInternalPath());
            boolean existed = Files.exists(target);
            String before = existed ? Files.readString(target, StandardCharsets.UTF_8) : "";
            diffs.add(new FileDiff(target.toString(), existed, before, op.newContent(), buildUnifiedDiff(target, before, op.newContent())));
        }
        return diffs;
    }

    public CommitResult commit(String reason, List<WriteOp> operations) throws IOException, SQLException {
        return commit(reason, operations, null);
    }

    public CommitResult commit(String reason, List<WriteOp> operations, WriteInterceptor interceptor) throws IOException, SQLException {
        if (operations == null || operations.isEmpty()) {
            throw new IllegalArgumentException("At least one write operation is required");
        }
        Files.createDirectories(paths.locksDir());
        Files.createDirectories(paths.snapshotsDir());

        Path lockFile = paths.locksDir().resolve("config-write.lock");
        try (FileChannel ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = ch.lock()) {

            List<FileDiff> diffs = previewDiff(operations);
            String snapshotId = "snap-" + UUID.randomUUID().toString().substring(0, 8);
            Path snapDir = paths.snapshotsDir().resolve(snapshotId);
            Files.createDirectories(snapDir);

            List<SnapshotRecord.SnapshotFileEntry> entries = new ArrayList<>();
            for (int i = 0; i < operations.size(); i++) {
                WriteOp op = operations.get(i);
                Path target = op.targetPath().toAbsolutePath().normalize();
                boolean existed = Files.exists(target);
                Path backupPath = snapDir.resolve("file-" + i + ".bak");
                if (existed) {
                    Files.copy(target, backupPath, StandardCopyOption.REPLACE_EXISTING);
                }
                entries.add(new SnapshotRecord.SnapshotFileEntry(target.toString(), existed ? backupPath.toString() : "", existed));
            }

            try {
                for (int i = 0; i < operations.size(); i++) {
                    WriteOp op = operations.get(i);
                    Path target = op.targetPath().toAbsolutePath().normalize();
                    writeAndVerify(target, op.newContent());
                    if (interceptor != null) {
                        interceptor.afterReplace(target);
                    }
                }
                persistSnapshot(snapshotId, reason, entries);
                recordAudit("CONFIG_WRITE", "-", "-", "-", "SUCCESS (" + snapshotId + ")");
                return new CommitResult(snapshotId, diffs);
            } catch (Throwable ex) {
                restoreEntries(entries);
                recordAuditSafe("CONFIG_WRITE", "-", "-", "-", "ROLLED_BACK: " + SecretRedactor.redactThrowable(ex));
                if (ex instanceof IOException io) {
                    throw io;
                }
                if (ex instanceof SQLException sql) {
                    throw sql;
                }
                throw new IOException("配置写入校验失败并已自动回滚: " + SecretRedactor.redactThrowable(ex), ex);
            }
        }
    }

    public SnapshotRecord rollback(String snapshotId) throws IOException, SQLException {
        SnapshotRecord snap = findSnapshot(snapshotId);
        if (snap == null) {
            throw new IllegalArgumentException("未找到指定的配置快照: " + snapshotId);
        }
        Files.createDirectories(paths.locksDir());
        Path lockFile = paths.locksDir().resolve("config-write.lock");
        try (FileChannel ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = ch.lock()) {
            restoreEntries(snap.files());
            recordAudit("CONFIG_ROLLBACK", "-", "-", "-", "RESTORED " + snapshotId);
            return snap;
        }
    }

    public List<SnapshotRecord> listSnapshots() throws SQLException {
        List<SnapshotRecord> list = new ArrayList<>();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT id, created_at, files_json, reason FROM snapshots ORDER BY created_at DESC")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    List<SnapshotRecord.SnapshotFileEntry> entries = parseEntries(rs.getString("files_json"));
                    list.add(new SnapshotRecord(
                            rs.getString("id"),
                            rs.getString("created_at"),
                            rs.getString("reason"),
                            entries));
                }
            }
        }
        return list;
    }

    public List<AuditEventRecord> listAuditEvents(int limit) throws SQLException {
        List<AuditEventRecord> events = new ArrayList<>();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT id, ts, action, account, repo, remote, result, source FROM audit_log ORDER BY id DESC LIMIT ?")) {
            ps.setInt(1, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    events.add(new AuditEventRecord(
                            rs.getLong("id"),
                            rs.getString("ts"),
                            rs.getString("action"),
                            rs.getString("account"),
                            rs.getString("repo"),
                            rs.getString("remote"),
                            rs.getString("result"),
                            rs.getString("source")));
                }
            }
        }
        return events;
    }

    public SnapshotRecord findSnapshot(String snapshotId) throws SQLException {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT id, created_at, files_json, reason FROM snapshots WHERE id = ?")) {
            ps.setString(1, snapshotId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new SnapshotRecord(
                        rs.getString("id"),
                        rs.getString("created_at"),
                        rs.getString("reason"),
                        parseEntries(rs.getString("files_json")));
            }
        }
    }

    private void validateTargetSafety(Path target, boolean allowGitInternalPath) {
        if (allowGitInternalPath) {
            PathSafetyGuard.assertAllowedGitInternalPath(target);
        } else {
            PathSafetyGuard.assertNotInsideGitWorkspace(target);
        }
    }

    private static void writeAndVerify(Path target, String content) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            String readBack = Files.readString(target, StandardCharsets.UTF_8);
            if (!readBack.equals(content)) {
                throw new IOException("Readback verification mismatch for " + target);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void restoreEntries(List<SnapshotRecord.SnapshotFileEntry> entries) throws IOException {
        for (SnapshotRecord.SnapshotFileEntry entry : entries) {
            Path target = Path.of(entry.targetPath());
            if (!entry.existedBefore()) {
                Files.deleteIfExists(target);
            } else {
                Path backup = Path.of(entry.backupPath());
                if (Files.exists(backup)) {
                    String original = Files.readString(backup, StandardCharsets.UTF_8);
                    writeAndVerify(target, original);
                }
            }
        }
    }

    private void persistSnapshot(String snapshotId, String reason, List<SnapshotRecord.SnapshotFileEntry> entries)
            throws SQLException, IOException {
        String filesJson = mapper.writeValueAsString(entries);
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO snapshots(id, created_at, files_json, reason) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, snapshotId);
            ps.setString(2, Instant.now().toString());
            ps.setString(3, filesJson);
            ps.setString(4, SecretRedactor.redact(reason));
            ps.executeUpdate();
        }
    }

    private void recordAudit(String action, String account, String repo, String remote, String result) throws SQLException {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO audit_log(ts, action, account, repo, remote, result, source) VALUES (?, ?, ?, ?, ?, ?, 'desktop')")) {
            ps.setString(1, Instant.now().toString());
            ps.setString(2, SecretRedactor.redact(action));
            ps.setString(3, SecretRedactor.redact(account));
            ps.setString(4, SecretRedactor.redact(repo));
            ps.setString(5, SecretRedactor.redact(remote));
            ps.setString(6, SecretRedactor.redact(result));
            ps.executeUpdate();
        }
    }

    private void recordAuditSafe(String action, String account, String repo, String remote, String result) {
        try {
            recordAudit(action, account, repo, remote, result);
        } catch (SQLException ignored) {
        }
    }

    private List<SnapshotRecord.SnapshotFileEntry> parseEntries(String json) {
        try {
            List<SnapshotRecord.SnapshotFileEntry> list = mapper.readValue(json, ENTRY_LIST_TYPE);
            return list != null ? list : Collections.emptyList();
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    private static String buildUnifiedDiff(Path target, String before, String after) {
        List<String> oldLines = before.isEmpty() ? List.of() : Arrays.asList(before.split("\\R", -1));
        List<String> newLines = after.isEmpty() ? List.of() : Arrays.asList(after.split("\\R", -1));
        StringBuilder sb = new StringBuilder();
        sb.append("--- ").append(target).append(" (before)\n");
        sb.append("+++ ").append(target).append(" (after)\n");
        int max = Math.max(oldLines.size(), newLines.size());
        for (int i = 0; i < max; i++) {
            String o = i < oldLines.size() ? oldLines.get(i) : null;
            String n = i < newLines.size() ? newLines.get(i) : null;
            if (o != null && o.equals(n)) {
                sb.append("  ").append(o).append('\n');
            } else {
                if (o != null) {
                    sb.append("- ").append(o).append('\n');
                }
                if (n != null) {
                    sb.append("+ ").append(n).append('\n');
                }
            }
        }
        return sb.toString();
    }
}
