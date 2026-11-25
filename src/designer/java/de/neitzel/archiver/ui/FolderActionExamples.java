package de.neitzel.archiver.ui;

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
public final class FolderActionExamples implements PreviewProvider<FolderTab.Input, ApplicationContext> {
    public Class<FolderTab.Input> modelType() { return FolderTab.Input.class; }

    public PreviewSession<FolderTab.Input, ApplicationContext> open(String id) throws Exception {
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

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static final class Session implements PreviewSession<FolderTab.Input, ApplicationContext>, FolderContents.RowActions {
        private final Path directory;
        private final ApplicationContext context = new ApplicationContext(FolderTab.class);
        private final Label feedback = new Label();
        private final FolderContents folder = FolderContents.managed(this::places, this::summary, this);
        private final FolderTab.Input input = folder.input();
        private final CompletableFuture<Void> ready = new CompletableFuture<>();
        private BooleanBinding profileReady;
        private FolderTab form;
        private LocalArchive archive;
        private LocalArchive.Snapshot snapshot;

        private final String example;
        private final FolderViewSettings settings;

        Session(Path directory, String example) {
            this.directory = directory;
            this.example = example;
            settings = new FolderViewSettings(new UserSettings(directory.resolve("config.json")));
        }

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

        public FolderTab.Input model() { return input; }
        public ApplicationContext context() { return context; }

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

        private final ChangeListener<Boolean> profileChanged = (observable, before, after) -> checkReady(form.grid.stateProperty().get());
        private final ChangeListener<GridCoordinator.State<String, Row>> changed =
                (observable, before, after) -> checkReady(after);

        private void checkReady(GridCoordinator.State<String, Row> grid) {
            if (grid.phase() == GridCoordinator.Phase.ERROR) ready.completeExceptionally(grid.error());
            if (grid.phase() == GridCoordinator.Phase.READY && grid.result() != null && profileReady.get()) {
                ready.complete(null);
            }
        }

        private void summary() { if (form != null) feedback.setText(folder.resultSummary()); }
        private void places() {
            var row = folder.selection().get();
            if (row == null) return;
            var hit = folder.result(row.entry());
            feedback.setText("Fundstelle · " + row.path() + " · " + (hit == null ? "" : hit.snippet()));
        }
        public boolean busy() { return false; }
        public void open(FolderContents owner, Row row, boolean newTab) { report("Öffnen", List.of(row)); }
        public void external(Row row) { report("Extern öffnen", List.of(row)); }
        public void move(List<Row> rows) { report("Verschieben", rows); }
        public void delete(List<Row> rows) { report("Löschen", rows); }
        private void report(String action, List<Row> rows) {
            feedback.setText(action + " · " + String.join(", ", rows.stream().map(Row::key).toList()));
        }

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
