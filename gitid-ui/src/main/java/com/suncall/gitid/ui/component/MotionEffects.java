package com.suncall.gitid.ui.component;

import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.RotateTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.scene.CacheHint;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Region;
import javafx.util.Duration;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Spring physics motion presets matching the prototype's cubic-bezier(0.22, 1, 0.36, 1) feel,
 * automatically collapsing duration when reduceMotion is active.
 */
public final class MotionEffects {

    public static final Interpolator SPRING = Interpolator.SPLINE(0.22, 1.0, 0.36, 1.0);
    public static final Interpolator SMOOTH = Interpolator.SPLINE(0.4, 0.0, 0.2, 1.0);

    private MotionEffects() {
    }

    public static Duration duration(double millis, BooleanSupplier reduceMotion) {
        return Duration.millis(reduceMotion.getAsBoolean() ? 40 : millis);
    }

    public static void attachCardHover(Node card, BooleanSupplier reduceMotion) {
        card.setOnMouseEntered(e -> {
            if (reduceMotion.getAsBoolean()) {
                return;
            }
            TranslateTransition tt = new TranslateTransition(Duration.millis(200), card);
            tt.setInterpolator(SPRING);
            tt.setToY(-2);
            tt.play();
        });
        card.setOnMouseExited(e -> {
            TranslateTransition tt = new TranslateTransition(duration(200, reduceMotion), card);
            tt.setInterpolator(SPRING);
            tt.setToY(0);
            tt.play();
        });
        card.setOnMousePressed(e -> {
            if (reduceMotion.getAsBoolean()) {
                return;
            }
            ScaleTransition st = new ScaleTransition(Duration.millis(120), card);
            st.setInterpolator(SPRING);
            st.setToX(0.992);
            st.setToY(0.992);
            st.play();
        });
        card.setOnMouseReleased(e -> {
            ScaleTransition st = new ScaleTransition(duration(150, reduceMotion), card);
            st.setInterpolator(SPRING);
            st.setToX(1.0);
            st.setToY(1.0);
            st.play();
        });
    }

    public static void attachButtonPress(Node btn, BooleanSupplier reduceMotion) {
        btn.setOnMousePressed(e -> {
            if (reduceMotion.getAsBoolean()) {
                return;
            }
            ScaleTransition st = new ScaleTransition(Duration.millis(110), btn);
            st.setInterpolator(SPRING);
            st.setToX(0.968);
            st.setToY(0.968);
            st.play();
        });
        btn.setOnMouseReleased(e -> {
            ScaleTransition st = new ScaleTransition(duration(140, reduceMotion), btn);
            st.setInterpolator(SPRING);
            st.setToX(1.0);
            st.setToY(1.0);
            st.play();
        });
    }

    public static void playPageEnter(Node page, BooleanSupplier reduceMotion) {
        stopPropertyAnim(page, "gitid.pageAnim");
        if (reduceMotion.getAsBoolean()) {
            page.setOpacity(1.0);
            page.setTranslateY(0);
            page.setScaleX(1.0);
            page.setScaleY(1.0);
            return;
        }
        page.setScaleX(1.0);
        page.setScaleY(1.0);
        page.setOpacity(0.0);
        page.setTranslateY(8);
        enableAnimCache(page);

        Duration d = Duration.millis(200);
        FadeTransition ft = new FadeTransition(d, page);
        ft.setInterpolator(SMOOTH);
        ft.setToValue(1.0);

        TranslateTransition tt = new TranslateTransition(d, page);
        tt.setInterpolator(SPRING);
        tt.setToY(0);

        ParallelTransition pt = new ParallelTransition(ft, tt);
        pt.setOnFinished(e -> {
            if (page.getProperties().get("gitid.pageAnim") == pt) {
                restoreAnimCache(page);
            }
        });
        page.getProperties().put("gitid.pageAnim", pt);
        Platform.runLater(() -> {
            if (page.getProperties().get("gitid.pageAnim") == pt) {
                pt.play();
            }
        });
    }

