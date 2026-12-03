package com.suncall.gitid.ui;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.EnvironmentSummary;
import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.storage.AlreadyRunningException;
import com.suncall.gitid.core.storage.AppPaths;
import com.suncall.gitid.core.update.SemVer;
import com.suncall.gitid.core.update.UpdateCheckResult;
import com.suncall.gitid.ui.component.AppFonts;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.BrandAssets;
import com.suncall.gitid.ui.component.FloatingField;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import com.suncall.gitid.ui.component.SystemAppearanceDetector;
import com.suncall.gitid.ui.component.UiIcons;
import com.suncall.gitid.ui.view.AccountsView;
import com.suncall.gitid.ui.view.DistributionAndInboxView;
import com.suncall.gitid.ui.view.GuideAndOnboardingView;
import com.suncall.gitid.ui.view.OverviewView;
import com.suncall.gitid.ui.view.ProjectsView;
import com.suncall.gitid.ui.view.SettingsAndMaintenanceView;
import com.suncall.gitid.ui.view.SnapshotsView;
import com.suncall.gitid.ui.view.UpdateModalHelper;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Full prototype-matching JavaFX 21 desktop shell for GitID Desktop (P0-11, P0-18)
 * backed by headless GitIdCoreService.
 */
public final class GitIdDesktopApp extends Application {

    private static final double SIDEBAR_EXPANDED_WIDTH = 228;
    private static final double SIDEBAR_COLLAPSED_WIDTH = 64;

    private GitIdCoreService coreService;
    private UserPreferences currentPrefs;
    private AsyncRunner asyncRunner;
    private OverlayHost overlayHost;
    private Scene scene;

    private final StackPane contentHost = new StackPane();
    private final Region themeWaveLayer = new Region();
    private final Region navLiquidPill = new Region();
    private final Map<String, Button> navButtons = new LinkedHashMap<>();
    private final List<Node> collapsibleLabels = new ArrayList<>();
    private final List<HBox> navItemRows = new ArrayList<>();
    private final List<Node> groupHeaders = new ArrayList<>();
    private final Map<String, Node> views = new LinkedHashMap<>();

    private VBox sidebar;
    private VBox envTextWrap;
    private StackPane envDotSlot;
    private HBox envCardInner;
    private Label sidebarEnvMain;
    private Label sidebarEnvSub;
    private Label sidebarVersionPrefix;
    private Label sidebarVersionNumber;
    private Label sidebarVersionHint;
    private Region sidebarVersionSpacer;
    private HBox sidebarVersionRow;
    private Button sidebarVersionBtn;
    private Label topSnapBadgeText;
    private Label topEnvSubText;
    private boolean sidebarCollapsed = false;
    private boolean beginnerMode = true;
    private boolean showingWhatsNewDialog = false;
    private String currentRoute = "overview";
    private String currentEffectiveTheme = "suncall";
    private Timeline navPillAnim;
    private Timeline sidebarAnim;
    private boolean navPillInitialized = false;
    private ImageView brandIconView;
    private Stage primaryStage;

    private OverviewView overviewView;
    private AccountsView accountsView;
    private ProjectsView projectsView;
    private DistributionAndInboxView syncView;
    private SnapshotsView auditView;
    private GuideAndOnboardingView guideView;
    private SettingsAndMaintenanceView settingsView;

    @Override
    public void start(Stage stage) {
        System.setProperty("java.net.useSystemProxies", "true");
        AppFonts.loadBundledFonts();
        this.primaryStage = stage;
        try {
            this.coreService = GitIdCoreService.open(AppPaths.resolveDefault());
            this.currentPrefs = coreService.getPreferences();
            this.sidebarCollapsed = currentPrefs.sidebarCollapsed();
        } catch (AlreadyRunningException e) {
            showStartupErrorStage(stage, "GitID Desktop 已在运行", e.getMessage());
            return;
        } catch (Exception e) {
            showStartupErrorStage(stage, "内核初始化失败", e.getMessage());
            return;
        }

        this.overlayHost = new OverlayHost(() -> currentPrefs.reduceMotion());
        this.asyncRunner = new AsyncRunner(text -> {
            if (sidebarEnvMain != null && text != null && !text.isBlank()) {
                sidebarEnvMain.setText(text);
            }
        });
        asyncRunner.bindOverlay(overlayHost);

        buildViews();

        // Ambient radial blobs behind main layout
        Pane ambientLayer = buildAmbientLayer();

        BorderPane appChrome = new BorderPane();
        appChrome.setTop(buildTopBar());
        appChrome.setLeft(buildSidebar());
        appChrome.setCenter(buildCenterArea());

        themeWaveLayer.setVisible(false);
        themeWaveLayer.setMouseTransparent(true);
        themeWaveLayer.setStyle("-fx-background-color: -app-accent-soft; -fx-background-radius: 999;");

        StackPane rootShell = new StackPane(ambientLayer, appChrome, themeWaveLayer, overlayHost);
        rootShell.getStyleClass().add("app-shell");

        this.scene = new Scene(rootShell, 1260, 790);
        applyPreferences(currentPrefs);
        registerShortcuts(scene);

        navigateTo("overview");
        refreshGlobalCounters();

        String curVer = coreService.currentAppVersion();
        String lastSeen = currentPrefs.lastSeenVersion();
        boolean shouldShowWhatsNew = lastSeen == null || lastSeen.isBlank()
                || !SemVer.parse(lastSeen).formatted().equals(curVer);
        this.showingWhatsNewDialog = shouldShowWhatsNew;

        stage.setTitle("GitID Desktop v" + curVer);
        stage.setMinWidth(980);
        stage.setMinHeight(640);
        stage.setScene(scene);
        stage.show();

        if (shouldShowWhatsNew) {
            Platform.runLater(() -> UpdateModalHelper.showWhatsNewDialog(
                    coreService,
                    overlayHost,
                    lastSeen,
                    nextPrefs -> this.currentPrefs = nextPrefs,
                    this::triggerManualUpdateCheckFromAnywhere));
        }
        triggerStartupUpdateCheck();
    }

