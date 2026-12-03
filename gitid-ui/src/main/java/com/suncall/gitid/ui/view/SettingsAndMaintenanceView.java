package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.EnvironmentSummary;
import com.suncall.gitid.core.model.UninstallMode;
import com.suncall.gitid.core.model.UninstallPreview;
import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.update.UpdateCheckResult;
import com.suncall.gitid.ui.component.AppFonts;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.BrandAssets;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import com.suncall.gitid.ui.component.SystemAppearanceDetector;
import com.suncall.gitid.ui.component.ToggleSwitch;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ScaleTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.ImageView;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import javafx.util.StringConverter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Prototype Page 8: System Settings with 3:9 category split, 5 visual swatch theme cards,
 * follow-system appearance configuration, environment summary, and dual-mode uninstall wizard.
 */
public final class SettingsAndMaintenanceView extends VBox {

    private final GitIdCoreService core;
    private final AsyncRunner async;
    private final OverlayHost overlay;
    private final BooleanSupplier reduceMotion;
    private final Supplier<UserPreferences> prefsSupplier;
    private final Consumer<UserPreferences> applyPrefsCallback;
    private final Consumer<Boolean> beginnerModeCallback;
    private final Runnable onThemeChangedVisualWave;
    private final Consumer<String> openUrl;
    private final Runnable exitApp;

    private final Map<String, Button> catButtons = new LinkedHashMap<>();
    private final List<String> catOrder = new ArrayList<>();
    private final Region catLiquidPill = new Region();
    private String currentCatKey = "";
    private Timeline catPillAnim;
    private boolean catPillInitialized = false;
    private final Map<String, VBox> themeCards = new LinkedHashMap<>();
    private final Map<String, Label> themeChecks = new LinkedHashMap<>();
    private final StackPane detailHost = new StackPane();

    private final ToggleSwitch followSystemSwitch;
    private final VBox followConfigPane = new VBox(12);
    private final ComboBox<String> dayThemeBox;
    private final ComboBox<String> nightThemeBox;
    private final Label followStatusBadge = new Label();
    private final ToggleSwitch reduceMotionSwitch;
    private final ToggleSwitch beginnerSwitch;

    private final CheckBox cleanManagedInKeepCheck = new CheckBox("仅卸载保留数据时，也同时移除 ~/.ssh/config 托管块与保护锁");
    private final Label uninstallPreviewLabel = new Label();
    private final VBox envGridHost = new VBox(12);

    private ComboBox<String> updateChannelBox;
    private ToggleSwitch autoCheckUpdateSwitch;
    private Label skippedInfoLabel;
    private Label updateStatusBadge;
    private Label updateSummaryLabel;
    private VBox changelogBox;
    private VBox updateResultCard;
    private Button openUpdateModalBtn;
    private UpdateCheckResult latestCheckResult;
    private ImageView brandLogoView;

    public SettingsAndMaintenanceView(
            GitIdCoreService core,
            AsyncRunner async,
            OverlayHost overlay,
            BooleanSupplier reduceMotion,
            Supplier<UserPreferences> prefsSupplier,
            Consumer<UserPreferences> applyPrefsCallback,
            boolean initialBeginnerMode,
            Consumer<Boolean> beginnerModeCallback,
            Runnable onThemeChangedVisualWave,
            Consumer<String> openUrl,
            Runnable exitApp) {
        this.core = core;
        this.async = async;
        this.overlay = overlay;
        this.reduceMotion = reduceMotion;
        this.prefsSupplier = prefsSupplier;
        this.applyPrefsCallback = applyPrefsCallback;
        this.beginnerModeCallback = beginnerModeCallback;
        this.onThemeChangedVisualWave = onThemeChangedVisualWave;
        this.openUrl = openUrl;
        this.exitApp = exitApp;

        UserPreferences p = prefsSupplier.get();
        this.followSystemSwitch = new ToggleSwitch("", p.followSystem());
        this.dayThemeBox = createThemeCombo("不设置（默认：日出来电）");
        dayThemeBox.setValue(p.systemDayTheme());
        MotionEffects.enhanceComboBox(dayThemeBox, reduceMotion);
        this.nightThemeBox = createThemeCombo("不设置（默认：月出来电）");
        nightThemeBox.setValue(p.systemNightTheme());
        MotionEffects.enhanceComboBox(nightThemeBox, reduceMotion);
        this.reduceMotionSwitch = new ToggleSwitch("", p.reduceMotion());
        this.beginnerSwitch = new ToggleSwitch("", initialBeginnerMode);

        wirePreferenceHandlers();

        VBox generalPanel = buildGeneralPanel();
        VBox localPanel = buildLocalEnvPanel();
        VBox guardPanel = buildGuardPanel();
        VBox updatesPanel = buildUpdatesPanel();
        VBox uninstallPanel = buildUninstallPanel();

        StackPane leftMenu = buildCategoryMenu(generalPanel, localPanel, guardPanel, updatesPanel, uninstallPanel);
        detailHost.setAlignment(Pos.TOP_LEFT);
        detailHost.getChildren().setAll(generalPanel);
        detailHost.getStyleClass().add("g-card");
        detailHost.setPadding(new Insets(20));

        GridPane split = new GridPane();
        split.setHgap(16);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setMinWidth(176);
        c1.setPrefWidth(184);
        c1.setMaxWidth(196);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setHgrow(Priority.ALWAYS);
        c2.setMinWidth(420);
        split.getColumnConstraints().addAll(c1, c2);
        split.add(leftMenu, 0, 0);
        split.add(detailHost, 1, 0);

        VBox content = new VBox(16, buildHeader(), split);
        content.setPadding(new Insets(2));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().add(scroll);

        syncThemeSelectionVisuals();
        refreshEnvPanel();
        refreshUninstallPreview(UninstallMode.KEEP_LOCAL_DATA);
    }

