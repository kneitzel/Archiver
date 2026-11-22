package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.DataGrid;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.stage.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

class DocumentOpeningTest {
    @TempDir Path temporary;
    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit(); fx(() -> Platform.setImplicitExit(false));
    }
    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null); Platform.runLater(task); task.get(10, TimeUnit.SECONDS);
    }
    private static void await(BooleanSupplier condition, String description) throws Exception {
        var matched = new AtomicBoolean();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            fx(() -> matched.set(condition.getAsBoolean()));
            if (matched.get()) return;
            Thread.sleep(10);
        }
        fail("Timed out waiting for " + description);
    }

    @ParameterizedTest @CsvSource({"pdf,false", "html,false", "pdf,true", "html,true"})
    void openingFromFolderOrTrashUsesTabsAndReusesThemWithoutOpeningAnotherWindow(String extension, boolean trash) throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        Path file = root.resolve("Dokument." + extension);
        if (extension.equals("pdf")) {
            try (var pdf = new PDDocument()) {
                var page = new PDPage(); pdf.addPage(page);
                try (var text = new PDPageContentStream(pdf, page)) {
                    text.beginText(); text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    text.newLineAtOffset(50, 700); text.showText("PDF im Dokument-Tab"); text.endText();
                }
                pdf.save(file.toFile());
            }
        } else Files.writeString(file, "<html><body><h1>HTML im Dokument-Tab</h1></body></html>");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); if (trash) archive.deletePaths(List.of(file.getFileName().toString()));
        }
        var appRef = new AtomicReference<ArchiveBrowser>(); var stageRef = new AtomicReference<Stage>();
        var windows = new HashSet<Window>(); var opener = new AtomicReference<Runnable>();
        var extra = new AtomicReference<Runnable>();
        fx(() -> {
            var app = new ArchiveBrowser();
            try {
                var settings = ArchiveBrowser.class.getDeclaredField("settings"); settings.setAccessible(true);
                settings.set(app, new UserSettings(temporary.resolve("settings.json")));
            } catch (ReflectiveOperationException failure) { throw new RuntimeException(failure); }
            ParametersImpl.registerParameters(app, new ParametersImpl(new String[]{root.toString()}));
            var stage = new Stage(); appRef.set(app); stageRef.set(stage); app.start(stage);
        });
        try {
            await(() -> {
                var bar = (MenuBar) stageRef.get().getScene().lookup(".menu-bar");
                return bar.getMenus().stream().flatMap(menu -> menu.getItems().stream())
                        .anyMatch(item -> item.getText().equals("Neu einlesen") && !item.isDisable());
            }, "archive readiness");
            if (!trash) await(() -> {
                if (!(stageRef.get().getScene().lookup(".data-grid") instanceof DataGrid<?, ?> grid)) {
                    return false;
                }
                var state = grid.stateProperty().get();
                return state != null && state.result() != null && !state.result().rows().isEmpty();
            }, "document row in the file grid");
            fx(() -> {
                windows.addAll(Window.getWindows());
                if (trash) {
                    ((Button) stageRef.get().getScene().lookup("#trash-button")).fire();
                    var pane = (TrashPane) stageRef.get().getScene().lookup("#archive-trash");
                    @SuppressWarnings("unchecked") var items = (TableView<LocalArchive.TrashItem>) pane.lookup("#trash-items");
                    var item = items.getItems().getFirst();
                    opener.set(() -> pane.itemContextMenu(item).getItems().getFirst().fire());
                } else {
                    @SuppressWarnings("unchecked") var grid = (DataGrid<String, FolderContents.Row>) stageRef.get().getScene().lookup(".data-grid");
                    var contents = (FolderContents) grid.getParent();
                    var row = grid.stateProperty().get().result().rows().getFirst().model();
                    opener.set(() -> contents.contextMenu(row).getItems().getFirst().fire());
                    extra.set(() -> contents.contextMenu(row).getItems().get(1).fire());
                }
                opener.get().run();
            });
            await(() -> stageRef.get().getScene().lookup("#document-details") != null, "document tab");
            var first = new AtomicReference<Node>();
            fx(() -> {
                first.set(stageRef.get().getScene().lookup("#document-details"));
                assertTrue(Window.getWindows().stream().filter(Stage.class::isInstance).allMatch(windows::contains),
                        "PDF and HTML must not open another document window");
                if (extension.equals("pdf")) assertNotNull(stageRef.get().getScene().lookup("ImageView"));
                else {
                    assertNotNull(stageRef.get().getScene().lookup("WebView"));
                    var viewer = assertInstanceOf(de.neitzel.fx.control.HtmlViewer.class,
                            stageRef.get().getScene().lookup("#html-document"));
                    assertFalse(viewer.isMediaButtonVisible(), "Archiver places its localized action in the document toolbar");
                    var media = (Button) stageRef.get().getScene().lookup("#external-media-load");
                    assertEquals("Externe Medien laden", media.getText());
                    assertTrue(media.isDisabled(), "This fixture contains no external images");
                }
                opener.get().run();
                assertSame(first.get(), stageRef.get().getScene().lookup("#document-details"), "Normal open reuses the tab");
                if (!trash) extra.get().run();
            });
            if (!trash) await(() -> {
                var details = stageRef.get().getScene().lookup("#document-details");
                return details != null && details != first.get();
            }, "additional document tab");
        } finally {
            fx(() -> {
                try {
                    var workspace = ArchiveBrowser.class.getDeclaredField("workspace"); workspace.setAccessible(true);
                    ((ArchiveWorkspace) workspace.get(appRef.get())).quit();
                } catch (ReflectiveOperationException failure) { throw new RuntimeException(failure); }
            });
            for (int i = 0; i < 4; i++) fx(() -> {});
            fx(() -> { appRef.get().stop(); stageRef.get().hide(); });
        }
    }
}
