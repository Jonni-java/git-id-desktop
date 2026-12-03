package com.suncall.gitid.ui.component;

import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Prototype-matching segmented pill slider with animated sliding indicator (ACCENT or SOFT style).
 */
public final class SegmentedSlider extends StackPane {

    public enum Style {
        ACCENT,
        SOFT
    }

    public record Option(String key, String label) {
    }

    private final Style style;
    private final BooleanSupplier reduceMotion;
    private final Consumer<String> onSelect;
    private final Region pill = new Region();
    private final HBox buttonRow = new HBox(2);
    private final Map<String, Button> buttons = new LinkedHashMap<>();
    private final List<String> keyOrder = new ArrayList<>();
    private String activeKey;
    private Timeline activeAnim;
    private double pillHeight;

    public SegmentedSlider(
            List<Option> options,
            String initialKey,
            Style style,
            BooleanSupplier reduceMotion,
            Consumer<String> onSelect) {
        this.style = style;
        this.reduceMotion = reduceMotion;
        this.onSelect = onSelect;
        this.activeKey = initialKey;

        getStyleClass().add("slider-track");
        setAlignment(Pos.CENTER_LEFT);
        setMaxWidth(Region.USE_PREF_SIZE);

        pill.getStyleClass().add(style == Style.ACCENT ? "slider-pill-accent" : "slider-pill-soft");
        pill.setManaged(false);
        pill.setMouseTransparent(true);
        pill.prefWidthProperty().addListener((o, ov, nv) -> {
            if (pillHeight > 0 && nv != null && nv.doubleValue() > 0) {
                pill.resize(nv.doubleValue(), pillHeight);
            }
        });

        buttonRow.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(pill, buttonRow);
        setOptions(options, initialKey, false);

        widthProperty().addListener((obs, o, n) -> Platform.runLater(() -> movePillTo(activeKey, false)));
        sceneProperty().addListener((obs, o, n) -> {
            if (n != null) {
                Platform.runLater(() -> movePillTo(activeKey, false));
            }
        });
    }

    public void setOptions(List<Option> options, String selectedKey, boolean notify) {
        buttons.clear();
        keyOrder.clear();
        buttonRow.getChildren().clear();
        for (Option opt : options) {
            Button btn = new Button(opt.label());
            btn.getStyleClass().add("slider-btn");
            btn.setOnAction(e -> select(opt.key(), true));
            MotionEffects.attachButtonPress(btn, reduceMotion);
            buttons.put(opt.key(), btn);
            keyOrder.add(opt.key());
            buttonRow.getChildren().add(btn);
        }
        if (options.stream().noneMatch(o -> o.key().equals(selectedKey)) && !options.isEmpty()) {
            this.activeKey = options.get(0).key();
        } else {
            this.activeKey = selectedKey;
        }
        updateButtonStyles();
        Platform.runLater(() -> movePillTo(this.activeKey, false));
        if (notify && onSelect != null && this.activeKey != null) {
            onSelect.accept(this.activeKey);
        }
    }

    public void select(String key, boolean notify) {
        if (!buttons.containsKey(key) || key.equals(this.activeKey)) {
            return;
        }
        this.activeKey = key;
        updateButtonStyles();
        Platform.runLater(() -> movePillTo(key, true));
        if (notify && onSelect != null) {
            onSelect.accept(key);
        }
    }

    public String activeKey() {
        return activeKey;
    }

    public int indexOf(String key) {
        return keyOrder.indexOf(key);
    }

    private void updateButtonStyles() {
        String activeClass = style == Style.ACCENT ? "slider-btn-active-light" : "slider-btn-active-soft";
        buttons.forEach((key, btn) -> {
            btn.getStyleClass().removeAll("slider-btn-active-light", "slider-btn-active-soft");
            if (key.equals(activeKey)) {
                btn.getStyleClass().add(activeClass);
            }
        });
    }

    private void movePillTo(String key, boolean animate) {
        Button target = buttons.get(key);
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) {
            return;
        }
        if (activeAnim != null) {
            activeAnim.stop();
        }
        double targetX = buttonRow.getLayoutX() + target.getLayoutX();
        double targetY = buttonRow.getLayoutY() + target.getLayoutY();
        double w = target.getWidth();
        double h = target.getHeight();
        this.pillHeight = h;

        double curW = Math.max(pill.getWidth(), 1);
        pill.resizeRelocate(pill.getLayoutX(), targetY, curW, h);
        if (!animate || reduceMotion.getAsBoolean() || curW <= 1) {
            pill.setLayoutX(targetX);
            pill.setPrefWidth(w);
            pill.resize(w, h);
            return;
        }
        pill.setPrefWidth(curW);
        activeAnim = new Timeline(
                new KeyFrame(Duration.millis(260),
                        new KeyValue(pill.layoutXProperty(), targetX, MotionEffects.SPRING),
                        new KeyValue(pill.prefWidthProperty(), w, MotionEffects.SPRING))
        );
        activeAnim.play();
    }
}
