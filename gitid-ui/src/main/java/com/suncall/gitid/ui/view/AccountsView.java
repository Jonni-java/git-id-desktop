package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.ssh.SshKeyManager;
import com.suncall.gitid.core.verify.IdentityVerifier;
import com.suncall.gitid.ui.component.AppFonts;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.FloatingField;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import com.suncall.gitid.ui.component.SegmentedSlider;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Prototype Page 2: Account card grid with SegmentedSlider filter and animated SlideDrawer editor.
 */
public final class AccountsView extends VBox {

    private final GitIdCoreService core;
    private final AsyncRunner async;
    private final OverlayHost overlay;
    private final BooleanSupplier reduceMotion;
    private final Runnable onDataChanged;

    private final SegmentedSlider filterSlider;
    private final GridPane gridPane = new GridPane();
    private List<AccountRecord> cachedAccounts = List.of();
    private String currentFilter = "all";
    private boolean beginnerMode = true;

    public AccountsView(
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

        this.filterSlider = new SegmentedSlider(
                List.of(new SegmentedSlider.Option("all", "全部 (0)")),
                "all",
                SegmentedSlider.Style.SOFT,
                reduceMotion,
                key -> {
                    this.currentFilter = key;
                    renderGrid();
                });

        ColumnConstraints c1 = new ColumnConstraints();
        c1.setPercentWidth(50);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setPercentWidth(50);
        gridPane.getColumnConstraints().addAll(c1, c2);
        gridPane.setHgap(14);
        gridPane.setVgap(14);

        VBox content = new VBox(16, buildHeader(), filterSlider, gridPane);
        content.setPadding(new Insets(2));

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().add(scroll);

        refresh();
    }

    public void setBeginnerMode(boolean beginnerMode) {
        this.beginnerMode = beginnerMode;
    }

    public void refresh() {
        async.run("正在加载账号库...", () -> core.accounts().listAll(), accounts -> {
            this.cachedAccounts = accounts;
            updateFilterOptions();
            renderGrid();
        });
    }

    private HBox buildHeader() {
        Label title = new Label("账号与安全钥匙");
        title.getStyleClass().add("page-title");
        Label sub = new Label("在这里建好你的公司号、个人开源号，并贴好钥匙与平台令牌");
        sub.getStyleClass().add("muted-text");
        VBox left = new VBox(3, title, sub);

        Button scanBtn = new Button("导入电脑已有钥匙");
        scanBtn.getStyleClass().add("btn-card");
        scanBtn.setOnAction(e -> openScanKeysModal());
        MotionEffects.attachButtonPress(scanBtn, reduceMotion);

        Button addBtn = new Button("+ 添加账号");
        addBtn.getStyleClass().add("btn-accent");
        addBtn.setOnAction(e -> openAccountDrawer(null));
        MotionEffects.attachButtonPress(addBtn, reduceMotion);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox header = new HBox(10, left, spacer, scanBtn, addBtn);
        header.setAlignment(Pos.CENTER_LEFT);
        return header;
    }

    private void updateFilterOptions() {
        long gh = cachedAccounts.stream().filter(a -> a.platform() == PlatformType.GITHUB).count();
        long ge = cachedAccounts.stream().filter(a -> a.platform() == PlatformType.GITEE).count();
        long gc = cachedAccounts.stream().filter(a -> a.platform() == PlatformType.GITCODE).count();
        long gl = cachedAccounts.stream().filter(a -> a.platform() == PlatformType.GITLAB).count();
        long ga = cachedAccounts.stream().filter(a -> a.platform() == PlatformType.GITEA).count();

        List<SegmentedSlider.Option> opts = new ArrayList<>();
        opts.add(new SegmentedSlider.Option("all", "全部 (" + cachedAccounts.size() + ")"));
        if (gh > 0 || cachedAccounts.isEmpty()) {
            opts.add(new SegmentedSlider.Option("github", "GitHub (" + gh + ")"));
        }
        if (ge > 0 || cachedAccounts.isEmpty()) {
            opts.add(new SegmentedSlider.Option("gitee", "Gitee (" + ge + ")"));
        }
        if (gc > 0 || cachedAccounts.isEmpty()) {
            opts.add(new SegmentedSlider.Option("gitcode", "GitCode (" + gc + ")"));
        }
        if (gl > 0 || cachedAccounts.isEmpty()) {
            opts.add(new SegmentedSlider.Option("gitlab", "GitLab (" + gl + ")"));
        }
        if (ga > 0) {
            opts.add(new SegmentedSlider.Option("gitea", "Gitea (" + ga + ")"));
        }
        filterSlider.setOptions(opts, currentFilter, false);
    }

