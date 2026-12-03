package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.distribution.DistributionService;
import com.suncall.gitid.core.distribution.GovernanceDiffAdvisor;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.ui.component.AppFonts;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.FloatingField;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * Tab 1 of Prototype Page 4: 1-Primary-N-Targets distribution console with add-target modal,
 * 4:8 primary/secondary layout, lossless promotion, mirror dry-run confirm modal, and governance diff checklist.
 */
public final class DistributionView extends VBox {

    private final GitIdCoreService core;
    private final AsyncRunner async;
    private final OverlayHost overlay;
    private final BooleanSupplier reduceMotion;
    private final Runnable onDataChanged;

    private final ComboBox<BindingRecord> projectCombo = new ComboBox<>();
    private final Label targetHintLabel = new Label("尚未选择项目");
    private final Button pushAllBtn = new Button("一键推送到全部平台");
    private final VBox hashFormatWarningBanner = buildHashFormatWarningBanner();
    private final VBox primaryCardSlot = new VBox();
    private final VBox secondaryListSlot = new VBox(10);
    private final VBox resultPanel = new VBox(10);

    private List<AccountRecord> cachedAccounts = List.of();

    public DistributionView(
            GitIdCoreService core,
            AsyncRunner async,
            OverlayHost overlay,
            BooleanSupplier reduceMotion,
            Runnable onDataChanged) {
        super(14);
        this.core = core;
        this.async = async;
        this.overlay = overlay;
        this.reduceMotion = reduceMotion;
        this.onDataChanged = onDataChanged;

        configureProjectCombo();
        getChildren().add(buildConsoleCard());
        refresh();
    }

    public void refresh() {
        async.run("正在加载分发配置...", () -> new DistInit(
                core.bindings().listBindings(),
                core.accounts().listAll()
        ), init -> {
            this.cachedAccounts = init.accounts();
            BindingRecord prev = projectCombo.getValue();
            projectCombo.getItems().setAll(init.bindings());
            if (!init.bindings().isEmpty()) {
                if (prev != null) {
                    projectCombo.setValue(init.bindings().stream()
                            .filter(b -> b.id().equals(prev.id()))
                            .findFirst().orElse(init.bindings().get(0)));
                } else {
                    projectCombo.setValue(init.bindings().get(0));
                }
            }
            loadTargets();
        });
    }

