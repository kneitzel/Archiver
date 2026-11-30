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

    /** Creates an instance of {@code HtmlDocumentForm}. */
    public HtmlDocumentForm() {}

    /** FXML HTML viewer for article in the HTML document form view. */
    @FXML @Getter(lombok.AccessLevel.PACKAGE) private HtmlViewer article;

    /** Loopback resource server used by the HTML preview documents. */
    @FXML private HtmlMediaButton media;

    /** Input model supplied to HTML document form when binding its view. */
    public static final class Model implements DocumentViews.Content {
        /** HTML content for the document viewer. */
        @Getter @Setter private String html;
        /** Document content prepared for the reader. */
        private final HtmlDocument prepared;

        /**
         * Initializes the model for HTML document form with the supplied HTML.
         *
         * @param html HTML content for the document viewer
         * @param prepared document content prepared for the reader
         */
        private Model(String html, HtmlDocument prepared) {
            this.html = html;
            this.prepared = prepared;
        }

        /**
         * Reads the saved document markup and prepares it for the HTML viewer.
         *
         * @param file file accessed by the operation
         * @return document model containing markup and its local base location
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        static Model read(Path file) throws IOException {
            var text = DocumentContent.savedHtml(file);
            return DocumentContent.fitsHtmlTextInput(text)
                    ? new Model(text, null) : new Model(null, HtmlDocument.read(file));
        }

        /**
         * Loads the selected saved HTML file when the viewer source changes.
         *
         * @param viewer control rendering the document
         */
        void displayFileIfNeeded(HtmlViewer viewer) {
            // A legacy file within the file limit may exceed the UTF-8 text binding's byte limit.
            if (prepared != null) viewer.display(prepared);
        }
    }

    /** {@inheritDoc} */
    @Override public void close() {
        if (media != null) media.setViewer(null);
        if (article != null) article.close();
    }
}
