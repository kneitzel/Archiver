package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.DataGrid;
import javafx.application.Platform;
import javafx.beans.Observable;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.control.SeparatorMenuItem;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises folder contents context menu behavior using isolated fixtures. */
class FolderContentsContextMenuTest {

    /** Creates the FolderContentsContextMenuTest fixture. */
    FolderContentsContextMenuTest() {}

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
     * Verifies that menus target right clicked row preserve multiple selection and apply mail and read only policy.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void menusTargetRightClickedRowPreserveMultipleSelectionAndApplyMailAndReadOnlyPolicy() throws Exception {
        Files.createDirectories(root.resolve("Server/Inbox"));
        Files.createDirectory(root.resolve("Ordner"));
        Files.writeString(root.resolve("A.md"), "A");
        Files.writeString(root.resolve("B.md"), "B");
        Files.writeString(root.resolve("Server/Inbox/Mail.eml"), "Subject: S\r\n\r\nMail");
        try (var archive = new LocalArchive(root, false); var readonly = new LocalArchive(root, true)) {
            var original = archive.refresh();
            var snapshot = new LocalArchive.Snapshot(original.folders(), original.entries(), 0, List.of(),
                    Set.of("Server/Inbox/Mail.eml"));
            var ref = new AtomicReference<FolderContents>();
            var gridRef = new AtomicReference<DataGrid<String, FolderContents.Row>>();
            var loaded = new CountDownLatch(1);
            var calls = new ArrayList<String>();
            var busy = new SimpleBooleanProperty();
            fx(() -> {
                var contents = new FolderContents(entry -> {}, (owner, folder) -> {}, () -> {}, () -> {},
                        new FolderContents.RowActions() {
                            public void open(FolderContents owner, FolderContents.Row row, boolean newTab) {
                                calls.add("open:" + row.archivePath() + ":" + newTab);
                            }
                            public void external(FolderContents.Row row) { calls.add("external:" + row.archivePath()); }
                            public void move(List<FolderContents.Row> rows) { calls.add("move:" + rows.size()); }
                            public void delete(List<FolderContents.Row> rows) { calls.add("delete:" + rows.size()); }
                            public boolean busy() { return busy.get(); }
                            public List<Observable> availabilityDependencies() { return List.of(busy); }
                        });
                ref.set(contents);
                @SuppressWarnings("unchecked")
                var grid = (DataGrid<String, FolderContents.Row>) contents.lookup(".data-grid");
                gridRef.set(grid);
                grid.stateProperty().addListener((property, old, state) -> {
                    if (state.result() != null && state.result().rows().size() == 4) loaded.countDown();
                });
                contents.update(archive, snapshot, Set.of());
            });
            try {
                assertTrue(loaded.await(10, TimeUnit.SECONDS));
                fx(() -> {
                    var contents = ref.get();
                    var grid = gridRef.get();
                    var rows = grid.stateProperty().get().result().rows().stream().map(r -> r.model()).toList();
                    var a = rows.stream().filter(r -> r.archivePath().equals("A.md")).findFirst().orElseThrow();
                    var b = rows.stream().filter(r -> r.archivePath().equals("B.md")).findFirst().orElseThrow();
                    var server = rows.stream().filter(r -> r.archivePath().equals("Server")).findFirst().orElseThrow();
                    var menu = contents.contextMenu(a);
                    assertEquals(List.of("Öffnen", "Öffnen in neuem Tab", "Öffnen in externer Anwendung",
                            "", "Verschieben …", "Löschen …"), menu.getItems().stream()
                            .map(item -> item.getText() == null ? "" : item.getText()).toList());
                    assertInstanceOf(SeparatorMenuItem.class, menu.getItems().get(3));
                    menu.getItems().get(0).fire();
                    menu.getItems().get(1).fire();
                    menu.getItems().get(2).fire();
                    assertEquals(List.of("open:A.md:false", "open:A.md:true", "external:A.md"), calls);
                    grid.selectKeys(List.of(a.key(), b.key()));
                    menu = contents.contextMenu(a);
                    assertEquals(2, grid.selectedKeysProperty().size());
                    menu.getItems().get(4).fire();
                    menu.getItems().get(5).fire();
                    assertTrue(calls.containsAll(List.of("move:2", "delete:2")));
                    menu = contents.contextMenu(server);
                    assertEquals(List.of(server.key()), grid.selectedKeysProperty());
                    assertTrue(menu.getItems().get(4).isDisable());
                    assertTrue(menu.getItems().get(4).isVisible());
                    assertTrue(menu.getItems().get(5).isDisable());
                    grid.selectKeys(List.of(a.key(), server.key()));
                    menu = contents.contextMenu(a);
                    assertTrue(menu.getItems().get(4).isDisable(), "A protected folder locks the full multi-selection");
                    assertTrue(menu.getItems().get(5).isDisable());
                    grid.selectKeys(List.of(a.key(), "off-page"));
                    menu = contents.contextMenu(a);
                    assertTrue(menu.getItems().get(4).isDisable());
                    assertTrue(menu.getItems().get(5).isDisable());
                    grid.select(a.key());
                    menu = contents.contextMenu(a);
                    var open = menu.getItems().getFirst();
                    var move = menu.getItems().get(4);
                    assertFalse(open.isDisable());
                    assertFalse(move.isDisable());
                    int beforeBusy = calls.size();
                    busy.set(true);
                    assertTrue(open.isDisable());
                    assertTrue(move.isDisable());
                    open.fire();
                    move.fire();
                    assertEquals(beforeBusy, calls.size());
                    busy.set(false);
                    assertFalse(open.isDisable());
                    assertFalse(move.isDisable());
                    grid.select(null);
                    assertTrue(move.isDisable());
                    move.fire();
                    assertEquals(beforeBusy, calls.size());
                    contents.update(readonly, snapshot, Set.of());
                    menu = contents.contextMenu(a);
                    assertTrue(menu.getItems().get(4).isDisable());
                    assertTrue(menu.getItems().get(5).isDisable());
                });
            } finally { fx(() -> ref.get().close()); }
        }
    }
}