    @Override
    public void stop() throws Exception {
        if (asyncRunner != null) {
            asyncRunner.close();
        }
        if (coreService != null) {
            coreService.close();
        }
    }

    private Pane buildAmbientLayer() {
        Circle blob1 = new Circle(260);
        blob1.getStyleClass().add("ambient-blob-1");
        blob1.setCenterX(140);
        blob1.setCenterY(80);

        Circle blob2 = new Circle(230);
        blob2.getStyleClass().add("ambient-blob-2");
        blob2.setCenterX(1080);
        blob2.setCenterY(680);

        Pane pane = new Pane(blob1, blob2);
        pane.setMouseTransparent(true);
        pane.widthProperty().addListener((o, ov, w) -> blob2.setCenterX(Math.max(500, w.doubleValue() - 120)));
        pane.heightProperty().addListener((o, ov, h) -> blob2.setCenterY(Math.max(400, h.doubleValue() - 90)));
        return pane;
    }

    private void buildViews() {
        Runnable reloadAll = () -> {
            if (overviewView != null) {
                overviewView.refresh();
            }
            if (accountsView != null) {
                accountsView.refresh();
            }
            if (projectsView != null) {
                projectsView.refresh();
            }
            if (syncView != null) {
                syncView.refresh();
            }
            if (auditView != null) {
                auditView.refresh();
            }
            refreshGlobalCounters();
        };

        Runnable openGuide = () -> navigateTo("guide");

        accountsView = new AccountsView(coreService, asyncRunner, overlayHost,
                () -> currentPrefs.reduceMotion(), reloadAll);
        projectsView = new ProjectsView(coreService, asyncRunner, overlayHost,
                () -> currentPrefs.reduceMotion(), reloadAll);
        syncView = new DistributionAndInboxView(coreService, asyncRunner, overlayHost,
                () -> currentPrefs.reduceMotion(), reloadAll,
                url -> getHostServices().showDocument(url));
        auditView = new SnapshotsView(coreService, asyncRunner, overlayHost,
                () -> currentPrefs.reduceMotion());
        guideView = new GuideAndOnboardingView(
                () -> currentPrefs.reduceMotion(),
                msg -> asyncRunner.toast(msg));
        overviewView = new OverviewView(
                coreService,
                asyncRunner,
                () -> currentPrefs.reduceMotion(),
                () -> currentPrefs,
                prefs -> this.currentPrefs = prefs,
                this::navigateTo,
                openGuide,
                () -> {
                    navigateTo("bindings");
                    projectsView.openCloneModal();
                });
        settingsView = new SettingsAndMaintenanceView(
                coreService,
                asyncRunner,
                overlayHost,
                () -> currentPrefs.reduceMotion(),
                () -> currentPrefs,
                this::applyPreferences,
                beginnerMode,
                this::setBeginnerMode,
                () -> MotionEffects.playThemeWave(themeWaveLayer, () -> currentPrefs.reduceMotion()),
                url -> getHostServices().showDocument(url),
                Platform::exit);

        views.put("overview", overviewView);
        views.put("accounts", accountsView);
        views.put("bindings", projectsView);
        views.put("sync", syncView);
        views.put("audit", auditView);
        views.put("guide", guideView);
        views.put("settings", settingsView);
    }

