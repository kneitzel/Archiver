package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.fx.view.DataGrid;
import javafx.application.Platform;
import javafx.scene.control.*;
import javafx.stage.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Exercises archive browser refresh behavior using isolated fixtures. */
class ArchiveBrowserRefreshTest {

    /** Creates the ArchiveBrowserRefreshTest fixture. */
    ArchiveBrowserRefreshTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path directory;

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
     * Verifies that context menu deletion refreshes the main window without navigating.
     *
     * @param mode selected synchronization or presentation mode
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @ParameterizedTest @ValueSource(strings = {"root", "subfolder", "cached-subfolder", "read-first"})
    void contextMenuDeletionRefreshesTheMainWindowWithoutNavigating(String mode) throws Exception {
        boolean readFirst = mode.equals("read-first");
        var root = Files.createDirectory(directory.resolve("Archive"));
        boolean subfolder = mode.contains("subfolder");
        var mailFolder = subfolder ? Files.createDirectory(root.resolve("Mail")) : root;
        var mailFile = mailFolder.resolve("Mail.eml");
        Files.writeString(mailFile, "Subject: Refresh\r\n\r\nNachricht");
        if (subfolder) Files.writeString(mailFolder.resolve("Other.eml"), "Subject: Other\r\n\r\nNachricht");
        if (mode.startsWith("cached")) try (var archive = new de.neitzel.archiver.core.LocalArchive(root, false)) {
            archive.refresh();
        }
        var browser = new AtomicReference<ArchiveBrowser>();
        var window = new AtomicReference<Stage>();
        var tableRef = new AtomicReference<DataGrid<String, FolderContents.Row>>();
        var loaded = new CountDownLatch(1);
        var deleted = new CountDownLatch(1);
        fx(() -> {
            var app = new ArchiveBrowser();
            try {
                var settings = ArchiveBrowser.class.getDeclaredField("settings");
                settings.setAccessible(true);
                settings.set(app, new UserSettings(directory.resolve("settings.json")));
            } catch (ReflectiveOperationException failure) { throw new RuntimeException(failure); }
            ParametersImpl.registerParameters(app, new ParametersImpl(new String[]{root.toString()}));
            var stage = new Stage();
            browser.set(app);
            window.set(stage);
            app.start(stage);
            @SuppressWarnings("unchecked")
            var table = (DataGrid<String, FolderContents.Row>) stage.getScene().lookup(".data-grid");
            tableRef.set(table);
            table.stateProperty().addListener((property, old, state) -> {
                if (state.phase() == de.neitzel.grid.GridCoordinator.Phase.READY && state.result() != null) {
                    if (state.result().rows().size() == 1) loaded.countDown();
                    if (loaded.getCount() == 0 && !Files.exists(mailFile)
                            && state.result().total().orElse(-1) == (subfolder ? 1 : 0)
                            && state.result().rows().stream().noneMatch(row -> row.model().path().equals("Mail.eml"))) deleted.countDown();
                }
            });
        });
        try {
            assertTrue(loaded.await(10, TimeUnit.SECONDS));
            var ready = new AtomicBoolean();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!ready.get() && System.nanoTime() < deadline) {
                fx(() -> {
                    var menu = (MenuBar) window.get().getScene().lookup(".menu-bar");
                    var state = tableRef.get().stateProperty().get();
                    boolean committed = state.phase() == de.neitzel.grid.GridCoordinator.Phase.READY
                            && state.result() != null && !state.result().rows().isEmpty()
                            && state.result().rows().stream().noneMatch(row ->
                                    row.model().entry() != null && row.model().entry().provisional());
                    ready.set(committed && menu.getMenus().stream().flatMap(m -> m.getItems().stream())
                            .filter(item -> item.getText().equals("Neu einlesen")).findFirst().map(item -> !item.isDisable()).orElse(false));
                });
                if (!ready.get()) Thread.sleep(10);
            }
            assertTrue(ready.get());
            if (subfolder) {
                fx(() -> {
                    var table = tableRef.get();
                    FolderContentsSelectionTest.ownerOf(table).contextMenu(table.stateProperty().get().result().rows().getFirst().model())
                            .getItems().getFirst().fire();
                });
                var opened = new AtomicBoolean();
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!opened.get() && System.nanoTime() < deadline) {
                    fx(() -> opened.set(tableRef.get().stateProperty().get().result().rows().size() == 2));
                    if (!opened.get()) Thread.sleep(10);
                }
                assertTrue(opened.get());
            }
            if (readFirst) {
                fx(() -> {
                    var table = tableRef.get();
                    var contents = FolderContentsSelectionTest.ownerOf(table);
                    contents.contextMenu(table.stateProperty().get().result().rows().getFirst().model())
                            .getItems().getFirst().fire();
                });
                var shown = new AtomicBoolean();
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!shown.get() && System.nanoTime() < until) {
                    fx(() -> shown.set(window.get().getScene().lookup("#document-details") != null));
                    if (!shown.get()) Thread.sleep(10);
                }
                assertTrue(shown.get(), "Mail tab must open before returning to the folder");
                fx(() -> {
                    var menu = (MenuBar) window.get().getScene().lookup(".menu-bar");
                    menu.getMenus().stream().flatMap(m -> m.getItems().stream())
                            .filter(item -> item.getText().equals("Archivübersicht anzeigen"))
                            .findFirst().orElseThrow().fire();
                });
            }
            fx(() -> {
                var table = tableRef.get();
                var row = table.stateProperty().get().result().rows().stream().map(r -> r.model())
                        .filter(r -> r.entry() != null && r.entry().name().equals("Mail.eml")).findFirst().orElseThrow();
                var contents = FolderContentsSelectionTest.ownerOf(table);
                window.get().getScene().getRoot().applyCss();
                window.get().getScene().getRoot().layout();
                var rowRoot = table.lookupAll(".result-row").stream().filter(node -> node.lookupAll(".label").stream()
                        .anyMatch(label -> ((Label) label).getText().equals("Mail.eml"))).findFirst().orElseThrow();
                var bounds = rowRoot.localToScreen(rowRoot.getBoundsInLocal());
                rowRoot.fireEvent(new javafx.scene.input.ContextMenuEvent(
                        javafx.scene.input.ContextMenuEvent.CONTEXT_MENU_REQUESTED, 5, 5,
                        bounds.getMinX() + 5, bounds.getMinY() + 5, false, null));
                var menu = Window.getWindows().stream().filter(ContextMenu.class::isInstance)
                        .map(ContextMenu.class::cast).filter(ContextMenu::isShowing).findFirst().orElseThrow();
                menu.getScene().getRoot().applyCss();
                menu.getScene().getRoot().layout();
                Platform.runLater(() -> Window.getWindows().stream().filter(Window::isShowing)
                        .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                        .map(DialogPane.class::cast).findFirst().ifPresent(dialog ->
                                ((Button) dialog.lookupButton(ButtonType.OK)).fire()));
                var item = menu.getScene().getRoot().lookupAll(".menu-item").stream()
                        .filter(node -> node.lookupAll(".label").stream()
                                .anyMatch(label -> ((Label) label).getText().equals("Löschen …")))
                        .findFirst().orElseThrow();
                item.fireEvent(new javafx.scene.input.MouseEvent(javafx.scene.input.MouseEvent.MOUSE_RELEASED,
                        5, 5, 5, 5, javafx.scene.input.MouseButton.PRIMARY, 1,
                        false, false, false, false, false, false, false, false, false, true, null));
            });
            assertTrue(deleted.await(5, TimeUnit.SECONDS), "The real delete action must refresh the displayed page");
            assertFalse(Files.exists(mailFile));
            fx(() -> assertTrue(tableRef.get().lookupAll(".result-row .label").stream()
                    .map(Label.class::cast).noneMatch(label -> label.getText().equals("Mail.eml"))));
            if (mode.equals("root")) {
                fx(() -> {
                    var trash = (Button) window.get().getScene().lookup("#trash-button");
                    assertEquals("1", trash.getText());
                    trash.fire(); trash.fire(); // Reopening focuses the existing tab.
                    assertNotNull(window.get().getScene().lookup("#archive-trash"));
                    var pane = (TrashPane) window.get().getScene().lookup("#archive-trash");
                    @SuppressWarnings("unchecked") var entries = (TableView<de.neitzel.archiver.core.LocalArchive.TrashItem>) pane.lookup("#trash-items");
                    var restore = pane.itemContextMenu(entries.getItems().getFirst()).getItems().get(1);
                    assertFalse(restore.isDisable());
                    Platform.runLater(() -> Window.getWindows().stream().filter(Window::isShowing)
                            .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                            .map(DialogPane.class::cast).findFirst().ifPresent(dialog ->
                                    ((Button) dialog.lookupButton(ButtonType.OK)).fire()));
                    restore.fire();
                });
                var restored = new AtomicBoolean();
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!restored.get() && System.nanoTime() < deadline) {
                    fx(() -> restored.set(Files.exists(mailFile)
                            && ((TableView<?>) window.get().getScene().lookup("#trash-items")).getItems().isEmpty()
                            && tableRef.get().stateProperty().get().result().rows().size() == 1));
                    if (!restored.get()) Thread.sleep(10);
                }
                assertTrue(restored.get(), "Restore must update both the trash page and folder list");
            }
        } finally {
            fx(() -> {
                browser.get().stop();
                window.get().hide();
            });
        }
    }
}
