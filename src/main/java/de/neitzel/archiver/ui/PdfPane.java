package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.document.PdfFile;
import java.awt.image.BufferedImage;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;

/** Displays a PDF page and translates scroll and zoom changes into reader anchors. */
final class PdfPane extends BorderPane {
    /** PDF file opened for rendering and extracting reading anchors. */
    private final PdfFile pdf;
    /** Captures reader anchors as the visible position changes. */
    private final ReadingTracker tracker;
    /** Current operation or selection message shown in the view. */
    private final Label status;
    /** Image to render in the reader. */
    private final ImageView image = new ImageView();
    /** Viewport used to track the reader position. */
    private final ScrollPane scroll = new ScrollPane(image);
    /** Bound reader navigation controls. */
    private final DocumentFxml toolbar;
    /** Observable page used by PDF pane. */
    private final SimpleIntegerProperty page = new SimpleIntegerProperty(-1);
    /** Observable rendering used by PDF pane. */
    private final SimpleBooleanProperty rendering = new SimpleBooleanProperty();
    /** Observable closed used by PDF pane. */
    private final SimpleBooleanProperty closed = new SimpleBooleanProperty();
    /** Horizontal position within the rendered content. */
    private double x;
    /** Vertical position within the rendered content. */
    private double y;
    /** Scale factor used to render the current PDF page. */
    private double zoom = 1;
    /** Saved location within a document. */
    private String anchor = "";
    /** Active load or subscription controlling the current view. */
    private Task<Rendered> loading;

    /**
     * Rendered page image paired with its text anchor.
     *
     * @param image image to render in the reader
     * @param anchor text fingerprint used to recognize the passage or page
     */
    private record Rendered(BufferedImage image, String anchor) {}

    /**
     * Initializes the PDF pane with the supplied PDF.
     *
     * @param pdf opened PDF from which the page is rendered
     * @param start initial offset or reader location
     * @param tracker recipient of changes to the reader's visible position
     * @param status label receiving reader status and persistence errors
     */
    PdfPane(PdfFile pdf, Anchor start, ReadingTracker tracker, Label status) {
        this.pdf = pdf;
        this.tracker = tracker;
        this.status = status;
        image.setPreserveRatio(true);
        image.setSmooth(true);
        scroll.setPannable(true);
        scroll.viewportBoundsProperty().addListener((value, before, after) -> layoutPage());

        var available = closed.not().and(rendering.not());
        var navigation = ReaderToolbar.pdf(page, pdf.pages(), available, this::go, scale -> {
            zoom = scale;
            layoutPage();
        });
        toolbar = DocumentFxml.load("PdfToolbar.fxml", navigation);
        var actions = toolbar.view().getRoot();
        ReaderToolbar.installReaderShortcuts(this, navigation.previous(), navigation.next());

        scroll.addEventFilter(ScrollEvent.SCROLL, event -> Platform.runLater(this::observeScroll));
        scroll.addEventFilter(MouseEvent.MOUSE_RELEASED, event -> Platform.runLater(this::observeScroll));
        scroll.addEventFilter(KeyEvent.KEY_RELEASED, event -> {
            if (event.getCode() == KeyCode.UP || event.getCode() == KeyCode.DOWN
                    || event.getCode() == KeyCode.LEFT || event.getCode() == KeyCode.RIGHT
                    || event.getCode() == KeyCode.PAGE_UP || event.getCode() == KeyCode.PAGE_DOWN
                    || event.getCode() == KeyCode.HOME || event.getCode() == KeyCode.END
                    || event.getCode() == KeyCode.SPACE) {
                Platform.runLater(this::observeScroll);
            }
        });
        setTop(actions);
        setCenter(scroll);
        if (pdf.pages() > 0) {
            load(Math.clamp(start.unit(), 0, pdf.pages() - 1), start.x(), start.y(), false);
        } else {
            status.setText("Das PDF enthält keine Seiten.");
        }
    }

    /**
     * Navigates to the requested PDF page if the reader remains open.
     *
     * @param target requested position within the gallery or reader
     */
    private void go(int target) {
        if (!closed.get() && target != page.get() && target >= 0 && target < pdf.pages() && !rendering.get()) {
            load(target, 0, 0, true);
        }
    }