    private HBox buildTopBar() {
        Button collapseBtn = new Button();
        collapseBtn.setGraphic(UiIcons.sidebarToggle());
        collapseBtn.getStyleClass().add("topbar-item");
        collapseBtn.setMinWidth(32);
        collapseBtn.setPrefWidth(32);
        collapseBtn.setPadding(Insets.EMPTY);
        collapseBtn.setOnAction(e -> toggleSidebar());
        MotionEffects.attachButtonPress(collapseBtn, () -> currentPrefs.reduceMotion());

        brandIconView = new ImageView(BrandAssets.appIcon(false));
        brandIconView.setFitWidth(20);
        brandIconView.setFitHeight(20);
        brandIconView.setPreserveRatio(true);
        brandIconView.setSmooth(true);
        Label brandName = new Label("GitID");
        brandName.setStyle("-fx-font-weight: bold; -fx-text-fill: -app-text; -fx-font-size: 12.5px;");
        HBox brandInner = new HBox(7, brandIconView, brandName);
        brandInner.setAlignment(Pos.CENTER);
        Button brandPill = new Button();
        brandPill.setGraphic(brandInner);
        brandPill.getStyleClass().add("topbar-item");
        brandPill.setOnAction(e -> openAboutModal());
        Tooltip.install(brandPill, new Tooltip("关于 GitID Desktop · " + BrandAssets.WEBSITE_DISPLAY));
        MotionEffects.attachButtonPress(brandPill, () -> currentPrefs.reduceMotion());

        Circle liveDot = new Circle(4, Color.web("#22C55E"));
        topEnvSubText = new Label("离线本机 · 本地部署");
        topEnvSubText.getStyleClass().add("muted-text");
        HBox statusPill = new HBox(7, liveDot, topEnvSubText);
        statusPill.getStyleClass().add("topbar-item");
        statusPill.setAlignment(Pos.CENTER);

        HBox leftGroup = new HBox(8, collapseBtn, brandPill, statusPill);
        leftGroup.setAlignment(Pos.CENTER_LEFT);

        // Search command button (⌘K)
        Label searchTxt = new Label("搜索账号、项目或操作…");
        searchTxt.getStyleClass().add("muted-text");
        Label kbd = new Label("⌘K");
        kbd.getStyleClass().add("kbd-chip");
        Region sSp = new Region();
        HBox.setHgrow(sSp, Priority.ALWAYS);
        HBox searchInner = new HBox(8, UiIcons.search(), searchTxt, sSp, kbd);
        searchInner.setAlignment(Pos.CENTER_LEFT);
        Button searchBtn = new Button();
        searchBtn.setGraphic(searchInner);
        searchBtn.getStyleClass().addAll("topbar-item", "topbar-search");
        searchBtn.setOnAction(e -> openCommandModal());
        MotionEffects.attachButtonPress(searchBtn, () -> currentPrefs.reduceMotion());

        Button guideBtn = new Button("使用手册");
        guideBtn.setGraphic(UiIcons.helpCircle());
        guideBtn.getStyleClass().add("topbar-item");
        guideBtn.setOnAction(e -> navigateTo("guide"));
        MotionEffects.attachButtonPress(guideBtn, () -> currentPrefs.reduceMotion());

        Button cloneBtn = new Button("用身份拉取");
        cloneBtn.setGraphic(UiIcons.strokeIcon(13, Color.WHITE, 2.0, "M5 12h14 M12 5v14"));
        cloneBtn.getStyleClass().add("topbar-item-accent");
        cloneBtn.setOnAction(e -> {
            navigateTo("bindings");
            projectsView.openCloneModal();
        });
        MotionEffects.attachButtonPress(cloneBtn, () -> currentPrefs.reduceMotion());

        Circle snapDot = new Circle(4, Color.web("#22C55E"));
        topSnapBadgeText = new Label("备份快照 #0");
        topSnapBadgeText.getStyleClass().add("muted-text");
        HBox snapInner = new HBox(7, snapDot, topSnapBadgeText);
        snapInner.setAlignment(Pos.CENTER_LEFT);
        Button snapBtn = new Button();
        snapBtn.setGraphic(snapInner);
        snapBtn.getStyleClass().add("topbar-item");
        snapBtn.setOnAction(e -> navigateTo("audit"));
        MotionEffects.attachButtonPress(snapBtn, () -> currentPrefs.reduceMotion());

        HBox rightGroup = new HBox(8, guideBtn, cloneBtn, snapBtn);
        rightGroup.setAlignment(Pos.CENTER_RIGHT);

        Region sp1 = new Region();
        Region sp2 = new Region();
        HBox.setHgrow(sp1, Priority.ALWAYS);
        HBox.setHgrow(sp2, Priority.ALWAYS);

        HBox bar = new HBox(10, leftGroup, sp1, searchBtn, sp2, rightGroup);
        bar.getStyleClass().add("top-bar");
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    private VBox buildSidebar() {
        navLiquidPill.getStyleClass().add("nav-liquid-pill");
        navLiquidPill.setManaged(false);
        navLiquidPill.setMouseTransparent(true);

        VBox navList = new VBox(4);
        navList.getChildren().add(buildNavGroup("核心工作台"));
        navList.getChildren().add(makeNavItem("overview", "总览", UiIcons.overview()));
        navList.getChildren().add(makeNavItem("accounts", "账号与钥匙", UiIcons.accounts()));
        navList.getChildren().add(makeNavItem("bindings", "项目与保护锁", UiIcons.folderLock()));

        navList.getChildren().add(buildNavGroup("开源分发与收件箱"));
        navList.getChildren().add(makeNavItem("sync", "多平台与 PR", UiIcons.sync()));

        navList.getChildren().add(buildNavGroup("安全与系统"));
        navList.getChildren().add(makeNavItem("audit", "撤销与快照", UiIcons.history()));
        navList.getChildren().add(makeNavItem("guide", "使用手册", UiIcons.bookOpen()));
        navList.getChildren().add(makeNavItem("settings", "系统设置", UiIcons.settings()));

        StackPane navContainer = new StackPane(navLiquidPill, navList);
        navContainer.setAlignment(Pos.TOP_LEFT);
        navList.widthProperty().addListener((o, ov, nv) -> syncNavPillBounds());
        navList.heightProperty().addListener((o, ov, nv) -> syncNavPillBounds());
        navContainer.sceneProperty().addListener((o, ov, nv) -> {
            if (nv != null) {
                Platform.runLater(this::syncNavPillBounds);
            }
        });

        ScrollPane navScroll = new ScrollPane(navContainer);
        navScroll.setFitToWidth(true);
        navScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        navScroll.setPadding(new Insets(10));
        VBox.setVgrow(navScroll, Priority.ALWAYS);

        // Bottom local environment card
        Circle envDot = new Circle(5, Color.web("#22C55E"));
        this.envDotSlot = new StackPane(envDot);
        envDotSlot.setMinWidth(44);
        envDotSlot.setPrefWidth(44);

        sidebarEnvMain = new Label("本机环境就绪");
        sidebarEnvMain.getStyleClass().add("card-title");
        sidebarEnvSub = new Label("探测中…");
        sidebarEnvSub.getStyleClass().add("muted-text");
        envTextWrap = new VBox(2, sidebarEnvMain, sidebarEnvSub);
        envTextWrap.setAlignment(Pos.CENTER_LEFT);
        envTextWrap.setPadding(new Insets(0, 10, 0, 0));
        envTextWrap.setMinWidth(0);
        HBox.setHgrow(envTextWrap, Priority.ALWAYS);

        this.envCardInner = new HBox(0, envDotSlot, envTextWrap);
        envCardInner.setAlignment(Pos.CENTER_LEFT);
        Button envCardBtn = new Button();
        envCardBtn.setGraphic(envCardInner);
        envCardBtn.getStyleClass().add("g-card");
        envCardBtn.setMaxWidth(Double.MAX_VALUE);
        envCardBtn.setPrefHeight(56);
        envCardBtn.setMinHeight(56);
        envCardBtn.setPadding(Insets.EMPTY);
        envCardBtn.setOnAction(e -> openEnvModal());
        MotionEffects.attachCardHover(envCardBtn, () -> currentPrefs.reduceMotion());

        sidebarVersionPrefix = new Label("当前版本");
        sidebarVersionPrefix.getStyleClass().add("muted-text");
        sidebarVersionNumber = new Label("v" + coreService.currentAppVersion());
        sidebarVersionNumber.getStyleClass().add("muted-text");
        sidebarVersionNumber.setMinWidth(Region.USE_PREF_SIZE);
        if (AppFonts.isAsciiOnly(sidebarVersionNumber.getText())) {
            sidebarVersionNumber.getStyleClass().add("mono-text");
        }
        sidebarVersionSpacer = new Region();
        HBox.setHgrow(sidebarVersionSpacer, Priority.ALWAYS);
        sidebarVersionHint = new Label("更新日志");
        sidebarVersionHint.getStyleClass().add("accent-text");

        sidebarVersionRow = new HBox(6, sidebarVersionPrefix, sidebarVersionNumber, sidebarVersionSpacer, sidebarVersionHint);
        sidebarVersionRow.setAlignment(Pos.CENTER_LEFT);

        this.sidebarVersionBtn = new Button();
        sidebarVersionBtn.setGraphic(sidebarVersionRow);
        sidebarVersionBtn.getStyleClass().addAll("nav-item", "sidebar-version-btn");
        sidebarVersionBtn.setMaxWidth(Double.MAX_VALUE);
        sidebarVersionBtn.setOnAction(e -> UpdateModalHelper.showChangelogDialog(
                coreService, overlayHost, this::triggerManualUpdateCheckFromAnywhere));
        Tooltip.install(sidebarVersionBtn, new Tooltip("当前版本 v" + coreService.currentAppVersion() + " · 点击查看更新日志"));
        MotionEffects.attachButtonPress(sidebarVersionBtn, () -> currentPrefs.reduceMotion());

        VBox envFooter = new VBox(8, envCardBtn, sidebarVersionBtn);
        envFooter.setPadding(new Insets(10, 10, 10, 10));
        envFooter.setStyle("-fx-border-color: -app-border transparent transparent transparent; -fx-border-width: 1;");

        sidebar = new VBox(navScroll, envFooter);
        sidebar.getStyleClass().add("sidebar");
        double initialW = sidebarCollapsed ? SIDEBAR_COLLAPSED_WIDTH : SIDEBAR_EXPANDED_WIDTH;
        sidebar.setPrefWidth(initialW);
        sidebar.setMinWidth(initialW);
        sidebar.setMaxWidth(initialW);
        applySidebarCollapsedVisuals();
        return sidebar;
    }

    private StackPane buildNavGroup(String title) {
        Label lbl = new Label(title);
        lbl.getStyleClass().add("nav-group-label");
        Region line = new Region();
        line.getStyleClass().add("nav-group-line");
        line.setVisible(false);

        StackPane wrap = new StackPane(lbl, line);
        wrap.setAlignment(Pos.CENTER_LEFT);
        wrap.setPadding(new Insets(10, 10, 4, 10));
        groupHeaders.add(wrap);
        return wrap;
    }

    private Button makeNavItem(String route, String title, Node icon) {
        StackPane iconSlot = new StackPane(icon);
        iconSlot.setPrefSize(44, 36);
        iconSlot.setMinSize(44, 36);

        Label nameLbl = new Label(title);
        nameLbl.getStyleClass().add("body-text");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);

        collapsibleLabels.add(nameLbl);
        collapsibleLabels.add(sp);

        HBox row = new HBox(0, iconSlot, nameLbl, sp);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setMaxWidth(Double.MAX_VALUE);
        navItemRows.add(row);

        Button btn = new Button();
        btn.setGraphic(row);
        btn.getStyleClass().add("nav-item");
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.setOnAction(e -> navigateTo(route));
        btn.widthProperty().addListener((o, ov, nv) -> {
            if (route.equals(currentRoute)) {
                syncNavPillBounds();
            }
        });
        btn.layoutYProperty().addListener((o, ov, nv) -> {
            if (route.equals(currentRoute)) {
                syncNavPillBounds();
            }
        });
        MotionEffects.attachButtonPress(btn, () -> currentPrefs.reduceMotion());
        navButtons.put(route, btn);
        return btn;
    }

