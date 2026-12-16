package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.test.FxFixture;
import de.neitzel.fx.test.FxTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises import dialog behavior using isolated fixtures. */
@FxTest
class ImportDialogIT {

    /** Creates the ImportDialogIT fixture. */
    ImportDialogIT() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path workspace;

    /**
     * Verifies that the import dialog binds suggested destination manual collision and tags.
     *
     * @param fx JavaFX fixture used to drive the controls
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void bindsSuggestedDestinationManualCollisionAndTags(FxFixture fx) throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var receipts = Files.createDirectory(root.resolve("Belege"));
        Files.writeString(root.resolve(".config"), """
                {"namingRules":[{"pattern":"Rechnung","name":"Beleg","folder":"Belege"}]}
                """);
        Files.writeString(receipts.resolve("Beleg.md"), "vorhanden");
        var source = Files.writeString(workspace.resolve("Rechnung.md"), "neu");
        var jobs = new ArrayBlockingQueue<Runnable>(2);
        try (var archive = new LocalArchive(root, false)) {
            var folders = archive.refresh().folders();
            var dialog = fx.call(() -> {
                var view = new ImportDialog(null, archive, source, false, folders, folders.getFirst(), jobs::add);
                view.show();
                return view;
            });
            try {
                fx.await("Vorschlag geladen", () -> !submit(dialog).isDisabled());
                fx.run(() -> {
                    var name = (TextField) dialog.getDialogPane().lookup("#name");
                    var free = (Button) dialog.getDialogPane().lookup("#useFreeName");
                    var suggestion = (CheckBox) dialog.getDialogPane().lookup("#suggestion");
                    var target = (Label) dialog.getDialogPane().lookup("#target");
                    assertEquals("Belege", target.getText());
                    assertEquals("Beleg (2).md", name.getText());
                    assertFalse(free.isVisible());
                    assertFalse(free.isManaged());
                    suggestion.setSelected(false);
                });
                fx.await("Archivwurzel geprüft", () -> !submit(dialog).isDisabled());
                fx.run(() -> {
                    assertEquals("Archivwurzel", ((Label) dialog.getDialogPane().lookup("#target")).getText());
                    assertEquals("Beleg.md", ((TextField) dialog.getDialogPane().lookup("#name")).getText());
                    ((CheckBox) dialog.getDialogPane().lookup("#suggestion")).setSelected(true);
                });
                fx.await("Regel geprüft", () -> !submit(dialog).isDisabled());
                fx.run(() -> {
                    var name = (TextField) dialog.getDialogPane().lookup("#name");
                    assertEquals("Beleg (2).md", name.getText());
                    name.setText("Beleg.md");
                });
                fx.await("Kollision geprüft", () -> dialog.getDialogPane().lookup("#useFreeName").isVisible());
                fx.run(() -> {
                    var free = (Button) dialog.getDialogPane().lookup("#useFreeName");
                    var name = (TextField) dialog.getDialogPane().lookup("#name");
                    assertTrue(submit(dialog).isDisabled());
                    assertTrue(free.isVisible());
                    assertTrue(free.isManaged());
                    free.fire();
                    assertEquals("Beleg (2).md", name.getText());
                    assertFalse(free.isVisible());
                    assertFalse(free.isManaged());
                });
                fx.await("Manueller Name geprüft", () -> !submit(dialog).isDisabled());
                fx.run(() -> {
                    ((TextField) dialog.getDialogPane().lookup("#tags")).setText("eins, zwei");
                    var button = submit(dialog);
                    button.fire();
                    button.fire();
                    button.fireEvent(new javafx.event.ActionEvent());
                    assertEquals(1, jobs.size());
                    assertTrue(button.isDisabled());
                    assertTrue(dialog.getDialogPane().lookupButton(ButtonType.CANCEL).isDisabled());
                    dialog.close();
                    assertTrue(dialog.isShowing());
                    var window = dialog.getDialogPane().getScene().getWindow();
                    window.fireEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSE_REQUEST));
                    assertTrue(dialog.isShowing());
                });
                jobs.remove().run();
                fx.await("Importdialog nach erfolgreichem Schreiben geschlossen", () -> !dialog.isShowing());
                assertTrue(fx.call(dialog::getResult));
                assertEquals("neu", Files.readString(receipts.resolve("Beleg (2).md")));
                assertFalse(Files.exists(receipts.resolve("Beleg (3).md")));
                var entries = archive.refresh().entries();
                var imported = entries.stream().filter(e -> e.path().equals("Belege/Beleg (2).md"))
                        .findFirst().orElseThrow();
                assertEquals(List.of("eins", "zwei"), imported.tags());
            } finally {
                fx.run(dialog::close);
            }
        }
    }

    /**
     * Verifies that failed write keeps draft and allows retry then fresh dialog can cancel.
     *
     * @param fx JavaFX fixture used to drive the controls
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void failedWriteKeepsDraftAndAllowsRetryThenFreshDialogCanCancel(FxFixture fx) throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var source = Files.writeString(workspace.resolve("Erste.md"), "erste Datei");
        var other = Files.writeString(workspace.resolve("Zweite.md"), "zweite Datei");
        try (var archive = new LocalArchive(root, false)) {
            var folders = archive.refresh().folders();
            var dialog = fx.call(() -> {
                var view = new ImportDialog(null, archive, source, false, folders, folders.getFirst());
                view.show();
                ((TextField) view.getDialogPane().lookup("#name")).setText("Manuell.md");
                return view;
            });
            try {
                fx.await("Ziel geprüft", () -> !submit(dialog).isDisabled());
                Files.delete(source);
                fx.run(() -> submit(dialog).fire());
                fx.await("Erneuter Import nach Schreibfehler möglich", () -> dialog.isShowing() && !submit(dialog).isDisabled());
                fx.run(() -> {
                    assertEquals("Manuell.md", ((TextField) dialog.getDialogPane().lookup("#name")).getText());
                    assertTrue(((Label) dialog.getDialogPane().lookup("#status")).getText().contains("Quelldatei „Erste.md“ fehlt."));
                });
                Files.writeString(source, "erste Datei nach Fehler");
                fx.run(() -> submit(dialog).fire());
                fx.await("Importdialog nach erfolgreichem Schreiben geschlossen", () -> !dialog.isShowing());
                fx.run(() -> {
                    var next = new ImportDialog(null, archive, other, false, folders, folders.getFirst());
                    next.show();
                    assertEquals("Zweite.md", ((TextField) next.getDialogPane().lookup("#name")).getText());
                    ((Button) next.getDialogPane().lookupButton(ButtonType.CANCEL)).fire();
                    assertFalse(next.isShowing());
                    assertFalse(next.getResult());
                    assertNull(next.getDialogPane().getContent());
                });
                assertEquals("erste Datei nach Fehler", Files.readString(root.resolve("Manuell.md")));
                assertFalse(Files.exists(root.resolve("Zweite.md")));
            } finally {
                fx.run(dialog::close);
            }
        }
    }

    /**
     * Verifies that refreshes availability after external collision and detaches after cancel.
     *
     * @param fx JavaFX fixture used to drive the controls
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void refreshesAvailabilityAfterExternalCollisionAndDetachesAfterCancel(FxFixture fx) throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var source = Files.writeString(workspace.resolve("Quelle.md"), "Import");
        try (var archive = new LocalArchive(root, false)) {
            var folders = archive.refresh().folders();
            var dialog = fx.call(() -> {
                var view = new ImportDialog(null, archive, source, false, folders, folders.getFirst());
                view.show();
                ((TextField) view.getDialogPane().lookup("#name")).setText("Manuell.md");
                assertTrue(submit(view).isDisabled());
                return view;
            });
            try {
                fx.await("Ziel geprüft", () -> !submit(dialog).isDisabled());
                Files.writeString(root.resolve("Manuell.md"), "zwischenzeitlich geschrieben");
                fx.run(() -> submit(dialog).fire());
                fx.await("Freier Dateiname nach Kollision angeboten", () -> dialog.getDialogPane().lookup("#useFreeName").isVisible());
                fx.run(() -> {
                    var pane = dialog.getDialogPane();
                    var name = (TextField) pane.lookup("#name");
                    var free = (Button) pane.lookup("#useFreeName");
                    assertEquals("Manuell.md", name.getText());
                    assertTrue(free.isManaged());
                    assertTrue(submit(dialog).isDisabled());

                    var draftField = ImportDialog.class.getDeclaredField("draft");
                    draftField.setAccessible(true);
                    var draft = (ImportForm.DraftViewModel) draftField.get(dialog);
                    ((Button) pane.lookupButton(ButtonType.CANCEL)).fire();
                    assertNull(pane.getContent());
                    assertNull(free.getOnAction());
                    name.setText("Nach Schließen.md");
                    assertEquals("Manuell.md", draft.nameProperty().get());
                    draft.nameProperty().set("Entwurf nach Schließen.md");
                    assertEquals("Nach Schließen.md", name.getText());
                    assertTrue(free.isVisible());
                });
                assertEquals("zwischenzeitlich geschrieben", Files.readString(root.resolve("Manuell.md")));
                assertFalse(Files.exists(root.resolve("Manuell (2).md")));
            } finally {
                fx.run(dialog::close);
            }
        }
    }

    /**
     * Verifies that single file argument uses the same FXML from archive browser.
     *
     * @param fx JavaFX fixture used to drive the controls
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void singleFileArgumentUsesTheSameFxmlFromArchiveBrowser(FxFixture fx) throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var source = Files.writeString(workspace.resolve("Seite.html"), "<html>Seite</html>");
        var main = fx.call(Stage::new);
        var app = fx.call(() -> {
            var browser = new ArchiveBrowser();
            var settings = ArchiveBrowser.class.getDeclaredField("settings");
            settings.setAccessible(true);
            settings.set(browser, new UserSettings(workspace.resolve("settings.json")));
            ParametersImpl.registerParameters(browser,
                    new ParametersImpl(List.of("--singlefile", source.toString(), root.toString())));
            browser.start(main);
            return browser;
        });
        try {
            fx.await("SingleFile-Importdialog geöffnet", () -> Window.getWindows().stream().anyMatch(ImportDialogIT::hasImportForm));
            fx.run(() -> {
                var window = Window.getWindows().stream().filter(ImportDialogIT::hasImportForm)
                        .findFirst().orElseThrow();
                assertEquals("SingleFile ablegen", ((Stage) window).getTitle());
                var form = (TextField) window.getScene().lookup("#name");
                assertEquals("Seite.html", form.getText());
                var pane = (DialogPane) window.getScene().getRoot();
                ((Button) pane.lookupButton(ButtonType.CANCEL)).fire();
            });
            // Cancelling the draft leaves the scan running. Windows locks its SQLite files until it finishes.
            fx.await("Archivprüfung nach Abbruch abgeschlossen",
                    () -> app.windowCommands().get("refresh").getCanExecute().get());
            assertFalse(Files.exists(root.resolve(source.getFileName())));
        } finally {
            fx.run(() -> {
                app.stop();
                main.hide();
            });
        }
    }

    /**
     * Checks whether the open window contains the expected import draft.
     *
     * @param window window that owns the controls or operation
     * @return true when the open window contains the expected import draft
     */
    private static boolean hasImportForm(Window window) {
        return window.isShowing() && window.getScene() != null
                && window.getScene().lookup("#form") instanceof javafx.scene.layout.GridPane;
    }

    /**
     * Locates the submit button bound to the active import draft.
     *
     * @param dialog dialog whose controls are being bound or inspected
     * @return button invoking the draft's accept operation
     */
    private static Button submit(ImportDialog dialog) {
        return (Button) dialog.getDialogPane().lookupButton(dialog.getDialogPane().getButtonTypes().getFirst());
    }
}
