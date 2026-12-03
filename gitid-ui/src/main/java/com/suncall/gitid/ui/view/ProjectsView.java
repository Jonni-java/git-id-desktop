package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.binding.BindingService;
import com.suncall.gitid.core.git.LocalRepoInspector;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.ui.component.AppFonts;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.FloatingField;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import com.suncall.gitid.ui.component.ToggleSwitch;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.util.StringConverter;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * Prototype Page 3: Bound repository directory table + Bind/Clone Modals + SlideDrawer details.
 */
public final class ProjectsView extends VBox {

    private final GitIdCoreService core;
    private final AsyncRunner async;
    private final OverlayHost overlay;
    private final BooleanSupplier reduceMotion;
    private final Runnable onDataChanged;

    private final VBox rowsBox = new VBox();
    private List<AccountRecord> cachedAccounts = List.of();
    private List<ProjectRowData> cachedRows = List.of();

    public ProjectsView(
            GitIdCoreService core,
            AsyncRunner async,
            OverlayHost overlay,
            BooleanSupplier reduceMotion,
            Runnable onDataChanged) {
        this.core = core;
        this.async = async;
        this.overlay = overlay;
        this.reduceMotion = reduceMotion;
        this.onDataChanged = onDataChanged;

        VBox tableCard = new VBox(buildTableHeader(), rowsBox);
        tableCard.getStyleClass().add("g-card");

        VBox content = new VBox(16, buildHeader(), tableCard);
        content.setPadding(new Insets(2));

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().add(scroll);

        refresh();
    }

    public void refresh() {
        async.run("正在加载项目与保护锁...", () -> {
            List<AccountRecord> accounts = core.accounts().listAll();
            List<BindingRecord> bindings = core.bindings().listBindings();
            Map<String, AccountRecord> byId = accounts.stream()
                    .collect(Collectors.toMap(AccountRecord::id, a -> a, (a, b) -> a));
            List<ProjectRowData> rows = new ArrayList<>(bindings.size());
            for (BindingRecord b : bindings) {
                AccountRecord acc = byId.get(b.accountId());
                Path repoPath = Path.of(b.targetPath());
                String branchName = readBranchSafe(repoPath);
                boolean hasGuard = false;
                BindingService.RepoChannelStatus channelStatus = null;
                try {
                    hasGuard = core.hooks().isGuardInstalled(repoPath);
                    channelStatus = core.bindings().inspectChannelStatus(repoPath, acc);
                } catch (Exception ignored) {
                }
                rows.add(new ProjectRowData(b, acc, branchName, hasGuard, channelStatus));
            }
            return new ProjectSnapshot(accounts, rows);
        }, snap -> {
            this.cachedAccounts = snap.accounts();
            this.cachedRows = snap.rows();
            renderRows();
        });
    }

