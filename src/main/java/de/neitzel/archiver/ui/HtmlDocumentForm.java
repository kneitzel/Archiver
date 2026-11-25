package de.neitzel.archiver.ui;

import de.neitzel.archiver.document.DocumentContent;
import de.neitzel.fx.control.HtmlDocument;
import de.neitzel.fx.control.HtmlViewer;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Path;
import javafx.fxml.FXML;
import lombok.Getter;
import lombok.Setter;

/** Owns the viewer and its asynchronous loads for the lifetime of one HTML document tab. */
@Singleton
public final class HtmlDocumentForm implements AutoCloseable {
    @FXML @Getter(lombok.AccessLevel.PACKAGE) private HtmlViewer article;

    @FXML private HtmlMediaButton media;

    public static final class Model implements DocumentViews.Content {
        @Getter @Setter private String html;
        private final HtmlDocument prepared;

        private Model(String html, HtmlDocument prepared) {
            this.html = html;
            this.prepared = prepared;
        }

        static Model read(Path file) throws IOException {
            var text = DocumentContent.savedHtml(file);
            return DocumentContent.fitsHtmlTextInput(text)
                    ? new Model(text, null) : new Model(null, HtmlDocument.read(file));
        }

        void displayFileIfNeeded(HtmlViewer viewer) {
            // A legacy file within the file limit may exceed the UTF-8 text binding's byte limit.
            if (prepared != null) viewer.display(prepared);
        }
    }

    @Override public void close() {
        if (media != null) media.setViewer(null);
        if (article != null) article.close();
    }
}
