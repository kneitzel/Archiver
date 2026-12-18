package de.neitzel.archiver.ui;

import de.neitzel.fx.test.FxFixture;
import de.neitzel.fx.test.FxTest;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises import examples behavior using isolated fixtures. */
@FxTest
class ImportExamplesTest {
    /**
     * Verifies that accepted name reaches the managed draft and closing removes only its example files.
     *
     * @param fx JavaFX fixture used to drive the controls
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void acceptedNameReachesTheManagedDraftAndClosingRemovesOnlyItsExampleFiles(FxFixture fx) throws Exception {
        var session = fx.call(() -> new ImportExamples().open("import-collision"));
        var directory = session.model().source().getParent();
        try {
            var view = fx.loadWithDependencies(ImportForm.class.getResource("ImportForm.fxml"),
                    session.model(), session.context());
            var draft = fx.call(() -> (ImportForm.DraftViewModel) view.getViewModel());
            fx.call(session::ready).toCompletableFuture().get(10, TimeUnit.SECONDS);
            fx.await("Namenskonflikt erkannt", () -> view.getRoot().lookup("#useFreeName").isVisible());
            fx.run(() -> {
                assertNull(draft.beginImport());
                ((TextField) view.getRoot().lookup("#tags")).setText("Beleg, Eingang");
                ((Button) view.getRoot().lookup("#useFreeName")).fire();
            });
            fx.await("Übernommener Dateiname geprüft", () -> !draft.submitDisabledProperty().get());
            fx.run(() -> {
                assertEquals(new ImportForm.PendingImport("Belege", "Rechnung (2).md", List.of("Beleg", "Eingang")),
                        draft.beginImport());
                assertTrue(view.getRoot().isDisabled());
            });
        } finally {
            fx.run(session::close);
        }
        assertFalse(Files.exists(directory));
    }
}
