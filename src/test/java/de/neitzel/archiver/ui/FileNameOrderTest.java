package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.test.FxFixture;
import de.neitzel.fx.test.FxTest;
import de.neitzel.fx.view.DataGrid;
import de.neitzel.grid.GridCoordinator;
import de.neitzel.grid.SortKey;
import de.neitzel.grid.TextFilter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.MenuBar;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Exercises decimal filename counters in the real folder grid and the image gallery. */
@FxTest
class FileNameOrderTest {
    /** Creates the filename-order fixture. */
    FileNameOrderTest() {}

    /** Checks long counters, leading zeroes, parent folders and non-counter digits. */
    @Test void onlyTheLastDigitsBeforeTheExtensionAreNumeric() {
        var names = List.of("a2/Bild-02.png", "a2/Bild-000.png", "a2/Bild-100000000000000000000.png",
                "a2/Bild-10.png", "a2/Bild-2.png", "a2/Bild-99999999999999999999.png", "a2/Bild-0.png");
        assertEquals(List.of("a2/Bild-0.png", "a2/Bild-000.png", "a2/Bild-2.png", "a2/Bild-02.png",
                "a2/Bild-10.png", "a2/Bild-99999999999999999999.png", "a2/Bild-100000000000000000000.png"),
                names.stream().sorted(FileNameOrder.names(true)).toList());
        for (String name : List.of("file2", "file2-final.png", "file2.tar.gz", "a2.png/note", "a.png", "file2.")) {
            assertEquals(name, FileNameOrder.counterKey(name));
        }
    }

    /**
     * Checks the gallery used for slideshow playback and normal picture navigation.
     *
     * @param root isolated archive
     * @throws Exception if a temporary archive cannot be created or read
     */
    @Test void imageNavigationKeepsTheCounterOrderWhenIncludingTheSelectedImage(@TempDir Path root) throws Exception {
        for (int i : List.of(10, 2, 1)) Files.createFile(root.resolve("Bild-" + i + ".png"));
        try (var archive = new LocalArchive(root, false)) {
            var snapshot = archive.refresh();
            var plain = ArchiveImages.gallery(archive, "", snapshot, "", false);
            assertEquals(2, plain.position("Bild-2.png"));
            var numeric = ArchiveImages.gallery(archive, "", snapshot, "", true);
            assertEquals(1, numeric.position("Bild-2.png"));
            assertEquals(1, numeric.including(plain.pictures().getLast()).position("Bild-2.png"));
        }
    }

    /**
     * Applies the checkbox to an open archive and verifies the order in a fresh window group.
     *
     * @param fx JavaFX test toolkit
     * @param directory isolated settings and archive directory
     * @throws Exception if the window or temporary files cannot be initialized
     */
    @Test void settingsChangeAppliesImmediatelyAndSurvivesRestart(FxFixture fx, @TempDir Path directory) throws Exception {
        var root = Files.createDirectory(directory.resolve("archive"));
        var numeric = List.of("whatever-1.png", "whatever-2.png", "whatever-10.png");
        for (String name : numeric) Files.createFile(root.resolve(name));
        var plain = numeric.stream().sorted().toList();
        for (boolean restart : List.of(false, true)) {
            var browser = new ArchiveBrowser(new UserSettings(directory.resolve("settings.json")));
            ParametersImpl.registerParameters(browser, new ParametersImpl(List.of("--read-only", root.toString())));
            var stage = fx.call(() -> {
                var window = new Stage();
                browser.start(window);
                return window;
            });
            try {
                fx.await("Ordner geöffnet", () -> stage.getScene().lookup(".data-grid") instanceof DataGrid<?, ?> view
                        && visible(view).size() == numeric.size());
                var grid = fx.call(() -> (DataGrid<?, ?>) stage.getScene().lookup(".data-grid"));
                fx.run(() -> grid.setSort(new SortKey("path", SortKey.Direction.ASCENDING)));
                fx.await("Namenssortierung", () -> visible(grid).equals(restart ? numeric : plain));
                if (!restart) {
                    var menu = fx.call(() -> ((MenuBar) stage.getScene().lookup(".menu-bar")).getMenus().getFirst()
                            .getItems().stream().filter(item -> "Einstellungen …".equals(item.getText())).findFirst().orElseThrow());
                    Platform.runLater(menu::fire);
                    fx.await("Einstellungen geöffnet", () -> settingsDialog(stage) != null);
                    fx.run(() -> {
                        var pane = settingsDialog(stage);
                        ((CheckBox) pane.lookup("#numeric-file-names")).fire();
                        ((Button) pane.lookupButton(ButtonType.OK)).fire();
                    });
                    fx.await("Ordner neu sortiert", () -> visible(grid).equals(numeric));
                }
            } finally {
                fx.run(() -> {
                    browser.stop();
                    stage.hide();
                });
            }
        }
    }

