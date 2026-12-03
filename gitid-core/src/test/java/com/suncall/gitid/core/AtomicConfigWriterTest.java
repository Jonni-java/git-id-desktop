package com.suncall.gitid.core;

import com.suncall.gitid.core.config.AtomicConfigWriter;
import com.suncall.gitid.core.model.SnapshotRecord;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.storage.DatabaseManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtomicConfigWriterTest {

    @Test
    void commitsWithDiffPreviewAndSupportsFullRollback(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("app-data"));
        DatabaseManager db = new DatabaseManager(paths.databaseFile());
        db.migrate();
        AtomicConfigWriter writer = new AtomicConfigWriter(paths, db);

        Path existingFile = tempDir.resolve("ssh/config");
        Files.createDirectories(existingFile.getParent());
        Files.writeString(existingFile, "Host original\n  User git\n", StandardCharsets.UTF_8);

        Path brandNewFile = tempDir.resolve("ssh/managed-include.conf");

        List<AtomicConfigWriter.WriteOp> ops = List.of(
                new AtomicConfigWriter.WriteOp(existingFile, "Host updated\n  User git\n"),
                new AtomicConfigWriter.WriteOp(brandNewFile, "# managed\n")
        );

        List<AtomicConfigWriter.FileDiff> diffs = writer.previewDiff(ops);
        assertEquals(2, diffs.size());
        assertTrue(diffs.get(0).unifiedSummary().contains("- Host original"));
        assertTrue(diffs.get(0).unifiedSummary().contains("+ Host updated"));

        AtomicConfigWriter.CommitResult result = writer.commit("test commit", ops);
        assertTrue(Files.exists(brandNewFile));
        assertTrue(Files.readString(existingFile).contains("Host updated"));

        List<SnapshotRecord> snaps = writer.listSnapshots();
        assertEquals(1, snaps.size());
        assertEquals(result.snapshotId(), snaps.get(0).id());

        writer.rollback(result.snapshotId());
        assertEquals("Host original\n  User git\n", Files.readString(existingFile, StandardCharsets.UTF_8));
        assertFalse(Files.exists(brandNewFile));
    }

    @Test
    void autoRestoresAllTargetsWhenFailureOccursMidCommit(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("app-data"));
        DatabaseManager db = new DatabaseManager(paths.databaseFile());
        db.migrate();
        AtomicConfigWriter writer = new AtomicConfigWriter(paths, db);

        Path fileA = tempDir.resolve("ssh/a.conf");
        Path fileB = tempDir.resolve("ssh/b.conf");
        Files.createDirectories(fileA.getParent());
        Files.writeString(fileA, "ORIGINAL_A", StandardCharsets.UTF_8);

        assertThrows(IOException.class, () -> writer.commit("fail mid way", List.of(
                new AtomicConfigWriter.WriteOp(fileA, "NEW_A"),
                new AtomicConfigWriter.WriteOp(fileB, "NEW_B")
        ), path -> {
            if (path.equals(fileB)) {
                throw new IOException("simulated verification failure");
            }
        }));

        assertEquals("ORIGINAL_A", Files.readString(fileA, StandardCharsets.UTF_8));
        assertFalse(Files.exists(fileB));
        assertEquals(0, writer.listSnapshots().size());
    }
}