    private StackPane buildCenterArea() {
        contentHost.setPadding(new Insets(22, 24, 20, 24));
        return contentHost;
    }

    private void toggleSidebar() {
        this.sidebarCollapsed = !sidebarCollapsed;
        applySidebarCollapsedVisuals();
        if (sidebarAnim != null) {
            sidebarAnim.stop();
        }
        double targetW = sidebarCollapsed ? SIDEBAR_COLLAPSED_WIDTH : SIDEBAR_EXPANDED_WIDTH;
        if (currentPrefs.reduceMotion()) {
            if (guideView != null) {
                guideView.setLayoutFrozen(false);
            }
            sidebar.setPrefWidth(targetW);
            sidebar.setMinWidth(targetW);
            sidebar.setMaxWidth(targetW);
            Platform.runLater(this::syncNavPillBounds);
        } else {
            if (guideView != null) {
                guideView.setLayoutFrozen(true);
            }
            sidebarAnim = new Timeline(new KeyFrame(Duration.millis(280),
                    new KeyValue(sidebar.prefWidthProperty(), targetW, MotionEffects.SPRING),
                    new KeyValue(sidebar.minWidthProperty(), targetW, MotionEffects.SPRING),
                    new KeyValue(sidebar.maxWidthProperty(), targetW, MotionEffects.SPRING)));
            sidebarAnim.setOnFinished(e -> {
                if (guideView != null) {
                    guideView.setLayoutFrozen(false);
                }
                Platform.runLater(this::syncNavPillBounds);
            });
            sidebarAnim.play();
        }
        try {
            currentPrefs = coreService.updatePreferences(currentPrefs.withSidebarCollapsed(sidebarCollapsed));
        } catch (IOException ignored) {
        }
    }