    private HBox buildHeader() {
        Label title = new Label("项目文件夹与防推错保护锁");
        title.getStyleClass().add("page-title");
        Label sub = new Label("告诉软件哪个文件夹归哪个账号管，之后就可以在 IDEA / VS Code 里放心提交推送");
        sub.getStyleClass().add("muted-text");
        VBox left = new VBox(3, title, sub);

        Button bindBtn = new Button("+ 添加已有项目");
        bindBtn.getStyleClass().add("btn-card");
        bindBtn.setOnAction(e -> openBindModal());
        MotionEffects.attachButtonPress(bindBtn, reduceMotion);

        Button cloneBtn = new Button("+ 用身份拉取新项目");
        cloneBtn.getStyleClass().add("btn-accent");
        cloneBtn.setOnAction(e -> openCloneModal());
        MotionEffects.attachButtonPress(cloneBtn, reduceMotion);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox row = new HBox(10, left, spacer, bindBtn, cloneBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private HBox buildTableHeader() {
        HBox head = new HBox(12);
        head.setPadding(new Insets(12, 16, 12, 16));
        head.setStyle("-fx-border-color: transparent transparent -app-border transparent; -fx-border-width: 1;");
        Label c1 = colLabel("项目文件夹", 280);
        HBox.setHgrow(c1, Priority.ALWAYS);
        Label c2 = colLabel("当前分支（只读）", 150);
        Label c3 = colLabel("归属账号", 180);
        Label c4 = colLabel("防推错保护锁", 140);
        Label c5 = colLabel("设置", 70);
        c5.setAlignment(Pos.CENTER_RIGHT);
        head.getChildren().addAll(c1, c2, c3, c4, c5);
        return head;
    }

    private void renderRows() {
        rowsBox.getChildren().clear();

        if (cachedRows.isEmpty()) {
            VBox empty = new VBox(8);
            empty.setPadding(new Insets(26));
            Label t = new Label("尚未绑定任何项目文件夹");
            t.getStyleClass().add("card-title");
            Label d = new Label("点击右上角「+ 添加已有项目」或「+ 用身份拉取新项目」即可开启防串号保护。");
            d.getStyleClass().add("muted-text");
            empty.getChildren().addAll(t, d);
            rowsBox.getChildren().add(empty);
            MotionEffects.playContentRefresh(empty, reduceMotion);
            return;
        }

        for (int i = 0; i < cachedRows.size(); i++) {
            ProjectRowData rowData = cachedRows.get(i);
            BindingRecord b = rowData.binding();
            AccountRecord acc = rowData.account();
            Path repoPath = Path.of(b.targetPath());
            String folderName = repoPath.getFileName() != null ? repoPath.getFileName().toString() : b.targetPath();

            String branchName = rowData.branchName();
            boolean hasGuard = rowData.hasGuard();
            boolean needsChannelRewrite = rowData.channelStatus() != null && rowData.channelStatus().needsRewrite();

            Label nameLbl = new Label(folderName);
            nameLbl.getStyleClass().add("card-title");
            Label pathLbl = new Label(b.targetPath());
            pathLbl.getStyleClass().add("muted-text");
            if (AppFonts.isAsciiOnly(b.targetPath())) {
                pathLbl.getStyleClass().add("mono-text");
            }
            VBox col1 = new VBox(2, nameLbl, pathLbl);
            col1.setPrefWidth(280);
            HBox.setHgrow(col1, Priority.ALWAYS);

            Label branchPill = new Label(branchName);
            branchPill.getStyleClass().add("g-subcard");
            if (AppFonts.isAsciiOnly(branchName)) {
                branchPill.getStyleClass().add("mono-text");
            }
            branchPill.setPadding(new Insets(3, 8, 3, 8));
            HBox col2 = new HBox(branchPill);
            col2.setPrefWidth(150);
            col2.setAlignment(Pos.CENTER_LEFT);

            Label accLbl = new Label(acc != null ? acc.label() : b.accountId());
            accLbl.getStyleClass().add("body-text");
            accLbl.setPrefWidth(180);

            String lockText;
            String lockColor;
            String actionText;
            if (!hasGuard) {
                lockText = "● 未上锁（易串号）";
                lockColor = "-app-danger;";
                actionText = "一键修复 →";
            } else if (needsChannelRewrite) {
                lockText = "● 需改写通道";
                lockColor = "-app-warning;";
                actionText = "一键改写 →";
            } else {
                lockText = "● 已上锁保护";
                lockColor = "-app-success;";
                actionText = "设置 →";
            }

            Label lockLbl = new Label(lockText);
            lockLbl.setPrefWidth(140);
            lockLbl.setStyle("-fx-font-size: 12px; -fx-font-weight: 600; -fx-text-fill: " + lockColor);

            Label actionLbl = new Label(actionText);
            actionLbl.getStyleClass().add("accent-text");
            actionLbl.setPrefWidth(70);
            actionLbl.setAlignment(Pos.CENTER_RIGHT);

            HBox row = new HBox(12, col1, col2, accLbl, lockLbl, actionLbl);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setPadding(new Insets(14, 16, 14, 16));
            row.setCursor(javafx.scene.Cursor.HAND);
            row.getStyleClass().add("project-row");
            if (i < cachedRows.size() - 1) {
                row.getStyleClass().add("project-row-divider");
            }
            row.setOnMouseClicked(e -> openBindingDrawer(b, acc));
            rowsBox.getChildren().add(row);
        }
        MotionEffects.playStaggeredEnter(rowsBox.getChildren(), reduceMotion);
    }

    public void openBindModal() {
        ComboBox<AccountRecord> accountBox = createAccountCombo(cachedAccounts);
        FloatingField pathField = new FloatingField("1. 本地 Git 仓库文件夹路径", false);
        pathField.setReduceMotion(reduceMotion.getAsBoolean());

        Button pickBtn = new Button("浏览...");
        pickBtn.getStyleClass().add("btn-soft");
        MotionEffects.attachButtonPress(pickBtn, reduceMotion);
        pickBtn.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("选择本地 Git 仓库根目录");
            File dir = chooser.showDialog(getScene() != null ? getScene().getWindow() : null);
            if (dir != null) {
                pathField.setText(dir.getAbsolutePath());
            }
        });
        pathField.withRightAction(pickBtn);

        CheckBox rewriteCheck = new CheckBox("自动切换匹配平台的远端地址为专属 SSH 隔离通道");
        rewriteCheck.setSelected(true);
        CheckBox guardCheck = new CheckBox("立即安装 pre-push 防错推保护锁（兼容 Husky）");
        guardCheck.setSelected(true);

        VBox body = new VBox(14, pathField, new HBox(10, new Label("归属账号:"), accountBox), rewriteCheck, guardCheck);

        Button cancelBtn = new Button("取消");
        cancelBtn.getStyleClass().add("btn-card");
        cancelBtn.setOnAction(e -> overlay.closeModal());
        MotionEffects.attachButtonPress(cancelBtn, reduceMotion);

        Button okBtn = new Button("确认并应用保护");
        okBtn.getStyleClass().add("btn-accent");
        MotionEffects.attachButtonPress(okBtn, reduceMotion);
        okBtn.setOnAction(e -> {
            AccountRecord acc = accountBox.getValue();
            String path = pathField.getText();
            if (acc == null || path.isBlank()) {
                async.toast("请选择本地仓库路径与归属账号");
                return;
            }
            overlay.closeModal();
            async.run("正在绑定项目并留存快照...", () ->
                    core.bindings().bindRepository(Path.of(path), acc.id(), rewriteCheck.isSelected(), guardCheck.isSelected()),
                    b -> {
                        refresh();
                        onDataChanged.run();
                        async.toast("✅ 已安全绑定「" + Path.of(b.targetPath()).getFileName() + "」并上锁保护");
                    });
        });

        HBox footer = new HBox(10, cancelBtn, okBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);
        overlay.openModal("添加已有本地项目", body, footer, 540);
    }

