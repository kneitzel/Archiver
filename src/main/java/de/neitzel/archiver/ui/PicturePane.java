package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Entry;
import java.util.function.Consumer;
import javafx.concurrent.Task;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputControl;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;

final class PicturePane extends BorderPane implements AutoCloseable {
    private final DocumentDetails details;
    private final ArchiveImages.Gallery gallery;
    private final Consumer<Entry> selected;
    private final ImageView image = new ImageView();
    private final Label position = new Label();
    private int requested;
    private Task<Image> loading;

    PicturePane(DocumentDetails details, ArchiveImages.Gallery gallery, Image initial, Consumer<Entry> selected) {
        this.details = details;
        this.gallery = gallery;
        this.selected = selected;
        requested = gallery.position(details.entry().path());
        setId("archive-picture");
        setFocusTraversable(true);

        var previous = ArchiveIcons.PREVIOUS.button("Vorheriges Bild");
        previous.setId("previous-image");
        previous.setOnAction(event -> move(-1));
        var next = ArchiveIcons.NEXT.button("Nächstes Bild");
        next.setId("next-image");
        next.setOnAction(event -> move(1));
        previous.setDisable(gallery.pictures().size() < 2);
        next.setDisable(gallery.pictures().size() < 2);

        var controls = DocumentViews.controls(details, () -> getScene().getWindow());
        position.setId("image-position");
        controls.getChildren().addAll(previous, next, position);
        setTop(controls);
        setCenter(ArchiveImages.canvas(image));
        setBottom(details);
        image.setImage(initial);
        position.setText(caption(requested));

        addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.isAltDown() || event.isControlDown() || event.isMetaDown() || event.isShiftDown()
                    || isTextInput(event.getTarget())) return;
            if (event.getCode() == KeyCode.LEFT && !previous.isDisabled()) move(-1);
            else if (event.getCode() == KeyCode.RIGHT && !next.isDisabled()) move(1);
            else return;
            event.consume();
        });
    }

    private static boolean isTextInput(Object target) {
        for (Node node = target instanceof Node value ? value : null; node != null; node = node.getParent()) {
            if (node instanceof TextInputControl) return true;
        }
        return false;
    }

    private void move(int direction) {
        if (loading != null) loading.cancel();
        requested = Math.floorMod(requested + direction, gallery.pictures().size());
        var entry = gallery.pictures().get(requested);
        String caption = caption(requested);
        position.setText(caption + " · Lädt …");
        var task = new Task<Image>() {
            @Override protected Image call() throws Exception {
                return ArchiveImages.load(details.archive().documentPath(entry));
            }
        };
        loading = task;
        task.setOnSucceeded(event -> {
            if (loading != task) return;
            loading = null;
            image.setImage(task.getValue());
            selected.accept(entry);
            position.setText(caption);
        });
        task.setOnFailed(event -> {
            if (loading != task) return;
            loading = null;
            position.setText(caption + " · Bild nicht lesbar");
        });
        Thread.ofVirtual().name("archiver-picture").start(task);
    }

    private String caption(int index) {
        return (index + 1) + " / " + gallery.pictures().size() + " · " + gallery.pictures().get(index).name();
    }

    @Override public void close() {
        if (loading != null) {
            loading.cancel();
            loading = null;
        }
        image.setImage(null);
    }
}
