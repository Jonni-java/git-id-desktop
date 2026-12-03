package com.suncall.gitid.ui.component;

import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.util.function.BooleanSupplier;

/**
 * Top-layer overlay manager providing prototype-accurate animated right slide-out drawers,
 * centered glass modal dialogs, and bottom toast notifications (zero native JavaFX Alerts).
 */
public final class OverlayHost extends StackPane {

    private final BooleanSupplier reduceMotion;

    private final StackPane drawerBackdrop = new StackPane();
    private final VBox drawerPanel = new VBox();
    private final StackPane modalBackdrop = new StackPane();
    private final VBox modalBox = new VBox();
    private final Label toastLabel = new Label();
    private PauseTransition activeToastTimer;
    private ParallelTransition activeDrawerAnim;
    private ParallelTransition activeModalAnim;
    private long drawerSessionId = 0;
    private long modalSessionId = 0;
    private boolean modalDismissible = true;

    public OverlayHost(BooleanSupplier reduceMotion) {
        this.reduceMotion = reduceMotion;
        setPickOnBounds(false);

        setupDrawerLayer();
        setupModalLayer();
        setupToastLayer();

        getChildren().addAll(drawerBackdrop, modalBackdrop, toastLabel);
    }

    private void setupDrawerLayer() {
        drawerBackdrop.getStyleClass().add("overlay-scrim");
        drawerBackdrop.setVisible(false);
        drawerBackdrop.setManaged(false);
        drawerBackdrop.setAlignment(Pos.CENTER_RIGHT);
        drawerBackdrop.setOnMouseClicked(e -> {
            if (e.getTarget() == drawerBackdrop) {
                closeDrawer();
            }
        });

        drawerPanel.getStyleClass().add("drawer-panel");
        drawerPanel.setMaxWidth(455);
        drawerPanel.setPrefWidth(455);
        drawerPanel.setMinWidth(380);
        drawerPanel.setMaxHeight(Double.MAX_VALUE);
        drawerBackdrop.getChildren().add(drawerPanel);
    }

    private void setupModalLayer() {
        modalBackdrop.getStyleClass().add("overlay-scrim");
        modalBackdrop.setVisible(false);
        modalBackdrop.setManaged(false);
        modalBackdrop.setAlignment(Pos.CENTER);
        modalBackdrop.setPadding(new Insets(24));
        modalBackdrop.setOnMouseClicked(e -> {
            if (e.getTarget() == modalBackdrop && modalDismissible) {
                closeModal();
            }
        });

        modalBox.getStyleClass().add("modal-box");
        modalBox.setMaxHeight(Region.USE_PREF_SIZE);
        modalBackdrop.getChildren().add(modalBox);
    }

    private void setupToastLayer() {
        toastLabel.getStyleClass().add("toast-pill");
        toastLabel.setVisible(false);
        toastLabel.setManaged(false);
        toastLabel.setMouseTransparent(true);
        toastLabel.setMaxWidth(520);
        toastLabel.setWrapText(true);
        StackPane.setAlignment(toastLabel, Pos.BOTTOM_CENTER);
        StackPane.setMargin(toastLabel, new Insets(0, 20, 22, 20));
    }

    public void openDrawer(String title, String subtitle, Node body, Node footer) {
        drawerPanel.getChildren().clear();

        Label t = new Label(title);
        t.getStyleClass().add("section-title");
        VBox titleCol = new VBox(2, t);
        if (subtitle != null && !subtitle.isBlank()) {
            Label sub = new Label(subtitle);
            sub.getStyleClass().add("muted-text");
            if (AppFonts.isAsciiOnly(subtitle)) {
                sub.getStyleClass().add("mono-text");
            }
            titleCol.getChildren().add(sub);
        }

        Button closeBtn = new Button();
        closeBtn.setGraphic(UiIcons.close());
        closeBtn.getStyleClass().add("btn-icon");
        closeBtn.setOnAction(e -> closeDrawer());
        MotionEffects.attachButtonPress(closeBtn, reduceMotion);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(12, titleCol, spacer, closeBtn);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(16, 18, 14, 18));
        header.setStyle("-fx-border-color: transparent transparent -app-border transparent; -fx-border-width: 1;");

