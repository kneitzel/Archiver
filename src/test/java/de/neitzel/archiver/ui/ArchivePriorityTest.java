package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.DataGrid;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.MenuBar;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeView;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ArchivePriorityTest {
    @TempDir Path temporary;

    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        fx(() -> Platform.setImplicitExit(false));
    }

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
                var branch = child(tree(stage[0]).getRoot(), "Aufklappen");
                assertFalse(branch.isLeaf());
                assertNull(branch.getChildren().getFirst().getValue());
                assertTrue(((ChoiceBox<?>) stage[0].getScene().lookup("#folder-view")).isDisabled());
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
                assertNotNull(stage[0].getScene().lookup("#document-details"));
            });
        } finally {
            if (paused) priority.endRead();
            fx(() -> {
                browser[0].stop();
                stage[0].hide();
            });
        }
    }

    private static boolean visible(Stage stage, String path) {
        var state = grid(stage).stateProperty().get();
        return state != null && state.result() != null
                && state.result().rows().stream().anyMatch(row -> row.model().path().equals(path));
    }

    private static void openRow(Stage stage, String path) {
        var grid = grid(stage);
        var row = grid.stateProperty().get().result().rows().stream().map(item -> item.model())
                .filter(item -> item.path().equals(path)).findFirst().orElseThrow();
        ((FolderContents) grid.getParent()).contextMenu(row).getItems().getFirst().fire();
    }

    @SuppressWarnings("unchecked")
    private static DataGrid<String, FolderContents.Row> grid(Stage stage) {
        return (DataGrid<String, FolderContents.Row>) stage.getScene().lookup(".data-grid");
    }

    @SuppressWarnings("unchecked")
    private static TreeView<LocalArchive.Folder> tree(Stage stage) {
        return (TreeView<LocalArchive.Folder>) stage.getScene().lookup(".tree-view");
    }

    private static TreeItem<LocalArchive.Folder> child(TreeItem<LocalArchive.Folder> parent, String name) {
        return parent.getChildren().stream().filter(item -> item.getValue() != null && item.getValue().name().equals(name))
                .findFirst().orElseThrow();
    }

    private static void set(ArchiveBrowser browser, String name, Object value) {
        try {
            var field = ArchiveBrowser.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(browser, value);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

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

    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null);
        Platform.runLater(task);
        task.get(10, TimeUnit.SECONDS);
    }
}
