package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.control.AutoCompleteTextField;
import de.neitzel.fx.control.TagChip;
import de.neitzel.fx.view.DataGrid;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuBar;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises archive priority behavior using isolated fixtures. */
class ArchivePriorityTest {

    /** Creates the ArchivePriorityTest fixture. */
    ArchivePriorityTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path temporary;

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
     * Verifies that root folder and requested children can open documents before the scan continues.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void rootFolderAndRequestedChildrenCanOpenDocumentsBeforeTheScanContinues() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        Files.createDirectories(root.resolve("Aufklappen/Kind"));
        Files.createDirectories(root.resolve("Öffnen/Tief"));
        Files.writeString(root.resolve("Start.md"), "# Start");
        Files.writeString(root.resolve("Öffnen/Brief.eml"), "Subject: Priorität\r\n\r\nNachricht");
        var browser = new ArchiveBrowser[1];
        var stage = new Stage[1];
        var priority = new ScanPriority();
        priority.beginRead();
        fx(() -> {
            browser[0] = new ArchiveBrowser();
            set(browser[0], "settings", new UserSettings(temporary.resolve("settings.json")));
            set(browser[0], "scanPriority", priority);
            ParametersImpl.registerParameters(browser[0], new ParametersImpl(List.of(root.toString())));
            stage[0] = new Stage();
            browser[0].start(stage[0]);
        });
        boolean paused = true;
        try {
            await(() -> tree(stage[0]).getRoot() != null && visible(stage[0], "Start.md"));
            fx(() -> {
                assertNull(grid(stage[0]).lookup(".entry-tags"), "Provisional rows must not edit tags");
                var branch = child(tree(stage[0]).getRoot(), "Aufklappen");
                assertFalse(branch.isLeaf());
                assertNull(branch.getChildren().getFirst().getValue());
                assertFalse(((ChoiceBox<?>) stage[0].getScene().lookup("#folder-view")).isDisabled());
                var commands = browser[0].windowCommands();
                for (String id : List.of("open", "openReadOnly", "preferences", "overview", "closeArchive", "find", "importFile"))
                    assertTrue(commands.get(id).getCanExecute().get(), id);
                for (String id : List.of("refresh", "rebuild", "tags", "move", "rules", "manageMail"))
                    assertFalse(commands.get(id).getCanExecute().get(), id);
                commands.get("overview").execute();
                branch.setExpanded(true);
            });
            await(() -> child(tree(stage[0]).getRoot(), "Aufklappen").getChildren().stream()
                    .anyMatch(node -> node.getValue() != null && node.getValue().name().equals("Kind")));
            fx(() -> {
                var cell = tree(stage[0]).lookupAll(".tree-cell").stream()
                        .filter(TreeCell.class::isInstance).map(TreeCell.class::cast)
                        .filter(node -> node.getItem() instanceof LocalArchive.Folder folder
                                && folder.name().equals("Öffnen"))
                        .findFirst().orElseThrow();
                cell.fireEvent(new MouseEvent(MouseEvent.MOUSE_CLICKED, 5, 5, 5, 5,
                        MouseButton.PRIMARY, 2, false, false, false, false, false,
                        false, false, false, false, true, null));
            });
            await(() -> visible(stage[0], "Brief.eml"));
            fx(() -> openRow(stage[0], "Brief.eml"));
            await(() -> stage[0].getScene().lookup("#document-details") != null);
            assertFalse(Files.exists(root.resolve(LocalArchive.DATABASE_NAME)));
            priority.endRead();
            paused = false;
            await(() -> ((MenuBar) stage[0].getScene().lookup(".menu-bar")).getMenus().getFirst().getItems().stream()
                    .anyMatch(item -> item.getText().equals("Neu einlesen") && !item.isDisable()));
            assertTrue(Files.exists(root.resolve(LocalArchive.DATABASE_NAME)));
            fx(() -> {
                assertTrue(stage[0].isShowing());
                var details = (DocumentDetails) stage[0].getScene().lookup("#document-details");
                assertNotNull(details);
                assertFalse(details.entry().provisional());
                assertNotNull(details.entry().digest());
            });
        } finally {
            if (paused) priority.endRead();
            fx(() -> {
                browser[0].stop();
                stage[0].hide();
            });
        }
    }

    /** A replaced file at the same path cannot inherit the preview tab or its scale.
     * @throws Exception on fixture failure
     */
    @Test void changedPreviewCannotAttachToTheReplacement() throws Exception {
        var root = Files.createDirectory(temporary.resolve("replacement"));
        var file = Files.writeString(root.resolve("sample.txt"), "Old");
        var gate = new ScanPriority();
        gate.beginRead();
        var window = new Stage[1];
        var app = new ArchiveBrowser[1];
        var preview = new DocumentDetails[1];
        fx(() -> {
            app[0] = new ArchiveBrowser();
            set(app[0], "settings", new UserSettings(temporary.resolve("config.json")));
            set(app[0], "scanPriority", gate);
            ParametersImpl.registerParameters(app[0], new ParametersImpl(List.of(root.toString())));
            window[0] = new Stage();
            app[0].start(window[0]);
        });
        try {
            await(() -> visible(window[0], "sample.txt"));
            fx(() -> openRow(window[0], "sample.txt"));
            await(() -> window[0].getScene().lookup("#document-details") != null);
            fx(() -> {
                var scene = window[0].getScene();
                preview[0] = (DocumentDetails) scene.lookup("#document-details");
                assertTrue(preview[0].entry().provisional());
                assertNotNull(preview[0].entry().digest());
                ((Button) scene.lookup("#zoom-in")).fire();
            });
            var time = Files.getLastModifiedTime(file);
            Files.writeString(file, "New");
            Files.setLastModifiedTime(file, time);
            gate.endRead();
            await(() -> app[0].windowCommands().get("refresh").getCanExecute().get());
            fx(() -> {
                assertTrue(preview[0].entry().provisional());
                assertNotEquals(preview[0].entry().digest(), catalogOf(app[0]).get().entries().getFirst().digest());
                app[0].windowCommands().get("overview").execute();
            });
            await(() -> visible(window[0], "sample.txt"));
            fx(() -> openRow(window[0], "sample.txt"));
            await(() -> window[0].getScene().lookup("#document-details") instanceof DocumentDetails current
                    && !current.entry().provisional());
            fx(() -> assertEquals("100 %", ((Button) window[0].getScene().lookup("#zoom-reset")).getText()));
        } finally {
            fx(() -> { app[0].stop(); window[0].hide(); });
        }
    }

    /** Ensures a paused scan cannot retain or update a reopened session.
     * @throws Exception on fixture failure
     */
    @Test void closeWhilePausedAndReopenFromRecent() throws Exception {
        var root = Files.createDirectory(temporary.resolve("paused"));
        Files.writeString(root.resolve("sample.txt"), "Hallo");
        var settings = new UserSettings(temporary.resolve("history.json"));
        var gate = new ScanPriority();
        gate.beginRead();
        var window = new Stage[1];
        var app = new ArchiveBrowser[1];
        fx(() -> {
            app[0] = new ArchiveBrowser();
            set(app[0], "settings", settings);
            set(app[0], "scanPriority", gate);
            ParametersImpl.registerParameters(app[0], new ParametersImpl(List.of(root.toString())));
            window[0] = new Stage();
            app[0].start(window[0]);
        });
        try {
            await(() -> visible(window[0], "sample.txt") && !settings.recent().isEmpty());
            fx(() -> app[0].windowCommands().get("closeArchive").execute());
            await(() -> window[0].getTitle().equals("Archiver") && tree(window[0]).getRoot() == null);
            assertFalse(Files.exists(root.resolve(LocalArchive.DATABASE_NAME)));
            fx(() -> {
                var history = new javafx.scene.control.Menu();
                app[0].populateRecent(history);
                history.getItems().getFirst().fire();
            });
            await(() -> visible(window[0], "sample.txt") && app[0].windowCommands().get("refresh").getCanExecute().get());
            fx(() -> assertFalse(catalogOf(app[0]).get().entries().getFirst().provisional()));
        } finally {
            gate.endRead();
            fx(() -> { app[0].stop(); window[0].hide(); });
        }
    }

    /** Preserves a startup draft through a failed scan and only places it after explicit confirmation.
     * @throws Exception on fixture failure
     */
    @Test void singleFileDraftSurvivesRetry() throws Exception {
        var root = Files.createDirectory(temporary.resolve("retry"));
        var damaged = Files.writeString(root.resolve(LocalArchive.DATABASE_NAME), "invalid");
        var incoming = Files.writeString(temporary.resolve("input.html"), "<p>Example</p>");
        var window = new Stage[1];
        var app = new ArchiveBrowser[1];
        var draft = new javafx.scene.control.DialogPane[1];
        fx(() -> {
            app[0] = new ArchiveBrowser();
            set(app[0], "settings", new UserSettings(temporary.resolve("recent.json")));
            ParametersImpl.registerParameters(app[0], new ParametersImpl(List.of("--singlefile", incoming.toString(), root.toString())));
            window[0] = new Stage();
            app[0].start(window[0]);
        });
        try {
            await(() -> {
                draft[0] = Window.getWindows().stream().map(w -> w.getScene().getRoot())
                        .filter(javafx.scene.control.DialogPane.class::isInstance)
                        .map(javafx.scene.control.DialogPane.class::cast)
                        .filter(pane -> pane.lookup("#name") != null).findFirst().orElse(null);
                return draft[0] != null && app[0].statusProperty().get().contains("fehlgeschlagen");
            });
            fx(() -> {
                var pane = draft[0];
                assertTrue(pane.lookupButton(pane.getButtonTypes().getFirst()).isDisabled());
                ((javafx.scene.control.TextField) pane.lookup("#name")).setText("chosen.html");
                ((javafx.scene.control.TextField) pane.lookup("#tags")).setText("Beleg");
            });
            Files.delete(damaged);
            fx(() -> app[0].windowCommands().get("refresh").execute());
            await(() -> !draft[0].lookupButton(draft[0].getButtonTypes().getFirst()).isDisabled());
            assertFalse(Files.exists(root.resolve("chosen.html")));
            fx(() -> ((Button) draft[0].lookupButton(draft[0].getButtonTypes().getFirst())).fire());
            await(() -> visible(window[0], "chosen.html"));
            try (var source = new LocalArchive(root, true)) {
                assertEquals(List.of("Beleg"), source.cachedSnapshot().orElseThrow().entries().getFirst().tags());
            }
        } finally {
            fx(() -> { app[0].stop(); window[0].hide(); });
        }
    }

    /**
     * Checks that an empty tags cell edits its own file through several grid refreshes.
     *
     * @throws Exception if archive setup, FX event handling or verification fails
     */
    @Test
    void editsTagsFromTheGridWithoutOpeningTheDocument() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Tags"));
        Files.writeString(root.resolve("A.md"), "A");
        Files.writeString(root.resolve("B.md"), "B");
        try (var archive = new LocalArchive(root, false)) {
            var other = archive.refresh().entries().stream().filter(e -> e.name().equals("B.md")).findFirst().orElseThrow();
            archive.setTags(other, List.of("Beleg"));
        }
        var browser = new ArchiveBrowser[1];
        var stage = new Stage[1];
        fx(() -> {
            browser[0] = new ArchiveBrowser();
            var settings = new UserSettings(temporary.resolve("settings.json"));
            set(browser[0], "settings", settings);
            set(browser[0], "folderViewSettings", new FolderViewSettings(settings));
            ParametersImpl.registerParameters(browser[0], new ParametersImpl(List.of(root.toString())));
            stage[0] = new Stage();
            browser[0].start(stage[0]);
        });
        try {
            // Cached rows can appear before the scan has verified their identities.
            await(() -> !menuItem(stage[0], "Neu einlesen").isDisable()
                    && grid(stage[0]).stateProperty().get().phase() == de.neitzel.grid.GridCoordinator.Phase.READY
                    && grid(stage[0]).lookupAll(".entry-tags").size() == 2 && tagCellShows(stage[0], "Beleg"));
            var input = new AutoCompleteTextField[1];
            fx(() -> {
                var grid = grid(stage[0]);
                grid.applyCss();
                grid.layout();
                var cell = grid.lookupAll(".entry-tags").stream().map(Label.class::cast)
                        .filter(label -> label.getText().isEmpty()).findFirst().orElseThrow();
                assertTrue(cell.getWidth() > 0 && cell.getHeight() > 0);
                cell.fireEvent(new MouseEvent(MouseEvent.MOUSE_CLICKED, 5, 5, 5, 5,
                        MouseButton.PRIMARY, 1, false, false, false, false, false,
                        false, false, false, false, true, null));
                input[0] = Window.getWindows().stream().map(window -> window.getScene().lookup("#entry-tag-editor"))
                        .filter(java.util.Objects::nonNull).map(editor -> (AutoCompleteTextField) editor.lookup("#tag-input"))
                        .findFirst().orElseThrow();
                assertSame(input[0], input[0].getScene().getFocusOwner());
                assertEquals(List.of("Beleg"), input[0].getSuggestionsSource());
                input[0].setText("Neu");
                input[0].fireEvent(new ActionEvent());
            });
            await(() -> input[0].getText().isEmpty() && tagCellShows(stage[0], "Neu"));
            fx(() -> {
                assertTrue(input[0].getScene().getWindow().isShowing());
                assertEquals(List.of("Beleg"), input[0].getSuggestionsSource());
                input[0].setText("Be");
                for (var key : List.of(KeyCode.DOWN, KeyCode.ENTER)) {
                    input[0].fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, false, false, false, false));
                }
            });
            await(() -> input[0].getSuggestionsSource().isEmpty() && input[0].getScene().getRoot().lookupAll(".tag-chip").size() == 2);
            fx(() -> {
                var chip = input[0].getScene().getRoot().lookupAll(".tag-chip").stream().map(TagChip.class::cast)
                        .filter(tag -> tag.getText().equals("Beleg")).findFirst().orElseThrow();
                input[0].setText("Entwurf");
                var remove = (Button) chip.lookup(".tag-chip-remove");
                remove.requestFocus();
                remove.fire();
            });
            await(() -> !browser[0].busyProperty().get() && tagCellShows(stage[0], "Neu")
                    && input[0].getSuggestionsSource().contains("Beleg") && input[0].isFocused());
            fx(() -> {
                assertEquals("Entwurf", input[0].getText());
                assertNull(stage[0].getScene().lookup("#document-details"));
                var popup = input[0].getScene().getWindow();
                stage[0].fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
                assertFalse(popup.isShowing());
            });
        } finally {
            fx(() -> {
                browser[0].stop();
                stage[0].hide();
            });
        }
        try (var archive = new LocalArchive(root, true)) {
            var saved = archive.cachedSnapshot().orElseThrow().entries();
            assertEquals(2, saved.size());
            for (var entry : saved) {
                assertEquals(entry.name().equals("A.md") ? List.of("Neu") : List.of("Beleg"), entry.tags());
            }
        }
    }

    /**
     * Checks the live grid after a tag save has replaced its rows.
     *
     * @param stage archive window under test
     * @param text expected tag text
     * @return whether a rendered tags cell contains the requested text
     */
    private static boolean tagCellShows(Stage stage, String text) {
        return grid(stage).lookupAll(".entry-tags").stream().anyMatch(cell -> text.equals(((Label) cell).getText()));
    }

    /**
     * Verifies that move menu reacts to snapshot and search uses the window context.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void moveMenuReactsToSnapshotAndSearchUsesTheWindowContext() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Zustand"));
        Files.writeString(root.resolve("Start.md"), "# Start");
        var browser = new ArchiveBrowser[1];
        var stage = new Stage[1];
        fx(() -> {
            browser[0] = new ArchiveBrowser();
            set(browser[0], "settings", new UserSettings(temporary.resolve("settings.json")));
            ParametersImpl.registerParameters(browser[0], new ParametersImpl(List.of(root.toString())));
            stage[0] = new Stage();
            browser[0].start(stage[0]);
        });
        try {
            await(() -> {
                // Import drafts are available during indexing, while moves require a completed scan.
                if (menuItem(stage[0], "Neu einlesen").isDisable()) return false;
                var state = grid(stage[0]).stateProperty().get();
                return state.phase() == de.neitzel.grid.GridCoordinator.Phase.READY
                        && state.result().rows().stream().map(row -> row.model().entry())
                                .anyMatch(entry -> entry != null && entry.name().equals("Start.md") && !entry.provisional());
            });
            fx(() -> {
                assertFalse(menuItem(stage[0], "Datei importieren …").isDisable());
                grid(stage[0]).select(grid(stage[0]).stateProperty().get().result().rows().getFirst().key());
                var move = menuItem(stage[0], "Verschieben oder umbenennen …");
                assertFalse(move.isDisable());
                var catalog = catalogOf(browser[0]);
                var current = catalog.get();
                catalog.set(new LocalArchive.Snapshot(current.folders(), current.entries(), current.newViolations(),
                        current.pending(), java.util.Set.of("Start.md")));
                assertTrue(move.isDisable());
                catalog.set(current);
                assertFalse(move.isDisable());

                var find = menuItem(stage[0], "Suchen …");
                assertEquals(javafx.scene.input.KeyCombination.valueOf("Shortcut+F"), find.getAccelerator());
                find.fire();
                assertTrue(stage[0].getScene().getRoot().lookupAll(".text-field").stream()
                        .anyMatch(node -> "Volltextsuche".equals(node.getAccessibleText()) && node.isVisible()));
            });
        } finally {
            fx(() -> {
                browser[0].stop();
                stage[0].hide();
            });
        }
    }

    /**
     * Retrieves the catalog owned by the archive window under test.
     *
     * @param browser archive window driving the interaction
     * @return the catalog owned by the archive window under test
     */
    @SuppressWarnings("unchecked")
    private static javafx.beans.property.ObjectProperty<LocalArchive.Snapshot> catalogOf(ArchiveBrowser browser) {
        try {
            var field = ArchiveBrowser.class.getDeclaredField("catalogSnapshot");
            field.setAccessible(true);
            return (javafx.beans.property.ObjectProperty<LocalArchive.Snapshot>) field.get(browser);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    /**
     * Finds the requested archive menu item in the test window.
     *
     * @param stage JavaFX window containing the controls
     * @param label human-readable label presented in the interface
     * @return the requested archive menu item in the test window
     */
    private static javafx.scene.control.MenuItem menuItem(Stage stage, String label) {
        return ((MenuBar) stage.getScene().lookup(".menu-bar")).getMenus().stream()
                .flatMap(menu -> menu.getItems().stream()).filter(item -> label.equals(item.getText()))
                .findFirst().orElseThrow();
    }

    /**
     * Checks whether the requested result is visible on the active grid page.
     *
     * @param stage JavaFX window containing the controls
     * @param path location of the file or archive entry
     * @return true when the requested result is visible on the active grid page
     */
    private static boolean visible(Stage stage, String path) {
        var state = grid(stage).stateProperty().get();
        return state != null && state.result() != null
                && state.result().rows().stream().anyMatch(row -> row.model().path().equals(path));
    }

    /**
     * Invokes the row-opening action for the matching grid entry.
     *
     * @param stage JavaFX window containing the controls
     * @param path location of the file or archive entry
     */
    private static void openRow(Stage stage, String path) {
        var grid = grid(stage);
        var row = grid.stateProperty().get().result().rows().stream().map(item -> item.model())
                .filter(item -> item.path().equals(path)).findFirst().orElseThrow();
        FolderContentsSelectionTest.ownerOf(grid).contextMenu(row).getItems().getFirst().fire();
    }

    /**
     * Locates the live folder grid inside the archive window.
     *
     * @param stage JavaFX window containing the controls
     * @return the live folder grid inside the archive window
     */
    @SuppressWarnings("unchecked")
    private static DataGrid<String, FolderContents.Row> grid(Stage stage) {
        return (DataGrid<String, FolderContents.Row>) stage.getScene().lookup(".data-grid");
    }

    /**
     * Locates the folder tree inside the archive window.
     *
     * @param stage JavaFX window containing the controls
     * @return the folder tree inside the archive window
     */
    @SuppressWarnings("unchecked")
    private static TreeView<LocalArchive.Folder> tree(Stage stage) {
        return (TreeView<LocalArchive.Folder>) stage.getScene().lookup(".tree-view");
    }

    /**
     * Resolves the named child of the fixture tree item.
     *
     * @param parent tree item whose immediate children are searched
     * @param name name used to register, select or present the item
     * @return the named child of the fixture tree item
     */
    private static TreeItem<LocalArchive.Folder> child(TreeItem<LocalArchive.Folder> parent, String name) {
        return parent.getChildren().stream().filter(item -> item.getValue() != null && item.getValue().name().equals(name))
                .findFirst().orElseThrow();
    }

    /**
     * Installs a controlled dependency in the archive window fixture.
     *
     * @param browser archive window driving the interaction
     * @param name name used to register, select or present the item
     * @param value value to apply or decode
     */
    private static void set(ArchiveBrowser browser, String name, Object value) {
        try {
            var field = ArchiveBrowser.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(browser, value);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    /**
     * Waits for the observed fixture condition within the test timeout.
     *
     * @param condition predicate that must hold for the operation
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void await(BooleanSupplier condition) throws Exception {
        var matched = new AtomicBoolean();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            fx(() -> matched.set(condition.getAsBoolean()));
            if (matched.get()) return;
            Thread.sleep(15);
        }
        fail("Die Archivansicht hat den erwarteten Zustand nicht erreicht.");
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
