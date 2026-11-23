package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MessageReader;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.ReadingProgress;
import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.core.ReadingProgress.Restored;
import de.neitzel.archiver.core.SearchResult;
import de.neitzel.archiver.document.DocumentContent;
import de.neitzel.fx.control.HtmlDocument;
import de.neitzel.fx.control.HtmlViewer;
import de.neitzel.archiver.document.EpubBook;
import de.neitzel.archiver.document.PdfFile;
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

final class DocumentViews {
    sealed interface Content {}
    record Pdf(PdfFile file, Restored start) implements Content {}
    record Epub(EpubBook book, Restored start) implements Content {}
    record Markup(String body) implements Content {}
    record Html(HtmlDocument preview) implements Content {}
    record View(Node content, Runnable close) {}
    sealed interface Prepared permits Document, Mail {
        String title();
        View view(DocumentDetails details);
    }
    record Document(Path path, Content content, ReadingProgress progress) implements Prepared {
        public String title() { return path.getFileName().toString(); }
        public View view(DocumentDetails details) { return documentView(this, details); }
    }
    record Mail(Path path, MessageReader reader, MessageReader.Preview preview) implements Prepared {
        public String title() { return preview.headers().subject().isBlank() ? path.getFileName().toString() : preview.headers().subject(); }
        public View view(DocumentDetails details) { return mailView(this, details); }
    }

    static boolean supported(String extension) {
        return ArchiveImages.supports(extension) || DocumentContent.supported(extension);
    }

