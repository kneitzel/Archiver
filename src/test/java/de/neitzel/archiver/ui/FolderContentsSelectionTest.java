package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.DataGrid;
import de.neitzel.fx.view.RowSelectionMode;
import javafx.application.Platform;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static org.junit.jupiter.api.Assertions.*;

class FolderContentsSelectionTest {
    @TempDir Path directory;

    @BeforeAll static void toolkit() throws Exception {
        var started = new CountDownLatch(1);
        try { Platform.startup(started::countDown); }
        catch (IllegalStateException running) { started.countDown(); }
        assertTrue(started.await(10, TimeUnit.SECONDS));
    }

    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null);
        Platform.runLater(task);
        task.get(10, TimeUnit.SECONDS);
    }

    static FolderContents ownerOf(DataGrid<?, ?> grid) {
        for (var parent = grid.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof FolderContents contents) return contents;
        }
        throw new AssertionError("DataGrid is outside its folder tab");
    }

    @Test void multiSelectionDisablesSingleFileActionsAndReportsCount() throws Exception {
        Files.writeString(directory.resolve("a.txt"), "A");
        Files.writeString(directory.resolve("b.txt"), "B");
        try (var archive = new LocalArchive(directory, false)) {
            var snapshot = archive.refresh();
            var reference = new AtomicReference<FolderContents>();
            var gridReference = new AtomicReference<DataGrid<String, FolderContents.Row>>();
            var loaded = new CountDownLatch(1);
            var statusUpdates = new AtomicInteger();
            fx(() -> {
                var contents = new FolderContents(entry -> {}, (owner, folder) -> {},
                        () -> {}, statusUpdates::incrementAndGet);
                reference.set(contents);
                @SuppressWarnings("unchecked")
                var grid = (DataGrid<String, FolderContents.Row>) contents.lookup(".data-grid");
                gridReference.set(grid);
                grid.stateProperty().addListener((property, old, state) -> {
                    if (state.result() != null && state.result().rows().size() == 2) loaded.countDown();
                });
                contents.update(archive, snapshot, Set.of());
            });
            try {
                assertTrue(loaded.await(10, TimeUnit.SECONDS), "Fixture files must be displayed");
                fx(() -> {
                    var contents = reference.get();
                    var grid = gridReference.get();
                    assertEquals(RowSelectionMode.MULTIPLE, grid.getSelectionMode());
                    var keys = snapshot.entries().stream().map(e -> "file:" + e.id()).toList();
                    grid.select(keys.getFirst());
                    assertNotNull(contents.selection().get());
                    grid.selectKeys(keys);
                    assertNull(contents.selection().get(), "Single-file actions need exactly one selection");
                    assertEquals(2, grid.selectedElementsProperty().size());
                    assertTrue(contents.resultSummary().endsWith("2 ausgewählt"));
                    grid.selectKeys(List.of(keys.getFirst(), "file:off-page"));
                    assertNull(contents.selection().get(), "Retained off-page selections also count");
                    grid.select(null);
                    assertNull(contents.selection().get());
                    assertTrue(statusUpdates.get() > 0);
                });
            } finally { fx(() -> reference.get().close()); }
        }
    }
}
