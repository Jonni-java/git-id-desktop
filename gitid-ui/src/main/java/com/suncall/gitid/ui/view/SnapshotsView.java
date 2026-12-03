package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.model.SnapshotRecord;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Prototype Page 7: Snapshot history & one-click atomic rollback ("后悔药").
 */
public final class SnapshotsView extends VBox {

    private final GitIdCoreService core;
    private final AsyncRunner async;
    private final OverlayHost overlay;
    private final BooleanSupplier reduceMotion;

    private final VBox leftList = new VBox(8);
    private final VBox rightDetail = new VBox(12);
    private final Map<String, VBox> snapshotCards = new LinkedHashMap<>();
    private final List<String> snapshotOrder = new ArrayList<>();
    private List<SnapshotRecord> snapshots = List.of();
    private String selectedId;

    public SnapshotsView(
            GitIdCoreService core,
            AsyncRunner async,
            OverlayHost overlay,
            BooleanSupplier reduceMotion) {
        this.core = core;
        this.async = async;
        this.overlay = overlay;
        this.reduceMotion = reduceMotion;

        GridPane split = new GridPane();
        split.setHgap(14);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setPercentWidth(36);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setPercentWidth(64);
        split.getColumnConstraints().addAll(c1, c2);

        ScrollPane leftScroll = new ScrollPane(leftList);
        leftScroll.setFitToWidth(true);
        leftScroll.setPrefHeight(520);

        rightDetail.getStyleClass().add("g-card");
        rightDetail.setPadding(new Insets(18));

        split.add(leftScroll, 0, 0);
        split.add(rightDetail, 1, 0);

        VBox content = new VBox(16, buildHeader(), split);
        content.setPadding(new Insets(2));
        ScrollPane outer = new ScrollPane(content);
        outer.setFitToWidth(true);
        VBox.setVgrow(outer, Priority.ALWAYS);
        getChildren().add(outer);

        refresh();
    }

    public void refresh() {
        async.run("正在加载配置快照...", () -> core.listSnapshots(), list -> {
            this.snapshots = list;
            if (!list.isEmpty() && (selectedId == null || list.stream().noneMatch(s -> s.id().equals(selectedId)))) {
                selectedId = list.get(0).id();
            }
            render();
        });
    }

    private HBox buildHeader() {
        Label title = new Label("后悔药 · 撤销与配置快照");
        title.getStyleClass().add("page-title");
        Label sub = new Label("改坏了随时点回滚，原样恢复到改之前的状态");
        sub.getStyleClass().add("muted-text");
        VBox left = new VBox(3, title, sub);

        Button refreshBtn = new Button("刷新快照");
        refreshBtn.getStyleClass().add("btn-card");
        refreshBtn.setOnAction(e -> refresh());
        MotionEffects.attachButtonPress(refreshBtn, reduceMotion);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox row = new HBox(10, left, spacer, refreshBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private void render() {
        leftList.getChildren().clear();
        snapshotCards.clear();
        snapshotOrder.clear();
        rightDetail.getChildren().clear();

        if (snapshots.isEmpty()) {
            Label empty = new Label("暂无快照记录");
            empty.getStyleClass().add("muted-text");
            VBox card = new VBox(empty);
            card.getStyleClass().add("g-card");
            card.setPadding(new Insets(16));
            leftList.getChildren().add(card);

            Label rightEmpty = new Label("每次修改 ~/.ssh/config、known_hosts 或安装保护锁时，系统都会在此自动保存一份完整快照。");
            rightEmpty.getStyleClass().add("muted-text");
            rightEmpty.setWrapText(true);
            rightDetail.getChildren().add(rightEmpty);
            MotionEffects.playContentRefresh(rightDetail, reduceMotion);
            return;
        }

        SnapshotRecord selected = null;
        for (SnapshotRecord s : snapshots) {
            boolean active = s.id().equals(selectedId);
            if (active) {
                selected = s;
            }
            Label t = new Label(s.reason());
            t.getStyleClass().add("card-title");
            t.setWrapText(true);
            Label sub = new Label(s.createdAt() + " · " + s.files().size() + " 个文件");
            sub.getStyleClass().add("muted-text");

            VBox item = new VBox(4, t, sub);
            item.getStyleClass().add(active ? "g-card-accent" : "g-card");
            item.setPadding(new Insets(12));
            item.setCursor(javafx.scene.Cursor.HAND);
            item.setOnMouseClicked(e -> selectSnapshot(s));
            MotionEffects.attachCardHover(item, reduceMotion);
            snapshotCards.put(s.id(), item);
            snapshotOrder.add(s.id());
            leftList.getChildren().add(item);
        }
        MotionEffects.playStaggeredEnter(leftList.getChildren(), reduceMotion);

        if (selected != null) {
            renderRightDetail(selected, 1, false);
        }
    }

    private void selectSnapshot(SnapshotRecord target) {
        if (target.id().equals(selectedId)) {
            return;
        }
        int fromIdx = snapshotOrder.indexOf(selectedId);
        int toIdx = snapshotOrder.indexOf(target.id());
        int dir = (fromIdx < 0 || toIdx >= fromIdx) ? 1 : -1;
        this.selectedId = target.id();
        snapshotCards.forEach((id, card) -> {
            card.getStyleClass().removeAll("g-card", "g-card-accent");
            card.getStyleClass().add(id.equals(selectedId) ? "g-card-accent" : "g-card");
        });
        renderRightDetail(target, dir, true);
    }

    private void renderRightDetail(SnapshotRecord target, int direction, boolean animate) {
        rightDetail.getChildren().clear();

        Label title = new Label("快照详情（" + target.id() + "）");
        title.getStyleClass().add("section-title");

        String targetPathsText = target.files().isEmpty()
                ? "(无文件记录)"
                : target.files().stream().map(SnapshotRecord.SnapshotFileEntry::targetPath)
                        .reduce((a, b) -> a + "；" + b).orElse("");

        Button rollbackBtn = new Button("撤销回滚至此版本");
        rollbackBtn.getStyleClass().add("btn-soft");
        MotionEffects.attachButtonPress(rollbackBtn, reduceMotion);
        rollbackBtn.setOnAction(e -> overlay.showConfirm(
                "确认原子回滚配置",
                "将把目标文件恢复至快照保存时的内容",
                "目标文件：" + targetPathsText + "\n说明：" + target.reason(),
                "立即回滚",
                false,
                () -> async.run("正在回滚快照...", () -> core.rollbackSnapshot(target.id()), done -> {
                    refresh();
                    async.toast("✅ 已回滚快照：" + done.reason());
                })));

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(10, title, sp, rollbackBtn);
        top.setAlignment(Pos.CENTER_LEFT);

        VBox info = new VBox(8,
                new Label("改动说明：" + target.reason()),
                new Label("保存时间：" + target.createdAt()));
        for (SnapshotRecord.SnapshotFileEntry entry : target.files()) {
            info.getChildren().add(new Label("目标路径：" + entry.targetPath()
                    + (entry.existedBefore() ? "（备份：" + entry.backupPath() + "）" : "（新增前不存在）")));
        }
        info.getStyleClass().add("g-subcard");
        info.setPadding(new Insets(14));
        info.getChildren().forEach(n -> {
            n.getStyleClass().add("muted-text");
            ((Label) n).setWrapText(true);
        });

        rightDetail.getChildren().addAll(top, info);
        if (animate) {
            MotionEffects.playDirectionalSwitch(rightDetail, direction, reduceMotion);
        } else {
            MotionEffects.playContentRefresh(rightDetail, reduceMotion);
        }
    }
}
