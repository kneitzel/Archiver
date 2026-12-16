package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MessageReader;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.ReadingProgress;
import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.document.EpubBook;
import de.neitzel.archiver.document.PdfFile;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises document navigation behavior using isolated fixtures. */
class DocumentNavigationTest {

    /** Creates the DocumentNavigationTest fixture. */
    DocumentNavigationTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path root;

    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll
    static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        Platform.setImplicitExit(false);
    }

    /** Regional rendering must agree with the full image after rotating a nonzero crop box.
     * @throws Exception on PDF fixture or render failure
     */
    @Test void pdfRegionsRespectCropAndRotation() throws Exception {
        var file = root.resolve("Cropped.pdf");
        try (var pdf = new PDDocument()) {
            for (int angle : new int[]{0, 90, 180, 270}) {
                var sheet = new PDPage();
                sheet.setCropBox(new org.apache.pdfbox.pdmodel.common.PDRectangle(25, 30, 240, 320));
                sheet.setRotation(angle);
                pdf.addPage(sheet);
                try (var content = new org.apache.pdfbox.pdmodel.PDPageContentStream(pdf, sheet)) {
                    content.setNonStrokingColor(java.awt.Color.BLUE);
                    content.addRect(80, 95, 98, 137);
                    content.fill();
                }
            }
            pdf.save(file.toFile());
        }
        try (var pdf = new PdfFile(file)) {
            var area = new java.awt.Rectangle(75, 96, 330, 350);
            for (int page = 0; page < 4; page++) {
                int width = (int) pdf.size(page).width() * 2;
                var full = pdf.renderAtWidth(page, width);
                var part = pdf.renderRegion(page, width, area);
                int blue = 0;
                for (int y = 5; y < area.height; y += 11) {
                    for (int x = 5; x < area.width; x += 11) {
                        var pixel = part.getRGB(x, y);
                        if (pixel == java.awt.Color.BLUE.getRGB()) blue++;
                        assertEquals(full.getRGB(area.x + x, area.y + y), pixel, "Page " + page);
                    }
                }
                assertTrue(blue > 0);
            }
            assertThrows(java.io.IOException.class, () -> pdf.renderRegion(0, 9000, new java.awt.Rectangle(4200, 4200)));
        }
    }

    /** A sharp PDF must have one raster pixel per physical display pixel, including after resizing.
     * @throws Exception on reader failure
     */
    @Test void pdfMatchesDisplayPixelsAndRefinesLargeZoom() throws Exception {
        var file = root.resolve("SmallPrint.pdf");
        try (var pdf = new PDDocument()) {
            var sheet = new PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle.A4);
            pdf.addPage(sheet);
            try (var content = new org.apache.pdfbox.pdmodel.PDPageContentStream(pdf, sheet)) {
                content.beginText();
                content.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(
                        org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 7);
                content.newLineAtOffset(25, 815);
                content.showText("Rechnung 15309 / 18.12. Betrag 12,84 EUR");
                content.endText();
                content.setNonStrokingColor(java.awt.Color.BLUE);
                content.addRect(510, 0, 86, 90);
                content.fill();
            }
            var rotated = new PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle.A4);
            rotated.setRotation(90);
            pdf.addPage(rotated);
            pdf.save(file.toFile());
        }
        try (var archive = new LocalArchive(root, false)) {
            var entry = archive.refresh().entries().getFirst();
            var progress = new ReadingProgress(archive, entry, root.resolve("profile"));
            var reader = fx(() -> reader(file, 0, progress));
            var pane = reader.pane();
            var stage = fx(() -> {
                var window = new Stage();
                window.setScene(new Scene(pane, 1150, 640));
                window.show();
                window.setRenderScaleX(2);
                window.setRenderScaleY(2);
                return window;
            });
            try {
                var pageImage = fx(() -> (ImageView) pane.lookup("ImageView"));
                await(() -> pageImage.getImage() != null && pageImage.getFitWidth() > 0);
                await(() -> Math.abs(pageImage.getImage().getWidth() - pageImage.getFitWidth() * 2) <= 1);
                fx(() -> { stage.setWidth(920); return null; });
                await(() -> pageImage.getFitWidth() < 920
                        && Math.abs(pageImage.getImage().getWidth() - pageImage.getFitWidth() * 2) <= 1);
                fx(() -> {
                    stage.setRenderScaleX(1);
                    stage.setRenderScaleY(1);
                    return null;
                });
                await(() -> Math.abs(pageImage.getImage().getWidth() - pageImage.getFitWidth()) <= 1);
                fx(() -> {
                    stage.setRenderScaleX(2);
                    stage.setRenderScaleY(2);
                    @SuppressWarnings("unchecked") var zoom = (ChoiceBox<String>) pane.lookup("#page-zoom");
                    zoom.setValue("150 %");
                    zoom.setValue("250 %");
                    return null;
                });
                await(() -> pane.lookup("#pdf-detail") instanceof ImageView detail && detail.getImage() != null
                        && detail.getImage().getWidth() >= 2 * detail.getFitWidth() - 1);
                fx(() -> {
                    var scroll = (ScrollPane) pane.lookup(".scroll-pane");
                    scroll.setHvalue(1);
                    scroll.setVvalue(1);
                    // A pulse after panning changes the viewport origin, not its extent.
                    scroll.requestLayout();
                    pane.layout();
                    return null;
                });
                fx(() -> {
                    var scroll = (ScrollPane) pane.lookup(".scroll-pane");
                    assertEquals(1, scroll.getHvalue(), 0.001, "Horizontal pan was reset");
                    assertEquals(1, scroll.getVvalue(), 0.001, "Vertical pan was reset");
                    return null;
                });
                await(() -> {
                    var detail = (ImageView) pane.lookup("#pdf-detail");
                    var pixels = detail.getImage();
                    return pixels != null && pixels.getPixelReader().getArgb(
                            (int) pixels.getWidth() - 25, (int) pixels.getHeight() - 25) == 0xff0000ff;
                });
                assertNull(archive.cachedSnapshot().orElseThrow().entries().getFirst().position());
                fx(() -> {
                    @SuppressWarnings("unchecked") var zoom = (ChoiceBox<String>) pane.lookup("#page-zoom");
                    zoom.setValue("100 %");
                    button(pane, "#next-page").fire();
                    return null;
                });
                await(() -> page(pane).getText().equals("2") && pageImage.getImage().getWidth() > pageImage.getImage().getHeight()
                        && Math.abs(pageImage.getImage().getWidth() - pageImage.getFitWidth() * 2) <= 1
                        && ((ImageView) pane.lookup("#pdf-detail")).getImage() == null);
            } finally {
                fx(() -> { reader.close(); stage.hide(); return null; });
            }
        }
    }

    /**
     * Verifies that buttons and shortcuts share page bounds with independent reader views.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void buttonsAndShortcutsSharePageBoundsWithIndependentReaderViews() throws Exception {
        var file = root.resolve("Dokument.pdf");
        try (var pdf = new PDDocument()) {
            pdf.addPage(new PDPage());
            pdf.addPage(new PDPage());
            pdf.save(file.toFile());
        }
        try (var archive = new LocalArchive(root, false)) {
            var entry = archive.refresh().entries().getFirst();
            var progress = new ReadingProgress(archive, entry, root.resolve("test-profile"));
            var zoom = archive.scale(entry, "pdf");
            zoom.select(150);
            var raster = new PdfFile(file);
            try {
                assertEquals(1200, raster.renderAtWidth(0, 1200).getWidth());
                var bounded = raster.renderAtWidth(0, 8000);
                assertTrue(bounded.getHeight() <= PdfFile.MAX_EDGE);
                assertTrue((long) bounded.getHeight() * bounded.getWidth() <= PdfFile.MAX_PIXELS);
            } finally { raster.close(); }
            fx(() -> {
                var status = new Label();
                var tracker = new ReadingTracker(progress, status);
                var pane = new PdfPane(new PdfFile(file), new Anchor(0, -1, 0, 0, ""), tracker, status, zoom);
                try {
                    @SuppressWarnings("unchecked")
                    var selector = (ChoiceBox<String>) pane.lookup("#page-zoom");
                    assertEquals("150 %", selector.getValue());
                    selector.setValue("100 %");
                    assertEquals(100, zoom.value());
                } finally {
                    pane.close();
                    tracker.close();
                }
                return null;
            });
            assertNull(archive.cachedSnapshot().orElseThrow().entries().getFirst().position());
            var readers = fx(() -> new Reader[] {reader(file, 0, progress), reader(file, 1, progress)});
            var left = readers[0].pane();
            var right = readers[1].pane();
            try {
                await(() -> page(left).getText().equals("1") && page(right).getText().equals("2"));
                fx(() -> {
                    assertTrue(button(left, "#previous-page").isDisabled());
                    assertTrue(button(right, "#next-page").isDisabled());
                    shortcut(left, KeyCode.LEFT);
                    button(right, "#next-page").fire();
                    assertEquals("1", page(left).getText());
                    assertEquals("2", page(right).getText());
                    button(left, "#next-page").fire();
                    assertTrue(button(left, "#next-page").isDisabled());
                    assertTrue(page(left).isDisabled());
                    return null;
                });
                await(() -> page(left).getText().equals("2"));
                fx(() -> {
                    assertTrue(button(left, "#next-page").isDisabled());
                    shortcut(left, KeyCode.LEFT);
                    return null;
                });
                await(() -> page(left).getText().equals("1"));
                fx(() -> {
                    assertEquals("2", page(right).getText());
                    button(left, "#next-page").fire();
                    readers[0].close();
                    assertNull(button(left, "#next-page").getOnAction());
                    assertTrue(button(left, "#next-page").isDisabled());
                    assertEquals("1", page(left).getText());
                    return null;
                });
                // The unaffected viewer can still navigate after the first viewer has closed.
                fx(() -> {
                    shortcut(right, KeyCode.LEFT);
                    return null;
                });
                await(() -> page(right).getText().equals("1"));
                assertEquals("1", fx(() -> page(left).getText()));
            } finally {
                fx(() -> {
                    for (var reader : readers) reader.close();
                    return null;
                });
            }
        }
    }

    /**
     * Verifies that EPUB restores chapter and uses the same commands for both inputs.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void epubRestoresChapterAndUsesTheSameCommandsForBothInputs() throws Exception {
        var book = new EpubBook("", List.of(new EpubBook.Chapter("Erstes", "<p>Erster</p>", List.of()),
                new EpubBook.Chapter("Zweites", "<p>Zweiter</p>", List.of())), "");
        java.nio.file.Files.writeString(root.resolve("fixture.md"), "# Fixture");
        try (var archive = new LocalArchive(root, false)) {
            var entry = archive.refresh().entries().getFirst();
            var progress = new ReadingProgress(archive, entry, root.resolve("test-profile"));
            var scale = archive.scale(entry, "epub");
            scale.select(24);
            fx(() -> {
                var status = new Label();
                var tracker = new ReadingTracker(progress, status);
                var pane = new EpubPane(book, new Anchor(1, 0, 0, 0, ""), tracker, status, scale);
                try {
                    var reset = (Button) pane.lookup("#epub-reset");
                    assertEquals("24 px", reset.getText());
                    ((Button) pane.lookup("#larger")).fire();
                    assertEquals(26, scale.value());
                    reset.fire();
                    assertEquals(18, scale.value());
                    var chapter = (ChoiceBox<?>) pane.lookup("#chapters");
                    assertEquals(1, chapter.getValue());
                    var previous = (Button) pane.lookup("#previous-chapter");
                    var next = (Button) pane.lookup("#next-chapter");
                    assertTrue(next.isDisabled());
                    shortcut(pane, KeyCode.RIGHT);
                    assertEquals(1, chapter.getValue());
                    previous.fire();
                    assertEquals(0, chapter.getValue());
                    assertTrue(previous.isDisabled());
                    shortcut(pane, KeyCode.RIGHT);
                    assertEquals(1, chapter.getValue());
                } finally {
                    pane.close();
                    tracker.close();
                }
                return null;
            });
        }
    }

    /**
     * Verifies that attachment commands track selected file and detach on close.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void attachmentCommandsTrackSelectedFileAndDetachOnClose() throws Exception {
        fx(() -> {
            Platform.setImplicitExit(false);
            var opened = new AtomicReference<MessageReader.Attachment>();
            var saved = new AtomicReference<MessageReader.Attachment>();
            var editor = new MessagePane(saved::set, opened::set);
            var pdf = new MessageReader.Attachment("Dokument.pdf", "application/pdf", List.of(0));
            var archive = new MessageReader.Attachment("Archiv.zip", "application/zip", List.of(1));
            editor.display(new MessageReader.Preview(new MessageReader.Headers("E-Mail", "", "", "", null),
                    "Nachricht", "", List.of(pdf, archive), false, null));
            var stage = new Stage();
            stage.setScene(new Scene(editor, 650, 400));
            stage.show();
            try {
                var tabs = (TabPane) editor.lookup(".tab-pane");
                tabs.getSelectionModel().selectLast();
                editor.applyCss();
                editor.layout();
                var list = (ListView<?>) editor.lookup("#attachments");
                var open = (Button) editor.lookup("#open-attachment");
                var save = (Button) editor.lookup("#save-attachment");
                assertTrue(open.isDisabled());
                assertTrue(save.isDisabled());
                list.getSelectionModel().select(1);
                assertTrue(open.isDisabled());
                assertFalse(save.isDisabled());
                open.fire();
                save.fire();
                assertNull(opened.get());
                assertSame(archive, saved.get());
                list.getSelectionModel().select(0);
                open.fire();
                assertSame(pdf, opened.get());
                editor.close();
                assertNull(open.getOnAction());
                assertNull(save.getOnAction());
            } finally {
                editor.close();
                stage.close();
            }
            return null;
        });
    }

    /**
     * Reader surface and position tracker used by the keyboard navigation fixture.
     *
     * @param pane JavaFX container being configured
     * @param tracker recipient of changes to the reader's visible position
     */
    private record Reader(PdfPane pane, ReadingTracker tracker) {
        /** Releases the resources held by document navigation fixture. */
        void close() {
            pane.close();
            tracker.close();
        }
    }

    /**
     * Constructs a reader and its position tracker for the navigation fixture.
     *
     * @param file file accessed by the operation
     * @param index zero-based item or page position
     * @param progress storage used to restore and save the document's reader position
     * @return prepared reader pane paired with its test position tracker
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static Reader reader(Path file, int index, ReadingProgress progress) throws Exception {
        var status = new Label();
        var tracker = new ReadingTracker(progress, status);
        return new Reader(new PdfPane(new PdfFile(file), new Anchor(index, -1, 0, 0, ""), tracker, status), tracker);
    }

    /**
     * Sends the platform-appropriate reader shortcut to the selected control.
     *
     * @param pane JavaFX container being configured
     * @param code protocol error or status code
     */
    private static void shortcut(javafx.scene.Node pane, KeyCode code) {
        boolean mac = System.getProperty("os.name").startsWith("Mac");
        pane.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, !mac, false, mac));
    }

    /**
     * Locates a reader navigation button by its CSS identifier.
     *
     * @param pane JavaFX container being configured
     * @param selector CSS selector or function choosing the requested value
     * @return a reader navigation button by its CSS identifier
     */
    private static Button button(PdfPane pane, String selector) {
        return (Button) pane.lookup(selector);
    }

    /**
     * Locates the page-number field in the reader toolbar.
     *
     * @param pane JavaFX container being configured
     * @return the page-number field in the reader toolbar
     */
    private static TextField page(PdfPane pane) {
        return (TextField) pane.lookup("#page-number");
    }

    /**
     * Waits for the observed fixture condition within the test timeout.
     *
     * @param condition predicate that must hold for the operation
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void await(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            if (fx(condition::getAsBoolean)) return;
            Thread.sleep(15);
        }
        fail("Die PDF-Navigation hat den erwarteten Zustand nicht erreicht.");
    }

    /**
     * Runs the fixture action on the JavaFX application thread.
     *
     * @param <T> type of the value produced by the operation
     * @param action operation to execute on the JavaFX thread
     * @return value produced by the supplied operation
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}
