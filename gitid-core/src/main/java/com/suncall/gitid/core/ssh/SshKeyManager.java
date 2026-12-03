package com.suncall.gitid.core.ssh;

import com.suncall.gitid.core.security.PathSafetyGuard;
import com.suncall.gitid.core.security.SecretRedactor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Generates ed25519 SSH keys (enforcing 0600 permissions, never overwriting existing keys)
 * and scans existing ~/.ssh/ public keys for one-click import (P0-02).
 */
public final class SshKeyManager {

    public record KeyInfo(
            String name,
            String privateKeyPath,
            String publicKeyPath,
            String publicKeyContent,
            String sha256Fingerprint
    ) {
    }

    public KeyInfo generateEd25519Key(Path keyDir, String keyName, String comment) throws IOException {
        if (keyName == null || keyName.isBlank() || keyName.contains("/") || keyName.contains("\\") || keyName.contains("..")) {
            throw new IllegalArgumentException("非法的密钥文件名: " + keyName);
        }
        Path normalizedDir = keyDir.toAbsolutePath().normalize();
        PathSafetyGuard.assertNotInsideGitWorkspace(normalizedDir);
        Files.createDirectories(normalizedDir);

        Path privateKey = normalizedDir.resolve(keyName.trim());
        Path publicKey = normalizedDir.resolve(keyName.trim() + ".pub");
        if (Files.exists(privateKey) || Files.exists(publicKey)) {
            throw new IllegalStateException("同名密钥已存在，拒绝静默覆盖: " + privateKey);
        }

        List<String> cmd = List.of(
                "ssh-keygen",
                "-t", "ed25519",
                "-N", "",
                "-C", comment == null ? keyName.trim() : comment.trim(),
                "-f", privateKey.toString()
        );
        runSshKeygen(cmd);
        enforceOwnerOnlyPermissions(privateKey);

        String pubContent = Files.readString(publicKey, StandardCharsets.UTF_8).trim();
        String fingerprint = readFingerprint(publicKey);
        return new KeyInfo(keyName.trim(), privateKey.toString(), publicKey.toString(), pubContent, fingerprint);
    }

    public List<KeyInfo> scanExistingKeys(Path sshDir) throws IOException {
        Path normalizedDir = sshDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalizedDir)) {
            return List.of();
        }
        List<KeyInfo> result = new ArrayList<>();
        try (Stream<Path> files = Files.list(normalizedDir)) {
            List<Path> pubs = files
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".pub"))
                    .sorted()
                    .toList();
            for (Path pub : pubs) {
                String fileName = pub.getFileName().toString();
                String baseName = fileName.substring(0, fileName.length() - 4);
                Path priv = normalizedDir.resolve(baseName);
                String pubContent = Files.readString(pub, StandardCharsets.UTF_8).trim();
                String fp = readFingerprintSafe(pub);
                result.add(new KeyInfo(
                        baseName,
                        Files.exists(priv) ? priv.toString() : "",
                        pub.toString(),
                        pubContent,
                        fp));
            }
        }
        return result;
    }

    public String readFingerprint(Path publicKeyPath) throws IOException {
        Path normalized = publicKeyPath.toAbsolutePath().normalize();
        if (!Files.exists(normalized)) {
            throw new IOException("公钥文件不存在: " + normalized);
        }
        String out = runSshKeygen(List.of("ssh-keygen", "-lf", normalized.toString(), "-E", "sha256"));
        for (String token : out.split("\\s+")) {
            if (token.startsWith("SHA256:")) {
                return token;
            }
        }
        return out.trim();
    }

    private String readFingerprintSafe(Path publicKeyPath) {
        try {
            return readFingerprint(publicKeyPath);
        } catch (IOException e) {
            return "unknown";
        }
    }

    private static String runSshKeygen(List<String> cmd) throws IOException {
        try {
            Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            if (!proc.waitFor(15, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                throw new IOException("ssh-keygen 执行超时");
            }
            String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (proc.exitValue() != 0) {
                throw new IOException("ssh-keygen 执行失败: " + SecretRedactor.redact(out));
            }
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("ssh-keygen 执行被中断", e);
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
