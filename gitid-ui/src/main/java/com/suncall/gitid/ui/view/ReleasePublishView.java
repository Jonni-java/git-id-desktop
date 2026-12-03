package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.distribution.DistributionService;
import com.suncall.gitid.core.distribution.PackageBuildService;
import com.suncall.gitid.core.distribution.ReleasePublishService;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.model.DistributionTargetRecord;
import com.suncall.gitid.core.update.SemVer;
import com.suncall.gitid.ui.component.AppFonts;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.FloatingField;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Tab 2 of Prototype Page 4: Beginner-friendly one-click multi-platform Release publisher.
 */
public final class ReleasePublishView extends VBox {

    private static final List<String> PLATFORM_KEYS = List.of(
            "mac-arm64", "mac-x64", "win-x64", "linux-x64", "linux-arm64", "universal");

    private final GitIdCoreService core;
    private final AsyncRunner async;
    private final OverlayHost overlay;
    private final BooleanSupplier reduceMotion;
    private final Runnable onDataChanged;
    private final Consumer<String> openUrl;

    private final ComboBox<BindingRecord> projectCombo = new ComboBox<>();
    private final Label branchBadge = new Label("分支：-");
    private final Label latestTagBadge = new Label("最新标签：暂无");
    private final Label tagPreviewLabel = new Label("将创建并推送标签：v1.0.0");

    private final FloatingField versionField = new FloatingField("发布版本号（例如 1.0.0，支持手动修改）", false);
    private final FloatingField titleField = new FloatingField("发行版标题（例如 GitID Desktop v1.0.0）", false);
    private final TextArea changelogArea = new TextArea();

    private final FloatingField minSupportedField = new FloatingField("最低强制更新版本（可选，如 1.0.0）", false);
    private final FloatingField forceVersionsField = new FloatingField("指定强制升级历史版本（逗号分隔，可选）", false);
    private final CheckBox prereleaseCheck = new CheckBox("标记为预发布版（Pre-release）");

    private final VBox packagesBox = new VBox(8);
    private final VBox targetsBox = new VBox(8);

    private final CheckBox createReleasesCheck = new CheckBox("自动创建各平台发行版（Release）并上传附件");
    private final CheckBox skipLargeGiteeCheck = new CheckBox("大于 100MB 的附件自动跳过 Gitee 上传（清单自动回退 GitHub 直链）");
    private final CheckBox generateManifestCheck = new CheckBox("发版完成后自动更新根目录 update-manifest.json");
    private final CheckBox commitDistributeCheck = new CheckBox("自动提交 update-manifest.json 并一键分发到所有平台");

    private final Button publishBtn = new Button("一键发布发行版");
    private final Label progressLabel = new Label("就绪");
    private final VBox resultPanel = new VBox(10);

    private final List<PackageDraft> packageDrafts = new ArrayList<>();
    private final Map<String, CheckBox> targetCheckBoxes = new LinkedHashMap<>();
    private ReleasePublishService.ProjectReleaseInspection currentInspection;
    private String lastAutoTitle = "";
    private boolean updatingFieldsInternally = false;
    private boolean advancedExpanded = false;

    public ReleasePublishView(
            GitIdCoreService core,
            AsyncRunner async,
            OverlayHost overlay,
            BooleanSupplier reduceMotion,
            Runnable onDataChanged,
            Consumer<String> openUrl) {
        super(14);
        this.core = core;
        this.async = async;
        this.overlay = overlay;
        this.reduceMotion = reduceMotion;
        this.onDataChanged = onDataChanged;
        this.openUrl = openUrl;

        configureControls();
        getChildren().addAll(
                buildMetaCard(),
                buildPackagesCard(),
                buildPublishCard(),
                resultPanel);
        refresh();
    }

    public void refresh() {
        async.run("正在加载发版项目列表...", () -> core.bindings().listBindings(), bindings -> {
            BindingRecord prev = projectCombo.getValue();
            projectCombo.getItems().setAll(bindings);
            if (!bindings.isEmpty()) {
                if (prev != null) {
                    projectCombo.setValue(bindings.stream()
                            .filter(b -> b.id().equals(prev.id()))
                            .findFirst().orElse(bindings.get(0)));
                } else {
                    projectCombo.setValue(bindings.get(0));
                }
            } else {
                projectCombo.setValue(null);
            }
            inspectSelectedProject();
        });
    }

