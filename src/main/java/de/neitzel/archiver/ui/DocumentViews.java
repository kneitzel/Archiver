package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MessageReader;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.ViewScale;
import de.neitzel.archiver.core.ReadingProgress;
import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.core.ReadingProgress.Restored;
import de.neitzel.archiver.core.SearchResult;
import de.neitzel.archiver.document.DocumentContent;
import de.neitzel.fx.control.HtmlViewer;
import de.neitzel.archiver.document.EpubBook;
import de.neitzel.archiver.document.PdfFile;
import de.neitzel.archiver.document.PlainText;
import de.neitzel.archiver.document.TextPreview;
import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.web.WebView;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/** Selects the appropriate reader for an archive entry and owns the resulting view's cleanup. */
final class DocumentViews {
    /** Format-specific payload retained by a prepared document reader. */
    sealed interface Content permits Pdf, Epub, Markup, Text, HtmlDocumentForm.Model {}

    /** TXT input retained for manual decoding and the initially detected preview.
     * @param source original bytes
     * @param initial automatic result
     */
    record Text(PlainText source, PlainText.Decoded initial) implements Content {}

    /**
     * Opened PDF paired with the resolved starting reader position.
     *
     * @param file opened PDF held by the document reader
     * @param start initial offset or reader location
     */
    record Pdf(PdfFile file, Restored start) implements Content {}
    /**
     * EPUB content paired with the resolved starting location for its reader.
     *
     * @param book book metadata or opened publication
     * @param start initial offset or reader location
     */
    record Epub(EpubBook book, Restored start) implements Content {}
    /**
     * Prepared HTML body for the document viewer.
     *
     * @param body content used to build the message, request or document
     * @param notice optional diagnostic
     */
    record Markup(String body, String notice) implements Content {}
    /**
     * Constructed JavaFX content with the cleanup required when its tab closes.
     *
     * @param content JavaFX node installed in the document tab
     * @param close cleanup callback for the associated view
     */
    record View(Node content, Runnable close) {}
    /** Document with a resolved tab title and a factory for its reader view. */
    sealed interface Prepared permits Document, Mail {
        /** Releases a prepared document whose tab was canceled. */
        default void discard() {
            if (this instanceof Document doc && doc.content() instanceof Pdf pdf) {
                try { pdf.file().close(); }
                catch (IOException failure) {
                    System.getLogger(DocumentViews.class.getName()).log(System.Logger.Level.WARNING, "PDF schließen", failure);
                }
            }
        }

        /**
         * Supplies the title used when the prepared document is added to a tab.
         *
         * @return text formatted for the current view
         */
        String title();
        /**
         * Creates the reader view and its cleanup action for this prepared document.
         *
         * @param details view presenting document metadata and tags
         * @return prepared JavaFX content and its cleanup action
         */
        View view(DocumentDetails details);
    }
    /**
     * Prepared document with resolved local path, reader content and initial position.
     *
     * @param path location of the file or archive entry
     * @param content prepared reader input for the document at this path
     * @param progress storage used to restore and save the document's reader position
     * @param scale user preference for the current file
     */
    record Document(Path path, Content content, ReadingProgress progress, ViewScale scale) implements Prepared {
        /**
         * Uses the document filename as the tab title.
         *
         * @return text formatted for the current view
         */
        public String title() { return path.getFileName().toString(); }
        /**
         * Creates the document reader bound to the supplied details view.
         *
         * @param details view presenting document metadata and tags
         * @return prepared JavaFX content and its cleanup action
         */
        public View view(DocumentDetails details) { return documentView(this, details); }
    }
    /**
     * Prepared local email and the preview used to construct its message tab.
     *
     * @param path location of the file or archive entry
     * @param reader component that parses or displays the document
     * @param preview prepared content for display before committing or opening
     * @param scale user preference for the current message
     */
    record Mail(Path path, MessageReader reader, MessageReader.Preview preview, ViewScale scale) implements Prepared {
        /**
         * Uses the mail subject for the tab title with a filename fallback.
         *
         * @return text formatted for the current view
         */
        public String title() { return preview.headers().subject().isBlank() ? path.getFileName().toString() : preview.headers().subject(); }
        /**
         * Creates the mail reader bound to the supplied details view.
         *
         * @param details view presenting document metadata and tags
         * @return prepared JavaFX content and its cleanup action
         */
        public View view(DocumentDetails details) { return mailView(this, details); }
    }

    /**
     * Checks whether an internal reader supports this file format.
     *
     * @param extension filename extension used for format and policy checks
     * @return true when an internal reader supports this file format
     */
    static boolean supported(String extension) {
        return ArchiveImages.supports(extension) || DocumentContent.supported(extension);
    }

