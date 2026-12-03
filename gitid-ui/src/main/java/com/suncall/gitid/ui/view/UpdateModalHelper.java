package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.UserPreferences;
import com.suncall.gitid.core.update.SemVer;
import com.suncall.gitid.core.update.UpdateCheckResult;
import com.suncall.gitid.ui.component.AppFonts;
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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
        logScroll.setMinHeight(200);
        logScroll.setPrefHeight(280);
        logScroll.setMaxHeight(360);
        VBox.setVgrow(logScroll, Priority.ALWAYS);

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
                620,
                !force
        );
    }

    public record ReleaseNote(String version, String date, List<String> items) {
    }

    private static final Pattern VERSION_HEADER_PATTERN =
            Pattern.compile("^##\\s+v?([0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.]+)?)\\s*(?:\\(([^)]+)\\))?.*$");

    public static List<ReleaseNote> loadEmbeddedChangelog() {
        String raw = "";
        try (InputStream in = UpdateModalHelper.class.getResourceAsStream("/docs/CHANGELOG.md")) {
            if (in != null) {
                raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
        }
        List<ReleaseNote> notes = new ArrayList<>();
        String curVer = null;
        String curDate = "";
        List<String> curItems = new ArrayList<>();
        String curSection = "";

        for (String line : raw.replace("\r\n", "\n").split("\n")) {
            String trimmed = line.trim();
            Matcher hm = VERSION_HEADER_PATTERN.matcher(trimmed);
            if (hm.matches()) {
                if (curVer != null) {
                    notes.add(new ReleaseNote(curVer, curDate, List.copyOf(curItems)));
                }
                curVer = hm.group(1);
                curDate = hm.group(2) != null ? hm.group(2).trim() : "";
                curItems = new ArrayList<>();
                curSection = "";
                continue;
            }
            if (curVer == null) {
                continue;
            }
            if (trimmed.startsWith("### ")) {
                curSection = trimmed.substring(4).trim();
                curItems.add("[" + curSection + "]");
            } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                String text = trimmed.substring(2).trim().replace("**", "").replace("`", "");
                if (!text.isEmpty()) {
                    curItems.add(text);
                }
            }
        }
        if (curVer != null) {
            notes.add(new ReleaseNote(curVer, curDate, List.copyOf(curItems)));
        }
        return notes;
    }

    /**
     * Post-update / first-launch "What's New" dialog showing current release highlights and marking version as seen.
     */
    public static void showWhatsNewDialog(
            GitIdCoreService core,
            OverlayHost overlay,
            String previousVersion,
            Consumer<UserPreferences> onPrefsUpdated,
            Runnable onCheckUpdate) {
        String curVer = core.currentAppVersion();
        String prevNormalized = (previousVersion == null || previousVersion.isBlank())
                ? ""
                : SemVer.parse(previousVersion).formatted();
        boolean upgraded = !prevNormalized.isEmpty() && !prevNormalized.equals(curVer);
        BooleanSupplier reduceMotion = () -> core.getPreferences().reduceMotion();

        try {
            UserPreferences saved = core.markVersionSeen(curVer);
            if (onPrefsUpdated != null) {
                onPrefsUpdated.accept(saved);
            }
        } catch (IOException ignored) {
        }

        List<ReleaseNote> notes = loadEmbeddedChangelog();
        ReleaseNote currentNote = notes.stream()
                .filter(n -> SemVer.parse(n.version()).formatted().equals(curVer))
                .findFirst()
                .orElse(notes.isEmpty() ? new ReleaseNote(curVer, "", List.of("常规功能完善与稳定性增强。")) : notes.get(0));

        Label badge = new Label(upgraded ? "✨ 已更新至新版本" : "✨ 欢迎使用当前版本");
        badge.getStyleClass().add("badge-accent");

        Label title = new Label("GitID Desktop v" + curVer
                + (currentNote.date().isBlank() ? "" : " · " + currentNote.date()));
        title.getStyleClass().add("section-title");
        if (AppFonts.isAsciiOnly(title.getText())) {
            title.getStyleClass().add("mono-text");
        }

        Label sub = new Label(upgraded
                ? "已从 v" + prevNormalized + " 平滑升级到 v" + curVer + "，以下是本次更新重点内容："
                : "当前运行版本：v" + curVer + "。以下是本版本核心亮点与更新记录：");
        sub.getStyleClass().add("body-text");
        sub.setWrapText(true);

        VBox content = new VBox(10);
        content.getChildren().add(buildReleaseNoteCard(currentNote, true));

        List<ReleaseNote> olderNotes = notes.stream()
                .filter(n -> !n.version().equals(currentNote.version()))
                .toList();
        for (ReleaseNote older : olderNotes) {
            content.getChildren().add(buildReleaseNoteCard(older, false));
        }

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setMinHeight(260);
        scroll.setPrefHeight(380);
        scroll.setMaxHeight(440);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox body = new VBox(12, new HBox(8, badge, title), sub, scroll);

        Button checkBtn = new Button("检查更新");
        checkBtn.getStyleClass().add("btn-card");
        MotionEffects.attachButtonPress(checkBtn, reduceMotion);
        checkBtn.setOnAction(e -> {
            overlay.closeModal();
            if (onCheckUpdate != null) {
                onCheckUpdate.run();
            }
        });

        Button okBtn = new Button("我知道了，开始使用");
        okBtn.getStyleClass().add("btn-accent");
        MotionEffects.attachButtonPress(okBtn, reduceMotion);
        okBtn.setOnAction(e -> overlay.closeModal());

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox footer = new HBox(10, checkBtn, sp, okBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        overlay.openModal(
                upgraded ? "✨ 更新成功 · 版本亮点" : "✨ 版本更新日志 · v" + curVer,
                body,
                footer,
                640
        );
    }

    public static void showChangelogDialog(
            GitIdCoreService core,
            OverlayHost overlay,
            Runnable onCheckUpdate) {
        String curVer = core.currentAppVersion();
        BooleanSupplier reduceMotion = () -> core.getPreferences().reduceMotion();
        List<ReleaseNote> notes = loadEmbeddedChangelog();

        VBox content = new VBox(10);
        if (notes.isEmpty()) {
            content.getChildren().add(buildReleaseNoteCard(
                    new ReleaseNote(curVer, "", List.of("暂无内置历史日志记录。")), true));
        } else {
            for (ReleaseNote note : notes) {
                boolean isCurrent = SemVer.parse(note.version()).formatted().equals(curVer);
                content.getChildren().add(buildReleaseNoteCard(note, isCurrent));
            }
        }

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setMinHeight(320);
        scroll.setPrefHeight(440);
        scroll.setMaxHeight(480);

        Button checkBtn = new Button("检查更新");
        checkBtn.getStyleClass().add("btn-soft");
        MotionEffects.attachButtonPress(checkBtn, reduceMotion);
        checkBtn.setOnAction(e -> {
            overlay.closeModal();
            if (onCheckUpdate != null) {
                onCheckUpdate.run();
            }
        });

        Button closeBtn = new Button("关闭");
        closeBtn.getStyleClass().add("btn-accent");
        MotionEffects.attachButtonPress(closeBtn, reduceMotion);
        closeBtn.setOnAction(e -> overlay.closeModal());

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox footer = new HBox(10, checkBtn, sp, closeBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        overlay.openModal("版本更新日志（当前 v" + curVer + "）", scroll, footer, 660);
    }

    private static VBox buildReleaseNoteCard(ReleaseNote note, boolean isCurrent) {
        Label verLbl = new Label("v" + note.version() + (note.date().isBlank() ? "" : "  ·  " + note.date()));
        verLbl.getStyleClass().add("card-title");
        if (AppFonts.isAsciiOnly(verLbl.getText())) {
            verLbl.getStyleClass().add("mono-text");
        }
        HBox head = new HBox(8, verLbl);
        head.setAlignment(Pos.CENTER_LEFT);
        if (isCurrent) {
            Label curBadge = new Label("当前版本");
            curBadge.getStyleClass().add("badge-ok");
            head.getChildren().add(curBadge);
        }

        VBox card = new VBox(6, head);
        card.getStyleClass().add("g-subcard");
        card.setPadding(new Insets(12));
        for (String item : note.items()) {
            if (item.startsWith("[") && item.endsWith("]") && item.length() > 2) {
                Label secLbl = new Label(item.substring(1, item.length() - 1));
                secLbl.getStyleClass().add("accent-text");
                secLbl.setPadding(new Insets(4, 0, 0, 0));
                card.getChildren().add(secLbl);
            } else {
                Label itemLbl = new Label("• " + item);
                itemLbl.getStyleClass().add("body-text");
                itemLbl.setWrapText(true);
                card.getChildren().add(itemLbl);
            }
        }
        return card;
    }
}
