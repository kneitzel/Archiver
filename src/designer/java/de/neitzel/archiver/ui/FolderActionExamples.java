package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.ui.FolderContents.Row;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.grid.GridCoordinator;
import de.neitzel.grid.SortKey;
import de.neitzel.injection.ApplicationContext;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.value.ChangeListener;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;

/** A private archive with the ordinary folder grid, FTS and display profiles. */
public final class FolderActionExamples implements PreviewProvider<FolderTab.Input, ViewDependencies> {
    /**
     * Identifies the model type supplied to the designer for this example.
     *
     * @return model class supported by this example provider
     */
    public Class<FolderTab.Input> modelType() { return FolderTab.Input.class; }

    /**
     * Creates the disposable session for the requested designer example.
     *
     * @param id identifier of the requested designer example
     * @return current archive or preview session
     * @throws Exception if the underlying operation cannot be completed
     */
    public PreviewSession<FolderTab.Input, ViewDependencies> open(String id) throws Exception {
        if (!Set.of("folder-actions", "folder-metadata", "folder-readonly").contains(id)) throw new IllegalArgumentException(id);
        var session = new Session(Files.createTempDirectory("archiver-folder-preview-"), id);
        try {
            session.prepare();
            return session;
        } catch (Exception | Error error) {
            try { session.close(); } catch (Exception closing) { error.addSuppressed(closing); }
            throw error;
        }
    }

    /**
     * Writes the archive metadata used by the designer fixture.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static void writeMetadataFiles(Path root) throws IOException {
        Files.writeString(root.resolve("Notiz.txt"), "Datei ohne Mail- oder Buchmetadaten.");
        writeMail(root.resolve("Z-Anfrage.eml"), "Anfrage", "Thu, 1 Jan 2026 12:00:00 +0100");
        writeMail(root.resolve("A-Zusage.eml"), "Zusage", "Tue, 1 Dec 2026 12:00:00 +0100");
        try (var zip = new ZipOutputStream(Files.newOutputStream(root.resolve("Lesebuch.epub")))) {
            entry(zip, "META-INF/container.xml",
                    "<container><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>");
            entry(zip, "OPS/book.opf", """
                    <package xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata>
                      <dc:title>Das Lesebuch</dc:title><dc:creator>Ada Berg</dc:creator><dc:creator>Eva Tal</dc:creator>
                      <dc:publisher>Nordverlag</dc:publisher><dc:language>de</dc:language></metadata>
                      <manifest><item id="text" href="text.xhtml" media-type="application/xhtml+xml"/></manifest>
                      <spine><itemref idref="text"/></spine></package>
                    """);
            entry(zip, "OPS/text.xhtml", "<html><body>Kapitel Eins</body></html>");
        }
    }

    /**
     * Creates the archive fixture message used by the preview.
     *
     * @param file file accessed by the operation
     * @param subject subject extracted from the message headers
     * @param date date written to the fixture message header
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static void writeMail(Path file, String subject, String date) throws IOException {
        Files.writeString(file, """
                From: ada@example.org
                To: archiv@example.org
                Cc: kopie@example.org
                Subject: %s
                Date: %s

                Nachricht zum Lesebuch.
                """.formatted(subject, date));
    }

    /**
     * Writes one named text resource into the example ZIP document.
     *
     * @param zip opened EPUB or fixture ZIP container
     * @param name name used to register, select or present the item
     * @param content text written as UTF-8 bytes to the ZIP entry
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** Owns the model and lifecycle of one folder action preview session. */
    private static final class Session implements PreviewSession<FolderTab.Input, ViewDependencies>, FolderContents.RowActions {
        /** Filesystem directory on which the operation acts. */
        private final Path directory;
        /** Application context used to resolve the view and its dependencies. */
        private final ApplicationContext context = new ApplicationContext(FolderTab.class);
        /** Control used to display or edit feedback in folder action preview. */
        private final Label feedback = new Label();
        /** Folder within the current archive or mailbox scope. */
        private final FolderContents folder = FolderContents.managed(this::places, this::summary, this);
        /** Source text, stream or form data to consume. */
        private final FolderTab.Input input = folder.input();
        /** Completion signal for ready in folder action preview. */
        private final CompletableFuture<Void> ready = new CompletableFuture<>();
        /** Observable profile ready used by folder action preview. */
        private BooleanBinding profileReady;
        /** Bound FXML form receiving updates from the current model. */
        private FolderTab form;
        /** Archive session or root being accessed. */
        private LocalArchive archive;
        /** Current catalog and folder observations. */
        private LocalArchive.Snapshot snapshot;