    /**
     * Resolves the active document path and prepares its format-specific reader data.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param entry archive entry to inspect or modify
     * @param place reader location associated with the match
     * @return document data and reader factory for opening the selected entry
     * @throws IOException if the selected archived document cannot be loaded into its reader
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Prepared prepare(LocalArchive archive, LocalArchive.Entry entry,
                            SearchResult.Place place) throws IOException, SQLException {
        return prepareVerified(archive, archive.preview(entry), place);
    }

    /** Opens the already validated path without a second pre-read digest pass.
     * @param archive owning session
     * @param entry row returned by LocalArchive.preview
     * @param place optional search match
     * @return prepared content
     * @throws IOException on invalid input
     * @throws SQLException on unavailable reading progress
     */
    static Prepared prepareVerified(LocalArchive archive, LocalArchive.Entry entry,
                                    SearchResult.Place place) throws IOException, SQLException {
        var path = archive.getRoot().resolve(entry.path());
        if (entry.extension().equals("eml")) {
            var reader = new MessageReader();
            try { return new Mail(path, reader, reader.preview(path), archive.scale(entry, "mail")); }
            catch (jakarta.mail.MessagingException failure) { throw new IOException("E-Mail konnte nicht gelesen werden.", failure); }
        }
        var progress = archive.readingProgress(entry);
        Content content = switch (entry.extension()) {
            case "pdf" -> pdf(path, progress, place);
            case "epub" -> epub(path, progress, place);
            case "html", "htm" -> HtmlDocumentForm.Model.read(path);
            case "txt", "rtf" -> {
                try {
                    if (entry.extension().equals("rtf")) yield new Markup(TextPreview.readRtf(path).body(), "");
                    var source = new PlainText(path);
                    yield new Text(source, source.decode(null));
                } catch (IOException invalid) {
                    yield new Markup("<body></body>", invalid.getMessage());
                }
            }
            default -> new Markup(DocumentContent.markup(path, entry.extension()).body().outerHtml(), "");
        };
        String kind = switch (entry.extension()) {
            case "htm", "html" -> "html";
            case "md", "markdown" -> "markdown";
            default -> entry.extension();
        };
        return new Document(path, content, progress, archive.scale(entry, kind));
    }

    /**
     * Constructs a reader for a prepared archived message.
     *
     * @param mail prepared message with its local MIME reader and preview
     * @param details view presenting document metadata and tags
     * @return a reader for a prepared archived message
     */
    private static View mailView(Mail mail, DocumentDetails details) {
        var view = new BorderPane();
        // The owner follows the content when its tab moves to another window.
        Supplier<Window> owner = () -> view.getScene().getWindow();
        var pane = new MessagePane(
                attachment -> saveAttachment(owner.get(), details, mail, attachment),
                attachment -> openAttachment(owner.get(), details, mail, attachment));
        var styles = DocumentViews.class.getResource("archiver.css");
        if (styles != null) {
            pane.getStylesheets().add(styles.toExternalForm());
        }
        pane.display(mail.preview());
        var toolbar = controls(details, owner);
        details.onVerified(mail.scale()::promote);
        toolbar.getChildren().add(new ZoomControls(view, mail.scale(), pane::zoom));
        view.setTop(toolbar);
        view.setCenter(pane);
        view.setBottom(details);
        return new View(view, () -> {
            pane.close();
            details.close();
        });
    }