        StackPane bodyWrap = new StackPane(body);
        bodyWrap.setPadding(new Insets(16, 18, 16, 18));
        bodyWrap.setMaxHeight(540);
        VBox.setVgrow(bodyWrap, Priority.ALWAYS);

        drawerPanel.getChildren().addAll(header, bodyWrap);
        if (footer != null) {
            HBox footerWrap = new HBox(footer);
            footerWrap.setAlignment(Pos.CENTER_RIGHT);
            HBox.setHgrow(footer, Priority.ALWAYS);
            footerWrap.setPadding(new Insets(14, 18, 14, 18));
            footerWrap.setStyle("-fx-border-color: -app-border transparent transparent transparent; -fx-border-width: 1;");
            drawerPanel.getChildren().add(footerWrap);
        }

        ++drawerSessionId;
        if (activeDrawerAnim != null) {
            activeDrawerAnim.stop();
            activeDrawerAnim = null;
        }
        drawerBackdrop.setVisible(true);
        drawerBackdrop.setManaged(true);

        if (reduceMotion.getAsBoolean()) {
            drawerBackdrop.setOpacity(1.0);
            drawerPanel.setTranslateX(0);
            return;
        }
        drawerBackdrop.setOpacity(0.0);
        drawerPanel.setTranslateX(460);

        FadeTransition fade = new FadeTransition(Duration.millis(220), drawerBackdrop);
        fade.setInterpolator(MotionEffects.SMOOTH);
        fade.setToValue(1.0);

        TranslateTransition slide = new TranslateTransition(Duration.millis(300), drawerPanel);
        slide.setInterpolator(MotionEffects.SPRING);
        slide.setToX(0);

