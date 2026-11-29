package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Entry;
import java.util.function.Consumer;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.concurrent.Task;
import javafx.scene.Node;
import javafx.scene.control.TextInputControl;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;

/** Shows the current gallery picture and handles navigation between available images. */
final class PicturePane extends BorderPane implements AutoCloseable {
    /** View presenting document metadata and tags. */
    private final DocumentDetails details;
    /** Ordered image collection used for navigation. */
    private final ArchiveImages.Gallery gallery;
    /** Value or rows currently selected. */
    private final Consumer<Entry> selected;
    /** Image to render in the reader. */
    private final ImageView image = new ImageView();
    /** Observable position used by picture pane. */
    private final SimpleStringProperty position = new SimpleStringProperty();
    /** Observable can navigate used by picture pane. */
    private final SimpleBooleanProperty canNavigate;
    /** Reader navigation model bound to the toolbar. */
    private final DocumentFxml navigation;
    /** Observable requested used by picture pane. */
    private final SimpleIntegerProperty requested = new SimpleIntegerProperty();
    /** Active load or subscription controlling the current view. */
    private Task<Image> loading;

    /**
     * Initializes the picture pane with the supplied details.
     *
     * @param details view presenting document metadata and tags
     * @param gallery ordered image collection used for navigation
     * @param initial initial value used to populate the view
     * @param selected value or rows currently selected
     */
    PicturePane(DocumentDetails details, ArchiveImages.Gallery gallery, Image initial, Consumer<Entry> selected) {
        this.details = details;
        this.gallery = gallery;
        this.selected = selected;
        requested.set(gallery.position(details.entry().path()));
        setId("archive-picture");
        setFocusTraversable(true);

        canNavigate = new SimpleBooleanProperty(gallery.pictures().size() > 1);
        var actions = ReaderToolbar.pictures(requested, gallery.pictures().size(), canNavigate,
                this::move, position);
        navigation = DocumentFxml.load("ReaderNavigation.fxml", actions);

        var controls = DocumentViews.controls(details, () -> getScene().getWindow());
        controls.getChildren().add(navigation.view().getRoot());
        setTop(controls);
        setCenter(ArchiveImages.canvas(image));
        setBottom(details);
        image.setImage(initial);
        position.set(caption(requested.get()));

        addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.isAltDown() || event.isControlDown() || event.isMetaDown() || event.isShiftDown()
                    || isTextInput(event.getTarget())) return;
            if (event.getCode() == KeyCode.LEFT) actions.previous().execute();
            else if (event.getCode() == KeyCode.RIGHT) actions.next().execute();
            else return;
            event.consume();
        });
    }

    /**
     * Determines whether the event originates from editable text input.
     *
     * @param target destination of the requested operation
     * @return true when the keyboard event originated in a text input
     */
    private static boolean isTextInput(Object target) {
        for (Node node = target instanceof Node value ? value : null; node != null; node = node.getParent()) {
            if (node instanceof TextInputControl) return true;
        }
        return false;
    }

    /**
     * Cancels stale image loading and requests the new gallery position.
     *
     * @param target destination of the requested operation
     */
    private void move(int target) {
        if (loading != null) loading.cancel();
        requested.set(target);
        var entry = gallery.pictures().get(target);
        String caption = caption(requested.get());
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

    /**
     * Formats the selected picture's position and filename.
     *
     * @param index search index or position used by this operation
     * @return text formatted for the current view
     */
    private String caption(int index) {
        return (index + 1) + " / " + gallery.pictures().size() + " · " + gallery.pictures().get(index).name();
    }

    /** {@inheritDoc} */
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