    private void configureControls() {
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
        projectCombo.setOnAction(e -> inspectSelectedProject());
        MotionEffects.enhanceComboBox(projectCombo, reduceMotion, "暂无已绑定项目，请先绑定");

        versionField.setReduceMotion(reduceMotion.getAsBoolean());
        titleField.setReduceMotion(reduceMotion.getAsBoolean());
        minSupportedField.setReduceMotion(reduceMotion.getAsBoolean());
        forceVersionsField.setReduceMotion(reduceMotion.getAsBoolean());

        branchBadge.getStyleClass().add("badge-soft");
        latestTagBadge.getStyleClass().add("badge-muted");
        tagPreviewLabel.getStyleClass().add("muted-text");
        progressLabel.getStyleClass().add("muted-text");

        changelogArea.setPromptText("每行一条更新说明（例如：\n新增：支持多平台一键发版\n修复：若干稳定性问题）");
        changelogArea.setWrapText(true);
        changelogArea.setPrefRowCount(7);
        changelogArea.setMinHeight(150);

        versionField.inputControl().textProperty().addListener((obs, oldVal, newVal) -> {
            if (updatingFieldsInternally) {
                return;
            }
            updateTagAndTitlePreview();
        });

        createReleasesCheck.setSelected(true);
        skipLargeGiteeCheck.setSelected(true);
        skipLargeGiteeCheck.disableProperty().bind(createReleasesCheck.selectedProperty().not());

        commitDistributeCheck.disableProperty().bind(generateManifestCheck.selectedProperty().not());
        generateManifestCheck.selectedProperty().addListener((obs, oldV, selected) -> {
            if (!selected) {
                commitDistributeCheck.setSelected(false);
            }
        });

        resultPanel.setVisible(false);
        resultPanel.setManaged(false);
    }

    private VBox buildMetaCard() {
        Button refreshBtn = new Button("刷新");
        refreshBtn.getStyleClass().add("btn-card");
        refreshBtn.setOnAction(e -> inspectSelectedProject());
        MotionEffects.attachButtonPress(refreshBtn, reduceMotion);

        HBox projectRow = new HBox(10, new Label("发版项目:"), projectCombo, refreshBtn, branchBadge, latestTagBadge);
        projectRow.setAlignment(Pos.CENTER_LEFT);

        HBox versionRow = new HBox(12, versionField, titleField);
        HBox.setHgrow(versionField, Priority.ALWAYS);
        HBox.setHgrow(titleField, Priority.ALWAYS);

        Label logLabel = new Label("更新说明（每行一条，将自动写入 Release 正文与更新清单）");
        logLabel.getStyleClass().add("card-title");
        Button importChangelogBtn = new Button("从 CHANGELOG 导入");
        importChangelogBtn.getStyleClass().add("btn-sub");
        importChangelogBtn.setOnAction(e -> importFromChangelog());
        MotionEffects.attachButtonPress(importChangelogBtn, reduceMotion);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox logHead = new HBox(10, logLabel, sp, importChangelogBtn);
        logHead.setAlignment(Pos.CENTER_LEFT);

        VBox advancedBody = new VBox(10,
                new HBox(12, minSupportedField, forceVersionsField),
                prereleaseCheck);
        HBox.setHgrow(minSupportedField, Priority.ALWAYS);
        HBox.setHgrow(forceVersionsField, Priority.ALWAYS);
        advancedBody.setVisible(false);
        advancedBody.setManaged(false);
        advancedBody.getStyleClass().add("g-subcard");
        advancedBody.setPadding(new Insets(12));

        Button advToggleBtn = new Button("展开高级策略（强制更新版本 / 预发布）");
        advToggleBtn.getStyleClass().add("btn-card");
        MotionEffects.attachButtonPress(advToggleBtn, reduceMotion);
        advToggleBtn.setOnAction(e -> {
            advancedExpanded = !advancedExpanded;
            advToggleBtn.setText(advancedExpanded ? "收起高级策略" : "展开高级策略（强制更新版本 / 预发布）");
            MotionEffects.setAnimatedVisibility(advancedBody, advancedExpanded, reduceMotion);
        });

        HBox previewRow = new HBox(12, tagPreviewLabel, advToggleBtn);
        previewRow.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(12,
                sectionHeader("1. 版本与更新说明", "自动推荐下一版本号，可随时手动调整；支持直接导入 CHANGELOG.md 条目"),
                projectRow,
                versionRow,
                previewRow,
                advancedBody,
                logHead,
                changelogArea);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        return card;
    }

    private VBox buildPackagesCard() {
        Button buildPkgBtn = new Button("一键打包");
        buildPkgBtn.getStyleClass().add("btn-soft");
        buildPkgBtn.setOnAction(e -> handleOneClickBuild());
        MotionEffects.attachButtonPress(buildPkgBtn, reduceMotion);

        Button addFilesBtn = new Button("+ 选择安装包");
        addFilesBtn.getStyleClass().add("btn-sub");
        addFilesBtn.setOnAction(e -> choosePackageFiles());
        MotionEffects.attachButtonPress(addFilesBtn, reduceMotion);

        Button clearFilesBtn = new Button("清空");
        clearFilesBtn.getStyleClass().add("btn-card");
        clearFilesBtn.setOnAction(e -> {
            packageDrafts.clear();
            renderPackages();
        });
        MotionEffects.attachButtonPress(clearFilesBtn, reduceMotion);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox head = new HBox(10,
                sectionHeader("2. 安装包附件（可选）", "支持本机一键打包并自动加入附件，也支持手动选择安装包"),
                sp,
                buildPkgBtn,
                addFilesBtn,
                clearFilesBtn);
        head.setAlignment(Pos.CENTER_LEFT);

        renderPackages();

        VBox card = new VBox(12, head, packagesBox);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        return card;
    }

