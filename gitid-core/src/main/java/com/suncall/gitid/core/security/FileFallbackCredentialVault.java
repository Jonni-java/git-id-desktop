package com.suncall.gitid.core.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Degraded local file vault used only when no OS keyring is available.
 * Enforces POSIX 0600 permissions and non-workspace path checks.
 */
public final class FileFallbackCredentialVault implements CredentialVault {

    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {
    };

    private final Path storageFile;
    private final ObjectMapper mapper = new ObjectMapper();

    public FileFallbackCredentialVault(Path storageFile) {
        this.storageFile = storageFile.toAbsolutePath().normalize();
        PathSafetyGuard.assertNotInsideGitWorkspace(this.storageFile);
    }

    @Override
    public synchronized void put(String ref, char[] secret) {
        PathSafetyGuard.assertNotInsideGitWorkspace(storageFile);
        Map<String, String> entries = readAll();
        String encoded = Base64.getEncoder().encodeToString(new String(secret).getBytes(StandardCharsets.UTF_8));
        entries.put(ref, encoded);
        writeAll(entries);
    }

    @Override
    public synchronized Optional<char[]> get(String ref) {
        String encoded = readAll().get(ref);
        if (encoded == null) {
            return Optional.empty();
        }
        byte[] decoded = Base64.getDecoder().decode(encoded);
        String text = new String(decoded, StandardCharsets.UTF_8);
        return Optional.of(text.toCharArray());
    }

    @Override
    public synchronized void delete(String ref) {
        Map<String, String> entries = readAll();
        if (entries.remove(ref) != null) {
            writeAll(entries);
        }
    }

    @Override
    public boolean isDegradedMode() {
        return true;
    }

    @Override
    public String backendName() {
        return "Local File Fallback (0600, Degraded)";
    }

    private Map<String, String> readAll() {
        if (!Files.exists(storageFile)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, String> map = mapper.readValue(storageFile.toFile(), MAP_TYPE);
            return map != null ? new LinkedHashMap<>(map) : new LinkedHashMap<>();
        } catch (IOException e) {
            throw new IllegalStateException("无法读取本地降级凭据库: " + SecretRedactor.redactThrowable(e), e);
        }
    }

    private void writeAll(Map<String, String> entries) {
        try {
            Path parent = storageFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = Files.createTempFile(parent, "creds.", ".tmp");
            try {
                enforceOwnerOnlyPermissions(tmp);
                Files.writeString(tmp, mapper.writeValueAsString(entries), StandardCharsets.UTF_8);
                enforceOwnerOnlyPermissions(tmp);
                try {
                    Files.move(tmp, storageFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(tmp, storageFile, StandardCopyOption.REPLACE_EXISTING);
                }
                enforceOwnerOnlyPermissions(storageFile);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new IllegalStateException("无法写入本地降级凭据库: " + SecretRedactor.redactThrowable(e), e);
        }
    }

    private static void enforceOwnerOnlyPermissions(Path path) {
        try {
            if (Files.getFileStore(path).supportsFileAttributeView("posix")) {
                Set<PosixFilePermission> perms = EnumSet.of(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE
                );
                Files.setPosixFilePermissions(path, perms);
            }
        } catch (IOException | UnsupportedOperationException ignored) {
        }
    }
}
