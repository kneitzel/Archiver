package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ReadingProgress;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.util.Duration;

/** Coalesces changes to a reader position and saves the final position when the view closes. */
final class ReadingTracker {
    /** Destination used to persist reader positions. */
    private final ReadingProgress storage;
    /** Current operation or selection message shown in the view. */
    private final Label status;
    /** Delay used to coalesce successive reading-position changes before saving. */
    private final PauseTransition debounce = new PauseTransition(Duration.millis(650));
    /** Most recently captured reader position awaiting persistence. */
    private ReadingProgress.Saved latest;

    /**
     * Initializes the reading tracker with the supplied storage.
     *
     * @param storage location or service retaining saved content
     * @param status label receiving reader status and persistence errors
     */
    ReadingTracker(ReadingProgress storage, Label status) {
        this.storage = storage;
        this.status = status;
        debounce.setOnFinished(event -> {
            var saved = latest;
            Thread.ofVirtual().name("archiver-reading-position").start(() -> save(saved));
        });
    }

    /**
     * Captures a new reading anchor for deferred persistence.
     *
     * @param anchor saved location within a document
     */
    void moved(ReadingProgress.Anchor anchor) {
        latest = ReadingProgress.Saved.capture(anchor);
        debounce.playFromStart();
    }

    /** Releases the resources held by reading tracker. */
    void close() {
        debounce.stop();
        if (latest != null) {
            save(latest);
        }
    }

    /**
     * Persists the captured position and routes storage errors to the reader.
     *
     * @param saved previously saved state or number of archived messages
     */
    private void save(ReadingProgress.Saved saved) {
        try {
            storage.save(saved);
        } catch (Exception failure) {
            Platform.runLater(() -> status.setText("Leseposition konnte nicht gespeichert werden: "
                    + failure.getMessage()));
        }
    }
}
