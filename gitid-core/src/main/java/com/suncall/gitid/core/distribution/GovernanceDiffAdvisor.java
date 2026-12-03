package com.suncall.gitid.core.distribution;

import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;

import java.util.ArrayList;
import java.util.List;

/**
 * Generates platform governance difference checklists after multi-platform distribution (P1-07).
 */
public final class GovernanceDiffAdvisor {

    public record GovernanceReminder(
            PlatformType targetPlatform,
            String remoteName,
            DistributionTargetRecord.Role role,
            List<String> checklist
    ) {
    }

    public List<GovernanceReminder> advise(
            PlatformType primaryPlatform,
            List<DistributionTargetRecord> targets,
            MapPlatformLookup platformLookup) {
        List<GovernanceReminder> reminders = new ArrayList<>();
        for (DistributionTargetRecord target : targets) {
            if (target.role() == DistributionTargetRecord.Role.PRIMARY) {
                continue;
            }
            PlatformType targetPlatform = platformLookup.platformOf(target.accountId());
            List<String> items = new ArrayList<>();
            if (target.role() == DistributionTargetRecord.Role.MIRROR) {
                items.add("镜像只读约束：请勿直接在 " + targetPlatform.displayName() + " 网页点击 Merge，所有合并请在 GitID 收件箱拉回本地处理。");
            }
            items.add("分支保护规则：请在 " + targetPlatform.displayName() + " 仓库设置中单独核对默认分支保护与强推限制。");
            items.add("密钥与环境变量：CI/Actions/Webhook 所需 Secrets 不会随 Git 推送同步，请在 " + targetPlatform.displayName() + " 单独配置。");

            if (primaryPlatform != targetPlatform) {
                items.add("CI 工作流差异：主平台（" + primaryPlatform.displayName() + "）的 CI 文件可能不被 "
                        + targetPlatform.displayName() + " 原生识别，按需补充对应流水线配置。");
                items.add("PR/Issue 模板与 CODEOWNERS：不同平台对模板目录（如 .github / .gitee / .gitlab）路径要求不同，请核对生效情况。");
            }
            if (targetPlatform == PlatformType.GITCODE) {
                items.add("GitCode 说明：Git/SSH 代码分发稳定可用；若开放 API 波动，Release 与设置请在 GitCode 网页核对。");
            }
            reminders.add(new GovernanceReminder(targetPlatform, target.remoteName(), target.role(), items));
        }
        return reminders;
    }

    @FunctionalInterface
    public interface MapPlatformLookup {
        PlatformType platformOf(String accountId);
    }
}
