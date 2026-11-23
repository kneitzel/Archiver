package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.document.PdfFile;
import java.awt.image.BufferedImage;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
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
import javafx.scene.layout.HBox;

final class PdfPane extends BorderPane {
    private final PdfFile pdf;
    private final ReadingTracker tracker;
    private final Label status;
    private final ImageView image = new ImageView();
    private final ScrollPane scroll = new ScrollPane(image);
    private final Button previous = ArchiveIcons.PREVIOUS.button("Vorige Seite");
    private final Button next = ArchiveIcons.NEXT.button("Nächste Seite");
    private final TextField pageNumber = new TextField();
    private int page = -1;
    private double x;
    private double y;
    private double zoom = 1;
    private String anchor = "";
    private Task<Rendered> loading;
    private boolean closed;

    private record Rendered(BufferedImage image, String anchor) {}

    PdfPane(PdfFile pdf, Anchor start, ReadingTracker tracker, Label status) {
        this.pdf = pdf;
        this.tracker = tracker;
        this.status = status;
        image.setPreserveRatio(true);
        image.setSmooth(true);
        scroll.setPannable(true);
        scroll.viewportBoundsProperty().addListener((value, before, after) -> layoutPage());

        previous.setOnAction(event -> go(page - 1));
        next.setOnAction(event -> go(page + 1));
        pageNumber.setAccessibleText("Seite");
        pageNumber.setPrefColumnCount(4);
        pageNumber.setOnAction(event -> {
            try {
                go(Integer.parseInt(pageNumber.getText().strip()) - 1);
            } catch (NumberFormatException e) {
                pageNumber.setText(Integer.toString(page + 1));
            }
        });
        var zoomChoice = new ChoiceBox<String>();
        zoomChoice.setAccessibleText("PDF-Zoom");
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
        var actions = new HBox(9, previous, next, new Label("Seite"), pageNumber,
                new Label("von " + pdf.pages()), new Label("Zoom"), zoomChoice);
        actions.setPadding(new Insets(8));
        setTop(actions);
        setCenter(scroll);
        if (pdf.pages() > 0) {
            load(Math.clamp(start.unit(), 0, pdf.pages() - 1), start.x(), start.y(), false);
        } else {
            previous.setDisable(true);
            next.setDisable(true);
            pageNumber.setDisable(true);
            status.setText("Das PDF enthält keine Seiten.");
        }
    }

    private void go(int target) {
        if (target != page && target >= 0 && target < pdf.pages() && loading == null) {
            load(target, 0, 0, true);
        } else {
            pageNumber.setText(Integer.toString(page + 1));
        }
    }

    private void load(int target, double requestedX, double requestedY, boolean userNavigated) {
        previous.setDisable(true);
        next.setDisable(true);
        pageNumber.setDisable(true);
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
            loading = null;
            if (closed) {
                return;
            }
            page = target;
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
            loading = null;
            navigationState();
            status.setText("PDF-Seite konnte nicht angezeigt werden: " + task.getException().getMessage());
        });
        Thread.ofVirtual().name("archiver-pdf-render").start(task);
    }

    private void navigationState() {
        previous.setDisable(page <= 0);
        next.setDisable(page + 1 >= pdf.pages());
        pageNumber.setDisable(false);
        pageNumber.setText(Integer.toString(page + 1));
    }

    private void layoutPage() {
        if (image.getImage() == null || scroll.getViewportBounds().getWidth() < 1) {
            return;
        }
        image.setFitWidth(Math.max(1, (scroll.getViewportBounds().getWidth() - 16) * zoom));
        Platform.runLater(() -> {
            if (closed) {
                return;
            }
            scroll.layout();
            scroll.setHvalue(toScroll(x, image.getBoundsInLocal().getWidth(), scroll.getViewportBounds().getWidth()));
            scroll.setVvalue(toScroll(y, image.getBoundsInLocal().getHeight(), scroll.getViewportBounds().getHeight()));
        });
    }

    private void observeScroll() {
        if (closed || loading != null || page < 0) {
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
        tracker.moved(new Anchor(page, -1, x, y, anchor));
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
        closed = true;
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
