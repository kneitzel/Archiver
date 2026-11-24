package de.neitzel.archiver.preview;

import de.neitzel.fx.control.AutoCompleteTextField;
import de.neitzel.fx.control.HtmlViewer;
import de.neitzel.fx.test.FxFixture;
import de.neitzel.fx.test.FxTest;
import javafx.scene.Scene;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

@FxTest
class SavedDocumentsTest {
    @ParameterizedTest
    @CsvSource({"article,html,html", "dynamic,suggestions,tags"})
    void directBindingReportsTheMissingControlProperty(String control, String target, String path,
                                                        FxFixture fx, @TempDir Path dir) throws Exception {
        String fxml;
        try (var input = SavedDocumentForm.class.getResourceAsStream("SavedDocument.fxml")) {
            fxml = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        var file = dir.resolve("SavedDocument.fxml");
        Files.writeString(file, fxml.replace("</BindingList>",
                "<DirectBinding control=\"" + control + "\" property=\"" + target
                        + "\" path=\"" + path + "\" direction=\"view\"/></BindingList>"));
        var session = fx.call(() -> new SavedDocuments().open("saved-invoice"));
        try {
            var failure = assertThrows(RuntimeException.class, () -> fx.load(file.toUri().toURL(), session.model(), session.context()));
            Throwable cause = failure;
            while (cause != null && !String.valueOf(cause.getMessage()).contains("No property " + target + " on "))
                cause = cause.getCause();
            assertNotNull(cause, failure::toString);
        } finally {
            fx.run(session::close);
        }
    }

    @Test void replacementDetachesOldTagsAndCloseReleasesViewerAndBindings(FxFixture fx) throws Exception {
        var session = fx.call(() -> new SavedDocuments().open("saved-invoice"));
        try {
            var view = fx.load(SavedDocumentForm.class.getResource("SavedDocument.fxml"), session.model(), session.context());
            fx.run(() -> new Scene(view.getRoot()));
            session.ready().toCompletableFuture().get(10, TimeUnit.SECONDS);
            fx.run(() -> {
                var model = session.model();
                var viewer = (HtmlViewer) view.getRoot().lookup("#article");
                var field = (AutoCompleteTextField) view.getRoot().lookup("#dynamic");
                var original = model.tags.get();
                model.next();
                original.add("Alter Katalog");
                model.tags.add("Neue Lieferung");
                var expected = List.of("Lieferung", "Lieferschein", "Neue Lieferung");
                assertEquals(expected, field.getSuggestions());
                // Close with the replacement HTML still preparing.
                view.close();
                model.tags.clear();
                model.next();
                assertEquals(expected, field.getSuggestions());
                assertFalse(viewer.isLoading());
                assertThrows(IllegalStateException.class, () -> viewer.loadHtml("<p>Geschlossen</p>"));
            });
        } finally {
            fx.run(session::close);
        }
    }
}