    private void renderGrid() {
        gridPane.getChildren().clear();
        List<AccountRecord> filtered = cachedAccounts.stream()
                .filter(a -> "all".equals(currentFilter)
                        || a.platform().name().equalsIgnoreCase(currentFilter))
                .toList();

        if (filtered.isEmpty()) {
            VBox emptyCard = new VBox(8);
            emptyCard.getStyleClass().add("g-card");
            emptyCard.setPadding(new Insets(24));
            emptyCard.setAlignment(Pos.CENTER_LEFT);
            Label t = new Label("暂无账号记录");
            t.getStyleClass().add("section-title");
            Label d = new Label("点击右上角「+ 添加账号」创建第一个独立隔离身份。");
            d.getStyleClass().add("muted-text");
            Button add = new Button("+ 立即添加");
            add.getStyleClass().add("btn-accent");
            add.setOnAction(e -> openAccountDrawer(null));
            MotionEffects.attachButtonPress(add, reduceMotion);
            emptyCard.getChildren().addAll(t, d, add);
            gridPane.add(emptyCard, 0, 0, 2, 1);
            MotionEffects.playContentRefresh(emptyCard, reduceMotion);
            return;
        }

        for (int i = 0; i < filtered.size(); i++) {
            AccountRecord acc = filtered.get(i);
            VBox card = buildAccountCard(acc);
            gridPane.add(card, i % 2, i / 2);
        }
        MotionEffects.playStaggeredEnter(gridPane.getChildren(), reduceMotion);
    }

    private VBox buildAccountCard(AccountRecord acc) {
        Label iconBadge = new Label(platformShort(acc.platform()));
        iconBadge.getStyleClass().add("g-subcard");
        iconBadge.setPrefSize(40, 40);
        iconBadge.setMinSize(40, 40);
        iconBadge.setAlignment(Pos.CENTER);
        iconBadge.setStyle("-fx-font-weight: bold; -fx-font-size: 13px; -fx-text-fill: " + platformColor(acc.platform()) + ";");

        Label title = new Label(acc.label());
        title.getStyleClass().add("card-title");
        Label statusBadge = new Label(acc.enabled() ? "已启用" : "已停用");
        statusBadge.getStyleClass().add(acc.enabled() ? "badge-ok" : "badge-warn");
        HBox titleLine = new HBox(8, title, statusBadge);
        titleLine.setAlignment(Pos.CENTER_LEFT);

        String handleText = "@" + acc.username() + " · " + acc.email();
        Label handle = new Label(handleText);
        handle.getStyleClass().add("muted-text");
        if (AppFonts.isAsciiOnly(handleText)) {
            handle.getStyleClass().add("mono-text");
        }

        VBox nameCol = new VBox(3, titleLine, handle);
        HBox.setHgrow(nameCol, Priority.ALWAYS);

        Label editHint = new Label("设置 →");
        editHint.getStyleClass().add("accent-text");

        HBox topRow = new HBox(12, iconBadge, nameCol, editHint);
        topRow.setAlignment(Pos.TOP_LEFT);

        boolean hasKey = acc.publicKeyPath() != null && !acc.publicKeyPath().isBlank();
        Label chLbl = new Label("安全通道：" + (hasKey ? "● 专属通道就绪" : "○ 待生成 SSH 钥匙"));
        chLbl.getStyleClass().add("muted-text");
        if (hasKey) {
            chLbl.setStyle("-fx-text-fill: -app-success;");
        }

        Label tokLbl = new Label("别名：" + acc.sshHostAlias());
        tokLbl.getStyleClass().add("muted-text");

        HBox subGrid = new HBox(16, chLbl, tokLbl);
        subGrid.getStyleClass().add("g-subcard");
        subGrid.setPadding(new Insets(10, 12, 10, 12));
        subGrid.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(12, topRow, subGrid);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        card.setCursor(javafx.scene.Cursor.HAND);
        card.setOnMouseClicked(e -> openAccountDrawer(acc));
        MotionEffects.attachCardHover(card, reduceMotion);
        return card;
    }

