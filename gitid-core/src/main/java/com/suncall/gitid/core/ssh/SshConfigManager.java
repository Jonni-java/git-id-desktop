package com.suncall.gitid.core.ssh;

import com.suncall.gitid.core.config.AtomicConfigWriter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.storage.AppPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * Idempotently maintains the GitID managed section inside ~/.ssh/config using IdentityAgent none
 * and IdentitiesOnly yes so multiple accounts on the same host never collide (P0-04).
 */
public final class SshConfigManager {

    public static final String START_MARKER = "# >>> GitID Managed Start >>>";
    public static final String END_MARKER = "# <<< GitID Managed End <<<";

    private final AppPaths paths;
    private final AtomicConfigWriter writer;

    public SshConfigManager(AppPaths paths, AtomicConfigWriter writer) {
        this.paths = paths;
        this.writer = writer;
    }

    public String renderManagedBlock(List<AccountRecord> accounts, Map<String, Path> customHosts) {
        List<AccountRecord> sshAccounts = accounts.stream()
                .filter(AccountRecord::enabled)
                .filter(a -> a.authType() == AuthType.SSH)
                .filter(a -> a.sshHostAlias() != null && !a.sshHostAlias().isBlank())
                .filter(a -> resolvePrivateKeyPath(a) != null)
                .toList();
        if (sshAccounts.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(START_MARKER).append('\n');
        sb.append("# Managed by GitID Desktop. Do not edit inside this block.\n");
        for (AccountRecord acc : sshAccounts) {
            Path hostOverride = customHosts != null ? customHosts.get(acc.id()) : null;
            String hostName = hostOverride != null
                    ? hostOverride.toString()
                    : acc.platform().defaultHost();
            if (hostName == null || hostName.isBlank()) {
                continue;
            }
            Path privKey = resolvePrivateKeyPath(acc);
            sb.append("Host ").append(acc.sshHostAlias()).append('\n');
            sb.append("  HostName ").append(hostName).append('\n');
            sb.append("  User git\n");
            sb.append("  IdentityFile \"").append(privKey.toAbsolutePath().normalize()).append("\"\n");
            sb.append("  IdentitiesOnly yes\n");
            sb.append("  IdentityAgent none\n");
        }
        sb.append(END_MARKER).append('\n');
        return sb.toString();
    }

    public String mergeManagedSection(String existingContent, String managedBlock) {
        String existing = existingContent == null ? "" : existingContent;
        int startIdx = existing.indexOf(START_MARKER);
        int endIdx = existing.indexOf(END_MARKER);

        String prefix;
        String suffix;
        if (startIdx >= 0 && endIdx > startIdx) {
            prefix = existing.substring(0, startIdx);
            int afterEnd = endIdx + END_MARKER.length();
            if (afterEnd < existing.length() && existing.charAt(afterEnd) == '\r') {
                afterEnd++;
            }
            if (afterEnd < existing.length() && existing.charAt(afterEnd) == '\n') {
                afterEnd++;
            }
            suffix = existing.substring(afterEnd);
        } else {
            prefix = existing;
            suffix = "";
        }

        String cleanedPrefix = stripTrailingNewlines(prefix);
        String cleanedSuffix = stripLeadingNewlines(suffix);
        String cleanedManaged = managedBlock == null ? "" : managedBlock.trim();

        StringBuilder out = new StringBuilder();
        if (!cleanedPrefix.isEmpty()) {
            out.append(cleanedPrefix);
        }
        if (!cleanedManaged.isEmpty()) {
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            out.append(cleanedManaged);
        }
        if (!cleanedSuffix.isEmpty()) {
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            out.append(cleanedSuffix);
        }
        if (!out.isEmpty()) {
            out.append('\n');
        }
        return out.toString();
    }

    public AtomicConfigWriter.CommitResult syncManagedBlock(List<AccountRecord> accounts) throws IOException, SQLException {
        return syncManagedBlock(accounts, Map.of());
    }

    public AtomicConfigWriter.CommitResult syncManagedBlock(
            List<AccountRecord> accounts, Map<String, Path> customHosts) throws IOException, SQLException {
        Path cfg = paths.sshConfigPath();
        String current = Files.exists(cfg) ? Files.readString(cfg, StandardCharsets.UTF_8) : "";
        String block = renderManagedBlock(accounts, customHosts);
        String next = mergeManagedSection(current, block);
        return writer.commit("Sync ~/.ssh/config GitID managed block", List.of(
                new AtomicConfigWriter.WriteOp(cfg, next, false)
        ));
    }

    public boolean removeManagedBlock() throws IOException, SQLException {
        Path cfg = paths.sshConfigPath();
        if (!Files.exists(cfg)) {
            return false;
        }
        String current = Files.readString(cfg, StandardCharsets.UTF_8);
        if (!current.contains(START_MARKER)) {
            return false;
        }
        String next = mergeManagedSection(current, "");
        writer.commit("Remove GitID managed block from ~/.ssh/config", List.of(
                new AtomicConfigWriter.WriteOp(cfg, next, false)
        ));
        return true;
    }

    private static Path resolvePrivateKeyPath(AccountRecord acc) {
        String pub = acc.publicKeyPath();
        if (pub == null || pub.isBlank()) {
            return null;
        }
        String trimmed = pub.trim();
        String priv = trimmed.endsWith(".pub")
                ? trimmed.substring(0, trimmed.length() - 4)
                : trimmed;
        return Path.of(priv);
    }

    private static String stripTrailingNewlines(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == '\n' || s.charAt(end - 1) == '\r')) {
            end--;
        }
        return s.substring(0, end);
    }

    private static String stripLeadingNewlines(String s) {
        int start = 0;
        while (start < s.length() && (s.charAt(start) == '\n' || s.charAt(start) == '\r')) {
            start++;
        }
        return s.substring(start);
    }
}
