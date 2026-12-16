package de.neitzel.archiver.ui;

import de.neitzel.archiver.document.PdfFile;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import javafx.animation.PauseTransition;
import javafx.beans.value.ObservableValue;
import javafx.concurrent.Task;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.stage.Window;
import javafx.util.Duration;

/** Keeps the PDF's logical scroll surface stable while rendering at physical display resolution. */
final class PdfPageView extends Group implements AutoCloseable {
    /** Whole page, also visible during zoom and panning while a sharper region is pending. */
    private final ImageView image = new ImageView();
    /** Visible region at native resolution for pages too large for a full bitmap. */
    private final ImageView detail = new ImageView();
    /** Viewer whose viewport selects the page region. */
    private final ScrollPane scroll;
    /** Document shared with the navigation worker. */
    private final PdfFile pdf;
    /** Follows the current window through docking and screen changes. */
    private final ObservableValue<Number> scale = sceneProperty().flatMap(Scene::windowProperty)
            .flatMap(Window::renderScaleXProperty).orElse(1.0);
    /** Waits for resize, zoom or scroll events to settle. */
    private final PauseTransition settle = new PauseTransition(Duration.millis(90));
    /** Current page and its true aspect ratio, independent of bitmap rounding. */
    private PdfFile.PageSize size;
    /** Document page index. */
    private int page;
    /** At most one refinement runs at once. */
    private Task<WritableImage> pending;
    /** Currently visible high-resolution region. */
    private Request displayed;

    /** Identifies a full-page refinement or a region in physical pixels.
     * @param page document page index
     * @param pixels physical width of the whole page
     * @param area region within the page, or null for a full page
     */
    private record Request(int page, int pixels, Rectangle area) {}

    /** Creates the two image layers.
     * @param pdf reader used on the background thread
     * @param scroll viewport containing this page
     */
    PdfPageView(PdfFile pdf, ScrollPane scroll) {
        this.pdf = pdf;
        this.scroll = scroll;
        detail.setId("pdf-detail");
        detail.setMouseTransparent(true);
        getChildren().addAll(image, detail);
        scale.addListener((property, before, after) -> refresh());
        scroll.hvalueProperty().addListener(ignored -> refresh());
        scroll.vvalueProperty().addListener(ignored -> refresh());
        settle.setOnFinished(event -> refine());
    }

    /** Physical width at the current display scale.
     * @param width logical page width
     * @return requested pixels
     */
    int pixels(double width) {
        return Math.max(1, (int) Math.round(width * scale.getValue().doubleValue()));
    }

    /** Installs a new page after initial rendering.
     * @param index document page
     * @param dimensions rotated size in PDF points
     * @param preview initial full-page raster
     */
    void show(int index, PdfFile.PageSize dimensions, WritableImage preview) {
        page = index;
        size = dimensions;
        image.setImage(preview);
        clearDetail();
    }

    /** Recalculates geometry without waiting for the worker.
     * @param width logical width at the current zoom
     */
    void fit(double width) {
        if (size == null) return;
        if (displayed != null && image.getFitWidth() != width) clearDetail();
        image.setFitWidth(width);
        image.setFitHeight(size.heightAt(width));
        refresh();
    }

    /** Removes the previous overlay when the page geometry changes. */
    private void clearDetail() {
        detail.setImage(null);
        detail.setFitWidth(0);
        detail.setFitHeight(0);
        detail.relocate(0, 0);
        displayed = null;
    }

    /** Coalesces rapid changes without affecting page navigation or saved reader position. */
    private void refresh() {
        if (size == null) return;
        if (displayed != null && size.fits(pixels(image.getFitWidth()))) clearDetail();
        settle.playFromStart();
    }

