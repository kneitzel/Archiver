package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.util.Duration;

final class SlideshowPane extends BorderPane implements AutoCloseable {
    private final LocalArchive archive;
    private final List<LocalArchive.Entry> images;
    private final ImageView picture = new ImageView();
    private final Label status = new Label();
    private final PauseTransition timer = new PauseTransition(Duration.seconds(4));
    private final Button playback = ArchiveIcons.PAUSE.button("Pause");
    private boolean playing;
    private int current;
    private Task<Image> loading;

    SlideshowPane(LocalArchive archive, List<LocalArchive.Entry> images, int start) {
        this.archive = archive;
        this.images = List.copyOf(images);
        setId("archive-slideshow");
        playing = images.size() > 1;
        var previous = ArchiveIcons.PREVIOUS.button("Zurück");
        previous.setOnAction(event -> show(current - 1));
        var next = ArchiveIcons.NEXT.button("Weiter");
        next.setOnAction(event -> show(current + 1));
        previous.setDisable(images.size() == 1);
        next.setDisable(images.size() == 1);
        playback.setDisable(images.size() == 1);
        playback.setOnAction(event -> {
            playing = !playing;
            updatePlayback();
            if (playing && loading == null) timer.playFromStart();
        });
        updatePlayback();
        setTop(new HBox(8, previous, playback, next));
        setCenter(ArchiveImages.canvas(picture));
        status.setPadding(new Insets(6));
        setBottom(status);
        setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.LEFT) show(current - 1);
            else if (event.getCode() == KeyCode.RIGHT) show(current + 1);
            else return;
            event.consume();
        });
        timer.setOnFinished(event -> show(current + 1));
        show(start);
    }

    private void show(int index) {
        timer.stop();
        if (loading != null) loading.cancel();
        current = Math.floorMod(index, images.size());
        var entry = images.get(current);
        String caption = (current + 1) + " / " + images.size() + " · " + entry.name();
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

    private void finish(String caption) {
        loading = null;
        status.setText(caption);
        if (playing) timer.playFromStart();
    }

    private void updatePlayback() {
        (playing ? ArchiveIcons.PAUSE : ArchiveIcons.PLAY).install(playback, playing ? "Pause" : "Abspielen");
        if (!playing) timer.stop();
    }

    @Override public void close() {
        timer.stop();
        if (loading != null) {
            loading.cancel();
            loading = null;
        }
        picture.setImage(null);
    }
}
