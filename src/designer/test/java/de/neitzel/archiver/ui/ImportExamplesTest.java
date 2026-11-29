package de.neitzel.archiver.ui;

import de.neitzel.fx.test.FxFixture;
import de.neitzel.fx.test.FxTest;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import java.nio.file.Files;
import java.util.List;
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
        var directory = fx.call(() -> {
            try (var session = new ImportExamples().open("import-collision");
                 var models = new ViewModelContext()) {
                var view = ViewLoader.loadWithDependencies(ImportForm.class.getResource("ImportForm.fxml"),
                        session.model(), session.context(), models);
                session.ready().toCompletableFuture().join();
                var draft = (ImportForm.DraftViewModel) view.getViewModel();
                assertNull(draft.beginImport());
                ((TextField) view.getRoot().lookup("#tags")).setText("Beleg, Eingang");
                ((Button) view.getRoot().lookup("#useFreeName")).fire();
                assertEquals(new ImportForm.PendingImport("Belege", "Rechnung (2).md", List.of("Beleg", "Eingang")),
                        draft.beginImport());
                assertTrue(view.getRoot().isDisabled());
                return session.model().source().getParent();
            }
        });
        assertFalse(Files.exists(directory));
    }
}
