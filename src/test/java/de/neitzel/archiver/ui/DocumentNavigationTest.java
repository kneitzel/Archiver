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
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class DocumentNavigationTest {
    @TempDir Path root;

    @BeforeAll
    static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
    }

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

    @Test
    void epubRestoresChapterAndUsesTheSameCommandsForBothInputs() throws Exception {
        var book = new EpubBook("", List.of(new EpubBook.Chapter("Erstes", "<p>Erster</p>", List.of()),
                new EpubBook.Chapter("Zweites", "<p>Zweiter</p>", List.of())), "");
        java.nio.file.Files.writeString(root.resolve("fixture.md"), "# Fixture");
        try (var archive = new LocalArchive(root, false)) {
            var entry = archive.refresh().entries().getFirst();
            var progress = new ReadingProgress(archive, entry, root.resolve("test-profile"));
            fx(() -> {
                var status = new Label();
                var tracker = new ReadingTracker(progress, status);
                var pane = new EpubPane(book, new Anchor(1, 0, 0, 0, ""), tracker, status);
                try {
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

    private record Reader(PdfPane pane, ReadingTracker tracker) {
        void close() {
            pane.close();
            tracker.close();
        }
    }

    private static Reader reader(Path file, int index, ReadingProgress progress) throws Exception {
        var status = new Label();
        var tracker = new ReadingTracker(progress, status);
        return new Reader(new PdfPane(new PdfFile(file), new Anchor(index, -1, 0, 0, ""), tracker, status), tracker);
    }

    private static void shortcut(javafx.scene.Node pane, KeyCode code) {
        boolean mac = System.getProperty("os.name").startsWith("Mac");
        pane.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, !mac, false, mac));
    }

    private static Button button(PdfPane pane, String selector) {
        return (Button) pane.lookup(selector);
    }

    private static TextField page(PdfPane pane) {
        return (TextField) pane.lookup("#page-number");
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            if (fx(condition::getAsBoolean)) return;
            Thread.sleep(15);
        }
        fail("Die PDF-Navigation hat den erwarteten Zustand nicht erreicht.");
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}
