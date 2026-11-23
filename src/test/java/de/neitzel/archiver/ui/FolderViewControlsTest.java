package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.DataGrid;
import de.neitzel.grid.ColumnWidth;
import de.neitzel.grid.TextFilter;
import de.neitzel.grid.GridCoordinator;
import de.neitzel.grid.SortKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class FolderViewControlsTest {
    @TempDir Path home;

    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
    }

    @Test void profilesAndOverridesSurviveNavigationAndReopening() throws Exception {
        Path root = Files.createDirectory(home.resolve("archive"));
        Files.createDirectories(root.resolve("inherited/leaf"));
        Files.createDirectories(root.resolve("other"));
        var userSettings = new UserSettings(home.resolve("config.json"));
        var settings = new FolderViewSettings(userSettings);
        var failure = new AtomicReference<Throwable>();

        try (var archive = new LocalArchive(root, false)) {
            var snapshot = archive.refresh();
            var inherited = snapshot.folders().stream().filter(f -> f.path().equals("inherited/leaf")).findFirst().orElseThrow();
            var other = snapshot.folders().stream().filter(f -> f.path().equals("other")).findFirst().orElseThrow();
            var overview = fx(() -> open(settings, archive, snapshot, failure));
            var child = fx(() -> {
                var controls = open(settings, archive, snapshot, failure);
                controls.contents.open(inherited);
                return controls;
            });
            try {
                await(() -> ready(overview) && ready(child));
                fx(() -> {
                    assertTrue(overview.save.isDisabled());
                    assertTrue(overview.clear.isDisabled());
                    overview.profiles.getEditor().setText("Standard");
                    assertFalse(overview.save.isDisabled());
                    overview.save.fire();
                    assertTrue(overview.save.isDisabled());
                    overview.grid.setColumnVisible("snippet", false);
                    overview.grid.setColumnWidth("path", new ColumnWidth.Explicit(310));
                    overview.grid.setPageSize(250);
                    return null;
                });
                await(() -> ready(overview) && overview.grid.getPageSize() == 250);
                var sort = new SortKey("path", SortKey.Direction.DESCENDING);
                fx(() -> {
                    overview.grid.setSort(sort);
                    return null;
                });
                await(() -> ready(overview) && overview.grid.snapshotSetup().sort().equals(List.of(sort)));
                var filter = new TextFilter("path", TextFilter.Operator.CONTAINS, "visible", false);
                fx(() -> {
                    overview.grid.setFilters(List.of(filter));
                    return null;
                });
                await(() -> ready(overview) && overview.grid.snapshotSetup().filters().equals(List.of(filter)));
                fx(() -> {
                    assertTrue(child.grid.isColumnVisible("snippet"));
                    assertFalse(overview.clear.isDisabled());
                    assertFalse(overview.save.isDisabled());
                    overview.save.fire();
                    assertTrue(overview.clear.isDisabled());
                    assertTrue(overview.save.isDisabled());
                    return null;
                });
                await(() -> ready(child) && child.grid.getPageSize() == 250 && !child.grid.isColumnVisible("snippet"));
                fx(() -> {
                    assertEquals(new ColumnWidth.Explicit(310), child.grid.snapshotSetup().columns().getFirst().width());
                    assertEquals(List.of(sort), child.grid.snapshotSetup().sort());
                    assertTrue(child.grid.snapshotSetup().filters().isEmpty());
                    assertEquals(List.of(filter), overview.grid.snapshotSetup().filters());
                    child.grid.setColumnVisible("snippet", true);
                    assertFalse(child.clear.isDisabled());
                    overview.grid.setColumnWidth("path", new ColumnWidth.Explicit(365));
                    overview.profiles.getEditor().setText("Andere Ansicht");
                    overview.save.fire();
                    overview.profiles.getSelectionModel().select("Standard");
                    return null;
                });
                fx(() -> {
                    child.profiles.getSelectionModel().select("Andere Ansicht");
                    assertTrue(child.grid.isColumnVisible("snippet"));
                    assertEquals(new ColumnWidth.Explicit(310), child.grid.snapshotSetup().columns().getFirst().width());
                    child.clear.fire();
                    return null;
                });
                await(() -> ready(child) && !child.grid.isColumnVisible("snippet")
                        && child.grid.snapshotSetup().columns().getFirst().width().equals(new ColumnWidth.Explicit(365)));
                fx(() -> {
                    child.profiles.getSelectionModel().select("");
                    return null;
                });
                await(() -> ready(child) && child.grid.snapshotSetup().columns().getFirst().width()
                        .equals(new ColumnWidth.Explicit(310)));

                fx(() -> {
                    child.contents.open(other);
                    child.grid.setColumnWidth("path", new ColumnWidth.Explicit(400));
                    child.contents.open(inherited);
                    return null;
                });
                await(() -> ready(child) && child.grid.snapshotSetup().columns().getFirst().width()
                        .equals(new ColumnWidth.Explicit(310)));
                fx(() -> {
                    child.contents.open(other);
                    return null;
                });
                await(() -> ready(child) && child.grid.snapshotSetup().columns().getFirst().width()
                        .equals(new ColumnWidth.Explicit(400)));

                var reopened = fx(() -> {
                    var controls = open(new FolderViewSettings(userSettings), archive, snapshot, failure);
                    controls.contents.open(other);
                    return controls;
                });
                try {
                    await(() -> ready(reopened) && reopened.grid.getPageSize() == 250
                            && reopened.grid.snapshotSetup().columns().getFirst().width().equals(new ColumnWidth.Explicit(400)));
                    assertNull(failure.get());
                } finally {
                    fx(() -> { reopened.contents.close(); return null; });
                }
            } finally {
                fx(() -> { child.contents.close(); overview.contents.close(); return null; });
            }
        }
    }

    @Test void namedProfilesFollowOnlyTheirArchiveAndMigrateAssignedLayouts() throws Exception {
        var firstRoot = Files.createDirectories(home.resolve("first/folder")).getParent();
        var secondRoot = Files.createDirectories(home.resolve("second/folder")).getParent();
        var firstLayout = new FolderLayout(List.of(), List.of(), 40, List.of());
        var secondLayout = new FolderLayout(List.of(), List.of(), 80, List.of());
        var userSettings = new UserSettings(home.resolve("config.json"));
        var json = new com.google.gson.Gson();
        userSettings.update(config -> {
            config.add("folderViewProfiles", json.toJsonTree(java.util.Map.of(
                    "Eigenes Profil", firstLayout, "Ohne Zuordnung", secondLayout)));
            config.add("archiveFolderViews", json.toJsonTree(java.util.Map.of(firstRoot.toRealPath().toString(),
                    java.util.Map.of("", java.util.Map.of("profile", "Eigenes Profil")))));
            return true;
        });
        var settings = new FolderViewSettings(userSettings);
        try (var first = new LocalArchive(firstRoot, false);
             var second = new LocalArchive(secondRoot, false)) {
            settings.initialize(first);
            var firstFolder = new FolderViewSettings.FolderKey(first, "folder");
            var secondFolder = new FolderViewSettings.FolderKey(second, "folder");
            assertEquals(Set.of("Eigenes Profil"), settings.view(firstFolder).profiles().keySet());
            assertEquals(firstLayout, settings.view(firstFolder).profileLayout());
            assertTrue(settings.view(secondFolder).profiles().isEmpty());
            settings.save(secondFolder, "Eigenes Profil", secondLayout);
            assertEquals(firstLayout, settings.view(firstFolder).profileLayout());
            assertEquals(secondLayout, settings.view(secondFolder).profileLayout());
        }

        var moved = Files.move(firstRoot, home.resolve("moved"));
        var otherUser = new FolderViewSettings(new UserSettings(home.resolve("other-user/config.json")));
        try (var archive = new LocalArchive(moved, true)) {
            var folder = new FolderViewSettings.FolderKey(archive, "folder");
            assertEquals(firstLayout, otherUser.view(folder).profileLayout());
            assertThrows(java.io.IOException.class, () -> otherUser.save(folder, "Eigenes Profil", secondLayout));
            otherUser.remember(folder, secondLayout);
            assertEquals(secondLayout, otherUser.view(folder).localLayout());
            assertEquals(firstLayout, otherUser.view(folder).profileLayout());
        }
    }

    private record Controls(FolderContents contents, DataGrid<?, ?> grid, ComboBox<String> profiles,
                            Button save, Button clear) {}

    @SuppressWarnings("unchecked")
    private static Controls open(FolderViewSettings settings, LocalArchive archive, LocalArchive.Snapshot snapshot,
                                 AtomicReference<Throwable> failure) {
        var contents = new FolderContents(entry -> {}, (owner, folder) -> {}, () -> {}, () -> {});
        contents.configureViews(settings, failure::set);
        contents.update(archive, snapshot, Set.of());
        new javafx.scene.Scene(contents);
        contents.applyCss();
        contents.layout();
        return new Controls(contents, (DataGrid<?, ?>) contents.lookup(".data-grid"),
                (ComboBox<String>) contents.lookup("#folder-view-profile"),
                (Button) contents.lookup("#save-folder-view-profile"),
                (Button) contents.lookup("#clear-folder-view-layout"));
    }

    private static boolean ready(Controls controls) {
        return controls.grid.stateProperty().get().phase() == GridCoordinator.Phase.READY
                && !controls.profiles.isDisabled();
    }

    private static <T> T fx(java.util.concurrent.Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    private static void await(java.util.concurrent.Callable<Boolean> condition) throws Exception {
        long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < timeout) {
            if (fx(condition)) return;
            Thread.sleep(15);
        }
        assertTrue(fx(condition), "Die Ordneransicht hat die erwarteten Einstellungen nicht übernommen.");
    }
}
