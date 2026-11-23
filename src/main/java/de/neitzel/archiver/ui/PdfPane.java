package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.document.PdfFile;
import de.neitzel.fx.view.Command;
import java.awt.image.BufferedImage;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;

final class PdfPane extends BorderPane {
    private final PdfFile pdf;
    private final ReadingTracker tracker;
    private final Label status;
    private final ImageView image = new ImageView();
    private final ScrollPane scroll = new ScrollPane(image);
    private final DocumentFxml toolbar;
    private final TextField pageNumber;
    private final SimpleIntegerProperty page = new SimpleIntegerProperty(-1);
    private final SimpleBooleanProperty rendering = new SimpleBooleanProperty();
    private final SimpleBooleanProperty closed = new SimpleBooleanProperty();
    private double x;
    private double y;
    private double zoom = 1;
    private String anchor = "";
    private Task<Rendered> loading;

    private record Rendered(BufferedImage image, String anchor) {}

    PdfPane(PdfFile pdf, Anchor start, ReadingTracker tracker, Label status) {
        this.pdf = pdf;
        this.tracker = tracker;
        this.status = status;
        image.setPreserveRatio(true);
        image.setSmooth(true);
        scroll.setPannable(true);
        scroll.viewportBoundsProperty().addListener((value, before, after) -> layoutPage());

        var available = closed.not().and(rendering.not());
        var previous = new Command(available.and(page.greaterThan(0)), () -> go(page.get() - 1));
        var next = new Command(available.and(page.lessThan(pdf.pages() - 1)), () -> go(page.get() + 1));
        toolbar = DocumentFxml.load("PdfToolbar.fxml",
                new ReaderToolbar.Navigation(previous, next, "Vorige Seite", "Nächste Seite"));
        var actions = toolbar.view().getRoot();
        pageNumber = (TextField) actions.lookup("#page-number");
        if (pdf.pages() == 0) pageNumber.setDisable(true);
        else pageNumber.disableProperty().bind(available.not());
        ((Label) actions.lookup("#page-count")).setText("von " + pdf.pages());
        ReaderToolbar.installReaderShortcuts(this, previous, next);
        pageNumber.setOnAction(event -> {
            try {
                go(Integer.parseInt(pageNumber.getText().strip()) - 1);
            } catch (NumberFormatException e) {
                pageNumber.setText(Integer.toString(page.get() + 1));
            }
        });
        @SuppressWarnings("unchecked")
        var zoomChoice = (ChoiceBox<String>) actions.lookup("#page-zoom");
        zoomChoice.getItems().setAll("75 %", "100 %", "125 %", "150 %", "200 %", "250 %");
        zoomChoice.setValue("100 %");
        zoomChoice.valueProperty().addListener((value, before, after) -> {
            zoom = Double.parseDouble(after.substring(0, after.indexOf(' '))) / 100;
            layoutPage();
        });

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

    private void go(int target) {
        if (!closed.get() && target != page.get() && target >= 0 && target < pdf.pages() && !rendering.get()) {
            load(target, 0, 0, true);
        } else {
            pageNumber.setText(Integer.toString(page.get() + 1));
        }
    }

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
            navigationState();
            if (userNavigated) {
                record();
            }
        });
        task.setOnFailed(event -> {
            if (loading != task || closed.get()) return;
            loading = null;
            rendering.set(false);
            navigationState();
            status.setText("PDF-Seite konnte nicht angezeigt werden: " + task.getException().getMessage());
        });
        Thread.ofVirtual().name("archiver-pdf-render").start(task);
    }

    private void navigationState() {
        pageNumber.setText(Integer.toString(page.get() + 1));
    }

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

    private void record() {
        tracker.moved(new Anchor(page.get(), -1, x, y, anchor));
    }

    private static double toScroll(double fraction, double size, double visible) {
        return size > visible ? Math.clamp(fraction * size / (size - visible), 0.0, 1.0) : 0;
    }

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

    void close() {
        if (closed.get()) return;
        closed.set(true);
        pageNumber.disableProperty().unbind();
        pageNumber.setOnAction(null);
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