    /** Computes the physical part of the page to draw, including a small scrolling margin.
     * @return current request, or null if the whole page already matches the display
     */
    private Request request() {
        var viewport = scroll.getViewportBounds();
        double width = image.getFitWidth(), height = image.getFitHeight();
        if (size == null || width < 1 || viewport.getWidth() < 1 || viewport.getHeight() < 1) return null;
        int target = pixels(width);
        if (size.fits(target)) {
            if (Math.abs(image.getImage().getWidth() - target) <= 1) return null;
            return new Request(page, target, null);
        }
        // Even a very large monitor must fit within the per-image allocation budget.
        double visibleWidth = Math.min(width, viewport.getWidth());
        double visibleHeight = Math.min(height, viewport.getHeight());
        double limit = Math.min((PdfFile.MAX_EDGE - 2) / Math.max(visibleWidth, visibleHeight),
                Math.sqrt((PdfFile.MAX_PIXELS - 2 * PdfFile.MAX_EDGE) / (visibleWidth * visibleHeight)));
        target = Math.min(target, Math.max(1, (int) (limit * width)));
        double ratio = target / width;
        int left = (int) Math.floor((width - visibleWidth) * scroll.getHvalue() * ratio);
        int top = (int) Math.floor((height - visibleHeight) * scroll.getVvalue() * ratio);
        int rows = Math.max(1, (int) Math.floor(height * ratio));
        int wide = Math.min(target, (int) Math.ceil(visibleWidth * ratio) + 1);
        int high = Math.min(rows, (int) Math.ceil(visibleHeight * ratio) + 1);
        var visible = new Rectangle(Math.clamp(left, 0, target - wide), Math.clamp(top, 0, rows - high), wide, high);
        if (displayed != null && displayed.pixels() == target && displayed.area().contains(visible)) return displayed;
        if (wide + 256 <= PdfFile.MAX_EDGE && high + 256 <= PdfFile.MAX_EDGE
                && (long) (wide + 256) * (high + 256) <= PdfFile.MAX_PIXELS) {
            visible.grow(128, 128);
            visible = visible.intersection(new Rectangle(0, 0, target, rows));
        }
        return new Request(page, target, visible);
    }

    /** Draws the latest request off the FX thread and drops stale results. */
    private void refine() {
        if (pending != null) return;
        var next = request();
        if (next == null || next.equals(displayed)) return;
        var task = new Task<WritableImage>() {
            @Override protected WritableImage call() throws Exception {
                var bitmap = next.area() == null ? pdf.renderAtWidth(next.page(), next.pixels())
                        : pdf.renderRegion(next.page(), next.pixels(), next.area());
                return isCancelled() ? null : toImage(bitmap);
            }
        };
        pending = task;
        task.setOnSucceeded(event -> {
            if (pending != task) return;
            pending = null;
            if (!next.equals(request())) {
                refresh();
                return;
            }
            if (next.area() == null) {
                image.setImage(task.getValue());
            } else {
                var area = next.area();
                double unit = image.getFitWidth() / next.pixels();
                detail.setFitWidth(area.width * unit);
                detail.setFitHeight(area.height * unit);
                detail.relocate(area.x * unit, area.y * unit);
                detail.setImage(task.getValue());
                displayed = next;
            }
        });
        task.setOnFailed(event -> {
            if (pending != task) return;
            pending = null;
            System.getLogger(PdfPageView.class.getName()).log(System.Logger.Level.WARNING,
                    "PDF-Ausschnitt konnte nicht gerendert werden", task.getException());
        });
        Thread.ofVirtual().name("archiver-pdf-detail").start(task);
    }

    /** Copies opaque PDF pixels into a detached JavaFX image before publication.
     * @param bitmap PDFBox output
     * @return completed image
     */
    static WritableImage toImage(BufferedImage bitmap) {
        int width = bitmap.getWidth(), height = bitmap.getHeight();
        var result = new WritableImage(width, height);
        var writer = result.getPixelWriter();
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            bitmap.getRGB(0, y, width, 1, row, 0, width);
            writer.setPixels(0, y, width, 1, PixelFormat.getIntArgbInstance(), row, 0, width);
        }
        return result;
    }

    /** Releases the page and stops outstanding detail work. */
    @Override public void close() {
        size = null;
        settle.stop();
        if (pending != null) pending.cancel();
        pending = null;
        clearDetail();
    }
}