    /**
     * Opens the PDF and resolves the initial reading position.
     *
     * @param path location of the file or archive entry
     * @param progress storage used to restore and save the document's reader position
     * @param place reader location associated with the match
     * @return opened PDF and resolved reader position
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static Pdf pdf(Path path, ReadingProgress progress, SearchResult.Place place)
            throws IOException, SQLException {
        var pdf = new PdfFile(path);
        try {
            var start = place == null
                    ? progress.restore(new Anchor(0, -1, 0, 0, ""), pdf::text)
                    : new Restored(new Anchor(place.unit(), -1, 0, 0, ""), "Fundstelle · " + place.label());
            return new Pdf(pdf, start);
        } catch (IOException | SQLException | RuntimeException failure) {
            try {
                pdf.close();
            } catch (IOException closing) {
                failure.addSuppressed(closing);
            }
            throw failure;
        }
    }

    /**
     * Loads the EPUB package and resolves the initial chapter or passage.
     *
     * @param path location of the file or archive entry
     * @param progress storage used to restore and save the document's reader position
     * @param place reader location associated with the match
     * @return publication and resolved starting chapter
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static Epub epub(Path path, ReadingProgress progress, SearchResult.Place place)
            throws IOException, SQLException {
        var book = EpubBook.read(path);
        var start = place == null
                ? progress.restore(new Anchor(0, 0, 0, 0, ""), book::fragments)
                : new Restored(new Anchor(place.unit(), place.block(), 0, 0, ""), "Fundstelle · " + place.label());
        return new Epub(book, start);
    }

    /**
     * Constructs the format-specific reader and its closing action.
     *
     * @param prepared document content prepared for the reader
     * @param details view presenting document metadata and tags
     * @return prepared JavaFX content and its cleanup action
     */
    private static View documentView(Document prepared, DocumentDetails details) {
        var view = new BorderPane();
        var status = new Label();
        status.setWrapText(true);
        status.setPadding(new Insets(5, 10, 8, 10));
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        status.managedProperty().bind(status.visibleProperty());
        Supplier<Window> owner = () -> view.getScene().getWindow();
        var toolbar = controls(details, owner);
        var scale = prepared.scale();
        details.onVerified(entry -> {
            scale.promote(entry);
            prepared.progress().promote(entry);
        });
        View document = switch (prepared.content()) {
            case Pdf loaded -> {
                var tracker = new ReadingTracker(prepared.progress(), status);
                status.setText(loaded.start().notice());
                var pane = new PdfPane(loaded.file(), loaded.start().anchor(), tracker, status, scale);
                yield new View(pane, () -> {
                    tracker.close();
                    pane.close();
                });
            }
            case Epub loaded -> {
                var tracker = new ReadingTracker(prepared.progress(), status);
                status.setText(loaded.start().notice().isEmpty() ? loaded.book().status() : loaded.start().notice());
                var pane = new EpubPane(loaded.book(), loaded.start().anchor(), tracker, status, scale);
                yield new View(pane, () -> {
                    tracker.close();
                    pane.close();
                });
            }
            case HtmlDocumentForm.Model loaded -> {
                var form = DocumentFxml.load("HtmlDocument.fxml", loaded);
                var root = form.view().getRoot();
                var viewer = (HtmlViewer) root.lookup("#html-document");
                var media = (HBox) root.lookup("#mediaToolbar");
                media.getChildren().addFirst(toolbar);
                toolbar.getChildren().add(new ZoomControls(view, scale, viewer::setZoom));
                loaded.displayFileIfNeeded(viewer);
                yield new View(root, form::close);
            }
            case Text loaded -> {
                var pane = textViewer(view, toolbar, scale);
                var encoding = new TextEncodingControl(loaded.source(), loaded.initial(), pane, status);
                toolbar.getChildren().add(encoding);
                yield new View(pane, encoding::close);
            }
            case Markup loaded -> {
                if (details.entry().extension().equals("rtf")) {
                    status.textProperty().bind(javafx.beans.binding.Bindings.concat(MailLanguage.LANGUAGES.forClass(DocumentViews.class).observable("viewer.rtf"), " " + loaded.notice()));
                } else status.setText(loaded.notice());
                var pane = textViewer(view, toolbar, scale);
                pane.getEngine().loadContent(html(loaded.body()));
                yield new View(pane, () -> pane.getEngine().load(null));
            }
        };
        view.setCenter(document.content());
        if (!(prepared.content() instanceof HtmlDocumentForm.Model)) view.setTop(toolbar);
        view.setBottom(new javafx.scene.layout.VBox(status, details));
        return new View(view, () -> {
            document.close().run();
            details.close();
        });
    }

    /** Sets up the common inert viewer for TXT, RTF and Markdown.
     * @param view document tab
     * @param toolbar reader controls
     * @param scale current text size
     * @return viewer with scripts disabled
     */
    private static WebView textViewer(Node view, HBox toolbar, ViewScale scale) {
        var pane = new WebView();
        pane.setContextMenuEnabled(false);
        pane.getEngine().setJavaScriptEnabled(false);
        toolbar.getChildren().add(new ZoomControls(view, scale, pane::setFontScale));
        return pane;
    }

    /**
     * Builds reader controls for the selected document, including external opening.
     *
     * @param details view presenting document metadata and tags
     * @param owner supplier of the active JavaFX window
     * @return controls bound to the active view
     */
    static HBox controls(DocumentDetails details, Supplier<Window> owner) {
        var controls = new HBox(10, externalButton(details, owner));
        controls.setPadding(new Insets(8, 10, 5, 10));
        return controls;
    }

    /**
     * Creates the button used to open the file in its external application.
     *
     * @param details view presenting document metadata and tags
     * @param owner supplier of the active JavaFX window
     * @return external
     */
    private static javafx.scene.control.Button externalButton(DocumentDetails details, Supplier<Window> owner) {
        var external = ArchiveIcons.EXTERNAL.button("Extern öffnen");
        external.setOnAction(event -> {
            try {
                openExternally(details.archive().documentPath(details.entry()));
            } catch (IOException failure) {
                showError(owner.get(), failure);
            }
        });
        return external;
    }

