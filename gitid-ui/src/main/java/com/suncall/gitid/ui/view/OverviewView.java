package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.model.SnapshotRecord;
import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.MotionEffects;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Prototype Page 1: Workspace Overview with collapsible 3-step onboarding,
 * 4 KPI summary cards, pending action alerts, and recent snapshots.
 */
public final class OverviewView extends VBox {

    private final GitIdCoreService core;
    private final AsyncRunner async;
    private final BooleanSupplier reduceMotion;
    private final Supplier<UserPreferences> prefsSupplier;
    private final Consumer<UserPreferences> prefsUpdater;
    private final Consumer<String> navigateTo;
    private final Runnable openGuideModal;
    private final Runnable openCloneModal;

    private final VBox onboardingWrap = new VBox();
    private final Label kpiAccountsVal = new Label("0");
    private final Label kpiAccountsSub = new Label("点击去添加 Git 账号");
    private final Label kpiProjectsVal = new Label("0");
    private final Label kpiProjectsSub = new Label("已受本地隔离保护");
    private final Label kpiDistVal = new Label("0");
    private final Label kpiDistSub = new Label("1 主 N 从同步目标");
    private final Label kpiSnapVal = new Label("#0");
    private final Label kpiSnapSub = new Label("随时可一键撤销");

    private final VBox issuesBox = new VBox(10);
    private final VBox recentBox = new VBox(10);

    public OverviewView(
            GitIdCoreService core,
            AsyncRunner async,
            BooleanSupplier reduceMotion,
            Supplier<UserPreferences> prefsSupplier,
            Consumer<UserPreferences> prefsUpdater,
            Consumer<String> navigateTo,
            Runnable openGuideModal,
            Runnable openCloneModal) {
        this.core = core;
        this.async = async;
        this.reduceMotion = reduceMotion;
        this.prefsSupplier = prefsSupplier;
        this.prefsUpdater = prefsUpdater;
        this.navigateTo = navigateTo;
        this.openGuideModal = openGuideModal;
        this.openCloneModal = openCloneModal;

        VBox content = new VBox(18);
        content.setPadding(new Insets(2));
        content.getChildren().addAll(
                buildHeader(),
                buildOnboardingCard(),
                buildKpiGrid(),
                buildBottomGrid()
        );

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().add(scroll);

        refresh();
    }

    public void refresh() {
        syncOnboardingVisibility();
        async.run("正在更新总览状态...", () -> {
            List<AccountRecord> accounts = core.accounts().listAll();
            List<BindingRecord> bindings = core.bindings().listBindings();
            List<SnapshotRecord> snapshots = core.listSnapshots();
            int targetCount = 0;
            for (BindingRecord b : bindings) {
                targetCount += core.distribution().listTargets(b.id()).size();
            }
            return new OverviewData(accounts, bindings, targetCount, snapshots);
        }, this::renderData);
    }

    public void syncOnboardingVisibility() {
        syncOnboardingVisibility(false);
    }

    private void syncOnboardingVisibility(boolean animate) {
        boolean show = !prefsSupplier.get().onboardingDismissed();
        if (animate) {
            MotionEffects.setAnimatedVisibility(onboardingWrap, show, reduceMotion);
        } else {
            onboardingWrap.setVisible(show);
            onboardingWrap.setManaged(show);
            onboardingWrap.setOpacity(1.0);
            onboardingWrap.setTranslateY(0);
        }
    }

