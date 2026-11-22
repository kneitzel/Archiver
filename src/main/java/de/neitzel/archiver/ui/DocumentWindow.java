package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MessageReader;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.ReadingProgress;
import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.core.ReadingProgress.Restored;
import de.neitzel.archiver.core.SearchResult;
import de.neitzel.archiver.document.DocumentContent;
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
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.web.WebView;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

final class DocumentWindow {
    sealed interface Content {}
    record Pdf(PdfFile file, Restored start) implements Content {}
    record Epub(EpubBook book, Restored start) implements Content {}
    record Markup(String body) implements Content {}
    record Mail(Path path, MessageReader reader, MessageReader.Preview preview) {}
    record MailView(Node content, Runnable close) {}
    record Prepared(Path path, Content content, ReadingProgress progress) {}

    static Prepared prepare(LocalArchive archive, LocalArchive.Entry entry,
                            SearchResult.Place place) throws IOException, SQLException {
        var path = archive.documentPath(entry);
        var progress = archive.readingProgress(entry);
        Content content = switch (entry.extension()) {
            case "pdf" -> pdf(path, progress, place);
            case "epub" -> epub(path, progress, place);
            default -> new Markup(DocumentContent.markup(path, entry.extension()).body().outerHtml());
        };
        return new Prepared(path, content, progress);
    }

    static Mail prepareMail(LocalArchive archive, LocalArchive.Entry entry)
            throws IOException, jakarta.mail.MessagingException {
        var path = archive.documentPath(entry);
        var reader = new MessageReader();
        return new Mail(path, reader, reader.preview(path));
    }

    static MailView mailView(Mail mail, DocumentDetails details) {
        var view = new BorderPane();
        // The owner follows the content when its tab moves to another window.
        Supplier<Window> owner = () -> view.getScene().getWindow();
        var pane = new MessagePane(
                attachment -> saveAttachment(owner.get(), mail.path(), mail, attachment),
                attachment -> openAttachment(owner.get(), mail.path(), mail, attachment));
        var styles = DocumentWindow.class.getResource("archiver.css");
        if (styles != null) {
            pane.getStylesheets().add(styles.toExternalForm());
        }
        pane.display(mail.preview());
        view.setTop(controls(mail.path(), owner));
        view.setCenter(pane);
        view.setBottom(details);
        return new MailView(view, () -> pane.clear(""));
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

    static void show(Window owner, Prepared prepared, DocumentDetails details, Runnable closed) {
        var stage = new Stage();
        stage.initOwner(owner);
        stage.initModality(Modality.WINDOW_MODAL);
        stage.setTitle(prepared.path().getFileName().toString());
        var status = new Label();
        status.setWrapText(true);
        status.setPadding(new Insets(5, 10, 8, 10));
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        status.managedProperty().bind(status.visibleProperty());
        Node center = switch (prepared.content()) {
            case Pdf loaded -> {
                var tracker = new ReadingTracker(prepared.progress(), status);
                status.setText(loaded.start().notice());
                var pane = new PdfPane(loaded.file(), loaded.start().anchor(), tracker, status);
                stage.setOnHidden(event -> {
                    tracker.close();
                    pane.close();
                });
                yield pane;
            }
            case Epub loaded -> {
                var tracker = new ReadingTracker(prepared.progress(), status);
                status.setText(loaded.start().notice().isEmpty() ? loaded.book().status() : loaded.start().notice());
                var pane = new EpubPane(loaded.book(), loaded.start().anchor(), tracker, status);
                stage.setOnHidden(event -> {
                    tracker.close();
                    pane.close();
                });
                yield pane;
            }
            case Markup loaded -> {
                var pane = new WebView();
                pane.setContextMenuEnabled(false);
                pane.getEngine().setJavaScriptEnabled(false);
                pane.getEngine().loadContent(html(loaded.body()));
                yield pane;
            }
        };
        stage.setScene(new Scene(new BorderPane(center, controls(prepared.path(), () -> stage),
                null, new javafx.scene.layout.VBox(status, details), null), 850, 720));
        stage.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, event -> closed.run());
        stage.show();
    }

    private static HBox controls(Path path, Supplier<Window> owner) {
        var external = new Button("Extern öffnen");
        external.setOnAction(event -> {
            try {
                openExternally(path);
            } catch (IOException failure) {
                showError(owner.get(), failure);
            }
        });
        var controls = new HBox(10, external);
        controls.setPadding(new Insets(8, 10, 5, 10));
        return controls;
    }

    static String html(String body) {
        return """
                <!doctype html><html><head><meta charset="UTF-8">
                <meta http-equiv="Content-Security-Policy"
                        content="default-src 'none'; img-src data:; style-src 'unsafe-inline'">
                <style>
                body { max-width: 52rem; margin: 0 auto; padding: 1.25rem 1.4rem 70vh; overflow-wrap: anywhere;
                       background: white; color: #20242d; font: 17px/1.55 system-ui, sans-serif; }
                pre { overflow: auto; background: #f3f4f6; padding: .65rem; }
                img { max-width: 100%; height: auto; }
                table { border-collapse: collapse; } td, th { padding: .25rem .5rem; border: 1px solid #bbc3ca; }
                blockquote { border-left: 3px solid #b2bec7; margin-left: .25rem; padding-left: .9rem; }
                </style></head>
                """ + body + "</html>";
    }

    private static void saveAttachment(Window owner, Path path, Mail mail, MessageReader.Attachment attachment) {
        var chooser = new FileChooser();
        chooser.setTitle("Anhang speichern");
        chooser.setInitialFileName(MessageReader.safeFilename(attachment.name()));
        var target = chooser.showSaveDialog(owner);
        if (target != null) {
            attachmentAction(owner, () -> mail.reader().saveAttachment(path, mail.preview(), attachment, target.toPath()));
        }
    }

    private static void openAttachment(Window owner, Path path, Mail mail, MessageReader.Attachment attachment) {
        attachmentAction(owner, () -> {
            var folder = Files.createTempDirectory("archiver-attachment-");
            folder.toFile().deleteOnExit();
            var suffix = attachment.viewerExtension().orElseThrow();
            var file = folder.resolve("Anhang" + suffix);
            file.toFile().deleteOnExit();
            mail.reader().saveAttachment(path, mail.preview(), attachment, file);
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

    private static void openExternally(Path path) throws IOException {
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

    private DocumentWindow() {}
}
