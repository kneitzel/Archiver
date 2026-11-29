package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.archiver.archive.MessageReader;
import de.neitzel.archiver.archive.MessageReader.Attachment;
import jakarta.mail.MessagingException;
import de.neitzel.fxdesigner.preview.*;
import de.neitzel.injection.ApplicationContext;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.text.Font;
import javafx.util.Duration;

/** Local content for the same navigation factories and commands as the document readers. */
public final class ReaderExamples {
    /** Restricts construction to the static operations on this type. */
    private ReaderExamples() {}

    /** Tracks a bounded page selection for the designer's reader toolbar. */
    public static final class Pages implements PreviewProvider<ReaderToolbar.Navigation, ViewDependencies> {
        /**
         * Identifies the model type supplied to the designer for this example.
         *
         * @return model class supported by this example provider
         */
        public Class<ReaderToolbar.Navigation> modelType() { return ReaderToolbar.Navigation.class; }
        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param id identifier of the requested designer example
         * @return the disposable session for the requested designer example
         */
        public PreviewSession<ReaderToolbar.Navigation, ViewDependencies> open(String id) {
            var index = new SimpleIntegerProperty();
            var available = new SimpleBooleanProperty(true);
            var sample = new Label();
            sample.setId("reader-sample");
            var timer = new PauseTransition(Duration.seconds(4));
            List<String> entries;
            ReaderToolbar.Navigation model;
            switch (id) {
                case "reader-images" -> {
                    entries = List.of("Eingang.jpg", "Regal.jpg", "Ausgang.jpg");
                    var position = new SimpleStringProperty();
                    position.bind(Bindings.createStringBinding(() -> caption(index.get(), entries), index));
                    model = ReaderToolbar.pictures(index, entries.size(), available, index::set, position);
                }
                case "reader-pdf" -> {
                    entries = List.of("Deckblatt", "Rechnungspositionen", "Zahlungsziel");
                    model = ReaderToolbar.pdf(index, entries.size(), available, index::set,
                            scale -> sample.setFont(Font.font(16 * scale)));
                    sample.setFont(Font.font(16));
                }
                case "reader-epub" -> {
                    entries = List.of("Ankunft", "Im Archiv", "Heimweg");
                    sample.setFont(Font.font(18));
                    model = ReaderToolbar.epub(index, entries, available, index::set,
                            delta -> sample.setFont(Font.font(Math.clamp(sample.getFont().getSize() + delta, 10, 46))));
                }
                case "reader-slides" -> {
                    entries = List.of("Eingang.jpg", "Regal.jpg", "Ausgang.jpg");
                    var playing = new SimpleBooleanProperty(false);
                    model = ReaderToolbar.slideshow(index, entries.size(), available, index::set, playing);
                    timer.setOnFinished(e -> index.set((index.get() + 1) % entries.size()));
                    index.addListener((obs, old, current) -> { if (playing.get()) timer.playFromStart(); });
                    playing.addListener((obs, old, active) -> { if (active) timer.playFromStart(); else timer.stop(); });
                }
                default -> throw new IllegalArgumentException(id);
            }
            return new FormExample<>(model, ReaderToolbar.class, form -> {
                if (!id.equals("reader-images")) {
                    sample.textProperty().bind(Bindings.createStringBinding(() -> caption(index.get(), entries), index));
                    ((HBox) form.previous.getParent()).getChildren().add(sample);
                }
            }, timer::stop);
        }

        /**
         * Formats the one-based current and total page numbers for the preview.
         *
         * @param index zero-based item or page position
         * @param names ordered names or patterns considered by the operation
         * @return text formatted for the current view
         */
        private static String caption(int index, List<String> names) {
            return (index + 1) + " / " + names.size() + " · " + names.get(index);
        }
    }

