package com.suncall.gitid.core.verify;

import java.util.Locale;

/**
 * Translates cryptic Git / SSH errors into plain-language guidance for beginners (P0-18).
 */
public final class ErrorTranslator {

    public record TranslatedError(
            String code,
            String title,
            String plainExplanation,
            String suggestedAction
    ) {
    }

    private ErrorTranslator() {
    }

    public static TranslatedError translate(String rawError) {
        String raw = rawError == null ? "" : IdentityVerifier.stripAnsi(rawError).trim();
        String lower = raw.toLowerCase(Locale.ROOT);

        if (lower.contains("permission denied (publickey)")) {
            return new TranslatedError(
                    "SSH_PUBLICKEY_DENIED",
                    "Permission denied (publickey)（平台还没认出你的 SSH 钥匙）",
                    "解释：你的公钥还没贴到平台网页设置里，或者系统自动拿了另一把默认钥匙去登录。",
                    "点「复制公钥」贴到对应平台账号的 SSH 公钥设置里，并确保使用 GitID 生成的专属通道推送。"
            );
        }

        if (lower.contains("resource not accessible by personal access token")
                || (lower.contains("403") && (lower.contains("workflow") || lower.contains("actions/workflows")))) {
            return new TranslatedError(
                    "PAT_SCOPE_INSUFFICIENT",
                    "403 Resource not accessible by personal access token（平台令牌权限不足）",
                    "解释：当前保存的访问令牌（PAT）缺少目标操作所需的写权限（如触发 GitHub Actions 云端打包、创建 Release 或上传附件）。",
                    "前往 GitHub Settings → Developer settings → Personal access tokens 编辑当前令牌：细粒度令牌（Fine-grained）请为目标仓库开启 Actions: Read and write 与 Contents: Read and write；经典令牌（Classic）请勾选 repo 与 workflow，保存后原令牌立即生效。"
            );
        }

        if (lower.contains("403") || (lower.contains("permission to") && lower.contains("denied to"))) {
            return new TranslatedError(
                    "HTTPS_CREDENTIAL_MISMATCH",
                    "403 / Permission denied（系统缓存记住了另一个账号的密码）",
                    "解释：之前用 HTTPS 登录的另一个账号密码还留在系统里，推代码时错拿了旧号。",
                    "推荐去「项目与保护锁」一键切到 SSH 专属通道，彻底摆脱 HTTPS 密码串号。"
            );
        }

        if (lower.contains("refusing to merge unrelated histories") || lower.contains("unrelated histories")) {
            return new TranslatedError(
                    "UNRELATED_HISTORIES",
                    "refusing to merge unrelated histories（本地与远端提交历史无关，已拒绝合并）",
                    "解释：本地仓库和远端仓库没有共同的起始提交（常见于两边各自独立初始化，或不小心关联到了另一个仓库），Git 为防止误合并已自动拦截。",
                    "先去网页确认没有关联错仓库；若确认是同一项目且需保留两边文件，再执行 git pull origin <分支名> --allow-unrelated-histories 合并后推送。"
            );
        }

        if (lower.contains("non-fast-forward") || (lower.contains("rejected") && lower.contains("fetch first"))) {
            return new TranslatedError(
                    "REMOTE_DIVERGED",
                    "[rejected] non-fast-forward / fetch first（远端已有新提交，已为你安全暂停）",
                    "解释：网页端或另一台设备刚改过代码，直接强推会把线上改动覆盖丢掉。",
                    "先在 IDE 点 Pull 拉取合并最新代码，确认无冲突后再重新推送。"
            );
        }

        if (lower.contains("forced update")) {
            return new TranslatedError(
                    "REMOTE_FORCED_UPDATE",
                    "(forced update)（远端分支历史已被强推改写）",
                    "解释：远端分支的历史记录被强制覆盖重写过，不再顺着你本地之前的提交线性延续。",
                    "先检查远端网页提交记录，确认未绑错仓库且无须保留的线上改动后再决定合并或同步方式。"
            );
        }

        if (lower.contains("host key verification failed")) {
            return new TranslatedError(
                    "KNOWN_HOSTS_MISMATCH",
                    "Host key verification failed（尚未信任该代码平台的服务器指纹）",
                    "解释：本机还不知道这台 Git 服务器的指纹是不是真的，所以为了安全自动拦了下来。",
                    "在「账号与钥匙」点「探测并信任服务器指纹」确认后写入 known_hosts 即可。"
            );
        }

        if (lower.contains("could not resolve host") || lower.contains("timed out") || lower.contains("connection refused")) {
            return new TranslatedError(
                    "NETWORK_UNREACHABLE",
                    "Could not resolve host / timed out（暂时连不上代码平台服务器）",
                    "解释：可能是当前断网、代理没开，或者目标平台服务器地址填错了。",
                    "检查网络连接或代理配置；如是自建 Gitea，确认域名和端口可正常访问。"
            );
        }

        if (lower.contains("does not support this repository's hash algorithm") || lower.contains("mismatched algorithms")) {
            return new TranslatedError(
                    "HASH_ALGORITHM_UNSUPPORTED",
                    "hash algorithm mismatch（本地仓库为 SHA-256，目标平台仅支持 SHA-1）",
                    "解释：当前本地 Git 仓库使用了 SHA-256 对象格式，但 Gitee、GitCode 等平台目前仅支持标准的 SHA-1 格式，因此服务端拒绝接收推送。",
                    "先运行 git rev-parse --show-object-format 确认格式；如需多平台同步，用 git init --object-format=sha1 配合 git fast-export/fast-import 转为 SHA-1，并执行 git config --global init.defaultObjectFormat sha1 防止后续再生成 SHA-256 仓库。"
            );
        }

        if (lower.contains("is an image repository")) {
            return new TranslatedError(
                    "REMOTE_IMAGE_REPOSITORY_READONLY",
                    "image repository（远端仓库为只读镜像导入仓，禁止直接推送）",
                    "解释：目标平台上的该仓库配置了「镜像/外部导入同步」，服务端默认锁定写权限，禁止从本地直接 git push。",
                    "打开该平台仓库的「设置 → 仓库镜像」关闭同步规则，或删除后重新新建一个「普通空白仓库」（不要勾选导入/镜像与初始化 README）。"
            );
        }

        return new TranslatedError(
                "GENERIC_GIT_ERROR",
                "Git / SSH Error（执行 Git 操作遇到异常）",
                raw.isEmpty() ? "未返回具体错误详情。" : "原始提示：" + raw,
                "可点击「立即测试连接」检查账号状态，或查看操作手册排查。"
        );
    }
}
