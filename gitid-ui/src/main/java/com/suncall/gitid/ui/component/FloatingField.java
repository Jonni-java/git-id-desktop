package com.suncall.gitid.ui.component;

import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/**
 * Prototype-accurate 52px rounded floating-label input with transparent label and optional right action node.
 */
public final class FloatingField extends StackPane {

    private final Label floatingLabel;
    private final TextInputControl input;
    private final HBox row = new HBox(8);
    private boolean reduceMotion = false;
    private boolean floated = false;

    public FloatingField(String labelText, boolean secretMode) {
        getStyleClass().add("fl-box");
        setAlignment(Pos.CENTER_LEFT);

        this.floatingLabel = new Label(labelText);
        floatingLabel.getStyleClass().add("fl-label");
        floatingLabel.setMouseTransparent(true);
        StackPane.setAlignment(floatingLabel, Pos.CENTER_LEFT);

        this.input = secretMode ? new PasswordField() : new TextField();
        input.getStyleClass().add("fl-input");
        HBox.setHgrow(input, Priority.ALWAYS);

        row.setAlignment(Pos.CENTER_LEFT);
        row.getChildren().add(input);

        getChildren().addAll(row, floatingLabel);

        input.focusedProperty().addListener((obs, oldV, focused) -> {
            getStyleClass().remove("fl-box-focused");
            if (focused) {
                getStyleClass().add("fl-box-focused");
            }
            updateLabelPosition(false);
        });
        input.textProperty().addListener((obs, o, n) -> updateLabelPosition(false));
    }

    public FloatingField withRightAction(Node actionNode) {
        if (row.getChildren().size() == 1 && actionNode != null) {
            row.getChildren().add(actionNode);
        }
        return this;
    }

    public String getText() {
        return input.getText() == null ? "" : input.getText().trim();
    }

    public char[] getSecretChars() {
        String raw = input.getText();
        return raw == null ? new char[0] : raw.toCharArray();
    }

    public void setText(String value) {
        input.setText(value == null ? "" : value);
        updateLabelPosition(true);
    }

    public void clear() {
        input.clear();
        updateLabelPosition(true);
    }

    public void setEditable(boolean editable) {
        input.setEditable(editable);
    }

    public void setReduceMotion(boolean reduceMotion) {
        this.reduceMotion = reduceMotion;
    }

    public TextInputControl inputControl() {
        return input;
    }

    private void updateLabelPosition(boolean immediate) {
        boolean shouldFloat = input.isFocused() || !getText().isEmpty();
        if (shouldFloat == floated && !immediate) {
            return;
        }
        floated = shouldFloat;
        floatingLabel.getStyleClass().remove("fl-label-active");
        if (shouldFloat) {
            floatingLabel.getStyleClass().add("fl-label-active");
        }
        double targetY = shouldFloat ? -13 : 0;
        double targetScale = shouldFloat ? 0.85 : 1.0;

        if (immediate || reduceMotion) {
            floatingLabel.setTranslateY(targetY);
            floatingLabel.setScaleX(targetScale);
            floatingLabel.setScaleY(targetScale);
            return;
        }
        TranslateTransition tt = new TranslateTransition(Duration.millis(190), floatingLabel);
        tt.setInterpolator(MotionEffects.SPRING);
        tt.setToY(targetY);

        ScaleTransition st = new ScaleTransition(Duration.millis(190), floatingLabel);
        st.setInterpolator(MotionEffects.SPRING);
        st.setToX(targetScale);
        st.setToY(targetScale);

        new ParallelTransition(tt, st).play();
    }
}