    private HBox buildHeader() {
        Label title = new Label("系统设置");
        title.getStyleClass().add("page-title");
        Label sub = new Label("切换 日出来电 / 月出来电 / 极夜蓝 / 暮云灰 / 晴空白 主题、跟随系统与减弱动效，所有偏好实时保存");
        sub.getStyleClass().add("muted-text");
        return new HBox(new VBox(3, title, sub));
    }

    private StackPane buildCategoryMenu(VBox pGeneral, VBox pLocal, VBox pGuard, VBox pUpdates, VBox pUninstall) {
        catLiquidPill.getStyleClass().add("nav-liquid-pill");
        catLiquidPill.setManaged(false);
        catLiquidPill.setMouseTransparent(true);

        VBox menu = new VBox(6);
        addCat(menu, "general", "通用与主题外观", pGeneral);
        addCat(menu, "local", "本机环境与部署", pLocal);
        addCat(menu, "guard", "安全与防错保护", pGuard);
        addCat(menu, "updates", "版本与远程更新", pUpdates);
        addCat(menu, "uninstall", "干净清理与卸载", pUninstall);

        StackPane wrap = new StackPane(catLiquidPill, menu);
        wrap.setAlignment(Pos.TOP_LEFT);
        menu.widthProperty().addListener((obs, ov, nv) ->
                Platform.runLater(() -> {
                    if (!catPillInitialized) {
                        moveCatPill(currentCatKey, false);
                    } else if (catPillAnim == null || catPillAnim.getStatus() != Animation.Status.RUNNING) {
                        Button target = catButtons.get(currentCatKey);
                        if (target != null && target.getWidth() > 0 && target.getHeight() > 0) {
                            catLiquidPill.resize(target.getWidth(), target.getHeight());
                        }
                    }
                }));
        wrap.sceneProperty().addListener((obs, ov, nv) -> {
            if (nv != null) {
                Platform.runLater(() -> moveCatPill(currentCatKey, false));
            }
        });

        selectCat("general", false);
        return wrap;
    }