    private VBox buildPublishCard() {
        publishBtn.getStyleClass().add("btn-accent");
        publishBtn.setOnAction(e -> handlePublish());
        MotionEffects.attachButtonPress(publishBtn, reduceMotion);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox actionBar = new HBox(12, progressLabel, sp, publishBtn);
        actionBar.setAlignment(Pos.CENTER_LEFT);

        VBox optionsBox = new VBox(8,
                createReleasesCheck,
                skipLargeGiteeCheck,
                generateManifestCheck,
                commitDistributeCheck);
        optionsBox.getStyleClass().add("g-subcard");
        optionsBox.setPadding(new Insets(12));

        VBox card = new VBox(12,
                sectionHeader("3. 目标平台与一键发版", "按「推标签 -> 建 Release 传包 -> 生成并分发更新清单」顺序安全执行，支持幂等重跑"),
                targetsBox,
                optionsBox,
                actionBar);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        return card;
    }

    private void inspectSelectedProject() {
        BindingRecord binding = projectCombo.getValue();
        if (binding == null) {
            currentInspection = null;
            branchBadge.setText("分支：-");
            latestTagBadge.setText("最新标签：暂无");
            targetsBox.getChildren().setAll(emptySubcard("请先在「项目与保护锁」绑定仓库后再使用一键发版"));
            publishBtn.setDisable(true);
            return;
        }
        publishBtn.setDisable(false);
        async.run("正在扫描仓库标签与分发目标...", () -> core.releases().inspectProject(binding.id()), info -> {
            this.currentInspection = info;
            branchBadge.setText("分支：" + (info.currentBranch().isBlank() ? "游离 HEAD" : info.currentBranch()));
            latestTagBadge.setText("最新标签：" + (info.latestTag().isBlank() ? "暂无" : info.latestTag()));

            updatingFieldsInternally = true;
            try {
                versionField.setText(info.suggestedVersion());
                String projectName = Path.of(info.repoPath()).getFileName().toString();
                String defaultTitle = projectName + " v" + info.suggestedVersion();
                titleField.setText(defaultTitle);
                lastAutoTitle = defaultTitle;
                tagPreviewLabel.setText("将创建并推送标签：v" + info.suggestedVersion());

                if (!info.latestChangelogItems().isEmpty() && changelogArea.getText().isBlank()) {
                    changelogArea.setText(String.join("\n", info.latestChangelogItems()));
                }
            } finally {
                updatingFieldsInternally = false;
            }

            generateManifestCheck.setSelected(info.hasUpdateManifest());
            commitDistributeCheck.setSelected(info.hasUpdateManifest());
            renderTargets(info);
        });
    }

    private void updateTagAndTitlePreview() {
        String raw = versionField.getText();
        if (raw.isBlank()) {
            tagPreviewLabel.setText("请输入语义化版本号（如 1.0.0）");
            return;
        }
        try {
            String normalized = SemVer.parse(raw).formatted();
            tagPreviewLabel.setText("将创建并推送标签：v" + normalized);
            String curTitle = titleField.getText();
            if (curTitle.isBlank() || curTitle.equals(lastAutoTitle)) {
                String projectName = currentInspection != null
                        ? Path.of(currentInspection.repoPath()).getFileName().toString()
                        : "Release";
                String nextAuto = projectName + " v" + normalized;
                titleField.setText(nextAuto);
                lastAutoTitle = nextAuto;
            }
        } catch (IllegalArgumentException ex) {
            tagPreviewLabel.setText("版本号格式待修正：" + ex.getMessage());
        }
    }

    private void importFromChangelog() {
        if (currentInspection == null) {
            async.toast("请先选择项目");
            return;
        }
        List<String> items = ReleasePublishService.extractLatestChangelogItems(Path.of(currentInspection.repoPath()));
        if (items.isEmpty()) {
            async.toast("当前项目根目录 CHANGELOG.md 暂无可导入的列表条目");
            return;
        }
        changelogArea.setText(String.join("\n", items));
        async.toast("已从 CHANGELOG.md 导入 " + items.size() + " 条更新说明");
    }