    public void openCloneModal() {
        ComboBox<AccountRecord> accountBox = createAccountCombo(cachedAccounts);
        FloatingField urlField = new FloatingField("1. 粘贴项目仓库地址（SSH 或 HTTPS）", false);
        FloatingField dirField = new FloatingField("2. 保存到电脑哪个文件夹（含新项目名）", false);
        urlField.setReduceMotion(reduceMotion.getAsBoolean());
        dirField.setReduceMotion(reduceMotion.getAsBoolean());

        Button pickParentBtn = new Button("选目录");
        pickParentBtn.getStyleClass().add("btn-soft");
        MotionEffects.attachButtonPress(pickParentBtn, reduceMotion);
        pickParentBtn.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("选择存放父目录");
            File dir = chooser.showDialog(getScene() != null ? getScene().getWindow() : null);
            if (dir != null) {
                dirField.setText(Path.of(dir.getAbsolutePath(), "new-project").toString());
            }
        });
        dirField.withRightAction(pickParentBtn);

        Label note = new Label("拉取完成后会自动配好项目局部邮箱并装上防推错保护锁，之后直接用 IDE 打开写代码即可。");
        note.getStyleClass().addAll("muted-text", "g-subcard");
        note.setPadding(new Insets(10, 12, 10, 12));
        note.setWrapText(true);

        VBox body = new VBox(14, urlField, new HBox(10, new Label("选用身份:"), accountBox), dirField, note);

        Button cancelBtn = new Button("取消");
        cancelBtn.getStyleClass().add("btn-card");
        cancelBtn.setOnAction(e -> overlay.closeModal());
        MotionEffects.attachButtonPress(cancelBtn, reduceMotion);

        Button goBtn = new Button("开始拉取");
        goBtn.getStyleClass().add("btn-accent");
        MotionEffects.attachButtonPress(goBtn, reduceMotion);
        goBtn.setOnAction(e -> {
            AccountRecord acc = accountBox.getValue();
            String url = urlField.getText();
            String dir = dirField.getText();
            if (acc == null || url.isBlank() || dir.isBlank()) {
                async.toast("请填写仓库地址、选用账号与保存目录");
                return;
            }
            overlay.closeModal();
            async.run("正在用「" + acc.label() + "」克隆代码并自动上锁...", () ->
                    core.bindings().cloneWithAccount(acc.id(), url, Path.of(dir), true),
                    binding -> {
                        refresh();
                        onDataChanged.run();
                        async.toast("✅ 克隆完成并已上锁：" + Path.of(binding.targetPath()).getFileName());
                    });
        });

        HBox footer = new HBox(10, cancelBtn, goBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);
        overlay.openModal("用指定身份拉取（Clone）新项目", body, footer, 540);
    }

    private void openBindingDrawer(BindingRecord binding, AccountRecord currentAcc) {
        Path repoPath = Path.of(binding.targetPath());
        ComboBox<AccountRecord> switchAccBox = createAccountCombo(cachedAccounts);
        if (currentAcc != null) {
            switchAccBox.setValue(cachedAccounts.stream()
                    .filter(a -> a.id().equals(currentAcc.id()))
                    .findFirst().orElse(currentAcc));
        }

        boolean initialGuard = core.hooks().isGuardInstalled(repoPath);
        ToggleSwitch guardSwitch = new ToggleSwitch("启用 pre-push 防推错号保护锁（v1）", initialGuard);
        guardSwitch.setReduceMotion(reduceMotion.getAsBoolean());

        Label branchVal = new Label("* " + readBranchSafe(repoPath) + "  |  仓库指纹：" + binding.repoFingerprint());
        branchVal.getStyleClass().add("accent-text");
        branchVal.setWrapText(true);

        VBox branchCard = new VBox(6, new Label("当前分支（只读防呆，切分支请用 IDE）"), branchVal);
        branchCard.getStyleClass().add("g-subcard");
        branchCard.setPadding(new Insets(12));

        VBox channelCard = new VBox(8);
        channelCard.getStyleClass().add("g-subcard");
        channelCard.setPadding(new Insets(12));
        refreshChannelCard(channelCard, repoPath, switchAccBox.getValue());

        switchAccBox.valueProperty().addListener((obs, oldAcc, newAcc) ->
                refreshChannelCard(channelCard, repoPath, newAcc));

        CheckBox syncChannelCheck = new CheckBox("保存时同步改写匹配平台的远端通道地址");
        syncChannelCheck.setSelected(true);

        Button removeBtn = new Button("解除该项目绑定（不影响本地代码）");
        removeBtn.getStyleClass().add("btn-danger");
        MotionEffects.attachButtonPress(removeBtn, reduceMotion);
        removeBtn.setOnAction(e -> overlay.showConfirm(
                "确认解除绑定",
                "将从 GitID 移除项目 " + repoPath.getFileName(),
                "本地代码文件夹不会被删除；你也可以随时重新绑定。",
                "解除绑定",
                true,
                () -> async.run("正在解除绑定...", () -> {
                    core.bindings().deleteBinding(binding.id());
                    return true;
                }, r -> {
                    overlay.closeDrawer();
                    refresh();
                    onDataChanged.run();
                    async.toast("已解除项目绑定");
                })));

        VBox body = new VBox(14,
                new HBox(10, new Label("归属账号:"), switchAccBox),
                branchCard,
                channelCard,
                syncChannelCheck,
                guardSwitch,
                removeBtn);

        ScrollPane bodyScroll = new ScrollPane(body);
        bodyScroll.setFitToWidth(true);

        Button cancelBtn = new Button("取消");
        cancelBtn.getStyleClass().add("btn-card");
        cancelBtn.setOnAction(e -> overlay.closeDrawer());
        MotionEffects.attachButtonPress(cancelBtn, reduceMotion);

        Button saveBtn = new Button("应用并安装保护");
        saveBtn.getStyleClass().add("btn-accent");
        MotionEffects.attachButtonPress(saveBtn, reduceMotion);
        saveBtn.setOnAction(e -> {
            AccountRecord picked = switchAccBox.getValue();
            boolean wantGuard = guardSwitch.isSelected();
            boolean syncChannel = syncChannelCheck.isSelected();
            async.run("正在应用项目身份设置...", () -> {
                if (picked != null) {
                    core.bindings().rebindAccount(binding.id(), picked.id(), wantGuard, syncChannel);
                }
                if (!wantGuard) {
                    core.hooks().uninstallPrePushGuard(repoPath);
                }
                return true;
            }, ok -> {
                overlay.closeDrawer();
                refresh();
                onDataChanged.run();
                async.toast("✅ 项目身份设置与保护锁已更新");
            });
        });

        HBox footer = new HBox(10, cancelBtn, saveBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        overlay.openDrawer(
                repoPath.getFileName() != null ? repoPath.getFileName().toString() : "项目设置",
                binding.targetPath(),
                bodyScroll,
                footer
        );
    }

    private void refreshChannelCard(VBox channelCard, Path repoPath, AccountRecord targetAccount) {
        channelCard.getChildren().setAll(new Label("正在检测远端通道地址..."));
        channelCard.getStyleClass().setAll("g-subcard");

        async.run("正在检测远端通道地址...", () -> {
            try {
                return new ChannelInspectResult(core.bindings().inspectChannelStatus(repoPath, targetAccount), null);
            } catch (Exception ex) {
                return new ChannelInspectResult(null, ex.getMessage() == null ? "无法读取仓库远端配置" : ex.getMessage());
            }
        }, res -> {
            channelCard.getChildren().clear();

            Label title = new Label("远端通道地址");
            title.getStyleClass().add("card-title");
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);

            if (res.error() != null || res.status() == null) {
                Label errBadge = new Label("读取失败");
                errBadge.getStyleClass().add("badge-muted");
                HBox header = new HBox(8, title, spacer, errBadge);
                header.setAlignment(Pos.CENTER_LEFT);
                Label msg = new Label(res.error() != null ? res.error() : "无法读取仓库远端配置");
                msg.getStyleClass().add("muted-text");
                msg.setWrapText(true);
                channelCard.getStyleClass().setAll("g-subcard");
                channelCard.getChildren().addAll(header, msg);
                return;
            }

            BindingService.RepoChannelStatus status = res.status();
            Label badge = new Label();
            if (status.needsRewrite()) {
                badge.setText("未使用专属通道");
                badge.getStyleClass().add("badge-warn");
                channelCard.getStyleClass().setAll("g-subcard-accent");
            } else if (status.sshIsolatedAccount()) {
                badge.setText("已使用专属通道");
                badge.getStyleClass().add("badge-ok");
                channelCard.getStyleClass().setAll("g-subcard");
            } else {
                badge.setText(targetAccount == null
                        ? "未选择账号"
                        : (targetAccount.authType() != AuthType.SSH ? "非 SSH 隔离账号" : "未配置专属别名"));
                badge.getStyleClass().add("badge-muted");
                channelCard.getStyleClass().setAll("g-subcard");
            }

            HBox header = new HBox(8, title, spacer, badge);
            header.setAlignment(Pos.CENTER_LEFT);
            channelCard.getChildren().add(header);

            if (status.remotes().isEmpty()) {
                Label emptyRemote = new Label("当前仓库未配置 remote 远端地址。");
                emptyRemote.getStyleClass().add("muted-text");
                emptyRemote.setWrapText(true);
                channelCard.getChildren().add(emptyRemote);
                return;
            }

            for (BindingService.RemoteChannelItem item : status.remotes()) {
                String remoteText = item.remoteName() + " · " + item.currentUrl();
                Label remoteLine = new Label(remoteText);
                remoteLine.getStyleClass().add("muted-text");
                if (AppFonts.isAsciiOnly(remoteText)) {
                    remoteLine.getStyleClass().add("mono-text");
                }
                remoteLine.setWrapText(true);
                VBox itemBox = new VBox(2, remoteLine);
                if (item.needsRewrite()) {
                    String suggestedText = "→ " + item.suggestedUrl();
                    Label suggestedLine = new Label(suggestedText);
                    suggestedLine.getStyleClass().add("accent-text");
                    if (AppFonts.isAsciiOnly(item.suggestedUrl())) {
                        suggestedLine.getStyleClass().add("mono-text");
                    }
                    suggestedLine.setWrapText(true);
                    itemBox.getChildren().add(suggestedLine);
                }
                channelCard.getChildren().add(itemBox);
            }

            if (status.needsRewrite() && targetAccount != null) {
                Label hint = new Label("检测到以上同平台推送地址未使用专属隔离通道（"
                        + status.expectedAlias() + "），可能引发多账号串号或被保护锁拦截。");
                hint.getStyleClass().add("muted-text");
                hint.setWrapText(true);

                Button rewriteBtn = new Button("一键改写通道地址");
                rewriteBtn.getStyleClass().add("btn-accent");
                MotionEffects.attachButtonPress(rewriteBtn, reduceMotion);
                rewriteBtn.setOnAction(ev -> {
                    rewriteBtn.setDisable(true);
                    async.run("正在一键改写远端通道地址...", () ->
                                    core.bindings().rewriteRemotesToAlias(repoPath, targetAccount.id()),
                            rewritten -> {
                                refreshChannelCard(channelCard, repoPath, targetAccount);
                                refresh();
                                onDataChanged.run();
                                async.toast("✅ 已一键改写 " + rewritten.size() + " 个远端通道地址");
                            });
                });
                channelCard.getChildren().addAll(hint, rewriteBtn);
            }
        });
    }

    private String readBranchSafe(Path repoPath) {
        try {
            LocalRepoInspector.RepoStatus st = core.repoInspector().inspect(repoPath);
            return st.currentBranch() == null || st.currentBranch().isBlank() ? "HEAD" : st.currentBranch();
        } catch (Exception e) {
            return "未知/已移动";
        }
    }

    private static Label colLabel(String text, double prefWidth) {
        Label l = new Label(text);
        l.getStyleClass().add("muted-text");
        l.setPrefWidth(prefWidth);
        return l;
    }

    private ComboBox<AccountRecord> createAccountCombo(List<AccountRecord> accounts) {
        ComboBox<AccountRecord> box = new ComboBox<>();
        box.getItems().setAll(accounts);
        if (!accounts.isEmpty()) {
            box.setValue(accounts.get(0));
        }
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(AccountRecord a) {
                return a == null ? "暂无可用账号，请先添加" : "[" + a.platform().displayName() + "] " + a.label() + " (@" + a.username() + ")";
            }

            @Override
            public AccountRecord fromString(String s) {
                return null;
            }
        });
        MotionEffects.enhanceComboBox(box, reduceMotion, "暂无可用账号，请先添加");
        return box;
    }

    private record ProjectRowData(
            BindingRecord binding,
            AccountRecord account,
            String branchName,
            boolean hasGuard,
            BindingService.RepoChannelStatus channelStatus
    ) {
    }

    private record ProjectSnapshot(List<AccountRecord> accounts, List<ProjectRowData> rows) {
    }

    private record ChannelInspectResult(BindingService.RepoChannelStatus status, String error) {
    }
}