    private void applySidebarCollapsedVisuals() {
        for (Node n : collapsibleLabels) {
            n.setVisible(!sidebarCollapsed);
            n.setManaged(!sidebarCollapsed);
        }
        for (HBox row : navItemRows) {
            row.setAlignment(sidebarCollapsed ? Pos.CENTER : Pos.CENTER_LEFT);
        }
        for (Button btn : navButtons.values()) {
            btn.getStyleClass().remove("nav-item-collapsed");
            if (sidebarCollapsed) {
                btn.getStyleClass().add("nav-item-collapsed");
            }
        }
        if (envTextWrap != null) {
            envTextWrap.setVisible(!sidebarCollapsed);
            envTextWrap.setManaged(!sidebarCollapsed);
        }
        if (envCardInner != null) {
            envCardInner.setAlignment(sidebarCollapsed ? Pos.CENTER : Pos.CENTER_LEFT);
        }
        if (envDotSlot != null) {
            envDotSlot.setPrefWidth(44);
            envDotSlot.setMinWidth(44);
        }
        if (sidebarVersionBtn != null) {
            sidebarVersionBtn.getStyleClass().remove("sidebar-version-btn-collapsed");
            if (sidebarCollapsed) {
                sidebarVersionBtn.getStyleClass().add("sidebar-version-btn-collapsed");
            }
        }
        if (sidebarVersionPrefix != null) {
            sidebarVersionPrefix.setVisible(!sidebarCollapsed);
            sidebarVersionPrefix.setManaged(!sidebarCollapsed);
            sidebarVersionHint.setVisible(!sidebarCollapsed);
            sidebarVersionHint.setManaged(!sidebarCollapsed);
            sidebarVersionSpacer.setVisible(!sidebarCollapsed);
            sidebarVersionSpacer.setManaged(!sidebarCollapsed);
            sidebarVersionRow.setSpacing(sidebarCollapsed ? 0 : 6);
            sidebarVersionRow.setAlignment(sidebarCollapsed ? Pos.CENTER : Pos.CENTER_LEFT);
            sidebarVersionNumber.setStyle(sidebarCollapsed ? "-fx-font-size: 10.5px;" : "");
        }
        for (Node g : groupHeaders) {
            if (g instanceof StackPane sp && sp.getChildren().size() >= 2) {
                sp.getChildren().get(0).setVisible(!sidebarCollapsed);
                sp.getChildren().get(1).setVisible(sidebarCollapsed);
            }
        }
        Platform.runLater(this::syncNavPillBounds);
    }

