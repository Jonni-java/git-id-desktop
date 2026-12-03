package com.suncall.gitid.ui.view;

import com.suncall.gitid.core.api.GitIdCoreService;
import com.suncall.gitid.core.inbox.InboxModels;
import com.suncall.gitid.core.model.BindingRecord;
import com.suncall.gitid.core.platform.PlatformModels;
import com.suncall.gitid.ui.component.AsyncRunner;
import com.suncall.gitid.ui.component.FloatingField;
import com.suncall.gitid.ui.component.MotionEffects;
import com.suncall.gitid.ui.component.OverlayHost;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Tab 2 of Prototype Page 4: Multi-platform PR/Issue Inbox cards with inline FloatingField reply,
 * GitCode auto-degradation banner, comment modal, and local author-preserving PR merge.
 */
public final class InboxView extends VBox {

    private final GitIdCoreService core;
    private final AsyncRunner async;
    private final OverlayHost overlay;
    private final BooleanSupplier reduceMotion;
    private final Consumer<String> openUrl;

    private final ComboBox<BindingRecord> projectFilter = new ComboBox<>();
    private final VBox degradationBox = new VBox(8);
    private final VBox cardsBox = new VBox(12);

    public InboxView(
            GitIdCoreService core,
            AsyncRunner async,
            OverlayHost overlay,
            BooleanSupplier reduceMotion,
            Consumer<String> openUrl) {
        super(12);
        this.core = core;
        this.async = async;
        this.overlay = overlay;
        this.reduceMotion = reduceMotion;
        this.openUrl = openUrl;

        projectFilter.setConverter(new StringConverter<>() {
            @Override
            public String toString(BindingRecord b) {
                return b == null ? "全部已绑定项目" : Path.of(b.targetPath()).getFileName().toString();
            }

            @Override
            public BindingRecord fromString(String s) {
                return null;
            }
        });
        MotionEffects.enhanceComboBox(projectFilter, reduceMotion);

        getChildren().addAll(buildTopStrip(), degradationBox, cardsBox);
        refreshProjects();
    }

    public void refreshProjects() {
        async.run("正在加载项目...", () -> core.bindings().listBindings(), bindings -> {
            projectFilter.getItems().clear();
            projectFilter.getItems().add(null);
            projectFilter.getItems().addAll(bindings);
            projectFilter.setValue(null);
        });
    }

    private HBox buildTopStrip() {
        Label info = new Label("集中接收 GitHub / Gitee / GitCode / GitLab 的 PR 与 Issue（点击右侧立即汇总拉取）");
        info.getStyleClass().add("muted-text");
        info.setWrapText(true);

        Button refreshBtn = new Button("立即刷新收件箱");
        refreshBtn.getStyleClass().add("btn-soft");
        refreshBtn.setOnAction(e -> fetchInbox());
        MotionEffects.attachButtonPress(refreshBtn, reduceMotion);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);

