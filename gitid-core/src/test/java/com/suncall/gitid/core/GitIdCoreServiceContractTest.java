package com.suncall.gitid.core;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.UninstallMode;
import com.suncall.gitid.core.model.UninstallPreview;
import com.suncall.gitid.core.security.InMemoryCredentialVault;
import com.suncall.gitid.core.storage.AppPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitIdCoreServiceContractTest {

    @Test
    void exposesEnvironmentAndDualUninstallPreviewContracts(@TempDir Path tempDir) throws Exception {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));
        try (GitIdCoreService service = GitIdCoreService.open(paths, new InMemoryCredentialVault(), true)) {
            String envJson = service.environmentSummaryJson();
            assertTrue(envJson.contains("\"osName\""));
            assertTrue(envJson.contains("\"credentialBackend\""));
            assertTrue(envJson.contains("\"osSupported\""));
            assertTrue(envJson.contains("\"osCompatibilityNote\""));
            assertTrue(envJson.contains("\"schemaVersion\""));

            UninstallPreview keep = service.previewUninstall(UninstallMode.KEEP_LOCAL_DATA);
            assertTrue(keep.keepsLocalData());
            assertFalse(keep.preservedPaths().isEmpty());
            assertTrue(keep.removedPaths().isEmpty());

            UninstallPreview purge = service.previewUninstall(UninstallMode.PURGE_ALL_DATA);
            assertFalse(purge.keepsLocalData());
            assertTrue(purge.preservedPaths().isEmpty());
            assertFalse(purge.removedPaths().isEmpty());
            assertTrue(service.previewUninstallJson(UninstallMode.PURGE_ALL_DATA).contains("PURGE_ALL_DATA"));
            assertTrue(service.listAccountsJson().trim().startsWith("["));
            assertTrue(service.listBindingsJson().trim().startsWith("["));
            assertTrue(service.listSnapshotsJson().trim().startsWith("["));
            assertTrue(service.fetchAllInboxJson().contains("\"entries\""));
        }
    }

    @Test
    void coreSourceContainsZeroJavaFxDependencies() throws Exception {
        Path coreSrc = Path.of("src/main/java").toAbsolutePath().normalize();
        assertTrue(Files.isDirectory(coreSrc));
        List<Path> violations;
        try (Stream<Path> walk = Files.walk(coreSrc)) {
            violations = walk.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> {
                        try {
                            return Files.readString(p, StandardCharsets.UTF_8).contains("javafx.");
                        } catch (Exception e) {
                            return true;
                        }
                    })
                    .toList();
        }
        assertTrue(violations.isEmpty(), "gitid-core must remain headless without javafx dependencies: " + violations);
    }
}
