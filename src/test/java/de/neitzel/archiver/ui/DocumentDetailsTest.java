package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.control.AutoCompleteTextField;
import de.neitzel.fx.control.TagChip;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.event.ActionEvent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises document details behavior using isolated fixtures. */
class DocumentDetailsTest {

    /** Creates the DocumentDetailsTest fixture. */
    DocumentDetailsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path directory;

    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll static void toolkit() throws Exception {
        var started = new CountDownLatch(1);
        try { Platform.startup(started::countDown); }
        catch (IllegalStateException running) { started.countDown(); }
        assertTrue(started.await(10, TimeUnit.SECONDS));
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
     * Verifies that adding first and further tags keeps input visible without reopening.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void addingFirstAndFurtherTagsKeepsInputVisibleWithoutReopening() throws Exception {
        Files.writeString(directory.resolve("document.txt"), "Text");
        try (var archive = new LocalArchive(directory, false)) {
            var entry = archive.refresh().entries().getFirst();
            fx(() -> {
                var busy = new SimpleBooleanProperty();
                var details = new DocumentDetails(archive, entry, busy, (editor, tag, add) -> {
                    busy.set(true);
                    try {
                        var updated = archive.changeTag(editor.entry(), tag, add);
                        editor.update(editor.entry().withTags(updated), updated, true, busy);
                        if (add) editor.clearInput();
                    } catch (Exception failure) { throw new RuntimeException(failure); }
                    finally { busy.set(false); }
                });
                details.update(entry, List.of(), true, busy);
                var root = new BorderPane(new Region(), null, null, details, null);
                var stage = new Stage();
                stage.setScene(new Scene(root, 650, 400));
                stage.show();
                try {
                    root.applyCss();
                    root.layout();
                    var input = (AutoCompleteTextField) details.lookup(".text-field");
                    assertNotNull(input);
                    var catalogue = List.of("Beleg offen", "Beleg geprüft");
                    details.update(entry.withTags(List.of("BELEG OFFEN")), catalogue, true, busy);
                    var firstSource = input.getSuggestionsSource();
                    assertEquals(List.of("Beleg geprüft"), firstSource);
                    details.showEntry(entry.withTags(List.of("Beleg geprüft")));
                    assertNotSame(firstSource, input.getSuggestionsSource());
                    assertEquals(List.of("Beleg offen"), input.getSuggestionsSource());
                    details.update(entry, List.of(), true, busy);
                    for (String tag : List.of("Erstes Tag", "Zweites Tag")) {
                        input.setText(tag);
                        input.fireEvent(new ActionEvent());
                        root.applyCss();
                        root.layout();
                        assertTrue(details.entry().tags().contains(tag));
                        assertEquals("", input.getText());
                        assertFalse(input.isDisabled());
                        var inputBounds = input.localToScene(input.getBoundsInLocal());
                        var contentArea = details.lookup(".tab-content-area");
                        var tabBounds = contentArea.localToScene(contentArea.getBoundsInLocal());
                        assertTrue(inputBounds.getMaxY() <= tabBounds.getMaxY(),
                                "Input must stay inside the details pane after adding " + tag);
                        var chip = details.lookupAll(".tag-chip").stream().filter(TagChip.class::isInstance)
                                .map(TagChip.class::cast).filter(c -> c.getText().equals(tag)).findFirst().orElseThrow();
                        assertEquals(inputBounds.getMinY(), chip.localToScene(chip.getBoundsInLocal()).getMinY(), 8,
                                "Existing tags should follow the input on the same row");
                    }
                    var add = details.lookupAll(".button").stream().filter(Button.class::isInstance)
                            .map(Button.class::cast).filter(b -> "Tag hinzufügen".equals(b.getAccessibleText())).findFirst().orElseThrow();
                    input.setText("Per Button");
                    add.fire();
                    assertTrue(details.entry().tags().contains("Per Button"));
                    var chip = details.lookupAll(".tag-chip").stream().map(TagChip.class::cast)
                            .filter(c -> c.getText().equals("Per Button")).findFirst().orElseThrow();
                    ((Button) chip.lookup(".tag-chip-remove")).fire();
                    assertFalse(details.entry().tags().contains("Per Button"));
                    busy.set(true);
                    assertTrue(input.isDisabled());
                    assertTrue(add.isDisabled());
                    busy.set(false);
                    input.setText("Noch ein Tag");
                    assertFalse(add.isDisabled());
                    details.update(details.entry(), List.of(), false, busy);
                    assertTrue(input.isDisabled());
                    assertTrue(add.isDisabled());
                } finally {
                    details.close();
                    stage.close();
                }
            });
        }
    }
}