    private void choosePackageFiles() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择要发布的安装包文件（可多选）");
        if (currentInspection != null) {
            Path repo = Path.of(currentInspection.repoPath());
            Path initDir = repo.getParent() != null && Files.isDirectory(repo.getParent()) ? repo.getParent() : repo;
            if (Files.isDirectory(initDir)) {
                chooser.setInitialDirectory(initDir.toFile());
            }
        }
        List<File> files = chooser.showOpenMultipleDialog(getScene() != null ? getScene().getWindow() : null);
        if (files == null || files.isEmpty()) {
            return;
        }
        List<Path> toHash = files.stream()
                .map(f -> f.toPath().toAbsolutePath().normalize())
                .filter(p -> packageDrafts.stream().noneMatch(d -> d.file().equals(p)))
                .toList();
        if (toHash.isEmpty()) {
            async.toast("所选安装包已在列表中");
            return;
        }
        async.run("正在计算安装包 SHA-256...", () -> {
            List<PackageDraft> added = new ArrayList<>();
            for (Path p : toHash) {
                String name = p.getFileName().toString();
                long size = Files.size(p);
                String key = ReleasePublishService.detectPlatformKey(name);
                String sha = ReleasePublishService.computeSha256(p);
                added.add(new PackageDraft(p, name, size, key, sha));
            }
            return added;
        }, added -> {
            packageDrafts.addAll(added);
            renderPackages();
            async.toast("已添加 " + added.size() + " 个安装包并完成 SHA-256 计算");
        });
    }

    private void handleOneClickBuild() {
        BindingRecord binding = projectCombo.getValue();
        if (binding == null) {
            async.toast("请先绑定并选择项目");
            return;
        }
        String ver = "1.0.0";
        if (!versionField.getText().isBlank()) {
            try {
                ver = ReleasePublishService.normalizeVersion(versionField.getText());
            } catch (IllegalArgumentException ex) {
                async.toast(ex.getMessage());
                return;
            }
        }
        String finalVer = ver;
        async.run("正在探测本机与云端打包目标...", () -> core.packager().inspectBuildOptions(binding.id()),
                inspection -> openPackageBuildModal(inspection, finalVer));
    }

    private void openPackageBuildModal(PackageBuildService.ProjectBuildInspection inspection, String buildVersion) {
        String projectName = Path.of(inspection.repoPath()).getFileName().toString();
        Label metaLbl = new Label("项目：" + projectName + "  |  打包版本：v" + buildVersion
                + "  |  当前宿主机：" + inspection.hostPlatformKey());
        metaLbl.getStyleClass().add("muted-text");
        metaLbl.setWrapText(true);

        boolean hasJdk = !inspection.detectedJava21Home().isBlank();
        Label jdkBadge = new Label(hasJdk
                ? "JDK 21 就绪（" + Path.of(inspection.detectedJava21Home()).getFileName() + "）"
                : "未检测到带 jpackage 的 JDK 21");
        jdkBadge.getStyleClass().add(hasJdk ? "badge-ok" : "badge-warn");

        Region topSpacer = new Region();
        HBox.setHgrow(topSpacer, Priority.ALWAYS);
        HBox topMetaBar = new HBox(10, metaLbl, topSpacer, jdkBadge);
        topMetaBar.setAlignment(Pos.CENTER_LEFT);

        Label govBadge = new Label(inspection.primaryOnlyLocked() ? "单主源锁定" : "多平台自选");
        govBadge.getStyleClass().add(inspection.primaryOnlyLocked() ? "badge-accent" : "badge-soft");
        Label govSummaryLbl = new Label(inspection.governanceSummary());
        govSummaryLbl.getStyleClass().add("muted-text");
        govSummaryLbl.setWrapText(true);
        HBox govBar = new HBox(8, govBadge, govSummaryLbl);
        govBar.setAlignment(Pos.CENTER_LEFT);

        VBox targetList = new VBox(8);
        Map<PackageBuildService.BuildTargetId, CheckBox> optionBoxes = new LinkedHashMap<>();
        Label mutualHintLbl = new Label("本机直打模式：打包完成后单文件安装包将自动加入发布附件列表。");
        mutualHintLbl.getStyleClass().add("muted-text");
        mutualHintLbl.setWrapText(true);

        if (inspection.targets().isEmpty()) {
            targetList.getChildren().add(emptySubcard("当前项目未包含 packaging/ 打包脚本或云端流水线配置。"));
        } else {
            boolean defaultPicked = false;
            for (PackageBuildService.BuildTargetOption opt : inspection.targets()) {
                CheckBox cb = new CheckBox(opt.label());
                cb.setWrapText(true);
                cb.setDisable(!opt.selectable());
                if (opt.selectable() && !opt.cloudWorkflow()
                        && opt.id() != PackageBuildService.BuildTargetId.MAC_ARM64_APP
                        && !defaultPicked) {
                    cb.setSelected(true);
                    defaultPicked = true;
                }
                optionBoxes.put(opt.id(), cb);

                Label hint = new Label(opt.hint());
                hint.getStyleClass().add("muted-text");
                hint.setWrapText(true);

                VBox itemBox = new VBox(3, cb, hint);
                itemBox.getStyleClass().add("g-subcard");
                itemBox.setPadding(new Insets(8, 10, 8, 10));
                targetList.getChildren().add(itemBox);
            }

            final boolean[] syncingSelection = {false};
            optionBoxes.forEach((id, cb) -> cb.selectedProperty().addListener((obs, oldV, selected) -> {
                if (syncingSelection[0] || !Boolean.TRUE.equals(selected)) {
                    return;
                }
                syncingSelection[0] = true;
                try {
                    if (id.isCloud()) {
                        optionBoxes.forEach((otherId, otherCb) -> {
                            if (otherId != id) {
                                otherCb.setSelected(false);
                            }
                        });
                        mutualHintLbl.setText(id == PackageBuildService.BuildTargetId.CLOUD_GITHUB_ACTIONS
                                ? "已切换为 GitHub 云端全平台构建（覆盖 4 平台），已自动取消其他打包项，避免重复构建与 SHA-256 冲突。"
                                : "已选择 " + cb.getText() + "，已自动取消本机及其他云端选项。");
                    } else {
                        optionBoxes.forEach((otherId, otherCb) -> {
                            if (otherId.isCloud()) {
                                otherCb.setSelected(false);
                            }
                        });
                        mutualHintLbl.setText("本机直打模式：打包完成后单文件安装包将自动加入发布附件列表。");
                    }
                } finally {
                    syncingSelection[0] = false;
                }
            }));
        }

        Label leftTitle = new Label("选择打包目标");
        leftTitle.getStyleClass().add("card-title");
        ScrollPane targetScroll = new ScrollPane(targetList);
        targetScroll.setFitToWidth(true);
        targetScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        targetScroll.setPrefHeight(360);
        targetScroll.setMaxHeight(380);
        targetScroll.getStyleClass().add("g-card-flat");
        targetScroll.setPadding(new Insets(6));
        VBox.setVgrow(targetScroll, Priority.ALWAYS);

        VBox leftCol = new VBox(8, leftTitle, targetScroll, mutualHintLbl);
        leftCol.setMinWidth(320);
        leftCol.setPrefWidth(330);
        leftCol.setMaxWidth(340);

        Label logTitle = new Label("实时打包日志");
        logTitle.getStyleClass().add("card-title");
        Button copyLogBtn = new Button("复制日志");
        copyLogBtn.getStyleClass().add("btn-card");
        MotionEffects.attachButtonPress(copyLogBtn, reduceMotion);

        Region logSpacer = new Region();
        HBox.setHgrow(logSpacer, Priority.ALWAYS);
        HBox logHeader = new HBox(8, logTitle, logSpacer, copyLogBtn);
        logHeader.setAlignment(Pos.CENTER_LEFT);

        TextArea logArea = new TextArea();
        logArea.setEditable(false);
        logArea.setWrapText(true);
        logArea.setMinHeight(370);
        logArea.setPrefHeight(400);
        logArea.setMaxHeight(Double.MAX_VALUE);
        logArea.getStyleClass().add("mono-text");
        logArea.setStyle("-fx-font-size: 12.5px; -fx-text-fill: -app-text;");
        logArea.setPromptText("在左侧勾选目标平台后点击「开始打包」；构建日志将在此大窗口实时输出，完成后单文件安装包自动加入发布附件列表…");
        VBox.setVgrow(logArea, Priority.ALWAYS);

        copyLogBtn.setOnAction(e -> {
            String txt = logArea.getText();
            if (txt == null || txt.isBlank()) {
                async.toast("当前暂无打包日志可复制");
                return;
            }
            ClipboardContent cc = new ClipboardContent();
            cc.putString(txt);
            Clipboard.getSystemClipboard().setContent(cc);
            async.toast("已复制打包日志到剪贴板");
        });

        VBox rightCol = new VBox(8, logHeader, logArea);
        HBox.setHgrow(rightCol, Priority.ALWAYS);

        HBox split = new HBox(14, leftCol, rightCol);
        VBox.setVgrow(split, Priority.ALWAYS);

        VBox body = new VBox(10, topMetaBar, govBar, split);

        Button actionsBtn = new Button("查看云端流水线");
        actionsBtn.getStyleClass().add("btn-card");
        actionsBtn.setVisible(false);
        actionsBtn.setManaged(false);
        MotionEffects.attachButtonPress(actionsBtn, reduceMotion);

        Button closeBtn = new Button("关闭");
        closeBtn.getStyleClass().add("btn-card");
        closeBtn.setOnAction(e -> overlay.closeModal());
        MotionEffects.attachButtonPress(closeBtn, reduceMotion);

        Button startBtn = new Button("开始打包");
        startBtn.getStyleClass().add("btn-accent");
        startBtn.setDisable(optionBoxes.values().stream().allMatch(CheckBox::isDisabled));
        MotionEffects.attachButtonPress(startBtn, reduceMotion);

        startBtn.setOnAction(e -> {
            List<PackageBuildService.BuildTargetId> chosen = optionBoxes.entrySet().stream()
                    .filter(entry -> entry.getValue().isSelected())
                    .map(Map.Entry::getKey)
                    .toList();
            if (chosen.isEmpty()) {
                async.toast("请至少勾选一个可用打包目标");
                return;
            }
            List<String> changelogItems = Arrays.stream(changelogArea.getText().split("\\R"))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
            List<String> forceVersions = Arrays.stream(forceVersionsField.getText().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();

            startBtn.setDisable(true);
            logArea.clear();
            async.run("正在执行一键打包 v" + buildVersion + "...", () -> {
                        try {
                            return core.packager().buildPackages(
                                    inspection.bindingId(),
                                    buildVersion,
                                    changelogItems,
                                    minSupportedField.getText(),
                                    forceVersions,
                                    chosen,
                                    line -> Platform.runLater(() -> appendLogBounded(logArea, line)));
                        } finally {
                            Platform.runLater(() -> startBtn.setDisable(false));
                        }
                    },
                    report -> {
                        int addedCount = 0;
                        for (PackageBuildService.LocalBuildResult r : report.localResults()) {
                            if (r.success() && r.artifactPath() != null && Files.isRegularFile(r.artifactPath())) {
                                Path norm = r.artifactPath().toAbsolutePath().normalize();
                                packageDrafts.removeIf(d -> d.file().equals(norm));
                                packageDrafts.add(new PackageDraft(
                                        norm,
                                        norm.getFileName().toString(),
                                        r.sizeBytes(),
                                        r.platformKey(),
                                        r.sha256()));
                                addedCount++;
                            }
                        }
                        if (addedCount > 0) {
                            renderPackages();
                        }
                        if (report.cloudResult() != null
                                && report.cloudResult().actionsUrl() != null
                                && !report.cloudResult().actionsUrl().isBlank()) {
                            String actionsUrl = report.cloudResult().actionsUrl();
                            actionsBtn.setOnAction(ev -> openUrl.accept(actionsUrl));
                            actionsBtn.setVisible(true);
                            actionsBtn.setManaged(true);
                        }
                        async.toast(report.summary() + (addedCount > 0 ? "（已自动添加到发版附件）" : ""));
                    });
        });

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox footer = new HBox(10, actionsBtn, sp, closeBtn, startBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        overlay.openModal("一键打包（本机直打 & 云端跨平台）", body, footer, 860);
    }

    private static void appendLogBounded(TextArea area, String line) {
        if (area.getLength() > 40000) {
            area.deleteText(0, 10000);
        }
        area.appendText(line + "\n");
    }

    private void renderPackages() {
        packagesBox.getChildren().clear();
        if (packageDrafts.isEmpty()) {
            packagesBox.getChildren().add(emptySubcard("未选择安装包时将仅推送标签与发行说明；点击右上角「+ 选择安装包」可附加 DMG / EXE / DEB 等文件"));
            return;
        }
        for (int i = 0; i < packageDrafts.size(); i++) {
            PackageDraft draft = packageDrafts.get(i);
            int idx = i;

            Label nameLbl = new Label(draft.fileName());
            nameLbl.getStyleClass().add("card-title");
            if (AppFonts.isAsciiOnly(draft.fileName())) {
                nameLbl.getStyleClass().add("mono-text");
            }

            Label sizeBadge = new Label(formatSizeMb(draft.sizeBytes()));
            sizeBadge.getStyleClass().add(
                    draft.sizeBytes() > ReleasePublishService.GITEE_MAX_ASSET_BYTES ? "badge-warn" : "badge-soft");

            ComboBox<String> keyBox = new ComboBox<>();
            keyBox.getItems().setAll(PLATFORM_KEYS);
            keyBox.setValue(PLATFORM_KEYS.contains(draft.platformKey()) ? draft.platformKey() : "universal");
            keyBox.setPrefWidth(130);
            keyBox.setOnAction(e -> {
                String chosen = keyBox.getValue();
                if (chosen != null) {
                    packageDrafts.set(idx, draft.withPlatformKey(chosen));
                }
            });
            MotionEffects.enhanceComboBox(keyBox, reduceMotion);

            Button removeBtn = new Button("移除");
            removeBtn.getStyleClass().add("btn-danger");
            MotionEffects.attachButtonPress(removeBtn, reduceMotion);
            removeBtn.setOnAction(e -> {
                packageDrafts.remove(idx);
                renderPackages();
            });

            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            HBox top = new HBox(8, nameLbl, sizeBadge, sp, keyBox, removeBtn);
            top.setAlignment(Pos.CENTER_LEFT);

            String shortSha = draft.sha256().length() > 16 ? draft.sha256().substring(0, 16) + "..." : draft.sha256();
            Label shaLbl = new Label("SHA-256: " + shortSha
                    + (draft.sizeBytes() > ReleasePublishService.GITEE_MAX_ASSET_BYTES
                    ? "  ·  超过 100MB（Gitee 将自动跳过）"
                    : ""));
            shaLbl.getStyleClass().add("muted-text");
            shaLbl.setWrapText(true);

            VBox row = new VBox(6, top, shaLbl);
            row.getStyleClass().add("g-subcard");
            row.setPadding(new Insets(10, 12, 10, 12));
            packagesBox.getChildren().add(row);
        }
    }

    private void renderTargets(ReleasePublishService.ProjectReleaseInspection inspection) {
        targetsBox.getChildren().clear();
        targetCheckBoxes.clear();
        List<ReleasePublishService.TargetReleaseInfo> targets = inspection.targets();
        if (targets.isEmpty()) {
            targetsBox.getChildren().add(emptySubcard("未检测到分发目标"));
            return;
        }

        Label govBadge = new Label(inspection.primaryOnlyLocked() ? "单主源锁定" : "多平台自选");
        govBadge.getStyleClass().add(inspection.primaryOnlyLocked() ? "badge-accent" : "badge-soft");
        Label govHint = new Label(inspection.governanceSummary());
        govHint.getStyleClass().add("muted-text");
        govHint.setWrapText(true);
        HBox govRow = new HBox(8, govBadge, govHint);
        govRow.setAlignment(Pos.CENTER_LEFT);
        govRow.getStyleClass().add("g-subcard-accent");
        govRow.setPadding(new Insets(8, 12, 8, 12));
        targetsBox.getChildren().add(govRow);

        for (ReleasePublishService.TargetReleaseInfo info : targets) {
            CheckBox cb = new CheckBox(info.platform().displayName() + " · " + info.remoteName()
                    + (info.repoFullPath().isBlank() ? "" : " (" + info.repoFullPath() + ")"));
            if (!info.eligibleForRelease()) {
                cb.setSelected(false);
                cb.setDisable(true);
            } else if (inspection.primaryOnlyLocked() && info.role() == DistributionTargetRecord.Role.PRIMARY) {
                cb.setSelected(true);
                cb.setDisable(true);
            } else {
                cb.setSelected(true);
            }
            targetCheckBoxes.put(info.targetId(), cb);

            Label roleBadge = new Label(switch (info.role()) {
                case PRIMARY -> "主平台";
                case MIRROR -> "镜像";
                case INDEPENDENT -> "独立";
            });
            roleBadge.getStyleClass().add(info.role() == DistributionTargetRecord.Role.PRIMARY ? "badge-accent" : "badge-muted");

            Label statusBadge = new Label(!info.eligibleForRelease()
                    ? "只读镜像（不单独发版）"
                    : (info.tokenConfigured() ? "PAT 已就绪（可自动发 Release）" : "未配 PAT（仅推 Tag）"));
            statusBadge.getStyleClass().add(!info.eligibleForRelease()
                    ? "badge-muted"
                    : (info.tokenConfigured() ? "badge-ok" : "badge-warn"));

            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            HBox top = new HBox(8, cb, roleBadge, sp, statusBadge);
            top.setAlignment(Pos.CENTER_LEFT);

            VBox card = new VBox(4, top);
            if (!info.eligibleForRelease() && !info.ineligibleReason().isBlank()) {
                Label reasonLbl = new Label(info.ineligibleReason());
                reasonLbl.getStyleClass().add("muted-text");
                reasonLbl.setWrapText(true);
                card.getChildren().add(reasonLbl);
            }
            card.getStyleClass().add("g-subcard");
            card.setPadding(new Insets(8, 12, 8, 12));
            targetsBox.getChildren().add(card);
        }
    }

    private void handlePublish() {
        BindingRecord binding = projectCombo.getValue();
        if (binding == null) {
            async.toast("请先绑定并选择项目");
            return;
        }
        String rawVer = versionField.getText();
        if (rawVer.isBlank()) {
            async.toast("请输入发布版本号（例如 1.0.0）");
            return;
        }
        String normalizedVer;
        try {
            normalizedVer = ReleasePublishService.normalizeVersion(rawVer);
        } catch (IllegalArgumentException ex) {
            async.toast(ex.getMessage());
            return;
        }

        List<String> selectedIds = targetCheckBoxes.entrySet().stream()
                .filter(e -> e.getValue().isSelected())
                .map(Map.Entry::getKey)
                .toList();
        if (selectedIds.isEmpty()) {
            async.toast("请至少勾选一个目标平台");
            return;
        }

        List<String> changelogItems = Arrays.stream(changelogArea.getText().split("\\R"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        List<String> forceVersions = Arrays.stream(forceVersionsField.getText().split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        List<ReleasePublishService.LocalPackageFile> pkgFiles = packageDrafts.stream()
                .map(d -> new ReleasePublishService.LocalPackageFile(d.file(), d.platformKey()))
                .toList();

        ReleasePublishService.ReleasePublishRequest request = new ReleasePublishService.ReleasePublishRequest(
                binding.id(),
                normalizedVer,
                titleField.getText(),
                changelogItems,
                minSupportedField.getText(),
                forceVersions,
                prereleaseCheck.isSelected(),
                selectedIds,
                pkgFiles,
                createReleasesCheck.isSelected(),
                skipLargeGiteeCheck.isSelected(),
                generateManifestCheck.isSelected(),
                commitDistributeCheck.isSelected()
        );

        publishBtn.setDisable(true);
        progressLabel.setText("正在启动一键发版流程...");

        async.run("正在执行多平台一键发版 v" + normalizedVer + "...", () -> {
                    try {
                        return core.releases().publishRelease(
                                request,
                                msg -> Platform.runLater(() -> progressLabel.setText(msg)));
                    } finally {
                        Platform.runLater(() -> publishBtn.setDisable(false));
                    }
                },
                report -> {
                    progressLabel.setText(report.summary());
                    renderResult(report);
                    onDataChanged.run();
                    async.toast("发版完成：" + report.tagName());
                });
    }

    private void renderResult(ReleasePublishService.ReleasePublishReport report) {
        resultPanel.getChildren().clear();

        boolean anyDegraded = report.targetOutcomes().stream().anyMatch(ReleasePublishService.TargetReleaseOutcome::degraded);
        Label badge = new Label(anyDegraded ? "部分降级" : "发布成功");
        badge.getStyleClass().add(anyDegraded ? "badge-warn" : "badge-ok");

        Label title = new Label("发布回执 · " + report.tagName());
        title.getStyleClass().add("card-title");

        Label summaryLbl = new Label(report.summary()
                + "（本地标签：" + (report.localTagCreated() ? "已新建" : "已复用") + "）");
        summaryLbl.getStyleClass().add("body-text");
        summaryLbl.setWrapText(true);

        VBox wrapper = new VBox(10, new HBox(8, badge, title), summaryLbl);
        wrapper.getStyleClass().add("g-card");
        wrapper.setPadding(new Insets(16));

        for (ReleasePublishService.TargetReleaseOutcome outcome : report.targetOutcomes()) {
            Label pTitle = new Label(outcome.platform().displayName() + " · " + outcome.remoteName());
            pTitle.getStyleClass().add("card-title");

            Label statusBadge = new Label(outcome.degraded() ? "需关注" : "已完成");
            statusBadge.getStyleClass().add(outcome.degraded() ? "badge-warn" : "badge-ok");

            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            HBox head = new HBox(8, pTitle, statusBadge, sp);
            head.setAlignment(Pos.CENTER_LEFT);

            if (outcome.releaseWebUrl() != null && !outcome.releaseWebUrl().isBlank()) {
                Button webBtn = new Button("网页查看发行版");
                webBtn.getStyleClass().add("btn-card");
                webBtn.setOnAction(e -> openUrl.accept(outcome.releaseWebUrl()));
                MotionEffects.attachButtonPress(webBtn, reduceMotion);
                head.getChildren().add(webBtn);
            }

            Label msgLbl = new Label(outcome.message());
            msgLbl.getStyleClass().add("muted-text");
            msgLbl.setWrapText(true);

            VBox sub = new VBox(6, head, msgLbl);
            for (ReleasePublishService.AssetUploadOutcome asset : outcome.assetOutcomes()) {
                String state = asset.uploaded() ? "[已上传]" : (asset.skipped() ? "[已跳过]" : "[失败]");
                Label aLbl = new Label("• " + state + " " + asset.fileName()
                        + " (" + asset.platformKey() + ") → " + asset.message());
                aLbl.getStyleClass().add("muted-text");
                aLbl.setWrapText(true);
                sub.getChildren().add(aLbl);
            }
            sub.getStyleClass().add("g-subcard");
            sub.setPadding(new Insets(10, 12, 10, 12));
            wrapper.getChildren().add(sub);
        }

        if (report.manifestGenerated()) {
            StringBuilder mText = new StringBuilder("已更新清单：" + report.manifestPath());
            if (report.manifestCommitted()) {
                mText.append("（已精准提交）");
            }
            if (report.manifestPushResult() != null) {
                for (DistributionService.TargetPushReport pr : report.manifestPushResult().targetReports()) {
                    mText.append("\n• 分支同步 [").append(pr.remoteName()).append(" / ")
                            .append(pr.platform().displayName()).append("] → ").append(pr.message());
                }
            }
            Label mLbl = new Label(mText.toString());
            mLbl.getStyleClass().add("muted-text");
            mLbl.setWrapText(true);
            VBox mCard = new VBox(mLbl);
            mCard.getStyleClass().add("g-subcard-accent");
            mCard.setPadding(new Insets(10, 12, 10, 12));
            wrapper.getChildren().add(mCard);
        }

        resultPanel.getChildren().add(wrapper);
        MotionEffects.setAnimatedVisibility(resultPanel, true, reduceMotion);
        MotionEffects.playContentRefresh(wrapper, reduceMotion);
    }

    private static VBox sectionHeader(String titleText, String subtitleText) {
        Label t = new Label(titleText);
        t.getStyleClass().add("section-title");
        Label s = new Label(subtitleText);
        s.getStyleClass().add("muted-text");
        s.setWrapText(true);
        return new VBox(2, t, s);
    }

    private static VBox emptySubcard(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted-text");
        l.setWrapText(true);
        VBox v = new VBox(l);
        v.getStyleClass().add("g-subcard");
        v.setPadding(new Insets(12));
        return v;
    }

    private static String formatSizeMb(long bytes) {
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private record PackageDraft(
            Path file,
            String fileName,
            long sizeBytes,
            String platformKey,
            String sha256) {
        PackageDraft withPlatformKey(String nextKey) {
            return new PackageDraft(file, fileName, sizeBytes, nextKey, sha256);
        }
    }
}
