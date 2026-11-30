package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.archiver.core.LocalArchive;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises trash pane behavior using isolated fixtures. */
class TrashPaneTest {

    /** Creates the TrashPaneTest fixture. */
    TrashPaneTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path root;
    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit(); fx(() -> Platform.setImplicitExit(false));
    }
    /**
     * Runs the fixture action on the JavaFX application thread.
     *
     * @param action action to invoke when the command is accepted
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null); Platform.runLater(task); task.get(10, TimeUnit.SECONDS);
    }

    /**
     * Verifies that the trash pane lists original locations folder contents and disables write actions when read only or busy.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void listsOriginalLocationsFolderContentsAndDisablesWriteActionsWhenReadOnlyOrBusy() throws Exception {
        Files.createDirectory(root.resolve("Ordner"));
        Files.writeString(root.resolve("Ordner/A.md"), "Inhalt");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); var snapshot = archive.deletePaths(List.of("Ordner"));
            fx(() -> {
                var busy = new SimpleBooleanProperty();
                var restored = new AtomicInteger(); var emptied = new AtomicInteger(); var deleted = new AtomicInteger();
                var pane = new TrashPane(busy, new TrashPane.Actions() {
                    public void open(LocalArchive.Entry entry) {}
                    public void restore(List<LocalArchive.TrashItem> items) { restored.set(items.size()); }
                    public void delete(List<LocalArchive.TrashItem> items) { deleted.set(items.size()); }
                    public void empty() { emptied.incrementAndGet(); }
                });
                new Scene(pane, 900, 600);
                pane.update(snapshot, true); pane.applyCss(); pane.resize(900, 600); pane.layout();
                var menu = pane.itemContextMenu(snapshot.trashItems().getFirst());
                var restore = menu.getItems().get(1);
                var delete = (Button) pane.lookup("#trash-delete");
                var empty = (Button) pane.lookup("#trash-empty");
                assertFalse(restore.isDisable()); assertFalse(empty.isDisabled());
                assertEquals(List.of("Öffnen", "Wiederherstellen …", "", "Endgültig löschen …"), menu.getItems().stream()
                        .map(item -> item.getText() == null ? "" : item.getText()).toList());
                assertTrue(empty.localToScene(empty.getBoundsInLocal()).getMinX() > 600, "Empty trash belongs on the right");
                @SuppressWarnings("unchecked") var files = (TableView<LocalArchive.Entry>) pane.lookup("#trash-files");
                assertEquals(1, files.getItems().size());
                assertEquals("Ordner/A.md", LocalArchive.originalPath(files.getItems().getFirst()));
                restore.fire(); empty.fire(); delete.fire(); menu.getItems().get(3).fire();
                assertEquals(1, restored.get()); assertEquals(1, emptied.get()); assertEquals(1, deleted.get());
                busy.set(true); assertTrue(restore.isDisable()); assertTrue(delete.isDisabled()); assertTrue(empty.isDisabled());
                busy.set(false); pane.update(snapshot, false);
                assertTrue(restore.isDisable()); assertTrue(delete.isDisabled()); assertTrue(empty.isDisabled());
                pane.close();
            });
        }
    }

    /**
     * Verifies that delete command shares its guard and selection and detaches with the view.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void deleteCommandSharesItsGuardAndSelectionAndDetachesWithTheView() throws Exception {
        var first = new LocalArchive.TrashItem("a", "A.md", "trash/a", java.time.Instant.EPOCH, false, "TRASHED", "");
        var second = new LocalArchive.TrashItem("b", "B.md", "trash/b", java.time.Instant.EPOCH, false, "PURGING", "");
        var snapshot = new LocalArchive.Snapshot(List.of(), List.of(), 0, List.of(), Set.of(),
                List.of(), List.of(first, second));
        fx(() -> {
            var busy = new SimpleBooleanProperty();
            var deletions = new ArrayList<List<LocalArchive.TrashItem>>();
            var restores = new AtomicInteger();
            try (var pane = new TrashPane(busy, new TrashPane.Actions() {
                public void open(LocalArchive.Entry entry) {}
                public void restore(List<LocalArchive.TrashItem> items) { restores.incrementAndGet(); }
                public void delete(List<LocalArchive.TrashItem> items) { deletions.add(items); }
                public void empty() {}
            })) {
                new Scene(pane, 900, 600);
                pane.applyCss();
                pane.layout();
                pane.update(snapshot, true);
                @SuppressWarnings("unchecked")
                var table = (TableView<LocalArchive.TrashItem>) pane.lookup("#trash-items");
                var button = (Button) pane.lookup("#trash-delete");
                var empty = (Button) pane.lookup("#trash-empty");
                var selection = table.getSelectionModel();
                selection.selectIndices(0, 1);

                var retired = pane.itemContextMenu(first).getItems().get(3);
                var menu = pane.itemContextMenu(first);
                var restore = menu.getItems().get(1);
                var delete = menu.getItems().get(3);
                assertTrue(restore.isDisable());
                restore.fire();
                assertEquals(0, restores.get());
                assertNull(retired.getOnAction());
                retired.fire();
                assertTrue(deletions.isEmpty());

                Runnable allTriggers = () -> {
                    button.fire();
                    delete.fire();
                    table.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.DELETE,
                            false, false, false, false));
                };
                busy.set(true);
                allTriggers.run();
                busy.set(false);
                pane.update(snapshot, false);
                allTriggers.run();
                pane.update(snapshot, true);
                selection.clearSelection();
                assertTrue(button.isDisabled());
                assertTrue(delete.isDisable());
                assertFalse(empty.isDisabled(), "Empty trash requires entries, regardless of selection");
                allTriggers.run();
                assertTrue(deletions.isEmpty());

                selection.selectIndices(0, 1);
                allTriggers.run();
                selection.clearSelection();
                assertEquals(List.of(List.of(first, second), List.of(first, second), List.of(first, second)), deletions);
                assertThrows(UnsupportedOperationException.class, () -> deletions.getFirst().clear());

                pane.close();
                assertNull(button.getOnAction());
                assertNull(delete.getOnAction());
                assertNull(table.getOnKeyPressed());
                assertNull(table.getOnContextMenuRequested());
                allTriggers.run();
                assertEquals(3, deletions.size());
            }
        });
    }

    /**
     * Verifies that cancelling the confirmation keeps the entry and closing the dock detaches its commands.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void cancellingTheConfirmationKeepsTheEntryAndClosingTheDockDetachesItsCommands() throws Exception {
        var archiveRoot = Files.createDirectory(root.resolve("Archiv")).toRealPath();
        Files.writeString(archiveRoot.resolve("A.md"), "Inhalt");
        final LocalArchive.TrashItem item;
        try (var archive = new LocalArchive(archiveRoot, false)) {
            archive.refresh();
            item = archive.deletePaths(List.of("A.md")).trashItems().getFirst();
        }

        var stageRef = new AtomicReference<Stage>();
        var browser = new ArchiveBrowser();
        var settingsField = ArchiveBrowser.class.getDeclaredField("settings");
        settingsField.setAccessible(true);
        settingsField.set(browser, new UserSettings(root.resolve("settings.json")));
        fx(() -> {
            ParametersImpl.registerParameters(browser, new ParametersImpl(List.of(archiveRoot.toString())));
            var stage = new Stage();
            stageRef.set(stage);
            browser.start(stage);
        });
        try {
            var stage = stageRef.get();
            await(() -> stage.getScene().lookup("#trash-button") instanceof Button button
                    && !button.isDisabled() && "1".equals(button.getText()));
            fx(() -> ((Button) stage.getScene().lookup("#trash-button")).fire());
            await(() -> stage.getScene().lookup("#archive-trash") instanceof TrashPane);
            var commandButton = new AtomicReference<Button>();
            fx(() -> {
                var delete = (Button) stage.getScene().lookup("#trash-delete");
                commandButton.set(delete);
                assertFalse(delete.isDisabled());
                var confirmations = new AtomicInteger();
                Platform.runLater(() -> {
                    Window.getWindows().stream().filter(window -> window.isShowing() && window != stage)
                            .map(window -> window.getScene().getRoot())
                            .filter(DialogPane.class::isInstance)
                            .map(DialogPane.class::cast)
                            .filter(dialog -> dialog.getHeaderText().contains("endgültig löschen"))
                            .findFirst().ifPresent(dialog -> {
                                confirmations.incrementAndGet();
                                ((Button) dialog.lookupButton(ButtonType.CANCEL)).fire();
                            });
                    if (confirmations.get() == 0) {
                        Window.getWindows().stream().filter(window -> window != stage).toList().forEach(Window::hide);
                    }
                });
                delete.fire();
                assertEquals(1, confirmations.get());
                assertTrue(Files.exists(archiveRoot.resolve(item.storagePath())));
                ((MenuBar) stage.getScene().lookup(".menu-bar")).getMenus().getFirst().getItems().stream()
                        .filter(menu -> "Archiv schließen".equals(menu.getText())).findFirst().orElseThrow().fire();
            });
            await(() -> commandButton.get().getOnAction() == null
                    && stage.getScene().lookup("#archive-trash") == null);
        } finally {
            fx(() -> {
                browser.stop();
                stageRef.get().hide();
            });
        }
    }

    /**
     * Waits for the observed fixture condition within the test timeout.
     *
     * @param condition predicate that must hold for the operation
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void await(java.util.function.BooleanSupplier condition) throws Exception {
        var matched = new AtomicBoolean();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            fx(() -> matched.set(condition.getAsBoolean()));
            if (matched.get()) return;
            Thread.sleep(15);
        }
        fail("Papierkorb hat den erwarteten Zustand nicht erreicht.");
    }

    /**
     * Verifies that search can include deleted files with their original location and mutation actions disabled.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void searchCanIncludeDeletedFilesWithTheirOriginalLocationAndMutationActionsDisabled() throws Exception {
        Files.createDirectory(root.resolve("Ordner"));
        Files.writeString(root.resolve("Ordner/A.md"), "PapierkorbSuchtext");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); var snapshot = archive.deletePaths(List.of("Ordner"));
            var ref = new AtomicReference<FolderContents>();
            var grid = new AtomicReference<de.neitzel.fx.view.DataGrid<String, FolderContents.Row>>();
            var found = new CountDownLatch(1); var removed = new CountDownLatch(1);
            fx(() -> {
                var view = new FolderContents(entry -> {}, (owner, folder) -> {}, () -> {}, () -> {});
                ref.set(view);
                @SuppressWarnings("unchecked") var table = (de.neitzel.fx.view.DataGrid<String, FolderContents.Row>) view.lookup(".data-grid");
                grid.set(table);
                table.stateProperty().addListener((property, old, state) -> {
                    if (state.phase() == de.neitzel.grid.GridCoordinator.Phase.READY && state.result() != null) {
                        if (state.result().rows().size() == 1 && state.result().rows().getFirst().model().snippet().contains("PapierkorbSuchtext")) found.countDown();
                        if (found.getCount() == 0 && state.result().rows().isEmpty()) removed.countDown();
                    }
                });
                view.update(archive, snapshot, Set.of()); view.showFind();
                new Scene(view, 1100, 500); view.applyCss(); view.layout();
                var include = view.lookupAll(".check-box").stream().map(CheckBox.class::cast)
                        .filter(box -> box.getText().equals("Gelöschte Dateien einbeziehen")).findFirst().orElseThrow();
                include.setSelected(true);
                var input = view.lookupAll(".text-field").stream().map(TextField.class::cast)
                        .filter(field -> "Volltext oder Dateiname".equals(field.getPromptText())).findFirst().orElseThrow();
                input.setText("PapierkorbSuchtext"); input.fireEvent(new javafx.event.ActionEvent());
            });
            try {
                assertTrue(found.await(5, TimeUnit.SECONDS));
                fx(() -> {
                    var row = grid.get().stateProperty().get().result().rows().getFirst().model();
                    assertEquals("Ordner/A.md", row.path());
                    assertTrue(row.status().contains("Gelöscht"));
                    var menu = ref.get().contextMenu(row);
                    assertTrue(menu.getItems().get(4).isDisable()); assertTrue(menu.getItems().get(5).isDisable());
                    ref.get().lookupAll(".check-box").stream().map(CheckBox.class::cast)
                            .filter(box -> box.getText().equals("Gelöschte Dateien einbeziehen")).findFirst().orElseThrow().setSelected(false);
                });
                assertTrue(removed.await(5, TimeUnit.SECONDS));
            } finally { fx(() -> ref.get().close()); }
        }
    }
}
