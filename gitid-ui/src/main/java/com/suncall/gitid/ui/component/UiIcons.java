package com.suncall.gitid.ui.component;

import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;

/**
 * Crisp 24x24 Lucide-style vector stroke icons rendered with SVGPath so sidebar, topbar,
 * and cards scale cleanly without bitmap blur or platform emoji inconsistency.
 */
public final class UiIcons {

    private UiIcons() {
    }

    public static Node sidebarToggle() {
        return strokeIcon(15,
                "M4 3h16a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z M9 3v18");
    }

    public static Node brandGit() {
        return strokeIcon(12, Color.WHITE, 2.2,
                "M12 9a3 3 0 1 0 0 6 3 3 0 1 0 0-6z M3 12h6 M15 12h6");
    }

    public static Node search() {
        return strokeIcon(14,
                "M11 3a8 8 0 1 0 0 16 8 8 0 1 0 0-16z M21 21l-4.35-4.35");
    }

    public static Node helpCircle() {
        return strokeIcon(14,
                "M12 2a10 10 0 1 0 0 20 10 10 0 1 0 0-20z M9.09 9a3 3 0 0 1 5.83 1c0 2-3 3-3 3 M12 17h.01");
    }

    public static Node plus() {
        return strokeIcon(14, "M5 12h14 M12 5v14");
    }

    public static Node overview() {
        return strokeIcon(15,
                "M3 3h7v9H3z M14 3h7v5h-7z M14 12h7v9h-7z M3 16h7v5H3z");
    }

    public static Node accounts() {
        return strokeIcon(15,
                "M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2 M9 3a4 4 0 1 0 0 8 4 4 0 1 0 0-8z M22 21v-2a4 4 0 0 0-3-3.87 M16 3.13a4 4 0 0 1 0 7.75");
    }

    public static Node folderLock() {
        return strokeIcon(15,
                "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2z");
    }

    public static Node sync() {
        return strokeIcon(15,
                "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8 M21 3v5h-5 M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16 M8 16H3v5");
    }

    public static Node history() {
        return strokeIcon(15,
                "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8 M3 3v5h5 M12 7v5l4 2");
    }

    public static Node bookOpen() {
        return strokeIcon(15,
                "M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z");
    }

    public static Node settings() {
        return strokeIcon(15,
                "M12 9a3 3 0 1 0 0 6 3 3 0 1 0 0-6z M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.6.85 1 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z");
    }

    public static Node close() {
        return strokeIcon(13, "M18 6L6 18 M6 6l12 12");
    }

    public static Node strokeIcon(double size, String svgContent) {
        return strokeIcon(size, null, 1.8, svgContent);
    }

    public static Node strokeIcon(double size, Color colorOverride, double strokeWidth, String svgContent) {
        SVGPath path = new SVGPath();
        path.setContent(svgContent);
        path.setFill(Color.TRANSPARENT);
        if (colorOverride != null) {
            path.setStroke(colorOverride);
        } else {
            path.setStyle("-fx-stroke: -app-text-muted;");
        }
        path.setStrokeWidth(strokeWidth);
        path.setStrokeLineCap(javafx.scene.shape.StrokeLineCap.ROUND);
        path.setStrokeLineJoin(javafx.scene.shape.StrokeLineJoin.ROUND);

        double scale = size / 24.0;
        path.setScaleX(scale);
        path.setScaleY(scale);

        Group wrapper = new Group(path);
        wrapper.setMouseTransparent(true);
        return wrapper;
    }
}
