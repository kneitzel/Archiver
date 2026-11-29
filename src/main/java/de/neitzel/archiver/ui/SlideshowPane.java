package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.util.Duration;

/** Advances through a gallery and releases playback resources when the slideshow finishes. */
final class SlideshowPane extends BorderPane implements AutoCloseable {
    /** Archive session or root being accessed. */
    private final LocalArchive archive;
    /** Image resources available within the document. */
    private final List<LocalArchive.Entry> images;
    /** Image surface used for the active slide. */
    private final ImageView picture = new ImageView();
    /** Current operation or selection message shown in the view. */
    private final Label status = new Label();
    /** Schedules advancing to the next slideshow image. */
    private final PauseTransition timer = new PauseTransition(Duration.seconds(4));
    /** Bound reader navigation controls. */
    private final DocumentFxml toolbar;
    /** Observable can navigate used by slideshow pane. */
    private final SimpleBooleanProperty canNavigate;
    /** Observable playing used by slideshow pane. */
    private final SimpleBooleanProperty playing = new SimpleBooleanProperty();
    /** Observable current used by slideshow pane. */
    private final SimpleIntegerProperty current = new SimpleIntegerProperty();
    /** Active load or subscription controlling the current view. */
    private Task<Image> loading;

    /**
     * Captures the slideshow pane state with a defensive copy of the supplied collection.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param images image resources available within the document
     * @param start initial offset or reader location
     */
    SlideshowPane(LocalArchive archive, List<LocalArchive.Entry> images, int start) {
        this.archive = archive;
        this.images = List.copyOf(images);
        setId("archive-slideshow");
        playing.set(images.size() > 1);
        canNavigate = new SimpleBooleanProperty(images.size() > 1);
        var actions = ReaderToolbar.slideshow(current, images.size(), canNavigate, this::show, playing);
        toolbar = DocumentFxml.load("SlideshowToolbar.fxml", actions);
        playing.addListener((property, old, active) -> {
            if (!active) timer.stop();
            else if (loading == null) timer.playFromStart();
        });
        setTop(toolbar.view().getRoot());
        setCenter(ArchiveImages.canvas(picture));
        status.setPadding(new Insets(6));
        setBottom(status);
        setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.LEFT) actions.previous().execute();
            else if (event.getCode() == KeyCode.RIGHT) actions.next().execute();
            else return;
            event.consume();
        });
        timer.setOnFinished(event -> show((current.get() + 1) % images.size()));
        show(start);
    }

    /**
     * Cancels stale loading and requests the next slideshow image.
     *
     * @param index zero-based item or page position
     */
    private void show(int index) {
        timer.stop();
        if (loading != null) loading.cancel();
        current.set(Math.floorMod(index, images.size()));
        var entry = images.get(current.get());
        String caption = (current.get() + 1) + " / " + images.size() + " · " + entry.name();
        picture.setImage(null);
        status.setText(caption + " · Lädt …");
        var task = new Task<Image>() {
            @Override protected Image call() throws Exception {
                return ArchiveImages.load(archive.documentPath(entry));
            }
        };
        loading = task;
        task.setOnSucceeded(event -> {
            if (loading != task) return;
            picture.setImage(task.getValue());
            finish(caption);
        });
        task.setOnFailed(event -> {
            if (loading == task) finish(caption + " · Bild nicht lesbar");
        });
        Thread.ofVirtual().name("archiver-slideshow").start(task);
    }

    /**
     * Publishes the slide caption and schedules playback after the image load.
     *
     * @param caption text describing the currently displayed item
     */
    private void finish(String caption) {
        loading = null;
        status.setText(caption);
        if (playing.get()) timer.playFromStart();
    }

    /** {@inheritDoc} */
    @Override public void close() {
        canNavigate.set(false);
        toolbar.close();
        timer.stop();
        if (loading != null) {
            loading.cancel();
            loading = null;
        }
        picture.setImage(null);
    }
}