    public static void playDirectionalSwitch(Node panel, int direction, BooleanSupplier reduceMotion) {
        stopPropertyAnim(panel, "gitid.switchAnim");
        if (reduceMotion.getAsBoolean()) {
            panel.setOpacity(1.0);
            panel.setTranslateY(0);
            panel.setScaleX(1.0);
            panel.setScaleY(1.0);
            return;
        }
        panel.setScaleX(1.0);
        panel.setScaleY(1.0);
        panel.setOpacity(0.0);
        panel.setTranslateX(0);
        panel.setTranslateY(direction >= 0 ? 12 : -12);
        enableAnimCache(panel);

        Duration d = Duration.millis(190);
        FadeTransition ft = new FadeTransition(d, panel);
        ft.setInterpolator(SMOOTH);
        ft.setToValue(1.0);

        TranslateTransition tt = new TranslateTransition(d, panel);
        tt.setInterpolator(SPRING);
        tt.setToY(0);

        ParallelTransition pt = new ParallelTransition(ft, tt);
        pt.setOnFinished(e -> {
            if (panel.getProperties().get("gitid.switchAnim") == pt) {
                restoreAnimCache(panel);
            }
        });
        panel.getProperties().put("gitid.switchAnim", pt);
        Platform.runLater(() -> {
            if (panel.getProperties().get("gitid.switchAnim") == pt) {
                pt.play();
            }
        });
    }

    public static void playHorizontalSwitch(Node panel, int direction, BooleanSupplier reduceMotion) {
        stopPropertyAnim(panel, "gitid.switchAnim");
        if (reduceMotion.getAsBoolean()) {
            panel.setOpacity(1.0);
            panel.setTranslateX(0);
            panel.setTranslateY(0);
            panel.setScaleX(1.0);
            panel.setScaleY(1.0);
            return;
        }
        panel.setScaleX(1.0);
        panel.setScaleY(1.0);
        panel.setOpacity(0.0);
        panel.setTranslateX(direction >= 0 ? 12 : -12);
        panel.setTranslateY(0);
        enableAnimCache(panel);

        Duration d = Duration.millis(190);
        FadeTransition ft = new FadeTransition(d, panel);
        ft.setInterpolator(SMOOTH);
        ft.setToValue(1.0);

        TranslateTransition tt = new TranslateTransition(d, panel);
        tt.setInterpolator(SPRING);
        tt.setToX(0);

        ParallelTransition pt = new ParallelTransition(ft, tt);
        pt.setOnFinished(e -> {
            if (panel.getProperties().get("gitid.switchAnim") == pt) {
                restoreAnimCache(panel);
            }
        });
        panel.getProperties().put("gitid.switchAnim", pt);
        Platform.runLater(() -> {
            if (panel.getProperties().get("gitid.switchAnim") == pt) {
                pt.play();
            }
        });
    }

    public static void playContentRefresh(Node node, BooleanSupplier reduceMotion) {
        stopPropertyAnim(node, "gitid.refreshAnim");
        if (reduceMotion.getAsBoolean() || node.getScene() == null) {
            node.setOpacity(1.0);
            node.setTranslateY(0);
            return;
        }
        node.setOpacity(0.25);
        node.setTranslateY(6);

        Duration d = Duration.millis(200);
        FadeTransition ft = new FadeTransition(d, node);
        ft.setInterpolator(SMOOTH);
        ft.setToValue(1.0);

        TranslateTransition tt = new TranslateTransition(d, node);
        tt.setInterpolator(SPRING);
        tt.setToY(0);

        ParallelTransition pt = new ParallelTransition(ft, tt);
        node.getProperties().put("gitid.refreshAnim", pt);
        pt.play();
    }