    /**
     * Locates the preferences dialog belonging to the current archive.
     *
     * @param owner archive window
     * @return dialog pane once visible, otherwise null
     */
    private static DialogPane settingsDialog(Stage owner) {
        return Window.getWindows().stream().filter(window -> window instanceof Stage stage && stage.getOwner() == owner)
                .map(window -> window.getScene().getRoot()).filter(DialogPane.class::isInstance)
                .map(DialogPane.class::cast).filter(pane -> pane.lookup("#numeric-file-names") != null).findFirst().orElse(null);
    }

    /**
     * Verifies that numeric order precedes paging, follows the column direction and keeps filters literal.
     *
     * @param fx JavaFX test toolkit
     * @param root isolated archive
     * @throws Exception if the grid cannot load or query the fixture
     */
    @Test void numericOrderAppliesAcrossPagesAndKeepsFiltersLiteral(FxFixture fx, @TempDir Path root) throws Exception {
        var names = IntStream.rangeClosed(1, 55).mapToObj(i -> "whatever-" + i + ".png").toList();
        for (String name : names) Files.createFile(root.resolve(name));
        try (var archive = new LocalArchive(root, false)) {
            var snapshot = archive.refresh();
            var tab = fx.call(() -> {
                var contents = new FolderContents(entry -> {}, (owner, folder) -> {}, () -> {}, () -> {});
                contents.update(archive, snapshot, Set.of());
                return contents;
            });
            try {
                var grid = fx.call(() -> (DataGrid<?, ?>) tab.lookup(".data-grid"));
                fx.await("Dateiliste geladen", () -> visible(grid).size() == 50);
                fx.run(() -> tab.setNumericFileNames(true));
                fx.await("Zähler auf der ersten Seite", () -> visible(grid).equals(names.subList(0, 50)));
                fx.run(grid::next);
                fx.await("Zähler auf der zweiten Seite", () -> visible(grid).equals(names.subList(50, 55)));
                fx.run(() -> grid.setSort(new SortKey("path", SortKey.Direction.DESCENDING)));
                fx.await("Absteigende Zähler", () -> visible(grid).equals(names.reversed().subList(0, 50)));
                fx.run(() -> grid.setSort(new SortKey("path", SortKey.Direction.ASCENDING)));
                fx.await("Aufsteigende Zähler", () -> visible(grid).equals(names.subList(0, 50)));
                fx.run(() -> grid.setFilters(List.of(new TextFilter("path", TextFilter.Operator.EQUALS, "whatever-2.png", false))));
                fx.await("Filter mit Originalnamen", () -> visible(grid).equals(List.of("whatever-2.png")));
                fx.run(() -> {
                    grid.setFilters(List.of());
                    tab.setNumericFileNames(false);
                });
                var plain = names.stream().sorted().limit(50).toList();
                fx.await("Textsortierung wiederhergestellt", () -> visible(grid).equals(plain));
            } finally {
                fx.run(tab::close);
            }
        }
    }

    /**
     * Reads the completed page on the JavaFX thread.
     *
     * @param grid folder grid under test
     * @return displayed paths, or an empty list while a query is pending
     */
    private static List<String> visible(DataGrid<?, ?> grid) {
        var state = grid.stateProperty().get();
        if (state == null || state.phase() != GridCoordinator.Phase.READY || state.result() == null) return List.of();
        return state.result().rows().stream().map(row -> ((FolderContents.Row) row.model()).path()).toList();
    }
}
