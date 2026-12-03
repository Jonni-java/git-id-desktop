package com.suncall.gitid.core.git;

import com.suncall.gitid.core.security.SecretRedactor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Executes network, clone, ssh, and config-writing operations strictly via system git/ssh CLI.
 */
public final class GitCliAdapter {

    private static final long DEFAULT_TIMEOUT_SECONDS = 30;

    public record CommandResult(int exitCode, String stdout, String stderr) {
        public boolean isSuccess() {
            return exitCode == 0;
        }

        public String combinedOutput() {
            if (stdout.isBlank()) {
                return stderr;
            }
            if (stderr.isBlank()) {
                return stdout;
            }
            return stdout + "\n" + stderr;
        }
    }

    public CommandResult runGit(Path workDir, List<String> args) throws IOException {
        return runGit(workDir, args, Map.of());
    }

    public CommandResult runGit(Path workDir, List<String> args, Map<String, String> extraEnv) throws IOException {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(args);
        return execute(cmd, workDir, extraEnv, DEFAULT_TIMEOUT_SECONDS);
    }

    public record AheadBehind(int ahead, int behind) {
    }

    public Map<String, String> sshEnv(Path customSshConfig) {
        if (customSshConfig != null && Files.exists(customSshConfig)) {
            return Map.of("GIT_SSH_COMMAND", buildSshCommand(customSshConfig));
        }
        return Map.of();
    }

    public CommandResult cloneRepository(String remoteUrl, Path targetDir, Path customSshConfig) throws IOException {
        Path parent = targetDir.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        return runGit(
                parent,
                List.of("clone", remoteUrl, targetDir.toAbsolutePath().normalize().toString()),
                sshEnv(customSshConfig));
    }

    public void setLocalConfig(Path repoDir, String key, String value) throws IOException {
        CommandResult res = runGit(repoDir, List.of("config", "--local", key, value));
        if (!res.isSuccess()) {
            throw new IOException("写入仓库本地配置失败 (" + key + "): " + SecretRedactor.redact(res.stderr()));
        }
    }

    public Optional<String> getLocalConfig(Path repoDir, String key) throws IOException {
        CommandResult res = runGit(repoDir, List.of("config", "--local", "--get", key));
        if (!res.isSuccess()) {
            return Optional.empty();
        }
        String val = res.stdout().trim();
        return val.isEmpty() ? Optional.empty() : Optional.of(val);
    }

    public void setRemoteUrl(Path repoDir, String remoteName, String url) throws IOException {
        CommandResult res = runGit(repoDir, List.of("remote", "set-url", remoteName, url));
        if (!res.isSuccess()) {
            throw new IOException("更新 remote 地址失败 (" + remoteName + "): " + SecretRedactor.redact(res.stderr()));
        }
    }

    public void addRemote(Path repoDir, String remoteName, String url) throws IOException {
        CommandResult res = runGit(repoDir, List.of("remote", "add", remoteName, url));
        if (!res.isSuccess()) {
            throw new IOException("新增 remote 失败 (" + remoteName + "): " + SecretRedactor.redact(res.stderr()));
        }
    }

    public void removeRemote(Path repoDir, String remoteName) throws IOException {
        CommandResult res = runGit(repoDir, List.of("remote", "remove", remoteName));
        if (!res.isSuccess()) {
            throw new IOException("移除 remote 失败 (" + remoteName + "): " + SecretRedactor.redact(res.stderr()));
        }
    }

    public void renameRemote(Path repoDir, String oldName, String newName) throws IOException {
        CommandResult res = runGit(repoDir, List.of("remote", "rename", oldName, newName));
        if (!res.isSuccess()) {
            throw new IOException("重命名 remote 失败 (" + oldName + " -> " + newName + "): " + SecretRedactor.redact(res.stderr()));
        }
    }

    public Optional<String> getRemoteUrl(Path repoDir, String remoteName) throws IOException {
        CommandResult res = runGit(repoDir, List.of("remote", "get-url", remoteName));
        if (!res.isSuccess()) {
            return Optional.empty();
        }
        String url = res.stdout().trim();
        return url.isEmpty() ? Optional.empty() : Optional.of(url);
    }