        activeDrawerAnim = new ParallelTransition(fade, slide);
        activeDrawerAnim.play();
    }

    public void closeDrawer() {
        long session = ++drawerSessionId;
        if (activeDrawerAnim != null) {
            activeDrawerAnim.stop();
            activeDrawerAnim = null;
        }
        if (!drawerBackdrop.isVisible()) {
            return;
        }
        if (reduceMotion.getAsBoolean()) {
            drawerBackdrop.setVisible(false);
            drawerBackdrop.setManaged(false);
            return;
        }
        FadeTransition fade = new FadeTransition(Duration.millis(180), drawerBackdrop);
        fade.setInterpolator(MotionEffects.SMOOTH);
        fade.setToValue(0.0);

        TranslateTransition slide = new TranslateTransition(Duration.millis(220), drawerPanel);
        slide.setInterpolator(MotionEffects.SPRING);
        slide.setToX(460);

        ParallelTransition pt = new ParallelTransition(fade, slide);
        pt.setOnFinished(e -> {
            if (drawerSessionId != session) {
                return;
            }
            drawerBackdrop.setVisible(false);
            drawerBackdrop.setManaged(false);
        });
        activeDrawerAnim = pt;
        pt.play();
    }

    public void openModal(String title, Node body, Node footer, double maxWidth) {
        openModal(title, body, footer, maxWidth, true);
    }

    public void openModal(String title, Node body, Node footer, double maxWidth, boolean dismissible) {
        this.modalDismissible = dismissible;
        modalBox.getChildren().clear();
        modalBox.setMaxWidth(maxWidth);
        modalBox.setPrefWidth(maxWidth);

        Label t = new Label(title);
        t.getStyleClass().add("section-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(12, t, spacer);
        if (dismissible) {
            Button closeBtn = new Button();
            closeBtn.setGraphic(UiIcons.close());
            closeBtn.getStyleClass().add("btn-icon");
            closeBtn.setOnAction(e -> closeModal());
            MotionEffects.attachButtonPress(closeBtn, reduceMotion);
            header.getChildren().add(closeBtn);
        }
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(14, 18, 12, 18));
        header.setStyle("-fx-border-color: transparent transparent -app-border transparent; -fx-border-width: 1;");

        StackPane bodyWrap = new StackPane(body);
        bodyWrap.setPadding(new Insets(16, 18, 16, 18));
        bodyWrap.setMaxHeight(540);
        VBox.setVgrow(bodyWrap, Priority.ALWAYS);

        modalBox.getChildren().addAll(header, bodyWrap);
        if (footer != null) {
            HBox footerWrap = new HBox(footer);
            footerWrap.setAlignment(Pos.CENTER_RIGHT);
            HBox.setHgrow(footer, Priority.ALWAYS);
            footerWrap.setPadding(new Insets(12, 18, 12, 18));
            footerWrap.setStyle("-fx-border-color: -app-border transparent transparent transparent; -fx-border-width: 1;");
            modalBox.getChildren().add(footerWrap);
        }

        ++modalSessionId;
        if (activeModalAnim != null) {
            activeModalAnim.stop();
            activeModalAnim = null;
        }
        modalBackdrop.setVisible(true);
        modalBackdrop.setManaged(true);

        if (reduceMotion.getAsBoolean()) {
            modalBackdrop.setOpacity(1.0);
            modalBox.setOpacity(1.0);
            modalBox.setScaleX(1.0);
            modalBox.setScaleY(1.0);
            modalBox.setTranslateY(0);
            return;
        }
        modalBackdrop.setOpacity(0.0);
        modalBox.setOpacity(0.0);
        modalBox.setScaleX(0.93);
        modalBox.setScaleY(0.93);
        modalBox.setTranslateY(12);

        FadeTransition bgFade = new FadeTransition(Duration.millis(200), modalBackdrop);
        bgFade.setInterpolator(MotionEffects.SMOOTH);
        bgFade.setToValue(1.0);

        FadeTransition boxFade = new FadeTransition(Duration.millis(220), modalBox);
        boxFade.setInterpolator(MotionEffects.SMOOTH);
        boxFade.setToValue(1.0);

        ScaleTransition boxScale = new ScaleTransition(Duration.millis(260), modalBox);
        boxScale.setInterpolator(MotionEffects.SPRING);
        boxScale.setToX(1.0);
        boxScale.setToY(1.0);

        TranslateTransition boxY = new TranslateTransition(Duration.millis(260), modalBox);
        boxY.setInterpolator(MotionEffects.SPRING);
        boxY.setToY(0);

        activeModalAnim = new ParallelTransition(bgFade, boxFade, boxScale, boxY);
        activeModalAnim.play();
    }

    public void closeModal() {
        long session = ++modalSessionId;
        if (activeModalAnim != null) {
            activeModalAnim.stop();
            activeModalAnim = null;
        }
        if (!modalBackdrop.isVisible()) {
            return;
        }
        if (reduceMotion.getAsBoolean()) {
            modalBackdrop.setVisible(false);
            modalBackdrop.setManaged(false);
            modalBox.setOpacity(1.0);
            modalBox.setScaleX(1.0);
            modalBox.setScaleY(1.0);
            modalBox.setTranslateY(0);
            return;
        }
        FadeTransition bgFade = new FadeTransition(Duration.millis(160), modalBackdrop);
        bgFade.setInterpolator(MotionEffects.SMOOTH);
        bgFade.setToValue(0.0);

        FadeTransition boxFade = new FadeTransition(Duration.millis(150), modalBox);
        boxFade.setInterpolator(MotionEffects.SMOOTH);
        boxFade.setToValue(0.0);

        ScaleTransition boxScale = new ScaleTransition(Duration.millis(170), modalBox);
        boxScale.setInterpolator(MotionEffects.SMOOTH);
        boxScale.setToX(0.95);
        boxScale.setToY(0.95);

        TranslateTransition boxY = new TranslateTransition(Duration.millis(170), modalBox);
        boxY.setInterpolator(MotionEffects.SMOOTH);
        boxY.setToY(10);

        ParallelTransition pt = new ParallelTransition(bgFade, boxFade, boxScale, boxY);
        pt.setOnFinished(e -> {
            if (modalSessionId != session) {
                return;
            }
            modalBackdrop.setVisible(false);
            modalBackdrop.setManaged(false);
            modalBox.setOpacity(1.0);
            modalBox.setScaleX(1.0);
            modalBox.setScaleY(1.0);
            modalBox.setTranslateY(0);
        });
        activeModalAnim = pt;
        pt.play();
    }

    public void showInfo(String title, String content) {
        Label text = new Label(content == null ? "" : content);
        text.getStyleClass().add("body-text");
        text.setWrapText(true);
        text.setMaxWidth(Double.MAX_VALUE);

        VBox box = new VBox(text);
        box.getStyleClass().add("g-subcard");
        box.setPadding(new Insets(14));

        Button okBtn = new Button("我知道了");
        okBtn.getStyleClass().add("btn-accent");
        okBtn.setOnAction(e -> closeModal());
        MotionEffects.attachButtonPress(okBtn, reduceMotion);
        HBox footer = new HBox(okBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        openModal(title, box, footer, 500);
    }

    public void showConfirm(
            String title,
            String header,
            String content,
            String confirmLabel,
            boolean danger,
            Runnable onConfirm) {
        Label h = new Label(header);
        h.getStyleClass().add("card-title");
        h.setWrapText(true);

        Label c = new Label(content == null ? "" : content);
        c.getStyleClass().add("muted-text");
        c.setWrapText(true);

        VBox body = new VBox(8, h, c);
        body.getStyleClass().add("g-subcard");
        body.setPadding(new Insets(14));

        Button cancelBtn = new Button("取消");
        cancelBtn.getStyleClass().add("btn-card");
        cancelBtn.setOnAction(e -> closeModal());
        MotionEffects.attachButtonPress(cancelBtn, reduceMotion);

        Button okBtn = new Button(confirmLabel);
        okBtn.getStyleClass().add(danger ? "btn-danger-solid" : "btn-accent");
        MotionEffects.attachButtonPress(okBtn, reduceMotion);
        okBtn.setOnAction(e -> {
            closeModal();
            if (onConfirm != null) {
                onConfirm.run();
            }
        });

        HBox footer = new HBox(10, cancelBtn, okBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);
        openModal(title, body, footer, 520);
    }

    public void showToast(String message) {
        if (activeToastTimer != null) {
            activeToastTimer.stop();
        }
        toastLabel.setText(message);
        toastLabel.setVisible(true);
        toastLabel.setManaged(true);

        if (reduceMotion.getAsBoolean()) {
            toastLabel.setOpacity(1.0);
            toastLabel.setTranslateY(0);
        } else {
            toastLabel.setOpacity(0.0);
            toastLabel.setTranslateY(12);
            FadeTransition ft = new FadeTransition(Duration.millis(200), toastLabel);
            ft.setToValue(1.0);
            TranslateTransition tt = new TranslateTransition(Duration.millis(220), toastLabel);
            tt.setInterpolator(MotionEffects.SPRING);
            tt.setToY(0);
            new ParallelTransition(ft, tt).play();
        }

        activeToastTimer = new PauseTransition(Duration.millis(2800));
        activeToastTimer.setOnFinished(e -> {
            if (reduceMotion.getAsBoolean()) {
                toastLabel.setVisible(false);
                toastLabel.setManaged(false);
                return;
            }
            FadeTransition hide = new FadeTransition(Duration.millis(200), toastLabel);
            hide.setToValue(0.0);
            hide.setOnFinished(ev -> {
                toastLabel.setVisible(false);
                toastLabel.setManaged(false);
            });
            hide.play();
        });
        activeToastTimer.play();
    }
}
