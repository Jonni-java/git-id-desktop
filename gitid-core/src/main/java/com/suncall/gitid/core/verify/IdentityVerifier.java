package com.suncall.gitid.core.verify;

import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dual identity verification: compares `ssh -T` authenticated username against platform `/user` (PAT) (P0-07).
 */
public final class IdentityVerifier {

    private static final Pattern ANSI_ESCAPE_PATTERN = Pattern.compile("\\u001B\\[[0-9;]*[A-Za-z]");

    private static final List<Pattern> SSH_USER_PATTERNS = List.of(
            Pattern.compile("Welcome to (?:GitLab|GitCode|AtomGit),\\s*@?([A-Za-z0-9._\\-]+)!?(?=\\s|$)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Hi\\s+there,\\s*([A-Za-z0-9._\\-]+)!", Pattern.CASE_INSENSITIVE),
            // Gitee typically responds: "Hi <nickname>(@<login>)! You've successfully authenticated..."
            Pattern.compile("Hi\\s+[^!\\r\\n]*?\\(@([A-Za-z0-9._\\-]+)\\)!\\s*You've successfully authenticated", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Hi\\s+@?([A-Za-z0-9._\\-]+)(?:\\([^)]*\\))?!\\s*You've successfully authenticated", Pattern.CASE_INSENSITIVE)
    );

    @FunctionalInterface
    public interface SshProbe {
        GitCliAdapter.CommandResult probe(AccountRecord account) throws IOException;
    }

    @FunctionalInterface
    public interface ApiUserProbe {
        Optional<String> fetchUsername(AccountRecord account) throws IOException;
    }

    public record VerificationResult(
            boolean matched,
            String sshUsername,
            String apiUsername,
            String summary,
            ErrorTranslator.TranslatedError hint
    ) {
    }

    public static String normalizeUsername(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        while (trimmed.startsWith("@")) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed;
    }

    public static String stripAnsi(String raw) {
        return raw == null ? "" : ANSI_ESCAPE_PATTERN.matcher(raw).replaceAll("");
    }

    public static Optional<String> parseSshUsername(String sshOutput) {
        String cleaned = stripAnsi(sshOutput);
        if (cleaned.isBlank()) {
            return Optional.empty();
        }
        for (Pattern pattern : SSH_USER_PATTERNS) {
            Matcher m = pattern.matcher(cleaned);
            if (m.find()) {
                return Optional.of(normalizeUsername(m.group(1)));
            }
        }
        return Optional.empty();
    }

    public VerificationResult verifyWithSystemSsh(
            AccountRecord account, GitCliAdapter gitCli, Path sshConfigPath, ApiUserProbe apiProbe) throws IOException {
        return verifyAccount(account, acc -> gitCli.testSshConnection(acc.sshHostAlias(), sshConfigPath), apiProbe);
    }