    /** Prepares disposable files used to exercise attachment open and export actions. */
    public static final class Attachments implements PreviewProvider<AttachmentToolbar.Actions, ViewDependencies> {
        /**
         * Identifies the model type supplied to the designer for this example.
         *
         * @return model class supported by this example provider
         */
        public Class<AttachmentToolbar.Actions> modelType() { return AttachmentToolbar.Actions.class; }
        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param id identifier of the requested designer example
         * @return the disposable session for the requested designer example
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         * @throws MessagingException if the mail message or server response cannot be processed
         */
        public PreviewSession<AttachmentToolbar.Actions, ViewDependencies> open(String id) throws IOException, MessagingException {
            if (!id.equals("reader-attachment")) throw new IllegalArgumentException(id);
            var directory = Files.createTempDirectory("archiver-attachment-");
            try {
                var mail = Files.writeString(directory.resolve("Lieferung.eml"), """
                        MIME-Version: 1.0
                        Subject: Lieferung LS-018
                        Content-Type: multipart/mixed; boundary=belege

                        --belege
                        Content-Type: text/plain; charset=UTF-8

                        Belege zur Lieferung
                        --belege
                        Content-Type: text/plain; charset=UTF-8
                        Content-Disposition: attachment; filename=Lieferschein.txt

                        LS-018 · Drei Archivkartons
                        --belege
                        Content-Type: application/octet-stream
                        Content-Disposition: attachment; filename=Messdaten.bin
                        Content-Transfer-Encoding: base64

                        EAB//w==
                        --belege--
                        """);
                var reader = new MessageReader();
                var preview = reader.preview(mail);
                var pick = new ComboBox<Attachment>();
                pick.setId("example-attachments");
                pick.setPromptText("Anhang auswählen");
                pick.getItems().setAll(preview.attachments());
                var clear = new Button("Auswahl aufheben");
                clear.setOnAction(e -> pick.getSelectionModel().clearSelection());
                var result = new Label();
                result.setId("attachment-result");
                var actions = new AttachmentToolbar.Actions(pick.valueProperty(),
                        selected -> export(directory, reader, mail, preview, selected, result, true),
                        selected -> export(directory, reader, mail, preview, selected, result, false));
                return new FormExample<>(actions, AttachmentToolbar.class, form ->
                        ((HBox) form.open.getParent()).getChildren().addAll(pick, clear, result), () -> {
                    try { delete(directory); }
                    catch (IOException failure) { throw new UncheckedIOException(failure); }
                });
            } catch (IOException | MessagingException | RuntimeException failure) {
                try { delete(directory); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }

        /**
         * Exports the selected sample attachment to the temporary preview location.
         *
         * @param directory filesystem directory on which the operation acts
         * @param reader component that parses or displays the document
         * @param mail local EML path used by the attachment example
         * @param preview prepared content for display before committing or opening
         * @param selected value or rows currently selected
         * @param result completed operation or search result to process
         * @param open callback for opening the selected item
         */
        private static void export(Path directory, MessageReader reader, Path mail, MessageReader.Preview preview,
                                   Attachment selected, Label result, boolean open) {
            try {
                var destination = Files.createTempDirectory(directory, open ? "geoeffnet-" : "gespeichert-")
                        .resolve(MessageReader.safeFilename(selected.name()));
                reader.saveAttachment(mail, preview, selected, destination);
                var content = selected.contentType().equals("text/plain") ? Files.readString(destination)
                        : HexFormat.ofDelimiter(" ").withUpperCase().formatHex(Files.readAllBytes(destination));
                result.setUserData(destination);
                result.setText((open ? "Geöffnet" : "Gespeichert") + " · " + destination.getFileName() + " · " + content);
            } catch (IOException | MessagingException failure) {
                result.setUserData(null);
                result.setText(failure.getMessage());
            }
        }

        /**
         * Recursively removes the preview attachment files.
         *
         * @param directory filesystem directory on which the operation acts
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        private static void delete(Path directory) throws IOException {
            try (var paths = Files.walk(directory)) {
                for (var file : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }
}
