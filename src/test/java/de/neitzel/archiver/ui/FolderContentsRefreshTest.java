package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.DataGrid;
import javafx.application.Platform;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Exercises folder contents refresh behavior using isolated fixtures. */
class FolderContentsRefreshTest {

    /** Creates the FolderContentsRefreshTest fixture. */
    FolderContentsRefreshTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path root;

    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        fx(() -> Platform.setImplicitExit(false));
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

    /**
     * Verifies that deleting email removes its visible row without changing folders.
     *
     * @param others additional candidates to include
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @ParameterizedTest @ValueSource(ints = {0, 2, 70})
    void deletingEmailRemovesItsVisibleRowWithoutChangingFolders(int others) throws Exception {
        Files.writeString(root.resolve("Mail.eml"), "Subject: Refresh\r\n\r\nNachricht");
        for (int i = 0; i < others; i++)
            Files.writeString(root.resolve("Other" + i + ".eml"), "Subject: Other\r\n\r\nNachricht " + i);
        try (var archive = new LocalArchive(root, false)) {
            var snapshot = archive.refresh();
            var contents = new AtomicReference<FolderContents>();
            var grid = new AtomicReference<DataGrid<String, FolderContents.Row>>();
            var loaded = new CountDownLatch(1);
            var removed = new CountDownLatch(1);
            fx(() -> {
                var view = new FolderContents(entry -> {}, (owner, folder) -> {}, () -> {}, () -> {});
                contents.set(view);
                @SuppressWarnings("unchecked")
                var table = (DataGrid<String, FolderContents.Row>) view.lookup(".data-grid");
                grid.set(table);
                table.stateProperty().addListener((property, old, state) -> {
                    if (state.phase() == de.neitzel.grid.GridCoordinator.Phase.READY && state.result() != null) {
                        if (state.result().total().orElse(-1) == others + 1) loaded.countDown();
                        else if (loaded.getCount() == 0 && state.result().total().orElse(-1) == others) removed.countDown();
                    }
                });
                view.update(archive, snapshot, Set.of());
            });
            try {
                assertTrue(loaded.await(5, TimeUnit.SECONDS));
                fx(() -> grid.get().select("file:" + snapshot.entries().getFirst().id()));
                var updated = archive.deletePaths(List.of("Mail.eml"));
                fx(() -> {
                    contents.get().clearSelection();
                    contents.get().update(archive, updated, Set.of());
                });
                assertTrue(removed.await(5, TimeUnit.SECONDS), "Deleted email must leave the displayed page without navigation");
                fx(() -> {
                    assertTrue(grid.get().stateProperty().get().result().rows().stream()
                            .noneMatch(row -> row.model().archivePath().equals("Mail.eml")));
                    assertTrue(grid.get().lookupAll(".result-row .label").stream()
                            .map(javafx.scene.control.Label.class::cast).noneMatch(label -> label.getText().equals("Mail.eml")),
                            "The rendered row must also disappear");
                    assertEquals("", contents.get().folderPath());
                });
            } finally { fx(() -> contents.get().close()); }
        }
    }
}
