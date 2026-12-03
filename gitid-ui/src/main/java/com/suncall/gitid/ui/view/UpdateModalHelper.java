package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.update.UpdateCheckResult;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Shared optional/force remote update modal with live download progress bar and SHA-256 verification.
 */
public final class UpdateModalHelper {

    private UpdateModalHelper() {
    }

    public static void showUpdateDialog(
            GitIdCoreService core,
            AsyncRunner async,
            OverlayHost overlay,
            UpdateCheckResult result,
            Consumer<UserPreferences> onPrefsUpdated,
            Consumer<String> openUrl,
            Runnable exitApp) {
        boolean force = result.forceUpdate() || result.status() == UpdateCheckResult.UpdateStatus.FORCE_UPDATE;
        BooleanSupplier reduceMotion = () -> core.getPreferences().reduceMotion();

        Label badge = new Label(force ? "必须强制更新" : "发现新版本");
        badge.getStyleClass().add(force ? "badge-danger" : "badge-accent");

        Label title = new Label("GitID Desktop v" + result.latestVersion()
                + (result.releaseDate().isBlank() ? "" : " · " + result.releaseDate()));
        title.getStyleClass().add("section-title");

        Label meta = new Label("当前版本：v" + result.currentVersion()
                + (result.sourceUsed().isBlank() ? "" : "  |  更新源：" + result.sourceUsed())
                + (result.minSupportedVersion().isBlank() ? "" : "  |  最低要求：v" + result.minSupportedVersion()));
        meta.getStyleClass().add("muted-text");
        meta.setWrapText(true);

        Label msgLbl = new Label(result.message());
        msgLbl.getStyleClass().add("body-text");
        msgLbl.setWrapText(true);

        VBox logBox = new VBox(6);
        logBox.getStyleClass().add("g-subcard");
        logBox.setPadding(new Insets(12));
        Label logHeader = new Label("本次更新内容（Changelog）");
        logHeader.getStyleClass().add("card-title");
        logBox.getChildren().add(logHeader);
        if (result.changelog().isEmpty()) {
            Label none = new Label("• 常规功能优化与安全加固。");
            none.getStyleClass().add("muted-text");
            logBox.getChildren().add(none);
        } else {
            for (String item : result.changelog()) {
                Label l = new Label("• " + item);
                l.getStyleClass().add("body-text");
                l.setWrapText(true);
                logBox.getChildren().add(l);
            }
        }
        ScrollPane logScroll = new ScrollPane(logBox);
        logScroll.setFitToWidth(true);
        logScroll.setMaxHeight(200);

        ProgressBar progressBar = new ProgressBar(0);
        progressBar.setMaxWidth(Double.MAX_VALUE);
        progressBar.setVisible(false);
        progressBar.setManaged(false);
        Label progressLbl = new Label();
        progressLbl.getStyleClass().add("muted-text");
        progressLbl.setVisible(false);
        progressLbl.setManaged(false);

        VBox body = new VBox(12, new HBox(8, badge, title), meta, msgLbl, logScroll, progressBar, progressLbl);

        Button downloadBtn = new Button("立即下载并更新");
        downloadBtn.getStyleClass().add("btn-accent");
        MotionEffects.attachButtonPress(downloadBtn, reduceMotion);

        Button webBtn = new Button("网页查看发布");
        webBtn.getStyleClass().add("btn-card");
        webBtn.setVisible(result.releasePageUrl() != null && !result.releasePageUrl().isBlank());
        webBtn.setManaged(webBtn.isVisible());
        webBtn.setOnAction(e -> openUrl.accept(result.releasePageUrl()));
        MotionEffects.attachButtonPress(webBtn, reduceMotion);

        HBox footer = new HBox(10);
        footer.setAlignment(Pos.CENTER_RIGHT);

        if (force) {
            Button quitBtn = new Button("退出软件");
            quitBtn.getStyleClass().add("btn-danger");
            quitBtn.setOnAction(e -> exitApp.run());
            MotionEffects.attachButtonPress(quitBtn, reduceMotion);
            footer.getChildren().addAll(quitBtn, webBtn);
        } else {
            Button skipBtn = new Button("跳过此版本");
            skipBtn.getStyleClass().add("btn-sub");
            MotionEffects.attachButtonPress(skipBtn, reduceMotion);
            skipBtn.setOnAction(e -> {
                try {
                    UserPreferences saved = core.skipUpdateVersion(result.latestVersion());
                    if (onPrefsUpdated != null) {
                        onPrefsUpdated.accept(saved);
                    }
                    overlay.closeModal();
                    async.toast("已跳过 v" + result.latestVersion() + "（后续新版本仍会提示）");
                } catch (IOException ex) {
                    async.showInfo("保存失败", ex.getMessage());
                }
            });

            Button laterBtn = new Button("暂不更新");
            laterBtn.getStyleClass().add("btn-card");
            laterBtn.setOnAction(e -> overlay.closeModal());
            MotionEffects.attachButtonPress(laterBtn, reduceMotion);
            footer.getChildren().addAll(skipBtn, laterBtn, webBtn);
        }

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        footer.getChildren().addAll(sp, downloadBtn);

        downloadBtn.setOnAction(e -> {
            if (result.downloadUrl() == null || result.downloadUrl().isBlank()) {
                if (result.releasePageUrl() != null && !result.releasePageUrl().isBlank()) {
                    openUrl.accept(result.releasePageUrl());
                } else {
                    async.showInfo("未找到下载包", "清单未包含当前平台（" + core.currentPlatformKey() + "）安装包链接。");
                }
                return;
            }
            downloadBtn.setDisable(true);
            progressBar.setVisible(true);
            progressBar.setManaged(true);
            progressLbl.setVisible(true);
            progressLbl.setManaged(true);
            progressLbl.setText("正在连接下载源并校验 SHA-256…");

            Path targetDir = core.paths().dataDir().resolve("updates");
            async.run("正在下载安装包...", () -> core.updateService().downloadAndVerify(
                    result.downloadUrl(),
                    result.expectedSha256(),
                    targetDir,
                    (done, total) -> Platform.runLater(() -> {
                        if (total > 0) {
                            double ratio = Math.min(1.0, (double) done / total);
                            progressBar.setProgress(ratio);
                            progressLbl.setText(String.format("下载进度：%.1f%%（%d KB / %d KB）",
                                    ratio * 100, done / 1024, total / 1024));
                        } else {
                            progressBar.setProgress(-1);
                            progressLbl.setText("已下载 " + (done / 1024) + " KB…");
                        }
                    })),
                    downloaded -> {
                        progressBar.setProgress(1.0);
                        progressLbl.setText("✅ SHA-256 校验通过：" + downloaded.getFileName());
                        try {
                            core.updateService().openDownloadedInstaller(downloaded);
                            async.toast("已校验并打开安装包：" + downloaded.getFileName());
                        } catch (IOException ex) {
                            overlay.showInfo("安装包已就绪", "文件已通过 SHA-256 校验，请手动打开安装：\n" + downloaded);
                        }
                        downloadBtn.setDisable(false);
                    });
        });

        overlay.openModal(
                force ? "⚠️ 安全/重要版本强制更新" : "版本更新提醒",
                body,
                footer,
                560,
                !force
        );
    }
}