    public VerificationResult verifyAccount(
            AccountRecord account, SshProbe sshProbe, ApiUserProbe apiProbe) throws IOException {
        String expected = normalizeUsername(account.username());

        if (account.authType() == AuthType.HTTPS_PAT) {
            return verifyHttpsPatOnly(account, expected, apiProbe);
        }

        GitCliAdapter.CommandResult sshRes = sshProbe.probe(account);
        String combinedSsh = sshRes.combinedOutput();
        Optional<String> sshUserOpt = parseSshUsername(combinedSsh);

        if (sshUserOpt.isEmpty()) {
            return new VerificationResult(
                    false, "", "",
                    "SSH 连通测试失败：未能从平台响应中识别出登录用户名",
                    ErrorTranslator.translate(stripAnsi(combinedSsh))
            );
        }
        String actualSsh = sshUserOpt.get();

        Optional<String> apiUserOpt;
        try {
            apiUserOpt = apiProbe != null ? apiProbe.fetchUsername(account) : Optional.empty();
        } catch (IOException apiErr) {
            String errMsg = summarizeException(apiErr);
            return new VerificationResult(
                    false,
                    actualSsh,
                    "",
                    "SSH 通道已识别为 @" + actualSsh + "，但平台令牌（PAT）核验失败：" + errMsg,
                    new ErrorTranslator.TranslatedError(
                            "TOKEN_VERIFY_FAILED",
                            "SSH 已连通，但平台令牌（PAT）核验失败",
                            "SSH 登录身份为 @" + actualSsh + "；调用平台 API 核验令牌时返回错误：" + errMsg,
                            "请检查：① 令牌是否复制完整（无多余空格）；② 是否勾选读取用户信息及 repo/api 权限；③ 网络或系统代理是否可达平台 API。"
                    )
            );
        }

        if (apiUserOpt.isPresent()) {
            String actualApi = normalizeUsername(apiUserOpt.get());
            boolean sshMatchesExpected = expected.equalsIgnoreCase(actualSsh);
            boolean apiMatchesExpected = expected.equalsIgnoreCase(actualApi);
            boolean crossMatched = actualSsh.equalsIgnoreCase(actualApi);
            if (!crossMatched || !sshMatchesExpected || !apiMatchesExpected) {
                return new VerificationResult(
                        false,
                        actualSsh,
                        actualApi,
                        String.format("身份不一致：账号填写(@%s) / SSH(@%s) / 平台令牌(@%s) 不匹配！",
                                expected, actualSsh, actualApi),
                        new ErrorTranslator.TranslatedError(
                                "IDENTITY_MISMATCH",
                                "账号登录名、SSH 钥匙或平台令牌未对应同一账号",
                                "当前填写登录名为 @" + expected + "，SSH 返回 @" + actualSsh + "，令牌 API 返回 @" + actualApi + "。",
                                "请确认：①「平台登录名」填的是主页 URL 里的纯用户名（不是中文昵称、也不要加 @）；② 公钥和个人令牌均创建于 @" + expected + " 名下。"
                        )
                );
            }
            return new VerificationResult(
                    true, actualSsh, actualApi,
                    "双重校验通过：SSH 与平台令牌均确认为 @" + actualSsh, null
            );
        }

        if (!expected.equalsIgnoreCase(actualSsh)) {
            return new VerificationResult(
                    false, actualSsh, "",
                    String.format("SSH 身份不匹配：期望账号 @%s，但实际识别为 @%s", expected, actualSsh),
                    new ErrorTranslator.TranslatedError(
                            "SSH_ACCOUNT_MISMATCH",
                            "SSH 钥匙绑到了另一个账号或登录名填写有误",
                            "当前公钥实际对应 @" + actualSsh + "，与填写的 @" + expected + " 不一致。",
                            "请核对「平台登录名」是否为 @" + actualSsh + "（非中文昵称），或为 @" + expected + " 重新生成并绑定专用钥匙。"
                    )
            );
        }

        return new VerificationResult(
                true, actualSsh, "",
                "SSH 身份校验通过（@" + actualSsh + "）；若需更严格校验，可补充平台 PAT 令牌做 /user 双比对",
                null
        );
    }

    private static VerificationResult verifyHttpsPatOnly(
            AccountRecord account, String expected, ApiUserProbe apiProbe) {
        Optional<String> apiUserOpt;
        try {
            apiUserOpt = apiProbe != null ? apiProbe.fetchUsername(account) : Optional.empty();
        } catch (IOException apiErr) {
            String errMsg = summarizeException(apiErr);
            return new VerificationResult(
                    false,
                    "",
                    "",
                    "平台令牌（PAT）核验失败：" + errMsg,
                    new ErrorTranslator.TranslatedError(
                            "TOKEN_VERIFY_FAILED",
                            "平台令牌（PAT）连接或鉴权失败",
                            "错误详情：" + errMsg,
                            "请检查令牌是否复制完整（无多余空格）、是否过期、权限 Scope 是否包含读取用户信息（read:user / user_info / api），以及网络/代理是否正常。"
                    )
            );
        }
        if (apiUserOpt.isEmpty()) {
            return new VerificationResult(
                    false,
                    "",
                    "",
                    "尚未配置平台个人访问令牌（PAT），请先填入令牌后再测试",
                    new ErrorTranslator.TranslatedError(
                            "TOKEN_MISSING",
                            "缺少平台访问令牌（PAT）",
                            "HTTPS 协议账号依赖平台个人访问令牌进行身份核验。",
                            "请在上方粘贴对应平台的 PAT 令牌后再点击测试。"
                    )
            );
        }
        String actualApi = normalizeUsername(apiUserOpt.get());
        if (!expected.equalsIgnoreCase(actualApi)) {
            return new VerificationResult(
                    false,
                    "",
                    actualApi,
                    String.format("身份不一致：账号填写(@%s) / 平台令牌(@%s) 不匹配！", expected, actualApi),
                    new ErrorTranslator.TranslatedError(
                            "IDENTITY_MISMATCH",
                            "平台令牌与填写的登录名不匹配",
                            "填写的登录名为 @" + expected + "，但该令牌在平台查询到的账号是 @" + actualApi + "。",
                            "请确认「平台登录名」填的是纯用户名（非中文昵称），并确保令牌生成自该账号。"
                    )
            );
        }
        return new VerificationResult(
                true, "", actualApi,
                "HTTPS 平台令牌核验通过：确认为 @" + actualApi, null
        );
    }

    private static String summarizeException(Throwable err) {
        if (err == null || err.getMessage() == null || err.getMessage().isBlank()) {
            return err == null ? "未知网络错误" : err.getClass().getSimpleName();
        }
        return err.getMessage().trim();
    }
}