    /**
     * Wraps document markup with a policy controlling which external resources can load.
     *
     * @param body content used to build the message, request or document
     * @return HTML content prepared for the reader
     */
    static String html(String body) {
        return html(body, false);
    }

    /**
     * Wraps document markup with a policy controlling which external resources can load.
     *
     * @param body content used to build the message, request or document
     * @param externalImages whether HTTP or HTTPS images may be requested by the viewer
     * @return HTML content prepared for the reader
     */
    static String html(String body, boolean externalImages) {
        String images = externalImages ? "data: https: http:" : "data:";
        return """
                <!doctype html><html><head><meta charset="UTF-8">
                <meta http-equiv="Content-Security-Policy"
                        content="default-src 'none'; img-src IMAGE_SOURCES; style-src 'unsafe-inline'; script-src 'none'; frame-src 'none'; object-src 'none'; connect-src 'none'; form-action 'none'; base-uri 'none'">
                <style>
                body { max-width: 52rem; margin: 0 auto; padding: 1.25rem 1.4rem 70vh; overflow-wrap: anywhere;
                       background: white; color: #20242d; font: 17px/1.55 system-ui, sans-serif; }
                pre { overflow: auto; background: #f3f4f6; padding: .65rem; }
                .text-document { white-space: pre-wrap; overflow-wrap: anywhere; tab-size: 4; }
                .text-document p { min-height: 1.55em; margin: 0; }
                img { max-width: 100%; height: auto; }
                table { border-collapse: collapse; } td, th { padding: .25rem .5rem; border: 1px solid #bbc3ca; }
                blockquote { border-left: 3px solid #b2bec7; margin-left: .25rem; padding-left: .9rem; }
                </style></head>
                """.replace("IMAGE_SOURCES", images) + body + "</html>";
    }

    /**
     * Writes the chosen MIME attachment to the selected output location.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param details view presenting document metadata and tags
     * @param mail prepared message with its local MIME reader and preview
     * @param attachment MIME part selected for opening or export
     */
    private static void saveAttachment(Window owner, DocumentDetails details, Mail mail, MessageReader.Attachment attachment) {
        var chooser = new FileChooser();
        chooser.setTitle("Anhang speichern");
        chooser.setInitialFileName(MessageReader.safeFilename(attachment.name()));
        var target = chooser.showSaveDialog(owner);
        if (target != null) {
            attachmentAction(owner, () -> mail.reader().saveAttachment(details.archive().documentPath(details.entry()), mail.preview(), attachment, target.toPath()));
        }
    }

    /**
     * Opens the selected attachment using its associated external application.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param details view presenting document metadata and tags
     * @param mail prepared message with its local MIME reader and preview
     * @param attachment MIME part selected for opening or export
     */
    private static void openAttachment(Window owner, DocumentDetails details, Mail mail, MessageReader.Attachment attachment) {
        attachmentAction(owner, () -> {
            var folder = Files.createTempDirectory("archiver-attachment-");
            folder.toFile().deleteOnExit();
            var suffix = attachment.viewerExtension().orElseThrow();
            var file = folder.resolve("Anhang" + suffix);
            file.toFile().deleteOnExit();
            mail.reader().saveAttachment(details.archive().documentPath(details.entry()), mail.preview(), attachment, file);
            openExternally(file);
        });
    }

    /** Callback for opening or exporting a selected MIME attachment. */
    @FunctionalInterface private interface AttachmentAction {
        /**
         * Executes the work supplied by the caller and reports any failure.
         *
         * @throws Exception if the underlying operation cannot be completed
         */
        void run() throws Exception;
    }

    /**
     * Dispatches the action for the selected message attachment.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param action operation to perform for the current selection
     */
    private static void attachmentAction(Window owner, AttachmentAction action) {
        Thread.ofVirtual().name("archiver-attachment").start(() -> {
            try {
                action.run();
            } catch (Exception failure) {
                javafx.application.Platform.runLater(() -> showError(owner, failure));
            }
        });
    }

    /**
     * Hands the selected file to its desktop application.
     *
     * @param path location of the file or archive entry
     * @throws IOException if the platform cannot open files externally or the file cannot be opened
     */
    static void openExternally(Path path) throws IOException {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            throw new IOException("Auf diesem System ist kein externes Öffnen verfügbar.");
        }
        Desktop.getDesktop().open(path.toFile());
    }

    /**
     * Displays the error raised by the current operation.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param failure error to report or callback receiving a failure
     */
    private static void showError(Window owner, Exception failure) {
        var alert = new Alert(Alert.AlertType.ERROR, failure.getMessage());
        alert.initOwner(owner);
        alert.show();
    }

    /** Restricts construction to the static operations on this type. */
    private DocumentViews() {}
}
