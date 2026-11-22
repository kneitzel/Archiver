package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ReadingProgress;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.util.Duration;

final class ReadingTracker {
    private final ReadingProgress storage;
    private final Label status;
    private final PauseTransition debounce = new PauseTransition(Duration.millis(650));
    private ReadingProgress.Saved latest;

    ReadingTracker(ReadingProgress storage, Label status) {
        this.storage = storage;
        this.status = status;
        debounce.setOnFinished(event -> {
            var saved = latest;
            Thread.ofVirtual().name("archiver-reading-position").start(() -> save(saved));
        });
    }

    void moved(ReadingProgress.Anchor anchor) {
        latest = ReadingProgress.Saved.capture(anchor);
        debounce.playFromStart();
    }

    void close() {
        debounce.stop();
        if (latest != null) {
            save(latest);
        }
    }

    private void save(ReadingProgress.Saved saved) {
        try {
            storage.save(saved);
        } catch (Exception failure) {
            Platform.runLater(() -> status.setText("Leseposition konnte nicht gespeichert werden: "
                    + failure.getMessage()));
        }
    }
}
