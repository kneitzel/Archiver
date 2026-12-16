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
import de.neitzel.archiver.core.ViewScale;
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
    private Task<Loaded> loading;
    /** Scrollable image viewport, independent of slideshow canvases. */
    private final javafx.scene.control.ScrollPane viewport = new javafx.scene.control.ScrollPane(image);
    /** Active gallery size controls. */
    private final ZoomControls zoom;
    /** Prepared image and corresponding profile.
     * @param entry verified source
     * @param image decoded image
     * @param scale restored size
     */
    private record Loaded(Entry entry, Image image, ViewScale scale) {}

    /**
     * Initializes the picture pane with the supplied details.
     *
     * @param details view presenting document metadata and tags
     * @param gallery ordered image collection used for navigation
     * @param scale restored size
     * @param initial initial value used to populate the view
     * @param selected value or rows currently selected
     */
    PicturePane(DocumentDetails details, ArchiveImages.Gallery gallery, Image initial, ViewScale scale, Consumer<Entry> selected) {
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
        viewport.setPannable(true);
        image.setPreserveRatio(true);
        image.setImage(initial);
        var factor = new javafx.beans.property.SimpleDoubleProperty(1);
        image.fitWidthProperty().bind(javafx.beans.binding.Bindings.createDoubleBinding(
                () -> Math.max(1, viewport.getViewportBounds().getWidth() * factor.get()), viewport.viewportBoundsProperty(), factor));
        image.fitHeightProperty().bind(javafx.beans.binding.Bindings.createDoubleBinding(
                () -> Math.max(1, viewport.getViewportBounds().getHeight() * factor.get()), viewport.viewportBoundsProperty(), factor));
        details.onVerified(scale::promote);
        zoom = new ZoomControls(this, scale, factor::set);
        controls.getChildren().add(zoom);
        setCenter(viewport);
        setBottom(details);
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
     * @param target requested position within the gallery or reader
     */
    private void move(int target) {
        if (loading != null) loading.cancel();
        requested.set(target);
        var entry = gallery.pictures().get(target);
        String caption = caption(requested.get());
        position.set(caption + " · Lädt …");
        var task = new Task<Loaded>() {
            @Override protected Loaded call() throws Exception {
                var source = details.archive();
                var verified = source.preview(entry);
                var pixels = ArchiveImages.load(source.getRoot().resolve(verified.path()));
                source.documentPath(verified);
                return new Loaded(verified, pixels, source.scale(verified, "picture"));
            }
        };
        loading = task;
        task.setOnSucceeded(event -> {
            if (loading != task) return;
            loading = null;
            var result = task.getValue();
            image.setImage(result.image());
            selected.accept(result.entry());
            details.onVerified(result.scale()::promote);
            zoom.display(result.scale());
            viewport.setHvalue(0.5);
            viewport.setVvalue(0.5);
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
     * @param index zero-based item or page position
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