        HBox card = new HBox(10, projectFilter, info, sp, refreshBtn);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(12, 16, 12, 16));
        card.setAlignment(Pos.CENTER_LEFT);
        return card;
    }

    private void fetchInbox() {
        BindingRecord selected = projectFilter.getValue();
        async.run("正在从已绑定平台汇总 PR 与 Issue...", () -> selected == null
                ? core.inbox().fetchAllInbox()
                : core.inbox().fetchProjectInbox(selected.id()),
                this::renderResult);
    }

    private void renderResult(InboxModels.InboxSyncResult res) {
        degradationBox.getChildren().clear();
        for (InboxModels.PlatformDegradationNotice d : res.degradations()) {
            Label msg = new Label("⚠️ [" + d.platform().displayName() + " / " + d.remoteName() + "] " + d.reason());
            msg.getStyleClass().add("muted-text");
            msg.setWrapText(true);
            HBox row = new HBox(10, msg);
            HBox.setHgrow(msg, Priority.ALWAYS);
            row.getStyleClass().add("g-card");
            row.setPadding(new Insets(12, 16, 12, 16));
            row.setAlignment(Pos.CENTER_LEFT);
            if (d.fallbackWebUrl() != null && !d.fallbackWebUrl().isBlank()) {
                Button openBtn = new Button("网页查看 / 回复");
                openBtn.getStyleClass().add("btn-sub");
                openBtn.setOnAction(e -> openUrl.accept(d.fallbackWebUrl()));
                MotionEffects.attachButtonPress(openBtn, reduceMotion);
                row.getChildren().add(openBtn);
            }
            degradationBox.getChildren().add(row);
        }
        MotionEffects.playStaggeredEnter(degradationBox.getChildren(), reduceMotion);

        cardsBox.getChildren().clear();
        if (res.entries().isEmpty()) {
            Label t = new Label("暂无待处理 PR / Issue");
            t.getStyleClass().add("card-title");
            Label d = new Label("点击上方「立即刷新收件箱」拉取各平台最新动态；未配置 PAT 令牌的平台会自动给出网页快捷入口。");
            d.getStyleClass().add("muted-text");
            VBox card = new VBox(4, t, d);
            card.getStyleClass().add("g-card");
            card.setPadding(new Insets(18));
            cardsBox.getChildren().add(card);
            MotionEffects.playContentRefresh(card, reduceMotion);
            return;
        }

        for (InboxModels.ProjectInboxEntry entry : res.entries()) {
            cardsBox.getChildren().add(buildEntryCard(entry));
        }
        MotionEffects.playStaggeredEnter(cardsBox.getChildren(), reduceMotion);
    }

    private VBox buildEntryCard(InboxModels.ProjectInboxEntry entry) {
        PlatformModels.PlatformInboxItem item = entry.item();
        boolean isPr = item.type() == PlatformModels.InboxItemType.PULL_REQUEST;

        Label badge = new Label(item.platform().displayName() + " · " + (isPr ? "PR #" : "Issue #") + item.number());
        badge.getStyleClass().add(isPr ? "badge-danger" : "badge-soft");

        Label title = new Label(item.title());
        title.getStyleClass().add("section-title");
        title.setWrapText(true);

        Label author = new Label("贡献者：@" + item.author() + " · 将使用「" + entry.accountLabel() + "」回复");
        author.getStyleClass().add("muted-text");

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(8, badge, title, sp, author);
        top.setAlignment(Pos.CENTER_LEFT);

        Label tip = new Label(isPr
                ? "防冲突提醒：请勿在镜像平台网页直接点合并，建议拉回本地保留原作者署名合并后再一键推全平台。"
                : "点击「查看对话」可阅读详情并直接用隔离身份回复。");
        tip.getStyleClass().addAll("muted-text", "g-subcard");
        tip.setPadding(new Insets(10, 12, 10, 12));
        tip.setMaxWidth(Double.MAX_VALUE);
        tip.setWrapText(true);

        FloatingField replyField = new FloatingField("直接回复评论（将代你使用「" + entry.accountLabel() + "」发送）", false);
        replyField.setReduceMotion(reduceMotion.getAsBoolean());
        Button sendBtn = new Button("发送回复");
        sendBtn.getStyleClass().add("btn-soft");
        MotionEffects.attachButtonPress(sendBtn, reduceMotion);
        sendBtn.setOnAction(e -> async.run("正在发送隔离评论...", () -> core.inbox().replyComment(
                entry.bindingId(), entry.targetId(), item.type(), item.number(), replyField.getText()
        ), out -> {
            if (out.degraded()) {
                overlay.showInfo("接口降级提醒", out.warningMessage());
            } else {
                replyField.clear();
                async.toast("✅ 评论已发送到 " + item.platform().displayName() + " #" + item.number());
            }
        }));
        replyField.withRightAction(sendBtn);

        Button commentsBtn = new Button("查看对话");
        commentsBtn.getStyleClass().add("btn-card");
        commentsBtn.setOnAction(e -> openCommentsModal(entry));
        MotionEffects.attachButtonPress(commentsBtn, reduceMotion);

        HBox actionRow = new HBox(8, replyField, commentsBtn);
        HBox.setHgrow(replyField, Priority.ALWAYS);
        actionRow.setAlignment(Pos.CENTER_LEFT);

        if (isPr) {
            Button pullBtn = new Button("拉到本地合并（保留作者署名）");
            pullBtn.getStyleClass().add("btn-accent");
            MotionEffects.attachButtonPress(pullBtn, reduceMotion);
            pullBtn.setOnAction(e -> async.run("正在拉取并本地合并 PR #" + item.number() + "...", () ->
                    core.inbox().pullAndMergePrLocally(
                            entry.bindingId(), entry.targetId(), item.number(), InboxModels.LocalMergeMode.MERGE_INTO_CURRENT),
                    res -> {
                        if (res.success()) {
                            async.toast("✅ 已保留原作者署名合并至本地主分支，可去一键分发全部平台");
                        } else {
                            overlay.showInfo("已安全拦截", res.message() + "\n\n建议：" + res.suggestedNextStep());
                        }
                    }));

            Button closeBtn = new Button("答谢并关闭");
            closeBtn.getStyleClass().add("btn-sub");
            MotionEffects.attachButtonPress(closeBtn, reduceMotion);
            closeBtn.setOnAction(e -> async.run("正在留言答谢并关闭 PR...", () ->
                    core.inbox().closePullRequest(
                            entry.bindingId(), entry.targetId(), item.number(),
                            "已在本地合并并同步分发至全平台，感谢你的贡献！"),
                    out -> async.toast(out.degraded() ? "操作已降级，请前往网页确认" : "已留言答谢并关闭 PR #" + item.number())));

            actionRow.getChildren().addAll(pullBtn, closeBtn);
        }

        VBox card = new VBox(10, top, tip, actionRow);
        card.getStyleClass().add("g-card");
        card.setPadding(new Insets(16));
        return card;
    }

    private void openCommentsModal(InboxModels.ProjectInboxEntry entry) {
        async.run("正在加载历史评论...", () -> core.inbox().listComments(
                entry.bindingId(), entry.targetId(), entry.item().type(), entry.item().number()
        ), out -> {
            TextArea area = new TextArea();
            area.setEditable(false);
            area.setWrapText(true);
            area.setPrefRowCount(12);
            if (out.degraded()) {
                area.setText("接口降级：" + out.warningMessage());
            } else if (out.data() == null || out.data().isEmpty()) {
                area.setText("暂无历史评论。");
            } else {
                StringBuilder sb = new StringBuilder();
                for (PlatformModels.PlatformComment c : out.data()) {
                    sb.append("@").append(c.author()).append(" (").append(c.createdAt()).append(")\n")
                            .append(c.body()).append("\n\n");
                }
                area.setText(sb.toString());
            }
            overlay.openModal("#" + entry.item().number() + " " + entry.item().title(), area, null, 580);
        });
    }
}
