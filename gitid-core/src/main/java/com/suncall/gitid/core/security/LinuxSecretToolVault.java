package com.suncall.gitid.core.security;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Linux libsecret backend via `secret-tool`.
 * Passes secret payloads through stdin so tokens never appear in process argv.
 */
public final class LinuxSecretToolVault implements CredentialVault {

    private static final String SERVICE_KEY = "service";
    private static final String SERVICE_VAL = "com.suncall.gitid";
    private static final String REF_KEY = "account_ref";

    private final String secretToolCmd;

    public LinuxSecretToolVault() {
        this(resolveExecutable().orElse("secret-tool"));
    }

    public LinuxSecretToolVault(String secretToolCmd) {
        this.secretToolCmd = secretToolCmd;
    }

    public static boolean isAvailable() {
        return resolveExecutable().isPresent();
    }

    private static Optional<String> resolveExecutable() {
        Path usrBin = Path.of("/usr/bin/secret-tool");
        if (Files.isExecutable(usrBin)) {
            return Optional.of(usrBin.toString());
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null && !pathEnv.isBlank()) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                if (dir.isBlank()) {
                    continue;
                }
                Path candidate = Path.of(dir, "secret-tool");
                if (Files.isExecutable(candidate)) {
                    return Optional.of(candidate.toString());
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public void put(String ref, char[] secret) {
        validateRef(ref);
        if (secret == null) {
            throw new IllegalArgumentException("Secret must not be null");
        }
        byte[] payload = new String(secret).getBytes(StandardCharsets.UTF_8);
        try {
            Process proc = new ProcessBuilder(
                    secretToolCmd, "store",
                    "--label=GitID Desktop: " + ref,
                    SERVICE_KEY, SERVICE_VAL,
                    REF_KEY, ref)
                    .redirectErrorStream(true)
                    .start();
            try (OutputStream os = proc.getOutputStream()) {
                os.write(payload);
                os.flush();
            }
            boolean finished = proc.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                throw new IllegalStateException("Linux libsecret 写入超时");
            }
            if (proc.exitValue() != 0) {
                String err = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                throw new IllegalStateException("Linux libsecret 写入失败: " + SecretRedactor.redact(err));
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Linux libsecret 写入异常: " + SecretRedactor.redactThrowable(e));
        } finally {
            Arrays.fill(payload, (byte) 0);
        }
    }

    @Override
    public Optional<char[]> get(String ref) {
        validateRef(ref);
        try {
            Process proc = new ProcessBuilder(
                    secretToolCmd, "lookup",
                    SERVICE_KEY, SERVICE_VAL,
                    REF_KEY, ref)
                    .start();
            boolean finished = proc.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                throw new IllegalStateException("Linux libsecret 读取超时");
            }
            if (proc.exitValue() != 0) {
                return Optional.empty();
            }
            byte[] out = proc.getInputStream().readAllBytes();
            String val = new String(out, StandardCharsets.UTF_8).replaceAll("[\\r\\n]+$", "");
            Arrays.fill(out, (byte) 0);
            return val.isEmpty() ? Optional.empty() : Optional.of(val.toCharArray());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Linux libsecret 读取异常: " + SecretRedactor.redactThrowable(e));
        }
    }

    @Override
    public void delete(String ref) {
        validateRef(ref);
        try {
            Process proc = new ProcessBuilder(
                    secretToolCmd, "clear",
                    SERVICE_KEY, SERVICE_VAL,
                    REF_KEY, ref)
                    .redirectErrorStream(true)
                    .start();
            proc.waitFor(10, TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isDegradedMode() {
        return false;
    }

    @Override
    public String backendName() {
        return "Linux libsecret (secret-tool)";
    }

    private static void validateRef(String ref) {
        if (ref == null || ref.isBlank()) {
            throw new IllegalArgumentException("Invalid credential reference");
        }
    }
}