    private HBox buildHeader() {
        Label title = new Label("工作台总览");
        title.getStyleClass().add("page-title");
        Label sub = new Label("只管选好「哪个文件夹用哪个号」，平时继续在 IDEA / VS Code 写代码就行");
        sub.getStyleClass().add("muted-text");
        VBox left = new VBox(3, title, sub);

        Button guideBtn = new Button("? 看小白教程");
        guideBtn.getStyleClass().add("btn-card");
        guideBtn.setOnAction(e -> openGuideModal.run());
        MotionEffects.attachButtonPress(guideBtn, reduceMotion);

        Button cloneBtn = new Button("+ 用身份拉取代码");
        cloneBtn.getStyleClass().add("btn-accent");
        cloneBtn.setOnAction(e -> openCloneModal.run());
        MotionEffects.attachButtonPress(cloneBtn, reduceMotion);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox row = new HBox(10, left, spacer, guideBtn, cloneBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private VBox buildOnboardingCard() {
        Label badge = new Label("新手引导");
        badge.getStyleClass().add("badge-accent");
        Label title = new Label("第一次用？只需做这 3 步（约 3 分钟）");
        title.getStyleClass().add("section-title");
        Button dismissBtn = new Button("收起引导");
        dismissBtn.getStyleClass().add("btn-sub");
        dismissBtn.setOnAction(e -> {
            try {
                UserPreferences next = core.updatePreferences(prefsSupplier.get().withOnboardingDismissed(true));
                prefsUpdater.accept(next);
                syncOnboardingVisibility(true);
                async.toast("已收起引导卡片，可在系统设置中随时恢复显示");
            } catch (IOException ignored) {
            }
        });
        MotionEffects.attachButtonPress(dismissBtn, reduceMotion);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(8, badge, title, spacer, dismissBtn);
        top.setAlignment(Pos.CENTER_LEFT);

        GridPane steps = new GridPane();
        steps.setHgap(12);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(33.33);
            steps.getColumnConstraints().add(cc);
        }
        steps.add(stepTile("1", "1. 建一个 Git 账号", "填名字、邮箱和平台（GitHub / Gitee / GitCode）",
                () -> navigateTo.accept("accounts")), 0, 0);
        steps.add(stepTile("2", "2. 生成钥匙贴到平台", "点复制公钥贴进平台设置，测试连接亮绿灯",
                () -> navigateTo.accept("accounts")), 1, 0);
        steps.add(stepTile("3", "3. 绑定项目或拉取代码", "选好文件夹归哪个号管，保护锁自动生效",
                openCloneModal), 2, 0);

        VBox card = new VBox(12, top, steps);
        card.getStyleClass().add("g-card-accent");
        card.setPadding(new Insets(16));
        onboardingWrap.getChildren().setAll(card);
        return onboardingWrap;
    }

    private VBox stepTile(String num, String title, String desc, Runnable onClick) {
        Label circle = new Label(num);
        circle.getStyleClass().add("badge-soft");
        Label t = new Label(title);
        t.getStyleClass().add("card-title");
        Label d = new Label(desc);
        d.getStyleClass().add("muted-text");
        d.setWrapText(true);
        VBox textCol = new VBox(3, t, d);
        HBox row = new HBox(10, circle, textCol);
        row.setAlignment(Pos.TOP_LEFT);

        VBox box = new VBox(row);
        box.getStyleClass().add("g-subcard");
        box.setPadding(new Insets(12));
        box.setCursor(javafx.scene.Cursor.HAND);
        box.setOnMouseClicked(e -> onClick.run());
        MotionEffects.attachCardHover(box, reduceMotion);
        return box;
    }

    private GridPane buildKpiGrid() {
        GridPane grid = new GridPane();
        grid.setHgap(14);
        for (int i = 0; i < 4; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(25);
            grid.getColumnConstraints().add(cc);
        }
        grid.add(kpiCard("已保存的 Git 账号", kpiAccountsVal, "正常隔离", kpiAccountsSub, "accounts"), 0, 0);
        grid.add(kpiCard("已保护的项目文件夹", kpiProjectsVal, "本地锁定", kpiProjectsSub, "bindings"), 1, 0);
        grid.add(kpiCard("多平台分发目标", kpiDistVal, "一键同步", kpiDistSub, "sync"), 2, 0);
        grid.add(kpiCard("后悔药 · 配置快照", kpiSnapVal, "可回滚", kpiSnapSub, "audit"), 3, 0);
        return grid;
    }

    private VBox kpiCard(String caption, Label valueLabel, String tagText, Label subLabel, String route) {
        Label cap = new Label(caption);
        cap.getStyleClass().add("muted-text");
        valueLabel.getStyleClass().add("stat-number");
        Label tag = new Label(tagText);
        tag.getStyleClass().add("badge-ok");
        HBox valRow = new HBox(8, valueLabel, tag);
        valRow.setAlignment(Pos.BASELINE_LEFT);
        subLabel.getStyleClass().add("muted-text");

        VBox card = new VBox(6, cap, valRow, subLabel);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        card.setCursor(javafx.scene.Cursor.HAND);
        card.setOnMouseClicked(e -> navigateTo.accept(route));
        MotionEffects.attachCardHover(card, reduceMotion);
        return card;
    }

    private GridPane buildBottomGrid() {
        GridPane grid = new GridPane();
        grid.setHgap(14);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setPercentWidth(58);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setPercentWidth(42);
        grid.getColumnConstraints().addAll(c1, c2);

        Label leftTitle = new Label("需要你点一下处理的问题");
        leftTitle.getStyleClass().add("section-title");
        Label leftHint = new Label("修复前都会先清楚解释改动位置与原因");
        leftHint.getStyleClass().add("muted-text");
        Region ls = new Region();
        HBox.setHgrow(ls, Priority.ALWAYS);
        HBox leftTop = new HBox(8, leftTitle, ls, leftHint);
        leftTop.setAlignment(Pos.CENTER_LEFT);

        VBox leftCard = new VBox(12, leftTop, issuesBox);
        leftCard.getStyleClass().add("g-card");
        leftCard.setPadding(new Insets(16));

        Label rightTitle = new Label("最近保护与快照记录");
        rightTitle.getStyleClass().add("section-title");
        Button allBtn = new Button("查看全部");
        allBtn.getStyleClass().add("btn-sub");
        allBtn.setOnAction(e -> navigateTo.accept("audit"));
        MotionEffects.attachButtonPress(allBtn, reduceMotion);
        Region rs = new Region();
        HBox.setHgrow(rs, Priority.ALWAYS);
        HBox rightTop = new HBox(8, rightTitle, rs, allBtn);
        rightTop.setAlignment(Pos.CENTER_LEFT);

        VBox rightCard = new VBox(12, rightTop, recentBox);
        rightCard.getStyleClass().add("g-card");
        rightCard.setPadding(new Insets(16));

        grid.add(leftCard, 0, 0);
        grid.add(rightCard, 1, 0);
        return grid;
    }

    private void renderData(OverviewData data) {
        long enabledCount = data.accounts().stream().filter(AccountRecord::enabled).count();
        kpiAccountsVal.setText(String.valueOf(data.accounts().size()));
        kpiAccountsSub.setText(data.accounts().isEmpty() ? "请先添加公司号或开源号" : enabledCount + " 个账号已启用隔离");

        kpiProjectsVal.setText(String.valueOf(data.bindings().size()));
        kpiProjectsSub.setText(data.bindings().isEmpty() ? "绑定后自动防错推" : "全部已配置本地署名");

        kpiDistVal.setText(String.valueOf(data.targetCount()));
        kpiDistSub.setText(data.targetCount() == 0 ? "前往配置 1 主多从分发" : "支持无损切主与镜像备份");

        kpiSnapVal.setText("#" + data.snapshots().size());
        kpiSnapSub.setText(data.snapshots().isEmpty() ? "每次修改配置自动存快照" : "最新快照随时可回滚");

        issuesBox.getChildren().clear();
        if (data.accounts().isEmpty()) {
            issuesBox.getChildren().add(actionRow("新手起步", "badge-soft",
                    "尚未创建任何 Git 身份账号", "点右侧添加你的第一个 GitHub / Gitee / GitCode 账号",
                    "去建账号", () -> navigateTo.accept("accounts")));
        } else {
            for (AccountRecord a : data.accounts()) {
                if (a.authType() == AuthType.SSH && (a.publicKeyPath() == null || a.publicKeyPath().isBlank())) {
                    issuesBox.getChildren().add(actionRow("缺钥匙", "badge-warn",
                            a.label() + " 尚未绑定 SSH 公钥", "点击前往抽屉一键生成 ed25519 专用密钥并隔离",
                            "去生成", () -> navigateTo.accept("accounts")));
                }
            }
            for (BindingRecord b : data.bindings()) {
                if (!core.hooks().isGuardInstalled(Path.of(b.targetPath()))) {
                    issuesBox.getChildren().add(actionRow("未上锁", "badge-danger",
                            Path.of(b.targetPath()).getFileName() + " 缺少防推错保护锁",
                            "安装后推错账号时直接拦截并给出修复指引",
                            "一键上锁", () -> navigateTo.accept("bindings")));
                }
            }
        }
        if (issuesBox.getChildren().isEmpty()) {
            issuesBox.getChildren().add(actionRow("一切正常", "badge-ok",
                    "当前所有账号与已绑定仓库均处于隔离保护状态",
                    "你可以在「多平台分发」一键推送多个开源平台或处理 PR 收件箱",
                    "去分发", () -> navigateTo.accept("sync")));
        }

        recentBox.getChildren().clear();
        if (data.snapshots().isEmpty()) {
            Label empty = new Label("暂无配置改动快照，执行 SSH 写入、绑定加锁或分发切换时会自动保存。");
            empty.getStyleClass().add("muted-text");
            empty.setWrapText(true);
            recentBox.getChildren().add(empty);
        } else {
            for (SnapshotRecord s : data.snapshots().stream().limit(4).toList()) {
                Label title = new Label("💾 " + s.reason());
                title.getStyleClass().add("body-text");
                String fileSummary = s.files().isEmpty()
                        ? s.id()
                        : Path.of(s.files().get(0).targetPath()).getFileName()
                                + (s.files().size() > 1 ? " 等 " + s.files().size() + " 个文件" : "");
                Label sub = new Label(s.createdAt() + " · " + fileSummary);
                sub.getStyleClass().add("muted-text");
                VBox item = new VBox(2, title, sub);
                item.getStyleClass().add("g-subcard");
                item.setPadding(new Insets(10, 12, 10, 12));
                recentBox.getChildren().add(item);
            }
        }
        MotionEffects.playStaggeredEnter(issuesBox.getChildren(), reduceMotion);
        MotionEffects.playStaggeredEnter(recentBox.getChildren(), reduceMotion);
    }

    private HBox actionRow(
            String badgeText,
            String badgeStyle,
            String titleText,
            String descText,
            String btnText,
            Runnable onClick) {
        Label badge = new Label(badgeText);
        badge.getStyleClass().add(badgeStyle);
        Label t = new Label(titleText);
        t.getStyleClass().add("card-title");
        HBox titleRow = new HBox(8, badge, t);
        titleRow.setAlignment(Pos.CENTER_LEFT);

        Label d = new Label(descText);
        d.getStyleClass().add("muted-text");
        d.setWrapText(true);

        VBox left = new VBox(4, titleRow, d);
        HBox.setHgrow(left, Priority.ALWAYS);

        Button btn = new Button(btnText);
        btn.getStyleClass().add("btn-soft");
        btn.setOnAction(e -> onClick.run());
        MotionEffects.attachButtonPress(btn, reduceMotion);

        HBox row = new HBox(12, left, btn);
        row.getStyleClass().add("g-subcard");
        row.setPadding(new Insets(12));
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private record OverviewData(
            List<AccountRecord> accounts,
            List<BindingRecord> bindings,
            int targetCount,
            List<SnapshotRecord> snapshots) {
    }
}
