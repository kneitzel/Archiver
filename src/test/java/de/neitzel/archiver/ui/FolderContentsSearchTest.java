package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.DataGrid;
import de.neitzel.grid.GridCoordinator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises folder contents search behavior using isolated fixtures. */
class FolderContentsSearchTest {

    /** Creates the FolderContentsSearchTest fixture. */
    FolderContentsSearchTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path root;

    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
    }

    /**
     * Checks local and archive-wide display paths while keeping the underlying file identities.
     *
     * @throws Exception if archive setup or the asynchronous search fails
     */
    @Test void pathsFollowTheSearchScope() throws Exception {
        Files.createDirectories(root.resolve("a/b/c"));
        Files.createDirectories(root.resolve("a/b2"));
        Files.writeString(root.resolve("a/b/direct.md"), "Treffer");
        Files.writeString(root.resolve("a/b/c/someFile.md"), "Treffer");
        Files.writeString(root.resolve("a/b2/outside.md"), "Treffer");
        try (var archive = new LocalArchive(root, false)) {
            var snapshot = archive.refresh();
            var folder = snapshot.folders().stream().filter(f -> f.path().equals("a/b")).findFirst().orElseThrow();
            var reference = new AtomicReference<FolderContents>();
            var found = new CountDownLatch(1);
            fx(() -> {
                var tab = new FolderContents(entry -> {}, (owner, selected) -> {}, () -> {}, () -> {});
                reference.set(tab);
                new javafx.scene.Scene(tab, 1000, 650);
                tab.update(archive, snapshot, Set.of());
                tab.open(folder);
                tab.showFind();
                search(tab).setText("Treffer");
                tab.rows().addListener((javafx.beans.InvalidationListener) rows -> {
                    if (tab.rows().size() == 2) found.countDown();
                });
                tab.searchNow();
            });
            var tab = reference.get();
            try {
                assertTrue(found.await(5, TimeUnit.SECONDS));
                fx(() -> {
                    var local = List.of("c/someFile.md", "direct.md");
                    assertEquals(local, tab.rows().stream().map(FolderContents.Row::path).toList());
                    assertEquals("a/b/c/someFile.md", tab.rows().getFirst().archivePath());
                    var entire = (CheckBox) tab.lookup("#entire");
                    entire.fire();
                    assertEquals(List.of("a/b/c/someFile.md", "a/b/direct.md", "a/b2/outside.md"),
                            tab.rows().stream().map(FolderContents.Row::path).toList());
                    entire.fire();
                    assertEquals(local, tab.rows().stream().map(FolderContents.Row::path).toList());
                });
            } finally {
                fx(tab::close);
            }
        }
    }

    /**
     * Verifies that changing archive cancels search and closing disconnects the find controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void changingArchiveCancelsSearchAndClosingDisconnectsTheFindControls() throws Exception {
        Path first = Files.createDirectory(root.resolve("first"));
        Path second = Files.createDirectory(root.resolve("second"));
        Files.writeString(first.resolve("First.md"), "Oldquery");
        Files.writeString(second.resolve("Second.md"), "Newquery");
        try (var oldArchive = new LocalArchive(first, false); var newArchive = new LocalArchive(second, false)) {
            var oldSnapshot = oldArchive.refresh();
            var newSnapshot = newArchive.refresh();
            var reference = new AtomicReference<FolderContents>();
            var statusChanges = new AtomicInteger();
            try {
                fx(() -> {
                    var tab = new FolderContents(entry -> {}, (owner, folder) -> {}, () -> {}, statusChanges::incrementAndGet);
                    reference.set(tab);
                    new javafx.scene.Scene(tab, 1000, 650);
                    tab.update(oldArchive, oldSnapshot, Set.of());
                    tab.showFind();
                });
                var tab = reference.get();
                synchronized (oldArchive) {
                    fx(() -> {
                        TextField search = search(tab);
                        search.setText("Oldquery");
                        search.fireEvent(new ActionEvent());
                        assertTrue(tab.lookup("#search-toolbar").isVisible());
                        assertTrue(tab.lookup("#folder-view").isDisable());
                    });
                    fx(() -> {
                        tab.update(newArchive, newSnapshot, Set.of());
                        TextField search = search(tab);
                        search.setText("Newquery");
                        search.fireEvent(new ActionEvent());
                    });
                }

                var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (System.nanoTime() < deadline) {
                    var found = new AtomicReference<List<String>>();
                    fx(() -> {
                        var grid = (DataGrid<?, ?>) tab.lookup(".data-grid");
                        var state = grid.stateProperty().get();
                        if (state.phase() == GridCoordinator.Phase.READY && state.result() != null) {
                            found.set(state.result().rows().stream()
                                    .map(row -> ((FolderContents.Row) row.model()).archivePath()).toList());
                        }
                    });
                    if (List.of("Second.md").equals(found.get())) break;
                    Thread.sleep(15);
                }
                fx(() -> {
                    var grid = (DataGrid<?, ?>) tab.lookup(".data-grid");
                    assertEquals(List.of("Second.md"), grid.stateProperty().get().result().rows().stream()
                            .map(row -> ((FolderContents.Row) row.model()).archivePath()).toList());
                    var search = search(tab);
                    search.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE,
                            false, false, false, false));
                    assertFalse(tab.lookup("#search-toolbar").isVisible());
                    assertFalse(tab.lookup("#search-toolbar").isManaged());
                    assertFalse(((ChoiceBox<?>) tab.lookup("#folder-view")).isDisable());
                    assertEquals("", search.getText());
                    tab.showFind();
                    search.setText("Queued");
                    tab.close();
                    int afterClose = statusChanges.get();
                    search.setText("After close");
                    search.fireEvent(new ActionEvent());
                    assertEquals(afterClose, statusChanges.get());
                });
            } finally {
                if (reference.get() != null) fx(reference.get()::close);
            }
        }
    }

    /**
     * Locates the folder search input in the active test view.
     *
     * @param tab target tab in the docking workspace
     * @return the folder search input in the active test view
     */
    private static TextField search(FolderContents tab) {
        return (TextField) tab.lookup("#search");
    }

    /**
     * Runs the fixture action on the JavaFX application thread.
     *
     * @param action action to invoke when the command is accepted
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null);
        Platform.runLater(task);
        task.get(10, TimeUnit.SECONDS);
    }
}