    public static void playStaggeredEnter(List<? extends Node> nodes, BooleanSupplier reduceMotion) {
        if (nodes == null || nodes.isEmpty()) {
            return;
        }
        boolean instant = reduceMotion.getAsBoolean();
        int limit = Math.min(nodes.size(), 8);
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            stopPropertyAnim(n, "gitid.staggerAnim");
            if (instant || i >= limit) {
                n.setOpacity(1.0);
                n.setTranslateY(0);
                continue;
            }
            n.setOpacity(0.0);
            n.setTranslateY(10);

            Duration d = Duration.millis(210);
            Duration delay = Duration.millis(i * 28.0);

            FadeTransition ft = new FadeTransition(d, n);
            ft.setInterpolator(SMOOTH);
            ft.setToValue(1.0);

            TranslateTransition tt = new TranslateTransition(d, n);
            tt.setInterpolator(SPRING);
            tt.setToY(0);

            ParallelTransition pt = new ParallelTransition(ft, tt);
            pt.setDelay(delay);
            n.getProperties().put("gitid.staggerAnim", pt);
            pt.play();
        }
    }

    public static void setAnimatedVisibility(Node node, boolean visible, BooleanSupplier reduceMotion) {
        node.getProperties().put("gitid.visTarget", visible);
        stopPropertyAnim(node, "gitid.visAnim");
        if (reduceMotion.getAsBoolean() || node.getScene() == null) {
            node.setVisible(visible);
            node.setManaged(visible);
            node.setOpacity(1.0);
            node.setTranslateY(0);
            return;
        }
        if (visible && node.isVisible() && node.getOpacity() >= 0.99) {
            node.setManaged(true);
            return;
        }
        if (!visible && !node.isVisible()) {
            node.setManaged(false);
            return;
        }
        if (visible) {
            node.setManaged(true);
            node.setVisible(true);
            node.setOpacity(0.0);
            node.setTranslateY(-8);
            enableAnimCache(node);

            Duration d = Duration.millis(200);
            FadeTransition ft = new FadeTransition(d, node);
            ft.setInterpolator(SMOOTH);
            ft.setToValue(1.0);

            TranslateTransition tt = new TranslateTransition(d, node);
            tt.setInterpolator(SPRING);
            tt.setToY(0);

            ParallelTransition pt = new ParallelTransition(ft, tt);
            pt.setOnFinished(ev -> {
                if (node.getProperties().get("gitid.visAnim") == pt) {
                    restoreAnimCache(node);
                }
            });
            node.getProperties().put("gitid.visAnim", pt);
            pt.play();
        } else {
            enableAnimCache(node);
            Duration d = Duration.millis(170);
            FadeTransition ft = new FadeTransition(d, node);
            ft.setInterpolator(SMOOTH);
            ft.setToValue(0.0);

            TranslateTransition tt = new TranslateTransition(d, node);
            tt.setInterpolator(SPRING);
            tt.setToY(-8);

            ParallelTransition pt = new ParallelTransition(ft, tt);
            pt.setOnFinished(ev -> {
                if (node.getProperties().get("gitid.visAnim") == pt) {
                    restoreAnimCache(node);
                }
                if (Boolean.FALSE.equals(node.getProperties().get("gitid.visTarget"))) {
                    node.setVisible(false);
                    node.setManaged(false);
                    node.setOpacity(1.0);
                    node.setTranslateY(0);
                }
            });
            node.getProperties().put("gitid.visAnim", pt);
            pt.play();
        }
    }

    public static void enhanceComboBox(ComboBox<?> box, BooleanSupplier reduceMotion) {
        enhanceComboBox(box, reduceMotion, null);
    }

    public static void enhanceComboBox(ComboBox<?> box, BooleanSupplier reduceMotion, String emptyPlaceholder) {
        if (box == null || box.getProperties().putIfAbsent("gitid.comboEnhanced", Boolean.TRUE) != null) {
            return;
        }
        if (emptyPlaceholder != null && !emptyPlaceholder.isBlank()) {
            box.setPromptText(emptyPlaceholder);
            Label ph = new Label(emptyPlaceholder);
            ph.getStyleClass().add("muted-text");
            box.setPlaceholder(ph);
        }

        Runnable syncEmptyState = () -> {
            boolean empty = box.getItems().isEmpty();
            if (empty) {
                if (!box.getStyleClass().contains("combo-box-empty")) {
                    box.getStyleClass().add("combo-box-empty");
                }
            } else {
                box.getStyleClass().remove("combo-box-empty");
            }
        };
        syncEmptyState.run();
        box.getItems().addListener((ListChangeListener<Object>) c -> syncEmptyState.run());

        box.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (box.getItems().isEmpty()) {
                e.consume();
            }
        });

        box.showingProperty().addListener((obs, wasShowing, showing) -> {
            if (showing && box.getItems().isEmpty()) {
                Platform.runLater(box::hide);
                return;
            }
            Node arrow = box.lookup(".arrow");
            if (arrow != null) {
                stopPropertyAnim(arrow, "gitid.arrowAnim");
                double targetAngle = showing ? 180.0 : 0.0;
                if (reduceMotion.getAsBoolean()) {
                    arrow.setRotate(targetAngle);
                } else {
                    RotateTransition rt = new RotateTransition(Duration.millis(200), arrow);
                    rt.setInterpolator(SPRING);
                    rt.setToAngle(targetAngle);
                    arrow.getProperties().put("gitid.arrowAnim", rt);
                    rt.play();
                }
            }
            if (showing && !reduceMotion.getAsBoolean()) {
                Platform.runLater(() -> {
                    if (box.getSkin() instanceof ComboBoxListViewSkin<?> skin) {
                        Node popup = skin.getPopupContent();
                        if (popup != null) {
                            stopPropertyAnim(popup, "gitid.popupAnim");
                            popup.setOpacity(0.0);
                            popup.setTranslateY(-6);
                            popup.setScaleY(0.96);

                            Duration d = Duration.millis(180);
                            FadeTransition ft = new FadeTransition(d, popup);
                            ft.setInterpolator(SMOOTH);
                            ft.setToValue(1.0);

                            TranslateTransition tt = new TranslateTransition(d, popup);
                            tt.setInterpolator(SPRING);
                            tt.setToY(0);

                            ScaleTransition st = new ScaleTransition(d, popup);
                            st.setInterpolator(SPRING);
                            st.setToY(1.0);

                            ParallelTransition pt = new ParallelTransition(ft, tt, st);
                            popup.getProperties().put("gitid.popupAnim", pt);
                            pt.play();
                        }
                    }
                });
            }
        });

        box.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (box.getScene() == null || Objects.equals(oldVal, newVal)) {
                return;
            }
            stopPropertyAnim(box, "gitid.comboPulse");
            stopPropertyAnim(box, "gitid.pickedTimer");
            if (reduceMotion.getAsBoolean()) {
                box.setScaleX(1.0);
                box.setScaleY(1.0);
                box.getStyleClass().remove("combo-box-picked");
                Node cell = box.getButtonCell() != null ? box.getButtonCell() : box.lookup(".list-cell");
                if (cell != null) {
                    stopPropertyAnim(cell, "gitid.cellAnim");
                    cell.setOpacity(1.0);
                    cell.setTranslateY(0);
                }
                return;
            }
            Platform.runLater(() -> {
                if (box.getScene() == null || reduceMotion.getAsBoolean()) {
                    return;
                }
                stopPropertyAnim(box, "gitid.comboPulse");
                stopPropertyAnim(box, "gitid.pickedTimer");

                if (!box.getStyleClass().contains("combo-box-picked")) {
                    box.getStyleClass().add("combo-box-picked");
                }
                PauseTransition clearPick = new PauseTransition(Duration.millis(360));
                clearPick.setOnFinished(ev -> box.getStyleClass().remove("combo-box-picked"));
                box.getProperties().put("gitid.pickedTimer", clearPick);
                clearPick.play();

                ScaleTransition down = new ScaleTransition(Duration.millis(90), box);
                down.setInterpolator(SMOOTH);
                down.setToX(0.965);
                down.setToY(0.965);

                ScaleTransition up = new ScaleTransition(Duration.millis(180), box);
                up.setInterpolator(SPRING);
                up.setToX(1.0);
                up.setToY(1.0);

                SequentialTransition seq = new SequentialTransition(down, up);
                box.getProperties().put("gitid.comboPulse", seq);
                seq.play();

                Node cell = box.getButtonCell() != null ? box.getButtonCell() : box.lookup(".list-cell");
                if (cell != null) {
                    stopPropertyAnim(cell, "gitid.cellAnim");
                    cell.setOpacity(0.0);
                    cell.setTranslateY(9.0);

                    Duration cd = Duration.millis(240);
                    FadeTransition ft = new FadeTransition(cd, cell);
                    ft.setInterpolator(SMOOTH);
                    ft.setToValue(1.0);

                    TranslateTransition tt = new TranslateTransition(cd, cell);
                    tt.setInterpolator(SPRING);
                    tt.setToY(0.0);

                    ParallelTransition pt = new ParallelTransition(ft, tt);
                    cell.getProperties().put("gitid.cellAnim", pt);
                    pt.play();
                }
            });
        });
    }

    private static void stopPropertyAnim(Node node, String key) {
        Object prev = node.getProperties().get(key);
        if (prev instanceof Animation anim) {
            anim.stop();
            restoreAnimCache(node);
        }
    }

    private static void enableAnimCache(Node node) {
        node.setCache(true);
        node.setCacheHint(CacheHint.SPEED);
    }

    private static void restoreAnimCache(Node node) {
        node.setCache(false);
        node.setCacheHint(CacheHint.DEFAULT);
    }

    public static void playThemeWave(Region waveLayer, BooleanSupplier reduceMotion) {
        if (waveLayer == null || reduceMotion.getAsBoolean()) {
            return;
        }
        waveLayer.setVisible(true);
        waveLayer.setOpacity(0.55);
        waveLayer.setScaleX(0.28);
        waveLayer.setScaleY(0.28);

        ScaleTransition st = new ScaleTransition(Duration.millis(520), waveLayer);
        st.setInterpolator(SPRING);
        st.setToX(1.75);
        st.setToY(1.75);

        FadeTransition ft = new FadeTransition(Duration.millis(520), waveLayer);
        ft.setInterpolator(SMOOTH);
        ft.setToValue(0.0);

        ParallelTransition pt = new ParallelTransition(st, ft);
        pt.setOnFinished(ev -> waveLayer.setVisible(false));
        pt.play();
    }
}