    public Map<String, String> listRemotes(Path repoDir) throws IOException {
        CommandResult res = runGit(repoDir, List.of("remote", "-v"));
        Map<String, String> remotes = new LinkedHashMap<>();
        if (!res.isSuccess() || res.stdout().isBlank()) {
            return remotes;
        }
        for (String line : res.stdout().split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length >= 2) {
                String name = parts[0];
                String url = parts[1];
                if (trimmed.endsWith("(push)") || !remotes.containsKey(name)) {
                    remotes.put(name, url);
                }
            }
        }
        return remotes;
    }

    public CommandResult fetch(Path repoDir, String remoteName, Path customSshConfig) throws IOException {
        return runGit(repoDir, List.of("fetch", remoteName), sshEnv(customSshConfig));
    }

    public CommandResult fetchRef(Path repoDir, String remoteName, String refspec, Path customSshConfig) throws IOException {
        return runGit(repoDir, List.of("fetch", remoteName, refspec), sshEnv(customSshConfig));
    }

    public CommandResult pushBranch(Path repoDir, String remoteName, String branch, Path customSshConfig) throws IOException {
        return runGit(repoDir, List.of("push", remoteName, branch), sshEnv(customSshConfig));
    }

    public List<String> listLocalTags(Path repoDir) throws IOException {
        CommandResult res = runGit(repoDir, List.of("tag", "--sort=-creatordate"));
        if (!res.isSuccess() || res.stdout().isBlank()) {
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        for (String line : res.stdout().split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                tags.add(trimmed);
            }
        }
        return tags;
    }

    public boolean tagExists(Path repoDir, String tagName) throws IOException {
        if (tagName == null || tagName.isBlank()) {
            return false;
        }
        CommandResult res = runGit(repoDir, List.of("rev-parse", "-q", "--verify", "refs/tags/" + tagName.trim()));
        return res.isSuccess();
    }

    public CommandResult createAnnotatedTag(Path repoDir, String tagName, String message) throws IOException {
        String msg = (message == null || message.isBlank()) ? tagName : message;
        return runGit(repoDir, List.of("tag", "-a", tagName.trim(), "-m", msg));
    }

    public CommandResult pushTag(Path repoDir, String remoteName, String tagName, Path customSshConfig) throws IOException {
        return runGit(repoDir, List.of("push", remoteName, "refs/tags/" + tagName.trim()), sshEnv(customSshConfig));
    }

    public CommandResult stageAndCommitFiles(Path repoDir, List<String> relativePaths, String message) throws IOException {
        if (relativePaths == null || relativePaths.isEmpty()) {
            throw new IllegalArgumentException("需要提交的文件路径列表不能为空");
        }
        List<String> addArgs = new ArrayList<>();
        addArgs.add("add");
        addArgs.add("--");
        addArgs.addAll(relativePaths);
        CommandResult addRes = runGit(repoDir, addArgs);
        if (!addRes.isSuccess()) {
            return addRes;
        }

        List<String> diffArgs = new ArrayList<>();
        diffArgs.add("diff");
        diffArgs.add("--cached");
        diffArgs.add("--quiet");
        diffArgs.add("--");
        diffArgs.addAll(relativePaths);
        CommandResult diffRes = runGit(repoDir, diffArgs);
        if (diffRes.isSuccess()) {
            return new CommandResult(0, "nothing to commit", "");
        }

        List<String> commitArgs = new ArrayList<>();
        commitArgs.add("commit");
        commitArgs.add("-m");
        commitArgs.add(message);
        commitArgs.add("--");
        commitArgs.addAll(relativePaths);
        return runGit(repoDir, commitArgs);
    }

    public Optional<String> getObjectFormat(Path repoDir) throws IOException {
        CommandResult res = runGit(repoDir, List.of("rev-parse", "--show-object-format"));
        if (!res.isSuccess()) {
            return Optional.empty();
        }
        String fmt = res.stdout().trim().toLowerCase(Locale.ROOT);
        return fmt.isEmpty() ? Optional.empty() : Optional.of(fmt);
    }

    public boolean hasLocalRefs(Path repoDir, String refPrefix) throws IOException {
        CommandResult res = runGit(repoDir, List.of("for-each-ref", "--count=1", refPrefix));
        return res.isSuccess() && !res.stdout().isBlank();
    }

    public CommandResult pushMirrorDryRun(Path repoDir, String remoteName, Path customSshConfig) throws IOException {
        return pushMirrorDryRun(repoDir, remoteName, customSshConfig, false);
    }

    public CommandResult pushMirrorDryRun(
            Path repoDir, String remoteName, Path customSshConfig, boolean includeTags) throws IOException {
        return runGit(repoDir, buildSafeMirrorPushArgs(repoDir, remoteName, true, includeTags), sshEnv(customSshConfig));
    }

    public CommandResult pushMirror(Path repoDir, String remoteName, Path customSshConfig) throws IOException {
        return pushMirror(repoDir, remoteName, customSshConfig, false);
    }

    public CommandResult pushMirror(
            Path repoDir, String remoteName, Path customSshConfig, boolean includeTags) throws IOException {
        return runGit(repoDir, buildSafeMirrorPushArgs(repoDir, remoteName, false, includeTags), sshEnv(customSshConfig));
    }

    private List<String> buildSafeMirrorPushArgs(
            Path repoDir, String remoteName, boolean dryRun, boolean includeTags) throws IOException {
        List<String> args = new ArrayList<>();
        args.add("push");
        args.add("--prune");
        if (dryRun) {
            args.add("--dry-run");
        }
        args.add(remoteName);
        args.add("+refs/heads/*:refs/heads/*");
        if (includeTags || hasLocalRefs(repoDir, "refs/tags")) {
            args.add("+refs/tags/*:refs/tags/*");
        }
        return args;
    }

    public Map<String, String> lsRemoteHeadsAndTags(Path repoDir, String remoteName, Path customSshConfig) throws IOException {
        CommandResult res = runGit(repoDir, List.of("ls-remote", "--heads", "--tags", remoteName), sshEnv(customSshConfig));
        if (!res.isSuccess()) {
            throw new IOException("探测远端 refs 失败 (" + remoteName + "): " + SecretRedactor.redact(res.combinedOutput()));
        }
        Map<String, String> refs = new LinkedHashMap<>();
        if (res.stdout().isBlank()) {
            return refs;
        }
        for (String line : res.stdout().split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length >= 2) {
                String sha = parts[0];
                String ref = parts[1];
                if (ref.endsWith("^{}")) {
                    // For annotated tags, prefer the dereferenced commit SHA for ancestor checks.
                    refs.put(ref.substring(0, ref.length() - 3), sha);
                } else {
                    refs.putIfAbsent(ref, sha);
                }
            }
        }
        return refs;
    }

    public Optional<String> currentBranch(Path repoDir) throws IOException {
        CommandResult res = runGit(repoDir, List.of("symbolic-ref", "--short", "HEAD"));
        if (!res.isSuccess()) {
            return Optional.empty();
        }
        String branch = res.stdout().trim();
        return branch.isEmpty() ? Optional.empty() : Optional.of(branch);
    }

    public AheadBehind revListAheadBehind(Path repoDir, String leftRef, String rightRef) throws IOException {
        CommandResult res = runGit(repoDir, List.of("rev-list", "--left-right", "--count", leftRef + "..." + rightRef));
        if (!res.isSuccess()) {
            throw new IOException("计算分支差异失败 (" + leftRef + "..." + rightRef + "): " + res.combinedOutput());
        }
        String[] parts = res.stdout().trim().split("\\s+");
        if (parts.length < 2) {
            throw new IOException("无法解析 rev-list 输出: " + res.stdout());
        }
        return new AheadBehind(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }

    public boolean isAncestor(Path repoDir, String ancestorSha, String descendantRef) throws IOException {
        CommandResult res = runGit(repoDir, List.of("merge-base", "--is-ancestor", ancestorSha, descendantRef));
        return res.isSuccess();
    }

    public boolean isContainedInLocalHeadsOrTags(Path repoDir, String objectSha) throws IOException {
        CommandResult res = runGit(repoDir, List.of("for-each-ref", "--contains", objectSha, "refs/heads", "refs/tags"));
        return res.isSuccess() && !res.stdout().isBlank();
    }

    public boolean isWorkingTreeClean(Path repoDir) throws IOException {
        CommandResult res = runGit(repoDir, List.of("status", "--porcelain"));
        return res.isSuccess() && res.stdout().isBlank();
    }

    public CommandResult checkoutNewOrResetBranch(Path repoDir, String branchName, String startPoint) throws IOException {
        return runGit(repoDir, List.of("checkout", "-B", branchName, startPoint));
    }

    public CommandResult checkoutBranch(Path repoDir, String branchName) throws IOException {
        return runGit(repoDir, List.of("checkout", branchName));
    }

    public CommandResult mergeNoFf(Path repoDir, String ref, String message) throws IOException {
        return runGit(repoDir, List.of("merge", "--no-ff", "-m", message, ref));
    }

    public CommandResult mergeAbort(Path repoDir) throws IOException {
        return runGit(repoDir, List.of("merge", "--abort"));
    }

    public CommandResult testSshConnection(String hostAlias, Path customSshConfig) throws IOException {
        List<String> cmd = new ArrayList<>();
        cmd.add("ssh");
        if (customSshConfig != null && Files.exists(customSshConfig)) {
            cmd.add("-F");
            cmd.add(customSshConfig.toAbsolutePath().normalize().toString());
        }
        cmd.add("-o");
        cmd.add("BatchMode=yes");
        cmd.add("-o");
        cmd.add("ConnectTimeout=8");
        cmd.add("-T");
        cmd.add("git@" + hostAlias);
        return execute(cmd, null, Map.of(), 15);
    }

    private static String buildSshCommand(Path sshConfig) {
        return "ssh -F \"" + sshConfig.toAbsolutePath().normalize() + "\" -o IdentitiesOnly=yes -o IdentityAgent=none";
    }

    private static CommandResult execute(
            List<String> cmd, Path workDir, Map<String, String> extraEnv, long timeoutSeconds) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (workDir != null) {
            pb.directory(workDir.toFile());
        }
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        if (extraEnv != null) {
            pb.environment().putAll(extraEnv);
        }
        try {
            Process proc = pb.start();
            boolean finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                throw new IOException("命令执行超时 (" + timeoutSeconds + "s): " + String.join(" ", cmd));
            }
            String stdout = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            String stderr = new String(proc.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            return new CommandResult(
                    proc.exitValue(),
                    SecretRedactor.redact(stdout),
                    SecretRedactor.redact(stderr));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("命令执行被中断", e);
        }
    }
}
