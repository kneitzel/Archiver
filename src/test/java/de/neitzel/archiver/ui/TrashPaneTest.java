package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Scene;
import javafx.scene.control.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class TrashPaneTest {
    @TempDir Path root;
    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit(); fx(() -> Platform.setImplicitExit(false));
    }
    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null); Platform.runLater(task); task.get(10, TimeUnit.SECONDS);
    }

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
            });
        }
    }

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
