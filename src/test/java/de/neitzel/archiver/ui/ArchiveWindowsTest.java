package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.fx.view.DataGrid;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TreeView;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises archive windows behavior using isolated fixtures. */
class ArchiveWindowsTest {

    /** Creates the ArchiveWindowsTest fixture. */
    ArchiveWindowsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path directory;

    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll
    static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        fx(() -> Platform.setImplicitExit(false));
    }

    /**
     * Checks the Help menu before an archive is opened and verifies the packaged notices.
     *
     * @throws Exception if build metadata, license files or window setup are unavailable
     */
    @Test void aboutShowsBuildAndLicenseInformationWithoutAnArchive() throws Exception {
        var credits = ProjectCredits.load();
        assertFalse(credits.version().isBlank());
        assertTrue(credits.entries().stream().allMatch(entry -> !entry.version().isBlank()
                && !entry.project().license().isBlank() && entry.project().url().startsWith("https://")));
        assertTrue(credits.entries().stream().anyMatch(entry -> entry.module().equals("fontbox")
                && entry.project().license().equals("Apache-2.0") && !entry.development()));
        assertTrue(credits.entries().stream().anyMatch(entry -> entry.module().equals("lombok") && entry.development()));
        var license = Files.readString(Path.of("LICENSE")).replace("\r\n", "\n");
        var settings = new UserSettings(directory.resolve("settings.json"));
        var browser = new ArchiveBrowser(settings);
        ParametersImpl.registerParameters(browser, new ParametersImpl(List.of()));
        fx(() -> {
            var stage = new Stage();
            try {
                browser.start(stage);
                var menu = (MenuBar) stage.getScene().lookup(".menu-bar");
                var help = menu.getMenus().stream().filter(m -> m.getText().equals("Hilfe")).findFirst().orElseThrow();
                var about = help.getItems().getFirst();
                assertEquals("Über Archiver …", about.getText());
                assertFalse(about.isDisable());
                about.fire();
                var dialog = Window.getWindows().stream().filter(Stage.class::isInstance).map(Stage.class::cast)
                        .filter(w -> w.getOwner() == stage && w.getTitle().equals("Über Archiver")).findFirst().orElseThrow();
                var scene = dialog.getScene();
                assertTrue(scene.getRoot().lookupAll(".label").stream().filter(Label.class::isInstance)
                        .map(Label.class::cast).anyMatch(label -> label.getText().contains(credits.version())));
                assertTrue(scene.getRoot().lookupAll(".hyperlink").stream().map(Hyperlink.class::cast)
                        .anyMatch(link -> link.getTooltip().getText().equals("https://github.com/kneitzel/Archiver")));
                var tabs = (TabPane) scene.lookup(".tab-pane");
                assertEquals(List.of("MIT-Lizenz von Archiver", "Verwendete Projekte", "Entwicklung und Tests"),
                        tabs.getTabs().stream().map(Tab::getText).toList());
                assertEquals(0, tabs.getSelectionModel().getSelectedIndex());
                assertEquals(license, ((TextArea) tabs.getTabs().getFirst().getContent()).getText());
                var projects = (ScrollPane) tabs.getTabs().get(1).getContent();
                var groups = ((VBox) projects.getContent()).getChildren().stream()
                        .filter(VBox.class::isInstance).map(VBox.class::cast)
                        .filter(group -> ((Hyperlink) group.getChildren().getFirst()).getText().equals("SLF4J")).toList();
                assertEquals(1, groups.size());
                var modules = credits.projects(false).get("SLF4J");
                assertEquals(List.of("slf4j-api", "slf4j-simple"), modules.stream().map(ProjectCredits.Entry::module).toList());
                assertEquals(List.of("slf4j-api " + modules.getFirst().version() + " MIT",
                                "slf4j-simple " + modules.getLast().version() + " MIT"),
                        groups.getFirst().getChildren().stream().filter(Label.class::isInstance)
                                .map(Label.class::cast).map(Label::getText).toList());
                dialog.close();
            } finally {
                browser.stop();
                stage.hide();
            }
        });
    }

    /**
     * Verifies that the archive windows opens from history in the empty window then uses another window until the last archive closes.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void opensFromHistoryInTheEmptyWindowThenUsesAnotherWindowUntilTheLastArchiveCloses() throws Exception {
        var first = Files.createDirectory(directory.resolve("Erstes Archiv")).toRealPath();
        var second = Files.createDirectory(directory.resolve("Zweites Archiv")).toRealPath();
        Files.writeString(first.resolve("Erster.md"), "Erster Inhalt");
        Files.writeString(second.resolve("Zweiter.md"), "Zweiter Inhalt");
        var settings = new UserSettings(directory.resolve("settings.json"));
        var stages = new Stage[2];
        var browsers = new ArchiveBrowser[1];
        var priority = new ScanPriority();
        priority.beginRead();
        fx(() -> {
            browsers[0] = new ArchiveBrowser(settings);
            try {
                var scan = ArchiveBrowser.class.getDeclaredField("scanPriority");
                scan.setAccessible(true);
                scan.set(browsers[0], priority);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
            ParametersImpl.registerParameters(browsers[0], new ParametersImpl(List.of()));
            stages[0] = new Stage();
            browsers[0].start(stages[0]);
        });
        try {
            fx(() -> assertTrue(item(stages[0], "Archiv schließen").isDisable()));
            settings.rememberArchive(first, false);
            settings.rememberArchive(second, true);
            fx(() -> openRecent(stages[0], first));
            await(() -> isReady(stages[0], "Erstes Archiv")
                    && ((TreeView<?>) stages[0].getScene().lookup(".tree-view")).getRoot() != null);
            fx(() -> openRecent(stages[0], second));
            await(() -> {
                stages[1] = Window.getWindows().stream().filter(Stage.class::isInstance)
                        .map(Stage.class::cast).filter(stage -> stage != stages[0] && isReady(stage, "Zweites Archiv"))
                        .findFirst().orElse(null);
                return stages[1] != null;
            });
            fx(() -> {
                assertTrue(isReady(stages[0], "Erstes Archiv"));
                assertTrue(stages[1].getTitle().contains("Schreibgeschützt"));
                assertTrue(item(stages[0], "Neu einlesen").isDisable());
                assertFalse(item(stages[0], "Zuletzt geöffnet").isDisable());
                item(stages[0], "Archiv schließen").fire();
            });
            await(() -> !stages[0].isShowing() && isReady(stages[1], "Zweites Archiv"));
            await(() -> {
                if (!(stages[1].getScene().lookup(".data-grid") instanceof DataGrid<?, ?> grid)) return false;
                var state = grid.stateProperty().get();
                return state != null && state.result() != null && !state.result().rows().isEmpty();
            });
            fx(() -> {
                var grid = (DataGrid<?, ?>) stages[1].getScene().lookup(".data-grid");
                assertNull(grid.lookup(".entry-tags"), "Read-only rows must not edit tags");
                var row = (FolderContents.Row) grid.stateProperty().get().result().rows().getFirst().model();
                FolderContentsSelectionTest.ownerOf(grid).contextMenu(row).getItems().getFirst().fire();
            });
            await(() -> stages[1].getScene().lookup("#document-details") != null);
            fx(() -> item(stages[1], "Archiv schließen").fire());
            await(() -> stages[1].isShowing() && stages[1].getTitle().equals("Archiver")
                    && item(stages[1], "Archiv schließen").isDisable());
            fx(() -> {
                assertNull(((TreeView<?>) stages[1].getScene().lookup(".tree-view")).getRoot());
                assertNull(stages[1].getScene().lookup("#document-details"));
                openRecent(stages[1], first);
            });
            // The reopened writable archive must finish its SQLite transaction before fixture cleanup.
            await(() -> isReady(stages[1], "Erstes Archiv") && !item(stages[1], "Neu einlesen").isDisable());
        } finally {
            priority.endRead();
            fx(() -> {
                browsers[0].stop();
                Arrays.stream(stages).filter(java.util.Objects::nonNull).forEach(Stage::hide);
            });
        }
    }

    /**
     * Invokes the requested recent-archive menu item in the test window.
     *
     * @param stage JavaFX window containing the controls
     * @param path location of the file or archive entry
     */
    private static void openRecent(Stage stage, Path path) {
        var archive = ((MenuBar) stage.getScene().lookup(".menu-bar")).getMenus().getFirst();
        archive.getOnShowing().handle(new javafx.event.Event(Menu.ON_SHOWING));
        var history = (Menu) item(stage, "Zuletzt geöffnet");
        history.getItems().stream().filter(entry -> entry.getText().startsWith(path.toString()))
                .findFirst().orElseThrow().fire();
    }

    /**
     * Checks that the expected archive is displayed in the open stage.
     *
     * @param stage JavaFX window containing the controls
     * @param name name used to register, select or present the item
     * @return true when the open window displays the expected archive
     */
    private static boolean isReady(Stage stage, String name) {
        return stage.isShowing() && stage.getTitle().startsWith("Archiver – " + name)
                && stage.getScene().lookup(".menu-bar") != null && !item(stage, "Archiv schließen").isDisable();
    }

    /**
     * Resolves the specified menu item in the test window.
     *
     * @param stage JavaFX window containing the controls
     * @param name name used to register, select or present the item
     * @return the specified menu item in the test window
     */
    private static MenuItem item(Stage stage, String name) {
        return ((MenuBar) stage.getScene().lookup(".menu-bar")).getMenus().getFirst().getItems().stream()
                .filter(item -> item.getText().equals(name)).findFirst().orElseThrow();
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
        fail("Archivfenster hat den erwarteten Zustand nicht erreicht.");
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