    private void configureProjectCombo() {
        projectCombo.setPrefWidth(290);
        projectCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(BindingRecord b) {
                return b == null ? "暂无已绑定项目，请先绑定" : Path.of(b.targetPath()).getFileName() + " (" + b.targetPath() + ")";
            }

            @Override
            public BindingRecord fromString(String s) {
                return null;
            }
        });
        projectCombo.setOnAction(e -> loadTargets());
        MotionEffects.enhanceComboBox(projectCombo, reduceMotion, "暂无已绑定项目，请先绑定");
    }

    private VBox buildConsoleCard() {
        Button addTargetBtn = new Button("+ 添加分发平台");
        addTargetBtn.getStyleClass().add("btn-sub");
        addTargetBtn.setOnAction(e -> openAddTargetModal());
        MotionEffects.attachButtonPress(addTargetBtn, reduceMotion);

        pushAllBtn.getStyleClass().add("btn-accent");
        pushAllBtn.setOnAction(e -> handlePushAll(false));
        MotionEffects.attachButtonPress(pushAllBtn, reduceMotion);

        targetHintLabel.getStyleClass().add("muted-text");
        HBox leftBar = new HBox(12, new Label("切换分发项目:"), projectCombo, targetHintLabel);
        leftBar.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(leftBar, Priority.ALWAYS);

        HBox topBar = new HBox(10, leftBar, addTargetBtn, pushAllBtn);
        topBar.setAlignment(Pos.CENTER_LEFT);

        GridPane split = new GridPane();
        split.setHgap(12);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setPercentWidth(35);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setPercentWidth(65);
        split.getColumnConstraints().addAll(c1, c2);
        split.add(primaryCardSlot, 0, 0);
        split.add(secondaryListSlot, 1, 0);

        resultPanel.setVisible(false);
        resultPanel.setManaged(false);

        VBox card = new VBox(14, topBar, hashFormatWarningBanner, split, resultPanel);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        return card;
    }

    private void loadTargets() {
        BindingRecord b = projectCombo.getValue();
        if (b == null) {
            targetHintLabel.setText("请先在「项目与保护锁」绑定仓库");
            updateHashFormatBanner("sha1");
            primaryCardSlot.getChildren().setAll(emptyCard("暂无主维护平台"));
            secondaryListSlot.getChildren().setAll(emptyCard("绑定项目后可添加 Gitee / GitCode / GitLab 等多平台分发目标"));
            return;
        }
        async.run("正在加载项目分发目标...", () -> {
            List<DistributionTargetRecord> targets = core.distribution().listTargets(b.id());
            String objectFormat = "sha1";
            try {
                objectFormat = core.gitCli().getObjectFormat(Path.of(b.targetPath())).orElse("sha1");
            } catch (Exception ignored) {
                objectFormat = "sha1";
            }
            return new TargetsLoadResult(targets, objectFormat);
        }, loaded -> {
            updateHashFormatBanner(loaded.objectFormat());
            renderTargets(b, loaded.targets());
        });
    }

    private static VBox buildHashFormatWarningBanner() {
        Label badge = new Label("SHA-256 兼容提醒");
        badge.getStyleClass().add("badge-warn");
        Label title = new Label("检测到当前本地仓库采用 SHA-256 格式（Gitee / GitCode 暂不支持）");
        title.getStyleClass().add("card-title");
        title.setWrapText(true);
        HBox head = new HBox(8, badge, title);
        head.setAlignment(Pos.CENTER_LEFT);

        Label detail = new Label(
                "Gitee、GitCode 等平台目前仅支持标准 SHA-1 Git 仓库，推送至这些平台时将被拒绝。"
                        + "建议先用 git init --object-format=sha1 配合 git fast-export / fast-import 转为 SHA-1，"
                        + "并执行 git config --global init.defaultObjectFormat sha1 固定后续新建仓库的默认格式。");
        detail.getStyleClass().add("muted-text");
        detail.setWrapText(true);

        VBox banner = new VBox(6, head, detail);
        banner.getStyleClass().add("g-subcard-accent");
        banner.setPadding(new Insets(10, 14, 10, 14));
        banner.setVisible(false);
        banner.setManaged(false);
        return banner;
    }

    private void updateHashFormatBanner(String objectFormat) {
        boolean isSha256 = "sha256".equalsIgnoreCase(objectFormat);
        hashFormatWarningBanner.setVisible(isSha256);
        hashFormatWarningBanner.setManaged(isSha256);
    }

    private void renderTargets(BindingRecord binding, List<DistributionTargetRecord> targets) {
        Map<String, AccountRecord> accMap = cachedAccounts.stream()
                .collect(Collectors.toMap(AccountRecord::id, a -> a, (a, b) -> a));

        DistributionTargetRecord primary = targets.stream()
                .filter(t -> t.role() == DistributionTargetRecord.Role.PRIMARY)
                .findFirst().orElse(null);
        List<DistributionTargetRecord> secondaries = targets.stream()
                .filter(t -> t.role() != DistributionTargetRecord.Role.PRIMARY)
                .toList();

        targetHintLabel.setText(primary == null
                ? "点击「+ 添加分发平台」设定主维护平台"
                : "已配置 1 个主维护平台 + " + secondaries.size() + " 个分发平台（支持切主与动态增删）");
        pushAllBtn.setText("一键推送到全部 " + targets.size() + " 个平台");

        primaryCardSlot.getChildren().clear();
        if (primary == null) {
            primaryCardSlot.getChildren().add(emptyCard("尚未设置主维护平台\n点击右上角「+ 添加分发平台」选择「主维护平台」"));
        } else {
            AccountRecord pAcc = accMap.get(primary.accountId());
            String pLabel = pAcc != null ? pAcc.platform().displayName() + " · " + pAcc.label() : primary.accountId();
            Label badge = new Label("主维护平台");
            badge.getStyleClass().add("badge-accent");
            Label title = new Label(primary.remoteName() + " · " + pLabel);
            title.getStyleClass().add("card-title");
            title.setWrapText(true);
            Label url = new Label(primary.remoteUrl());
            url.getStyleClass().add("muted-text");
            if (AppFonts.isAsciiOnly(primary.remoteUrl())) {
                url.getStyleClass().add("mono-text");
            }
            url.setWrapText(true);
            Label hint = new Label("日常开发主源，合并 PR 后从此推全平台。在右侧点击任意从平台可无损设为主平台。");
            hint.getStyleClass().add("muted-text");
            hint.setWrapText(true);

            VBox card = new VBox(8, badge, title, url, hint);
            card.getStyleClass().add("g-subcard-accent");
            card.setPadding(new Insets(14));
            primaryCardSlot.getChildren().add(card);
        }
        MotionEffects.playContentRefresh(primaryCardSlot, reduceMotion);

        secondaryListSlot.getChildren().clear();
        if (secondaries.isEmpty()) {
            VBox emptySec = emptyCard("暂无从平台。支持添加 Gitee / GitCode / GitLab / Gitea，分别设置镜像备份或独立维护模式。");
            secondaryListSlot.getChildren().add(emptySec);
            MotionEffects.playContentRefresh(emptySec, reduceMotion);
            return;
        }
        for (DistributionTargetRecord t : secondaries) {
            AccountRecord acc = accMap.get(t.accountId());
            String name = acc != null ? acc.platform().displayName() + " · " + acc.label() : t.accountId();

            Label title = new Label(t.remoteName() + " · " + name);
            title.getStyleClass().add("card-title");
            Label badge = new Label(t.role() == DistributionTargetRecord.Role.MIRROR ? "镜像备份 (只读)" : "独立维护");
            badge.getStyleClass().add(t.role() == DistributionTargetRecord.Role.MIRROR ? "badge-soft" : "badge-muted");
            HBox top = new HBox(8, title, badge);
            top.setAlignment(Pos.CENTER_LEFT);

            Label url = new Label(t.remoteUrl());
            url.getStyleClass().add("muted-text");
            if (AppFonts.isAsciiOnly(t.remoteUrl())) {
                url.getStyleClass().add("mono-text");
            }
            url.setWrapText(true);

            Button promoteBtn = new Button("设为主平台");
            promoteBtn.getStyleClass().add("btn-soft");
            MotionEffects.attachButtonPress(promoteBtn, reduceMotion);
            promoteBtn.setOnAction(e -> async.run("正在无损切换主平台...", () ->
                    core.distribution().promoteToPrimary(binding.id(), t.id(), DistributionTargetRecord.Role.INDEPENDENT),
                    res -> {
                        loadTargets();
                        onDataChanged.run();
                        async.toast("已将「" + name + "」无损设为 origin 主平台");
                    }));

            DistributionTargetRecord.Role toggled = t.role() == DistributionTargetRecord.Role.MIRROR
                    ? DistributionTargetRecord.Role.INDEPENDENT
                    : DistributionTargetRecord.Role.MIRROR;
            Button modeBtn = new Button("切为" + (toggled == DistributionTargetRecord.Role.MIRROR ? "镜像" : "独立"));
            modeBtn.getStyleClass().add("btn-card");
            MotionEffects.attachButtonPress(modeBtn, reduceMotion);
            modeBtn.setOnAction(e -> async.run("正在切换分发模式...", () ->
                    core.distribution().updateTargetRole(binding.id(), t.id(), toggled),
                    res -> loadTargets()));

            Button removeBtn = new Button("移除");
            removeBtn.getStyleClass().add("btn-danger");
            MotionEffects.attachButtonPress(removeBtn, reduceMotion);
            removeBtn.setOnAction(e -> async.run("正在移除目标...", () -> {
                core.distribution().removeTarget(binding.id(), t.id(), true);
                return true;
            }, r -> loadTargets()));

            HBox btns = new HBox(8, promoteBtn, modeBtn);
            if (t.role() == DistributionTargetRecord.Role.MIRROR) {
                Button dryRunBtn = new Button("预演 dry-run");
                dryRunBtn.getStyleClass().add("btn-card");
                MotionEffects.attachButtonPress(dryRunBtn, reduceMotion);
                dryRunBtn.setOnAction(e -> async.run("正在执行镜像安全预演...", () ->
                        core.distribution().previewMirrorPush(binding.id(), t.id()),
                        p -> overlay.showInfo("镜像预演结果 · " + t.remoteName(),
                                p.summary()
                                        + (p.extraRemoteRefs().isEmpty() ? "" : "\n多出提交：" + p.extraRemoteRefs())
                                        + (p.refsToDelete().isEmpty() ? "" : "\n将删除 refs：" + p.refsToDelete()))));
                btns.getChildren().add(dryRunBtn);
            }
            btns.getChildren().add(removeBtn);

            VBox card = new VBox(8, top, url, btns);
            card.getStyleClass().add("g-subcard");
            card.setPadding(new Insets(12));
            secondaryListSlot.getChildren().add(card);
        }
        MotionEffects.playStaggeredEnter(secondaryListSlot.getChildren(), reduceMotion);
    }

    private void openAddTargetModal() {
        BindingRecord b = projectCombo.getValue();
        if (b == null) {
            async.toast("请先绑定项目后再添加分发目标");
            return;
        }
        ComboBox<AccountRecord> accBox = new ComboBox<>();
        accBox.getItems().setAll(cachedAccounts);
        if (!cachedAccounts.isEmpty()) {
            accBox.setValue(cachedAccounts.get(0));
        }
        accBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(AccountRecord a) {
                return a == null ? "暂无可用账号，请先添加" : "[" + a.platform().displayName() + "] " + a.label() + " (@" + a.username() + ")";
            }

            @Override
            public AccountRecord fromString(String s) {
                return null;
            }
        });
        MotionEffects.enhanceComboBox(accBox, reduceMotion, "暂无可用账号，请先添加");

        FloatingField remoteField = new FloatingField("Remote 名称（如 origin / gitee / gitcode）", false);
        FloatingField urlField = new FloatingField("目标仓库 SSH 或 HTTPS 地址", false);
        remoteField.setReduceMotion(reduceMotion.getAsBoolean());
        urlField.setReduceMotion(reduceMotion.getAsBoolean());

        ComboBox<DistributionTargetRecord.Role> roleBox = new ComboBox<>();
        roleBox.getItems().setAll(
                DistributionTargetRecord.Role.PRIMARY,
                DistributionTargetRecord.Role.INDEPENDENT,
                DistributionTargetRecord.Role.MIRROR);
        roleBox.setValue(DistributionTargetRecord.Role.MIRROR);
        roleBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(DistributionTargetRecord.Role r) {
                if (r == null) {
                    return "";
                }
                return switch (r) {
                    case PRIMARY -> "主维护平台";
                    case INDEPENDENT -> "独立维护";
                    case MIRROR -> "镜像备份（只读）";
                };
            }

            @Override
            public DistributionTargetRecord.Role fromString(String s) {
                return null;
            }
        });
        MotionEffects.enhanceComboBox(roleBox, reduceMotion);

        Label autoMatchHint = new Label("提示：粘贴 GitHub / Gitee / GitCode 仓库地址后，将自动匹配对应平台账号。");
        autoMatchHint.getStyleClass().add("muted-text");
        autoMatchHint.setWrapText(true);

        urlField.inputControl().textProperty().addListener((obs, oldVal, newVal) -> {
            Optional<PlatformType> detected = DistributionService.detectPlatformFromUrl(newVal);
            if (detected.isEmpty()) {
                return;
            }
            PlatformType plat = detected.get();
            AccountRecord cur = accBox.getValue();
            if (cur == null || cur.platform() != plat) {
                cachedAccounts.stream()
                        .filter(a -> a.platform() == plat)
                        .sorted((a1, a2) -> Boolean.compare(a2.enabled(), a1.enabled()))
                        .findFirst()
                        .ifPresent(accBox::setValue);
            }
            if (remoteField.getText().isBlank()) {
                remoteField.setText(plat.displayName());
            }
        });

        VBox body = new VBox(12,
                urlField,
                new HBox(10, new Label("目标账号:"), accBox),
                remoteField,
                new HBox(10, new Label("分发模式:"), roleBox),
                autoMatchHint);

        Button cancelBtn = new Button("取消");
        cancelBtn.getStyleClass().add("btn-card");
        cancelBtn.setOnAction(e -> overlay.closeModal());
        MotionEffects.attachButtonPress(cancelBtn, reduceMotion);

        Button addBtn = new Button("加入分发清单");
        addBtn.getStyleClass().add("btn-accent");
        MotionEffects.attachButtonPress(addBtn, reduceMotion);
        addBtn.setOnAction(e -> {
            AccountRecord acc = accBox.getValue();
            if (acc == null || remoteField.getText().isBlank() || urlField.getText().isBlank()) {
                async.toast("请填写 Remote 名称与仓库地址");
                return;
            }
            Optional<PlatformType> detected = DistributionService.detectPlatformFromUrl(urlField.getText());
            if (detected.isPresent() && detected.get() != acc.platform()) {
                async.toast("⚠️ 仓库地址属于 " + detected.get().displayName() + "，请切换到对应的平台账号");
                return;
            }
            overlay.closeModal();
            async.run("正在加入分发清单...", () -> core.distribution().addTarget(
                    b.id(), acc.id(), remoteField.getText(), urlField.getText(), roleBox.getValue(), true),
                    added -> {
                        loadTargets();
                        async.toast("✅ 已加入分发目标：" + added.remoteName());
                    });
        });

        HBox footer = new HBox(10, cancelBtn, addBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);
        overlay.openModal("添加分发平台目标", body, footer, 520);
    }

    private void handlePushAll(boolean confirmMirrorDeletes) {
        BindingRecord b = projectCombo.getValue();
        if (b == null) {
            return;
        }
        async.run("正在按 1 主 N 从清单安全推送...", () ->
                core.distribution().pushAllTargets(b.id(), null, confirmMirrorDeletes),
                batch -> {
                    renderResult(batch);
                    boolean needsConfirm = batch.targetReports().stream()
                            .anyMatch(r -> r.outcome() == DistributionService.PushOutcome.BLOCKED_DELETE_CONFIRM_REQUIRED);
                    if (needsConfirm && !confirmMirrorDeletes) {
                        List<String> refs = batch.targetReports().stream()
                                .filter(r -> r.outcome() == DistributionService.PushOutcome.BLOCKED_DELETE_CONFIRM_REQUIRED)
                                .flatMap(r -> r.deletedRefs().stream())
                                .toList();
                        overlay.showConfirm(
                                "镜像删除二次确认（防误删）",
                                "检测到镜像目标将删除以下本地已移除的分支/标签：",
                                String.join("\n", refs),
                                "确认删除并继续镜像",
                                true,
                                () -> handlePushAll(true)
                        );
                    } else {
                        async.toast("分发执行完成（分支：" + batch.branch() + "）");
                    }
                });
    }

    private void renderResult(DistributionService.DistributionBatchResult batch) {
        resultPanel.getChildren().clear();

        VBox box = new VBox(8);
        box.getStyleClass().add("g-subcard");
        box.setPadding(new Insets(14));

        Label head = new Label("本次分发报告（分支：" + batch.branch() + "）");
        head.getStyleClass().add("card-title");
        box.getChildren().add(head);

        for (DistributionService.TargetPushReport r : batch.targetReports()) {
            Label line = new Label("[" + r.outcome() + "] " + r.remoteName()
                    + " (" + r.platform().displayName() + ") → " + r.message());
            line.getStyleClass().add("body-text");
            line.setWrapText(true);
            box.getChildren().add(line);
            if (!r.suggestedCommands().isEmpty()) {
                Label cmd = new Label("修复命令：" + String.join("  |  ", r.suggestedCommands()));
                cmd.getStyleClass().add("muted-text");
                cmd.setWrapText(true);
                box.getChildren().add(cmd);
            }
        }

        if (!batch.governanceReminders().isEmpty()) {
            Label govHead = new Label("同步后平台治理差异待手动核对清单：");
            govHead.getStyleClass().add("card-title");
            box.getChildren().add(govHead);
            for (GovernanceDiffAdvisor.GovernanceReminder g : batch.governanceReminders()) {
                Label item = new Label("• [" + g.targetPlatform().displayName() + " / " + g.remoteName() + "] "
                        + String.join("；", g.checklist()));
                item.getStyleClass().add("muted-text");
                item.setWrapText(true);
                box.getChildren().add(item);
            }
        }
        resultPanel.getChildren().add(box);
        MotionEffects.setAnimatedVisibility(resultPanel, true, reduceMotion);
        MotionEffects.playContentRefresh(box, reduceMotion);
    }

    private static VBox emptyCard(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted-text");
        l.setWrapText(true);
        VBox v = new VBox(l);
        v.getStyleClass().add("g-subcard");
        v.setPadding(new Insets(14));
        return v;
    }

    private record DistInit(List<BindingRecord> bindings, List<AccountRecord> accounts) {
    }

    private record TargetsLoadResult(List<DistributionTargetRecord> targets, String objectFormat) {
    }
}
