package com.suncall.gitid.core.security;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * macOS Keychain backend using /usr/bin/security.
 * Passes write commands via `security -i` stdin to avoid exposing secrets in process argv.
 */
public final class MacKeychainVault implements CredentialVault {

    private static final String SERVICE_NAME = "com.suncall.gitid";

    @Override
    public void put(String ref, char[] secret) {
        validateRef(ref);
        if (secret == null) {
            throw new IllegalArgumentException("Secret must not be null");
        }
        String secretValue = new String(secret);
        String command = "add-generic-password -U -a " + quoteForSecurityInteractive(ref)
                + " -s " + quoteForSecurityInteractive(SERVICE_NAME)
                + " -w " + quoteForSecurityInteractive(secretValue) + "\n";
        byte[] commandBytes = command.getBytes(StandardCharsets.UTF_8);
        try {
            Process proc = new ProcessBuilder("/usr/bin/security", "-i")
                    .redirectErrorStream(true)
                    .start();
            try (OutputStream os = proc.getOutputStream()) {
                os.write(commandBytes);
                os.flush();
            }
            boolean finished = proc.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                throw new IllegalStateException("macOS Keychain 写入超时");
            }
            if (proc.exitValue() != 0) {
                String err = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                throw new IllegalStateException("macOS Keychain 写入失败: " + SecretRedactor.redact(err));
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("macOS Keychain 写入异常: " + SecretRedactor.redactThrowable(e));
        } finally {
            Arrays.fill(commandBytes, (byte) 0);
        }
    }

    @Override
    public Optional<char[]> get(String ref) {
        validateRef(ref);
        try {
            Process proc = new ProcessBuilder(
                    "/usr/bin/security", "find-generic-password",
                    "-a", ref,
                    "-s", SERVICE_NAME,
                    "-w")
                    .start();
            boolean finished = proc.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                throw new IllegalStateException("macOS Keychain 读取超时");
            }
            if (proc.exitValue() == 44) {
                return Optional.empty();
            }
            if (proc.exitValue() != 0) {
                String err = new String(proc.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
                if (err.contains("could not be found")) {
                    return Optional.empty();
                }
                throw new IllegalStateException("macOS Keychain 读取失败: " + SecretRedactor.redact(err));
            }
            byte[] out = proc.getInputStream().readAllBytes();
            String val = new String(out, StandardCharsets.UTF_8).replaceAll("[\\r\\n]+$", "");
            Arrays.fill(out, (byte) 0);
            return Optional.of(val.toCharArray());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("macOS Keychain 读取异常: " + SecretRedactor.redactThrowable(e));
        }
    }

    @Override
    public void delete(String ref) {
        validateRef(ref);
        try {
            Process proc = new ProcessBuilder(
                    "/usr/bin/security", "delete-generic-password",
                    "-a", ref,
                    "-s", SERVICE_NAME)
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
        return "macOS Keychain";
    }

    private static void validateRef(String ref) {
        if (ref == null || ref.isBlank() || ref.contains("\n") || ref.contains("\r")) {
            throw new IllegalArgumentException("Invalid credential reference");
        }
    }

    private static String quoteForSecurityInteractive(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
