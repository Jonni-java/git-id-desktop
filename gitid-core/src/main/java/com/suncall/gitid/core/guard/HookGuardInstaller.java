package com.suncall.gitid.core.guard;

import com.suncall.gitid.core.config.AtomicConfigWriter;
import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Installs and cleanly uninstalls pre-push anti-mismatch guards while chaining existing hooks (such as Husky) (P0-08).
 */
public final class HookGuardInstaller {

    public static final String GUARD_MARKER = "# GITID-MANAGED-PRE-PUSH";
    private static final String CHAINED_SUFFIX = ".gitid-chained";

    private final AtomicConfigWriter writer;
    private final GitCliAdapter gitCli;

    public HookGuardInstaller(AtomicConfigWriter writer, GitCliAdapter gitCli) {
        this.writer = writer;
        this.gitCli = gitCli;
    }

    public Path resolveHooksDirectory(Path repoDir) throws IOException {
        Path normalizedRepo = repoDir.toAbsolutePath().normalize();
        String configured = gitCli.getLocalConfig(normalizedRepo, "core.hooksPath").orElse("");
        if (!configured.isBlank()) {
            Path p = Path.of(configured);
            return p.isAbsolute() ? p.normalize() : normalizedRepo.resolve(p).normalize();
        }
        return normalizedRepo.resolve(".git").resolve("hooks");
    }

    public boolean isGuardInstalled(Path repoDir) {
        if (repoDir == null || !Files.isDirectory(repoDir)) {
            return false;
        }
        try {
            Path hookFile = resolveHooksDirectory(repoDir).resolve("pre-push");
            if (!Files.isRegularFile(hookFile)) {
                return false;
            }
            return Files.readString(hookFile, StandardCharsets.UTF_8).contains(GUARD_MARKER);
        } catch (IOException e) {
            return false;
        }
    }

    public Path installPrePushGuard(Path repoDir, AccountRecord expectedAccount) throws IOException, SQLException {
        Path hooksDir = resolveHooksDirectory(repoDir);
        Files.createDirectories(hooksDir);
        Path hookFile = hooksDir.resolve("pre-push");
        Path chainedFile = hooksDir.resolve("pre-push" + CHAINED_SUFFIX);

        List<AtomicConfigWriter.WriteOp> ops = new java.util.ArrayList<>();
        if (Files.exists(hookFile)) {
            String existing = Files.readString(hookFile, StandardCharsets.UTF_8);
            if (!existing.contains(GUARD_MARKER) && !Files.exists(chainedFile)) {
                ops.add(new AtomicConfigWriter.WriteOp(chainedFile, existing, true));
            }
        }
        String script = renderGuardScript(expectedAccount);
        ops.add(new AtomicConfigWriter.WriteOp(hookFile, script, true));
        writer.commit("Install pre-push guard for " + expectedAccount.label(), ops);

        makeExecutable(hookFile);
        if (Files.exists(chainedFile)) {
            makeExecutable(chainedFile);
        }
        return hookFile;
    }

    public boolean uninstallPrePushGuard(Path repoDir) throws IOException, SQLException {
        Path hooksDir = resolveHooksDirectory(repoDir);
        Path hookFile = hooksDir.resolve("pre-push");
        Path chainedFile = hooksDir.resolve("pre-push" + CHAINED_SUFFIX);
        if (!Files.exists(hookFile)) {
            return false;
        }
        String existing = Files.readString(hookFile, StandardCharsets.UTF_8);
        if (!existing.contains(GUARD_MARKER)) {
            return false;
        }
        if (Files.exists(chainedFile)) {
            String orig = Files.readString(chainedFile, StandardCharsets.UTF_8);
            writer.commit("Restore original pre-push hook after removing GitID guard", List.of(
                    new AtomicConfigWriter.WriteOp(hookFile, orig, true)
            ));
            makeExecutable(hookFile);
            Files.deleteIfExists(chainedFile);
        } else {
            Files.deleteIfExists(hookFile);
        }
        return true;
    }

    public static String renderGuardScript(AccountRecord account) {
        String expectedEmail = escapeSingleQuotes(account.email());
        String expectedLabel = escapeSingleQuotes(account.label());
        String expectedAlias = escapeSingleQuotes(account.sshHostAlias() == null ? "" : account.sshHostAlias());
        String platformHost = escapeSingleQuotes(account.platform().defaultHost());

        return """
                #!/bin/sh
                %s
                # Expected Account: %s (%s)

                if [ "$GITID_BYPASS_GUARD" = "1" ]; then
                  echo "[GitID 保护锁] 已检测到 GITID_BYPASS_GUARD=1，本次推送跳过身份核验。" >&2
                else
                  ACTUAL_EMAIL=$(git config --local --get user.email || git config --get user.email || echo "")
                  if [ "$ACTUAL_EMAIL" != "%s" ]; then
                    echo "❌ [GitID 防错推保护锁拦截] 当前仓库邮箱 ($ACTUAL_EMAIL) 与绑定账号「%s」期望邮箱 (%s) 不一致！" >&2
                    echo "   修复建议：请在 GitID Desktop 中为该仓库重新绑定身份，或执行 git config --local user.email '%s'。" >&2
                    exit 1
                  fi

                  EXPECTED_ALIAS="%s"
                  PLATFORM_HOST="%s"
                  if [ -n "$EXPECTED_ALIAS" ] && [ -n "$PLATFORM_HOST" ]; then
                    REMOTE_URL="$2"
                    case "$REMOTE_URL" in
                      *"$PLATFORM_HOST"*)
                        case "$REMOTE_URL" in
                          *"$EXPECTED_ALIAS"*) ;;
                          *)
                            echo "❌ [GitID 防错推保护锁拦截] 当前推送地址 ($REMOTE_URL) 未使用专属隔离通道 ($EXPECTED_ALIAS)，可能引发多账号串号！" >&2
                            echo "   修复建议：请在 GitID Desktop「项目与保护锁」点击一键改写通道地址。" >&2
                            exit 1
                            ;;
                        esac
                        ;;
                    esac
                  fi
                fi

                HOOK_DIR=$(dirname "$0")
                CHAINED_HOOK="$HOOK_DIR/pre-push%s"
                if [ -x "$CHAINED_HOOK" ]; then
                  "$CHAINED_HOOK" "$@"
                  exit $?
                fi
                exit 0
                """.formatted(
                GUARD_MARKER,
                expectedLabel, expectedEmail,
                expectedEmail,
                expectedLabel, expectedEmail,
                expectedEmail,
                expectedAlias, platformHost,
                CHAINED_SUFFIX
        );
    }

    private static String escapeSingleQuotes(String value) {
        return value == null ? "" : value.replace("'", "");
    }

    private static void makeExecutable(Path file) {
        try {
            if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
                Set<PosixFilePermission> perms = EnumSet.of(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.OWNER_EXECUTE,
                        PosixFilePermission.GROUP_READ,
                        PosixFilePermission.GROUP_EXECUTE,
                        PosixFilePermission.OTHERS_READ,
                        PosixFilePermission.OTHERS_EXECUTE
                );
                Files.setPosixFilePermissions(file, perms);
            } else {
                file.toFile().setExecutable(true, false);
            }
        } catch (IOException | UnsupportedOperationException ignored) {
        }
    }
}
