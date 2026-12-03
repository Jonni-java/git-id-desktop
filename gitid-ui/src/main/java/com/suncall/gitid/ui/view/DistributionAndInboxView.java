package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import com.suncall.gitid.ui.component.SegmentedSlider;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Prototype Page 4 wrapper combining "1 主 N 从一键分发" and "PR / Issue 收件箱" under a single SegmentedSlider.
 */
public final class DistributionAndInboxView extends VBox {

    private final DistributionView distributionView;
    private final InboxView inboxView;
    private final SegmentedSlider tabSlider;
    private final BooleanSupplier reduceMotion;
    private final StackPane tabHost = new StackPane();
    private String currentTabKey = "push";

    public DistributionAndInboxView(
            GitIdCoreService core,
            AsyncRunner async,
            OverlayHost overlay,
            BooleanSupplier reduceMotion,
            Runnable onDataChanged,
            Consumer<String> openUrl) {
        this.reduceMotion = reduceMotion;
        this.distributionView = new DistributionView(core, async, overlay, reduceMotion, onDataChanged);
        this.inboxView = new InboxView(core, async, overlay, reduceMotion, openUrl);
        this.tabSlider = new SegmentedSlider(
                List.of(
                        new SegmentedSlider.Option("push", "1 主 N 从一键分发"),
                        new SegmentedSlider.Option("inbox", "PR / Issue 收件箱")),
                "push",
                SegmentedSlider.Style.ACCENT,
                reduceMotion,
                this::switchTab);

        tabHost.getChildren().setAll(distributionView);

        VBox content = new VBox(16, buildHeader(), tabHost);
        content.setPadding(new Insets(2));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().add(scroll);
    }

    public void refresh() {
        distributionView.refresh();
        inboxView.refreshProjects();
    }

    public void selectTab(String key) {
        tabSlider.select(key, true);
    }

    private HBox buildHeader() {
        Label title = new Label("多平台一键分发 & 开源收件箱");
        title.getStyleClass().add("page-title");
        Label sub = new Label("只维护 1 份代码，一键推到 GitHub / Gitee / GitCode；统一接收并安全合并各平台 PR");
        sub.getStyleClass().add("muted-text");
        VBox left = new VBox(3, title, sub);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);

        HBox row = new HBox(12, left, sp, tabSlider);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private void switchTab(String key) {
        int dir = tabSlider.indexOf(key) >= tabSlider.indexOf(currentTabKey) ? 1 : -1;
        this.currentTabKey = key;
        Node target = "inbox".equals(key) ? inboxView : distributionView;
        tabHost.getChildren().setAll(target);
        MotionEffects.playHorizontalSwitch(target, dir, reduceMotion);
    }
}
