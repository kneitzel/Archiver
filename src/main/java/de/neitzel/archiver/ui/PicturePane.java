package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.fx.view.Command;
import java.util.function.Consumer;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.concurrent.Task;
import javafx.scene.Node;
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
    private final SimpleStringProperty position = new SimpleStringProperty();
    private final SimpleBooleanProperty canNavigate;
    private final DocumentFxml navigation;
    private int requested;
    private Task<Image> loading;

    PicturePane(DocumentDetails details, ArchiveImages.Gallery gallery, Image initial, Consumer<Entry> selected) {
        this.details = details;
        this.gallery = gallery;
        this.selected = selected;
        requested = gallery.position(details.entry().path());
        setId("archive-picture");
        setFocusTraversable(true);

        canNavigate = new SimpleBooleanProperty(gallery.pictures().size() > 1);
        var previous = new Command(canNavigate, () -> move(-1));
        var next = new Command(canNavigate, () -> move(1));
        navigation = DocumentFxml.load("ReaderNavigation.fxml", new ReaderToolbar.Navigation(previous, next,
                "Vorheriges Bild", "Nächstes Bild", position));

        var controls = DocumentViews.controls(details, () -> getScene().getWindow());
        controls.getChildren().add(navigation.view().getRoot());
        setTop(controls);
        setCenter(ArchiveImages.canvas(image));
        setBottom(details);
        image.setImage(initial);
        position.set(caption(requested));

        addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.isAltDown() || event.isControlDown() || event.isMetaDown() || event.isShiftDown()
                    || isTextInput(event.getTarget())) return;
            if (event.getCode() == KeyCode.LEFT) previous.execute();
            else if (event.getCode() == KeyCode.RIGHT) next.execute();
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
        position.set(caption + " · Lädt …");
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
            position.set(caption);
        });
        task.setOnFailed(event -> {
            if (loading != task) return;
            loading = null;
            position.set(caption + " · Bild nicht lesbar");
        });
        Thread.ofVirtual().name("archiver-picture").start(task);
    }

    private String caption(int index) {
        return (index + 1) + " / " + gallery.pictures().size() + " · " + gallery.pictures().get(index).name();
    }

    @Override public void close() {
        canNavigate.set(false);
        navigation.close();
        details.close();
        if (loading != null) {
            loading.cancel();
            loading = null;
        }
        image.setImage(null);
    }
}
