package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MailAccounts;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.ui.FolderViewSettings.FolderKey;
import de.neitzel.archiver.ui.FolderViewSettings.StandardProfile;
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

/** Exercises folder view controls behavior using isolated fixtures. */
class FolderViewControlsTest {

    /** Creates the FolderViewControlsTest fixture. */
    FolderViewControlsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path home;

    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        fx(() -> { Platform.setImplicitExit(false); return null; });
    }

    /** Verifies that profile rename preserves sort and grouping and requires an unambiguous destination. */
    @Test void profileRenamePreservesSortAndGroupingAndRequiresAnUnambiguousDestination() {
        var original = new FolderLayout.Column("mailSent", "timestamp", 168.0, true, null);
        var neighbour = new FolderLayout.Column("mailCc", "text", 182.0, false, null);
        var renamed = new FolderLayout.Column("versand", "timestamp", null, false, "mailSent");
        var second = new FolderLayout.Column("zweitesDatum", "timestamp", null, false, "mailSent");
        var saved = new FolderLayout(List.of(original, neighbour),
                List.of(new SortKey("mailSent", SortKey.Direction.DESCENDING)), 50, List.of("mailSent"));
        var defaults = new FolderLayout(List.of(neighbour, renamed), List.of(), null, List.of());
        var resolved = saved.withMissingColumns(defaults);
        assertEquals(List.of(original.forDefinition(renamed), neighbour), resolved.columns());
        assertEquals(List.of(new SortKey("versand", SortKey.Direction.DESCENDING)), resolved.sort());
        assertEquals(List.of("versand"), resolved.grouping());
        assertEquals(50, resolved.pageSize());
        assertEquals(resolved, resolved.withMissingColumns(defaults));

        var ambiguous = new FolderLayout(List.of(renamed, neighbour, second), List.of(), null, List.of());
        assertEquals(List.of(original, neighbour, renamed, second), saved.withMissingColumns(ambiguous).columns());
        var next = new FolderLayout(List.of(second, neighbour), List.of(), null, List.of());
        assertEquals(List.of(original.forDefinition(second), neighbour), resolved.withMissingColumns(next).columns());
    }

    /**
     * Verifies that profiles and overrides survive navigation and reopening.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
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
                    overview.profiles.getEditor().setText("Alltag");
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
                    overview.profiles.getSelectionModel().select("Alltag");
                    return null;
                });
                await(() -> ready(child) && child.profiles.getItems().contains("Andere Ansicht"));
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
                    return null;
                });
                await(() -> ready(child));
                fx(() -> {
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

    /**
     * Verifies that named profiles follow only their archive and migrate assigned layouts.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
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

    /**
     * Verifies that mail defaults follow account boundaries and sent can be selected and reset.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void mailDefaultsFollowAccountBoundariesAndSentCanBeSelectedAndReset() throws Exception {
        var root = Files.createDirectory(home.resolve("mail-archive"));
        var settings = new FolderViewSettings(new UserSettings(home.resolve("config.json")));
        var failure = new AtomicReference<Throwable>();
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            new MailAccounts(archive).create("Post", "Post");
            var sentFolder = Files.createDirectory(root.resolve("Post/Sent Items"));
            Files.writeString(sentFolder.resolve("A.eml"), """
                    Subject: Dezember
                    From: sender@example.org
                    To: to@example.org
                    Cc: copy@example.org
                    Date: Tue, 1 Dec 2026 12:00:00 +0100

                    Inhalt
                    """);
            Files.writeString(sentFolder.resolve("Z.eml"), """
                    Subject: Januar
                    Date: Thu, 1 Jan 2026 12:00:00 +0100

                    Inhalt
                    """);
            var snapshot = archive.refresh();
            var sent = snapshot.folders().stream().filter(f -> f.path().equals("Post/Sent Items")).findFirst().orElseThrow();
            var sentKey = new FolderKey(archive, sent.path(), "Post");
            var overviewKey = new FolderKey(archive, "");
            var legacyLayout = new FolderLayout(List.of(), List.of(), 50, List.of());
            settings.save(overviewKey, "Standard", legacyLayout);
            assertEquals("Standard", settings.view(overviewKey).profile());
            assertEquals(StandardProfile.EMAIL.id, settings.view(sentKey).profile());

            var controls = fx(() -> open(settings, archive, snapshot, failure));
            try {
                await(() -> ready(controls) && controls.grid.getPageSize() == 50);
                fx(() -> {
                    assertTrue(FolderLayout.METADATA_COLUMNS.stream().noneMatch(controls.grid::isColumnVisible));
                    controls.contents.open(sent);
                    return null;
                });
                await(() -> ready(controls) && controls.grid.isColumnVisible("mailFrom"));
                fx(() -> {
                    assertEquals("Email", controls.profiles.getEditor().getText());
                    assertTrue(controls.grid.isColumnVisible("mailCc"));
                    assertTrue(controls.grid.isColumnVisible("mailSent"));
                    assertFalse(controls.grid.isColumnVisible("mailTo"));
                    assertFalse(controls.grid.isColumnVisible("snippet"));
                    controls.profiles.getSelectionModel().select(StandardProfile.SENT.id);
                    return null;
                });
                await(() -> ready(controls) && controls.grid.isColumnVisible("mailTo"));
                fx(() -> {
                    assertFalse(controls.grid.isColumnVisible("mailFrom"));
                    controls.grid.setSort(new SortKey("mailSent", SortKey.Direction.ASCENDING));
                    return null;
                });
                await(() -> ready(controls) && controls.grid.snapshotSetup().sort().stream().anyMatch(sort ->
                        sort.columnId().equals("mailSent")));
                fx(() -> {
                    var rows = controls.grid.stateProperty().get().result().rows();
                    assertEquals("Januar", ((FolderContents.Row) rows.getFirst().model()).mailSubject());
                    var december = (FolderContents.Row) rows.getLast().model();
                    assertEquals("Dezember", december.mailSubject());
                    assertEquals("to@example.org", december.mailTo());
                    controls.grid.setColumnVisible("mailCc", false);
                    controls.save.fire();

                    var manage = (Button) controls.contents.lookup("#manage-folder-view-profiles");
                    assertFalse(manage.isDisabled());
                    return null;
                });
                var saved = new java.util.concurrent.CompletableFuture<Void>();
                settings.worker.execute(() -> saved.complete(null));
                saved.get(5, java.util.concurrent.TimeUnit.SECONDS);
                assertTrue(settings.view(sentKey).profiles().containsKey(StandardProfile.SENT.id));
                fx(() -> {
                    resetSelectedProfile((Button) controls.contents.lookup("#manage-folder-view-profiles"));
                    return null;
                });
                await(() -> ready(controls) && controls.grid.isColumnVisible("mailTo") && controls.grid.isColumnVisible("mailCc"));
                assertEquals(StandardProfile.SENT.id, settings.view(sentKey).profile());

                fx(() -> { settings.save(sentKey, "Archiviert", legacyLayout); return null; });
                await(() -> ready(controls) && controls.profiles.getValue().equals("Archiviert"));
                fx(() -> { settings.delete(sentKey, "Archiviert"); return null; });
                await(() -> ready(controls) && controls.grid.isColumnVisible("mailFrom"));
                assertEquals(StandardProfile.EMAIL.id, settings.view(sentKey).profile());
                settings.save(overviewKey, "Archiviert", legacyLayout);
                assertEquals(StandardProfile.EMAIL.id, settings.view(sentKey).profile());
                assertNull(failure.get());
            } finally {
                fx(() -> { controls.contents.close(); return null; });
            }
        }
    }

    /**
     * Resets the selected folder profile through its management dialog.
     *
     * @param manage callback for opening management controls
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void resetSelectedProfile(Button manage) throws Exception {
        var interact = new FutureTask<Void>(() -> {
            var pane = openDialog("Anzeigeprofile verwalten");
            var action = pane.lookupButton(pane.getButtonTypes().getFirst());
            assertEquals("Auf Standard zurücksetzen", ((Button) action).getText());
            assertFalse(action.isDisable());
            var confirm = new FutureTask<Void>(() -> {
                var confirmation = javafx.stage.Window.getWindows().stream().filter(javafx.stage.Window::isShowing)
                        .map(window -> window.getScene().getRoot())
                        .filter(javafx.scene.control.DialogPane.class::isInstance)
                        .map(javafx.scene.control.DialogPane.class::cast)
                        .filter(candidate -> candidate != pane).findFirst().orElseThrow();
                ((Button) confirmation.lookupButton(javafx.scene.control.ButtonType.OK)).fire();
                return null;
            });
            Platform.runLater(confirm);
            try {
                ((Button) action).fire();
                confirm.get(1, TimeUnit.SECONDS);
                assertTrue(action.isDisable());
            } finally {
                ((Button) pane.lookupButton(javafx.scene.control.ButtonType.CLOSE)).fire();
            }
            return null;
        });
        Platform.runLater(interact);
        manage.fire();
        interact.get(2, TimeUnit.SECONDS);
    }

    /**
     * Locates the currently displayed profile-management dialog.
     *
     * @param title exact window title of the open dialog
     * @return the currently displayed profile-management dialog
     */
    private static javafx.scene.control.DialogPane openDialog(String title) {
        return javafx.stage.Window.getWindows().stream().filter(javafx.stage.Stage.class::isInstance)
                .map(javafx.stage.Stage.class::cast).filter(stage -> stage.isShowing() && title.equals(stage.getTitle()))
                .map(stage -> (javafx.scene.control.DialogPane) stage.getScene().getRoot())
                .findFirst().orElseThrow();
    }

    /**
     * Live grid, profile selection and editing controls used by the test.
     *
     * @param contents entries or view associated with the current folder
     * @param grid DataGrid whose presentation or selection is accessed
     * @param profiles named grid layouts available for assignment to a folder
     * @param save callback to persist the accepted change
     * @param clear command that resets the current selection or layout
     */
    private record Controls(FolderContents contents, DataGrid<?, ?> grid, ComboBox<String> profiles,
                            Button save, Button clear) {}

    /**
     * Constructs a live folder view and binds its test controls.
     *
     * @param settings configuration values used for the operation
     * @param archive open document archive supplying the inventory and catalog
     * @param snapshot current catalog and folder observations
     * @param failure error to report or callback receiving a failure
     * @return bound grid and editing controls for the folder-view fixture
     */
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

    /**
     * Checks whether the folder grid has finished restoring its layout.
     *
     * @param controls controls bound to the active view
     * @return true when the folder grid has finished restoring its layout
     */
    private static boolean ready(Controls controls) {
        return controls.grid.stateProperty().get().phase() == GridCoordinator.Phase.READY
                && !controls.profiles.isDisabled();
    }

    /**
     * Runs the fixture action on the JavaFX application thread.
     *
     * @param <T> type of the value produced by the operation
     * @param action operation to execute on the JavaFX thread
     * @return value produced by the supplied operation
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static <T> T fx(java.util.concurrent.Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    /**
     * Waits for the observed fixture condition within the test timeout.
     *
     * @param condition predicate that must hold for the operation
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void await(java.util.concurrent.Callable<Boolean> condition) throws Exception {
        long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < timeout) {
            if (fx(condition)) return;
            Thread.sleep(15);
        }
        assertTrue(fx(condition), "Die Ordneransicht hat die erwarteten Einstellungen nicht übernommen.");
    }
}