    /**
     * Renders a page on a background task and publishes the resulting image.
     *
     * @param target requested position within the gallery or reader
     * @param requestedX horizontal image-relative position to restore
     * @param requestedY vertical image-relative position to restore
     * @param userNavigated whether the page change was initiated by the user
     */
    private void load(int target, double requestedX, double requestedY, boolean userNavigated) {
        rendering.set(true);
        var task = new Task<Rendered>() {
            @Override protected Rendered call() throws Exception {
                var pixels = pdf.render(target);
                String fingerprint;
                try {
                    fingerprint = pdf.anchor(target);
                } catch (java.io.IOException e) {
                    fingerprint = "";
                }
                return new Rendered(pixels, fingerprint);
            }
        };
        loading = task;
        task.setOnSucceeded(event -> {
            if (loading != task || closed.get()) return;
            loading = null;
            page.set(target);
            rendering.set(false);
            x = requestedX;
            y = requestedY;
            anchor = task.getValue().anchor();
            image.setImage(toImage(task.getValue().image()));
            layoutPage();
            if (userNavigated) {
                record();
            }
        });
        task.setOnFailed(event -> {
            if (loading != task || closed.get()) return;
            loading = null;
            rendering.set(false);
            status.setText("PDF-Seite konnte nicht angezeigt werden: " + task.getException().getMessage());
        });
        Thread.ofVirtual().name("archiver-pdf-render").start(task);
    }

    /** Recomputes the displayed page geometry for the current PDF zoom level. */
    private void layoutPage() {
        if (image.getImage() == null || scroll.getViewportBounds().getWidth() < 1) {
            return;
        }
        image.setFitWidth(Math.max(1, (scroll.getViewportBounds().getWidth() - 16) * zoom));
        Platform.runLater(() -> {
            if (closed.get()) {
                return;
            }
            scroll.layout();
            scroll.setHvalue(toScroll(x, image.getBoundsInLocal().getWidth(), scroll.getViewportBounds().getWidth()));
            scroll.setVvalue(toScroll(y, image.getBoundsInLocal().getHeight(), scroll.getViewportBounds().getHeight()));
        });
    }

    /** Observes viewport changes used for reading-position persistence. */
    private void observeScroll() {
        if (closed.get() || loading != null || page.get() < 0) {
            return;
        }
        double width = image.getBoundsInLocal().getWidth();
        double height = image.getBoundsInLocal().getHeight();
        double visibleWidth = scroll.getViewportBounds().getWidth();
        double visibleHeight = scroll.getViewportBounds().getHeight();
        double newX = width > visibleWidth ? scroll.getHvalue() * (width - visibleWidth) / width : x;
        double newY = height > visibleHeight ? scroll.getVvalue() * (height - visibleHeight) / height : y;
        if (Math.abs(newX - x) > 0.002 || Math.abs(newY - y) > 0.002) {
            x = newX;
            y = newY;
            record();
        }
    }

    /** Records the current PDF page and image-relative reader coordinates. */
    private void record() {
        tracker.moved(new Anchor(page.get(), -1, x, y, anchor));
    }

    /**
     * Converts the saved page position into the scroll pane coordinate.
     *
     * @param fraction relative position within the displayed content
     * @param size byte size used for file verification
     * @param visible whether to show the column or item
     * @return the saved page position into the scroll pane coordinate
     */
    private static double toScroll(double fraction, double size, double visible) {
        return size > visible ? Math.clamp(fraction * size / (size - visible), 0.0, 1.0) : 0;
    }

    /**
     * Converts the viewport position into an image-relative coordinate.
     *
     * @param image image to render in the reader
     * @return the viewport position into an image-relative coordinate
     */
    private static WritableImage toImage(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        var result = new WritableImage(width, height);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            result.getPixelWriter().setPixels(0, y, width, 1, PixelFormat.getIntArgbInstance(), row, 0, width);
        }
        return result;
    }

    /** Releases the resources held by PDF pane. */
    void close() {
        if (closed.get()) return;
        closed.set(true);
        toolbar.close();
        if (loading != null) {
            loading.cancel();
        }
        Thread.ofVirtual().name("archiver-pdf-close").start(() -> {
            try {
                pdf.close();
            } catch (java.io.IOException ignored) {
                // The document is no longer displayed.
            }
        });
    }
}
