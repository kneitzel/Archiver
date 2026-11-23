package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.archiver.core.LocalArchive;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ImportDialogTest {
    @TempDir Path workspace;
    private String previousPilot;

    @BeforeAll
    static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        fx(() -> {
            Platform.setImplicitExit(false);
            return null;
        });
    }

    @BeforeEach
    void activatePilot() {
        previousPilot = System.setProperty(ImportDialog.FXML_PILOT, "true");
    }

    @AfterEach
    void restorePilotSetting() {
        if (previousPilot == null) {
            System.clearProperty(ImportDialog.FXML_PILOT);
        } else {
            System.setProperty(ImportDialog.FXML_PILOT, previousPilot);
        }
    }

    @Test
    void bindsSuggestedDestinationManualCollisionAndTags() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var receipts = Files.createDirectory(root.resolve("Belege"));
        Files.writeString(root.resolve(".config"), """
                {"namingRules":[{"pattern":"Rechnung","name":"Beleg","folder":"Belege"}]}
                """);
        Files.writeString(receipts.resolve("Beleg.md"), "vorhanden");
        var source = Files.writeString(workspace.resolve("Rechnung.md"), "neu");
        try (var archive = new LocalArchive(root, false)) {
            var folders = archive.refresh().folders();
            var dialog = fx(() -> {
                var view = new ImportDialog(null, archive, source, false, folders, folders.getFirst());
                view.show();
                return view;
            });
            try {
                fx(() -> {
                    var name = (TextField) dialog.getDialogPane().lookup("#name");
                    var free = (Button) dialog.getDialogPane().lookup("#useFreeName");
                    var suggestion = (CheckBox) dialog.getDialogPane().lookup("#suggestion");
                    var target = (Label) dialog.getDialogPane().lookup("#target");
                    assertEquals("Belege", target.getText());
                    assertEquals("Beleg (2).md", name.getText());
                    assertFalse(free.isVisible());
                    assertFalse(free.isManaged());
                    suggestion.setSelected(false);
                    assertEquals("Archivwurzel", target.getText());
                    assertEquals("Beleg.md", name.getText());
                    suggestion.setSelected(true);
                    assertEquals("Beleg (2).md", name.getText());
                    name.setText("Beleg.md");
                    assertTrue(submit(dialog).isDisabled());
                    assertTrue(free.isVisible());
                    assertTrue(free.isManaged());
                    free.fire();
                    assertEquals("Beleg (2).md", name.getText());
                    assertFalse(free.isVisible());
                    assertFalse(free.isManaged());
                    assertFalse(submit(dialog).isDisabled());
                    ((TextField) dialog.getDialogPane().lookup("#tags")).setText("eins, zwei");
                    var button = submit(dialog);
                    button.fire();
                    button.fire();
                    assertTrue(button.isDisabled());
                    assertTrue(dialog.getDialogPane().lookupButton(ButtonType.CANCEL).isDisabled());
                    dialog.close();
                    assertTrue(dialog.isShowing());
                    return null;
                });
                await(() -> !dialog.isShowing());
                assertTrue(fx(dialog::getResult));
                assertEquals("neu", Files.readString(receipts.resolve("Beleg (2).md")));
                assertFalse(Files.exists(receipts.resolve("Beleg (3).md")));
                var entries = archive.refresh().entries();
                var imported = entries.stream().filter(e -> e.path().equals("Belege/Beleg (2).md"))
                        .findFirst().orElseThrow();
                assertEquals(List.of("eins", "zwei"), imported.tags());
            } finally {
                fx(() -> {
                    dialog.close();
                    return null;
                });
            }
        }
    }

    @Test
    void failedWriteKeepsDraftAndAllowsRetryThenFreshDialogCanCancel() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var source = Files.writeString(workspace.resolve("Erste.md"), "erste Datei");
        var other = Files.writeString(workspace.resolve("Zweite.md"), "zweite Datei");
        try (var archive = new LocalArchive(root, false)) {
            var folders = archive.refresh().folders();
            var dialog = fx(() -> {
                var view = new ImportDialog(null, archive, source, false, folders, folders.getFirst());
                view.show();
                ((TextField) view.getDialogPane().lookup("#name")).setText("Manuell.md");
                return view;
            });
            try {
                Files.delete(source);
                fx(() -> {
                    submit(dialog).fire();
                    return null;
                });
                await(() -> dialog.isShowing() && !submit(dialog).isDisabled());
                fx(() -> {
                    assertEquals("Manuell.md", ((TextField) dialog.getDialogPane().lookup("#name")).getText());
                    assertTrue(((Label) dialog.getDialogPane().lookup("#status")).getText().contains("Erste.md"));
                    return null;
                });
                Files.writeString(source, "erste Datei nach Fehler");
                fx(() -> {
                    submit(dialog).fire();
                    return null;
                });
                await(() -> !dialog.isShowing());
                fx(() -> {
                    var next = new ImportDialog(null, archive, other, false, folders, folders.getFirst());
                    next.show();
                    assertEquals("Zweite.md", ((TextField) next.getDialogPane().lookup("#name")).getText());
                    ((Button) next.getDialogPane().lookupButton(ButtonType.CANCEL)).fire();
                    assertFalse(next.isShowing());
                    assertFalse(next.getResult());
                    assertNull(next.getDialogPane().getContent());
                    return null;
                });
                assertEquals("erste Datei nach Fehler", Files.readString(root.resolve("Manuell.md")));
                assertFalse(Files.exists(root.resolve("Zweite.md")));
            } finally {
                fx(() -> {
                    dialog.close();
                    return null;
                });
            }
        }
    }

    @Test
    void singleFileArgumentUsesTheSameFxmlFromArchiveBrowser() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var source = Files.writeString(workspace.resolve("Seite.html"), "<html>Seite</html>");
        var main = fx(Stage::new);
        var app = fx(() -> {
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
            await(() -> Window.getWindows().stream().anyMatch(ImportDialogTest::hasImportForm));
            fx(() -> {
                var window = Window.getWindows().stream().filter(ImportDialogTest::hasImportForm)
                        .findFirst().orElseThrow();
                assertEquals("SingleFile ablegen", ((Stage) window).getTitle());
                var form = (TextField) window.getScene().lookup("#name");
                assertEquals("Seite.html", form.getText());
                var pane = (DialogPane) window.getScene().getRoot();
                ((Button) pane.lookupButton(ButtonType.CANCEL)).fire();
                return null;
            });
            assertFalse(Files.exists(root.resolve(source.getFileName())));
        } finally {
            fx(() -> {
                app.stop();
                main.hide();
                return null;
            });
        }
    }

    private static boolean hasImportForm(Window window) {
        return window.isShowing() && window.getScene() != null
                && window.getScene().lookup("#form") instanceof javafx.scene.layout.GridPane;
    }

    private static Button submit(ImportDialog dialog) {
        return (Button) dialog.getDialogPane().lookupButton(dialog.getDialogPane().getButtonTypes().getFirst());
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            if (fx(condition::getAsBoolean)) {
                return;
            }
            Thread.sleep(15);
        }
        fail("Der Importdialog hat den erwarteten Zustand nicht erreicht.");
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}
