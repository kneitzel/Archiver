package de.neitzel.archiver.preview;

import de.neitzel.fx.control.AutoCompleteTextField;
import de.neitzel.fx.control.HtmlViewer;
import de.neitzel.fx.test.FxFixture;
import de.neitzel.fx.test.FxTest;
import javafx.scene.Scene;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises saved documents behavior using isolated fixtures. */
@FxTest
class SavedDocumentsTest {
    /**
     * Verifies that replacement detaches old tags and close releases viewer and bindings.
     *
     * @param fx JavaFX fixture used to drive the controls
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void replacementDetachesOldTagsAndCloseReleasesViewerAndBindings(FxFixture fx) throws Exception {
        var session = fx.call(() -> new SavedDocuments().open("saved-invoice"));
        try {
            var view = fx.loadWithDependencies(SavedDocumentForm.class.getResource("SavedDocument.fxml"), session.model(), session.context());
            fx.run(() -> new Scene(view.getRoot()));
            session.ready().toCompletableFuture().get(10, TimeUnit.SECONDS);
            fx.run(() -> {
                var model = session.model();
                var viewer = (HtmlViewer) view.getRoot().lookup("#article");
                var field = (AutoCompleteTextField) view.getRoot().lookup("#dynamic");
                var original = model.tags.get();
                assertSame(original, field.getSuggestionsSource());
                var equalCopy = javafx.collections.FXCollections.observableArrayList(original);
                model.tags.set(equalCopy);
                assertSame(equalCopy, field.getSuggestionsSource());
                model.tags.set(null);
                assertNull(field.getSuggestionsSource());
                model.next();
                assertEquals(model.html.get(), viewer.getHtml());
                original.add("Alter Katalog");
                model.tags.add("Neue Lieferung");
                var expected = List.of("Lieferung", "Lieferschein", "Neue Lieferung");
                assertEquals(expected, field.getSuggestionsSource());
                // Close with the replacement HTML still preparing.
                view.close();
                model.tags.clear();
                model.next();
                assertNull(field.getSuggestionsSource());
                assertFalse(viewer.isLoading());
                assertThrows(IllegalStateException.class, () -> viewer.loadHtml("<p>Geschlossen</p>"));
            });
        } finally {
            fx.run(session::close);
        }
    }
}