    static Prepared prepare(LocalArchive archive, LocalArchive.Entry entry,
                            SearchResult.Place place) throws IOException, SQLException {
        var path = archive.documentPath(entry);
        if (entry.extension().equals("eml")) {
            var reader = new MessageReader();
            try { return new Mail(path, reader, reader.preview(path)); }
            catch (jakarta.mail.MessagingException failure) { throw new IOException("E-Mail konnte nicht gelesen werden.", failure); }
        }
        var progress = archive.readingProgress(entry);
        Content content = switch (entry.extension()) {
            case "pdf" -> pdf(path, progress, place);
            case "epub" -> epub(path, progress, place);
            case "html", "htm" -> new Html(HtmlDocument.read(path));
            default -> new Markup(DocumentContent.markup(path, entry.extension()).body().outerHtml());
        };
        return new Document(path, content, progress);
    }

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
        view.setTop(controls(details, owner));
        view.setCenter(pane);
        view.setBottom(details);
        return new View(view, () -> {
            pane.close();
            details.close();
        });
    }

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

    private static Epub epub(Path path, ReadingProgress progress, SearchResult.Place place)
            throws IOException, SQLException {
        var book = EpubBook.read(path);
        var start = place == null
                ? progress.restore(new Anchor(0, 0, 0, 0, ""), book::fragments)
                : new Restored(new Anchor(place.unit(), place.block(), 0, 0, ""), "Fundstelle · " + place.label());
        return new Epub(book, start);
    }

    private static View documentView(Document prepared, DocumentDetails details) {
        var view = new BorderPane();
        var status = new Label();
        status.setWrapText(true);
        status.setPadding(new Insets(5, 10, 8, 10));
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        status.managedProperty().bind(status.visibleProperty());
        var controls = controls(details, () -> view.getScene().getWindow());
        View document = switch (prepared.content()) {
            case Pdf loaded -> {
                var tracker = new ReadingTracker(prepared.progress(), status);
                status.setText(loaded.start().notice());
                var pane = new PdfPane(loaded.file(), loaded.start().anchor(), tracker, status);
                yield new View(pane, () -> {
                    tracker.close();
                    pane.close();
                });
            }
            case Epub loaded -> {
                var tracker = new ReadingTracker(prepared.progress(), status);
                status.setText(loaded.start().notice().isEmpty() ? loaded.book().status() : loaded.start().notice());
                var pane = new EpubPane(loaded.book(), loaded.start().anchor(), tracker, status);
                yield new View(pane, () -> {
                    tracker.close();
                    pane.close();
                });
            }
            case Html loaded -> {
                var pane = new HtmlViewer();
                pane.setId("html-document");
                pane.setMediaButtonVisible(false);
                pane.display(loaded.preview());
                var media = ArchiveIcons.MEDIA.button("Externe Medien laden");
                media.setId("external-media-load");
                media.accessibleTextProperty().bind(javafx.beans.binding.Bindings.when(pane.externalImagesAllowedProperty())
                        .then("Externe Medien erneut laden").otherwise("Externe Medien laden"));
                media.disableProperty().bind(pane.loadingProperty().or(pane.externalImagesAvailableProperty().not()));
                var hint = new javafx.scene.control.Tooltip();
                hint.textProperty().bind(javafx.beans.binding.Bindings.when(pane.externalImagesAvailableProperty())
                        .then(javafx.beans.binding.Bindings.concat(media.accessibleTextProperty(),
                                " · Kontaktiert die Bildserver für diesen Tab."))
                        .otherwise("Keine auflösbaren externen Bildadressen im Dokument gefunden."));
                media.setTooltip(hint);
                media.setOnAction(event -> pane.loadExternalImages());
                controls.getChildren().add(media);
                yield new View(pane, pane::close);
            }
            case Markup loaded -> {
                var pane = new WebView();
                pane.setContextMenuEnabled(false);
                pane.getEngine().setJavaScriptEnabled(false);
                pane.getEngine().loadContent(html(loaded.body()));
                yield new View(pane, () -> pane.getEngine().load(null));
            }
        };
        view.setCenter(document.content());
        view.setTop(controls);
        view.setBottom(new javafx.scene.layout.VBox(status, details));
        return new View(view, () -> {
            document.close().run();
            details.close();
        });
    }

    static HBox controls(DocumentDetails details, Supplier<Window> owner) {
        var external = ArchiveIcons.EXTERNAL.button("Extern öffnen");
        external.setOnAction(event -> {
            try {
                openExternally(details.archive().documentPath(details.entry()));
            } catch (IOException failure) {
                showError(owner.get(), failure);
            }
        });
        var controls = new HBox(10, external);
        controls.setPadding(new Insets(8, 10, 5, 10));
        return controls;
    }

    static String html(String body) {
        return html(body, false);
    }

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
                img { max-width: 100%; height: auto; }
                table { border-collapse: collapse; } td, th { padding: .25rem .5rem; border: 1px solid #bbc3ca; }
                blockquote { border-left: 3px solid #b2bec7; margin-left: .25rem; padding-left: .9rem; }
                </style></head>
                """.replace("IMAGE_SOURCES", images) + body + "</html>";
    }

    private static void saveAttachment(Window owner, DocumentDetails details, Mail mail, MessageReader.Attachment attachment) {
        var chooser = new FileChooser();
        chooser.setTitle("Anhang speichern");
        chooser.setInitialFileName(MessageReader.safeFilename(attachment.name()));
        var target = chooser.showSaveDialog(owner);
        if (target != null) {
            attachmentAction(owner, () -> mail.reader().saveAttachment(details.archive().documentPath(details.entry()), mail.preview(), attachment, target.toPath()));
        }
    }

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

    @FunctionalInterface private interface AttachmentAction {
        void run() throws Exception;
    }

    private static void attachmentAction(Window owner, AttachmentAction action) {
        Thread.ofVirtual().name("archiver-attachment").start(() -> {
            try {
                action.run();
            } catch (Exception failure) {
                javafx.application.Platform.runLater(() -> showError(owner, failure));
            }
        });
    }

    static void openExternally(Path path) throws IOException {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            throw new IOException("Auf diesem System ist kein externes Öffnen verfügbar.");
        }
        Desktop.getDesktop().open(path.toFile());
    }

    private static void showError(Window owner, Exception failure) {
        var alert = new Alert(Alert.AlertType.ERROR, failure.getMessage());
        alert.initOwner(owner);
        alert.show();
    }

    private DocumentViews() {}
}