    private void addCat(VBox container, String key, String label, VBox panel) {
        Button b = new Button(label);
        b.getStyleClass().addAll("nav-item", "settings-cat-item");
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> {
            if (key.equals(currentCatKey)) {
                return;
            }
            int fromIdx = catOrder.indexOf(currentCatKey);
            int toIdx = catOrder.indexOf(key);
            int dir = (fromIdx < 0 || toIdx >= fromIdx) ? 1 : -1;
            selectCat(key, true);
            detailHost.getChildren().setAll(panel);
            MotionEffects.playDirectionalSwitch(panel, dir, reduceMotion);
        });
        MotionEffects.attachButtonPress(b, reduceMotion);
        catOrder.add(key);
        catButtons.put(key, b);
        container.getChildren().add(b);
    }

    private void selectCat(String key, boolean animate) {
        this.currentCatKey = key;
        catButtons.forEach((k, b) -> {
            b.getStyleClass().remove("nav-item-active");
            if (k.equals(key)) {
                b.getStyleClass().add("nav-item-active");
            }
        });
        Platform.runLater(() -> moveCatPill(key, animate));
    }

    private void moveCatPill(String key, boolean animate) {
        Button target = catButtons.get(key);
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) {
            return;
        }
        double x = target.getLayoutX();
        double y = target.getLayoutY();
        double w = target.getWidth();
        double h = target.getHeight();
        if (catPillAnim != null) {
            catPillAnim.stop();
        }
        if (!catPillInitialized || !animate || reduceMotion.getAsBoolean()) {
            catLiquidPill.resizeRelocate(x, y, w, h);
            catPillInitialized = true;
            return;
        }
        catLiquidPill.resizeRelocate(x, catLiquidPill.getLayoutY(), w, h);
        catPillAnim = new Timeline(new KeyFrame(Duration.millis(260),
                new KeyValue(catLiquidPill.layoutYProperty(), y, MotionEffects.SPRING)));
        catPillAnim.play();
    }

    private VBox buildGeneralPanel() {
        Label h1 = new Label("主题外观与配色风格");
        h1.getStyleClass().add("section-title");
        Label d1 = new Label("主打「日出来电」（默认）与「月出来电」，保留 极夜蓝 / 暮云灰 / 晴空白，支持手动切换或开启跟随系统");
        d1.getStyleClass().add("muted-text");
        d1.setWrapText(true);

        GridPane swatchGrid = new GridPane();
        swatchGrid.setHgap(10);
        for (int i = 0; i < 5; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(20);
            swatchGrid.getColumnConstraints().add(cc);
        }
        swatchGrid.add(themeSwatch("suncall", "日出来电", "主站默认 · 日出橙", "#FFFDF9", "#141416", "#71717A",
                "linear-gradient(from 0% 0% to 100% 100%, #FF5E36 0%, #FF8C42 52%, #FF6B8B 100%)"), 0, 0);
        swatchGrid.add(themeSwatch("mooncall", "月出来电", "深邃午夜 · 月出光", "#090B11", "#F7F7F9", "#A1A1AA",
                "linear-gradient(from 0% 0% to 100% 100%, #FF5E36 0%, #FF8C42 52%, #FF6B8B 100%)"), 1, 0);
        swatchGrid.add(themeSwatch("dark", "极夜蓝", "深邃夜蓝 · 电光蓝", "#0B0E14", "#E6EDF3", "#8B949E", "#3B82F6"), 2, 0);
        swatchGrid.add(themeSwatch("gray", "暮云灰", "JetBrains 中性灰", "#1E1F22", "#DFE1E5", "#9DA0A8", "#3B82F6"), 3, 0);
        swatchGrid.add(themeSwatch("light", "晴空白", "纯净高对比亮白", "#F4F6F9", "#1C2128", "#57606A", "#3B82F6"), 4, 0);

        // Follow System Card
        Label fsTitle = new Label("跟随系统外观");
        fsTitle.getStyleClass().add("card-title");
        Label fsSub = new Label("可分别指定系统「白天 / 黑夜」使用的任意主题，也可只选其一；未设置的一侧自动使用默认（白天日出来电 / 黑夜月出来电）");
        fsSub.getStyleClass().add("muted-text");
        fsSub.setWrapText(true);
        VBox fsLeft = new VBox(2, fsTitle, fsSub);
        HBox.setHgrow(fsLeft, Priority.ALWAYS);
        HBox fsHeader = new HBox(12, fsLeft, followSystemSwitch);
        fsHeader.setAlignment(Pos.CENTER_LEFT);

        followStatusBadge.getStyleClass().add("badge-soft");
        HBox pickers = new HBox(12,
                new VBox(4, muted("系统白天（浅色）时使用"), dayThemeBox),
                new VBox(4, muted("系统黑夜（深色）时使用"), nightThemeBox));
        HBox statusRow = new HBox(10, followStatusBadge);
        statusRow.setAlignment(Pos.CENTER_RIGHT);
        followConfigPane.getChildren().setAll(pickers, statusRow);
        followConfigPane.setPadding(new Insets(8, 0, 0, 0));

        VBox followCard = new VBox(10, fsHeader, followConfigPane);
        followCard.getStyleClass().add("g-subcard");
        followCard.setPadding(new Insets(14));

        // Motion & Beginner Mode rows
        HBox motionRow = toggleRow("是否减弱动效",
                "开启后关闭主题光波与弹簧位移过渡，切换为极简响应", reduceMotionSwitch);
        HBox beginnerRow = toggleRow("小白人话界面模式",
                "开启后自动收起仓库/SSH 底层技术参数，只保留简洁直观按钮", beginnerSwitch);

        Button resetBtn = new Button("恢复默认（含重现新手引导）");
        resetBtn.getStyleClass().add("btn-soft");
        resetBtn.setOnAction(e -> {
            try {
                UserPreferences reset = core.resetPreferences();
                applyPrefsCallback.accept(reset);
                syncThemeSelectionVisuals();
                async.toast("已恢复默认「日出来电」主题与新手引导");
            } catch (IOException ex) {
                async.showInfo("重置失败", ex.getMessage());
            }
        });
        MotionEffects.attachButtonPress(resetBtn, reduceMotion);
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox bottomLine = new HBox(10, muted("✓ 当前外观偏好与新手引导进度已实时保存至本地 preferences.json"), sp, resetBtn);
        bottomLine.setAlignment(Pos.CENTER_LEFT);

        return new VBox(14, h1, d1, swatchGrid, followCard, motionRow, beginnerRow, bottomLine);
    }

    private VBox themeSwatch(
            String id,
            String name,
            String desc,
            String bgHex,
            String fgHex,
            String mutedHex,
            String barFill) {
        Label titleLbl = new Label(name);
        titleLbl.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: " + fgHex + ";");
        Label checkLbl = new Label("✓ 已选");
        checkLbl.setStyle("-fx-font-size: 10px; -fx-font-weight: bold; -fx-text-fill: #FFFFFF; -fx-background-color: "
                + barFill + "; -fx-background-radius: 6; -fx-padding: 2 6 2 6;");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(4, titleLbl, sp, checkLbl);
        top.setAlignment(Pos.CENTER_LEFT);

        Region bar = new Region();
        bar.setPrefHeight(20);
        bar.setMinHeight(20);
        bar.setStyle("-fx-background-color: " + barFill + "; -fx-background-radius: 8;");

        Label descLbl = new Label(desc);
        descLbl.setStyle("-fx-font-size: 11px; -fx-text-fill: " + mutedHex + ";");
        descLbl.setWrapText(true);

        VBox card = new VBox(8, top, bar, descLbl);
        card.getStyleClass().add("theme-card");
        card.setStyle("-fx-background-color: " + bgHex + ";");
        card.setOnMouseClicked(e -> {
            if (onThemeChangedVisualWave != null) {
                onThemeChangedVisualWave.run();
            }
            saveAndApply(prefsSupplier.get()
                    .withFollowSystem(false, prefsSupplier.get().systemDayTheme(), prefsSupplier.get().systemNightTheme())
                    .withTheme(id));
        });
        MotionEffects.attachCardHover(card, reduceMotion);
        themeCards.put(id, card);
        themeChecks.put(id, checkLbl);
        return card;
    }

    private VBox buildLocalEnvPanel() {
        Label h = new Label("本机环境与本地部署（开源拉下即用，路径自动探测）");
        h.getStyleClass().add("section-title");
        return new VBox(14, h, envGridHost);
    }

    private void refreshEnvPanel() {
        async.run("正在探测本机运行环境...", () -> core.environmentSummary(), (EnvironmentSummary s) -> {
            envGridHost.getChildren().clear();
            GridPane grid = new GridPane();
            grid.setHgap(12);
            grid.setVgap(12);
            ColumnConstraints c1 = new ColumnConstraints();
            c1.setPercentWidth(50);
            ColumnConstraints c2 = new ColumnConstraints();
            c2.setPercentWidth(50);
            grid.getColumnConstraints().addAll(c1, c2);

            grid.add(envTile("系统与平台", s.osName() + " (" + s.osArch() + ") · " + s.osCompatibilityNote()), 0, 0);
            grid.add(envTile("Git / SSH 工具链", s.gitVersion() + " · " + s.sshVersion()), 1, 0);
            grid.add(envTile("本机数据与快照目录", s.dataDir()), 0, 1);
            grid.add(envTile("系统密码保险箱", s.credentialBackend()
                    + (s.credentialDegradedMode() ? "（降级文件模式）" : "（原生可用）")), 1, 1);
            envGridHost.getChildren().add(grid);
            MotionEffects.playContentRefresh(grid, reduceMotion);
        });
    }

    private VBox envTile(String label, String value) {
        Label l = muted(label);
        Label v = new Label(value);
        v.getStyleClass().add("body-text");
        if (AppFonts.isAsciiOnly(value)) {
            v.getStyleClass().add("mono-text");
        }
        v.setWrapText(true);
        VBox box = new VBox(4, l, v);
        box.getStyleClass().add("g-subcard");
        box.setPadding(new Insets(12));
        return box;
    }

    private VBox buildGuardPanel() {
        Label h = new Label("安全与防错保护说明");
        h.getStyleClass().add("section-title");
        VBox c1 = envTile("全局配置零污染", "所有项目绑定仅写入仓库本地 git config (--local)，绝不覆盖用户全局 --global 身份。");
        VBox c2 = envTile("SSH IdentityAgent 强制隔离", "~/.ssh/config 托管块均显式声明 IdentityAgent none 与 IdentitiesOnly yes，根治密钥串用。");
        VBox c3 = envTile("每次写入自动留快照", "改写 ~/.ssh/config、known_hosts 或安装保护锁前均先存档备份，可在「撤销与快照」一键回滚。");
        return new VBox(12, h, c1, c2, c3);
    }

    private VBox buildUpdatesPanel() {
        UserPreferences p = prefsSupplier.get();

        Label h = new Label("版本检测与远程更新（支持可选跳过与安全强制更新）");
        h.getStyleClass().add("section-title");

        Label curVer = new Label("当前运行版本：v" + core.currentAppVersion() + " · 平台：" + core.currentPlatformKey());
        curVer.getStyleClass().add("card-title");

        updateStatusBadge = new Label("待检测");
        updateStatusBadge.getStyleClass().add("badge-muted");

        Button changelogBtn = new Button("查看更新日志");
        changelogBtn.getStyleClass().add("btn-card");
        changelogBtn.setOnAction(e -> UpdateModalHelper.showChangelogDialog(core, overlay, this::triggerManualUpdateCheck));
        MotionEffects.attachButtonPress(changelogBtn, reduceMotion);

        Button checkBtn = new Button("立即检查更新");
        checkBtn.getStyleClass().add("btn-accent");
        checkBtn.setOnAction(e -> triggerManualUpdateCheck());
        MotionEffects.attachButtonPress(checkBtn, reduceMotion);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox topCard = new HBox(10,
                new VBox(4, curVer, muted("更新源由软件内置自动调度，支持可选更新、跳过版本及安全强制更新")),
                sp, updateStatusBadge, changelogBtn, checkBtn);
        topCard.getStyleClass().add("g-subcard");
        topCard.setPadding(new Insets(14));
        topCard.setAlignment(Pos.CENTER_LEFT);

        updateChannelBox = createUpdateChannelCombo();
        updateChannelBox.setValue(p.updateChannel());
        updateChannelBox.setOnAction(e -> saveUpdatePreferences(true));
        MotionEffects.enhanceComboBox(updateChannelBox, reduceMotion);

        autoCheckUpdateSwitch = new ToggleSwitch("启动时自动检测新版本", p.isAutoCheckUpdatesEnabled());
        autoCheckUpdateSwitch.setReduceMotion(p.reduceMotion());
        autoCheckUpdateSwitch.setOnChanged(val -> saveUpdatePreferences(true));

        skippedInfoLabel = new Label();
        skippedInfoLabel.getStyleClass().add("muted-text");
        updateSkippedLabelText(p);

        Button clearSkipBtn = new Button("清除跳过记录");
        clearSkipBtn.getStyleClass().add("btn-sub");
        clearSkipBtn.setOnAction(e -> {
            try {
                UserPreferences updated = core.clearSkippedVersion();
                applyPrefsCallback.accept(updated);
                updateSkippedLabelText(updated);
                async.toast("已清除跳过版本记录");
            } catch (IOException ex) {
                async.showInfo("操作失败", ex.getMessage());
            }
        });
        MotionEffects.attachButtonPress(clearSkipBtn, reduceMotion);

        HBox channelRow = new HBox(12, new Label("下载线路:"), updateChannelBox, autoCheckUpdateSwitch);
        channelRow.setAlignment(Pos.CENTER_LEFT);

        Region sp2 = new Region();
        HBox.setHgrow(sp2, Priority.ALWAYS);
        HBox skipRow = new HBox(10, skippedInfoLabel, sp2, clearSkipBtn);
        skipRow.setAlignment(Pos.CENTER_LEFT);

        VBox cfgCard = new VBox(12, channelRow, skipRow);
        cfgCard.getStyleClass().add("g-subcard");
        cfgCard.setPadding(new Insets(14));

        updateSummaryLabel = new Label("点击上方「立即检查更新」查看远程发布状态与更新日志。");
        updateSummaryLabel.getStyleClass().add("body-text");
        updateSummaryLabel.setWrapText(true);

        changelogBox = new VBox(6);
        openUpdateModalBtn = new Button("下载并查看完整更新操作");
        openUpdateModalBtn.getStyleClass().add("btn-accent");
        openUpdateModalBtn.setVisible(false);
        openUpdateModalBtn.setManaged(false);
        openUpdateModalBtn.setOnAction(e -> {
            if (latestCheckResult != null) {
                UpdateModalHelper.showUpdateDialog(core, async, overlay, latestCheckResult,
                        nextPrefs -> {
                            applyPrefsCallback.accept(nextPrefs);
                            updateSkippedLabelText(nextPrefs);
                        },
                        openUrl, exitApp);
            }
        });
        MotionEffects.attachButtonPress(openUpdateModalBtn, reduceMotion);

        updateResultCard = new VBox(10, updateSummaryLabel, changelogBox, openUpdateModalBtn);
        updateResultCard.getStyleClass().add("g-subcard");
        updateResultCard.setPadding(new Insets(14));

        brandLogoView = new ImageView(BrandAssets.brandLogo(
                Locale.SIMPLIFIED_CHINESE, BrandAssets.isDarkTheme(p.resolveEffectiveTheme(SystemAppearanceDetector.isSystemDarkMode()))));
        brandLogoView.setFitHeight(42);
        brandLogoView.setPreserveRatio(true);
        brandLogoView.setSmooth(true);

        Label brandTitle = new Label("出品：" + BrandAssets.BRAND_CN + " · " + BrandAssets.BRAND_EN);
        brandTitle.getStyleClass().add("card-title");
        Label brandSub = muted("纯本地开发工具 · Apache License 2.0 开源维护 · " + BrandAssets.WEBSITE_DISPLAY);

        Button siteBtn = new Button("访问官网 " + BrandAssets.WEBSITE_DISPLAY + " ↗");
        siteBtn.getStyleClass().add("btn-soft");
        siteBtn.setOnAction(e -> openUrl.accept(BrandAssets.WEBSITE_URL));
        MotionEffects.attachButtonPress(siteBtn, reduceMotion);

        Region sp3 = new Region();
        HBox.setHgrow(sp3, Priority.ALWAYS);
        HBox brandCard = new HBox(14, brandLogoView, new VBox(3, brandTitle, brandSub), sp3, siteBtn);
        brandCard.getStyleClass().add("g-subcard");
        brandCard.setPadding(new Insets(14));
        brandCard.setAlignment(Pos.CENTER_LEFT);

        return new VBox(12, h, topCard, cfgCard, updateResultCard, brandCard);
    }

    private void saveUpdatePreferences(boolean showToast) {
        UserPreferences cur = prefsSupplier.get();
        UserPreferences next = cur.withUpdateSettings(
                updateChannelBox.getValue(),
                autoCheckUpdateSwitch.isSelected(),
                cur.skippedVersion(),
                cur.giteeUpdateSource(),
                cur.githubUpdateSource());
        saveAndApply(next);
        updateSkippedLabelText(next);
        if (showToast) {
            async.toast("已保存版本更新偏好");
        }
    }

    private void triggerManualUpdateCheck() {
        updateStatusBadge.setText("检查中…");
        async.run("正在连接远程仓库检查新版本...", () -> core.checkForUpdates(true), this::renderUpdateCheckResult);
    }

    public void renderUpdateCheckResult(UpdateCheckResult res) {
        this.latestCheckResult = res;
        if (updateStatusBadge == null) {
            return;
        }
        updateStatusBadge.getStyleClass().removeAll("badge-muted", "badge-ok", "badge-accent", "badge-warn", "badge-danger");
        switch (res.status()) {
            case UP_TO_DATE -> {
                updateStatusBadge.setText("已是最新");
                updateStatusBadge.getStyleClass().add("badge-ok");
            }
            case OPTIONAL_UPDATE, SKIPPED_VERSION -> {
                updateStatusBadge.setText("发现新版本 v" + res.latestVersion());
                updateStatusBadge.getStyleClass().add("badge-accent");
            }
            case FORCE_UPDATE -> {
                updateStatusBadge.setText("必须强制更新");
                updateStatusBadge.getStyleClass().add("badge-danger");
            }
            case NOT_CONFIGURED -> {
                updateStatusBadge.setText("未配置源");
                updateStatusBadge.getStyleClass().add("badge-warn");
            }
            case CHECK_FAILED -> {
                updateStatusBadge.setText("检查失败");
                updateStatusBadge.getStyleClass().add("badge-warn");
            }
        }

        StringBuilder summary = new StringBuilder(res.message());
        if (!res.sourceUsed().isBlank()) {
            summary.append("\n命中更新源：").append(res.sourceUsed());
        }
        if (!res.releaseDate().isBlank()) {
            summary.append("  |  发布日期：").append(res.releaseDate());
        }
        updateSummaryLabel.setText(summary.toString());

        changelogBox.getChildren().clear();
        if (!res.changelog().isEmpty()) {
            Label logTitle = new Label("更新日志（v" + res.latestVersion() + "）：");
            logTitle.getStyleClass().add("card-title");
            changelogBox.getChildren().add(logTitle);
            for (String item : res.changelog()) {
                Label l = new Label("• " + item);
                l.getStyleClass().add("muted-text");
                l.setWrapText(true);
                changelogBox.getChildren().add(l);
            }
        }

        boolean canUpdate = res.status() == UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE
                || res.status() == UpdateCheckResult.UpdateStatus.SKIPPED_VERSION
                || res.status() == UpdateCheckResult.UpdateStatus.FORCE_UPDATE;
        openUpdateModalBtn.setVisible(canUpdate);
        openUpdateModalBtn.setManaged(canUpdate);
        if (updateResultCard != null) {
            MotionEffects.playContentRefresh(updateResultCard, reduceMotion);
        }
        MotionEffects.playStaggeredEnter(changelogBox.getChildren(), reduceMotion);

        if (res.status() == UpdateCheckResult.UpdateStatus.FORCE_UPDATE) {
            UpdateModalHelper.showUpdateDialog(core, async, overlay, res,
                    nextPrefs -> {
                        applyPrefsCallback.accept(nextPrefs);
                        updateSkippedLabelText(nextPrefs);
                    },
                    openUrl, exitApp);
        }
    }

    private void updateSkippedLabelText(UserPreferences p) {
        if (skippedInfoLabel != null) {
            skippedInfoLabel.setText(p.skippedVersion().isBlank()
                    ? "当前未跳过任何版本"
                    : "已跳过版本：v" + p.skippedVersion());
        }
    }

    private static ComboBox<String> createUpdateChannelCombo() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("auto", "自动优选（国内 Gitee 优先，失败切 GitHub）");
        labels.put("gitee", "仅国内节点（Gitee）");
        labels.put("github", "仅国际节点（GitHub）");
        ComboBox<String> box = new ComboBox<>();
        box.getItems().addAll(labels.keySet());
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(String k) {
                return labels.getOrDefault(k == null ? "auto" : k, k);
            }

            @Override
            public String fromString(String s) {
                return "auto";
            }
        });
        return box;
    }

    private VBox buildUninstallPanel() {
        Label h = new Label("干净清理与安全卸载（双模式）");
        h.getStyleClass().add("section-title");

        uninstallPreviewLabel.getStyleClass().add("g-subcard");
        uninstallPreviewLabel.setPadding(new Insets(14));
        uninstallPreviewLabel.setWrapText(true);
        uninstallPreviewLabel.setMaxWidth(Double.MAX_VALUE);

        Button pKeep = new Button("预览「保留数据」模式");
        pKeep.getStyleClass().add("btn-card");
        pKeep.setOnAction(e -> refreshUninstallPreview(UninstallMode.KEEP_LOCAL_DATA));
        MotionEffects.attachButtonPress(pKeep, reduceMotion);

        Button pPurge = new Button("预览「彻底清除」模式");
        pPurge.getStyleClass().add("btn-card");
        pPurge.setOnAction(e -> refreshUninstallPreview(UninstallMode.PURGE_ALL_DATA));
        MotionEffects.attachButtonPress(pPurge, reduceMotion);

        Button execKeep = new Button("清理托管并保留本地数据");
        execKeep.getStyleClass().add("btn-soft");
        execKeep.setOnAction(e -> confirmUninstall(UninstallMode.KEEP_LOCAL_DATA));
        MotionEffects.attachButtonPress(execKeep, reduceMotion);

        Button execPurge = new Button("彻底清除全部数据（恢复安装前状态）");
        execPurge.getStyleClass().add("btn-danger-solid");
        execPurge.setOnAction(e -> confirmUninstall(UninstallMode.PURGE_ALL_DATA));
        MotionEffects.attachButtonPress(execPurge, reduceMotion);

        return new VBox(12, h, cleanManagedInKeepCheck,
                new HBox(10, pKeep, pPurge),
                uninstallPreviewLabel,
                new HBox(10, execKeep, execPurge));
    }

    private void refreshUninstallPreview(UninstallMode mode) {
        UninstallPreview p = core.previewUninstall(mode);
        StringBuilder sb = new StringBuilder();
        sb.append("模式：").append(mode == UninstallMode.KEEP_LOCAL_DATA ? "仅卸载保留本地数据" : "彻底卸载清除")
                .append("\n说明：").append(p.summary());
        if (!p.preservedPaths().isEmpty()) {
            sb.append("\n保留路径：").append(String.join("；", p.preservedPaths()));
        }
        if (!p.removedPaths().isEmpty()) {
            sb.append("\n将删除目录：").append(String.join("；", p.removedPaths()));
        }
        if (!p.managedTargetsToClean().isEmpty()) {
            sb.append("\n清理清单：").append(String.join("；", p.managedTargetsToClean()));
        }
        uninstallPreviewLabel.setText(sb.toString());
        MotionEffects.playContentRefresh(uninstallPreviewLabel, reduceMotion);
    }

    private void confirmUninstall(UninstallMode mode) {
        UninstallPreview preview = core.previewUninstall(mode);
        overlay.showConfirm(
                "确认执行清理操作",
                mode == UninstallMode.PURGE_ALL_DATA
                        ? "⚠️ 将彻底清除全部本地数据、凭据、SSH 托管块与保护锁，且不可撤销！"
                        : "确认按「保留本地数据」模式处理托管配置？",
                preview.summary(),
                mode == UninstallMode.PURGE_ALL_DATA ? "彻底清除" : "确认执行",
                mode == UninstallMode.PURGE_ALL_DATA,
                () -> async.run("正在执行卸载清理...", () ->
                        core.executeUninstall(mode, cleanManagedInKeepCheck.isSelected()),
                        report -> {
                            refreshUninstallPreview(mode);
                            overlay.showInfo("清理完成", report.summary());
                        }));
    }

    public void syncThemeSelectionVisuals() {
        UserPreferences p = prefsSupplier.get();
        followSystemSwitch.setSelected(p.followSystem());
        followSystemSwitch.setReduceMotion(p.reduceMotion());
        reduceMotionSwitch.setSelected(p.reduceMotion());
        reduceMotionSwitch.setReduceMotion(p.reduceMotion());
        beginnerSwitch.setReduceMotion(p.reduceMotion());
        if (autoCheckUpdateSwitch != null) {
            autoCheckUpdateSwitch.setReduceMotion(p.reduceMotion());
        }
        dayThemeBox.setValue(p.systemDayTheme());
        nightThemeBox.setValue(p.systemNightTheme());

        MotionEffects.setAnimatedVisibility(followConfigPane, p.followSystem(), reduceMotion);

        boolean osDark = SystemAppearanceDetector.isSystemDarkMode();
        String eff = p.resolveEffectiveTheme(osDark);
        String nextBadgeText = "系统当前：" + (osDark ? "🌙 深色" : "☀️ 浅色") + " · 生效主题：" + themeLabel(eff);
        if (!nextBadgeText.equals(followStatusBadge.getText())) {
            followStatusBadge.setText(nextBadgeText);
            MotionEffects.playContentRefresh(followStatusBadge, reduceMotion);
        }
        if (brandLogoView != null) {
            brandLogoView.setImage(BrandAssets.brandLogo(Locale.SIMPLIFIED_CHINESE, BrandAssets.isDarkTheme(eff)));
        }

        themeCards.forEach((id, card) -> {
            card.getStyleClass().remove("theme-card-selected");
            Label chk = themeChecks.get(id);
            boolean selected = !p.followSystem() && id.equals(p.theme());
            if (selected) {
                card.getStyleClass().add("theme-card-selected");
            }
            if (chk != null) {
                boolean wasVisible = chk.isVisible();
                chk.setVisible(selected);
                if (selected && !wasVisible && chk.getScene() != null && !reduceMotion.getAsBoolean()) {
                    chk.setScaleX(0.7);
                    chk.setScaleY(0.7);
                    ScaleTransition st = new ScaleTransition(Duration.millis(200), chk);
                    st.setInterpolator(MotionEffects.SPRING);
                    st.setToX(1.0);
                    st.setToY(1.0);
                    st.play();
                } else {
                    chk.setScaleX(1.0);
                    chk.setScaleY(1.0);
                }
            }
        });
    }

    private void wirePreferenceHandlers() {
        followSystemSwitch.setOnChanged(val -> {
            if (onThemeChangedVisualWave != null) {
                onThemeChangedVisualWave.run();
            }
            saveAndApply(prefsSupplier.get().withFollowSystem(val, dayThemeBox.getValue(), nightThemeBox.getValue()));
        });
        dayThemeBox.setOnAction(e -> saveAndApply(
                prefsSupplier.get().withFollowSystem(followSystemSwitch.isSelected(), dayThemeBox.getValue(), nightThemeBox.getValue())));
        nightThemeBox.setOnAction(e -> saveAndApply(
                prefsSupplier.get().withFollowSystem(followSystemSwitch.isSelected(), dayThemeBox.getValue(), nightThemeBox.getValue())));
        reduceMotionSwitch.setOnChanged(val -> saveAndApply(prefsSupplier.get().withReduceMotion(val)));
        beginnerSwitch.setOnChanged(beginnerModeCallback);
    }

    private void saveAndApply(UserPreferences next) {
        try {
            UserPreferences saved = core.updatePreferences(next);
            applyPrefsCallback.accept(saved);
            syncThemeSelectionVisuals();
        } catch (IOException e) {
            async.showInfo("保存偏好失败", e.getMessage());
        }
    }

    private static HBox toggleRow(String title, String sub, ToggleSwitch sw) {
        Label t = new Label(title);
        t.getStyleClass().add("card-title");
        Label s = muted(sub);
        VBox left = new VBox(2, t, s);
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox row = new HBox(12, left, sw);
        row.getStyleClass().add("g-subcard");
        row.setPadding(new Insets(12));
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static Label muted(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted-text");
        return l;
    }

    private static String themeLabel(String id) {
        return switch (id) {
            case "mooncall" -> "月出来电";
            case "dark" -> "极夜蓝";
            case "gray" -> "暮云灰";
            case "light" -> "晴空白";
            default -> "日出来电";
        };
    }

    private static ComboBox<String> createThemeCombo(String defaultOption) {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("", defaultOption);
        labels.put("suncall", "日出来电");
        labels.put("mooncall", "月出来电");
        labels.put("dark", "极夜蓝");
        labels.put("gray", "暮云灰");
        labels.put("light", "晴空白");
        ComboBox<String> box = new ComboBox<>();
        box.getItems().addAll(labels.keySet());
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(String k) {
                return labels.getOrDefault(k == null ? "" : k, k);
            }

            @Override
            public String fromString(String s) {
                return "";
            }
        });
        return box;
    }
}