        /** Identifier selecting the designer fixture. */
        private final String example;
        /** Configuration values used for the operation. */
        private final FolderViewSettings settings;

        /**
         * Initializes the session for folder action preview with the supplied directory.
         *
         * @param directory filesystem directory on which the operation acts
         * @param example identifier selecting the designer fixture
         */
        Session(Path directory, String example) {
            this.directory = directory;
            this.example = example;
            settings = new FolderViewSettings(new UserSettings(directory.resolve("config.json")));
        }

        /**
         * Creates the temporary archive and files required by this preview scenario.
         *
         * @throws Exception if the underlying operation cannot be completed
         */
        void prepare() throws Exception {
            var root = Files.createDirectory(directory.resolve("Archiv"));
            if (!example.equals("folder-actions")) {
                writeMetadataFiles(root);
                archive = new LocalArchive(root, false);
                snapshot = archive.refresh();
                // This stored profile predates any column rename in the designer draft.
                var widths = Map.of("path", 120.0, "mailSubject", 84.0, "mailFrom", 136.0, "mailTo", 144.0,
                        "mailCc", 182.0, "mailSent", 168.0, "bookTitle", 110.0, "bookAuthors", 126.0,
                        "bookPublisher", 110.0, "bookLanguage", 84.0);
                var columns = List.of("path", "mailSubject", "mailFrom", "mailTo", "mailCc", "mailSent",
                        "bookTitle", "bookAuthors", "bookPublisher", "bookLanguage").stream()
                        .map(id -> new FolderLayout.Column(id, id.equals("mailSent") ? "neitzel.integer.v1" : "neitzel.text.v1",
                                widths.get(id), true, null))
                        .toList();
                settings.save(new FolderViewSettings.FolderKey(archive, ""), "Metadaten",
                        new FolderLayout(columns, List.of(new SortKey("mailSent", SortKey.Direction.ASCENDING)), null, List.of()));
                if (example.equals("folder-readonly")) {
                    archive.close();
                    archive = new LocalArchive(root, true);
                    snapshot = archive.refresh();
                }
                return;
            }
            try (var pdf = new PDDocument()) {
                var page = new PDPage();
                pdf.addPage(page);
                try (var text = new PDPageContentStream(pdf, page)) {
                    text.beginText();
                    text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    text.newLineAtOffset(50, 720);
                    text.showText("Archivbeleg RE-042: Bueromaterial");
                    text.endText();
                }
                pdf.save(root.resolve("Musterrechnung.pdf").toFile());
            }
            Files.writeString(root.resolve("Lieferbrief.md"), "Archivbeleg LS-018: Wareneingang im November.");
            archive = new LocalArchive(root, false);
            snapshot = archive.refresh();
            for (var entry : snapshot.entries())
                archive.changeTag(entry, entry.name().endsWith(".pdf") ? "bezahlt" : "Eingang", true);
            snapshot = archive.refresh();
        }

        /**
         * Supplies the example model used by the preview.
         *
         * @return source text, stream or form data to consume
         */
        public FolderTab.Input model() { return input; }
        /**
         * Supplies the dependency context used to load the example FXML.
         *
         * @return application context used to resolve the view and its dependencies
         */
        public ViewDependencies context() { return ArchiveViews.dependencies(context); }

