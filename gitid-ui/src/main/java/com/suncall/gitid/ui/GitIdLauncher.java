package com.suncall.gitid.ui;

import javafx.application.Application;

/**
 * Separate bootstrap launcher so shaded/modular JARs can start JavaFX cleanly.
 */
public final class GitIdLauncher {

    private GitIdLauncher() {
    }

    public static void main(String[] args) {
        Application.launch(GitIdDesktopApp.class, args);
    }
}
