package com.suncall.gitid.core.ssh;

import com.suncall.gitid.core.config.AtomicConfigWriter;
import com.suncall.gitid.core.storage.AppPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Probes SSH server host keys with ssh-keyscan and persists user-confirmed fingerprints into known_hosts (P0-15).
 * Never uses StrictHostKeyChecking=no.
 */
public final class KnownHostsManager {

    private final AppPaths paths;
    private final AtomicConfigWriter writer;

    public KnownHostsManager(AppPaths paths, AtomicConfigWriter writer) {
        this.paths = paths;
        this.writer = writer;
    }

    /**
     * Checks whether the target host is already recorded in known_hosts.
     */
    public boolean hasHostKey(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        Path knownHosts = paths.knownHostsPath();
        if (!Files.exists(knownHosts)) {
            return false;
        }
        String target = host.trim();
        try {
            String content = Files.readString(knownHosts, StandardCharsets.UTF_8);
            for (String line : content.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                String[] fields = trimmed.split("\\s+");
                if (fields.length == 0) {
                    continue;
                }
                for (String token : fields[0].split(",")) {
                    String candidate = token.trim();
                    if (candidate.startsWith("[")) {
                        int closing = candidate.indexOf(']');
                        if (closing > 1) {
                            candidate = candidate.substring(1, closing);
                        }
                    }
                    if (candidate.equalsIgnoreCase(target)) {
                        return true;
                    }
                }
            }
        } catch (IOException ignored) {
            return false;
        }
        return false;
    }

    /**
     * Probes and stores host keys only when the host is not yet present in known_hosts.
     */
    public int ensureHostKey(String host, int port) throws IOException, SQLException {
        if (host == null || host.isBlank() || hasHostKey(host)) {
            return 0;
        }
        List<String> keys = probeHostKeys(host, port);
        if (!keys.isEmpty()) {
            appendConfirmedHostKeys(keys);
        }
        return keys.size();
    }

    public List<String> probeHostKeys(String host, int port) throws IOException {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Host must not be blank");
        }
        int effectivePort = port > 0 ? port : 22;
        List<String> cmd = List.of(
                "ssh-keyscan", "-T", "5", "-p", String.valueOf(effectivePort), host.trim()
        );
        try {
            Process proc = new ProcessBuilder(cmd).start();
            if (!proc.waitFor(8, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                throw new IOException("ssh-keyscan 探测主机指纹超时: " + host);
            }
            String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            List<String> lines = new ArrayList<>();
            for (String line : out.split("\\R")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    lines.add(trimmed);
                }
            }
            return lines;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("ssh-keyscan 被中断", e);
        }
    }

    public AtomicConfigWriter.CommitResult appendConfirmedHostKeys(List<String> hostKeyLines)
            throws IOException, SQLException {
        Path knownHosts = paths.knownHostsPath();
        String existing = Files.exists(knownHosts)
                ? Files.readString(knownHosts, StandardCharsets.UTF_8)
                : "";
        Set<String> merged = new LinkedHashSet<>();
        for (String line : existing.split("\\R")) {
            if (!line.isBlank()) {
                merged.add(line);
            }
        }
        if (hostKeyLines != null) {
            for (String line : hostKeyLines) {
                if (line != null && !line.isBlank() && !line.trim().startsWith("#")) {
                    merged.add(line.trim());
                }
            }
        }
        String nextContent = merged.isEmpty() ? "" : String.join("\n", merged) + "\n";
        return writer.commit("Append confirmed SSH host keys to known_hosts", List.of(
                new AtomicConfigWriter.WriteOp(knownHosts, nextContent, false)
        ));
    }
}
