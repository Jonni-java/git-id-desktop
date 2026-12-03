package com.suncall.gitid.ui.component;

import com.suncall.gitid.core.security.SecretRedactor;
import com.suncall.gitid.core.verify.ErrorTranslator;
import javafx.application.Platform;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Runs blocking Git/SSH/HTTP tasks off the JavaFX thread and reports results via OverlayHost.
 */
public final class AsyncRunner implements AutoCloseable {

    private final ExecutorService executor = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "gitid-ui-worker");
        t.setDaemon(true);
        return t;
    });

    private final Consumer<String> statusUpdater;
    private OverlayHost overlayHost;

    public AsyncRunner(Consumer<String> statusUpdater) {
        this.statusUpdater = statusUpdater;
    }

    public void bindOverlay(OverlayHost overlayHost) {
        this.overlayHost = overlayHost;
    }

    public <T> void run(String busyText, Callable<T> work, Consumer<T> onSuccess) {
        setStatus(busyText);
        executor.submit(() -> {
            try {
                T result = work.call();
                Platform.runLater(() -> {
                    setStatus("本机环境就绪");
                    onSuccess.accept(result);
                });
            } catch (Throwable ex) {
                String safeMsg = SecretRedactor.redact(ex.getMessage());
                ErrorTranslator.TranslatedError hint = ErrorTranslator.translate(safeMsg);
                Platform.runLater(() -> {
                    setStatus("提醒：" + hint.title());
                    if (overlayHost != null) {
                        overlayHost.showInfo(
                                "操作提醒 · " + hint.title(),
                                hint.plainExplanation()
                                        + "\n\n建议处理：" + hint.suggestedAction()
                                        + (safeMsg == null || safeMsg.isBlank() ? "" : "\n\n详细信息：" + safeMsg)
                        );
                    }
                });
            }
        });
    }

    public void toast(String message) {
        if (overlayHost != null) {
            if (Platform.isFxApplicationThread()) {
                overlayHost.showToast(message);
            } else {
                Platform.runLater(() -> overlayHost.showToast(message));
            }
        }
    }

    public void showInfo(String title, String message) {
        if (overlayHost != null) {
            if (Platform.isFxApplicationThread()) {
                overlayHost.showInfo(title, message);
            } else {
                Platform.runLater(() -> overlayHost.showInfo(title, message));
            }
        }
    }

    public void setStatus(String text) {
        if (statusUpdater != null) {
            if (Platform.isFxApplicationThread()) {
                statusUpdater.accept(text);
            } else {
                Platform.runLater(() -> statusUpdater.accept(text));
            }
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