    public void openAccountDrawer(AccountRecord existing) {
        boolean isNew = (existing == null);
        ComboBox<PlatformType> platformBox = new ComboBox<>();
        platformBox.getItems().setAll(PlatformType.values());
        platformBox.setValue(isNew ? PlatformType.GITHUB : existing.platform());
        platformBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(PlatformType p) {
                return p == null ? "" : p.displayName();
            }

            @Override
            public PlatformType fromString(String s) {
                return null;
            }
        });
        platformBox.setDisable(!isNew);
        platformBox.setMinWidth(132);
        platformBox.setPrefWidth(132);
        MotionEffects.enhanceComboBox(platformBox, reduceMotion);

        ComboBox<AuthType> authBox = new ComboBox<>();
        authBox.getItems().setAll(AuthType.values());
        authBox.setValue(isNew ? AuthType.SSH : existing.authType());
        authBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(AuthType a) {
                if (a == null) {
                    return "";
                }
                return switch (a) {
                    case SSH -> "SSH 密钥（推荐）";
                    case HTTPS_PAT -> "HTTPS 令牌（PAT）";
                };
            }

            @Override
            public AuthType fromString(String s) {
                return null;
            }
        });
        authBox.setMinWidth(168);
        authBox.setPrefWidth(168);
        MotionEffects.enhanceComboBox(authBox, reduceMotion);

        FloatingField labelField = new FloatingField("账号备注名（例如：GitHub · 公司号）", false);
        FloatingField userField = new FloatingField("平台登录名（不要加 @，如 gitee.com/xxx 中的 xxx，非中文昵称）", false);
        FloatingField emailField = new FloatingField("提交代码时记录的邮箱", false);
        FloatingField pubField = new FloatingField("SSH 公钥路径（留空将自动生成 ed25519）", false);
        FloatingField tokenField = new FloatingField("平台个人令牌 PAT（存入系统保险箱，可选）", true);

        labelField.setReduceMotion(reduceMotion.getAsBoolean());
        userField.setReduceMotion(reduceMotion.getAsBoolean());
        emailField.setReduceMotion(reduceMotion.getAsBoolean());
        pubField.setReduceMotion(reduceMotion.getAsBoolean());
        tokenField.setReduceMotion(reduceMotion.getAsBoolean());

        if (!isNew) {
            labelField.setText(existing.label());
            userField.setText(existing.username());
            emailField.setText(existing.email());
            pubField.setText(existing.publicKeyPath());
        }

        // Tab 1: Basic
        HBox platRow = new HBox(10, new Label("平台:"), platformBox, new Label("协议:"), authBox);
        platRow.setAlignment(Pos.CENTER_LEFT);
        VBox basicTab = new VBox(12, platRow, labelField, userField, emailField);

        // Tab 2: SSH Keys (one-click generate/copy + automatic host key trust)
        final String[] activePubPath = {isNew ? "" : existing.publicKeyPath()};
        String initialPubContent = isNew ? "" : readPublicKeyContent(activePubPath[0]);
        boolean initialHasValidKey = !initialPubContent.isBlank();

        VBox sshInfo = new VBox(10);
        sshInfo.getStyleClass().add("g-subcard");
        sshInfo.setPadding(new Insets(12));
        Label sshTitle = new Label(isNew
                ? "保存时将自动生成专用 ed25519 钥匙并写入 ~/.ssh/config 隔离块"
                : (initialHasValidKey
                ? "专属安全通道已就绪（别名：" + existing.sshHostAlias() + "）"
                : "尚未生成专用 SSH 钥匙，点击下方按钮可一键生成并复制"));
        sshTitle.getStyleClass().add("card-title");
        sshTitle.setWrapText(true);
        Label sshHint = new Label(isNew
                ? "保存账号后，可直接在「安全钥匙」里一键复制公钥并粘贴到对应平台网页。"
                : "点击下方主按钮一键复制公钥，粘贴到对应平台网页的 SSH 设置中即可，绝不污染全局默认配置。");
        sshHint.getStyleClass().add("muted-text");
        sshHint.setWrapText(true);
        sshInfo.getChildren().addAll(sshTitle, sshHint);

        if (!isNew) {
            TextArea pubPreview = new TextArea();
            pubPreview.setEditable(false);
            pubPreview.setWrapText(true);
            pubPreview.setPrefRowCount(3);
            pubPreview.setMaxHeight(88);
            pubPreview.setPromptText("点击下方「生成并复制公钥」后，将自动生成专用 ed25519 公钥并显示在此处");
            pubPreview.setStyle("-fx-control-inner-background: -app-bg; -fx-background-color: -app-bg; "
                    + "-fx-border-color: -app-border; -fx-border-radius: 10; -fx-background-radius: 10; "
                    + "-fx-text-fill: -app-text; -fx-font-size: 11.5px;");

            Button primaryKeyBtn = new Button();
            primaryKeyBtn.getStyleClass().add("btn-accent");
            primaryKeyBtn.setMaxWidth(Double.MAX_VALUE);
            MotionEffects.attachButtonPress(primaryKeyBtn, reduceMotion);

            Label hostTrustLabel = new Label();
            hostTrustLabel.getStyleClass().add("muted-text");
            hostTrustLabel.setWrapText(true);

            Runnable refreshKeyUi = () -> {
                String content = readPublicKeyContent(activePubPath[0]);
                boolean ready = !content.isBlank();
                pubPreview.setText(content);
                pubPreview.getStyleClass().remove("mono-text");
                if (ready && AppFonts.isAsciiOnly(content)) {
                    pubPreview.getStyleClass().add("mono-text");
                }
                primaryKeyBtn.setText(ready ? "一键复制公钥" : "生成并复制公钥");
                sshTitle.setText(ready
                        ? "专属安全通道已就绪（别名：" + existing.sshHostAlias() + "）"
                        : "尚未生成专用 SSH 钥匙，点击下方按钮可一键生成并复制");
                hostTrustLabel.setText(formatHostTrustStatus(existing.platform()));
            };
            refreshKeyUi.run();

            Runnable generateAndCopyAction = () -> {
                PlatformType draftPlat = platformBox.getValue() != null ? platformBox.getValue() : existing.platform();
                AuthType draftAuth = authBox.getValue() != null ? authBox.getValue() : existing.authType();
                String draftLbl = labelField.getText() == null || labelField.getText().isBlank() ? existing.label() : labelField.getText();
                String draftUsr = IdentityVerifier.normalizeUsername(userField.getText());
                if (draftUsr.isBlank()) {
                    draftUsr = existing.username();
                }
                String draftMail = emailField.getText() == null || emailField.getText().isBlank() ? existing.email() : emailField.getText();
                final String finalUsr = draftUsr;

                async.run("正在生成专用密钥并写入主机信任...", () -> {
                    String keyName = nextUniqueKeyName(core.paths().keysDir(), existing.id(), draftPlat);
                    SshKeyManager.KeyInfo info = core.sshKeys().generateEd25519Key(
                            core.paths().keysDir(), keyName, draftMail);
                    core.accounts().updateAccount(
                            existing.id(), draftLbl, finalUsr, draftMail,
                            draftAuth, info.publicKeyPath(), existing.enabled());
                    core.sshConfig().syncManagedBlock(core.accounts().listAll());
                    if (draftAuth == AuthType.SSH) {
                        ensureHostKeySilently(draftPlat.defaultHost());
                    }
                    return info;
                }, info -> {
                    activePubPath[0] = info.publicKeyPath();
                    pubField.setText(info.publicKeyPath());
                    refreshKeyUi.run();
                    copyTextToClipboard(info.publicKeyContent());
                    refresh();
                    onDataChanged.run();
                    async.toast("✅ 已自动生成专用密钥并复制公钥！直接去平台网页粘贴即可");
                });
            };

            primaryKeyBtn.setOnAction(e -> {
                String currentContent = readPublicKeyContent(activePubPath[0]);
                if (!currentContent.isBlank()) {
                    copyTextToClipboard(currentContent);
                    refreshKeyUi.run();
                    async.toast("✅ 已复制公钥！去平台网页粘贴后即可测试连接");
                    String host = existing.platform().defaultHost();
                    if (host != null && !host.isBlank() && !core.knownHosts().hasHostKey(host)) {
                        async.run("正在补充主机信任...", () -> ensureHostKeySilently(host),
                                added -> hostTrustLabel.setText(formatHostTrustStatus(existing.platform())));
                    }
                    return;
                }
                generateAndCopyAction.run();
            });

            Button regenBtn = new Button("重新生成密钥");
            regenBtn.getStyleClass().add("btn-card");
            MotionEffects.attachButtonPress(regenBtn, reduceMotion);
            regenBtn.setOnAction(e -> {
                if (readPublicKeyContent(activePubPath[0]).isBlank()) {
                    generateAndCopyAction.run();
                    return;
                }
                overlay.showConfirm(
                        "确认重新生成专用密钥？",
                        "重新生成会创建全新 ed25519 密钥并切换配置，原粘贴在平台网页的旧公钥将无法继续使用。",
                        "生成后新公钥会自动复制到剪贴板，请记得重新粘贴到对应平台网页设置中。",
                        "重新生成并复制",
                        false,
                        generateAndCopyAction
                );
            });

            Button refreshHostBtn = new Button("刷新主机指纹");
            refreshHostBtn.getStyleClass().add("btn-card");
            MotionEffects.attachButtonPress(refreshHostBtn, reduceMotion);
            refreshHostBtn.setOnAction(e -> refreshKnownHostManual(existing, hostTrustLabel));

            HBox secondaryRow = new HBox(8, regenBtn, refreshHostBtn);
            sshInfo.getChildren().addAll(pubPreview, primaryKeyBtn, hostTrustLabel, secondaryRow);
        }
        VBox sshTab = new VBox(12, sshInfo);
        if (!beginnerMode) {
            sshTab.getChildren().add(pubField);
        }

        // Tab 3: Token & Dual Verification
        Label testResultLabel = new Label("保存后可点击下方按钮验证 SSH 通道与平台令牌身份是否完全一致。");
        testResultLabel.getStyleClass().addAll("muted-text", "g-subcard");
        testResultLabel.setPadding(new Insets(12));
        testResultLabel.setWrapText(true);
        testResultLabel.setMaxWidth(Double.MAX_VALUE);

        VBox credTab = new VBox(12, tokenField, testResultLabel);
        if (!isNew) {
            Button testBtn = new Button("立即执行 SSH + 令牌双重测试");
            testBtn.getStyleClass().add("btn-soft");
            testBtn.setMaxWidth(Double.MAX_VALUE);
            MotionEffects.attachButtonPress(testBtn, reduceMotion);
            testBtn.setOnAction(e -> {
                AuthType draftAuth = authBox.getValue();
                String draftLbl = labelField.getText();
                String draftUsr = IdentityVerifier.normalizeUsername(userField.getText());
                String draftMail = emailField.getText();
                String draftPub = pubField.getText();
                char[] nextTok = trimSecret(tokenField.getSecretChars());

                async.run("正在验证 SSH 与平台令牌...", () -> {
                    try {
                        core.accounts().updateAccount(
                                existing.id(), draftLbl, draftUsr, draftMail, draftAuth, draftPub, existing.enabled());
                        core.sshConfig().syncManagedBlock(core.accounts().listAll());
                        core.bindings().syncAccountIdentityToBoundRepos(existing.id());
                        if (draftAuth == AuthType.SSH) {
                            ensureHostKeySilently(existing.platform().defaultHost());
                        }
                        if (nextTok.length > 0) {
                            core.accounts().saveToken(existing.id(), nextTok);
                        }
                        return core.verifyAccountWithPlatformApi(existing.id());
                    } finally {
                        Arrays.fill(nextTok, '\0');
                    }
                }, (IdentityVerifier.VerificationResult res) -> {
                    testResultLabel.setText(
                            (res.matched() ? "✅ " : "❌ ") + res.summary()
                                    + (res.hint() != null ? "\n" + res.hint().plainExplanation() + "\n建议：" + res.hint().suggestedAction() : ""));
                    MotionEffects.playContentRefresh(testResultLabel, reduceMotion);
                    refresh();
                    onDataChanged.run();
                });
            });

            Button toggleBtn = new Button(existing.enabled() ? "停用账号" : "启用账号");
            toggleBtn.getStyleClass().add("btn-card");
            MotionEffects.attachButtonPress(toggleBtn, reduceMotion);
            toggleBtn.setOnAction(e -> async.run("正在切换状态...", () -> {
                core.accounts().setEnabled(existing.id(), !existing.enabled());
                core.sshConfig().syncManagedBlock(core.accounts().listAll());
                return true;
            }, r -> {
                overlay.closeDrawer();
                refresh();
                onDataChanged.run();
                async.toast(existing.enabled() ? "已停用该账号" : "已启用该账号");
            }));

            Button deleteBtn = new Button("删除账号");
            deleteBtn.getStyleClass().add("btn-danger");
            MotionEffects.attachButtonPress(deleteBtn, reduceMotion);
            deleteBtn.setOnAction(e -> overlay.showConfirm(
                    "确认删除账号",
                    "将删除「" + existing.label() + "」及其关联保护配置",
                    "对应密码保险箱令牌与 SSH 托管块记录也会同步清理。",
                    "确认删除",
                    true,
                    () -> async.run("正在删除账号...", () -> {
                        core.accounts().deleteAccount(existing.id());
                        core.sshConfig().syncManagedBlock(core.accounts().listAll());
                        return true;
                    }, r -> {
                        overlay.closeDrawer();
                        refresh();
                        onDataChanged.run();
                        async.toast("已安全删除账号");
                    })));

            HBox manageRow = new HBox(8, toggleBtn, deleteBtn);
            credTab.getChildren().addAll(testBtn, manageRow);
        }

        StackPane tabHost = new StackPane(basicTab);
        List<String> tabOrder = List.of("basic", "ssh", "cred");
        final String[] curDrawerTab = {"basic"};
        SegmentedSlider tabSlider = new SegmentedSlider(
                List.of(
                        new SegmentedSlider.Option("basic", "基本资料"),
                        new SegmentedSlider.Option("ssh", "安全钥匙"),
                        new SegmentedSlider.Option("cred", "令牌与测试")),
                "basic",
                SegmentedSlider.Style.SOFT,
                reduceMotion,
                tabKey -> {
                    int dir = tabOrder.indexOf(tabKey) >= tabOrder.indexOf(curDrawerTab[0]) ? 1 : -1;
                    curDrawerTab[0] = tabKey;
                    VBox target = switch (tabKey) {
                        case "ssh" -> sshTab;
                        case "cred" -> credTab;
                        default -> basicTab;
                    };
                    tabHost.getChildren().setAll(target);
                    MotionEffects.playHorizontalSwitch(target, dir, reduceMotion);
                });

        VBox bodyContent = new VBox(14, tabSlider, tabHost);
        ScrollPane scroll = new ScrollPane(bodyContent);
        scroll.setFitToWidth(true);

        Button cancelBtn = new Button("取消");
        cancelBtn.getStyleClass().add("btn-card");
        cancelBtn.setOnAction(e -> overlay.closeDrawer());
        MotionEffects.attachButtonPress(cancelBtn, reduceMotion);

        Button saveBtn = new Button(isNew ? "保存并配置隔离通道" : "保存更新");
        saveBtn.getStyleClass().add("btn-accent");
        MotionEffects.attachButtonPress(saveBtn, reduceMotion);
        saveBtn.setOnAction(e -> {
            PlatformType plat = platformBox.getValue();
            AuthType auth = authBox.getValue();
            String lbl = labelField.getText();
            String usr = IdentityVerifier.normalizeUsername(userField.getText());
            String mail = emailField.getText();
            String pub = pubField.getText();
            char[] tok = trimSecret(tokenField.getSecretChars());

            record SaveResult(AccountRecord account, int syncedRepos) {}
            async.run("正在保存并同步 SSH 托管块...", () -> {
                try {
                    if (isNew) {
                        String effectivePub = pub;
                        if (auth == AuthType.SSH && effectivePub.isBlank() && !usr.isBlank()) {
                            String safeUser = usr.replaceAll("[^A-Za-z0-9._\\-]", "_");
                            String keyName = "id_ed25519_gitid_" + plat.name().toLowerCase(Locale.ROOT) + "_" + safeUser;
                            Path targetPub = core.paths().keysDir().resolve(keyName + ".pub");
                            effectivePub = Files.exists(targetPub)
                                    ? targetPub.toString()
                                    : core.sshKeys().generateEd25519Key(core.paths().keysDir(), keyName, mail.isBlank() ? usr : mail)
                                            .publicKeyPath();
                        }
                        AccountRecord created = core.accounts().createAccount(plat, lbl, usr, mail, auth, effectivePub, tok);
                        core.sshConfig().syncManagedBlock(core.accounts().listAll());
                        if (auth == AuthType.SSH) {
                            ensureHostKeySilently(plat.defaultHost());
                        }
                        return new SaveResult(created, 0);
                    } else {
                        AccountRecord updated = core.accounts().updateAccount(
                                existing.id(), lbl, usr, mail, auth, pub, existing.enabled());
                        if (tok.length > 0) {
                            core.accounts().saveToken(existing.id(), tok);
                        }
                        core.sshConfig().syncManagedBlock(core.accounts().listAll());
                        int syncedRepos = core.bindings().syncAccountIdentityToBoundRepos(existing.id());
                        return new SaveResult(updated, syncedRepos);
                    }
                } finally {
                    Arrays.fill(tok, '\0');
                }
            }, saved -> {
                overlay.closeDrawer();
                refresh();
                onDataChanged.run();
                String msg = saved.syncedRepos() > 0
                        ? "✅ 已保存账号「" + saved.account().label() + "」并同步更新了 " + saved.syncedRepos() + " 个绑定项目"
                        : "✅ 已保存账号「" + saved.account().label() + "」并写入快照备份";
                async.toast(msg);
            });
        });

        HBox footer = new HBox(10, cancelBtn, saveBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        overlay.openDrawer(
                isNew ? "添加新 Git 身份账号" : existing.label(),
                isNew ? "自动生成独立密钥与 ~/.ssh/config 隔离别名" : "@" + existing.username() + " · " + existing.sshHostAlias(),
                scroll,
                footer
        );
    }

    private void openScanKeysModal() {
        async.run("正在扫描 ~/.ssh/ 现有公钥...", () -> core.sshKeys().scanExistingKeys(core.paths().sshDir()), keys -> {
            VBox list = new VBox(8);
            if (keys.isEmpty()) {
                Label empty = new Label("未在 ~/.ssh/ 发现现有 .pub 公钥。新建账号时将自动生成 ed25519 密钥。");
                empty.getStyleClass().add("muted-text");
                empty.setWrapText(true);
                list.getChildren().add(empty);
            } else {
                for (SshKeyManager.KeyInfo k : keys) {
                    Label n = new Label(k.name());
                    n.getStyleClass().add("card-title");
                    String fpText = k.publicKeyPath() + " · " + k.sha256Fingerprint();
                    Label fp = new Label(fpText);
                    fp.getStyleClass().add("muted-text");
                    if (AppFonts.isAsciiOnly(fpText)) {
                        fp.getStyleClass().add("mono-text");
                    }
                    fp.setWrapText(true);
                    VBox left = new VBox(2, n, fp);
                    HBox.setHgrow(left, Priority.ALWAYS);

                    Button copy = new Button("复制");
                    copy.getStyleClass().add("btn-soft");
                    MotionEffects.attachButtonPress(copy, reduceMotion);
                    copy.setOnAction(e -> {
                        ClipboardContent cc = new ClipboardContent();
                        cc.putString(k.publicKeyContent());
                        Clipboard.getSystemClipboard().setContent(cc);
                        async.toast("已复制公钥：" + k.name());
                    });
                    HBox row = new HBox(10, left, copy);
                    row.getStyleClass().add("g-subcard");
                    row.setPadding(new Insets(10, 12, 10, 12));
                    row.setAlignment(Pos.CENTER_LEFT);
                    list.getChildren().add(row);
                }
            }
            ScrollPane sp = new ScrollPane(list);
            sp.setFitToWidth(true);
            sp.setPrefHeight(280);
            overlay.openModal("本机 ~/.ssh/ 已发现密钥 (" + keys.size() + ")", sp, null, 560);
        });
    }

    private static String readPublicKeyContent(String publicKeyPath) {
        if (publicKeyPath == null || publicKeyPath.isBlank()) {
            return "";
        }
        try {
            Path path = Path.of(publicKeyPath.trim());
            if (!Files.isRegularFile(path)) {
                return "";
            }
            return Files.readString(path, StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String nextUniqueKeyName(Path keysDir, String accountId, PlatformType platform) {
        String suffix = accountId.replace("acc-", "");
        String base = "id_ed25519_gitid_" + platform.name().toLowerCase(Locale.ROOT) + "_" + suffix;
        if (!Files.exists(keysDir.resolve(base)) && !Files.exists(keysDir.resolve(base + ".pub"))) {
            return base;
        }
        return base + "_" + UUID.randomUUID().toString().substring(0, 4);
    }

    private static void copyTextToClipboard(String content) {
        ClipboardContent cc = new ClipboardContent();
        cc.putString(content);
        Clipboard.getSystemClipboard().setContent(cc);
    }

    private int ensureHostKeySilently(String host) {
        if (host == null || host.isBlank()) {
            return 0;
        }
        try {
            return core.knownHosts().ensureHostKey(host, 22);
        } catch (Exception ignored) {
            return 0;
        }
    }

    private String formatHostTrustStatus(PlatformType platform) {
        String host = platform != null ? platform.defaultHost() : "";
        if (host == null || host.isBlank()) {
            return "主机信任：自建 Gitea 将在首次连接目标域名时自动确认";
        }
        return core.knownHosts().hasHostKey(host)
                ? "主机信任：● 已信任 " + host + "（自动维护）"
                : "主机信任：○ 首次测试或复制公钥时将自动信任 " + host;
    }

    private void refreshKnownHostManual(AccountRecord acc, Label statusLabel) {
        String host = acc.platform().defaultHost();
        if (host == null || host.isBlank()) {
            async.toast("自建 Gitea 请在首次连接目标域名时确认指纹");
            return;
        }
        async.run("正在探测并更新 " + host + " 主机指纹...", () -> {
            List<String> keys = core.knownHosts().probeHostKeys(host, 22);
            if (!keys.isEmpty()) {
                core.knownHosts().appendConfirmedHostKeys(keys);
            }
            return keys.size();
        }, count -> {
            if (statusLabel != null) {
                statusLabel.setText(formatHostTrustStatus(acc.platform()));
            }
            async.toast("已将 " + host + " 的 " + count + " 条主机指纹更新到 known_hosts");
        });
    }

    private static char[] trimSecret(char[] raw) {
        if (raw == null || raw.length == 0) {
            return new char[0];
        }
        try {
            return new String(raw).trim().toCharArray();
        } finally {
            Arrays.fill(raw, '\0');
        }
    }

    private static String platformShort(PlatformType p) {
        return switch (p) {
            case GITHUB -> "GH";
            case GITEE -> "GE";
            case GITCODE -> "GC";
            case GITLAB -> "GL";
            case GITEA -> "GA";
        };
    }

    private static String platformColor(PlatformType p) {
        return Map.of(
                PlatformType.GITHUB, "-app-text",
                PlatformType.GITEE, "#EF4444",
                PlatformType.GITCODE, "#3B82F6",
                PlatformType.GITLAB, "#F59E0B",
                PlatformType.GITEA, "#10B981"
        ).getOrDefault(p, "-app-accent");
    }
}