    private void navigateTo(String route) {
        this.currentRoute = route;
        Node view = views.getOrDefault(route, overviewView);
        contentHost.getChildren().setAll(view);

        navButtons.forEach((k, btn) -> {
            btn.getStyleClass().remove("nav-item-active");
            if (k.equals(route)) {
                btn.getStyleClass().add("nav-item-active");
            }
        });
        Platform.runLater(() -> moveNavPill(route, true));
        MotionEffects.playPageEnter(view, () -> currentPrefs.reduceMotion());

        if ("overview".equals(route) && overviewView != null) {
            overviewView.refresh();
        } else if ("audit".equals(route) && auditView != null) {
            auditView.refresh();
        }
    }

    private void syncNavPillBounds() {
        Button target = navButtons.get(currentRoute);
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) {
            return;
        }
        if (navPillAnim != null && navPillAnim.getStatus() == Animation.Status.RUNNING) {
            navLiquidPill.resize(target.getWidth(), target.getHeight());
            return;
        }
        navLiquidPill.resizeRelocate(target.getLayoutX(), target.getLayoutY(), target.getWidth(), target.getHeight());
        navPillInitialized = true;
    }

    private void moveNavPill(String route, boolean animate) {
        Button target = navButtons.get(route);
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) {
            return;
        }
        if (navPillAnim != null) {
            navPillAnim.stop();
        }
        double x = target.getLayoutX();
        double y = target.getLayoutY();
        double w = target.getWidth();
        double h = target.getHeight();
        if (!navPillInitialized || !animate || currentPrefs.reduceMotion()) {
            navLiquidPill.resizeRelocate(x, y, w, h);
            navPillInitialized = true;
            return;
        }
        navLiquidPill.resizeRelocate(x, navLiquidPill.getLayoutY(), w, h);
        navPillAnim = new Timeline(new KeyFrame(Duration.millis(260),
                new KeyValue(navLiquidPill.layoutYProperty(), y, MotionEffects.SPRING)));
        navPillAnim.setOnFinished(e -> syncNavPillBounds());
        navPillAnim.play();
    }

    private void setBeginnerMode(boolean beginner) {
        this.beginnerMode = beginner;
        if (accountsView != null) {
            accountsView.setBeginnerMode(beginner);
        }
        asyncRunner.toast(beginner ? "已开启小白人话模式（技术参数已隐藏）" : "已显示全部专业技术字段");
    }

    private void applyPreferences(UserPreferences next) {
        this.currentPrefs = next;
        boolean dark = next.followSystem() && SystemAppearanceDetector.isSystemDarkMode();
        String effectiveTheme = next.resolveEffectiveTheme(dark);
        this.currentEffectiveTheme = effectiveTheme;
        boolean isDarkTheme = BrandAssets.isDarkTheme(effectiveTheme);
        if (brandIconView != null) {
            brandIconView.setImage(BrandAssets.appIcon(isDarkTheme));
        }
        if (primaryStage != null) {
            primaryStage.getIcons().setAll(BrandAssets.appIcon(isDarkTheme));
        }
        if (scene != null) {
            scene.getStylesheets().clear();
            scene.getStylesheets().add(resource("/styles/base.css"));
            String sheet = switch (effectiveTheme) {
                case "mooncall" -> "/styles/theme-mooncall.css";
                case "dark" -> "/styles/theme-dark.css";
                case "gray" -> "/styles/theme-gray.css";
                case "light" -> "/styles/theme-light.css";
                default -> "/styles/theme-suncall.css";
            };
            scene.getStylesheets().add(resource(sheet));
        }
        if (overviewView != null) {
            overviewView.syncOnboardingVisibility();
        }
        if (settingsView != null) {
            settingsView.syncThemeSelectionVisuals();
        }
    }

    private void triggerStartupUpdateCheck() {
        if (!currentPrefs.isAutoCheckUpdatesEnabled() || !coreService.hasUpdateSourceConfigured()) {
            return;
        }
        asyncRunner.run("本机环境就绪", () -> coreService.checkForUpdates(false), res -> {
            if (settingsView != null) {
                settingsView.renderUpdateCheckResult(res);
            }
            if (res.status() == UpdateCheckResult.UpdateStatus.FORCE_UPDATE
                    || (!showingWhatsNewDialog && res.status() == UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE)) {
                UpdateModalHelper.showUpdateDialog(
                        coreService,
                        asyncRunner,
                        overlayHost,
                        res,
                        nextPrefs -> this.currentPrefs = nextPrefs,
                        url -> getHostServices().showDocument(url),
                        Platform::exit);
            }
        });
    }

    private void triggerManualUpdateCheckFromAnywhere() {
        asyncRunner.run("正在连接远程仓库检查新版本...", () -> coreService.checkForUpdates(true), res -> {
            if (settingsView != null) {
                settingsView.renderUpdateCheckResult(res);
            }
            if (res.status() == UpdateCheckResult.UpdateStatus.FORCE_UPDATE
                    || res.status() == UpdateCheckResult.UpdateStatus.OPTIONAL_UPDATE
                    || res.status() == UpdateCheckResult.UpdateStatus.SKIPPED_VERSION) {
                UpdateModalHelper.showUpdateDialog(
                        coreService,
                        asyncRunner,
                        overlayHost,
                        res,
                        nextPrefs -> this.currentPrefs = nextPrefs,
                        url -> getHostServices().showDocument(url),
                        Platform::exit);
            } else {
                overlayHost.showInfo("版本检查结果（当前 v" + res.currentVersion() + "）", res.message());
            }
        });
    }

    private void refreshGlobalCounters() {
        asyncRunner.run("本机环境就绪", () -> coreService.environmentSummary(), (EnvironmentSummary s) -> {
            if (sidebarEnvMain != null) {
                sidebarEnvMain.setText("本机环境就绪");
            }
            if (sidebarEnvSub != null) {
                sidebarEnvSub.setText(formatCompactEnvSub(s));
            }
            if (topSnapBadgeText != null) {
                topSnapBadgeText.setText("备份快照 #" + s.snapshotCount());
            }
            if (topEnvSubText != null) {
                topEnvSubText.setText(s.osSupported() ? "离线本机 · 本地部署" : "系统版本受限");
            }
        });
    }

    private void openEnvModal() {
        asyncRunner.run("正在检测本机工具链...", () -> coreService.environmentSummary(), s -> {
            VBox body = new VBox(8,
                    envLine("操作系统", s.osName() + " (" + s.osArch() + ") — " + s.osCompatibilityNote()),
                    envLine("系统 Git CLI", s.gitVersion()),
                    envLine("系统 OpenSSH", s.sshVersion()),
                    envLine("密码保险箱", s.credentialBackend() + (s.credentialDegradedMode() ? "（降级文件模式）" : "（可用）")),
                    envLine("本机数据目录", s.dataDir()));
            overlayHost.openModal("本机环境探测", body, null, 480);
        });
    }

    private static HBox envLine(String k, String v) {
        Label lk = new Label(k);
        lk.getStyleClass().add("muted-text");
        Label lv = new Label(v);
        lv.getStyleClass().add("body-text");
        if (AppFonts.isAsciiOnly(v)) {
            lv.getStyleClass().add("mono-text");
        }
        lv.setWrapText(true);
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox row = new HBox(10, lk, sp, lv);
        row.getStyleClass().add("g-subcard");
        row.setPadding(new Insets(10, 12, 10, 12));
        return row;
    }

    private void openCommandModal() {
        FloatingField cmdInput = new FloatingField("输入关键词快速跳转（如：账号、克隆、分发、收件箱、主题、快照）", false);
        cmdInput.setReduceMotion(currentPrefs.reduceMotion());

        VBox list = new VBox(6);
        addCmdItem(list, "打开《GitID 小白使用手册》", () -> {
            overlayHost.closeModal();
            navigateTo("guide");
        });
        addCmdItem(list, "打开《完整离线手册（中英双语）》", () -> {
            overlayHost.closeModal();
            navigateTo("guide");
            guideView.selectTab("manual");
        });
        addCmdItem(list, "用指定身份拉取（Clone）新项目", () -> {
            overlayHost.closeModal();
            navigateTo("bindings");
            projectsView.openCloneModal();
        });
        addCmdItem(list, "账号与安全钥匙管理", () -> {
            overlayHost.closeModal();
            navigateTo("accounts");
        });
        addCmdItem(list, "1 主 N 从多平台一键分发 & PR 收件箱", () -> {
            overlayHost.closeModal();
            navigateTo("sync");
        });
        addCmdItem(list, "后悔药 · 配置快照回滚", () -> {
            overlayHost.closeModal();
            navigateTo("audit");
        });
        addCmdItem(list, "系统设置 · 切换 5 套主题配色", () -> {
            overlayHost.closeModal();
            navigateTo("settings");
        });
        addCmdItem(list, "版本更新日志 & 检查新版本", () -> {
            overlayHost.closeModal();
            UpdateModalHelper.showChangelogDialog(coreService, overlayHost, this::triggerManualUpdateCheckFromAnywhere);
        });

        cmdInput.inputControl().textProperty().addListener((obs, o, q) -> {
            String needle = q == null ? "" : q.trim().toLowerCase();
            for (Node n : list.getChildren()) {
                if (n instanceof Button b) {
                    boolean match = needle.isEmpty() || b.getText().toLowerCase().contains(needle);
                    b.setVisible(match);
                    b.setManaged(match);
                }
            }
        });

        VBox body = new VBox(12, cmdInput, list);
        overlayHost.openModal("⌘K 快速跳转命令面板", body, null, 480);
        Platform.runLater(() -> cmdInput.inputControl().requestFocus());
    }

    private void openAboutModal() {
        boolean isDark = BrandAssets.isDarkTheme(currentEffectiveTheme);
        ImageView appIcon = new ImageView(BrandAssets.appIcon(isDark));
        appIcon.setFitWidth(58);
        appIcon.setFitHeight(58);
        appIcon.setPreserveRatio(true);
        appIcon.setSmooth(true);

        Label appTitle = new Label("GitID Desktop  v" + coreService.currentAppVersion());
        appTitle.getStyleClass().add("section-title");
        Label appSub = new Label("纯本地多账号身份隔离、防错推保护锁与跨平台一键分发工具");
        appSub.getStyleClass().add("muted-text");
        appSub.setWrapText(true);
        HBox appHeader = new HBox(14, appIcon, new VBox(4, appTitle, appSub));
        appHeader.setAlignment(Pos.CENTER_LEFT);

        // Display localized brand logo ("日出来电" for Chinese UI, "suncall" for non-Chinese)
        ImageView brandLogo = new ImageView(BrandAssets.brandLogo(Locale.SIMPLIFIED_CHINESE, isDark));
        brandLogo.setFitHeight(44);
        brandLogo.setPreserveRatio(true);
        brandLogo.setSmooth(true);

        Label brandDesc = new Label("出品品牌：" + BrandAssets.BRAND_CN + " · " + BrandAssets.BRAND_EN
                + "\n官方主页：" + BrandAssets.WEBSITE_URL + "\n开源协议：Apache License 2.0");
        brandDesc.getStyleClass().add("muted-text");
        brandDesc.setWrapText(true);

        HBox brandCard = new HBox(16, brandLogo, brandDesc);
        brandCard.getStyleClass().add("g-subcard");
        brandCard.setPadding(new Insets(14));
        brandCard.setAlignment(Pos.CENTER_LEFT);

        VBox body = new VBox(14, appHeader, brandCard);

        Button siteBtn = new Button("访问官网 " + BrandAssets.WEBSITE_DISPLAY + " ↗");
        siteBtn.getStyleClass().add("btn-accent");
        siteBtn.setOnAction(e -> getHostServices().showDocument(BrandAssets.WEBSITE_URL));
        MotionEffects.attachButtonPress(siteBtn, () -> currentPrefs.reduceMotion());

        Button changelogBtn = new Button("版本更新日志");
        changelogBtn.getStyleClass().add("btn-card");
        changelogBtn.setOnAction(e -> {
            overlayHost.closeModal();
            UpdateModalHelper.showChangelogDialog(coreService, overlayHost, this::triggerManualUpdateCheckFromAnywhere);
        });
        MotionEffects.attachButtonPress(changelogBtn, () -> currentPrefs.reduceMotion());

        Button closeBtn = new Button("关闭");
        closeBtn.getStyleClass().add("btn-card");
        closeBtn.setOnAction(e -> overlayHost.closeModal());
        MotionEffects.attachButtonPress(closeBtn, () -> currentPrefs.reduceMotion());

        HBox footer = new HBox(10, siteBtn, changelogBtn, closeBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        overlayHost.openModal("关于 GitID Desktop", body, footer, 500);
    }

    private void addCmdItem(VBox list, String label, Runnable action) {
        Button b = new Button(label);
        b.getStyleClass().add("nav-item");
        b.setPadding(new Insets(0, 12, 0, 12));
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> action.run());
        MotionEffects.attachButtonPress(b, () -> currentPrefs.reduceMotion());
        list.getChildren().add(b);
    }

    private static String formatCompactEnvSub(EnvironmentSummary s) {
        String git = s.gitVersion() == null ? "" : s.gitVersion().trim();
        if (git.toLowerCase().startsWith("git version ")) {
            git = git.substring("git version ".length()).trim();
        }
        int paren = git.indexOf('(');
        if (paren > 0) {
            git = git.substring(0, paren).trim();
        }
        String gitPart = git.isEmpty() || "not-found".equals(git) ? "Git 未就绪" : "Git " + git;
        String vaultPart = s.credentialDegradedMode() ? "文件保险箱" : "钥匙串就绪";
        return gitPart + " · " + vaultPart;
    }

    private void registerShortcuts(Scene s) {
        s.getAccelerators().put(
                new KeyCodeCombination(KeyCode.K, KeyCombination.SHORTCUT_DOWN),
                this::openCommandModal);
    }

    private static String resource(String path) {
        return Objects.requireNonNull(GitIdDesktopApp.class.getResource(path), "Missing resource: " + path).toExternalForm();
    }

    private static void showStartupErrorStage(Stage stage, String title, String message) {
        Label t = new Label(title);
        t.setStyle("-fx-font-size: 16px; -fx-font-weight: bold;");
        Label m = new Label(message);
        m.setWrapText(true);
        VBox box = new VBox(12, t, m);
        box.setPadding(new Insets(24));
        stage.setTitle(title);
        stage.setScene(new Scene(box, 460, 200));
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