        /**
         * Signals that the example view can be inspected by the designer.
         *
         * @return condition indicating the initial view is ready
         */
        public CompletionStage<Void> ready() {
            form = folder.connect();
            profileReady = folder.configureViews(settings, error -> {
                feedback.setText("Anzeigeprofil: " + error.getMessage());
                ready.completeExceptionally(error);
            });
            feedback.setId("example-folder-result");
            feedback.setWrapText(true);
            var find = new Button("Ordnersuche öffnen");
            find.setOnAction(e -> folder.showFind());
            ((VBox)form.grid.getScene().getRoot()).getChildren().add(new HBox(8, find, feedback));
            if (!example.equals("folder-actions")) {
                var layout = FolderLayout.capture(form.grid);
                var id = layout.columns().stream().anyMatch(column -> column.id().equals("mailSent"))
                        ? "mailSent" : layout.idForSource("mailSent");
                var note = new Label(id == null ? "Profil Metadaten · keine eindeutige Spalte für mailSent"
                        : "Profil Metadaten · gespeicherte Spalte mailSent → " + id + " (Zeilenattribut mailSent)");
                ((VBox)form.grid.getScene().getRoot()).getChildren().add(note);
            }
            folder.update(archive, snapshot, Set.of());
            folder.showFind();
            profileReady.addListener(profileChanged);
            form.grid.stateProperty().addListener(changed);
            checkReady(form.grid.stateProperty().get());
            return ready;
        }

        /** Listener observing changes to the selected presentation profile. */
        private final ChangeListener<Boolean> profileChanged = (observable, before, after) -> checkReady(form.grid.stateProperty().get());
        /** Listener observing changes in the sample folder grid state. */
        private final ChangeListener<GridCoordinator.State<String, Row>> changed =
                (observable, before, after) -> checkReady(after);

        /**
         * Checks that the designer fixture completed its initial state transition.
         *
         * @param grid DataGrid whose presentation or selection is accessed
         */
        private void checkReady(GridCoordinator.State<String, Row> grid) {
            if (grid.phase() == GridCoordinator.Phase.ERROR) ready.completeExceptionally(grid.error());
            if (grid.phase() == GridCoordinator.Phase.READY && grid.result() != null && profileReady.get()) {
                ready.complete(null);
            }
        }

        /** Copies the folder result summary into the preview feedback label. */
        private void summary() { if (form != null) feedback.setText(folder.resultSummary()); }
        /** Displays the indexed search locations for the selected preview row. */
        private void places() {
            var row = folder.selection().get();
            if (row == null) return;
            var hit = folder.result(row.entry());
            feedback.setText("Fundstelle · " + row.path() + " · " + (hit == null ? "" : hit.snippet()));
        }
        /**
         * Returns false for folder action preview.
         *
         * @return false for folder action preview
         */
        public boolean busy() { return false; }
        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param owner folder view whose selection triggered the action
         * @param row row selected for display or persistence
         * @param newTab whether to create a separate tab for this view
         */
        public void open(FolderContents owner, Row row, boolean newTab) { report("Öffnen", List.of(row)); }
        /**
         * Reports which sample row was selected for external opening.
         *
         * @param row row selected for display or persistence
         */
        public void external(Row row) { report("Extern öffnen", List.of(row)); }
        /**
         * Reports which sample rows would be moved.
         *
         * @param rows rows in the order supplied by the caller
         */
        public void move(List<Row> rows) { report("Verschieben", rows); }
        /**
         * Reports which sample rows would be deleted.
         *
         * @param rows rows in the order supplied by the caller
         */
        public void delete(List<Row> rows) { report("Löschen", rows); }
        /**
         * Shows the requested action and selected sample paths in the feedback area.
         *
         * @param action label shown next to the selected sample paths
         * @param rows rows in the order supplied by the caller
         */
        private void report(String action, List<Row> rows) {
            feedback.setText(action + " · " + String.join(", ", rows.stream().map(Row::key).toList()));
        }

        /**
         * Ends the example session and releases its owned resources.
         *
         * @throws Exception if the underlying operation cannot be completed
         */
        public void close() throws Exception {
            ready.cancel(false);
            try {
                if (profileReady != null) profileReady.removeListener(profileChanged);
                if (form != null) form.grid.stateProperty().removeListener(changed);
                folder.close();
            } finally {
                try {
                    if (archive != null) archive.close();
                } finally {
                    try (var files = Files.walk(directory)) {
                        for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                    }
                }
            }
        }
    }
}
