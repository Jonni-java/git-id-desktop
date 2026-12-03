package com.suncall.gitid.ui.component;

import javafx.animation.TranslateTransition;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Circle;
import javafx.util.Duration;

import java.util.function.Consumer;

/**
 * 38x22 capsule toggle switch with 16px white knob and prototype SPRING transition.
 */
public final class ToggleSwitch extends HBox {

    private final BooleanProperty selected = new SimpleBooleanProperty(false);
    private final StackPane track = new StackPane();
    private final Circle knob = new Circle(8);
    private final Label captionLabel = new Label();
    private boolean reduceMotion = false;
    private Consumer<Boolean> onChange;

    public ToggleSwitch(String caption, boolean initial) {
        super(10);
        setAlignment(Pos.CENTER_LEFT);
        if (caption != null && !caption.isBlank()) {
            captionLabel.setText(caption);
            captionLabel.getStyleClass().add("body-text");
        }

        track.getStyleClass().add("toggle-track");
        knob.getStyleClass().add("toggle-knob");
        StackPane.setAlignment(knob, Pos.CENTER_LEFT);
        knob.setTranslateX(3);
        track.getChildren().add(knob);

        if (caption != null && !caption.isBlank()) {
            getChildren().addAll(track, captionLabel);
        } else {
            getChildren().add(track);
        }

        selected.addListener((obs, oldVal, newVal) -> animateState(newVal));
        setSelected(initial);

        track.setOnMouseClicked(e -> toggle());
        captionLabel.setOnMouseClicked(e -> toggle());
    }

    public boolean isSelected() {
        return selected.get();
    }

    public void setSelected(boolean value) {
        selected.set(value);
        animateState(value);
    }

    public void setReduceMotion(boolean reduceMotion) {
        this.reduceMotion = reduceMotion;
    }

    public void setOnChanged(Consumer<Boolean> onChange) {
        this.onChange = onChange;
    }

    private void toggle() {
        boolean next = !selected.get();
        selected.set(next);
        if (onChange != null) {
            onChange.accept(next);
        }
    }

    private void animateState(boolean on) {
        track.getStyleClass().remove("toggle-track-on");
        if (on) {
            track.getStyleClass().add("toggle-track-on");
        }
        double targetX = on ? 19 : 3;
        if (reduceMotion) {
            knob.setTranslateX(targetX);
            return;
        }
        TranslateTransition tt = new TranslateTransition(Duration.millis(210), knob);
        tt.setInterpolator(MotionEffects.SPRING);
        tt.setToX(targetX);
        tt.play();
    }
}
